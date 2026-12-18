package com.example.fragments.citizen

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PointF
import android.view.MotionEvent
import android.widget.LinearLayout.LayoutParams
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.app.DatePickerDialog
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.activities.FeedIssueDetailActivity
import com.example.databinding.FragmentCivicMapBinding
import com.example.models.HeatmapData
import com.example.models.JurisdictionItem
import com.example.models.MapPin
import com.example.models.CivicLensGeometry
import com.example.models.CivicLensRequest
import com.example.models.CivicLensSurveyRequest
import com.example.models.PredictiveHotspotItem
import com.example.utils.CameraTargetSpec
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.MapOverlayHelper
import com.example.utils.MapsAvailability
import com.example.utils.MapsSdkManager
import com.example.utils.ValidationUtils
import com.example.viewmodels.CivicMapUiState
import com.example.viewmodels.CivicMapViewModel
import com.example.viewmodels.CivicLensViewModel
import com.google.android.gms.location.LocationServices
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import org.maplibre.geojson.LineString
import java.util.Locale
import java.text.SimpleDateFormat
import java.util.Calendar
import com.example.models.CivicLensReport

class CivicMapFragment : Fragment() {

    private var _binding: FragmentCivicMapBinding? = null
    private val binding get() = _binding!!

    private val viewModel: CivicMapViewModel by viewModels()
    private val civicLensViewModel: CivicLensViewModel by viewModels()
    private var mapLibreMap: MapLibreMap? = null
    private var mapStyle: Style? = null
    private var hasMapLoaded: Boolean = false
    private var isTileWarningVisible: Boolean = false
    private var lastRenderedOverlaySignature: Int? = null
    private var selectedComplaintId: Int? = null
    private var userLocationLatLng: LatLng? = null
    private var tileLoadTimeoutJob: Job? = null
    private var currentMapLayerStyle: MapsAvailability.MapLayerStyle = MapsAvailability.MapLayerStyle.STREET
    private enum class AreaMode { NONE, RECTANGLE }
    private var areaMode = AreaMode.NONE
    private var lastSelectionWasRectangle=false
    private var areaRing: MutableList<LatLng> = mutableListOf()
    private var rectStart: PointF? = null
    private var rectEnd: PointF? = null
    private var rectangleOverlay: View? = null
    private var civicLensSnackbar: Snackbar? = null
    private var reportDateFrom: String? = null
    private var reportDateTo: String? = null

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if (granted) {
            fetchAndFocusUserLocation(moveCamera = true)
        } else {
            _binding?.let {
                Snackbar.make(
                    it.root,
                    "Location permission denied. You can still pan and inspect civic issues on the map.",
                    Snackbar.LENGTH_SHORT
                ).show()
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        MapsSdkManager.ensureInitialized(requireContext())
        _binding = FragmentCivicMapBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.headerCivicMap, applyTop = true, applyBottom = false)

        binding.civicMapView.onCreate(savedInstanceState)
        syncControlsFromState(viewModel.uiState.value)
        initializeMapCanvas(binding.civicMapView)
        setupCivicLensEntry()
        viewLifecycleOwner.lifecycleScope.launch {
            civicLensViewModel.state.collect { state ->
                if (state.loading) civicLensSnackbar = Snackbar.make(binding.root, "Analysing selected area…", Snackbar.LENGTH_INDEFINITE).also { it.show() }
                else civicLensSnackbar?.dismiss()
                state.error?.let { Snackbar.make(binding.root, it, Snackbar.LENGTH_LONG).show() }
                state.report?.let { showCivicLensReport(it) }
            }
        }

        binding.btnMapRefresh.setOnClickListener {
            lastRenderedOverlaySignature = null
            if (mapLibreMap == null || mapStyle == null) {
                initializeMapCanvas(binding.civicMapView)
            }
            viewModel.loadData()
        }

        binding.btnMapMyLocation.setOnClickListener {
            requestOrFocusUserLocation()
        }

        binding.chipGroupMapMode.setOnCheckedStateChangeListener { _, checkedIds ->
            viewModel.setMode(heatmap = checkedIds.firstOrNull() == R.id.chipMapModeHeatmap)
        }

        binding.chipMapLayerWards.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setJurisdictionLayerVisible(isChecked)
        }

        binding.chipMapLayerPredictive.setOnCheckedChangeListener { _, isChecked ->
            viewModel.setPredictiveLayerVisible(isChecked)
        }

        binding.chipGroupMapStyle.setOnCheckedStateChangeListener { _, checkedIds ->
            val nextStyle = when (checkedIds.firstOrNull()) {
                R.id.chipMapStyleSatellite -> MapsAvailability.MapLayerStyle.SATELLITE
                R.id.chipMapStyleHybrid -> MapsAvailability.MapLayerStyle.HYBRID
                else -> MapsAvailability.MapLayerStyle.STREET
            }
            if (nextStyle != currentMapLayerStyle) {
                currentMapLayerStyle = nextStyle
                binding.tvMapAttribution.text = MapsAvailability.getAttributionText(nextStyle)
                mapLibreMap?.let { applyMapStyle(it, moveInitialCamera = false) }
            }
        }

        binding.chipGroupMapPriority.setOnCheckedStateChangeListener { _, checkedIds ->
            val priority = when (checkedIds.firstOrNull()) {
                R.id.chipMapPriCritical -> "Critical"
                R.id.chipMapPriHigh -> "High"
                R.id.chipMapPriMedium -> "Medium"
                R.id.chipMapPriLow -> "Low"
                else -> null
            }
            viewModel.setPriorityFilter(priority)
        }

        binding.chipMapFilterCategory.setOnClickListener { showCategoryFilterDialog() }
        binding.chipMapFilterStatus.setOnClickListener { showStatusFilterDialog() }
        binding.chipMapFilterWard.setOnClickListener { showWardFilterDialog() }
        binding.chipMapFilterTimeframe.setOnClickListener { showTimeframeFilterDialog() }

        binding.chipMapFilterClear.setOnClickListener {
            selectedComplaintId = null
            lastRenderedOverlaySignature = null
            viewModel.clearAllFilters()
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { render(it) }
            }
        }
    }

    private fun initializeMapCanvas(mapView: MapView) {
        val ctx = context ?: return
        val diagnostics = MapsAvailability.verifyRuntimeConfiguration(ctx)
        binding.tvMapAttribution.text = diagnostics.attributionText

        if (!diagnostics.tileConfigValid) {
            binding.tvMapUnconfiguredBanner.isVisible = true
            binding.tvMapUnconfiguredBanner.text = getString(R.string.map_unconfigured_banner)
        } else {
            binding.tvMapUnconfiguredBanner.isVisible = false
        }

        if (!MapsSdkManager.isInitialized) {
            MapsSdkManager.ensureInitialized(ctx)
        }
        if (!MapsSdkManager.isInitialized) {
            showDiagnosticBanner(getString(R.string.map_error_sdk_init))
            return
        }

        if (!diagnostics.networkConnected) {
            showDiagnosticBanner(getString(R.string.map_error_offline))
        } else {
            isTileWarningVisible = false
            binding.tvMapDiagnosticBanner.isVisible = false
        }

        startTileLoadTimeoutWatchdog()

        mapView.addOnDidFailLoadingMapListener { errorMsg ->
            Log.w(TAG, "MapLibre did fail loading map tiles: $errorMsg")
            if (isAdded && _binding != null) {
                showDiagnosticBanner(getString(R.string.map_error_tiles_load))
            }
        }

        mapView.addOnDidFinishLoadingMapListener {
            hasMapLoaded = true
            tileLoadTimeoutJob?.cancel()
            if (isAdded && _binding != null) {
                isTileWarningVisible = false
                updateDiagnosticBannerVisibility(viewModel.uiState.value)
            }
        }

        mapView.getMapAsync { map ->
            if (!isAdded || _binding == null) return@getMapAsync
            mapLibreMap = map
            configureMapSettings(map)
            attachMapClickListener(map)
            applyMapStyle(map, moveInitialCamera = true)
        }
    }

    private fun applyMapStyle(map: MapLibreMap, moveInitialCamera: Boolean) {
        val styleJson = MapsAvailability.buildStyleJson(layerStyle = currentMapLayerStyle)
        runCatching {
            map.setStyle(Style.Builder().fromJson(styleJson)) { style ->
                if (!isAdded || _binding == null) return@setStyle
                runCatching {
                    mapStyle = style
                    hasMapLoaded = true
                    tileLoadTimeoutJob?.cancel()
                    setupMapSourcesAndLayers(style)
                    if (moveInitialCamera) {
                        map.cameraPosition = CameraPosition.Builder()
                            .target(LatLng(DEFAULT_LAT, DEFAULT_LNG))
                            .zoom(11.5)
                            .build()
                    }
                    lastRenderedOverlaySignature = null
                    renderMapOverlays(viewModel.uiState.value, animateCamera = moveInitialCamera)
                    if (hasLocationPermission()) {
                        fetchAndFocusUserLocation(moveCamera = false)
                    }
                }.onFailure { err ->
                    Log.e(TAG, "MapLibre style setup failed", err)
                    if (isAdded && _binding != null) {
                        showDiagnosticBanner(getString(R.string.map_error_tiles_load))
                    }
                }
            }
        }.onFailure { err ->
            Log.e(TAG, "MapLibre setStyle failed", err)
            if (isAdded && _binding != null) {
                showDiagnosticBanner(getString(R.string.map_error_tiles_load))
            }
        }
    }

    private fun configureMapSettings(map: MapLibreMap) {
        map.uiSettings.apply {
            isZoomGesturesEnabled = true
            isScrollGesturesEnabled = true
            isRotateGesturesEnabled = true
            isTiltGesturesEnabled = false
            isCompassEnabled = true
            isAttributionEnabled = false // Displayed cleanly in dedicated attribution pill
            isLogoEnabled = false
        }
    }

    private fun setupMapSourcesAndLayers(style: Style) {
        if (style.getSource(CIVIC_LENS_SOURCE) == null) style.addSource(GeoJsonSource(CIVIC_LENS_SOURCE))
        if (style.getLayer(CIVIC_LENS_FILL) == null) style.addLayer(FillLayer(CIVIC_LENS_FILL, CIVIC_LENS_SOURCE).withProperties(PropertyFactory.fillColor("#14B8A6"), PropertyFactory.fillOpacity(0.22f)))
        if (style.getLayer(CIVIC_LENS_LINE) == null) style.addLayer(LineLayer(CIVIC_LENS_LINE, CIVIC_LENS_SOURCE).withProperties(PropertyFactory.lineColor("#0F766E"), PropertyFactory.lineWidth(3f), PropertyFactory.lineOpacity(0.95f)))
        if (style.getSource(WARD_SOURCE_ID) == null) {
            style.addSource(GeoJsonSource(WARD_SOURCE_ID))
        }
        if (style.getLayer(WARD_FILL_LAYER_ID) == null) {
            style.addLayer(
                FillLayer(WARD_FILL_LAYER_ID, WARD_SOURCE_ID).withProperties(
                    PropertyFactory.fillColor(Expression.get("fillColor")),
                    PropertyFactory.fillOpacity(0.14f)
                )
            )
        }
        if (style.getLayer(WARD_LINE_LAYER_ID) == null) {
            style.addLayer(
                LineLayer(WARD_LINE_LAYER_ID, WARD_SOURCE_ID).withProperties(
                    PropertyFactory.lineColor(Expression.get("strokeColor")),
                    PropertyFactory.lineWidth(2.0f),
                    PropertyFactory.lineOpacity(0.75f)
                )
            )
        }

        if (style.getSource(HEATMAP_SOURCE_ID) == null) {
            style.addSource(GeoJsonSource(HEATMAP_SOURCE_ID))
        }
        // Use GPU-safe dual-ring blurred CircleLayers instead of native float-FBO HeatmapLayer
        // to avoid MapLibre RenderThread GL/SIGSEGV crashes across mobile GPU drivers while preserving thermal glow.
        if (style.getLayer(HEATMAP_LAYER_ID) == null) {
            style.addLayer(
                CircleLayer(HEATMAP_LAYER_ID, HEATMAP_SOURCE_ID).withProperties(
                    PropertyFactory.circleRadius(Expression.get("glowRadius")),
                    PropertyFactory.circleColor(Expression.get("color")),
                    PropertyFactory.circleBlur(0.88f),
                    PropertyFactory.circleOpacity(0.42f)
                )
            )
        }
        if (style.getLayer(HEATMAP_CIRCLE_LAYER_ID) == null) {
            style.addLayer(
                CircleLayer(HEATMAP_CIRCLE_LAYER_ID, HEATMAP_SOURCE_ID).withProperties(
                    PropertyFactory.circleRadius(Expression.get("radius")),
                    PropertyFactory.circleColor(Expression.get("color")),
                    PropertyFactory.circleOpacity(0.68f),
                    PropertyFactory.circleStrokeWidth(1.5f),
                    PropertyFactory.circleStrokeColor(Expression.get("strokeColor"))
                )
            )
        }

        if (style.getSource(PREDICTIVE_SOURCE_ID) == null) {
            style.addSource(GeoJsonSource(PREDICTIVE_SOURCE_ID))
        }
        if (style.getLayer(PREDICTIVE_LAYER_ID) == null) {
            style.addLayer(
                CircleLayer(PREDICTIVE_LAYER_ID, PREDICTIVE_SOURCE_ID).withProperties(
                    PropertyFactory.circleRadius(Expression.get("radius")),
                    PropertyFactory.circleColor(Expression.get("color")),
                    PropertyFactory.circleOpacity(0.30f),
                    PropertyFactory.circleStrokeWidth(2.0f),
                    PropertyFactory.circleStrokeColor("#7C3AED")
                )
            )
        }

        if (style.getSource(PIN_SOURCE_ID) == null) {
            style.addSource(GeoJsonSource(PIN_SOURCE_ID))
        }
        if (style.getLayer(PIN_HALO_LAYER_ID) == null) {
            style.addLayer(
                CircleLayer(PIN_HALO_LAYER_ID, PIN_SOURCE_ID).withProperties(
                    PropertyFactory.circleRadius(Expression.get("haloRadius")),
                    PropertyFactory.circleColor(Expression.get("haloColor")),
                    PropertyFactory.circleOpacity(0.35f)
                )
            )
        }
        if (style.getLayer(PIN_LAYER_ID) == null) {
            style.addLayer(
                CircleLayer(PIN_LAYER_ID, PIN_SOURCE_ID).withProperties(
                    PropertyFactory.circleRadius(Expression.get("radius")),
                    PropertyFactory.circleColor(Expression.get("color")),
                    PropertyFactory.circleStrokeWidth(Expression.get("strokeWidth")),
                    PropertyFactory.circleStrokeColor(Expression.get("strokeColor"))
                )
            )
        }

        if (style.getSource(USER_LOCATION_SOURCE_ID) == null) {
            style.addSource(GeoJsonSource(USER_LOCATION_SOURCE_ID))
        }
        if (style.getLayer(USER_LOCATION_LAYER_ID) == null) {
            style.addLayer(
                CircleLayer(USER_LOCATION_LAYER_ID, USER_LOCATION_SOURCE_ID).withProperties(
                    PropertyFactory.circleRadius(7.5f),
                    PropertyFactory.circleColor("#2563EB"),
                    PropertyFactory.circleStrokeWidth(2.5f),
                    PropertyFactory.circleStrokeColor("#FFFFFF")
                )
            )
        }
    }

    private fun attachMapClickListener(map: MapLibreMap) {
        map.addOnMapClickListener { latLng ->
            if (areaMode == AreaMode.RECTANGLE) return@addOnMapClickListener true
            val pointF: PointF = map.projection.toScreenLocation(latLng)

            val pinFeatures = map.queryRenderedFeatures(pointF, PIN_LAYER_ID)
            val tappedPinFeature = pinFeatures.firstOrNull()
            if (tappedPinFeature != null && tappedPinFeature.hasProperty("complaint_id")) {
                val cid = tappedPinFeature.getNumberProperty("complaint_id").toInt()
                val pin = viewModel.uiState.value.pins.firstOrNull { it.complaintId == cid }
                if (pin != null) {
                    selectedComplaintId = cid
                    updatePinsGeoJson(viewModel.uiState.value.pins)
                    showPinPreviewDialog(pin)
                    return@addOnMapClickListener true
                }
            }

            val predFeatures = map.queryRenderedFeatures(pointF, PREDICTIVE_LAYER_ID)
            val tappedPred = predFeatures.firstOrNull()
            if (tappedPred != null && tappedPred.hasProperty("area_name")) {
                val area = tappedPred.getStringProperty("area_name")
                val level = tappedPred.getStringProperty("risk_level")
                val score = tappedPred.getNumberProperty("risk_score")
                val action = tappedPred.getStringProperty("recommended_action")
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("Predicted Risk Zone: $area")
                    .setMessage(
                        buildString {
                            append("Risk Level: $level (Score: ${String.format(Locale.US, "%.1f", score.toDouble())})")
                            if (!action.isNullOrBlank()) {
                                append("\n\nPreventive Recommendation:\n$action")
                            }
                        }
                    )
                    .setPositiveButton("Close", null)
                    .show()
                return@addOnMapClickListener true
            }

            false
        }
    }

    private fun setupCivicLensEntry() {
        binding.btnCivicLensEntry.setOnClickListener { chooseAreaSelectionMode() }
    }

    private fun chooseAreaSelectionMode() {
        areaRing.clear(); rectStart = null; rectEnd = null; areaMode = AreaMode.RECTANGLE
        enableRectangleCapture()
        showRectangleControls()
        Snackbar.make(binding.root, "Drag across the map to select a rectangle.", Snackbar.LENGTH_LONG).show()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun enableRectangleCapture() {
        val mapView = binding.civicMapView
        mapView.setOnTouchListener { _, event ->
            if (areaMode != AreaMode.RECTANGLE) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { rectStart = PointF(event.x, event.y); rectEnd = rectStart; renderRectangleOverlay(); true }
                MotionEvent.ACTION_MOVE -> { rectEnd = PointF(event.x, event.y); renderRectangleOverlay(); true }
                MotionEvent.ACTION_UP -> {
                    rectEnd = PointF(event.x, event.y); renderRectangleOverlay()
                    val start = rectStart; val end = rectEnd
                    if (start != null && end != null && kotlin.math.abs(start.x-end.x)>24 && kotlin.math.abs(start.y-end.y)>24) {
                        val a = mapLibreMap?.projection?.fromScreenLocation(PointF(start.x, start.y))
                        val b = mapLibreMap?.projection?.fromScreenLocation(PointF(end.x, end.y))
                        if (a != null && b != null) areaRing = mutableListOf(LatLng(a.latitude,a.longitude),LatLng(a.latitude,b.longitude),LatLng(b.latitude,b.longitude),LatLng(b.latitude,a.longitude),LatLng(a.latitude,a.longitude))
                        areaMode = AreaMode.NONE; lastSelectionWasRectangle=true; mapView.setOnTouchListener(null); renderAreaBoundary(); showRectangleControls()
                    }
                    true
                }
                else -> true
            }
        }
    }

    private fun renderRectangleOverlay() {
        renderAreaBoundary()
    }

    private fun renderAreaBoundary() {
        val map = mapLibreMap ?: return
        val style = mapStyle ?: return
        val ring = if (areaMode == AreaMode.RECTANGLE && rectStart != null && rectEnd != null) {
                val a = map.projection.fromScreenLocation(rectStart!!); val b = map.projection.fromScreenLocation(rectEnd!!)
                listOf(LatLng(a.latitude,a.longitude),LatLng(a.latitude,b.longitude),LatLng(b.latitude,b.longitude),LatLng(b.latitude,a.longitude),LatLng(a.latitude,a.longitude))
            } else emptyList()
        val source = style.getSourceAs<GeoJsonSource>(CIVIC_LENS_SOURCE) ?: GeoJsonSource(CIVIC_LENS_SOURCE).also { style.addSource(it) }
        if (ring.size >= 4) {
            val points = ring.map { Point.fromLngLat(it.longitude,it.latitude) }
            source.setGeoJson(Feature.fromGeometry(Polygon.fromLngLats(listOf(points))))
        } else if(ring.size>=2) {
            source.setGeoJson(Feature.fromGeometry(LineString.fromLngLats(ring.map{Point.fromLngLat(it.longitude,it.latitude)})))
        } else source.setGeoJson(FeatureCollection.fromFeatures(emptyList()))
    }

    private fun showRectangleControls() {
        binding.layoutMapResultsContainer.findViewWithTag<View>("civic_lens_controls")?.let { binding.layoutMapResultsContainer.removeView(it) }
        if (areaMode == AreaMode.NONE && areaRing.size < 4) return
        val bar = LinearLayout(requireContext()).apply { tag = "civic_lens_controls"; orientation = LinearLayout.HORIZONTAL }
        fun add(label: String, action: () -> Unit) { bar.addView(MaterialButton(requireContext()).apply { text=label; setOnClickListener { action() } }, LayoutParams(0,LayoutParams.WRAP_CONTENT,1f)) }
        if(areaMode==AreaMode.NONE&&lastSelectionWasRectangle&&areaRing.size>=4) add("ADJUST") { areaRing.clear();areaMode=AreaMode.RECTANGLE;enableRectangleCapture();showRectangleControls() }
        add("CLEAR") { areaRing.clear(); areaMode=AreaMode.NONE; rectStart=null;rectEnd=null; renderAreaBoundary(); binding.civicMapView.setOnTouchListener(null); bar.parent?.let { (it as android.view.ViewGroup).removeView(bar) } }
        add("CANCEL") { areaRing.clear();areaMode=AreaMode.NONE;rectStart=null;rectEnd=null; binding.civicMapView.setOnTouchListener(null); renderAreaBoundary();showRectangleControls() }
        if(areaMode==AreaMode.NONE&&areaRing.size>=4) add("ANALYSE AREA") { chooseReportPeriod() }
        binding.layoutMapResultsContainer.addView(bar, LayoutParams(-1,LayoutParams.WRAP_CONTENT))
    }

    private fun analyzeSelectedArea() {
        if(areaRing.size<4){Snackbar.make(binding.root,"Select and confirm an area first.",Snackbar.LENGTH_SHORT).show();return}
        val coords=areaRing.map { listOf(it.longitude,it.latitude) }
        civicLensViewModel.analyze(CivicLensRequest(CivicLensGeometry(coordinates=listOf(coords)),reportDateFrom,reportDateTo))
    }

    private fun chooseReportPeriod() {
        MaterialAlertDialogBuilder(requireContext()).setTitle("Reporting period")
            .setItems(arrayOf("All available records", "Last 30 days", "Last 3 months", "Last 6 months", "Last 12 months", "Custom date range")) { _, choice ->
                val end=Calendar.getInstance(); val start=end.clone() as Calendar
                when(choice){
                    0->{reportDateFrom=null;reportDateTo=null;analyzeSelectedArea()}
                    1->{start.add(Calendar.DAY_OF_YEAR,-30); setPeriod(start,end)}
                    2->{start.add(Calendar.MONTH,-3); setPeriod(start,end)}
                    3->{start.add(Calendar.MONTH,-6); setPeriod(start,end)}
                    4->{start.add(Calendar.MONTH,-12); setPeriod(start,end)}
                    else->pickCustomStart()
                }
            }.setNegativeButton("Cancel",null).show()
    }

    private fun setPeriod(start:Calendar,end:Calendar){
        val f=SimpleDateFormat("yyyy-MM-dd",Locale.US);reportDateFrom=f.format(start.time);reportDateTo=f.format(end.time);analyzeSelectedArea()
    }
    private fun pickCustomStart(){
        val now=Calendar.getInstance();DatePickerDialog(requireContext(),{_,y,m,d->
            val start=Calendar.getInstance().apply{set(y,m,d,0,0,0)}
            DatePickerDialog(requireContext(),{_,ey,em,ed->val end=Calendar.getInstance().apply{set(ey,em,ed,0,0,0)};if(end.before(start)){Snackbar.make(binding.root,"End date must follow start date.",Snackbar.LENGTH_LONG).show()}else setPeriod(start,end)},now.get(Calendar.YEAR),now.get(Calendar.MONTH),now.get(Calendar.DAY_OF_MONTH)).show()
        },now.get(Calendar.YEAR),now.get(Calendar.MONTH),now.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun showCivicLensReport(report: CivicLensReport) {
        val s=report.score; val w=report.work; val sat=report.satisfaction; val e=report.efficiency; val q=report.quality
        val details=buildString {
            append(if(s.value==null) "Overall score: Insufficient data\n" else "Overall Civic Performance: ${s.value.toInt()}/100\n")
            append("Formula: ${s.formula}\nRecords: ${s.coverage["complaints"] ?: w.total} complaints; ${sat.ratingsCount} ratings\n\n")
            append("WORK\nReceived ${w.total} · Resolved ${w.resolved} · Pending ${w.pending} · Ongoing ${w.ongoing} · Overdue ${w.overdue}\nResolution: ${w.resolutionPercentage?.let { "%.1f%%".format(it) } ?: "Insufficient data"}\n\n")
            append("EFFICIENCY\nAverage: ${e.averageHours?.let { "%.1f hours".format(it) } ?: "Insufficient data"} · Median: ${e.medianHours?.let { "%.1f hours".format(it) } ?: "Insufficient data"}\nOn-time: ${e.withinDeadlinePercentage?.let { "%.1f%%".format(it) } ?: "Insufficient data"}\n\n")
            append("QUALITY\nReopened: ${q.reopened} · Repeated: ${q.repeatedComplaints} · Feedback comments: ${q.feedbackCount}\n\n")
            append("PUBLIC SATISFACTION\n${sat.averageRating?.let { "Average rating %.1f/5".format(it) } ?: "Insufficient data"}; ${sat.ratingsCount} participating users. Locality surveys: ${sat.localitySurveys ?: "unavailable"}.\n\n")
            append("DEPARTMENT PERFORMANCE\n")
            (report.accountability["departments"] as? List<*>)?.forEach { row -> append("$row\n") }
            append("\nCOMPLAINT DISTRIBUTION\n")
            (report.distribution["categories"] as? List<*>)?.forEach { row -> append("$row\n") }
            append("\nEVIDENCE\n")
            report.evidence.take(30).forEach { append("${it.complaintReference} · ${it.status} · ${it.category ?: "Category unavailable"} · ${it.department ?: "Unassigned"}${if(it.hasResolutionEvidence) " · resolution evidence" else ""}\n") }
            if(report.evidence.isEmpty()) append("No complaints in selected area and reporting period.\n")
            append("\nHistorical comparison: ${report.trend["direction"]?.let { "$it; resolution percentage change ${report.trend["resolution_percentage_change"]}%" } ?: (report.trend["message"] ?: "Insufficient historical records.")}")
        }
        val ctx=requireContext()
        val content=LinearLayout(ctx).apply{orientation=LinearLayout.VERTICAL;setPadding(24,8,24,8)}
        val scoreText=if(s.value==null) "INSUFFICIENT DATA" else "${s.value.toInt()} / 100"
        content.addView(TextView(ctx).apply{text=scoreText;textSize=26f;setTextColor(android.graphics.Color.rgb(15,118,110));setPadding(0,8,0,8)})
        fun metric(label:String,value:Double?,count:Int?=null){
            content.addView(TextView(ctx).apply{text=if(value==null) "$label · Insufficient data" else "$label · ${"%.1f".format(value)}%${count?.let{" ($it responses)"}?:""}";textSize=14f})
            val bar=ProgressBar(ctx,null,android.R.attr.progressBarStyleHorizontal).apply{max=100;progress=(value?:0.0).toInt().coerceIn(0,100)}
            content.addView(bar,LayoutParams(-1,12))
        }
        metric("Resolution",w.resolutionPercentage)
        metric("Efficiency",e.withinDeadlinePercentage)
        metric("Work quality",q.qualityScore)
        metric("Public satisfaction",sat.averageRating?.times(20),sat.ratingsCount)
        content.addView(TextView(ctx).apply{text="Received ${w.total}   ·   Completed ${w.resolved}\nPending ${w.pending}   ·   Overdue ${w.overdue}";textSize=15f;setPadding(0,12,0,12)})
        val disclosure=TextView(ctx).apply{text="Show detailed evidence, department comparison and coverage ▾";textSize=15f;setTextColor(android.graphics.Color.rgb(15,118,110));setPadding(0,10,0,8)}
        val detailView=TextView(ctx).apply{text=details;textSize=13f;visibility=View.GONE}
        disclosure.setOnClickListener{detailView.visibility=if(detailView.visibility==View.VISIBLE)View.GONE else View.VISIBLE}
        content.addView(disclosure);content.addView(detailView)
        val scroll=ScrollView(ctx).apply{addView(content);layoutParams=LayoutParams(-1,(resources.displayMetrics.density*500).toInt())}
        val builder=MaterialAlertDialogBuilder(ctx).setTitle("CivicLens Area Report")
            .setView(scroll).setPositiveButton("Share report") { _, _ ->
                val intent=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,"CivicLens Area Report\n$details")
                startActivity(Intent.createChooser(intent,"Share CivicLens report"))
            }.setNegativeButton("Close",null)
        if(com.example.network.ApiClient.getSessionManager().getCachedUser()?.role=="citizen") builder.setNeutralButton("Rate this area") { _,_->showAreaSurveyDialog() }
        builder.show()
    }

    private fun showAreaSurveyDialog(){
        val ctx=requireContext(); val wrap=LinearLayout(ctx).apply{orientation=LinearLayout.VERTICAL;setPadding(28,8,28,0)}
        fun rating(label:String):android.widget.RatingBar{wrap.addView(TextView(ctx).apply{text=label});return android.widget.RatingBar(ctx).apply{numStars=5;stepSize=1f;rating=0f;wrap.addView(this)}}
        val service=rating("Overall locality services");val response=rating("Department responses");val quality=rating("Quality of completed work")
        MaterialAlertDialogBuilder(ctx).setTitle("Your locality feedback").setMessage("Ratings reflect participating CivicFix users, not the entire population.").setView(wrap)
            .setPositiveButton("Submit") { _,_->
                val centerLat=areaRing.dropLast(1).map{it.latitude}.average();val centerLng=areaRing.dropLast(1).map{it.longitude}.average()
                if(service.rating<1f)Snackbar.make(binding.root,"Rate overall locality services to submit.",Snackbar.LENGTH_LONG).show()
                else civicLensViewModel.submitSurvey(CivicLensSurveyRequest(centerLat,centerLng,service.rating.toInt(),response.rating.toInt().takeIf{it>0}?:service.rating.toInt(),quality.rating.toInt().takeIf{it>0}?:service.rating.toInt()))
            }.setNegativeButton("Cancel",null).show()
    }

    private fun showPinPreviewDialog(pin: MapPin) {
        val message = buildString {
            append("${pin.complaintReference} • ${pin.status}\n")
            if (pin.category.isNotBlank()) append("Category: ${pin.category}\n")
            pin.priority?.let { append("Priority: ${it.uppercase(Locale.US)}\n") }
            pin.locality?.takeIf { it.isNotBlank() }?.let { append("Locality: $it\n") }
            append("Supporters: ${pin.supporterCount}\n")
            append("GPS: ${String.format(Locale.US, "%.5f, %.5f", pin.latitude, pin.longitude)}")
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(pin.title.ifBlank { pin.complaintReference })
            .setMessage(message)
            .setPositiveButton(R.string.map_view_issue) { _, _ ->
                startActivity(FeedIssueDetailActivity.createIntent(requireContext(), pin.complaintId))
            }
            .setNeutralButton(R.string.map_open_external) { _, _ ->
                openExternalMap(pin.latitude, pin.longitude)
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun startTileLoadTimeoutWatchdog() {
        tileLoadTimeoutJob?.cancel()
        tileLoadTimeoutJob = viewLifecycleOwner.lifecycleScope.launch {
            delay(TILE_LOAD_TIMEOUT_MS)
            if (!hasMapLoaded && isAdded && _binding != null) {
                showDiagnosticBanner(getString(R.string.map_error_tiles_load))
            }
        }
    }

    private fun showDiagnosticBanner(message: String) {
        isTileWarningVisible = true
        _binding?.tvMapDiagnosticBanner?.apply {
            text = message
            isVisible = true
        }
    }

    private fun updateDiagnosticBannerVisibility(state: CivicMapUiState) {
        val banner = _binding?.tvMapDiagnosticBanner ?: return
        when {
            !state.errorMessage.isNullOrBlank() -> {
                banner.text = state.errorMessage
                banner.isVisible = true
            }
            isTileWarningVisible -> {
                banner.isVisible = true
            }
            else -> {
                banner.isVisible = false
            }
        }
    }

    private fun hasLocationPermission(): Boolean {
        val ctx = context ?: return false
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun requestOrFocusUserLocation() {
        if (hasLocationPermission()) {
            fetchAndFocusUserLocation(moveCamera = true)
        } else {
            locationPermissionLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun fetchAndFocusUserLocation(moveCamera: Boolean) {
        val act = activity ?: return
        LocationServices.getFusedLocationProviderClient(act).lastLocation
            .addOnSuccessListener { loc ->
                if (!isAdded || _binding == null || loc == null) return@addOnSuccessListener
                if (!ValidationUtils.isValidCoordinates(loc.latitude, loc.longitude)) return@addOnSuccessListener
                val target = LatLng(loc.latitude, loc.longitude)
                userLocationLatLng = target
                mapStyle?.getSourceAs<GeoJsonSource>(USER_LOCATION_SOURCE_ID)?.setGeoJson(
                    FeatureCollection.fromFeatures(listOf(Feature.fromGeometry(Point.fromLngLat(loc.longitude, loc.latitude))))
                )
                if (moveCamera) {
                    mapLibreMap?.animateCamera(CameraUpdateFactory.newLatLngZoom(target, 14.5))
                }
            }
    }

    private fun showCategoryFilterDialog() {
        val categories = viewModel.uiState.value.categories
        val labels = mutableListOf(getString(R.string.map_filter_category_all))
        categories.forEach { labels.add(it.categoryName) }
        val currentIdx = viewModel.uiState.value.selectedCategoryId?.let { id ->
            val idx = categories.indexOfFirst { it.id == id }
            if (idx >= 0) idx + 1 else 0
        } ?: 0

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.map_filter_category_all)
            .setSingleChoiceItems(labels.toTypedArray(), currentIdx) { dialog, which ->
                if (which == 0) {
                    viewModel.setCategoryFilter(null, null)
                } else {
                    val chosen = categories.getOrNull(which - 1)
                    viewModel.setCategoryFilter(chosen?.id, chosen?.categoryName)
                }
                dialog.dismiss()
            }
            .show()
    }

    private fun showStatusFilterDialog() {
        val statusOptions = listOf(
            null to getString(R.string.map_filter_status_all),
            "Pending" to "Pending",
            "Verified" to "Verified",
            "Assigned" to "Assigned",
            "In Progress" to "In Progress",
            "Resolved" to "Resolved",
            "Closed" to "Closed",
            "Escalated" to "Escalated",
            "Rejected" to "Rejected"
        )
        val currentIdx = statusOptions.indexOfFirst { it.first == viewModel.uiState.value.selectedStatus }
            .coerceAtLeast(0)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.map_filter_status_all)
            .setSingleChoiceItems(statusOptions.map { it.second }.toTypedArray(), currentIdx) { dialog, which ->
                viewModel.setStatusFilter(statusOptions.getOrNull(which)?.first)
                dialog.dismiss()
            }
            .show()
    }

    private fun showWardFilterDialog() {
        val wards = viewModel.uiState.value.jurisdictions
        val labels = mutableListOf(getString(R.string.map_filter_ward_all))
        wards.forEach { labels.add(it.displayLabel) }
        val currentIdx = viewModel.uiState.value.selectedJurisdictionId?.let { id ->
            val idx = wards.indexOfFirst { it.id == id }
            if (idx >= 0) idx + 1 else 0
        } ?: 0

        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.map_filter_ward_all)
            .setSingleChoiceItems(labels.toTypedArray(), currentIdx) { dialog, which ->
                if (which == 0) {
                    viewModel.setJurisdictionFilter(null, null)
                } else {
                    val chosen = wards.getOrNull(which - 1)
                    viewModel.setJurisdictionFilter(chosen?.id, chosen?.name)
                }
                dialog.dismiss()
            }
            .show()
    }

    private fun showTimeframeFilterDialog() {
        val options = listOf(
            null to getString(R.string.map_filter_timeframe_all),
            7 to "Last 7 days",
            30 to "Last 30 days",
            90 to "Last 90 days",
            365 to "Last 1 year"
        )
        val currentIdx = options.indexOfFirst { it.first == viewModel.uiState.value.selectedTimeframeDays }
            .coerceAtLeast(0)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.map_filter_timeframe_all)
            .setSingleChoiceItems(options.map { it.second }.toTypedArray(), currentIdx) { dialog, which ->
                viewModel.setTimeframeDays(options.getOrNull(which)?.first)
                dialog.dismiss()
            }
            .show()
    }

    private fun syncControlsFromState(state: CivicMapUiState) {
        val modeId = if (state.showHeatmap) R.id.chipMapModeHeatmap else R.id.chipMapModePins
        if (binding.chipGroupMapMode.checkedChipId != modeId) {
            binding.chipGroupMapMode.check(modeId)
        }
        if (binding.chipMapLayerWards.isChecked != state.showJurisdictionLayer) {
            binding.chipMapLayerWards.isChecked = state.showJurisdictionLayer
        }
        if (binding.chipMapLayerPredictive.isChecked != state.showPredictiveLayer) {
            binding.chipMapLayerPredictive.isChecked = state.showPredictiveLayer
        }
        val priorityId = when (state.selectedPriority?.lowercase(Locale.US)) {
            "critical" -> R.id.chipMapPriCritical
            "high" -> R.id.chipMapPriHigh
            "medium" -> R.id.chipMapPriMedium
            "low" -> R.id.chipMapPriLow
            else -> R.id.chipMapPriAll
        }
        if (binding.chipGroupMapPriority.checkedChipId != priorityId) {
            binding.chipGroupMapPriority.check(priorityId)
        }
    }

    private fun render(state: CivicMapUiState) {
        syncControlsFromState(state)
        binding.progressCivicMap.isVisible = state.isLoading
        updateDiagnosticBannerVisibility(state)

        binding.chipMapFilterCategory.text = state.selectedCategoryName?.let { "Cat: $it" }
            ?: getString(R.string.map_filter_category_all)
        binding.chipMapFilterStatus.text = state.selectedStatus?.let { "Status: $it" }
            ?: getString(R.string.map_filter_status_all)
        binding.chipMapFilterWard.text = state.selectedJurisdictionName?.let { "Ward: $it" }
            ?: getString(R.string.map_filter_ward_all)
        binding.chipMapFilterTimeframe.text = state.selectedTimeframeDays?.let { "Last ${it}d" }
            ?: getString(R.string.map_filter_timeframe_all)

        renderMapOverlays(state, animateCamera = true)

        binding.layoutMapResultsContainer.removeAllViews()
        if (state.showHeatmap) {
            renderHeatmapList(state.heatmap)
        } else {
            renderPinsList(state.pins)
        }
    }

    private fun renderMapOverlays(state: CivicMapUiState, animateCamera: Boolean) {
        val map = mapLibreMap ?: return
        val style = mapStyle ?: return
        if (!style.isFullyLoaded) return

        val signature = MapOverlayHelper.computeOverlaySignature(state)
        if (lastRenderedOverlaySignature == signature) return

        runCatching {
            // Toggle layer visibility cleanly
            setLayerVisible(style, WARD_FILL_LAYER_ID, state.showJurisdictionLayer)
            setLayerVisible(style, WARD_LINE_LAYER_ID, state.showJurisdictionLayer)
            setLayerVisible(style, HEATMAP_LAYER_ID, state.showHeatmap)
            setLayerVisible(style, HEATMAP_CIRCLE_LAYER_ID, state.showHeatmap)
            setLayerVisible(style, PIN_HALO_LAYER_ID, !state.showHeatmap)
            setLayerVisible(style, PIN_LAYER_ID, !state.showHeatmap)
            setLayerVisible(style, PREDICTIVE_LAYER_ID, state.showPredictiveLayer)

            if (state.showJurisdictionLayer) {
                updateWardGeoJson(style, state.jurisdictions, state.selectedJurisdictionId)
            }
            if (state.showPredictiveLayer) {
                updatePredictiveGeoJson(style, state.predictiveHotspots)
            }

            val cameraPoints = mutableListOf<Pair<Double, Double>>()
            if (state.showHeatmap) {
                val validPoints = MapOverlayHelper.filterValidHeatmapPoints(
                    state.heatmap?.geographicDensity.orEmpty()
                )
                val maxScore = MapOverlayHelper.computeMaxHeatmapWeight(validPoints)

                val heatFeatures = validPoints.mapNotNull { pt ->
                    val lat = pt.effectiveLat ?: return@mapNotNull null
                    val lng = pt.effectiveLng ?: return@mapNotNull null
                    if (!ValidationUtils.isValidCoordinates(lat, lng)) return@mapNotNull null
                    cameraPoints += lat to lng
                    val intensity = MapOverlayHelper.normalizeHeatmapIntensity(pt, maxScore, minFloor = 0.18)
                    val colorHex = when {
                        intensity >= 0.78 -> "#B91C1C"
                        intensity >= 0.50 -> "#EA580C"
                        intensity >= 0.30 -> "#F59E0B"
                        else -> "#EAB308"
                    }
                    Feature.fromGeometry(Point.fromLngLat(lng, lat)).apply {
                        addNumberProperty("weight", intensity)
                        addNumberProperty("radius", 12.0 + intensity * 14.0)
                        addNumberProperty("glowRadius", 32.0 + intensity * 34.0)
                        addStringProperty("color", colorHex)
                        addStringProperty("strokeColor", "#FFFFFF")
                    }
                }
                style.getSourceAs<GeoJsonSource>(HEATMAP_SOURCE_ID)
                    ?.setGeoJson(FeatureCollection.fromFeatures(heatFeatures))
            } else {
                val validPins = MapOverlayHelper.filterValidPins(state.pins)
                validPins.forEach { cameraPoints += it.latitude to it.longitude }
                updatePinsGeoJson(validPins)
            }

            if (cameraPoints.isEmpty() && state.selectedJurisdictionId != null) {
                val ward = state.jurisdictions.firstOrNull { it.id == state.selectedJurisdictionId }
                val cLat = ward?.effectiveCenterLat
                val cLng = ward?.effectiveCenterLng
                if (cLat != null && cLng != null && ValidationUtils.isValidCoordinates(cLat, cLng)) {
                    cameraPoints += cLat to cLng
                }
            }

            lastRenderedOverlaySignature = signature

            if (animateCamera && cameraPoints.isNotEmpty()) {
                applyCameraTarget(map, cameraPoints)
            }
        }.onFailure { err ->
            Log.e(TAG, "Failed to render map overlays (showHeatmap=${state.showHeatmap})", err)
            if (isAdded && _binding != null) {
                showDiagnosticBanner("Unable to render map overlay safely: ${err.message ?: "Render error"}")
            }
        }
    }

    private fun updatePinsGeoJson(pins: List<MapPin>) {
        val style = mapStyle ?: return
        val validPins = MapOverlayHelper.filterValidPins(pins)
        val features = validPins.map { pin ->
            val isSelected = selectedComplaintId == pin.complaintId
            val fillHex = when (pin.priority?.lowercase(Locale.US)) {
                "critical" -> "#DC2626"
                "high" -> "#EA580C"
                "medium" -> "#2563EB"
                else -> "#16A34A"
            }
            val strokeHex = when (pin.status.lowercase(Locale.US)) {
                "resolved", "closed" -> "#10B981"
                "escalated" -> "#7C3AED"
                "in progress", "assigned" -> "#0EA5E9"
                else -> "#FFFFFF"
            }
            Feature.fromGeometry(Point.fromLngLat(pin.longitude, pin.latitude)).apply {
                addNumberProperty("complaint_id", pin.complaintId)
                addStringProperty("color", fillHex)
                addStringProperty("strokeColor", if (isSelected) "#FACC15" else strokeHex)
                addNumberProperty("strokeWidth", if (isSelected) 3.5 else 2.2)
                addNumberProperty("radius", if (isSelected) 11.5 else 8.0)
                addNumberProperty("haloRadius", if (isSelected) 20.0 else 13.0)
                addStringProperty("haloColor", if (isSelected) "#FACC15" else fillHex)
            }
        }
        style.getSourceAs<GeoJsonSource>(PIN_SOURCE_ID)
            ?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun updateWardGeoJson(
        style: Style,
        jurisdictions: List<JurisdictionItem>,
        selectedJurisdictionId: Int?
    ) {
        val features = mutableListOf<Feature>()
        jurisdictions.filter { it.isActive }.forEach { ward ->
            val isSelected = ward.id == selectedJurisdictionId
            val ringPoints = extractPolygonPoints(ward)
            if (ringPoints.size >= 4) {
                val polygon = Polygon.fromLngLats(listOf(ringPoints))
                features += Feature.fromGeometry(polygon).apply {
                    addStringProperty("fillColor", if (isSelected) "#1D4ED8" else "#0D9488")
                    addStringProperty("strokeColor", if (isSelected) "#1E3A8A" else "#0F766E")
                }
            }
        }
        style.getSourceAs<GeoJsonSource>(WARD_SOURCE_ID)
            ?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun extractPolygonPoints(ward: JurisdictionItem): List<Point> {
        val rawCoords = ward.boundaryGeojson?.coordinates
        if (rawCoords != null && ward.boundaryGeojson.type.equals("Polygon", ignoreCase = true)) {
            val outerRing = rawCoords.firstOrNull() as? List<*>
            val parsed = outerRing?.mapNotNull { item ->
                val pair = item as? List<*> ?: return@mapNotNull null
                val lng = (pair.getOrNull(0) as? Number)?.toDouble() ?: return@mapNotNull null
                val lat = (pair.getOrNull(1) as? Number)?.toDouble() ?: return@mapNotNull null
                if (ValidationUtils.isValidCoordinates(lat, lng)) Point.fromLngLat(lng, lat) else null
            }.orEmpty()
            if (parsed.size >= 4) return parsed
        }

        val minLat = ward.effectiveMinLat ?: return emptyList()
        val maxLat = ward.effectiveMaxLat ?: return emptyList()
        val minLng = ward.effectiveMinLng ?: return emptyList()
        val maxLng = ward.effectiveMaxLng ?: return emptyList()
        if (!ValidationUtils.isValidCoordinates(minLat, minLng) ||
            !ValidationUtils.isValidCoordinates(maxLat, maxLng)
        ) {
            return emptyList()
        }
        return listOf(
            Point.fromLngLat(minLng, minLat),
            Point.fromLngLat(maxLng, minLat),
            Point.fromLngLat(maxLng, maxLat),
            Point.fromLngLat(minLng, maxLat),
            Point.fromLngLat(minLng, minLat)
        )
    }

    private fun updatePredictiveGeoJson(
        style: Style,
        hotspots: List<PredictiveHotspotItem>
    ) {
        val features = hotspots.mapNotNull { spot ->
            val lat = spot.effectiveLat ?: return@mapNotNull null
            val lng = spot.effectiveLng ?: return@mapNotNull null
            if (!ValidationUtils.isValidCoordinates(lat, lng)) return@mapNotNull null
            val color = when (spot.riskLevel.lowercase(Locale.US)) {
                "critical" -> "#9333EA"
                "high" -> "#A855F7"
                else -> "#C084FC"
            }
            val radius = (14.0 + (spot.riskScore / 100.0).coerceIn(0.2, 1.0) * 16.0)
            Feature.fromGeometry(Point.fromLngLat(lng, lat)).apply {
                addStringProperty("area_name", spot.effectiveAreaName)
                addStringProperty("risk_level", spot.riskLevel)
                addNumberProperty("risk_score", spot.riskScore)
                spot.effectiveRecommendedAction?.let { addStringProperty("recommended_action", it) }
                addStringProperty("color", color)
                addNumberProperty("radius", radius)
            }
        }
        style.getSourceAs<GeoJsonSource>(PREDICTIVE_SOURCE_ID)
            ?.setGeoJson(FeatureCollection.fromFeatures(features))
    }

    private fun setLayerVisible(style: Style, layerId: String, visible: Boolean) {
        style.getLayer(layerId)?.setProperties(
            PropertyFactory.visibility(if (visible) Property.VISIBLE else Property.NONE)
        )
    }

    private fun applyCameraTarget(map: MapLibreMap, coords: List<Pair<Double, Double>>) {
        val target = MapOverlayHelper.computeCameraTarget(coords, singleZoom = 13f) ?: return
        runCatching {
            when (target) {
                is CameraTargetSpec.SinglePoint -> {
                    map.animateCamera(
                        CameraUpdateFactory.newLatLngZoom(
                            LatLng(target.latitude, target.longitude),
                            target.zoom.toDouble()
                        )
                    )
                }
                is CameraTargetSpec.Bounds -> {
                    val bounds = LatLngBounds.Builder()
                        .include(LatLng(target.minLatitude, target.minLongitude))
                        .include(LatLng(target.maxLatitude, target.maxLongitude))
                        .build()
                    val paddingPx = (42 * resources.displayMetrics.density).toInt()
                    val container = _binding?.mapCanvasContainer ?: return
                    if (container.width > 0 && container.height > 0) {
                        runCatching {
                            map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, paddingPx))
                        }.onFailure {
                            map.animateCamera(CameraUpdateFactory.newLatLngZoom(bounds.center, 12.0))
                        }
                    } else {
                        container.post {
                            if (!isAdded || _binding == null || mapLibreMap !== map) return@post
                            runCatching {
                                map.animateCamera(CameraUpdateFactory.newLatLngBounds(bounds, paddingPx))
                            }.onFailure {
                                map.animateCamera(CameraUpdateFactory.newLatLngZoom(bounds.center, 12.0))
                            }
                        }
                    }
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "Camera update skipped: ${err.message}")
        }
    }

    private fun renderPinsList(pins: List<MapPin>) {
        if (pins.isEmpty()) {
            binding.layoutMapResultsContainer.addView(
                buildSimpleCard(getString(R.string.map_empty_pins), null, null)
            )
            return
        }
        pins.forEach { pin ->
            val summary = buildString {
                append("${pin.complaintReference} • ${pin.title}\n")
                append("Status: ${pin.status}")
                pin.priority?.let { append(" • Priority: ${it.uppercase(Locale.US)} (${pin.priorityScore ?: 0.0})") }
                pin.category.takeIf { it.isNotBlank() }?.let { append("\nCategory: $it") }
                pin.locality?.takeIf { it.isNotBlank() }?.let { append(" • $it") }
                append("\nGPS: ${String.format(Locale.US, "%.5f, %.5f", pin.latitude, pin.longitude)} • ${pin.supporterCount} supporters")
            }
            binding.layoutMapResultsContainer.addView(
                buildSimpleCard(
                    body = summary,
                    primaryActionLabel = getString(R.string.map_view_issue),
                    primaryAction = {
                        selectedComplaintId = pin.complaintId
                        updatePinsGeoJson(pins)
                        if (ValidationUtils.isValidCoordinates(pin.latitude, pin.longitude)) {
                            mapLibreMap?.animateCamera(
                                CameraUpdateFactory.newLatLngZoom(LatLng(pin.latitude, pin.longitude), 15.0)
                            )
                        }
                        startActivity(FeedIssueDetailActivity.createIntent(requireContext(), pin.complaintId))
                    },
                    secondaryActionLabel = getString(R.string.map_open_external),
                    secondaryAction = { openExternalMap(pin.latitude, pin.longitude) }
                )
            )
        }
    }

    private fun renderHeatmapList(heatmap: HeatmapData?) {
        if (heatmap == null || (heatmap.geographicDensity.isEmpty() && heatmap.localityDistribution.isEmpty())) {
            binding.layoutMapResultsContainer.addView(
                buildSimpleCard("No heatmap density points recorded for the selected filters.", null, null)
            )
            return
        }

        heatmap.summary?.let { sum ->
            val summaryText = "HEATMAP OVERVIEW\nTotal Issues: ${sum.effectiveTotal} • Unresolved: ${sum.effectiveActive} • Resolved: ${sum.resolvedIssues}"
            binding.layoutMapResultsContainer.addView(buildSimpleCard(summaryText, null, null))
        }

        if (heatmap.localityDistribution.isNotEmpty()) {
            val header = buildString {
                append("TOP HOTSPOT LOCALITIES\n")
                heatmap.localityDistribution.take(8).forEachIndexed { idx, h ->
                    append("${idx + 1}. ${h.effectiveLocality}: ${h.effectiveCount} issues (active ${h.effectiveActiveCount}, resolved ${h.effectiveResolvedCount})\n")
                }
            }.trimEnd()
            binding.layoutMapResultsContainer.addView(buildSimpleCard(header, null, null))
        }

        val validCells = MapOverlayHelper.filterValidHeatmapPoints(heatmap.geographicDensity)
        val maxScore = MapOverlayHelper.computeMaxHeatmapWeight(validCells)

        validCells.take(25).forEach { pt ->
            val lat = pt.effectiveLat ?: return@forEach
            val lng = pt.effectiveLng ?: return@forEach
            val count = pt.effectiveCount
            val intensity = MapOverlayHelper.normalizeHeatmapIntensity(pt, maxScore, minFloor = 0.1)
            val pct = (intensity * 100).toInt()
            val body = buildString {
                append("Density Hotspot • $count issues (Intensity: $pct%)\n")
                append("Grid Center: ${String.format(Locale.US, "%.4f, %.4f", lat, lng)}")
                pt.avgPriorityScore?.let { append("\nAvg Priority: ${String.format(Locale.US, "%.1f", it)}") }
                pt.dominantCategory?.takeIf { it.isNotBlank() }?.let { append(" • Top: $it") }
            }
            binding.layoutMapResultsContainer.addView(
                buildSimpleCard(
                    body = body,
                    primaryActionLabel = getString(R.string.map_open_external),
                    primaryAction = { openExternalMap(lat, lng) }
                )
            )
        }
    }

    private fun buildSimpleCard(
        body: String,
        primaryActionLabel: String?,
        primaryAction: (() -> Unit)?,
        secondaryActionLabel: String? = null,
        secondaryAction: (() -> Unit)? = null
    ): MaterialCardView {
        val ctx = requireContext()
        val d = resources.displayMetrics.density
        return MaterialCardView(ctx).apply {
            radius = 12f * d
            cardElevation = 0f
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.civic_surface))
            strokeColor = ContextCompat.getColor(ctx, R.color.civic_outline)
            strokeWidth = (1 * d).toInt()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (10 * d).toInt() }

            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                val p = (14 * d).toInt()
                setPadding(p, p, p, p)
            }
            col.addView(TextView(ctx).apply {
                text = body
                textSize = 13f
                setTextColor(ContextCompat.getColor(ctx, R.color.text_primary))
            })

            if (primaryActionLabel != null && primaryAction != null) {
                val btnRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, (8 * d).toInt(), 0, 0)
                }
                btnRow.addView(MaterialButton(ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    text = primaryActionLabel
                    textSize = 12f
                    setOnClickListener { primaryAction() }
                })
                if (secondaryActionLabel != null && secondaryAction != null) {
                    btnRow.addView(MaterialButton(ctx, null, com.google.android.material.R.attr.borderlessButtonStyle).apply {
                        text = secondaryActionLabel
                        textSize = 12f
                        setOnClickListener { secondaryAction() }
                    })
                }
                col.addView(btnRow)
            }
            addView(col)
        }
    }

    private fun openExternalMap(lat: Double, lng: Double) {
        val uri = MapsAvailability.buildOpenStreetMapWebUri(lat, lng, zoom = 17)
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, uri)) }
    }

    override fun onStart() {
        super.onStart()
        _binding?.civicMapView?.onStart()
    }

    override fun onResume() {
        super.onResume()
        _binding?.civicMapView?.onResume()
    }

    override fun onPause() {
        _binding?.civicMapView?.onPause()
        super.onPause()
    }

    override fun onStop() {
        _binding?.civicMapView?.onStop()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        _binding?.civicMapView?.onSaveInstanceState(outState)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        _binding?.civicMapView?.onLowMemory()
    }

    override fun onDestroyView() {
        tileLoadTimeoutJob?.cancel()
        tileLoadTimeoutJob = null
        mapStyle = null
        mapLibreMap = null
        lastRenderedOverlaySignature = null
        hasMapLoaded = false
        isTileWarningVisible = false
        runCatching { _binding?.civicMapView?.onDestroy() }
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val TAG = "CivicMaps"
        private const val DEFAULT_LAT = 12.9716
        private const val DEFAULT_LNG = 77.5946
        private const val TILE_LOAD_TIMEOUT_MS = 8000L

        private const val WARD_SOURCE_ID = "civic-wards-source"
        private const val WARD_FILL_LAYER_ID = "civic-wards-fill"
        private const val WARD_LINE_LAYER_ID = "civic-wards-line"

        private const val HEATMAP_SOURCE_ID = "civic-heatmap-source"
        private const val HEATMAP_LAYER_ID = "civic-heatmap-layer"
        private const val HEATMAP_CIRCLE_LAYER_ID = "civic-heatmap-circles"

        private const val PREDICTIVE_SOURCE_ID = "civic-predictive-source"
        private const val PREDICTIVE_LAYER_ID = "civic-predictive-layer"

        private const val PIN_SOURCE_ID = "civic-pins-source"
        private const val PIN_HALO_LAYER_ID = "civic-pins-halo"
        private const val PIN_LAYER_ID = "civic-pins-layer"

        private const val USER_LOCATION_SOURCE_ID = "civic-user-location-source"
        private const val USER_LOCATION_LAYER_ID = "civic-user-location-layer"
        private const val CIVIC_LENS_SOURCE = "civic-lens-area-source"
        private const val CIVIC_LENS_FILL = "civic-lens-area-fill"
        private const val CIVIC_LENS_LINE = "civic-lens-area-line"
    }
}
