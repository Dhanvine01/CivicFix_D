package com.example

import com.example.models.HeatmapData
import com.example.models.HeatmapDensityCell
import com.example.models.HeatmapLocalityDist
import com.example.models.MapPin
import com.example.network.ApiResult
import com.example.utils.CameraTargetSpec
import com.example.utils.MapOverlayHelper
import com.example.utils.MapsAvailability
import com.example.viewmodels.CivicMapDataSource
import com.example.viewmodels.CivicMapUiState
import com.example.viewmodels.CivicMapViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CivicMapUnitTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun mapsAvailability_validatesOsmTileUrlsAndBuildsStyleJson() {
        assertFalse(MapsAvailability.isTileUrlConfigured(null))
        assertFalse(MapsAvailability.isTileUrlConfigured(""))
        assertFalse(MapsAvailability.isTileUrlConfigured("   "))
        assertFalse(MapsAvailability.isTileUrlConfigured("file:///local/tiles"))

        val osmTemplate = "https://tile.openstreetmap.org/{z}/{x}/{y}.png"
        assertTrue(MapsAvailability.isTileUrlConfigured(osmTemplate))

        val styleJson = MapsAvailability.buildStyleJson(osmTemplate, "© OpenStreetMap contributors")
        assertTrue(styleJson.contains("\"type\": \"raster\""))
        assertTrue(styleJson.contains(osmTemplate))
        assertTrue(styleJson.contains("OpenStreetMap contributors"))

        val satelliteStyle = MapsAvailability.buildStyleJson(layerStyle = MapsAvailability.MapLayerStyle.SATELLITE)
        assertTrue(satelliteStyle.contains("World_Imagery"))
        assertTrue(satelliteStyle.contains("satellite-raster-layer"))

        val hybridStyle = MapsAvailability.buildStyleJson(layerStyle = MapsAvailability.MapLayerStyle.HYBRID)
        assertTrue(hybridStyle.contains("World_Imagery"))
        assertTrue(hybridStyle.contains("World_Transportation"))
        assertTrue(hybridStyle.contains("World_Boundaries_and_Places"))
    }

    @Test
    fun mapOverlayHelper_filtersInvalidCoordinatesAndComputesBounds() {
        val valid1 = samplePin(id = 1, lat = 18.5204, lng = 73.8567, priority = "critical")
        val valid2 = samplePin(id = 2, lat = 18.5310, lng = 73.8690, priority = "high")
        val zeroZero = samplePin(id = 3, lat = 0.0, lng = 0.0, priority = "low")
        val outOfRange = samplePin(id = 4, lat = 95.0, lng = 73.85, priority = "medium")
        val nanPin = samplePin(id = 5, lat = Double.NaN, lng = 73.85, priority = "low")

        val filtered = MapOverlayHelper.filterValidPins(listOf(valid1, zeroZero, valid2, outOfRange, nanPin))
        assertEquals(listOf(valid1, valid2), filtered)

        val singleCamera = MapOverlayHelper.computeCameraTarget(listOf(18.5204 to 73.8567), singleZoom = 13f)
        assertTrue(singleCamera is CameraTargetSpec.SinglePoint)
        singleCamera as CameraTargetSpec.SinglePoint
        assertEquals(18.5204, singleCamera.latitude, 0.0001)
        assertEquals(73.8567, singleCamera.longitude, 0.0001)

        val boundsCamera = MapOverlayHelper.computeCameraTarget(
            filtered.map { it.latitude to it.longitude }
        )
        assertTrue(boundsCamera is CameraTargetSpec.Bounds)
        boundsCamera as CameraTargetSpec.Bounds
        assertEquals(18.5204, boundsCamera.minLatitude, 0.0001)
        assertEquals(18.5310, boundsCamera.maxLatitude, 0.0001)
        assertEquals(73.8567, boundsCamera.minLongitude, 0.0001)
        assertEquals(73.8690, boundsCamera.maxLongitude, 0.0001)

        assertNull(MapOverlayHelper.computeCameraTarget(listOf(0.0 to 0.0, Double.NaN to 73.8)))
    }

    @Test
    fun mapOverlayHelper_filtersInvalidHeatmapPoints() {
        val validPt = HeatmapDensityCell(
            latBucket = 18.52,
            lngBucket = 73.85,
            issueCount = 4,
            intensity = 0.8
        )
        val invalidPt = HeatmapDensityCell(
            latBucket = 0.0,
            lngBucket = 0.0,
            issueCount = 2,
            intensity = 0.2
        )
        val filtered = MapOverlayHelper.filterValidHeatmapPoints(listOf(validPt, invalidPt))
        assertEquals(listOf(validPt), filtered)
    }

    @Test
    fun civicMapViewModel_supportsPinsPriorityFilteringHeatmapAndRefresh() = runTest {
        val fakeDataSource = FakeCivicMapDataSource()
        val vm = CivicMapViewModel(fakeDataSource)
        advanceUntilIdle()

        // Initial Pins load
        assertFalse(vm.uiState.value.isLoading)
        assertFalse(vm.uiState.value.showHeatmap)
        assertEquals(2, vm.uiState.value.pins.size)
        assertEquals(listOf<String?>(null), fakeDataSource.requestedPriorities)

        // Priority filter: Critical -> All
        vm.setPriorityFilter("critical")
        advanceUntilIdle()
        assertEquals("Critical", vm.uiState.value.selectedPriority)
        assertEquals(1, vm.uiState.value.pins.size)
        assertEquals("critical", vm.uiState.value.pins.first().priority)

        vm.setPriorityFilter(null)
        advanceUntilIdle()
        assertNull(vm.uiState.value.selectedPriority)
        assertEquals(2, vm.uiState.value.pins.size)

        // Switch to Heatmap mode and back repeatedly
        vm.setMode(heatmap = true)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.showHeatmap)
        assertEquals(1, vm.uiState.value.heatmap?.geographicDensity?.size)
        assertEquals(1, fakeDataSource.heatmapCalls)

        // Refresh in Heatmap mode
        vm.loadData()
        advanceUntilIdle()
        assertEquals(2, fakeDataSource.heatmapCalls)

        // Switch back to Issue Pins mode
        vm.setMode(heatmap = false)
        advanceUntilIdle()
        assertFalse(vm.uiState.value.showHeatmap)
        assertEquals(4, fakeDataSource.requestedPriorities.size)
    }

    @Test
    fun heatmapData_parsesLiveBackendPayloadHandlesMalformedAndNormalizesWeights() {
        val moshi = com.example.network.ApiClient.createMoshi()
        val liveJson = """
            {
              "summary": {"total_issues": 32, "unresolved_issues": 24, "resolved_issues": 8},
              "grid_precision": 2,
              "category_distribution": [
                {"category_id": 1, "category_name": "Roads and Potholes", "total_issues": 9, "unresolved_issues": 8, "resolved_issues": 1}
              ],
              "locality_distribution": [
                {"locality": "Vamanjoor SJEC", "total_issues": 9, "unresolved_issues": 9, "resolved_issues": 0, "center_latitude": 12.911289, "center_longitude": 74.899361},
                {"locality": null, "total_issues": 2, "unresolved_issues": 1, "resolved_issues": 1}
              ],
              "geographic_density": [
                {"latitude": 12.64, "longitude": 75.06, "issue_count": 19, "unresolved_count": 11, "avg_priority_score": 62.62, "weight": 47.67},
                {"latitude": 12.91, "longitude": 74.9, "issue_count": 12, "unresolved_count": 12, "avg_priority_score": 59.35, "weight": 28.49},
                {"latitude": 0.0, "longitude": 0.0, "issue_count": 2, "weight": 5.0},
                {"latitude": null, "longitude": null, "issue_count": 1, "weight": 1.0}
              ]
            }
        """.trimIndent()
        val parsed = moshi.adapter(HeatmapData::class.java).fromJson(liveJson)!!
        assertEquals(32, parsed.summary?.effectiveTotal)
        assertEquals(24, parsed.summary?.effectiveActive)
        assertEquals(9, parsed.localityDistribution[0].effectiveCount)
        assertEquals(9, parsed.localityDistribution[0].effectiveActiveCount)
        assertEquals("Unspecified", parsed.localityDistribution[1].effectiveLocality)

        val valid = MapOverlayHelper.filterValidHeatmapPoints(parsed.geographicDensity)
        assertEquals(2, valid.size)
        val maxW = MapOverlayHelper.computeMaxHeatmapWeight(valid)
        assertEquals(47.67, maxW, 0.001)
        assertEquals(1.0, MapOverlayHelper.normalizeHeatmapIntensity(valid[0], maxW), 0.001)
        assertEquals(28.49 / 47.67, MapOverlayHelper.normalizeHeatmapIntensity(valid[1], maxW), 0.001)

        // Empty heatmap response must stay safe
        val emptyParsed = moshi.adapter(HeatmapData::class.java).fromJson("{}")!!
        assertTrue(MapOverlayHelper.filterValidHeatmapPoints(emptyParsed.geographicDensity).isEmpty())
    }

    @Test
    fun civicMapViewModel_cancelsStaleRequestOnRapidFilterSwitch() = runTest {
        val slowSource = object : CivicMapDataSource {
            override suspend fun getMapIssues(priorityLevel: String?): ApiResult<List<MapPin>> {
                if (priorityLevel == "critical") {
                    delay(500)
                    return ApiResult.Success(listOf(samplePin(10, 18.51, 73.84, "critical")))
                }
                delay(50)
                return ApiResult.Success(listOf(samplePin(20, 18.55, 73.88, priorityLevel ?: "low")))
            }

            override suspend fun getHeatmap(): ApiResult<HeatmapData> =
                ApiResult.Success(HeatmapData())
        }

        val vm = CivicMapViewModel(slowSource)
        advanceUntilIdle()

        vm.setPriorityFilter("critical")
        vm.setPriorityFilter("high")
        advanceUntilIdle()

        assertEquals("High", vm.uiState.value.selectedPriority)
        assertEquals(listOf(20), vm.uiState.value.pins.map { it.complaintId })

        val sigA = MapOverlayHelper.computeOverlaySignature(vm.uiState.value)
        val sigB = MapOverlayHelper.computeOverlaySignature(
            CivicMapUiState(showHeatmap = true, pins = vm.uiState.value.pins)
        )
        assertNotEquals(sigA, sigB)
    }

    private class FakeCivicMapDataSource : CivicMapDataSource {
        val requestedPriorities = mutableListOf<String?>()
        var heatmapCalls = 0

        private val allPins = listOf(
            samplePin(1, 18.5204, 73.8567, "critical"),
            samplePin(2, 18.5310, 73.8690, "medium")
        )

        override suspend fun getMapIssues(priorityLevel: String?): ApiResult<List<MapPin>> {
            requestedPriorities += priorityLevel
            val filtered = if (priorityLevel == null) {
                allPins
            } else {
                allPins.filter { it.priority.equals(priorityLevel, ignoreCase = true) }
            }
            return ApiResult.Success(filtered)
        }

        override suspend fun getHeatmap(): ApiResult<HeatmapData> {
            heatmapCalls++
            return ApiResult.Success(
                HeatmapData(
                    geographicDensity = listOf(
                        HeatmapDensityCell(latBucket = 18.52, lngBucket = 73.85, issueCount = 5, intensity = 0.9)
                    ),
                    localityDistribution = listOf(
                        HeatmapLocalityDist(locality = "Shivajinagar", count = 5, issueCount = 5, activeCount = 3, resolvedCount = 2)
                    )
                )
            )
        }
    }

    companion object {
        private fun samplePin(id: Int, lat: Double, lng: Double, priority: String) = MapPin(
            complaintId = id,
            complaintReference = "CF-$id",
            title = "Issue $id",
            category = "Roads",
            status = "Pending",
            priority = priority,
            priorityScore = if (priority == "critical") 92.0 else 45.0,
            latitude = lat,
            longitude = lng,
            locality = "Shivajinagar",
            supporterCount = 7
        )
    }
}
