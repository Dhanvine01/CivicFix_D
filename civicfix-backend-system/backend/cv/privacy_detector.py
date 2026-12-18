import json
import math
import os
import re
import sys
import traceback
from pathlib import Path

import cv2
import numpy as np
from open_image_models import create_detector
from PIL import Image, ImageOps
from rapidocr_onnxruntime import RapidOCR

SCRIPT_DIR = Path(__file__).resolve().parent
YUNET_PATH = SCRIPT_DIR / "models" / "face_detection_yunet_2023mar.onnx"

_YUNET = None
_PLATE_DETECTOR = None
_OCR = None

PLATE_REGEX = re.compile(
    r"^(?=.*\d)(?=.*[A-Z])[A-Z0-9\-\s]{4,14}$"
)
COMPACT_PLATE_FRAGMENT_REGEX = re.compile(
    r"^(?:[A-Z]{2}\s*\d{1,2}|\d{1,2}\s*[A-Z]{1,3}\s*\d{2,4}|[A-Z]{1,3}\s*\d{3,4})$"
)


def init_models():
    global _YUNET, _PLATE_DETECTOR, _OCR
    if _YUNET is None:
        if not YUNET_PATH.exists():
            raise FileNotFoundError(f"Missing YuNet model: {YUNET_PATH}")
        _YUNET = cv2.FaceDetectorYN.create(str(YUNET_PATH), "", (320, 320), 0.45, 0.3, 5000)
    if _PLATE_DETECTOR is None:
        _PLATE_DETECTOR = create_detector(
            "yolo-v9-s-608-license-plate-end2end",
            conf_thresh=0.30,
        )
    if _OCR is None:
        _OCR = RapidOCR()


def compute_iou(a, b):
    ix0 = max(a["xmin"], b["xmin"])
    iy0 = max(a["ymin"], b["ymin"])
    ix1 = min(a["xmax"], b["xmax"])
    iy1 = min(a["ymax"], b["ymax"])
    iw = max(0, ix1 - ix0)
    ih = max(0, iy1 - iy0)
    inter = iw * ih
    if inter <= 0:
        return 0.0
    area_a = max(1, (a["xmax"] - a["xmin"]) * (a["ymax"] - a["ymin"]))
    area_b = max(1, (b["xmax"] - b["xmin"]) * (b["ymax"] - b["ymin"]))
    return inter / float(area_a + area_b - inter)


def nms_boxes(boxes, iou_threshold=0.35):
    if not boxes:
        return []
    ordered = sorted(boxes, key=lambda x: x.get("confidence", 0.5), reverse=True)
    kept = []
    for cand in ordered:
        duplicate = False
        for existing in kept:
            if existing["type"] == cand["type"] and compute_iou(existing, cand) >= iou_threshold:
                duplicate = True
                break
        if not duplicate:
            kept.append(cand)
    return kept


def clamp_box(xmin, ymin, xmax, ymax, width, height):
    x0 = max(0, min(width - 1, int(math.floor(xmin))))
    y0 = max(0, min(height - 1, int(math.floor(ymin))))
    x1 = max(x0 + 1, min(width, int(math.ceil(xmax))))
    y1 = max(y0 + 1, min(height, int(math.ceil(ymax))))
    return x0, y0, x1, y1


def run_yunet_on_crop(bgr_img, offset_x=0, offset_y=0, scale=1.0, score_thresh=0.45, source="yunet_onnx"):
    h, w = bgr_img.shape[:2]
    if w < 24 or h < 24:
        return []
    _YUNET.setScoreThreshold(score_thresh)
    _YUNET.setInputSize((w, h))
    _, faces = _YUNET.detect(bgr_img)
    out = []
    if faces is None:
        return out
    for row in faces:
        x, y, bw, bh = float(row[0]), float(row[1]), float(row[2]), float(row[3])
        conf = float(row[14]) if len(row) > 14 else 0.6
        if bw < 6 or bh < 6:
            continue
        out.append({
            "type": "face",
            "source": source,
            "confidence": round(conf, 4),
            "xmin": offset_x + x / scale,
            "ymin": offset_y + y / scale,
            "xmax": offset_x + (x + bw) / scale,
            "ymax": offset_y + (y + bh) / scale,
        })
    return out


def detect_faces_multiscale(bgr):
    h, w = bgr.shape[:2]
    candidates = []

    # 1. Full-frame pass (upscale small images so distant faces reach detector resolution)
    scale_full = 1.0
    if max(w, h) < 640:
        scale_full = min(2.0, 640.0 / max(1, max(w, h)))
    elif max(w, h) > 1400:
        scale_full = 1400.0 / max(w, h)
    full_resized = (
        cv2.resize(bgr, (int(round(w * scale_full)), int(round(h * scale_full))), interpolation=cv2.INTER_LINEAR)
        if abs(scale_full - 1.0) > 0.02
        else bgr
    )
    candidates.extend(run_yunet_on_crop(full_resized, 0, 0, scale_full, 0.55, "yunet_full"))

    # 2. CLAHE luminance equalization pass for dark/backlit/harsh lighting faces
    lab = cv2.cvtColor(full_resized, cv2.COLOR_BGR2LAB)
    l_ch, a_ch, b_ch = cv2.split(lab)
    clahe = cv2.createCLAHE(clipLimit=2.2, tileGridSize=(8, 8))
    enhanced = cv2.cvtColor(cv2.merge((clahe.apply(l_ch), a_ch, b_ch)), cv2.COLOR_LAB2BGR)
    candidates.extend(run_yunet_on_crop(enhanced, 0, 0, scale_full, 0.58, "yunet_clahe"))

    # 3. Horizontal flip pass for asymmetric side-profile faces
    flipped = cv2.flip(full_resized, 1)
    fw = full_resized.shape[1]
    for fbox in run_yunet_on_crop(flipped, 0, 0, scale_full, 0.58, "yunet_flip_profile"):
        x0 = fw / scale_full - fbox["xmax"]
        x1 = fw / scale_full - fbox["xmin"]
        fbox["xmin"], fbox["xmax"] = x0, x1
        candidates.append(fbox)

    # 4. Overlapping 2x2 grid tiling for small & distant background faces
    if w >= 220 and h >= 220:
        tile_w = int(math.ceil(w * 0.62))
        tile_h = int(math.ceil(h * 0.62))
        xs = [0, max(0, w - tile_w)]
        ys = [0, max(0, h - tile_h)]
        for ty in ys:
            for tx in xs:
                crop = bgr[ty : min(h, ty + tile_h), tx : min(w, tx + tile_w)]
                ch, cw = crop.shape[:2]
                t_scale = 1.5 if max(cw, ch) < 700 else 1.0
                crop_scaled = (
                    cv2.resize(crop, (int(cw * t_scale), int(ch * t_scale)), interpolation=cv2.INTER_LINEAR)
                    if t_scale > 1.01
                    else crop
                )
                candidates.extend(run_yunet_on_crop(crop_scaled, tx, ty, t_scale, 0.58, "yunet_tile"))

    clean = []
    for c in candidates:
        x0, y0, x1, y1 = clamp_box(c["xmin"], c["ymin"], c["xmax"], c["ymax"], w, h)
        if x1 - x0 >= 8 and y1 - y0 >= 8:
            c["xmin"], c["ymin"], c["xmax"], c["ymax"] = x0, y0, x1, y1
            clean.append(c)

    return nms_boxes(clean, 0.35)


def run_yolo_plates_on_crop(bgr_img, offset_x=0, offset_y=0, scale=1.0, source="yolov9_plate"):
    h, w = bgr_img.shape[:2]
    if w < 24 or h < 24:
        return []
    preds = _PLATE_DETECTOR.predict(bgr_img)
    out = []
    for p in preds:
        bb = p.bounding_box
        out.append({
            "type": "license_plate",
            "source": source,
            "confidence": round(float(p.confidence), 4),
            "xmin": offset_x + bb.x1 / scale,
            "ymin": offset_y + bb.y1 / scale,
            "xmax": offset_x + bb.x2 / scale,
            "ymax": offset_y + bb.y2 / scale,
        })
    return out


def detect_plates_multiscale(bgr):
    h, w = bgr.shape[:2]
    candidates = []

    # 1. Full image pass
    scale_full = min(1.5, 640.0 / max(1, max(w, h))) if max(w, h) < 420 else 1.0
    full_img = (
        cv2.resize(bgr, (int(w * scale_full), int(h * scale_full)), interpolation=cv2.INTER_LINEAR)
        if scale_full > 1.01
        else bgr
    )
    candidates.extend(run_yolo_plates_on_crop(full_img, 0, 0, scale_full, "yolov9_plate_full"))

    # 2. Overlapping 2x2 tiles for distant, multiple, motorcycle, or partial plates
    if w >= 240 and h >= 240:
        tile_w = int(math.ceil(w * 0.60))
        tile_h = int(math.ceil(h * 0.60))
        xs = [0, max(0, w - tile_w)]
        ys = [0, max(0, h - tile_h)]
        for ty in ys:
            for tx in xs:
                crop = bgr[ty : min(h, ty + tile_h), tx : min(w, tx + tile_w)]
                ch, cw = crop.shape[:2]
                t_scale = 1.4 if max(cw, ch) < 640 else 1.0
                crop_scaled = (
                    cv2.resize(crop, (int(cw * t_scale), int(ch * t_scale)), interpolation=cv2.INTER_LINEAR)
                    if t_scale > 1.01
                    else crop
                )
                candidates.extend(run_yolo_plates_on_crop(crop_scaled, tx, ty, t_scale, "yolov9_plate_tile"))

    # 3. RapidOCR secondary plate text detector (catches stylized 2-row motorcycle / skewed bus plates)
    try:
        ocr_res, _ = _OCR(bgr)
        if ocr_res:
            for poly, text, score in ocr_res:
                norm_txt = re.sub(r"[^A-Z0-9\-\s]", "", str(text or "").upper()).strip()
                if len(norm_txt) < 4 or float(score or 0) < 0.45:
                    continue
                is_plate_text = bool(PLATE_REGEX.match(norm_txt) or COMPACT_PLATE_FRAGMENT_REGEX.match(norm_txt))
                # Reject pure alphabetic street names unless compact 2-line pattern matched
                if not is_plate_text:
                    continue
                xs_poly = [pt[0] for pt in poly]
                ys_poly = [pt[1] for pt in poly]
                px0, px1 = min(xs_poly), max(xs_poly)
                py0, py1 = min(ys_poly), max(ys_poly)
                bw = max(1.0, px1 - px0)
                bh = max(1.0, py1 - py0)
                aspect = bw / bh
                area_ratio = (bw * bh) / float(max(1, w * h))
                if 1.0 <= aspect <= 7.5 and area_ratio <= 0.08:
                    candidates.append({
                        "type": "license_plate",
                        "source": "rapidocr_plate",
                        "confidence": round(float(score) * 0.9, 4),
                        "xmin": px0,
                        "ymin": py0,
                        "xmax": px1,
                        "ymax": py1,
                    })
    except Exception:
        pass

    clean = []
    for c in candidates:
        x0, y0, x1, y1 = clamp_box(c["xmin"], c["ymin"], c["xmax"], c["ymax"], w, h)
        if x1 - x0 >= 10 and y1 - y0 >= 6:
            c["xmin"], c["ymin"], c["xmax"], c["ymax"] = x0, y0, x1, y1
            clean.append(c)

    return nms_boxes(clean, 0.35)


def apply_strong_blur(bgr, regions):
    h, w = bgr.shape[:2]
    out = bgr.copy()
    applied = []

    for r in regions:
        rw = r["xmax"] - r["xmin"]
        rh = r["ymax"] - r["ymin"]
        if rw < 4 or rh < 4:
            continue

        # Generous padding ensures partial/side faces and plate borders are 100% covered
        pad_x = rw * (0.20 if r["type"] == "face" else 0.18)
        pad_y = rh * (0.22 if r["type"] == "face" else 0.22)
        x0, y0, x1, y1 = clamp_box(
            r["xmin"] - pad_x,
            r["ymin"] - pad_y,
            r["xmax"] + pad_x,
            r["ymax"] + pad_y,
            w,
            h,
        )
        bw, bh = x1 - x0, y1 - y0
        if bw < 4 or bh < 4:
            continue

        roi = out[y0:y1, x0:x1]
        # Stage 1: Pixelation downsample to break high-frequency OCR / facial geometry
        pix_w = max(4, min(14, bw // 5))
        pix_h = max(4, min(14, bh // 5))
        small = cv2.resize(roi, (pix_w, pix_h), interpolation=cv2.INTER_AREA)
        pixelated = cv2.resize(small, (bw, bh), interpolation=cv2.INTER_NEAREST)

        # Stage 2: Strong Gaussian blur smoothing over pixelated region
        kx = max(15, (bw // 2) | 1)
        ky = max(15, (bh // 2) | 1)
        kx = min(kx, 101)
        ky = min(ky, 101)
        blurred = cv2.GaussianBlur(pixelated, (kx, ky), sigmaX=max(12, min(bw, bh) * 0.45))

        out[y0:y1, x0:x1] = blurred
        applied.append({
            "type": r["type"],
            "source": r.get("source", "cv"),
            "confidence": r.get("confidence", 0.8),
            "xmin": x0,
            "ymin": y0,
            "xmax": x1,
            "ymax": y1,
        })

    return out, applied


def process_image(input_path, output_path, extra_boxes=None):
    init_models()

    # Read & orient-normalize with Pillow (handles JPEG/PNG/WebP/BMP & EXIF rotation cleanly)
    with Image.open(input_path) as im:
        im_oriented = ImageOps.exif_transpose(im).convert("RGB")
        rgb = np.array(im_oriented)

    bgr = cv2.cvtColor(rgb, cv2.COLOR_RGB2BGR)
    h, w = bgr.shape[:2]

    faces = detect_faces_multiscale(bgr)
    plates = detect_plates_multiscale(bgr)
    merged = list(faces) + list(plates)

    if isinstance(extra_boxes, list):
        for eb in extra_boxes:
            try:
                t = str(eb.get("type", "")).strip().lower()
                if t not in ("face", "license_plate"):
                    continue
                x0, y0, x1, y1 = clamp_box(eb["xmin"], eb["ymin"], eb["xmax"], eb["ymax"], w, h)
                if x1 - x0 >= 8 and y1 - y0 >= 6:
                    merged.append({
                        "type": t,
                        "source": eb.get("source", "ai_vision_locator"),
                        "confidence": float(eb.get("confidence", 0.8)),
                        "xmin": x0,
                        "ymin": y0,
                        "xmax": x1,
                        "ymax": y1,
                    })
            except Exception:
                continue

    deduped = nms_boxes(merged, 0.35)
    protected_bgr, applied = apply_strong_blur(bgr, deduped)

    os.makedirs(os.path.dirname(output_path), exist_ok=True)
    # Encode strictly EXIF-free JPEG via Pillow
    protected_rgb = cv2.cvtColor(protected_bgr, cv2.COLOR_BGR2RGB)
    Image.fromarray(protected_rgb).save(output_path, format="JPEG", quality=90, optimize=True)

    faces_count = sum(1 for r in applied if r["type"] == "face")
    plates_count = sum(1 for r in applied if r["type"] == "license_plate")

    return {
        "ok": True,
        "width": w,
        "height": h,
        "faces_detected": faces_count,
        "plates_detected": plates_count,
        "redacted_regions_count": len(applied),
        "regions": applied,
    }


def main():
    # Daemon mode (--worker): reads JSON-line requests from stdin and replies JSON lines to stdout
    if len(sys.argv) >= 2 and sys.argv[1] == "--worker":
        init_models()
        sys.stdout.write(json.dumps({"ready": True}) + "\n")
        sys.stdout.flush()
        for raw_line in sys.stdin:
            line = raw_line.strip()
            if not line:
                continue
            try:
                req = json.loads(line)
                res = process_image(
                    req["input_path"],
                    req["output_path"],
                    req.get("extra_boxes") or [],
                )
                sys.stdout.write(json.dumps({"id": req.get("id"), **res}) + "\n")
            except Exception as exc:
                sys.stdout.write(
                    json.dumps({
                        "id": req.get("id") if isinstance(locals().get("req"), dict) else None,
                        "ok": False,
                        "error": str(exc),
                        "trace": traceback.format_exc()[-500:],
                    }) + "\n"
                )
            sys.stdout.flush()
        return

    if len(sys.argv) < 3:
        sys.stderr.write("Usage: privacy_detector.py <input_path> <output_path> [extra_boxes_json]\n")
        sys.exit(2)

    input_path = sys.argv[1]
    output_path = sys.argv[2]
    extra_boxes = json.loads(sys.argv[3]) if len(sys.argv) > 3 and sys.argv[3] else []
    res = process_image(input_path, output_path, extra_boxes)
    sys.stdout.write(json.dumps(res) + "\n")


if __name__ == "__main__":
    main()
