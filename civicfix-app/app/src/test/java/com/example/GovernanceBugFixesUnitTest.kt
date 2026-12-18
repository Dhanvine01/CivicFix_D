package com.example

import com.example.models.ApiResponse
import com.example.models.AuditChainVerificationData
import com.example.models.CreateDepartmentAdminRequest
import com.example.models.CreateDepartmentRequest
import com.example.models.Department
import com.example.models.DepartmentAdminAccount
import com.example.models.DepartmentAnalyticsLeaderboardData
import com.example.models.FeedComment
import com.example.models.ModerationReportItem
import com.example.models.PaginationMeta
import com.example.models.UpdateDepartmentAdminRequest
import com.example.models.UpdateDepartmentRequest
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.ApiService
import com.example.repositories.PaginatedAuditLogs
import com.example.viewmodels.GovernanceDataSource
import com.example.viewmodels.GovernanceSection
import com.example.viewmodels.SuperAdminGovernanceViewModel
import com.squareup.moshi.Types
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.POST

@OptIn(ExperimentalCoroutinesApi::class)
class GovernanceBugFixesUnitTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    // -------------------------------------------------------------------------
    // BUG 1: Department Admin department assignment persistence & UI resolution
    // -------------------------------------------------------------------------

    @Test
    fun departmentAdminAccount_resolvesDepartmentFromFlatNestedOrDepartmentCache() {
        val moshi = ApiClient.createMoshi()
        val adapter = moshi.adapter(DepartmentAdminAccount::class.java)
        val departments = listOf(
            Department(id = 4, name = "Roads & Bridges", code = "ROADS", isActive = true),
            Department(id = 7, name = "Water Supply", code = "WATER", isActive = true)
        )

        val nestedJson = """
            {
              "id": 21,
              "name": "Meera",
              "email": "fixture18@example.com",
              "department": { "id": 4, "name": "Roads & Bridges", "code": "ROADS", "is_active": true }
            }
        """.trimIndent()
        val nested = adapter.fromJson(nestedJson)!!
        assertEquals(4, nested.effectiveDepartmentId)
        assertEquals("Roads & Bridges", nested.resolveDepartmentName(departments))
        assertEquals("ROADS", nested.resolveDepartmentCode(departments))

        val idOnlyJson = """
            {
              "id": 22,
              "name": "Kabir",
              "email": "fixture19@example.com",
              "department_id": 7
            }
        """.trimIndent()
        val idOnly = adapter.fromJson(idOnlyJson)!!
        assertEquals(7, idOnly.effectiveDepartmentId)
        assertEquals("Water Supply", idOnly.resolveDepartmentName(departments))
        assertEquals("WATER", idOnly.resolveDepartmentCode(departments))
        assertEquals("Department #7", idOnly.resolveDepartmentName(emptyList()))

        val unassigned = DepartmentAdminAccount(id = 23, name = "None", email = "fixture20@example.com")
        assertNull(unassigned.effectiveDepartmentId)
        assertNull(unassigned.resolveDepartmentName(departments))
    }

    @Test
    fun updateDepartmentAdmin_persistsDepartmentId_refreshesAndResolvesName() = runTest(testDispatcher) {
        val fake = FakeGovernanceDataSource().apply {
            departmentsResult = ApiResult.Success(
                listOf(
                    Department(id = 1, name = "Sanitation", code = "SAN", isActive = true),
                    Department(id = 4, name = "Roads & Bridges", code = "ROADS", isActive = true)
                )
            )
            adminsList = mutableListOf(
                DepartmentAdminAccount(id = 10, name = "Anita", email = "fixture21@example.com", departmentId = null)
            )
        }
        val vm = SuperAdminGovernanceViewModel(fake)
        vm.selectSection(GovernanceSection.DEPT_ADMINS)
        advanceUntilIdle()

        val result = vm.updateDepartmentAdmin(
            adminId = 10,
            name = "Anita Rao",
            phone = "9999999999",
            departmentId = 4
        )
        advanceUntilIdle()

        assertTrue(result.success)
        assertEquals(4, fake.lastUpdateRequest?.departmentId)
        assertEquals(1, fake.updateCalls)
        assertEquals(2, fake.getAdminsCalls) // initial load + 1 authoritative refresh

        val state = vm.uiState.value
        assertEquals(1, state.deptAdmins.size)
        val updated = state.deptAdmins.single()
        assertEquals(4, updated.effectiveDepartmentId)
        assertEquals("Roads & Bridges", updated.resolveDepartmentName(state.departments))
    }

    @Test
    fun updateDepartmentAdmin_reportsErrorWhenServerRejectsOrFailsToPersistDepartment() = runTest(testDispatcher) {
        val fake = FakeGovernanceDataSource().apply {
            departmentsResult = ApiResult.Success(
                listOf(Department(id = 4, name = "Roads & Bridges", code = "ROADS", isActive = true))
            )
            adminsList = mutableListOf(
                DepartmentAdminAccount(id = 10, name = "Anita", email = "fixture21@example.com", departmentId = 1)
            )
            // Simulate backend returning old department_id = 1 without saving 4
            ignoreDepartmentOnUpdate = true
        }
        val vm = SuperAdminGovernanceViewModel(fake)
        vm.selectSection(GovernanceSection.DEPT_ADMINS)
        advanceUntilIdle()

        val failedPersist = vm.updateDepartmentAdmin(adminId = 10, name = "Anita", phone = null, departmentId = 4)
        advanceUntilIdle()
        assertFalse("Must never report success when server did not persist department", failedPersist.success)
        assertTrue(failedPersist.message!!.isNotBlank())

        // Missing/invalid departmentId must be rejected client-side
        val invalidDept = vm.updateDepartmentAdmin(adminId = 10, name = "Anita", phone = null, departmentId = null)
        assertFalse(invalidDept.success)
        assertEquals(1, fake.updateCalls) // no extra network call
    }

    // -------------------------------------------------------------------------
    // BUG 2: Duplicate Department Admin Cards Prevention
    // -------------------------------------------------------------------------

    @Test
    fun createAndEditDeptAdmin_preventDoubleSubmissions_andDeduplicateByUniqueId() = runTest(testDispatcher) {
        val gate = CompletableDeferred<ApiResult<DepartmentAdminAccount>>()
        val fake = FakeGovernanceDataSource().apply {
            departmentsResult = ApiResult.Success(
                listOf(Department(id = 2, name = "Water Supply", code = "WATER", isActive = true))
            )
            createAdminGate = gate
        }
        val vm = SuperAdminGovernanceViewModel(fake)
        vm.selectSection(GovernanceSection.DEPT_ADMINS)
        advanceUntilIdle()

        val req = CreateDepartmentAdminRequest(
            name = "Vikram",
            email = "fixture22@example.com",
            password = "Password123!",
            departmentId = 2
        )

        val call1 = async { vm.createDepartmentAdmin(req) }
        testDispatcher.scheduler.runCurrent()
        // Concurrent second tap while first request is still in-flight
        val call2 = vm.createDepartmentAdmin(req)

        assertFalse(call2.success)
        assertTrue(call2.ignoredDuplicate)
        assertEquals("Only one create API call should fire while submitting", 1, fake.createCalls)

        val createdAdmin = DepartmentAdminAccount(
            id = 55,
            name = "Vikram",
            email = "fixture22@example.com",
            departmentId = 2
        )
        // Also simulate backend returning duplicate rows with same id = 55 on refresh
        fake.adminsList = mutableListOf(createdAdmin, createdAdmin.copy(name = "Vikram"))
        gate.complete(ApiResult.Success(createdAdmin))

        val res1 = call1.await()
        advanceUntilIdle()
        assertTrue(res1.success)
        assertEquals("Admin list must deduplicate by unique ID", 1, vm.uiState.value.deptAdmins.size)
        assertEquals(55, vm.uiState.value.deptAdmins.single().id)
    }

    @Test
    fun overlappingLoadActiveSection_cancelsStaleResponseAndPreventsDuplicates() = runTest(testDispatcher) {
        val firstLoadGate = CompletableDeferred<ApiResult<List<DepartmentAdminAccount>>>()
        val secondLoadGate = CompletableDeferred<ApiResult<List<DepartmentAdminAccount>>>()
        val fake = FakeGovernanceDataSource().apply {
            departmentsResult = ApiResult.Success(
                listOf(Department(id = 3, name = "Power", code = "PWR", isActive = true))
            )
            adminLoadQueue.addAll(listOf(firstLoadGate, secondLoadGate))
        }
        val vm = SuperAdminGovernanceViewModel(fake)

        vm.selectSection(GovernanceSection.DEPT_ADMINS)
        testDispatcher.scheduler.runCurrent()
        // Second refresh triggers while first is still pending
        vm.loadActiveSection()
        testDispatcher.scheduler.runCurrent()

        val staleAdmin = DepartmentAdminAccount(id = 1, name = "Stale", email = "fixture23@example.com", departmentId = 3)
        val freshAdmin = DepartmentAdminAccount(id = 2, name = "Fresh", email = "fixture24@example.com", departmentId = 3)

        secondLoadGate.complete(ApiResult.Success(listOf(freshAdmin)))
        firstLoadGate.complete(ApiResult.Success(listOf(staleAdmin, freshAdmin)))
        advanceUntilIdle()

        assertEquals(listOf(2), vm.uiState.value.deptAdmins.map { it.id })
    }

    // -------------------------------------------------------------------------
    // BUG 3: Global Governance Leaderboard JSON Parsing & States
    // -------------------------------------------------------------------------

    @Test
    fun leaderboardDeserializer_handlesObjectWrappersEmptyObjectAndDirectArray() {
        val moshi = ApiClient.createMoshi()
        val responseType = Types.newParameterizedType(
            ApiResponse::class.java,
            DepartmentAnalyticsLeaderboardData::class.java
        )
        val adapter = moshi.adapter<ApiResponse<DepartmentAnalyticsLeaderboardData>>(responseType)

        val objectWithDepartmentsJson = """
            {
              "success": true,
              "message": "Leaderboard fetched",
              "data": {
                "summary": {
                  "total_departments": 2,
                  "total_complaints": 50,
                  "resolved_count": 40,
                  "avg_resolution_rate_percent": 80.0
                },
                "departments": [
                  {
                    "department_id": 1,
                    "department_name": "Roads & Bridges",
                    "code": "ROADS",
                    "rank": 1,
                    "total_assigned": 30,
                    "resolved_count": 25,
                    "resolution_rate_percent": 83.3,
                    "avg_resolution_hours": 14.5,
                    "avg_resolution_rating": 4.6,
                    "feedback_count": 12
                  }
                ]
              }
            }
        """.trimIndent()
        val parsedObj = adapter.fromJson(objectWithDepartmentsJson)!!
        assertTrue(parsedObj.success)
        assertEquals(2, parsedObj.data?.summary?.totalDepartments)
        assertEquals(1, parsedObj.data?.effectiveRows?.size)
        val first = parsedObj.data!!.effectiveRows.single()
        assertEquals("Roads & Bridges", first.effectiveName)
        assertEquals("ROADS", first.effectiveCode)
        assertEquals(30, first.effectiveTotal)
        assertEquals(83.3, first.effectiveResolutionRate!!, 0.01)

        val objectWithLeaderboardKeyJson = """
            {
              "success": true,
              "data": {
                "leaderboard": [
                  {
                    "id": 2,
                    "department": { "id": 2, "name": "Water Supply", "code": "WATER" },
                    "total_issues": 20,
                    "total_resolved": 15
                  }
                ]
              }
            }
        """.trimIndent()
        val parsedLeaderboard = adapter.fromJson(objectWithLeaderboardKeyJson)!!
        assertEquals(1, parsedLeaderboard.data?.effectiveRows?.size)
        assertEquals("Water Supply", parsedLeaderboard.data!!.effectiveRows.single().effectiveName)
        assertEquals(15, parsedLeaderboard.data!!.effectiveRows.single().effectiveResolved)

        val emptyObjectJson = """{ "success": true, "data": { "departments": [] } }"""
        val parsedEmpty = adapter.fromJson(emptyObjectJson)!!
        assertTrue(parsedEmpty.data!!.effectiveRows.isEmpty())

        val directArrayJson = """
            {
              "success": true,
              "data": [
                { "department_id": 9, "name": "Sanitation", "total_assigned": 10, "resolved_count": 9 }
              ]
            }
        """.trimIndent()
        val parsedArray = adapter.fromJson(directArrayJson)!!
        assertEquals(1, parsedArray.data?.effectiveRows?.size)
        assertEquals("Sanitation", parsedArray.data!!.effectiveRows.single().effectiveName)
    }

    @Test
    fun governanceViewModel_leaderboardHandlesLoadingSuccessEmptyAndErrorStates() = runTest(testDispatcher) {
        val gate = CompletableDeferred<ApiResult<DepartmentAnalyticsLeaderboardData>>()
        val fake = FakeGovernanceDataSource().apply {
            leaderboardQueue.add(gate)
        }
        val vm = SuperAdminGovernanceViewModel(fake)

        // Loading state
        vm.selectSection(GovernanceSection.LEADERBOARD)
        testDispatcher.scheduler.runCurrent()
        assertTrue(vm.uiState.value.isLoading)

        // Empty success state
        gate.complete(ApiResult.Success(DepartmentAnalyticsLeaderboardData(departments = emptyList())))
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isLoading)
        assertNull(vm.uiState.value.errorMessage)
        assertTrue(vm.uiState.value.leaderboardRows.isEmpty())

        // Error state
        val errGate = CompletableDeferred<ApiResult<DepartmentAnalyticsLeaderboardData>>()
        fake.leaderboardQueue.add(errGate)
        vm.loadActiveSection()
        testDispatcher.scheduler.runCurrent()
        errGate.complete(ApiResult.Error("Server error (500)", httpStatus = 500))
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isLoading)
        assertEquals("Server error (500)", vm.uiState.value.errorMessage)
    }

    @Test
    fun rbacEndpoints_preserveSuperAdminAndDepartmentAdminSeparation() {
        val methods = ApiService::class.java.declaredMethods.associateBy { it.name }
        assertEquals(
            "api/super-admin/analytics/departments",
            methods["getSuperAdminDepartmentAnalytics"]?.getAnnotation(GET::class.java)?.value
        )
        assertEquals(
            "api/super-admin/department-admins",
            methods["getSuperAdminDepartmentAdmins"]?.getAnnotation(GET::class.java)?.value
        )
        assertEquals(
            "api/super-admin/department-admins",
            methods["createDepartmentAdmin"]?.getAnnotation(POST::class.java)?.value
        )
        assertEquals(
            "api/super-admin/department-admins/{id}",
            methods["updateDepartmentAdmin"]?.getAnnotation(PATCH::class.java)?.value
        )
        assertEquals(
            "api/department-admin/analytics",
            methods["getDepartmentAdminAnalytics"]?.getAnnotation(GET::class.java)?.value
        )
        assertEquals(
            "api/department-admin/issues",
            methods["getDepartmentAdminIssues"]?.getAnnotation(GET::class.java)?.value
        )
    }

    private class FakeGovernanceDataSource : GovernanceDataSource {
        var departmentsResult: ApiResult<List<Department>> = ApiResult.Success(emptyList())
        var adminsList: MutableList<DepartmentAdminAccount> = mutableListOf()
        var createAdminGate: CompletableDeferred<ApiResult<DepartmentAdminAccount>>? = null
        val adminLoadQueue = ArrayDeque<CompletableDeferred<ApiResult<List<DepartmentAdminAccount>>>>()
        val leaderboardQueue = ArrayDeque<CompletableDeferred<ApiResult<DepartmentAnalyticsLeaderboardData>>>()

        var createCalls = 0
        var updateCalls = 0
        var getAdminsCalls = 0
        var lastUpdateRequest: UpdateDepartmentAdminRequest? = null
        var ignoreDepartmentOnUpdate = false

        override suspend fun getLeaderboard(): ApiResult<DepartmentAnalyticsLeaderboardData> {
            return if (leaderboardQueue.isNotEmpty()) {
                leaderboardQueue.removeFirst().await()
            } else {
                ApiResult.Success(DepartmentAnalyticsLeaderboardData())
            }
        }

        override suspend fun getDepartments(includeInactive: Boolean) = departmentsResult

        override suspend fun createDepartment(request: CreateDepartmentRequest) =
            ApiResult.Error("Not used")

        override suspend fun updateDepartment(id: Int, request: UpdateDepartmentRequest) =
            ApiResult.Error("Not used")

        override suspend fun getDepartmentAdmins(): ApiResult<List<DepartmentAdminAccount>> {
            getAdminsCalls++
            return if (adminLoadQueue.isNotEmpty()) {
                adminLoadQueue.removeFirst().await()
            } else {
                ApiResult.Success(adminsList.toList())
            }
        }

        override suspend fun createDepartmentAdmin(
            request: CreateDepartmentAdminRequest
        ): ApiResult<DepartmentAdminAccount> {
            createCalls++
            createAdminGate?.let { return it.await() }
            val created = DepartmentAdminAccount(
                id = 100 + createCalls,
                name = request.name,
                email = request.email,
                phone = request.phone,
                departmentId = request.departmentId
            )
            adminsList.add(created)
            return ApiResult.Success(created)
        }

        override suspend fun updateDepartmentAdmin(
            id: Int,
            request: UpdateDepartmentAdminRequest
        ): ApiResult<DepartmentAdminAccount> {
            updateCalls++
            lastUpdateRequest = request
            val existing = adminsList.firstOrNull { it.id == id }
                ?: return ApiResult.Error("Not found", httpStatus = 404)
            val updated = existing.copy(
                name = request.name ?: existing.name,
                phone = request.phone ?: existing.phone,
                departmentId = if (ignoreDepartmentOnUpdate) existing.departmentId else request.departmentId
            )
            val idx = adminsList.indexOfFirst { it.id == id }
            if (idx >= 0) adminsList[idx] = updated
            return ApiResult.Success(updated)
        }

        override suspend fun activateDepartmentAdmin(id: Int, reason: String?) =
            ApiResult.Error("Not used")

        override suspend fun deactivateDepartmentAdmin(id: Int, reason: String?) =
            ApiResult.Error("Not used")

        override suspend fun getModerationReports(): ApiResult<List<ModerationReportItem>> =
            ApiResult.Success(emptyList())

        override suspend fun reviewModerationReport(reportId: Int, status: String, reviewNotes: String?) =
            ApiResult.Error("Not used")

        override suspend fun moderateComment(commentId: Int, moderationStatus: String, reason: String?) =
            ApiResult.Error("Not used")

        override suspend fun getAuditLogs(page: Int, limit: Int): ApiResult<PaginatedAuditLogs> =
            ApiResult.Success(PaginatedAuditLogs(emptyList(), PaginationMeta()))

        override suspend fun verifyAuditChain() =
            ApiResult.Success(AuditChainVerificationData(valid = true))
    }
}
