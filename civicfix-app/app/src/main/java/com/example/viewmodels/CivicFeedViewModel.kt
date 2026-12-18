package com.example.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.models.Category
import com.example.models.Issue
import com.example.models.LocalityItem
import com.example.network.ApiResult
import com.example.repositories.FeedRepository
import com.example.repositories.IssueRepository
import com.example.repositories.MapAndMemoryRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class CivicFeedFilterState(
    val sort: String = "latest",
    val categoryId: Int? = null,
    val categoryName: String? = null,
    val status: String? = null,
    val locality: String? = null,
    val search: String? = null,
    val categories: List<Category> = emptyList(),
    val localities: List<LocalityItem> = emptyList()
) {
    val hasActiveFilters: Boolean
        get() = categoryId != null ||
            !status.isNullOrBlank() ||
            !locality.isNullOrBlank() ||
            !search.isNullOrBlank()
}

sealed class CivicFeedUiState {
    data object Loading : CivicFeedUiState()
    data class Success(
        val items: List<Issue>,
        val hasMore: Boolean,
        val isLoadingMore: Boolean = false
    ) : CivicFeedUiState()
    data class Error(val message: String) : CivicFeedUiState()
}

class CivicFeedViewModel(
    private val feedRepository: FeedRepository = FeedRepository(),
    private val issueRepository: IssueRepository = IssueRepository(),
    private val mapAndMemoryRepository: MapAndMemoryRepository = MapAndMemoryRepository()
) : ViewModel() {

    private val _uiState = MutableStateFlow<CivicFeedUiState>(CivicFeedUiState.Loading)
    val uiState: StateFlow<CivicFeedUiState> = _uiState.asStateFlow()

    private val _filterState = MutableStateFlow(CivicFeedFilterState())
    val filterState: StateFlow<CivicFeedFilterState> = _filterState.asStateFlow()

    var currentSort: String = "latest"
        private set
    var currentCategoryId: Int? = null
        private set
    var currentStatus: String? = null
        private set
    var currentLocality: String? = null
        private set
    var currentSearch: String? = null
        private set
    var currentLatitude: Double? = null
        private set
    var currentLongitude: Double? = null
        private set

    private var currentPage: Int = 1
    private val loadedItems = mutableListOf<Issue>()
    private var searchJob: Job? = null
    private var feedLoadJob: Job? = null
    private var feedRequestSeq: Long = 0L

    init {
        loadFilterOptions()
        loadFeed(reset = true)
    }

    fun loadFilterOptions() {
        viewModelScope.launch {
            val catRes = issueRepository.getCategories()
            if (catRes is ApiResult.Success) {
                val activeCategories = catRes.data.filter { it.isActive }
                _filterState.value = _filterState.value.copy(categories = activeCategories)
            }
        }
        viewModelScope.launch {
            val locRes = mapAndMemoryRepository.getLocalities(page = 1, limit = 50)
            if (locRes is ApiResult.Success) {
                _filterState.value = _filterState.value.copy(localities = locRes.data.items)
            }
        }
    }

    fun selectSort(
        sort: String,
        latitude: Double? = null,
        longitude: Double? = null
    ) {
        val coordsChanged = sort == "nearby" &&
            (latitude != currentLatitude || longitude != currentLongitude)
        if (currentSort == sort && !coordsChanged) return
        currentSort = sort
        if (sort == "nearby" && latitude != null && longitude != null) {
            currentLatitude = latitude
            currentLongitude = longitude
        }
        _filterState.value = _filterState.value.copy(sort = sort)
        loadFeed(reset = true)
    }

    fun setCategoryFilter(categoryId: Int?, categoryName: String?) {
        val cleanName = categoryName?.trim()?.takeIf { categoryId != null && it.isNotEmpty() }
        if (categoryId == currentCategoryId && cleanName == _filterState.value.categoryName) return
        currentCategoryId = categoryId
        _filterState.value = _filterState.value.copy(
            categoryId = categoryId,
            categoryName = cleanName
        )
        loadFeed(reset = true)
    }

    fun setStatusFilter(status: String?) {
        val normalized = status?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("All", ignoreCase = true)
        }
        if (normalized == currentStatus) return
        currentStatus = normalized
        _filterState.value = _filterState.value.copy(status = normalized)
        loadFeed(reset = true)
    }

    fun setLocalityFilter(locality: String?) {
        val normalized = locality?.trim()?.takeIf { it.isNotEmpty() }
        if (normalized == currentLocality) return
        currentLocality = normalized
        _filterState.value = _filterState.value.copy(locality = normalized)
        loadFeed(reset = true)
    }

    fun clearFilters() {
        searchJob?.cancel()
        val changed = currentCategoryId != null ||
            currentStatus != null ||
            currentLocality != null ||
            currentSearch != null
        currentCategoryId = null
        currentStatus = null
        currentLocality = null
        currentSearch = null
        _filterState.value = _filterState.value.copy(
            categoryId = null,
            categoryName = null,
            status = null,
            locality = null,
            search = null
        )
        if (changed) {
            loadFeed(reset = true)
        }
    }

    fun updateSearch(query: String?) {
        val cleaned = query?.trim()?.takeIf { it.isNotEmpty() }
        if (cleaned == currentSearch) return
        currentSearch = cleaned
        _filterState.value = _filterState.value.copy(search = cleaned)
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(350L)
            loadFeed(reset = true)
        }
    }

    fun refresh() = loadFeed(reset = true)

    fun loadMore() {
        val state = _uiState.value as? CivicFeedUiState.Success ?: return
        if (!state.hasMore || state.isLoadingMore) return
        _uiState.value = state.copy(isLoadingMore = true)
        loadFeed(reset = false)
    }

    private fun loadFeed(reset: Boolean) {
        if (reset) {
            feedLoadJob?.cancel()
            currentPage = 1
            _uiState.value = CivicFeedUiState.Loading
        }
        val seq = if (reset) ++feedRequestSeq else feedRequestSeq
        val nextPage = if (reset) 1 else currentPage + 1
        val latArg = if (currentSort == "nearby") currentLatitude else null
        val lngArg = if (currentSort == "nearby") currentLongitude else null

        feedLoadJob = viewModelScope.launch {
            when (
                val res = feedRepository.getFeed(
                    tab = currentSort,
                    latitude = latArg,
                    longitude = lngArg,
                    categoryId = currentCategoryId,
                    status = currentStatus,
                    locality = currentLocality,
                    search = currentSearch,
                    page = nextPage,
                    limit = 20
                )
            ) {
                is ApiResult.Success -> {
                    if (seq != feedRequestSeq) return@launch
                    currentPage = nextPage
                    if (reset) loadedItems.clear()
                    loadedItems.addAll(res.data.items)
                    val combined = loadedItems.distinctBy { it.id }
                    loadedItems.clear()
                    loadedItems.addAll(combined)
                    val totalPages = res.data.pagination.totalPages
                    _uiState.value = CivicFeedUiState.Success(
                        items = loadedItems.toList(),
                        hasMore = nextPage < totalPages,
                        isLoadingMore = false
                    )
                }
                is ApiResult.Error -> {
                    if (seq != feedRequestSeq) return@launch
                    if (reset) {
                        _uiState.value = CivicFeedUiState.Error(res.message)
                    } else {
                        val state = _uiState.value as? CivicFeedUiState.Success
                        if (state != null) {
                            _uiState.value = state.copy(isLoadingMore = false)
                        }
                    }
                }
            }
        }
    }

    fun toggleSupport(item: Issue) {
        viewModelScope.launch {
            val res = if (item.userHasSupported) {
                issueRepository.unsupportIssue(item.id)
            } else {
                issueRepository.supportIssue(item.id)
            }
            if (res is ApiResult.Success) {
                val idx = loadedItems.indexOfFirst { it.id == item.id }
                if (idx >= 0) {
                    loadedItems[idx] = loadedItems[idx].copy(
                        supporterCount = res.data.supporterCount,
                        userHasSupported = res.data.supported
                    )
                    val current = _uiState.value as? CivicFeedUiState.Success ?: return@launch
                    _uiState.value = current.copy(items = loadedItems.toList())
                }
            }
        }
    }
}
