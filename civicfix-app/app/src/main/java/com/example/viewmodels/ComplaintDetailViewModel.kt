package com.example.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.models.BackendTimelineEvent
import com.example.models.CreateSubscriptionRequest
import com.example.models.FeedbackItem
import com.example.models.Issue
import com.example.models.JurisdictionItem
import com.example.models.ResolutionEvidenceItem
import com.example.models.StatusHistoryItem
import com.example.network.ApiResult
import com.example.repositories.FeedbackRepository
import com.example.repositories.IssueRepository
import com.example.repositories.V3CivicRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

sealed class ComplaintDetailActionState {
    data object Idle : ComplaintDetailActionState()
    data object Submitting : ComplaintDetailActionState()
    data class Success(val message: String, val deleted: Boolean = false) : ComplaintDetailActionState()
    data class Error(val message: String) : ComplaintDetailActionState()
}

data class ComplaintDetailUiState(
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val issue: Issue? = null,
    val history: List<StatusHistoryItem> = emptyList(),
    val evidence: List<ResolutionEvidenceItem> = emptyList(),
    val backendTimeline: List<BackendTimelineEvent> = emptyList(),
    val feedbackList: List<FeedbackItem> = emptyList(),
    val subscriptionId: Int? = null,
    val errorMessage: String? = null,
    val isNetworkError: Boolean = false
)

/**
 * ViewModel for Citizen Complaint Detail screen (V3).
 * Loads issue detail, backend unified timeline, status timeline, resolution evidence,
 * issue subscription status, and feedback in parallel.
 */
class ComplaintDetailViewModel(
    private val issueRepository: IssueRepository = IssueRepository(),
    private val feedbackRepository: FeedbackRepository = FeedbackRepository(),
    private val v3Repository: V3CivicRepository = V3CivicRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow(ComplaintDetailUiState(isLoading = true))
    val uiState: StateFlow<ComplaintDetailUiState> = _uiState.asStateFlow()

    private val _actionState = MutableStateFlow<ComplaintDetailActionState>(ComplaintDetailActionState.Idle)
    val actionState: StateFlow<ComplaintDetailActionState> = _actionState.asStateFlow()

    var hasMutatedIssue: Boolean = false
        private set

    fun loadComplaint(issueId: Int, isPullToRefresh: Boolean = false) {
        val current = _uiState.value
        _uiState.value = current.copy(
            isLoading = !isPullToRefresh && current.issue == null,
            isRefreshing = isPullToRefresh,
            errorMessage = null,
            isNetworkError = false
        )

        viewModelScope.launch {
            coroutineScope {
                val issueDeferred = async { issueRepository.getIssueById(issueId) }
                val historyDeferred = async { issueRepository.getIssueHistory(issueId) }
                val evidenceDeferred = async { issueRepository.getIssueEvidence(issueId) }
                val timelineDeferred = async { issueRepository.getIssueTimeline(issueId) }
                val feedbackDeferred = async { feedbackRepository.getIssueFeedback(issueId) }
                val subsDeferred = async { v3Repository.getSubscriptions(subscriptionType = "issue") }

                val issueRes = issueDeferred.await()
                val historyRes = historyDeferred.await()
                val evidenceRes = evidenceDeferred.await()
                val timelineRes = timelineDeferred.await()
                val feedbackRes = feedbackDeferred.await()
                val subsRes = subsDeferred.await()

                when (issueRes) {
                    is ApiResult.Success -> {
                        val timeline = (historyRes as? ApiResult.Success)?.data ?: _uiState.value.history
                        val evidence = (evidenceRes as? ApiResult.Success)?.data ?: _uiState.value.evidence
                        val backendEvents = (timelineRes as? ApiResult.Success)?.data?.effectiveEvents
                            ?: _uiState.value.backendTimeline
                        val feedback = (feedbackRes as? ApiResult.Success)?.data?.effectiveEntries ?: _uiState.value.feedbackList
                        val matchingSubId = (subsRes as? ApiResult.Success)?.data
                            ?.firstOrNull { it.issueId == issueId && it.isActive }?.id
                        _uiState.value = ComplaintDetailUiState(
                            isLoading = false,
                            isRefreshing = false,
                            issue = issueRes.data,
                            history = timeline,
                            evidence = evidence,
                            backendTimeline = backendEvents,
                            feedbackList = feedback,
                            subscriptionId = matchingSubId,
                            errorMessage = null,
                            isNetworkError = false
                        )
                    }
                    is ApiResult.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            isRefreshing = false,
                            errorMessage = issueRes.message,
                            isNetworkError = issueRes.isNetworkError
                        )
                    }
                }
            }
        }
    }

    fun toggleIssueSubscription(issueId: Int) {
        if (_actionState.value is ComplaintDetailActionState.Submitting) return
        _actionState.value = ComplaintDetailActionState.Submitting
        val existingSubId = _uiState.value.subscriptionId
        viewModelScope.launch {
            if (existingSubId != null) {
                when (val res = v3Repository.deleteSubscription(existingSubId)) {
                    is ApiResult.Success -> {
                        _uiState.value = _uiState.value.copy(subscriptionId = null)
                        _actionState.value = ComplaintDetailActionState.Success("Unsubscribed from complaint updates.")
                    }
                    is ApiResult.Error -> {
                        _actionState.value = ComplaintDetailActionState.Error(res.message)
                    }
                }
            } else {
                when (
                    val res = v3Repository.createSubscription(
                        CreateSubscriptionRequest(subscriptionType = "issue", issueId = issueId)
                    )
                ) {
                    is ApiResult.Success -> {
                        _uiState.value = _uiState.value.copy(subscriptionId = res.data.id)
                        _actionState.value = ComplaintDetailActionState.Success("Subscribed to complaint updates.")
                    }
                    is ApiResult.Error -> {
                        _actionState.value = ComplaintDetailActionState.Error(res.message)
                    }
                }
            }
        }
    }

    suspend fun loadAvailableJurisdictions(): ApiResult<List<JurisdictionItem>> {
        return when (val res = v3Repository.getJurisdictions(includeInactive = false)) {
            is ApiResult.Success -> ApiResult.Success(res.data.effectiveItems.filter { it.isActive })
            is ApiResult.Error -> res
        }
    }

    fun updateIssueJurisdiction(issueId: Int, jurisdictionId: Int) {
        if (_actionState.value is ComplaintDetailActionState.Submitting) return
        _actionState.value = ComplaintDetailActionState.Submitting
        viewModelScope.launch {
            when (val res = issueRepository.updateIssueJurisdiction(issueId, jurisdictionId)) {
                is ApiResult.Success -> {
                    hasMutatedIssue = true
                    _uiState.value = _uiState.value.copy(issue = res.data)
                    _actionState.value = ComplaintDetailActionState.Success("Ward / jurisdiction updated.")
                    loadComplaint(issueId, isPullToRefresh = false)
                }
                is ApiResult.Error -> _actionState.value = ComplaintDetailActionState.Error(res.message)
            }
        }
    }

    fun updatePendingIssue(issueId: Int, title: String, description: String, address: String) {
        if (_actionState.value is ComplaintDetailActionState.Submitting) return
        _actionState.value = ComplaintDetailActionState.Submitting

        viewModelScope.launch {
            val plainText = "text/plain".toMediaType()
            val result = issueRepository.updatePendingIssue(
                issueId = issueId,
                title = title.trim().toRequestBody(plainText),
                description = description.trim().toRequestBody(plainText),
                address = address.trim().toRequestBody(plainText)
            )
            when (result) {
                is ApiResult.Success -> {
                    hasMutatedIssue = true
                    _uiState.value = _uiState.value.copy(issue = result.data)
                    _actionState.value = ComplaintDetailActionState.Success(
                        message = result.message.takeIf { it.isNotBlank() } ?: "Complaint updated successfully."
                    )
                    loadComplaint(issueId, isPullToRefresh = false)
                }
                is ApiResult.Error -> {
                    _actionState.value = ComplaintDetailActionState.Error(result.message)
                }
            }
        }
    }

    fun deletePendingIssue(issueId: Int) {
        if (_actionState.value is ComplaintDetailActionState.Submitting) return
        _actionState.value = ComplaintDetailActionState.Submitting

        viewModelScope.launch {
            when (val result = issueRepository.deleteIssue(issueId)) {
                is ApiResult.Success -> {
                    hasMutatedIssue = true
                    _actionState.value = ComplaintDetailActionState.Success(
                        message = result.message.takeIf { it.isNotBlank() } ?: "Complaint deleted successfully.",
                        deleted = true
                    )
                }
                is ApiResult.Error -> {
                    _actionState.value = ComplaintDetailActionState.Error(result.message)
                }
            }
        }
    }

    fun confirmResolution(issueId: Int, notes: String?) {
        if (_actionState.value is ComplaintDetailActionState.Submitting) return
        _actionState.value = ComplaintDetailActionState.Submitting

        viewModelScope.launch {
            when (val result = issueRepository.confirmResolution(issueId, notes)) {
                is ApiResult.Success -> {
                    hasMutatedIssue = true
                    _uiState.value = _uiState.value.copy(issue = result.data)
                    _actionState.value = ComplaintDetailActionState.Success(
                        message = result.message.takeIf { it.isNotBlank() }
                            ?: "Resolution confirmed! Complaint is now Closed."
                    )
                    loadComplaint(issueId, isPullToRefresh = false)
                }
                is ApiResult.Error -> {
                    _actionState.value = ComplaintDetailActionState.Error(result.message)
                }
            }
        }
    }

    fun disputeResolution(issueId: Int, reason: String) {
        if (_actionState.value is ComplaintDetailActionState.Submitting) return
        _actionState.value = ComplaintDetailActionState.Submitting

        viewModelScope.launch {
            when (val result = issueRepository.disputeResolution(issueId, reason)) {
                is ApiResult.Success -> {
                    hasMutatedIssue = true
                    _uiState.value = _uiState.value.copy(issue = result.data)
                    _actionState.value = ComplaintDetailActionState.Success(
                        message = result.message.takeIf { it.isNotBlank() }
                            ?: "Resolution disputed and escalated for Super Admin review."
                    )
                    loadComplaint(issueId, isPullToRefresh = false)
                }
                is ApiResult.Error -> {
                    _actionState.value = ComplaintDetailActionState.Error(result.message)
                }
            }
        }
    }

    fun reopenResolvedIssue(issueId: Int, remarks: String?) {
        if (_actionState.value is ComplaintDetailActionState.Submitting) return
        _actionState.value = ComplaintDetailActionState.Submitting

        viewModelScope.launch {
            when (val result = issueRepository.reopenResolvedIssue(issueId, remarks)) {
                is ApiResult.Success -> {
                    hasMutatedIssue = true
                    _uiState.value = _uiState.value.copy(issue = result.data)
                    _actionState.value = ComplaintDetailActionState.Success(
                        message = result.message.takeIf { it.isNotBlank() }
                            ?: "Complaint reopened and returned to Pending status."
                    )
                    loadComplaint(issueId, isPullToRefresh = false)
                }
                is ApiResult.Error -> {
                    _actionState.value = ComplaintDetailActionState.Error(result.message)
                }
            }
        }
    }

    fun submitFeedback(
        issueId: Int,
        resolutionRating: Int,
        serviceRating: Int,
        comment: String?,
        isPublicComment: Boolean
    ) {
        if (_actionState.value is ComplaintDetailActionState.Submitting) return
        _actionState.value = ComplaintDetailActionState.Submitting

        viewModelScope.launch {
            when (
                val result = feedbackRepository.submitFeedback(
                    issueId = issueId,
                    resolutionRating = resolutionRating,
                    serviceRating = serviceRating,
                    comment = comment,
                    isPublicComment = isPublicComment
                )
            ) {
                is ApiResult.Success -> {
                    hasMutatedIssue = true
                    _actionState.value = ComplaintDetailActionState.Success(
                        message = result.message.takeIf { it.isNotBlank() }
                            ?: "Thank you! Your feedback has been recorded."
                    )
                    loadComplaint(issueId, isPullToRefresh = false)
                }
                is ApiResult.Error -> {
                    _actionState.value = ComplaintDetailActionState.Error(result.message)
                }
            }
        }
    }

    fun clearActionState() {
        _actionState.value = ComplaintDetailActionState.Idle
    }
}
