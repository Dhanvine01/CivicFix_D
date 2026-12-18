package com.example.fragments.admin

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.R
import com.example.adapters.ComplaintAdapter
import com.example.databinding.FragmentEscalatedIssuesBinding
import com.example.utils.EdgeToEdgeHelper
import com.example.viewmodels.EscalatedIssuesUiState
import com.example.viewmodels.EscalatedIssuesViewModel
import com.example.viewmodels.EscalationListMode
import kotlinx.coroutines.launch

/**
 * Phase 9 Admin Escalated & Overdue Issues monitoring screen.
 * Connects to GET /api/admin/issues/escalated and GET /api/admin/issues/overdue.
 */
class EscalatedIssuesFragment : Fragment() {

    private var _binding: FragmentEscalatedIssuesBinding? = null
    private val binding get() = _binding!!

    private val viewModel: EscalatedIssuesViewModel by viewModels()

    private val navHost: AdminNavigationHost?
        get() = activity as? AdminNavigationHost

    private lateinit var adapter: ComplaintAdapter
    private var initialShowOverdue = false
    private var suppressChipCallback = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initialShowOverdue = arguments?.getBoolean(ARG_SHOW_OVERDUE, false) ?: false
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentEscalatedIssuesBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.headerAdminEscalated,
            applyTop = true,
            applyBottom = false
        )

        setupRecyclerView()
        setupControls()
        observeUiState()

        if (savedInstanceState == null) {
            val mode = if (initialShowOverdue) EscalationListMode.OVERDUE else EscalationListMode.ESCALATED
            selectModeChip(mode)
            viewModel.setMode(mode, forceReload = true)
        } else {
            selectModeChip(viewModel.uiState.value.mode)
        }
    }

    fun selectMode(showOverdue: Boolean) {
        initialShowOverdue = showOverdue
        if (_binding != null) {
            val mode = if (showOverdue) EscalationListMode.OVERDUE else EscalationListMode.ESCALATED
            selectModeChip(mode)
            viewModel.setMode(mode, forceReload = true)
        }
    }

    fun refreshList() {
        if (_binding != null) {
            viewModel.loadFirstPage(isPullToRefresh = false)
        }
    }

    private fun setupRecyclerView() {
        adapter = ComplaintAdapter(showAdminMetadata = true) { issue ->
            navHost?.openAdminComplaintDetail(issue)
        }
        val layoutManager = LinearLayoutManager(requireContext())
        binding.rvEscalatedIssues.layoutManager = layoutManager
        binding.rvEscalatedIssues.adapter = adapter

        binding.rvEscalatedIssues.addOnScrollListener(object : RecyclerView.OnScrollListener() {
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

    private fun setupControls() {
        binding.chipGroupEscalationMode.setOnCheckedStateChangeListener { _, checkedIds ->
            if (suppressChipCallback) return@setOnCheckedStateChangeListener
            val mode = if (checkedIds.firstOrNull() == R.id.chipModeOverdue) {
                EscalationListMode.OVERDUE
            } else {
                EscalationListMode.ESCALATED
            }
            viewModel.setMode(mode, forceReload = true)
        }

        binding.swipeRefreshEscalated.setColorSchemeResources(R.color.admin_slate, R.color.status_escalated_fg)
        binding.swipeRefreshEscalated.setOnRefreshListener {
            viewModel.loadFirstPage(isPullToRefresh = true)
        }
        binding.btnEscalatedLoadMore.setOnClickListener {
            viewModel.loadNextPage()
        }
        binding.btnEscalatedRetry.setOnClickListener {
            viewModel.loadFirstPage(isPullToRefresh = false)
        }
    }

    private fun selectModeChip(mode: EscalationListMode) {
        suppressChipCallback = true
        binding.chipGroupEscalationMode.check(
            if (mode == EscalationListMode.OVERDUE) R.id.chipModeOverdue else R.id.chipModeEscalated
        )
        suppressChipCallback = false
    }

    private fun observeUiState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { renderState(it) }
            }
        }
    }

    private fun renderState(state: EscalatedIssuesUiState) {
        binding.swipeRefreshEscalated.isRefreshing = state.isRefreshing
        binding.tvEscalatedSubtitle.text =
            getString(R.string.admin_escalated_subtitle, state.escalationThresholdHours)

        val showLoading = state.isLoading && state.items.isEmpty()
        val showError = !showLoading && state.errorMessage != null && state.items.isEmpty()
        val showEmpty = !showLoading && !showError && state.items.isEmpty()
        val showList = !showLoading && !showError && state.items.isNotEmpty()

        binding.layoutEscalatedLoading.isVisible = showLoading
        binding.layoutEscalatedError.isVisible = showError
        binding.layoutEscalatedEmpty.isVisible = showEmpty
        binding.layoutEscalatedList.isVisible = showList

        if (showError) {
            binding.tvEscalatedErrorMessage.text = state.errorMessage
        }

        if (showEmpty) {
            if (state.mode == EscalationListMode.OVERDUE) {
                binding.tvEscalatedEmptyTitle.setText(R.string.admin_overdue_empty_title)
                binding.tvEscalatedEmptyMessage.setText(R.string.admin_overdue_empty_message)
            } else {
                binding.tvEscalatedEmptyTitle.setText(R.string.admin_escalated_empty_title)
                binding.tvEscalatedEmptyMessage.setText(R.string.admin_escalated_empty_message)
            }
        }

        if (showList) {
            binding.tvEscalatedCount.text = getString(
                R.string.complaints_count_format,
                state.items.size,
                state.totalCount.coerceAtLeast(state.items.size)
            )
            adapter.submitList(state.items)
            binding.layoutEscalatedLoadMore.isVisible = state.hasNextPage || state.isLoadingMore
            binding.progressEscalatedLoadMore.isVisible = state.isLoadingMore
            binding.btnEscalatedLoadMore.isVisible = state.hasNextPage && !state.isLoadingMore
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    companion object {
        private const val ARG_SHOW_OVERDUE = "arg_show_overdue"

        fun newInstance(showOverdue: Boolean = false): EscalatedIssuesFragment {
            return EscalatedIssuesFragment().apply {
                arguments = Bundle().apply {
                    putBoolean(ARG_SHOW_OVERDUE, showOverdue)
                }
            }
        }
    }
}
