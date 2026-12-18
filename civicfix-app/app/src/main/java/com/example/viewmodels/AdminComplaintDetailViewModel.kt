package com.example.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.models.AdminIssueDetail
import com.example.models.BackendTimelineEvent
import com.example.models.Department
import com.example.models.DepartmentAdminAccount
import com.example.models.JurisdictionItem
import com.example.models.WorkloadSuggestionData
import com.example.network.ApiResult
import com.example.repositories.IssueRepository
import com.example.repositories.SuperAdminRepository
import com.example.repositories.V3CivicRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed class AdminStatusUpdateState {
    data object Idle : AdminStatusUpdateState()
    data object Submitting : AdminStatusUpdateState()
    data class Success(val newStatus: String, val message: String) : AdminStatusUpdateState()
    data class Error(val message: String) : AdminStatusUpdateState()
}

data class AdminComplaintDetailUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val detail: AdminIssueDetail? = null,
    val backendTimeline: List<BackendTimelineEvent> = emptyList(),
    val errorMessage: String? = null,
    val isNetworkError: Boolean = false
)

/**
 * ViewModel for Super Admin Complaint Detail & Governance Workflow screen (V3).
 * Uses /api/super-admin/issues/:id, /api/issues/:id/timeline, /api/workload/suggest-assignee,
 * and /api/issues/:id/jurisdiction.
 */
class AdminComplaintDetailViewModel(
    private val superAdminRepository: SuperAdminRepository = SuperAdminRepository(),
    private val issueRepository: IssueRepository = IssueRepository(),
    private val v3Repository: V3CivicRepository = V3CivicRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(AdminComplaintDetailUiState(isLoading = true))
    val uiState: StateFlow<AdminComplaintDetailUiState> = _uiState.asStateFlow()

    private val _updateState = MutableStateFlow<AdminStatusUpdateState>(AdminStatusUpdateState.Idle)
    val updateState: StateFlow<AdminStatusUpdateState> = _updateState.asStateFlow()

    var hasUpdatedStatus: Boolean = false
        private set

    fun loadDetail(issueId: Int, isPullToRefresh: Boolean = false) {
        val current = _uiState.value
        _uiState.value = current.copy(
            isLoading = !isPullToRefresh && current.detail == null,
            isRefreshing = isPullToRefresh,
            errorMessage = null,
            isNetworkError = false
        )

        viewModelScope.launch {
            coroutineScope {
                val detailDeferred = async { superAdminRepository.getIssueDetail(issueId) }
                val timelineDeferred = async { issueRepository.getIssueTimeline(issueId) }

                val res = detailDeferred.await()
                val timelineRes = timelineDeferred.await()

                when (res) {
                    is ApiResult.Success -> {
                        val events = (timelineRes as? ApiResult.Success)?.data?.effectiveEvents
                            ?: _uiState.value.backendTimeline
                        _uiState.value = AdminComplaintDetailUiState(
                            isLoading = false,
                            isRefreshing = false,
                            detail = res.data,
                            backendTimeline = events,
                            errorMessage = null,
                            isNetworkError = false
                        )
                    }
                    is ApiResult.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = res.message,
                            isNetworkError = res.isNetworkError
                        )
                    }
                }
            }
        }
    }

    fun updateStatus(
        issueId: Int,
        nextStatus: String,
        assignedDepartment: String?,
        remarks: String?
    ) {
        if (_updateState.value is AdminStatusUpdateState.Submitting) return
        _updateState.value = AdminStatusUpdateState.Submitting

        viewModelScope.launch {
            when (
                val res = superAdminRepository.updateStatus(
                    issueId = issueId,
                    status = nextStatus,
                    remarks = remarks,
                    assignedDepartment = assignedDepartment
                )
            ) {
                is ApiResult.Success -> {
                    hasUpdatedStatus = true
                    _updateState.value = AdminStatusUpdateState.Success(
                        newStatus = res.data.status,
                        message = res.message.takeIf { it.isNotBlank() }
                            ?: "Status updated to ${res.data.status}."
                    )
                    loadDetail(issueId, isPullToRefresh = false)
                }
                is ApiResult.Error -> {
                    _updateState.value = AdminStatusUpdateState.Error(res.message)
                }
            }
        }
    }

    fun verifyIssue(issueId: Int, remarks: String?) {
        if (_updateState.value is AdminStatusUpdateState.Submitting) return
        _updateState.value = AdminStatusUpdateState.Submitting
        viewModelScope.launch {
            when (val res = superAdminRepository.verifyIssue(issueId, remarks)) {
                is ApiResult.Success -> {
                    hasUpdatedStatus = true
                    _updateState.value = AdminStatusUpdateState.Success(
                        newStatus = res.data.status,
                        message = res.message.ifBlank { "Complaint verified successfully." }
                    )
                    loadDetail(issueId, isPullToRefresh = false)
                }
                is ApiResult.Error -> _updateState.value = AdminStatusUpdateState.Error(res.message)
            }
        }
    }

    fun assignIssue(
        issueId: Int,
        departmentId: Int,
        adminId: Int?,
        remarks: String?,
        useWorkloadBalancer: Boolean? = null
    ) {
        if (_updateState.value is AdminStatusUpdateState.Submitting) return
        _updateState.value = AdminStatusUpdateState.Submitting
        viewModelScope.launch {
            when (
                val res = superAdminRepository.assignIssue(
                    issueId = issueId,
                    departmentId = departmentId,
                    adminId = adminId,
                    remarks = remarks,
                    useWorkloadBalancer = useWorkloadBalancer
                )
            ) {
                is ApiResult.Success -> {
                    hasUpdatedStatus = true
                    _updateState.value = AdminStatusUpdateState.Success(
                        newStatus = res.data.status,
                        message = res.message.ifBlank { "Complaint assigned successfully." }
                    )
                    loadDetail(issueId, isPullToRefresh = false)
                }
                is ApiResult.Error -> _updateState.value = AdminStatusUpdateState.Error(res.message)
            }
        }
    }

    fun reassignIssue(issueId: Int, departmentId: Int, adminId: Int, reason: String, remarks: String?) {
        if (_updateState.value is AdminStatusUpdateState.Submitting) return
        _updateState.value = AdminStatusUpdateState.Submitting
        viewModelScope.launch {
            when (val res = superAdminRepository.reassignIssue(issueId, departmentId, adminId, reason, remarks)) {
                is ApiResult.Success -> {
                    hasUpdatedStatus = true
                    _updateState.value = AdminStatusUpdateState.Success(
                        newStatus = res.data.status,
                        message = res.message.ifBlank { "Complaint reassigned atomically." }
                    )
                    loadDetail(issueId, isPullToRefresh = false)
                }
                is ApiResult.Error -> _updateState.value = AdminStatusUpdateState.Error(res.message)
            }
        }
    }

    fun rejectIssue(issueId: Int, reason: String) {
        if (_updateState.value is AdminStatusUpdateState.Submitting) return
        _updateState.value = AdminStatusUpdateState.Submitting
        viewModelScope.launch {
            when (val res = superAdminRepository.rejectIssue(issueId, reason)) {
                is ApiResult.Success -> {
                    hasUpdatedStatus = true
                    _updateState.value = AdminStatusUpdateState.Success(
                        newStatus = res.data.status,
                        message = res.message.ifBlank { "Complaint rejected." }
                    )
                    loadDetail(issueId, isPullToRefresh = false)
                }
                is ApiResult.Error -> _updateState.value = AdminStatusUpdateState.Error(res.message)
            }
        }
    }

    fun updatePriorityFactors(issueId: Int, severityLevel: String?, safetyImpact: Int?, remarks: String?) {
        if (_updateState.value is AdminStatusUpdateState.Submitting) return
        _updateState.value = AdminStatusUpdateState.Submitting
        viewModelScope.launch {
            when (val res = superAdminRepository.updatePriorityFactors(issueId, severityLevel, safetyImpact, remarks)) {
                is ApiResult.Success -> {
                    hasUpdatedStatus = true
                    _updateState.value = AdminStatusUpdateState.Success(
                        newStatus = res.data.status,
                        message = res.message.ifBlank { "Priority factors updated." }
                    )
                    loadDetail(issueId, isPullToRefresh = false)
                }
                is ApiResult.Error -> _updateState.value = AdminStatusUpdateState.Error(res.message)
            }
        }
    }

    suspend fun loadActiveDepartments(): ApiResult<List<Department>> =
        superAdminRepository.getDepartments(includeInactive = false)

    suspend fun loadActiveDepartmentAdmins(departmentId: Int? = null): ApiResult<List<DepartmentAdminAccount>> =
        superAdminRepository.getDepartmentAdmins(departmentId = departmentId, isActive = true)

    suspend fun suggestWorkloadAssignee(departmentId: Int, issueId: Int): ApiResult<WorkloadSuggestionData> =
        v3Repository.suggestWorkloadAssignee(departmentId = departmentId, issueId = issueId)

    suspend fun loadAvailableJurisdictions(): ApiResult<List<JurisdictionItem>> =
        when (val res = v3Repository.getJurisdictions(includeInactive = false)) {
            is ApiResult.Success -> ApiResult.Success(res.data.effectiveItems.filter { it.isActive })
            is ApiResult.Error -> res
        }

    fun updateIssueJurisdiction(issueId: Int, jurisdictionId: Int) {
        if (_updateState.value is AdminStatusUpdateState.Submitting) return
        _updateState.value = AdminStatusUpdateState.Submitting
        viewModelScope.launch {
            when (val res = v3Repository.updateIssueJurisdiction(issueId, jurisdictionId)) {
                is ApiResult.Success -> {
                    hasUpdatedStatus = true
                    _updateState.value = AdminStatusUpdateState.Success(
                        newStatus = res.data.status,
                        message = res.message.ifBlank { "Complaint ward/jurisdiction updated." }
                    )
                    loadDetail(issueId, isPullToRefresh = false)
                }
                is ApiResult.Error -> _updateState.value = AdminStatusUpdateState.Error(res.message)
            }
        }
    }

    fun clearUpdateState() {
        _updateState.value = AdminStatusUpdateState.Idle
    }
}
