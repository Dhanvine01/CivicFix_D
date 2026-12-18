package com.example

import com.example.models.DuplicateCheckData
import com.example.models.DuplicateSuggestion
import com.example.models.Issue
import com.example.models.User
import com.example.network.ApiResult
import com.example.network.ApiService
import com.example.utils.DuplicateCheckCoordinator
import com.example.utils.DuplicateCheckQuery
import com.example.utils.ShareLinkHelper
import com.example.utils.SharedIssueDestination
import com.example.viewmodels.CivicFeedFilterState
import com.example.viewmodels.DuplicateCheckUiState
import com.example.viewmodels.MyComplaintsViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query

@OptIn(ExperimentalCoroutinesApi::class)
class V2RemainingFeaturesUnitTest {

    // -------------------------------------------------------------------------
    // Feature 1: Duplicate Issue Detection (Coordinator debouncing & stale guard)
    // -------------------------------------------------------------------------

    @Test
    fun duplicateCoordinator_skipsCheckUntilBothValidGpsAndCategoryExist() = runTest {
        val queries = mutableListOf<DuplicateCheckQuery>()
        val states = mutableListOf<DuplicateCheckUiState>()
        val coordinator = DuplicateCheckCoordinator(
            scope = this,
            debounceMillis = 450L,
            fetcher = { query ->
                queries.add(query)
                ApiResult.Success(DuplicateCheckData())
            },
            onStateChanged = { states.add(it) }
        )

        coordinator.onTitleChanged("Deep pothole near school")
        advanceTimeBy(600L)
        runCurrent()
        assertTrue("Must not query without coordinates and category", queries.isEmpty())

        // Coordinates only, no category yet
        coordinator.onCoordinatesUpdated(28.6139, 77.2090)
        advanceTimeBy(600L)
        runCurrent()
        assertTrue("Must not query without category", queries.isEmpty())

        // Invalid (0.0, 0.0) coordinates + category must also stay blocked
        coordinator.onCoordinatesUpdated(0.0, 0.0)
        coordinator.onCategorySelected(2)
        advanceTimeBy(600L)
        runCurrent()
        assertTrue("Must not query with (0.0, 0.0) coordinates", queries.isEmpty())

        // Valid coordinates + category triggers check immediately
        coordinator.onCoordinatesUpdated(28.6139, 77.2090)
        runCurrent()
        assertEquals(1, queries.size)
        assertEquals(2, queries.single().categoryId)
        assertEquals("Deep pothole near school", queries.single().normalizedTitle)
        assertEquals(DuplicateCheckUiState.None, states.last())
    }

    @Test
    fun duplicateCoordinator_debouncesRapidTitleEdits() = runTest {
        val queries = mutableListOf<DuplicateCheckQuery>()
        val coordinator = DuplicateCheckCoordinator(
            scope = this,
            debounceMillis = 450L,
            fetcher = { query ->
                queries.add(query)
                ApiResult.Success(DuplicateCheckData())
            },
            onStateChanged = {}
        )

        coordinator.onCoordinatesUpdated(28.6139, 77.2090)
        coordinator.onCategorySelected(1)
        runCurrent()
        assertEquals(1, queries.size) // Initial check on category + GPS availability

        // Rapid typing within debounce window
        coordinator.onTitleChanged("Bro")
        advanceTimeBy(150L)
        coordinator.onTitleChanged("Broken")
        advanceTimeBy(150L)
        coordinator.onTitleChanged("Broken streetlight on 5th Ave")
        advanceTimeBy(449L)
        runCurrent()
        assertEquals("Debounce window has not elapsed yet", 1, queries.size)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals("Only final debounced title should execute", 2, queries.size)
        assertEquals("Broken streetlight on 5th Ave", queries.last().normalizedTitle)
    }

    @Test
    fun duplicateCoordinator_discardsStaleInFlightResponseWhenTitleChanges() = runTest {
        val firstGate = CompletableDeferred<ApiResult<DuplicateCheckData>>()
        val secondGate = CompletableDeferred<ApiResult<DuplicateCheckData>>()
        val emitted = mutableListOf<DuplicateCheckUiState>()
        var callCount = 0

        val coordinator = DuplicateCheckCoordinator(
            scope = this,
            debounceMillis = 450L,
            fetcher = {
                callCount++
                if (callCount == 1) firstGate.await() else secondGate.await()
            },
            onStateChanged = { emitted.add(it) }
        )

        coordinator.onCoordinatesUpdated(28.6139, 77.2090)
        coordinator.onCategorySelected(3)
        runCurrent()
        assertEquals(1, callCount)

        // User edits title while first request is still in-flight
        coordinator.onTitleChanged("Overflowing drain at market")
        advanceTimeBy(450L)
        runCurrent()
        assertEquals(2, callCount)

        // First (stale) request resolves late with a misleading suggestion
        val staleSuggestion = DuplicateSuggestion(id = 901, title = "Stale hit")
        firstGate.complete(ApiResult.Success(DuplicateCheckData(hasPotentialDuplicates = true, suggestions = listOf(staleSuggestion))))
        runCurrent()
        assertFalse(
            "Stale first response must be discarded",
            emitted.any { it is DuplicateCheckUiState.Found && it.candidates.any { c -> c.id == 901 } }
        )

        // Second (latest) request completes and becomes active state
        val freshSuggestion = DuplicateSuggestion(id = 902, title = "Drain blocked near gate")
        secondGate.complete(ApiResult.Success(DuplicateCheckData(hasPotentialDuplicates = true, suggestions = listOf(freshSuggestion))))
        runCurrent()
        val lastFound = emitted.last() as DuplicateCheckUiState.Found
        assertEquals(listOf(902), lastFound.candidates.map { it.id })
    }

    @Test
    fun duplicateCoordinator_preservesSupportedStateAcrossRechecks_andResetsCleanly() = runTest {
        var callCount = 0
        var latestState: DuplicateCheckUiState = DuplicateCheckUiState.Idle

        val coordinator = DuplicateCheckCoordinator(
            scope = this,
            debounceMillis = 450L,
            fetcher = {
                callCount++
                // Server might return user_has_supported = false in a cached payload, or updated list
                ApiResult.Success(
                    DuplicateCheckData(
                        hasPotentialDuplicates = true,
                        suggestions = listOf(
                            DuplicateSuggestion(
                                id = 55,
                                title = "Water pipe burst",
                                supporterCount = 4,
                                userHasSupported = false
                            )
                        )
                    )
                )
            },
            onStateChanged = { latestState = it }
        )

        coordinator.onCoordinatesUpdated(19.0760, 72.8777)
        coordinator.onCategorySelected(4)
        runCurrent()

        coordinator.markCandidateSupported(issueId = 55, updatedSupporterCount = 5)
        val afterSupport = latestState as DuplicateCheckUiState.Found
        assertTrue(afterSupport.supportedIds.contains(55))
        assertEquals(5, afterSupport.candidates.single().supporterCount)

        // User edits title triggering a re-check returning candidate 55
        coordinator.onTitleChanged("Major water pipe burst")
        advanceTimeBy(450L)
        runCurrent()
        assertEquals(2, callCount)

        val afterRecheck = latestState as DuplicateCheckUiState.Found
        assertTrue(
            "Previously supported duplicate ID must remain preserved across re-checks",
            afterRecheck.supportedIds.contains(55)
        )

        coordinator.reset()
        assertEquals(DuplicateCheckUiState.Idle, latestState)
    }

    // -------------------------------------------------------------------------
    // Feature 2: CivicFeed Filters & Shared Complaint Links
    // -------------------------------------------------------------------------

    @Test
    fun shareLinkHelper_extractsTokenFromUrlsDeepLinksAndBareTokens() {
        assertEquals(
            "shr_9f8e7d6c5b4a",
            ShareLinkHelper.extractShareToken("https://civicfix.example.org/api/issues/shared/shr_9f8e7d6c5b4a?source=whatsapp#details")
        )
        assertEquals(
            "abc123_XYZ",
            ShareLinkHelper.extractShareToken("http://10.0.2.2:3000/api/issues/shared/abc123_XYZ.")
        )
        assertEquals(
            "deep_token_001",
            ShareLinkHelper.extractShareToken("civicfix://issues/shared/deep_token_001")
        )
        assertEquals(
            "legacy_tok_777",
            ShareLinkHelper.extractShareToken("civicfix://shared/legacy_tok_777")
        )
        assertEquals(
            "shared_tok_2026",
            ShareLinkHelper.extractShareToken("Check this CivicFix issue:\nhttps://host/api/issues/shared/shared_tok_2026\nPlease support!")
        )
        assertEquals(
            "bare_token_99",
            ShareLinkHelper.extractShareToken("  bare_token_99  ")
        )

        assertNull(ShareLinkHelper.extractShareToken(""))
        assertNull(ShareLinkHelper.extractShareToken("abc")) // too short (<6)
        assertNull(ShareLinkHelper.extractShareToken("https://civicfix.example.org/api/feed?tab=latest"))
        assertNull(ShareLinkHelper.extractShareToken("random two words"))
    }

    @Test
    fun shareLinkHelper_enforcesRoleAndDepartmentIsolationRouting() {
        val issueDept4Owner10 = Issue(
            id = 101,
            complaintReference = "CF-101",
            userId = 10,
            title = "Road cave-in",
            departmentId = 4
        )
        val unassignedIssueOwner10 = Issue(
            id = 102,
            complaintReference = "CF-102",
            userId = 10,
            title = "Park bench broken",
            departmentId = null
        )

        val superAdmin = User(id = 1, name = "SA", email = "fixture27@example.com", role = "super_admin", isActive = true)
        val sameDeptAdmin = User(id = 2, name = "DA4", email = "fixture28@example.com", role = "department_admin", isActive = true, departmentId = 4)
        val otherDeptAdmin = User(id = 3, name = "DA7", email = "fixture29@example.com", role = "department_admin", isActive = true, departmentId = 7)
        val ownerCitizen = User(id = 10, name = "Owner", email = "fixture30@example.com", role = "citizen", isActive = true)
        val otherCitizen = User(id = 20, name = "Other", email = "fixture31@example.com", role = "citizen", isActive = true)
        val legacyAdmin = User(id = 99, name = "Legacy", email = "fixture32@example.com", role = "admin", isActive = true)

        assertEquals(SharedIssueDestination.SUPER_ADMIN_DETAIL, ShareLinkHelper.resolveTargetDestination(superAdmin, issueDept4Owner10))
        assertEquals(SharedIssueDestination.DEPARTMENT_ISSUE_DETAIL, ShareLinkHelper.resolveTargetDestination(sameDeptAdmin, issueDept4Owner10))
        assertEquals(SharedIssueDestination.PUBLIC_FEED_DETAIL, ShareLinkHelper.resolveTargetDestination(otherDeptAdmin, issueDept4Owner10))
        assertEquals(SharedIssueDestination.PUBLIC_FEED_DETAIL, ShareLinkHelper.resolveTargetDestination(sameDeptAdmin, unassignedIssueOwner10))
        assertEquals(SharedIssueDestination.CITIZEN_COMPLAINT_DETAIL, ShareLinkHelper.resolveTargetDestination(ownerCitizen, issueDept4Owner10))
        assertEquals(SharedIssueDestination.PUBLIC_FEED_DETAIL, ShareLinkHelper.resolveTargetDestination(otherCitizen, issueDept4Owner10))
        assertEquals(SharedIssueDestination.PUBLIC_FEED_DETAIL, ShareLinkHelper.resolveTargetDestination(legacyAdmin, issueDept4Owner10))
        assertEquals(SharedIssueDestination.PUBLIC_FEED_DETAIL, ShareLinkHelper.resolveTargetDestination(null, issueDept4Owner10))
    }

    @Test
    fun civicFeed_filterStateAndRetrofitContractMatchBackendV2() {
        val defaultFilters = CivicFeedFilterState()
        assertFalse(defaultFilters.hasActiveFilters)
        assertTrue(defaultFilters.copy(categoryId = 2).hasActiveFilters)
        assertTrue(defaultFilters.copy(status = "In Progress").hasActiveFilters)
        assertTrue(defaultFilters.copy(locality = "Indiranagar").hasActiveFilters)

        val feedMethod = ApiService::class.java.declaredMethods.first { it.name == "getCivicFeed" }
        assertEquals("api/feed", feedMethod.getAnnotation(GET::class.java)?.value)
        val feedQueryNames = feedMethod.parameterAnnotations
            .flatten()
            .filterIsInstance<Query>()
            .map { it.value }
            .toSet()
        assertTrue(
            feedQueryNames.containsAll(
                listOf("tab", "latitude", "longitude", "category_id", "status", "locality", "search", "page", "limit")
            )
        )

        val sharedMethod = ApiService::class.java.declaredMethods.first { it.name == "getSharedIssue" }
        assertEquals("api/issues/shared/{shareToken}", sharedMethod.getAnnotation(GET::class.java)?.value)
        val pathParam = sharedMethod.parameterAnnotations
            .flatten()
            .filterIsInstance<Path>()
            .single()
        assertEquals("shareToken", pathParam.value)
    }

    // -------------------------------------------------------------------------
    // Feature 3: Smart Priority Filters across Citizen, Super Admin, Dept Admin
    // -------------------------------------------------------------------------

    @Test
    fun smartPriority_normalizesChipValuesAndMapsToAllThreeEndpoints() {
        assertNull(MyComplaintsViewModel.normalizePriority(null))
        assertNull(MyComplaintsViewModel.normalizePriority(""))
        assertNull(MyComplaintsViewModel.normalizePriority("All"))
        assertNull(MyComplaintsViewModel.normalizePriority("All Priorities"))
        assertEquals("Critical", MyComplaintsViewModel.normalizePriority("Critical"))
        assertEquals("High", MyComplaintsViewModel.normalizePriority(" HIGH "))
        assertEquals("Medium", MyComplaintsViewModel.normalizePriority("Medium"))
        assertEquals("Low", MyComplaintsViewModel.normalizePriority("low"))

        val targets = listOf(
            "getMyIssues" to "api/issues/my",
            "getSuperAdminIssues" to "api/super-admin/issues",
            "getSuperAdminUnassignedIssues" to "api/super-admin/issues/unassigned",
            "getDepartmentAdminIssues" to "api/department-admin/issues"
        )
        targets.forEach { (methodName, expectedPath) ->
            val method = ApiService::class.java.declaredMethods.first { it.name == methodName }
            assertEquals(expectedPath, method.getAnnotation(GET::class.java)?.value)
            val queries = method.parameterAnnotations
                .flatten()
                .filterIsInstance<Query>()
                .map { it.value }
                .toSet()
            assertTrue("$methodName must expose priority_level query", queries.contains("priority_level"))
            assertTrue("$methodName must preserve pagination", queries.containsAll(listOf("page", "limit")))
        }
    }
}
