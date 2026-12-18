package com.example.utils

import com.example.models.DuplicateCheckData
import com.example.network.ApiResult
import com.example.viewmodels.DuplicateCheckUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class DuplicateCheckQuery(
    val latitude: Double,
    val longitude: Double,
    val categoryId: Int,
    val normalizedTitle: String?,
    val normalizedDescription: String? = null,
    val normalizedLocality: String? = null
)

/**
 * Coordinates duplicate complaint checks on the Report Issue screen:
 * - Requires both valid GPS coordinates and a selected category before querying.
 * - Debounces rapid complaint title edits.
 * - Cancels in-flight checks and discards stale responses if inputs changed.
 * - Preserves "Supported" candidate state across duplicate re-checks.
 */
class DuplicateCheckCoordinator(
    private val scope: CoroutineScope,
    private val debounceMillis: Long = DEFAULT_DEBOUNCE_MS,
    private val fetcher: suspend (DuplicateCheckQuery) -> ApiResult<DuplicateCheckData>,
    private val onStateChanged: (DuplicateCheckUiState) -> Unit
) {

    private var latestLatitude: Double? = null
    private var latestLongitude: Double? = null
    private var latestCategoryId: Int? = null
    private var latestTitle: String = ""
    private var latestDescription: String = ""
    private var latestLocality: String = ""

    private var activeJob: Job? = null
    private var requestSequence: Long = 0L
    private var lastCompletedQuery: DuplicateCheckQuery? = null
    private val supportedCandidateIds = mutableSetOf<Int>()
    private var currentState: DuplicateCheckUiState = DuplicateCheckUiState.Idle

    fun onTitleChanged(rawTitle: String) {
        latestTitle = rawTitle
        scheduleDebouncedQuery()
    }

    fun onDescriptionChanged(rawDescription: String) {
        latestDescription = rawDescription
        scheduleDebouncedQuery()
    }

    fun onLocalityChanged(rawLocality: String) {
        latestLocality = rawLocality
        scheduleDebouncedQuery()
    }

    private fun scheduleDebouncedQuery() {
        val query = buildQueryOrNull()
        if (query == null) {
            activeJob?.cancel()
            requestSequence++
            if (currentState is DuplicateCheckUiState.Checking) {
                emitState(DuplicateCheckUiState.Idle)
            }
            return
        }
        if (query == lastCompletedQuery &&
            (currentState is DuplicateCheckUiState.Found || currentState is DuplicateCheckUiState.None)
        ) {
            activeJob?.cancel()
            return
        }

        activeJob?.cancel()
        val seq = ++requestSequence
        activeJob = scope.launch {
            delay(debounceMillis)
            if (seq != requestSequence) return@launch
            val latestQuery = buildQueryOrNull() ?: return@launch
            if (latestQuery != query) return@launch
            executeQuery(latestQuery, seq)
        }
    }

    fun onCategorySelected(categoryId: Int) {
        latestCategoryId = categoryId
        triggerImmediateCheck(force = false)
    }

    fun onCoordinatesUpdated(latitude: Double, longitude: Double) {
        latestLatitude = latitude
        latestLongitude = longitude
        triggerImmediateCheck(force = false)
    }

    fun triggerImmediateCheck(titleOverride: String? = null, force: Boolean = false) {
        if (titleOverride != null) {
            latestTitle = titleOverride
        }
        val query = buildQueryOrNull()
        if (query == null) {
            activeJob?.cancel()
            requestSequence++
            if (currentState !is DuplicateCheckUiState.Idle) {
                emitState(DuplicateCheckUiState.Idle)
            }
            return
        }
        if (!force && query == lastCompletedQuery &&
            (currentState is DuplicateCheckUiState.Found || currentState is DuplicateCheckUiState.None)
        ) {
            return
        }

        activeJob?.cancel()
        val seq = ++requestSequence
        activeJob = scope.launch {
            executeQuery(query, seq)
        }
    }

    fun setSupportingCandidate(issueId: Int?) {
        val current = currentState as? DuplicateCheckUiState.Found ?: return
        emitState(current.copy(supportingId = issueId))
    }

    fun markCandidateSupported(issueId: Int, updatedSupporterCount: Int) {
        supportedCandidateIds.add(issueId)
        val current = currentState as? DuplicateCheckUiState.Found ?: return
        val updatedCandidates = current.candidates.map { item ->
            if (item.id == issueId || item.effectiveId == issueId) {
                item.copy(
                    supporterCount = updatedSupporterCount,
                    userHasSupported = true
                )
            } else {
                item
            }
        }
        emitState(
            current.copy(
                candidates = updatedCandidates,
                supportedIds = current.supportedIds + issueId,
                supportingId = null
            )
        )
    }

    fun markContinuedAsNew() {
        val current = currentState as? DuplicateCheckUiState.Found ?: return
        emitState(current.copy(continuedAsNew = true))
    }

    fun reset() {
        activeJob?.cancel()
        activeJob = null
        requestSequence++
        latestLatitude = null
        latestLongitude = null
        latestCategoryId = null
        latestTitle = ""
        lastCompletedQuery = null
        supportedCandidateIds.clear()
        emitState(DuplicateCheckUiState.Idle)
    }

    fun cancel() {
        activeJob?.cancel()
        activeJob = null
        requestSequence++
    }

    private suspend fun executeQuery(query: DuplicateCheckQuery, seq: Long) {
        emitState(DuplicateCheckUiState.Checking)
        when (val res = fetcher(query)) {
            is ApiResult.Success -> {
                if (seq != requestSequence || buildQueryOrNull() != query) {
                    return
                }
                lastCompletedQuery = query
                val suggestions = res.data.suggestions
                if (suggestions.isEmpty()) {
                    emitState(DuplicateCheckUiState.None)
                } else {
                    suggestions.forEach { cand ->
                        if (cand.userHasSupported) {
                            if (cand.id > 0) supportedCandidateIds.add(cand.id)
                            if (cand.effectiveId > 0) supportedCandidateIds.add(cand.effectiveId)
                        }
                    }
                    val preservedSupportedIds = suggestions.mapNotNull { cand ->
                        val isSupported = cand.userHasSupported ||
                            supportedCandidateIds.contains(cand.id) ||
                            (cand.effectiveId > 0 && supportedCandidateIds.contains(cand.effectiveId))
                        if (isSupported) cand.effectiveId.takeIf { it > 0 } ?: cand.id else null
                    }.toSet()

                    emitState(
                        DuplicateCheckUiState.Found(
                            candidates = suggestions,
                            supportedIds = preservedSupportedIds
                        )
                    )
                }
            }
            is ApiResult.Error -> {
                if (seq != requestSequence || buildQueryOrNull() != query) {
                    return
                }
                lastCompletedQuery = null
                emitState(DuplicateCheckUiState.Error(res.message))
            }
        }
    }

    private fun buildQueryOrNull(): DuplicateCheckQuery? {
        val lat = latestLatitude
        val lng = latestLongitude
        val catId = latestCategoryId
        if (!ValidationUtils.isValidCoordinates(lat, lng) || catId == null || catId <= 0) {
            return null
        }
        return DuplicateCheckQuery(
            latitude = lat!!,
            longitude = lng!!,
            categoryId = catId,
            normalizedTitle = normalizeTitle(latestTitle),
            normalizedDescription = latestDescription.trim().takeIf { it.length >= 6 },
            normalizedLocality = latestLocality.trim().takeIf { it.length >= 2 }
        )
    }

    private fun emitState(state: DuplicateCheckUiState) {
        currentState = state
        onStateChanged(state)
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS = 450L

        fun normalizeTitle(rawTitle: String?): String? {
            return rawTitle?.trim()?.takeIf { it.length >= 3 }
        }
    }
}
