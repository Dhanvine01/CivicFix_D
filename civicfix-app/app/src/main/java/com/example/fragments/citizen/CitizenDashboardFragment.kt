package com.example.fragments.citizen

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.R
import com.example.adapters.ComplaintAdapter
import com.example.databinding.FragmentCitizenDashboardBinding
import com.example.network.ApiClient
import com.example.repositories.CitizenDashboardSummary
import com.example.utils.EdgeToEdgeHelper
import com.example.viewmodels.CitizenDashboardUiState
import com.example.viewmodels.CitizenDashboardViewModel
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * Phase 4 Citizen Home Dashboard.
 * Displays live complaint statistics, unread notification count, quick Report CTA,
 * and recent complaints loaded directly from the backend API.
 */
class CitizenDashboardFragment : Fragment() {

    private var _binding: FragmentCitizenDashboardBinding? = null
    private val binding get() = _binding!!

    private val viewModel: CitizenDashboardViewModel by viewModels()
    private lateinit var complaintAdapter: ComplaintAdapter
    private var lastLoadedAtMs: Long = 0L

    private val navHost: CitizenNavigationHost?
        get() = activity as? CitizenNavigationHost

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCitizenDashboardBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EdgeToEdgeHelper.applySystemBarsPadding(
            binding.headerDashboard,
            applyTop = true,
            applyBottom = false
        )

        setupHeaderUser()
        setupRecyclerView()
        setupSwipeRefresh()
        setupClickListeners()
        observeState()

        updateOfflineDraftsBanner()
        lastLoadedAtMs = System.currentTimeMillis()
        viewModel.loadDashboard(isPullToRefresh = false)
    }

    override fun onResume() {
        super.onResume()
        setupHeaderUser()
        updateOfflineDraftsBanner()
        // Refresh silently only after cooldown so initial launch & quick tab switches do not fire duplicate bursts
        val elapsed = System.currentTimeMillis() - lastLoadedAtMs
        if (viewModel.uiState.value is CitizenDashboardUiState.Success && elapsed >= 15_000L) {
            lastLoadedAtMs = System.currentTimeMillis()
            viewModel.loadDashboard(isPullToRefresh = false)
        }
    }

    private fun updateOfflineDraftsBanner() {
        if (_binding == null) return
        val pendingCount = com.example.utils.OfflineDraftStore
            .forContext(requireContext())
            .getPendingCount()
        if (pendingCount > 0) {
            binding.cardOfflineDraftsBanner.isVisible = true
            binding.tvOfflineDraftsBanner.text = getString(
                R.string.offline_dashboard_banner,
                pendingCount
            )
        } else {
            binding.cardOfflineDraftsBanner.isVisible = false
        }
    }

    fun refreshDashboard() {
        if (isAdded) {
            viewModel.loadDashboard(isPullToRefresh = false)
        }
    }

    private fun setupHeaderUser() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greetingRes = when {
            hour < 12 -> R.string.greeting_morning
            hour < 17 -> R.string.greeting_afternoon
            else -> R.string.greeting_evening
        }
        binding.tvGreeting.text = getString(greetingRes) + ","
        val user = ApiClient.getSessionManager().getCachedUser()
        binding.tvCitizenName.text = user?.name ?: getString(R.string.citizen_portal_title)
    }

    private fun setupRecyclerView() {
        complaintAdapter = ComplaintAdapter { issue ->
            navHost?.openComplaintDetail(issue)
        }
        binding.rvRecentComplaints.apply {
            layoutManager = LinearLayoutManager(requireContext())
            adapter = complaintAdapter
            setHasFixedSize(false)
        }
    }

    private fun setupSwipeRefresh() {
        binding.swipeRefreshDashboard.setColorSchemeResources(
            R.color.civic_navy,
            R.color.civic_teal
        )
        binding.swipeRefreshDashboard.setOnRefreshListener {
            viewModel.loadDashboard(isPullToRefresh = true)
        }
    }

    private fun setupClickListeners() {
        binding.btnHeaderNotifications.setOnClickListener {
            navHost?.openNotificationsTab()
        }
        binding.cardReportIssue.setOnClickListener {
            navHost?.openReportIssue()
        }
        binding.cardOfflineDraftsBanner.setOnClickListener {
            startActivity(
                android.content.Intent(
                    requireContext(),
                    com.example.activities.OfflineDraftsActivity::class.java
                )
            )
        }
        binding.btnEmptyReportIssue.setOnClickListener {
            navHost?.openReportIssue()
        }
        binding.btnViewAllComplaints.setOnClickListener {
            navHost?.openMyComplaintsTab(statusFilter = null)
        }
        binding.btnDashboardRetry.setOnClickListener {
            viewModel.loadDashboard(isPullToRefresh = false)
        }
        binding.btnDashboardServerSettings.isVisible = false

        // KPI Stat Cards jump to My Complaints with pre-selected status filter
        binding.cardStatTotal.setOnClickListener { navHost?.openMyComplaintsTab(null) }
        binding.cardStatPending.setOnClickListener { navHost?.openMyComplaintsTab("Pending") }
        binding.cardStatInProgress.setOnClickListener { navHost?.openMyComplaintsTab("In Progress") }
        binding.cardStatResolved.setOnClickListener { navHost?.openMyComplaintsTab("Resolved") }
        binding.cardStatRejected.setOnClickListener { navHost?.openMyComplaintsTab("Rejected") }
        binding.cardStatEscalated.setOnClickListener { navHost?.openMyComplaintsTab("Escalated") }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { state ->
                        renderState(state)
                    }
                }
                launch {
                    viewModel.isRefreshing.collect { refreshing ->
                        binding.swipeRefreshDashboard.isRefreshing = refreshing
                    }
                }
            }
        }
    }

    private fun renderState(state: CitizenDashboardUiState) {
        when (state) {
            is CitizenDashboardUiState.Loading -> {
                binding.layoutDashboardLoading.isVisible = true
                binding.cardDashboardError.isVisible = false
                binding.layoutDashboardContent.isVisible = false
            }
            is CitizenDashboardUiState.Error -> {
                binding.layoutDashboardLoading.isVisible = false
                binding.cardDashboardError.isVisible = true
                binding.layoutDashboardContent.isVisible = false
                binding.tvDashboardErrorMessage.text = state.message
                binding.btnDashboardServerSettings.isVisible = false
            }
            is CitizenDashboardUiState.Success -> {
                binding.layoutDashboardLoading.isVisible = false
                binding.cardDashboardError.isVisible = false
                binding.layoutDashboardContent.isVisible = true
                renderSummary(state.summary)
            }
        }
    }

    private fun renderSummary(summary: CitizenDashboardSummary) {
        binding.tvCountTotal.text = summary.total.toString()
        binding.tvCountPending.text = summary.pending.toString()
        binding.tvCountInProgress.text = summary.inProgress.toString()
        binding.tvCountResolved.text = summary.resolved.toString()
        binding.tvCountRejected.text = summary.rejected.toString()
        binding.tvCountEscalated.text = summary.escalated.toString()

        // Highlight Escalated stat card stroke if any complaints are escalated
        val ctx = requireContext()
        binding.cardStatEscalated.strokeColor = ContextCompat.getColor(
            ctx,
            if (summary.escalated > 0) R.color.status_escalated_border else R.color.civic_outline_subtle
        )

        // Live unread notifications badge on header bell & bottom nav
        val unread = summary.unreadNotifications
        if (unread > 0) {
            binding.tvHeaderUnreadBadge.isVisible = true
            binding.tvHeaderUnreadBadge.text = if (unread > 99) "99+" else unread.toString()
        } else {
            binding.tvHeaderUnreadBadge.isVisible = false
        }
        navHost?.updateUnreadBadge(unread)

        // Recent complaints list or empty state
        val hasComplaints = summary.recentComplaints.isNotEmpty()
        binding.rvRecentComplaints.isVisible = hasComplaints
        binding.cardEmptyComplaints.isVisible = !hasComplaints
        binding.btnViewAllComplaints.isVisible = summary.total > 0
        complaintAdapter.submitList(summary.recentComplaints)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
