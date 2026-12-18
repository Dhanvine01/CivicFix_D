package com.example.utils

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import com.example.BuildConfig
import com.example.models.HeatmapDensityCell
import com.example.models.MapPin
import com.example.viewmodels.CivicMapUiState
import org.maplibre.android.MapLibre
import java.util.Locale
import kotlin.math.abs

data class MapsRuntimeDiagnostics(
    val packageName: String,
    val tileUrlTemplate: String,
    val attributionText: String,
    val tileConfigValid: Boolean,
    val networkConnected: Boolean
)

sealed class CameraTargetSpec {
    data class SinglePoint(
        val latitude: Double,
        val longitude: Double,
        val zoom: Float
    ) : CameraTargetSpec()

    data class Bounds(
        val minLatitude: Double,
        val minLongitude: Double,
        val maxLatitude: Double,
        val maxLongitude: Double
    ) : CameraTargetSpec()
}

/**
 * Provides configurable OpenStreetMap-compatible MapLibre tile/style configuration
 * and runtime connectivity diagnostics without requiring any Google Maps API key.
 */
object MapsAvailability {

    private const val TAG = "CivicMaps"

    enum class MapLayerStyle {
        STREET,
        SATELLITE,
        HYBRID
    }

    private const val ESRI_WORLD_IMAGERY_URL =
        "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
    private const val ESRI_TRANSPORTATION_URL =
        "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Transportation/MapServer/tile/{z}/{y}/{x}"
    private const val ESRI_LABELS_URL =
        "https://server.arcgisonline.com/ArcGIS/rest/services/Reference/World_Boundaries_and_Places/MapServer/tile/{z}/{y}/{x}"

    fun isConfigured(): Boolean = isTileUrlConfigured(BuildConfig.OSM_TILE_URL)

    fun isTileUrlConfigured(rawUrl: String?): Boolean {
        val url = rawUrl?.trim().orEmpty()
        return url.startsWith("https://", ignoreCase = true) ||
            url.startsWith("http://", ignoreCase = true)
    }

    fun getTileUrlTemplate(): String =
        BuildConfig.OSM_TILE_URL.takeIf { isTileUrlConfigured(it) }
            ?: "https://tile.openstreetmap.org/{z}/{x}/{y}.png"

    fun getAttributionText(layerStyle: MapLayerStyle = MapLayerStyle.STREET): String =
        when (layerStyle) {
            MapLayerStyle.STREET ->
                BuildConfig.OSM_TILE_ATTRIBUTION.takeIf { it.isNotBlank() }
                    ?: "© OpenStreetMap contributors"
            MapLayerStyle.SATELLITE -> "© Esri, Maxar, Earthstar Geographics"
            MapLayerStyle.HYBRID -> "© Esri, Maxar • Reference © OpenStreetMap"
        }

    fun buildStyleJson(
        tileUrlTemplate: String = getTileUrlTemplate(),
        attribution: String = getAttributionText(MapLayerStyle.STREET),
        layerStyle: MapLayerStyle = MapLayerStyle.STREET
    ): String {
        val safeUrl = tileUrlTemplate
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        val safeAttr = attribution
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        return when (layerStyle) {
            MapLayerStyle.STREET -> """
                {
                  "version": 8,
                  "name": "CivicFix OSM Standard",
                  "sources": {
                    "osm-raster-tiles": {
                      "type": "raster",
                      "tiles": ["$safeUrl"],
                      "tileSize": 256,
                      "maxzoom": 19,
                      "attribution": "$safeAttr"
                    }
                  },
                  "layers": [
                    {
                      "id": "osm-background",
                      "type": "background",
                      "paint": {
                        "background-color": "#EEF2F6"
                      }
                    },
                    {
                      "id": "osm-raster-layer",
                      "type": "raster",
                      "source": "osm-raster-tiles",
                      "minzoom": 0,
                      "maxzoom": 22
                    }
                  ]
                }
            """.trimIndent()
            MapLayerStyle.SATELLITE -> """
                {
                  "version": 8,
                  "name": "CivicFix Satellite Imagery",
                  "sources": {
                    "esri-imagery-tiles": {
                      "type": "raster",
                      "tiles": ["$ESRI_WORLD_IMAGERY_URL"],
                      "tileSize": 256,
                      "maxzoom": 19,
                      "attribution": "© Esri, Maxar, Earthstar Geographics"
                    }
                  },
                  "layers": [
                    {
                      "id": "satellite-background",
                      "type": "background",
                      "paint": {
                        "background-color": "#0F172A"
                      }
                    },
                    {
                      "id": "satellite-raster-layer",
                      "type": "raster",
                      "source": "esri-imagery-tiles",
                      "minzoom": 0,
                      "maxzoom": 22
                    }
                  ]
                }
            """.trimIndent()
            MapLayerStyle.HYBRID -> """
                {
                  "version": 8,
                  "name": "CivicFix Hybrid Satellite + Roads",
                  "sources": {
                    "esri-imagery-tiles": {
                      "type": "raster",
                      "tiles": ["$ESRI_WORLD_IMAGERY_URL"],
                      "tileSize": 256,
                      "maxzoom": 19,
                      "attribution": "© Esri, Maxar, Earthstar Geographics"
                    },
                    "esri-transport-tiles": {
                      "type": "raster",
                      "tiles": ["$ESRI_TRANSPORTATION_URL"],
                      "tileSize": 256,
                      "maxzoom": 19
                    },
                    "esri-labels-tiles": {
                      "type": "raster",
                      "tiles": ["$ESRI_LABELS_URL"],
                      "tileSize": 256,
                      "maxzoom": 19
                    }
                  },
                  "layers": [
                    {
                      "id": "hybrid-background",
                      "type": "background",
                      "paint": {
                        "background-color": "#0F172A"
                      }
                    },
                    {
                      "id": "hybrid-imagery-layer",
                      "type": "raster",
                      "source": "esri-imagery-tiles",
                      "minzoom": 0,
                      "maxzoom": 22
                    },
                    {
                      "id": "hybrid-transport-layer",
                      "type": "raster",
                      "source": "esri-transport-tiles",
                      "minzoom": 0,
                      "maxzoom": 22
                    },
                    {
                      "id": "hybrid-labels-layer",
                      "type": "raster",
                      "source": "esri-labels-tiles",
                      "minzoom": 0,
                      "maxzoom": 22
                    }
                  ]
                }
            """.trimIndent()
        }
    }

    fun buildOpenStreetMapWebUri(lat: Double, lng: Double, zoom: Int = 17): Uri {
        return Uri.parse(
            String.format(
                Locale.US,
                "https://www.openstreetmap.org/?mlat=%.6f&mlon=%.6f#map=%d/%.6f/%.6f",
                lat,
                lng,
                zoom,
                lat,
                lng
            )
        )
    }

    fun isNetworkConnected(context: Context): Boolean {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(false)
    }

    fun verifyRuntimeConfiguration(context: Context): MapsRuntimeDiagnostics {
        val appContext = context.applicationContext
        val tileUrl = getTileUrlTemplate()
        val attribution = getAttributionText()
        val tileConfigValid = isTileUrlConfigured(tileUrl)
        val networkConnected = isNetworkConnected(appContext)

        val diagnostics = MapsRuntimeDiagnostics(
            packageName = appContext.packageName,
            tileUrlTemplate = tileUrl,
            attributionText = attribution,
            tileConfigValid = tileConfigValid,
            networkConnected = networkConnected
        )

        Log.i(
            TAG,
            "MapLibre OSM check pkg=${diagnostics.packageName} " +
                "tileConfigValid=${diagnostics.tileConfigValid} " +
                "network=${diagnostics.networkConnected}"
        )
        return diagnostics
    }
}

/**
 * Centralizes idempotent MapLibre Native initialization.
 */
object MapsSdkManager {

    private const val TAG = "CivicMaps"

    @Volatile
    var isInitialized: Boolean = false
        private set

    fun ensureInitialized(
        context: Context,
        onInitialized: ((success: Boolean) -> Unit)? = null
    ) {
        if (isInitialized) {
            onInitialized?.invoke(true)
            return
        }
        val ok = runCatching {
            MapLibre.getInstance(context.applicationContext)
            true
        }.onFailure { err ->
            Log.e(TAG, "MapLibre.getInstance failed", err)
        }.getOrDefault(false)

        isInitialized = ok
        onInitialized?.invoke(ok)
    }
}

/**
 * Pure JVM testable helpers for filtering valid backend GPS coordinates and computing map camera bounds.
 */
object MapOverlayHelper {

    private const val MIN_BOUND_DELTA = 0.0002

    fun filterValidPins(pins: List<MapPin>): List<MapPin> {
        return pins.filter { ValidationUtils.isValidCoordinates(it.latitude, it.longitude) }
    }

    fun filterValidHeatmapPoints(points: List<HeatmapDensityCell>): List<HeatmapDensityCell> {
        return points.filter { pt ->
            val lat = pt.effectiveLat
            val lng = pt.effectiveLng
            ValidationUtils.isValidCoordinates(lat, lng)
        }
    }

    fun computeMaxHeatmapWeight(points: List<HeatmapDensityCell>): Double {
        return points.maxOfOrNull { pt ->
            val raw = pt.intensity ?: pt.weight ?: pt.effectiveCount.toDouble()
            if (raw.isFinite() && raw > 0.0) raw else 0.0
        }?.coerceAtLeast(1.0) ?: 1.0
    }

    fun normalizeHeatmapIntensity(
        cell: HeatmapDensityCell,
        maxWeight: Double,
        minFloor: Double = 0.18
    ): Double {
        val safeMax = maxWeight.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
        val raw = cell.intensity
            ?: cell.weight?.let { it / safeMax }
            ?: (cell.effectiveCount.coerceAtLeast(1) / safeMax)
        val finite = if (raw.isFinite()) raw else minFloor
        return finite.coerceIn(minFloor, 1.0)
    }

    fun computeCameraTarget(points: List<Pair<Double, Double>>, singleZoom: Float = 13f): CameraTargetSpec? {
        val valid = points.filter { (lat, lng) -> ValidationUtils.isValidCoordinates(lat, lng) }
        if (valid.isEmpty()) return null
        if (valid.size == 1) {
            val (lat, lng) = valid.first()
            return CameraTargetSpec.SinglePoint(lat, lng, singleZoom)
        }

        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLng = Double.POSITIVE_INFINITY
        var maxLng = Double.NEGATIVE_INFINITY
        for ((lat, lng) in valid) {
            if (lat < minLat) minLat = lat
            if (lat > maxLat) maxLat = lat
            if (lng < minLng) minLng = lng
            if (lng > maxLng) maxLng = lng
        }

        if (abs(maxLat - minLat) < MIN_BOUND_DELTA && abs(maxLng - minLng) < MIN_BOUND_DELTA) {
            return CameraTargetSpec.SinglePoint(valid.first().first, valid.first().second, singleZoom)
        }
        return CameraTargetSpec.Bounds(minLat, minLng, maxLat, maxLng)
    }

    fun computeOverlaySignature(state: CivicMapUiState): Int {
        var result = state.showHeatmap.hashCode()
        result = 31 * result + (state.selectedPriority ?: "").hashCode()
        result = 31 * result + (state.selectedCategoryId ?: 0)
        result = 31 * result + (state.selectedStatus ?: "").hashCode()
        result = 31 * result + state.showPredictiveLayer.hashCode()
        result = 31 * result + state.showJurisdictionLayer.hashCode()
        result = 31 * result + (state.selectedJurisdictionId ?: 0)
        result = 31 * result + (state.selectedTimeframeDays ?: 0)
        result = 31 * result + state.pins.hashCode()
        result = 31 * result + (state.heatmap?.hashCode() ?: 0)
        result = 31 * result + state.predictiveHotspots.hashCode()
        result = 31 * result + state.jurisdictions.hashCode()
        return result
    }
}
