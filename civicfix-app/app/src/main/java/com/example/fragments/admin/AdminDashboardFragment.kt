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
import com.example.R
import com.example.adapters.CategoryStatAdapter
import com.example.adapters.ComplaintAdapter
import com.example.databinding.FragmentAdminDashboardBinding
import com.example.models.AdminDashboardData
import com.example.network.ApiClient
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.V4IssueGovernanceHelper
import com.example.viewmodels.AdminDashboardUiState
import com.example.viewmodels.AdminDashboardViewModel
import kotlinx.coroutines.launch

/**
 * Phase 8 Administrator Control Center Dashboard.
 * Displays real backend metrics from GET /api/admin/dashboard with zero mock data.
 */
class AdminDashboardFragment : Fragment() {

    private var _binding: FragmentAdminDashboardBinding? = null
    private val binding get() = _binding!!

    private val viewModel: AdminDashboardViewModel by viewModels()

    private val navHost: AdminNavigationHost?
        get() = activity as? AdminNavigationHost

    private val categoryAdapter = CategoryStatAdapter()
    private lateinit var overdueAdapter: ComplaintAdapter
    private lateinit var recentSubmittedAdapter: ComplaintAdapter
    private lateinit var recentResolvedAdapter: ComplaintAdapter
    private var aiInsightsLoaded = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAdminDashboardBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.headerAdminDashboard,
            applyTop = true,
            applyBottom = false
        )

        val user = ApiClient.getSessionManager().getCachedUser()
        binding.tvAdminGreetingName.text = user?.name.orEmpty()

        setupLists()
        setupClickListeners()
        observeUiState()

        if (savedInstanceState == null) {
            viewModel.loadDashboard(isPullToRefresh = false)
        }
    }

    fun refreshDashboard() {
        if (_binding != null) {
            aiInsightsLoaded = false
            viewModel.loadDashboard(isPullToRefresh = false)
        }
    }

    private fun setupLists() {
        binding.rvAdminCategoryStats.layoutManager = LinearLayoutManager(requireContext())
        binding.rvAdminCategoryStats.adapter = categoryAdapter

        overdueAdapter = ComplaintAdapter(showAdminMetadata = true) { issue ->
            navHost?.openAdminComplaintDetail(issue)
        }
        binding.rvAdminOverdue.layoutManager = LinearLayoutManager(requireContext())
        binding.rvAdminOverdue.adapter = overdueAdapter

        recentSubmittedAdapter = ComplaintAdapter(showAdminMetadata = true) { issue ->
            navHost?.openAdminComplaintDetail(issue)
        }
        binding.rvAdminRecentSubmitted.layoutManager = LinearLayoutManager(requireContext())
        binding.rvAdminRecentSubmitted.adapter = recentSubmittedAdapter

        recentResolvedAdapter = ComplaintAdapter(showAdminMetadata = true) { issue ->
            navHost?.openAdminComplaintDetail(issue)
        }
        binding.rvAdminRecentResolved.layoutManager = LinearLayoutManager(requireContext())
        binding.rvAdminRecentResolved.adapter = recentResolvedAdapter
    }

    private fun setupClickListeners() {
        binding.swipeRefreshAdminDashboard.setColorSchemeResources(R.color.admin_slate, R.color.civic_teal)
        binding.swipeRefreshAdminDashboard.setOnRefreshListener {
            aiInsightsLoaded = false
            viewModel.loadDashboard(isPullToRefresh = true)
        }

        binding.btnAdminDashboardRetry.setOnClickListener {
            viewModel.loadDashboard(isPullToRefresh = false)
        }
        binding.btnAdminDashboardServerSettings.isVisible = false

        binding.cardAdminStatTotal.setOnClickListener { navHost?.openAdminComplaintsTab(null) }
        binding.cardAdminStatPending.setOnClickListener { navHost?.openAdminComplaintsTab("Pending") }
        binding.cardAdminStatInProgress.setOnClickListener { navHost?.openAdminComplaintsTab("In Progress") }
        binding.cardAdminStatResolved.setOnClickListener { navHost?.openAdminComplaintsTab("Resolved") }
        binding.cardAdminStatRejected.setOnClickListener { navHost?.openAdminComplaintsTab("Rejected") }
        binding.cardAdminStatEscalated.setOnClickListener { navHost?.openAdminEscalatedTab(showOverdueTab = false) }
        binding.cardAdminStatOverdue.setOnClickListener { navHost?.openAdminEscalatedTab(showOverdueTab = true) }

        binding.tvViewAllOverdue.setOnClickListener { navHost?.openAdminEscalatedTab(showOverdueTab = true) }
        binding.tvViewAllSubmitted.setOnClickListener { navHost?.openAdminComplaintsTab(null) }
        binding.btnDashboardCitizensDirectory.setOnClickListener {
            navHost?.openGovernanceSection(com.example.viewmodels.GovernanceSection.CITIZENS)
        }
        binding.btnDashboardRecognitionAwards.setOnClickListener {
            navHost?.openGovernanceSection(com.example.viewmodels.GovernanceSection.RECOGNITION)
        }
    }

    private fun observeUiState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { renderState(it) }
            }
        }
    }

    private fun renderState(state: AdminDashboardUiState) {
        binding.swipeRefreshAdminDashboard.isRefreshing = state.isRefreshing

        val showLoading = state.isLoading && state.data == null
        val showError = !showLoading && state.errorMessage != null && state.data == null
        val showContent = !showLoading && state.data != null

        binding.layoutAdminDashboardLoading.isVisible = showLoading
        binding.layoutAdminDashboardError.isVisible = showError
        binding.scrollAdminDashboard.isVisible = showContent

        if (showError) {
            binding.tvAdminDashboardErrorMessage.text = state.errorMessage
            binding.btnAdminDashboardServerSettings.isVisible = false
        }

        val data = state.data ?: return
        bindDashboardData(data)
    }

    private fun bindDashboardData(data: AdminDashboardData) {
        val summary = data.summary
        binding.tvAdminStatTotal.text = summary.totalComplaints.toString()
        binding.tvAdminStatOverdue.text = summary.overdueComplaints.toString()
        binding.tvAdminStatOverdueLabel.text =
            getString(R.string.admin_stat_overdue, data.escalationThresholdHours)
        binding.tvAdminStatPending.text = summary.pendingComplaints.toString()
        binding.tvAdminStatInProgress.text = summary.inProgressComplaints.toString()
        binding.tvAdminStatResolved.text = summary.resolvedComplaints.toString()
        binding.tvAdminStatEscalated.text = summary.escalatedComplaints.toString()
        binding.tvAdminStatRejected.text = summary.rejectedComplaints.toString()

        // Update Escalated tab badge with urgent items count (escalated + overdue max)
        val urgentCount = maxOf(summary.escalatedComplaints, summary.overdueComplaints)
        navHost?.updateEscalatedBadge(urgentCount)

        // Category breakdown
        binding.layoutAdminCategoriesSection.isVisible = data.complaintsByCategory.isNotEmpty()
        categoryAdapter.submitStats(data.complaintsByCategory)

        // Overdue alerts
        binding.layoutAdminOverdueSection.isVisible = data.overdueComplaints.isNotEmpty()
        overdueAdapter.submitList(data.overdueComplaints)

        // Recently submitted
        val hasSubmitted = data.recentlySubmitted.isNotEmpty()
        binding.rvAdminRecentSubmitted.isVisible = hasSubmitted
        binding.tvAdminEmptySubmitted.isVisible = !hasSubmitted
        recentSubmittedAdapter.submitList(data.recentlySubmitted)

        // Recently resolved
        binding.layoutAdminRecentResolved.isVisible = data.recentlyResolved.isNotEmpty()
        recentResolvedAdapter.submitList(data.recentlyResolved)

        if (!aiInsightsLoaded) {
            aiInsightsLoaded = true
            V4IssueGovernanceHelper.loadAndRenderDashboardInsights(
                context = requireContext(),
                container = binding.layoutAdminAiInsightsContainer,
                scope = viewLifecycleOwner.lifecycleScope,
                departmentId = null
            )
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        aiInsightsLoaded = false
        _binding = null
    }
}
