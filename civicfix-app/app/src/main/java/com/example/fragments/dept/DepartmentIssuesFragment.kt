package com.example.fragments.dept

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.adapters.ComplaintAdapter
import com.example.databinding.FragmentDepartmentIssuesBinding
import com.example.models.Issue
import com.example.network.ApiResult
import com.example.repositories.DepartmentAdminRepository
import com.example.utils.EdgeToEdgeHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class DepartmentIssuesFragment : Fragment() {

    private var _binding: FragmentDepartmentIssuesBinding? = null
    private val binding get() = _binding!!

    private val repo = DepartmentAdminRepository()
    private lateinit var adapter: ComplaintAdapter
    private var selectedStatus: String? = null
    private var selectedPriority: String? = null
    private var searchQuery: String? = null
    private var searchJob: Job? = null
    private var activeLoadJob: Job? = null
    private var activeLoadSeq: Long = 0L
    private var suppressChipCallbacks: Boolean = false
    private var currentPage: Int = 1
    private var hasMore: Boolean = false
    private var isFetching: Boolean = false
    private val loadedItems = mutableListOf<Issue>()

    private val navHost: DepartmentAdminNavigationHost?
        get() = activity as? DepartmentAdminNavigationHost

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            selectedStatus = savedInstanceState.getString(STATE_STATUS)
            selectedPriority = savedInstanceState.getString(STATE_PRIORITY)
        } else {
            selectedStatus = arguments?.getString(ARG_STATUS)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentDepartmentIssuesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.headerDeptIssues, applyTop = true, applyBottom = false)

        adapter = ComplaintAdapter(showAdminMetadata = true) { issue ->
            navHost?.openDepartmentIssueDetail(issue)
        }
        val lm = LinearLayoutManager(requireContext())
        binding.rvDeptIssues.layoutManager = lm
        binding.rvDeptIssues.adapter = adapter
        binding.rvDeptIssues.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy > 0 && hasMore && !isFetching && lm.findLastVisibleItemPosition() >= adapter.itemCount - 3) {
                    loadPage(reset = false)
                }
            }
        })

        binding.swipeDeptIssues.setOnRefreshListener { refreshData() }
        binding.etDeptIssuesSearch.doAfterTextChanged { text ->
            val cleaned = text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            if (cleaned == searchQuery) return@doAfterTextChanged
            searchQuery = cleaned
            searchJob?.cancel()
            searchJob = viewLifecycleOwner.lifecycleScope.launch {
                delay(350L)
                refreshData()
            }
        }

        binding.chipGroupDeptStatus.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressChipCallbacks) return@setOnCheckedStateChangeListener
            selectedStatus = when (checkedIds.firstOrNull()) {
                R.id.chipDeptAssigned -> "Assigned"
                R.id.chipDeptInProgress -> "In Progress"
                R.id.chipDeptResolved -> "Resolved"
                R.id.chipDeptEscalated -> "Escalated"
                R.id.chipDeptClosed -> "Closed"
                else -> null
            }
            refreshData()
        }

        binding.chipGroupDeptPriority.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressChipCallbacks) return@setOnCheckedStateChangeListener
            selectedPriority = when (checkedIds.firstOrNull()) {
                R.id.chipDeptPriCritical -> "Critical"
                R.id.chipDeptPriHigh -> "High"
                R.id.chipDeptPriMedium -> "Medium"
                R.id.chipDeptPriLow -> "Low"
                else -> null
            }
            refreshData()
        }

        selectStatusChip(selectedStatus)
        selectPriorityChip(selectedPriority)
        refreshData()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_STATUS, selectedStatus)
        outState.putString(STATE_PRIORITY, selectedPriority)
    }

    fun applyStatusFilter(status: String?) {
        selectedStatus = status
        if (_binding != null) {
            selectStatusChip(status)
            refreshData()
        }
    }

    private fun selectStatusChip(status: String?) {
        val chipId = when (status) {
            "Assigned" -> R.id.chipDeptAssigned
            "In Progress" -> R.id.chipDeptInProgress
            "Resolved" -> R.id.chipDeptResolved
            "Escalated" -> R.id.chipDeptEscalated
            "Closed" -> R.id.chipDeptClosed
            else -> R.id.chipDeptAll
        }
        suppressChipCallbacks = true
        binding.chipGroupDeptStatus.check(chipId)
        suppressChipCallbacks = false
    }

    private fun selectPriorityChip(priority: String?) {
        val chipId = when (priority?.lowercase()) {
            "critical" -> R.id.chipDeptPriCritical
            "high" -> R.id.chipDeptPriHigh
            "medium" -> R.id.chipDeptPriMedium
            "low" -> R.id.chipDeptPriLow
            else -> R.id.chipDeptPriAll
        }
        suppressChipCallbacks = true
        binding.chipGroupDeptPriority.check(chipId)
        suppressChipCallbacks = false
    }

    fun refreshData() {
        loadPage(reset = true)
    }

    private fun loadPage(reset: Boolean) {
        if (!isAdded || _binding == null) return
        if (!reset && (isFetching || !hasMore)) return
        if (reset) {
            activeLoadJob?.cancel()
            currentPage = 1
            hasMore = false
            binding.swipeDeptIssues.isRefreshing = true
        }
        val seq = if (reset) ++activeLoadSeq else activeLoadSeq
        isFetching = true
        val targetPage = if (reset) 1 else currentPage + 1

        activeLoadJob = viewLifecycleOwner.lifecycleScope.launch {
            when (
                val res = repo.getAssignedIssues(
                    page = targetPage,
                    limit = 25,
                    status = selectedStatus,
                    priorityLevel = selectedPriority,
                    search = searchQuery
                )
            ) {
                is ApiResult.Success -> {
                    if (seq != activeLoadSeq || _binding == null) return@launch
                    isFetching = false
                    binding.swipeDeptIssues.isRefreshing = false
                    currentPage = res.data.pagination.page
                    hasMore = res.data.pagination.hasNext
                    if (reset) {
                        loadedItems.clear()
                    }
                    loadedItems.addAll(res.data.items)
                    val deduped = loadedItems.distinctBy { it.id }
                    loadedItems.clear()
                    loadedItems.addAll(deduped)
                    adapter.submitList(loadedItems.toList())
                    binding.tvDeptIssuesEmpty.isVisible = loadedItems.isEmpty()
                    binding.tvDeptIssuesEmpty.text = getString(R.string.complaints_empty_filtered_message)
                }
                is ApiResult.Error -> {
                    if (seq != activeLoadSeq || _binding == null) return@launch
                    isFetching = false
                    binding.swipeDeptIssues.isRefreshing = false
                    if (reset && loadedItems.isEmpty()) {
                        binding.tvDeptIssuesEmpty.isVisible = true
                        binding.tvDeptIssuesEmpty.text = res.message
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        searchJob?.cancel()
        activeLoadJob?.cancel()
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_STATUS = "arg_dept_status"
        private const val STATE_STATUS = "state_dept_status"
        private const val STATE_PRIORITY = "state_dept_priority"

        fun newInstance(status: String? = null): DepartmentIssuesFragment {
            return DepartmentIssuesFragment().apply {
                arguments = Bundle().apply { putString(ARG_STATUS, status) }
            }
        }
    }
}
