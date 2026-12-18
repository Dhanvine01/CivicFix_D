package com.example.fragments.citizen

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.adapters.ComplaintAdapter
import com.example.databinding.FragmentMyComplaintsBinding
import com.example.utils.EdgeToEdgeHelper
import com.example.viewmodels.MyComplaintsUiState
import com.example.viewmodels.MyComplaintsViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Phase 6 Citizen My Complaints screen.
 * Displays live paginated complaints from GET /api/issues/my with exact status filter chips,
 * debounced server-side search, pull-to-refresh, and infinite scroll + explicit Load More pagination.
 */
class MyComplaintsFragment : Fragment() {

    private var _binding: FragmentMyComplaintsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: MyComplaintsViewModel by viewModels()

    private val navHost: CitizenNavigationHost?
        get() = activity as? CitizenNavigationHost

    private lateinit var adapter: ComplaintAdapter
    private var initialFilterArg: String? = null
    private var suppressChipCallback = false
    private var searchDebounceJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initialFilterArg = arguments?.getString(ARG_STATUS_FILTER)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentMyComplaintsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.headerMyComplaints,
            applyTop = true,
            applyBottom = false
        )

        setupRecyclerView()
        setupSearchAndFilters()
        setupActions()
        observeUiState()

        if (savedInstanceState == null) {
            selectChipForStatus(initialFilterArg)
            selectChipForPriority(null)
            viewModel.setStatusFilter(initialFilterArg, forceReload = true)
        } else {
            selectChipForStatus(viewModel.uiState.value.selectedStatus)
            selectChipForPriority(viewModel.uiState.value.selectedPriority)
        }
    }

    fun applyStatusFilter(status: String?) {
        initialFilterArg = status
        if (_binding != null) {
            selectChipForStatus(status)
            viewModel.setStatusFilter(status, forceReload = true)
        }
    }

    fun refreshComplaints() {
        if (_binding != null) {
            viewModel.loadFirstPage(isPullToRefresh = false)
        }
    }

    private fun setupRecyclerView() {
        adapter = ComplaintAdapter(showAdminMetadata = false) { issue ->
            navHost?.openComplaintDetail(issue)
        }
        val layoutManager = LinearLayoutManager(requireContext())
        binding.rvMyComplaints.layoutManager = layoutManager
        binding.rvMyComplaints.adapter = adapter

        binding.rvMyComplaints.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                super.onScrolled(recyclerView, dx, dy)
                if (dy <= 0) return
                val total = layoutManager.itemCount
                val lastVisible = layoutManager.findLastVisibleItemPosition()
                if (total > 0 && lastVisible >= total - 3) {
                    viewModel.loadNextPage()
                }
            }
        })
    }

    private fun setupSearchAndFilters() {
        binding.etComplaintsSearch.doAfterTextChanged { editable ->
            val query = editable?.toString().orEmpty()
            searchDebounceJob?.cancel()
            searchDebounceJob = viewLifecycleOwner.lifecycleScope.launch {
                delay(350L)
                viewModel.setSearchQuery(query)
            }
        }

        binding.etComplaintsSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                searchDebounceJob?.cancel()
                viewModel.setSearchQuery(binding.etComplaintsSearch.text?.toString().orEmpty())
                true
            } else {
                false
            }
        }

        binding.chipGroupStatusFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressChipCallback) return@setOnCheckedStateChangeListener
            val checkedId = checkedIds.firstOrNull() ?: R.id.chipFilterAll
            val status = when (checkedId) {
                R.id.chipFilterPending -> "Pending"
                R.id.chipFilterVerified -> "Verified"
                R.id.chipFilterAssigned -> "Assigned"
                R.id.chipFilterInProgress -> "In Progress"
                R.id.chipFilterResolved -> "Resolved"
                R.id.chipFilterClosed -> "Closed"
                R.id.chipFilterRejected -> "Rejected"
                R.id.chipFilterEscalated -> "Escalated"
                else -> null
            }
            viewModel.setStatusFilter(status, forceReload = true)
        }

        binding.chipGroupPriorityFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressChipCallback) return@setOnCheckedStateChangeListener
            val priority = when (checkedIds.firstOrNull()) {
                R.id.chipPriorityCritical -> "Critical"
                R.id.chipPriorityHigh -> "High"
                R.id.chipPriorityMedium -> "Medium"
                R.id.chipPriorityLow -> "Low"
                else -> null
            }
            viewModel.setPriorityFilter(priority, forceReload = true)
        }
    }

    private fun setupActions() {
        binding.swipeRefreshComplaints.setColorSchemeResources(R.color.civic_navy, R.color.civic_teal)
        binding.swipeRefreshComplaints.setOnRefreshListener {
            viewModel.loadFirstPage(isPullToRefresh = true)
        }

        binding.btnLoadMoreComplaints.setOnClickListener {
            viewModel.loadNextPage()
        }

        binding.btnComplaintsRetry.setOnClickListener {
            viewModel.loadFirstPage(isPullToRefresh = false)
        }

        binding.btnComplaintsServerSettings.isVisible = false

        binding.btnComplaintsEmptyAction.setOnClickListener {
            val state = viewModel.uiState.value
            val hasFilters = state.selectedStatus != null ||
                state.selectedPriority != null ||
                state.searchQuery.isNotBlank()
            if (hasFilters) {
                binding.etComplaintsSearch.setText("")
                selectChipForStatus(null)
                selectChipForPriority(null)
                viewModel.clearFilters()
            } else {
                navHost?.openReportIssue()
            }
        }
    }

    private fun selectChipForStatus(status: String?) {
        val chipId = when (status) {
            "Pending" -> R.id.chipFilterPending
            "Verified" -> R.id.chipFilterVerified
            "Assigned" -> R.id.chipFilterAssigned
            "In Progress" -> R.id.chipFilterInProgress
            "Resolved" -> R.id.chipFilterResolved
            "Closed" -> R.id.chipFilterClosed
            "Rejected" -> R.id.chipFilterRejected
            "Escalated" -> R.id.chipFilterEscalated
            else -> R.id.chipFilterAll
        }
        suppressChipCallback = true
        binding.chipGroupStatusFilter.check(chipId)
        suppressChipCallback = false
    }

    private fun selectChipForPriority(priority: String?) {
        val chipId = when (priority?.lowercase()) {
            "critical" -> R.id.chipPriorityCritical
            "high" -> R.id.chipPriorityHigh
            "medium" -> R.id.chipPriorityMedium
            "low" -> R.id.chipPriorityLow
            else -> R.id.chipPriorityAll
        }
        suppressChipCallback = true
        binding.chipGroupPriorityFilter.check(chipId)
        suppressChipCallback = false
    }

    private fun observeUiState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    renderState(state)
                }
            }
        }
    }

    private fun renderState(state: MyComplaintsUiState) {
        binding.swipeRefreshComplaints.isRefreshing = state.isRefreshing

        val showInitialLoading = state.isLoading && state.items.isEmpty()
        val showError = !showInitialLoading && state.errorMessage != null && state.items.isEmpty()
        val showEmpty = !showInitialLoading && !showError && state.items.isEmpty()
        val showList = !showInitialLoading && !showError && state.items.isNotEmpty()

        binding.layoutComplaintsLoading.isVisible = showInitialLoading
        binding.layoutComplaintsError.isVisible = showError
        binding.layoutComplaintsEmpty.isVisible = showEmpty
        binding.layoutComplaintsListContainer.isVisible = showList

        if (showError) {
            binding.tvComplaintsErrorMessage.text = state.errorMessage
            binding.btnComplaintsServerSettings.isVisible = false
        }

        if (showEmpty) {
            val hasFilters = state.selectedStatus != null ||
                state.selectedPriority != null ||
                state.searchQuery.isNotBlank()
            binding.tvComplaintsEmptyMessage.setText(
                if (hasFilters) R.string.complaints_empty_filtered_message
                else R.string.complaints_empty_all_message
            )
            binding.btnComplaintsEmptyAction.setText(
                if (hasFilters) R.string.complaints_clear_filters
                else R.string.dashboard_empty_cta
            )
        }

        if (showList) {
            binding.tvComplaintsCount.text = getString(
                R.string.complaints_count_format,
                state.items.size,
                state.totalCount.coerceAtLeast(state.items.size)
            )
            adapter.submitList(state.items)
            binding.layoutLoadMoreFooter.isVisible = state.hasNextPage || state.isLoadingMore
            binding.progressLoadMore.isVisible = state.isLoadingMore
            binding.btnLoadMoreComplaints.isVisible = state.hasNextPage && !state.isLoadingMore
        }
    }

    override fun onDestroyView() {
        searchDebounceJob?.cancel()
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_STATUS_FILTER = "arg_status_filter"

        fun newInstance(statusFilter: String? = null): MyComplaintsFragment {
            return MyComplaintsFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_STATUS_FILTER, statusFilter)
                }
            }
        }
    }
}
