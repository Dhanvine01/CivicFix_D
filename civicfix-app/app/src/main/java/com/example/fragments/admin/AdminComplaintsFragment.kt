package com.example.fragments.admin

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
import com.example.databinding.FragmentAdminComplaintsBinding
import com.example.models.Category
import com.example.utils.EdgeToEdgeHelper
import com.example.viewmodels.AdminComplaintsUiState
import com.example.viewmodels.AdminComplaintsViewModel
import com.google.android.material.chip.Chip
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Phase 9 Admin All Complaints screen.
 * Connects to GET /api/admin/issues with search, status chips, dynamic category chips, and pagination.
 */
class AdminComplaintsFragment : Fragment() {

    private var _binding: FragmentAdminComplaintsBinding? = null
    private val binding get() = _binding!!

    private val viewModel: AdminComplaintsViewModel by viewModels()

    private val navHost: AdminNavigationHost?
        get() = activity as? AdminNavigationHost

    private lateinit var adapter: ComplaintAdapter
    private var initialFilterArg: String? = null
    private var suppressStatusChipCallback = false
    private var suppressPriorityChipCallback = false
    private var suppressCategoryChipCallback = false
    private var renderedCategoryIds: List<Int> = emptyList()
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
        _binding = FragmentAdminComplaintsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.headerAdminComplaints,
            applyTop = true,
            applyBottom = false
        )

        setupRecyclerView()
        setupSearchAndFilters()
        setupActions()
        observeUiState()

        viewModel.loadCategoriesIfNeeded()
        if (savedInstanceState == null) {
            selectStatusChip(initialFilterArg)
            selectPriorityChip(null)
            viewModel.setStatusFilter(initialFilterArg, forceReload = true)
        } else {
            val current = viewModel.uiState.value
            selectStatusChip(current.selectedStatus, unassignedOnly = current.unassignedOnly)
            selectPriorityChip(current.selectedPriority)
        }
    }

    fun applyStatusFilter(status: String?) {
        initialFilterArg = status
        if (_binding != null) {
            selectStatusChip(status)
            viewModel.setStatusFilter(status, forceReload = true)
        }
    }

    fun refreshComplaints() {
        if (_binding != null) {
            viewModel.loadFirstPage(isPullToRefresh = false)
        }
    }

    private fun setupRecyclerView() {
        adapter = ComplaintAdapter(showAdminMetadata = true) { issue ->
            navHost?.openAdminComplaintDetail(issue)
        }
        val layoutManager = LinearLayoutManager(requireContext())
        binding.rvAdminComplaints.layoutManager = layoutManager
        binding.rvAdminComplaints.adapter = adapter

        binding.rvAdminComplaints.addOnScrollListener(object : RecyclerView.OnScrollListener() {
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
        binding.etAdminSearch.doAfterTextChanged { editable ->
            val query = editable?.toString().orEmpty()
            searchDebounceJob?.cancel()
            searchDebounceJob = viewLifecycleOwner.lifecycleScope.launch {
                delay(350L)
                viewModel.setSearchQuery(query)
            }
        }

        binding.etAdminSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                searchDebounceJob?.cancel()
                viewModel.setSearchQuery(binding.etAdminSearch.text?.toString().orEmpty())
                true
            } else {
                false
            }
        }

        binding.chipGroupAdminStatus.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressStatusChipCallback) return@setOnCheckedStateChangeListener
            val checkedId = checkedIds.firstOrNull() ?: R.id.chipAdminAll
            if (checkedId == R.id.chipAdminUnassigned) {
                viewModel.setStatusFilter(null, forceReload = false)
                viewModel.setUnassignedOnly(true)
                return@setOnCheckedStateChangeListener
            }
            if (viewModel.uiState.value.unassignedOnly) {
                viewModel.setUnassignedOnly(false)
            }
            val status = when (checkedId) {
                R.id.chipAdminPending -> "Pending"
                R.id.chipAdminVerified -> "Verified"
                R.id.chipAdminAssigned -> "Assigned"
                R.id.chipAdminInProgress -> "In Progress"
                R.id.chipAdminEscalated -> "Escalated"
                R.id.chipAdminResolved -> "Resolved"
                R.id.chipAdminClosed -> "Closed"
                R.id.chipAdminRejected -> "Rejected"
                else -> null
            }
            viewModel.setStatusFilter(status, forceReload = true)
        }

        binding.chipGroupAdminPriority.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressPriorityChipCallback) return@setOnCheckedStateChangeListener
            val priority = when (checkedIds.firstOrNull()) {
                R.id.chipAdminPriCritical -> "Critical"
                R.id.chipAdminPriHigh -> "High"
                R.id.chipAdminPriMedium -> "Medium"
                R.id.chipAdminPriLow -> "Low"
                else -> null
            }
            viewModel.setPriorityFilter(priority, forceReload = true)
        }

        binding.chipGroupAdminCategory.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressCategoryChipCallback) return@setOnCheckedStateChangeListener
            val checkedId = checkedIds.firstOrNull() ?: View.NO_ID
            val chip = if (checkedId != View.NO_ID) {
                binding.chipGroupAdminCategory.findViewById<Chip>(checkedId)
            } else {
                null
            }
            val categoryId = chip?.tag as? Int
            viewModel.setCategoryFilter(categoryId)
        }
    }

    private fun setupActions() {
        binding.swipeRefreshAdminComplaints.setColorSchemeResources(R.color.admin_slate, R.color.civic_teal)
        binding.swipeRefreshAdminComplaints.setOnRefreshListener {
            viewModel.loadFirstPage(isPullToRefresh = true)
        }
        binding.btnAdminLoadMore.setOnClickListener {
            viewModel.loadNextPage()
        }
        binding.btnAdminComplaintsRetry.setOnClickListener {
            viewModel.loadFirstPage(isPullToRefresh = false)
        }
        binding.btnAdminClearFilters.setOnClickListener {
            binding.etAdminSearch.setText("")
            selectStatusChip(null, unassignedOnly = false)
            selectPriorityChip(null)
            selectCategoryChip(null)
            viewModel.clearFilters()
        }
    }

    private fun selectStatusChip(status: String?, unassignedOnly: Boolean = false) {
        val chipId = if (unassignedOnly) {
            R.id.chipAdminUnassigned
        } else {
            when (status) {
                "Pending" -> R.id.chipAdminPending
                "Verified" -> R.id.chipAdminVerified
                "Assigned" -> R.id.chipAdminAssigned
                "In Progress" -> R.id.chipAdminInProgress
                "Escalated" -> R.id.chipAdminEscalated
                "Resolved" -> R.id.chipAdminResolved
                "Closed" -> R.id.chipAdminClosed
                "Rejected" -> R.id.chipAdminRejected
                else -> R.id.chipAdminAll
            }
        }
        suppressStatusChipCallback = true
        binding.chipGroupAdminStatus.check(chipId)
        suppressStatusChipCallback = false
    }

    private fun selectPriorityChip(priority: String?) {
        val chipId = when (priority?.lowercase()) {
            "critical" -> R.id.chipAdminPriCritical
            "high" -> R.id.chipAdminPriHigh
            "medium" -> R.id.chipAdminPriMedium
            "low" -> R.id.chipAdminPriLow
            else -> R.id.chipAdminPriAll
        }
        suppressPriorityChipCallback = true
        binding.chipGroupAdminPriority.check(chipId)
        suppressPriorityChipCallback = false
    }

    private fun populateCategoryChips(categories: List<Category>, selectedCategoryId: Int?) {
        val ids = categories.map { it.id }
        if (ids == renderedCategoryIds) return
        renderedCategoryIds = ids

        binding.scrollAdminCategories.isVisible = categories.isNotEmpty()
        if (categories.isEmpty()) return

        suppressCategoryChipCallback = true
        binding.chipGroupAdminCategory.removeAllViews()

        val allChip = createCategoryChip(getString(R.string.admin_filter_category_all), null)
        binding.chipGroupAdminCategory.addView(allChip)

        var selectedChipId = allChip.id
        categories.forEach { cat ->
            val chip = createCategoryChip(cat.categoryName, cat.id)
            binding.chipGroupAdminCategory.addView(chip)
            if (cat.id == selectedCategoryId) {
                selectedChipId = chip.id
            }
        }
        binding.chipGroupAdminCategory.check(selectedChipId)
        suppressCategoryChipCallback = false
    }

    private fun selectCategoryChip(categoryId: Int?) {
        suppressCategoryChipCallback = true
        for (i in 0 until binding.chipGroupAdminCategory.childCount) {
            val chip = binding.chipGroupAdminCategory.getChildAt(i) as? Chip ?: continue
            if (chip.tag == categoryId) {
                binding.chipGroupAdminCategory.check(chip.id)
                break
            }
        }
        suppressCategoryChipCallback = false
    }

    private fun createCategoryChip(label: String, categoryId: Int?): Chip {
        return Chip(
            requireContext(),
            null,
            com.google.android.material.R.attr.chipStyle
        ).apply {
            id = View.generateViewId()
            text = label
            tag = categoryId
            isCheckable = true
            isClickable = true
        }
    }

    private fun observeUiState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { renderState(it) }
            }
        }
    }

    private fun renderState(state: AdminComplaintsUiState) {
        binding.swipeRefreshAdminComplaints.isRefreshing = state.isRefreshing
        populateCategoryChips(state.categories, state.selectedCategoryId)

        val showLoading = state.isLoading && state.items.isEmpty()
        val showError = !showLoading && state.errorMessage != null && state.items.isEmpty()
        val showEmpty = !showLoading && !showError && state.items.isEmpty()
        val showList = !showLoading && !showError && state.items.isNotEmpty()

        binding.layoutAdminComplaintsLoading.isVisible = showLoading
        binding.layoutAdminComplaintsError.isVisible = showError
        binding.layoutAdminComplaintsEmpty.isVisible = showEmpty
        binding.layoutAdminComplaintsList.isVisible = showList

        if (showError) {
            binding.tvAdminComplaintsErrorMessage.text = state.errorMessage
        }

        if (showEmpty) {
            val hasFilters = state.selectedStatus != null ||
                state.selectedPriority != null ||
                state.selectedCategoryId != null ||
                state.unassignedOnly ||
                state.searchQuery.isNotBlank()
            binding.tvAdminComplaintsEmptyMessage.setText(
                if (hasFilters) R.string.complaints_empty_filtered_message
                else R.string.admin_empty_complaints
            )
            binding.btnAdminClearFilters.isVisible = hasFilters
        }

        if (showList) {
            binding.tvAdminComplaintsCount.text = getString(
                R.string.complaints_count_format,
                state.items.size,
                state.totalCount.coerceAtLeast(state.items.size)
            )
            adapter.submitList(state.items)
            binding.layoutAdminLoadMore.isVisible = state.hasNextPage || state.isLoadingMore
            binding.progressAdminLoadMore.isVisible = state.isLoadingMore
            binding.btnAdminLoadMore.isVisible = state.hasNextPage && !state.isLoadingMore
        }
    }

    override fun onDestroyView() {
        searchDebounceJob?.cancel()
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_STATUS_FILTER = "arg_admin_status_filter"

        fun newInstance(statusFilter: String? = null): AdminComplaintsFragment {
            return AdminComplaintsFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_STATUS_FILTER, statusFilter)
                }
            }
        }
    }
}
