package com.example.activities

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.R
import com.example.databinding.ActivityMapLocationPickerBinding
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.MapsAvailability
import com.example.utils.MapsSdkManager
import com.example.utils.ValidationUtils
import com.google.android.gms.location.LocationServices
import com.google.android.material.snackbar.Snackbar
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point

/**
 * Interactive MapLibre + OpenStreetMap fine-tuning location picker.
 * Requires no Google Maps API key. Accepts optional initial coordinates or defaults to Bengaluru.
 */
class MapLocationPickerActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMapLocationPickerBinding
    private var mapLibreMap: MapLibreMap? = null
    private var selectedLat: Double = Double.NaN
    private var selectedLng: Double = Double.NaN

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        ) {
            centerOnUserLocation()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        MapsSdkManager.ensureInitialized(this)
        super.onCreate(savedInstanceState)

        val passedLat = intent.getDoubleExtra(EXTRA_LATITUDE, Double.NaN)
        val passedLng = intent.getDoubleExtra(EXTRA_LONGITUDE, Double.NaN)
        if (ValidationUtils.isValidCoordinates(passedLat, passedLng)) {
            selectedLat = passedLat
            selectedLng = passedLng
        } else {
            // Sensible default civic center when citizen picks from map before GPS lock
            selectedLat = DEFAULT_LAT
            selectedLng = DEFAULT_LNG
        }

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        binding = ActivityMapLocationPickerBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.applySystemBarsPadding(binding.headerMapPicker, applyTop = true, applyBottom = false)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.footerMapPicker, applyTop = false, applyBottom = true)

        updateCoordinateLabel()

        binding.btnMapPickerBack.setOnClickListener {
            setResult(RESULT_CANCELED)
            finish()
        }

        binding.btnMapPickerMyLocation.setOnClickListener {
            requestOrCenterOnUserLocation()
        }

        binding.btnConfirmMapLocation.setOnClickListener {
            if (ValidationUtils.isValidCoordinates(selectedLat, selectedLng)) {
                val data = Intent().apply {
                    putExtra(EXTRA_LATITUDE, selectedLat)
                    putExtra(EXTRA_LONGITUDE, selectedLng)
                }
                setResult(RESULT_OK, data)
                finish()
            }
        }

        val diagnostics = MapsAvailability.verifyRuntimeConfiguration(this)
        if (!diagnostics.networkConnected) {
            Snackbar.make(binding.root, R.string.map_error_offline, Snackbar.LENGTH_LONG).show()
        }
        binding.tvMapAttributionPicker.text = diagnostics.attributionText

        binding.mapPickerView.onCreate(savedInstanceState)
        binding.mapPickerView.getMapAsync { map ->
            mapLibreMap = map
            configureMap(map)
        }
    }

    private fun configureMap(map: MapLibreMap) {
        map.uiSettings.apply {
            isZoomGesturesEnabled = true
            isScrollGesturesEnabled = true
            isRotateGesturesEnabled = true
            isCompassEnabled = true
            isAttributionEnabled = false // Rendered cleanly in dedicated card overlay
            isLogoEnabled = false
        }

        val styleJson = MapsAvailability.buildStyleJson()
        map.setStyle(Style.Builder().fromJson(styleJson)) { style ->
            Log.i(TAG, "MapLocationPicker MapLibre OSM style loaded")
            val pinSource = GeoJsonSource(PICKER_SOURCE_ID, buildPinFeatureCollection(selectedLat, selectedLng))
            style.addSource(pinSource)
            style.addLayer(
                CircleLayer(PICKER_HALO_LAYER_ID, PICKER_SOURCE_ID).withProperties(
                    PropertyFactory.circleRadius(18f),
                    PropertyFactory.circleColor("#331E3A8A")
                )
            )
            style.addLayer(
                CircleLayer(PICKER_LAYER_ID, PICKER_SOURCE_ID).withProperties(
                    PropertyFactory.circleRadius(9f),
                    PropertyFactory.circleColor("#DC2626"),
                    PropertyFactory.circleStrokeWidth(2.5f),
                    PropertyFactory.circleStrokeColor("#FFFFFF")
                )
            )
            val initialPos = LatLng(selectedLat, selectedLng)
            map.cameraPosition = CameraPosition.Builder()
                .target(initialPos)
                .zoom(if (intent.hasExtra(EXTRA_LATITUDE)) 17.0 else 13.0)
                .build()
        }

        map.addOnMapClickListener { latLng ->
            updateSelection(latLng)
            true
        }
    }

    private fun updateSelection(latLng: LatLng) {
        if (!ValidationUtils.isValidCoordinates(latLng.latitude, latLng.longitude)) return
        selectedLat = latLng.latitude
        selectedLng = latLng.longitude
        mapLibreMap?.getStyle { style ->
            style.getSourceAs<GeoJsonSource>(PICKER_SOURCE_ID)
                ?.setGeoJson(buildPinFeatureCollection(selectedLat, selectedLng))
        }
        updateCoordinateLabel()
    }

    private fun requestOrCenterOnUserLocation() {
        val fineGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (fineGranted || coarseGranted) {
            centerOnUserLocation()
        } else {
            locationPermissionLauncher.launch(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun centerOnUserLocation() {
        LocationServices.getFusedLocationProviderClient(this).lastLocation
            .addOnSuccessListener(this) { loc ->
                if (loc != null && ValidationUtils.isValidCoordinates(loc.latitude, loc.longitude)) {
                    val target = LatLng(loc.latitude, loc.longitude)
                    updateSelection(target)
                    mapLibreMap?.animateCamera(CameraUpdateFactory.newLatLngZoom(target, 16.5))
                } else {
                    Snackbar.make(binding.root, R.string.report_gps_error_no_fix, Snackbar.LENGTH_SHORT).show()
                }
            }
    }

    private fun buildPinFeatureCollection(lat: Double, lng: Double): FeatureCollection {
        return FeatureCollection.fromFeature(Feature.fromGeometry(Point.fromLngLat(lng, lat)))
    }

    private fun updateCoordinateLabel() {
        binding.tvMapPickerCoords.text = getString(
            R.string.report_gps_coords_format,
            selectedLat,
            selectedLng
        )
    }

    override fun onStart() {
        super.onStart()
        binding.mapPickerView.onStart()
    }

    override fun onResume() {
        super.onResume()
        binding.mapPickerView.onResume()
    }

    override fun onPause() {
        binding.mapPickerView.onPause()
        super.onPause()
    }

    override fun onStop() {
        binding.mapPickerView.onStop()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        binding.mapPickerView.onSaveInstanceState(outState)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        binding.mapPickerView.onLowMemory()
    }

    override fun onDestroy() {
        binding.mapPickerView.onDestroy()
        mapLibreMap = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "CivicMaps"
        private const val DEFAULT_LAT = 12.9716
        private const val DEFAULT_LNG = 77.5946
        private const val PICKER_SOURCE_ID = "picker-pin-source"
        private const val PICKER_HALO_LAYER_ID = "picker-pin-halo"
        private const val PICKER_LAYER_ID = "picker-pin-circle"
        const val EXTRA_LATITUDE = "extra_latitude"
        const val EXTRA_LONGITUDE = "extra_longitude"
    }
}
