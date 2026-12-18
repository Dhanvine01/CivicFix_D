package com.example.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.models.Category
import com.example.models.HeatmapData
import com.example.models.JurisdictionItem
import com.example.models.MapPin
import com.example.models.PredictiveHotspotItem
import com.example.network.ApiResult
import com.example.repositories.IssueRepository
import com.example.repositories.MapAndMemoryRepository
import com.example.repositories.V3CivicRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

interface CivicMapDataSource {
    suspend fun getMapIssues(priorityLevel: String?): ApiResult<List<MapPin>>
    suspend fun getHeatmap(): ApiResult<HeatmapData>

    suspend fun getMapIssues(
        priorityLevel: String?,
        categoryId: Int?,
        status: String?
    ): ApiResult<List<MapPin>> = getMapIssues(priorityLevel)

    suspend fun getMapIssuesFiltered(
        priorityLevel: String?,
        categoryId: Int?,
        status: String?,
        jurisdictionId: Int?,
        dateFrom: String?
    ): ApiResult<List<MapPin>> = getMapIssues(priorityLevel, categoryId, status)

    suspend fun getHeatmap(
        categoryId: Int?,
        status: String?
    ): ApiResult<HeatmapData> = getHeatmap()

    suspend fun getHeatmapFiltered(
        categoryId: Int?,
        status: String?,
        jurisdictionId: Int?,
        dateFrom: String?
    ): ApiResult<HeatmapData> = getHeatmap(categoryId, status)

    suspend fun getCategories(): ApiResult<List<Category>> = ApiResult.Success(emptyList())
    suspend fun getJurisdictions(): List<JurisdictionItem> = emptyList()
    suspend fun getPredictiveHotspots(categoryId: Int?): List<PredictiveHotspotItem> = emptyList()
}

class RepositoryCivicMapDataSource(
    private val repo: MapAndMemoryRepository = MapAndMemoryRepository(),
    private val issueRepo: IssueRepository = IssueRepository(),
    private val v3Repo: V3CivicRepository = V3CivicRepository()
) : CivicMapDataSource {
    override suspend fun getMapIssues(priorityLevel: String?): ApiResult<List<MapPin>> =
        repo.getMapIssues(priorityLevel = priorityLevel)

    override suspend fun getMapIssues(
        priorityLevel: String?,
        categoryId: Int?,
        status: String?
    ): ApiResult<List<MapPin>> = repo.getMapIssues(
        categoryId = categoryId,
        status = status,
        priorityLevel = priorityLevel
    )

    override suspend fun getMapIssuesFiltered(
        priorityLevel: String?,
        categoryId: Int?,
        status: String?,
        jurisdictionId: Int?,
        dateFrom: String?
    ): ApiResult<List<MapPin>> = repo.getMapIssues(
        categoryId = categoryId,
        status = status,
        priorityLevel = priorityLevel,
        jurisdictionId = jurisdictionId,
        dateFrom = dateFrom
    )

    override suspend fun getHeatmap(): ApiResult<HeatmapData> = repo.getHeatmap()

    override suspend fun getHeatmap(categoryId: Int?, status: String?): ApiResult<HeatmapData> =
        repo.getHeatmap(categoryId = categoryId, status = status)

    override suspend fun getHeatmapFiltered(
        categoryId: Int?,
        status: String?,
        jurisdictionId: Int?,
        dateFrom: String?
    ): ApiResult<HeatmapData> = repo.getHeatmap(
        categoryId = categoryId,
        status = status,
        jurisdictionId = jurisdictionId,
        dateFrom = dateFrom
    )

    override suspend fun getCategories(): ApiResult<List<Category>> = issueRepo.getCategories()

    override suspend fun getJurisdictions(): List<JurisdictionItem> {
        return when (val res = v3Repo.getJurisdictions(includeInactive = false)) {
            is ApiResult.Success -> res.data.effectiveItems.filter { it.isActive }
            is ApiResult.Error -> emptyList()
        }
    }

    override suspend fun getPredictiveHotspots(categoryId: Int?): List<PredictiveHotspotItem> {
        return when (val res = v3Repo.getPredictiveHotspots(categoryId = categoryId)) {
            is ApiResult.Success -> res.data.effectivePredictions
            is ApiResult.Error -> emptyList()
        }
    }
}

data class CivicMapUiState(
    val isLoading: Boolean = true,
    val showHeatmap: Boolean = false,
    val showJurisdictionLayer: Boolean = true,
    val showPredictiveLayer: Boolean = false,
    val selectedPriority: String? = null,
    val selectedCategoryId: Int? = null,
    val selectedCategoryName: String? = null,
    val selectedStatus: String? = null,
    val selectedJurisdictionId: Int? = null,
    val selectedJurisdictionName: String? = null,
    val selectedTimeframeDays: Int? = null,
    val categories: List<Category> = emptyList(),
    val jurisdictions: List<JurisdictionItem> = emptyList(),
    val predictiveHotspots: List<PredictiveHotspotItem> = emptyList(),
    val pins: List<MapPin> = emptyList(),
    val heatmap: HeatmapData? = null,
    val errorMessage: String? = null
)

class CivicMapViewModel(
    private val dataSource: CivicMapDataSource = RepositoryCivicMapDataSource()
) : ViewModel() {

    private val _uiState = MutableStateFlow(CivicMapUiState())
    val uiState: StateFlow<CivicMapUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var requestSequence: Long = 0L

    init {
        loadReferenceLayers()
        loadData()
    }

    private fun loadReferenceLayers() {
        viewModelScope.launch {
            coroutineScope {
                val catDef = async { dataSource.getCategories() }
                val jurDef = async { dataSource.getJurisdictions() }
                val catRes = catDef.await()
                val jurItems = jurDef.await()
                _uiState.value = _uiState.value.copy(
                    categories = (catRes as? ApiResult.Success)?.data?.filter { it.isActive }
                        ?: _uiState.value.categories,
                    jurisdictions = jurItems
                )
            }
        }
    }

    fun setMode(heatmap: Boolean) {
        if (_uiState.value.showHeatmap == heatmap) return
        _uiState.value = _uiState.value.copy(showHeatmap = heatmap)
        loadData()
    }

    fun setJurisdictionLayerVisible(visible: Boolean) {
        if (_uiState.value.showJurisdictionLayer == visible) return
        _uiState.value = _uiState.value.copy(showJurisdictionLayer = visible)
    }

    fun setPredictiveLayerVisible(visible: Boolean) {
        if (_uiState.value.showPredictiveLayer == visible) return
        _uiState.value = _uiState.value.copy(showPredictiveLayer = visible)
        if (visible && _uiState.value.predictiveHotspots.isEmpty()) {
            viewModelScope.launch {
                val preds = dataSource.getPredictiveHotspots(_uiState.value.selectedCategoryId)
                _uiState.value = _uiState.value.copy(predictiveHotspots = preds)
            }
        }
    }

    fun setPriorityFilter(priority: String?) {
        val normalized = MyComplaintsViewModel.normalizePriority(priority)
        if (_uiState.value.selectedPriority == normalized) return
        _uiState.value = _uiState.value.copy(selectedPriority = normalized)
        loadData()
    }

    fun setCategoryFilter(categoryId: Int?, categoryName: String?) {
        if (_uiState.value.selectedCategoryId == categoryId) return
        _uiState.value = _uiState.value.copy(
            selectedCategoryId = categoryId,
            selectedCategoryName = categoryName
        )
        loadData()
    }

    fun setStatusFilter(status: String?) {
        val normalized = status?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        if (_uiState.value.selectedStatus == normalized) return
        _uiState.value = _uiState.value.copy(selectedStatus = normalized)
        loadData()
    }

    fun setJurisdictionFilter(jurisdictionId: Int?, jurisdictionName: String?) {
        if (_uiState.value.selectedJurisdictionId == jurisdictionId) return
        _uiState.value = _uiState.value.copy(
            selectedJurisdictionId = jurisdictionId,
            selectedJurisdictionName = jurisdictionName
        )
        loadData()
    }

    fun setTimeframeDays(days: Int?) {
        if (_uiState.value.selectedTimeframeDays == days) return
        _uiState.value = _uiState.value.copy(selectedTimeframeDays = days)
        loadData()
    }

    fun clearAllFilters() {
        val current = _uiState.value
        if (current.selectedPriority == null &&
            current.selectedCategoryId == null &&
            current.selectedStatus == null &&
            current.selectedJurisdictionId == null &&
            current.selectedTimeframeDays == null
        ) return
        _uiState.value = current.copy(
            selectedPriority = null,
            selectedCategoryId = null,
            selectedCategoryName = null,
            selectedStatus = null,
            selectedJurisdictionId = null,
            selectedJurisdictionName = null,
            selectedTimeframeDays = null
        )
        loadData()
    }

    private fun computeDateFromIso(days: Int?): String? {
        if (days == null || days <= 0) return null
        val cutoffMs = System.currentTimeMillis() - (days.toLong() * 86_400_000L)
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return sdf.format(Date(cutoffMs))
    }

    fun loadData() {
        val current = _uiState.value
        val reqId = ++requestSequence
        val dateFromIso = computeDateFromIso(current.selectedTimeframeDays)
        loadJob?.cancel()
        _uiState.value = current.copy(isLoading = true, errorMessage = null)
        loadJob = viewModelScope.launch {
            val predictiveDeferred = if (current.showPredictiveLayer) {
                async { dataSource.getPredictiveHotspots(current.selectedCategoryId) }
            } else null

            if (current.showHeatmap) {
                val res = dataSource.getHeatmapFiltered(
                    categoryId = current.selectedCategoryId,
                    status = current.selectedStatus,
                    jurisdictionId = current.selectedJurisdictionId,
                    dateFrom = dateFromIso
                )
                val preds = predictiveDeferred?.await() ?: _uiState.value.predictiveHotspots
                if (reqId != requestSequence) return@launch
                when (res) {
                    is ApiResult.Success -> {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            heatmap = res.data,
                            predictiveHotspots = preds,
                            errorMessage = null
                        )
                    }
                    is ApiResult.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            predictiveHotspots = preds,
                            errorMessage = res.message
                        )
                    }
                }
            } else {
                val res = dataSource.getMapIssuesFiltered(
                    priorityLevel = current.selectedPriority,
                    categoryId = current.selectedCategoryId,
                    status = current.selectedStatus,
                    jurisdictionId = current.selectedJurisdictionId,
                    dateFrom = dateFromIso
                )
                val preds = predictiveDeferred?.await() ?: _uiState.value.predictiveHotspots
                if (reqId != requestSequence) return@launch
                when (res) {
                    is ApiResult.Success -> {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            pins = res.data,
                            predictiveHotspots = preds,
                            errorMessage = null
                        )
                    }
                    is ApiResult.Error -> {
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            predictiveHotspots = preds,
                            errorMessage = res.message
                        )
                    }
                }
            }
        }
    }
}
