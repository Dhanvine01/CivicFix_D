package com.example

import com.example.models.AdminIssueDetail
import com.example.models.Category
import com.example.models.DepartmentAdminAccount
import com.example.models.EscalationLog
import com.example.models.HeatmapData
import com.example.models.HeatmapSummary
import com.example.models.Issue
import com.example.models.MapPin
import com.example.models.OfflineComplaintDraft
import com.example.models.OfflineDraftStatus
import com.example.models.ResolutionEvidenceItem
import com.example.models.StatusHistoryItem
import com.example.network.ApiResult
import com.example.repositories.OfflineIssueSubmitter
import com.example.repositories.OfflineSyncRepository
import com.example.utils.EvidenceTimelineBuilder
import com.example.utils.LocaleHelper
import com.example.utils.OfflineDraftPersistence
import com.example.utils.OfflineDraftStore
import com.example.utils.SlaHealth
import com.example.utils.SlaHelper
import com.example.utils.TimelineEventType
import com.example.utils.VoiceInputHelper
import com.example.viewmodels.CivicMapDataSource
import com.example.viewmodels.CivicMapViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
class All25FeaturesUpgradeUnitTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // =========================================================================
    // Feature 11: Multilingual Reporting (LocaleHelper)
    // =========================================================================

    @Test
    fun localeHelper_normalizesAndMapsVoiceLocalesCorrectly() {
        assertEquals("en", LocaleHelper.normalizeLanguageTag(null))
        assertEquals("en", LocaleHelper.normalizeLanguageTag(""))
        assertEquals("en", LocaleHelper.normalizeLanguageTag("en-US"))
        assertEquals("kn", LocaleHelper.normalizeLanguageTag("kn"))
        assertEquals("kn", LocaleHelper.normalizeLanguageTag("kn-IN"))

        assertEquals("en-IN", LocaleHelper.getVoiceLocaleForAppLanguage("en"))
        assertEquals("kn-IN", LocaleHelper.getVoiceLocaleForAppLanguage("kn"))
        assertEquals("English", LocaleHelper.getDisplayLabel("en"))
        assertTrue(LocaleHelper.getDisplayLabel("kn").contains("Kannada"))
    }

    // =========================================================================
    // Feature 12: Voice-Based Complaints (VoiceInputHelper)
    // =========================================================================

    @Test
    fun voiceInputHelper_mergesTranscriptAndMapsErrorsWithoutAutoSubmit() {
        assertEquals("Broken water pipe", VoiceInputHelper.mergeTranscript("", "  Broken water pipe "))
        assertEquals(
            "Broken water pipe near school",
            VoiceInputHelper.mergeTranscript("Broken water pipe", "near school")
        )
        assertEquals(
            "Broken water pipe",
            VoiceInputHelper.mergeTranscript("Broken water pipe", "   ")
        )

        val noMatchMsg = VoiceInputHelper.mapSpeechErrorCode(android.speech.SpeechRecognizer.ERROR_NO_MATCH)
        val timeoutMsg = VoiceInputHelper.mapSpeechErrorCode(android.speech.SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        val permMsg = VoiceInputHelper.mapSpeechErrorCode(android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
        assertTrue(noMatchMsg.contains("understand speech", ignoreCase = true))
        assertTrue(timeoutMsg.contains("No speech was detected", ignoreCase = true))
        assertTrue(permMsg.contains("Microphone permission", ignoreCase = true))
    }

    // =========================================================================
    // Feature 13: Offline Reporting & Reliable Sync Queue
    // =========================================================================

    private class InMemoryDraftPersistence : OfflineDraftPersistence {
        private var raw: String? = null
        override fun readJson(): String? = raw
        override fun writeJson(json: String) {
            raw = json
        }
    }

    @Test
    fun offlineDraftStore_persistsRecoversAndNeverFakeSubmits() = runTest {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "civicfix_draft_test_${System.nanoTime()}")
        tempDir.mkdirs()
        try {
            val persistence = InMemoryDraftPersistence()
            val store = OfflineDraftStore(persistence, tempDir)

            val draft = store.createAndSaveDraft(
                categoryId = 2,
                categoryName = "Roads & Potholes",
                title = "Deep pothole on MG Road",
                description = "Causing traffic hazard for two-wheelers",
                latitude = 12.9716,
                longitude = 77.5946,
                address = "MG Road, Bengaluru",
                locality = "MG Road",
                isPublic = true,
                sourcePhotoFile = null,
                aiAnalysisId = null,
                initialStatus = OfflineDraftStatus.PENDING_SYNC
            )

            assertEquals(1, store.getPendingCount())
            assertNotNull(store.getById(draft.clientRequestId))

            // Simulate app crash mid-sync
            store.updateStatus(draft.clientRequestId, OfflineDraftStatus.SYNCING)
            val recoveredCount = store.recoverInterruptedSyncs()
            assertEquals(1, recoveredCount)
            assertEquals(
                OfflineDraftStatus.FAILED,
                store.getById(draft.clientRequestId)?.parsedStatus
            )

            // 1. Simulate network failure -> must mark FAILED, never SUBMITTED
            val failingSubmitter = object : OfflineIssueSubmitter {
                override suspend fun submitDraft(draft: OfflineComplaintDraft): ApiResult<Issue> {
                    return ApiResult.Error(code = null, message = "Network unreachable", isNetworkError = true)
                }
            }
            val failSyncRepo = OfflineSyncRepository(store, failingSubmitter)
            val failOutcome = failSyncRepo.syncSingleDraft(draft.clientRequestId)
            assertFalse(failOutcome.success)
            assertEquals(OfflineDraftStatus.FAILED, store.getById(draft.clientRequestId)?.parsedStatus)
            assertNull(store.getById(draft.clientRequestId)?.submittedIssueId)

            // 2. Simulate backend 201 Created -> marks SUBMITTED with tracking reference
            val successSubmitter = object : OfflineIssueSubmitter {
                override suspend fun submitDraft(draft: OfflineComplaintDraft): ApiResult<Issue> {
                    return ApiResult.Success(
                        data = Issue(
                            id = 501,
                            complaintReference = "CF-2026-00501",
                            title = draft.title,
                            description = draft.description,
                            categoryId = draft.categoryId,
                            categoryName = draft.categoryName,
                            status = "Pending",
                            latitude = draft.latitude,
                            longitude = draft.longitude,
                            address = draft.address
                        )
                    )
                }
            }
            val okSyncRepo = OfflineSyncRepository(store, successSubmitter)
            val okOutcome = okSyncRepo.syncSingleDraft(draft.clientRequestId)
            assertTrue(okOutcome.success)

            val updated = store.getById(draft.clientRequestId)
            assertEquals(OfflineDraftStatus.SUBMITTED, updated?.parsedStatus)
            assertEquals(501, updated?.submittedIssueId)
            assertEquals("CF-2026-00501", updated?.submittedReference)
            assertEquals(0, store.getPendingCount())

            // 3. Re-syncing an already SUBMITTED draft is skipped (prevents duplicate submission)
            val duplicateOutcome = okSyncRepo.syncSingleDraft(draft.clientRequestId)
            assertTrue(duplicateOutcome.skippedAlreadySubmitted)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // =========================================================================
    // Features 15 & 16: SLA Management & Workload Sorting
    // =========================================================================

    @Test
    fun slaHelper_evaluatesHealthAndSortsAdminsByLowestWorkload() {
        val resolvedSla = SlaHelper.evaluate(
            status = "Resolved",
            submittedAtIso = "2026-11-20T08:00:00Z",
            hoursElapsedFromServer = 60.0,
            hoursOverdueFromServer = 12.0,
            slaTargetHours = 48
        )
        assertEquals(SlaHealth.COMPLETED, resolvedSla.health)

        val breachedSla = SlaHelper.evaluate(
            status = "In Progress",
            submittedAtIso = "2026-11-20T08:00:00Z",
            hoursElapsedFromServer = 54.0,
            hoursOverdueFromServer = 6.0,
            slaTargetHours = 48
        )
        assertEquals(SlaHealth.OVERDUE, breachedSla.health)
        assertTrue(breachedSla.label.contains("Overdue"))

        val warningSla = SlaHelper.evaluate(
            status = "Assigned",
            submittedAtIso = "2026-11-20T08:00:00Z",
            hoursElapsedFromServer = 40.0,
            hoursOverdueFromServer = 0.0,
            slaTargetHours = 48
        )
        assertEquals(SlaHealth.APPROACHING_DEADLINE, warningSla.health)

        val admins = listOf(
            DepartmentAdminAccount(id = 1, name = "Officer B", email = "fixture1@example.com", activeWorkload = 7),
            DepartmentAdminAccount(id = 2, name = "Officer A", email = "fixture2@example.com", activeWorkload = 2),
            DepartmentAdminAccount(id = 3, name = "Officer C", email = "fixture3@example.com", activeWorkload = 2)
        )
        val sorted = SlaHelper.sortAdminsByLowestWorkload(admins)
        assertEquals(2, sorted[0].id)
        assertEquals(3, sorted[1].id)
        assertEquals(1, sorted[2].id)
    }

    // =========================================================================
    // Feature 22: Unified Chronological Evidence & Lifecycle Timeline
    // =========================================================================

    @Test
    fun evidenceTimelineBuilder_mergesAndSortsLifecycleAndProofChronologically() {
        val issue = Issue(
            id = 99,
            complaintReference = "CF-2026-00099",
            title = "Streetlight failure",
            description = "Dark intersection",
            categoryId = 3,
            status = "Resolved",
            latitude = 12.97,
            longitude = 77.59,
            submittedAt = "2026-11-20T08:00:00Z",
            imageUrl = "/uploads/before.jpg"
        )
        val history = listOf(
            StatusHistoryItem(
                id = 1,
                issueId = 99,
                previousStatus = "Pending",
                newStatus = "Assigned",
                updatedByName = "Super Admin",
                updatedByRole = "super_admin",
                remarks = "Assigned to Electrical Dept",
                createdAt = "2026-11-20T09:00:00Z"
            )
        )
        val evidence = listOf(
            ResolutionEvidenceItem(
                id = 10,
                issueId = 99,
                uploadedByName = "Electrical Officer",
                notes = "Replaced LED fixture",
                imageUrl = "/uploads/after.jpg",
                createdAt = "2026-11-21T14:30:00Z"
            )
        )

        val events = EvidenceTimelineBuilder.buildForCitizenIssue(
            issue = issue,
            history = history,
            evidence = evidence,
            evidenceUrlProvider = { iId, eId -> "http://localhost/api/issues/$iId/evidence/$eId" }
        )
        assertEquals(3, events.size)
        assertEquals(TimelineEventType.CREATED, events[0].type)
        assertEquals(TimelineEventType.STATUS_CHANGE, events[1].type)
        assertEquals(TimelineEventType.RESOLUTION_EVIDENCE, events[2].type)
        assertEquals("http://localhost/api/issues/99/evidence/10", events[2].evidenceImageUrl)

        val adminIssue = AdminIssueDetail(
            id = 99,
            complaintReference = "CF-2026-00099",
            title = "Streetlight failure",
            description = "Dark intersection",
            categoryId = 3,
            status = "Escalated",
            latitude = 12.97,
            longitude = 77.59,
            submittedAt = "2026-11-20T08:00:00Z",
            escalationLogs = listOf(
                EscalationLog(
                    id = 5,
                    issueId = 99,
                    escalationLevel = 1,
                    escalationReason = "SLA threshold exceeded",
                    escalatedAt = "2026-11-22T10:00:00Z"
                )
            )
        )
        val adminEvents = EvidenceTimelineBuilder.buildForAdminIssue(
            detail = adminIssue,
            evidenceUrlProvider = { iId, eId -> "http://localhost/api/issues/$iId/evidence/$eId" }
        )
        assertEquals(2, adminEvents.size)
        assertEquals(TimelineEventType.CREATED, adminEvents[0].type)
        assertEquals(TimelineEventType.ESCALATION, adminEvents[1].type)
    }

    // =========================================================================
    // Features 4 & 5: CivicMapViewModel Category & Status Filtering
    // =========================================================================

    @Test
    fun civicMapViewModel_passesCategoryAndStatusFiltersToMapAndHeatmapEndpoints() = runTest {
        var lastPinCategoryId: Int? = null
        var lastPinStatus: String? = null
        var lastHeatmapCategoryId: Int? = null
        var lastHeatmapStatus: String? = null

        val fakeDataSource = object : CivicMapDataSource {
            override suspend fun getCategories(): ApiResult<List<Category>> {
                return ApiResult.Success(
                    listOf(
                        Category(id = 4, categoryName = "Water Supply"),
                        Category(id = 7, categoryName = "Streetlights")
                    )
                )
            }

            override suspend fun getMapIssues(priorityLevel: String?): ApiResult<List<MapPin>> {
                return getMapIssues(priorityLevel, null, null)
            }

            override suspend fun getMapIssues(
                priorityLevel: String?,
                categoryId: Int?,
                status: String?
            ): ApiResult<List<MapPin>> {
                lastPinCategoryId = categoryId
                lastPinStatus = status
                return ApiResult.Success(
                    listOf(
                        MapPin(
                            complaintId = 10,
                            complaintReference = "CF-2026-00010",
                            title = "Water leak",
                            latitude = 12.97,
                            longitude = 77.59,
                            categoryId = categoryId ?: 4,
                            category = "Water Supply",
                            status = status ?: "In Progress"
                        )
                    )
                )
            }

            override suspend fun getHeatmap(): ApiResult<HeatmapData> {
                return getHeatmap(null, null)
            }

            override suspend fun getHeatmap(
                categoryId: Int?,
                status: String?
            ): ApiResult<HeatmapData> {
                lastHeatmapCategoryId = categoryId
                lastHeatmapStatus = status
                return ApiResult.Success(
                    HeatmapData(summary = HeatmapSummary(totalIssues = 1, activeIssues = 1))
                )
            }
        }

        val vm = CivicMapViewModel(dataSource = fakeDataSource)

        vm.setCategoryFilter(4, "Water Supply")
        assertEquals(4, lastPinCategoryId)

        vm.setStatusFilter("In Progress")
        assertEquals("In Progress", lastPinStatus)

        vm.setMode(heatmap = true)
        assertEquals(4, lastHeatmapCategoryId)
        assertEquals("In Progress", lastHeatmapStatus)
        assertNotNull(vm.uiState.value.heatmap)

        vm.clearAllFilters()
        assertNull(vm.uiState.value.selectedCategoryId)
        assertNull(vm.uiState.value.selectedStatus)
        assertNull(vm.uiState.value.selectedPriority)
    }
}
