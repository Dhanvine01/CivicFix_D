package com.example.fragments.dept

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.adapters.ComplaintAdapter
import com.example.databinding.FragmentDepartmentDashboardBinding
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.repositories.DepartmentAdminRepository
import com.example.utils.EdgeToEdgeHelper
import kotlinx.coroutines.launch

class DepartmentDashboardFragment : Fragment() {

    private var _binding: FragmentDepartmentDashboardBinding? = null
    private val binding get() = _binding!!

    private val repo = DepartmentAdminRepository()
    private lateinit var recentAdapter: ComplaintAdapter

    private val navHost: DepartmentAdminNavigationHost?
        get() = activity as? DepartmentAdminNavigationHost

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentDepartmentDashboardBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.headerDeptDashboard, applyTop = true, applyBottom = false)

        val cachedUser = ApiClient.getSessionManager().getCachedUser()
        cachedUser?.department?.name?.let { binding.tvDeptHeaderName.text = it }

        recentAdapter = ComplaintAdapter(showAdminMetadata = true) { issue ->
            navHost?.openDepartmentIssueDetail(issue)
        }
        binding.rvDeptRecentIssues.layoutManager = LinearLayoutManager(requireContext())
        binding.rvDeptRecentIssues.adapter = recentAdapter

        binding.swipeDeptDashboard.setOnRefreshListener { refreshData() }
        binding.btnDeptNotifications.setOnClickListener { navHost?.openNotifications() }
        binding.btnDeptOpenMap.setOnClickListener { navHost?.openCivicMap() }
        binding.btnDeptOpenAssigned.setOnClickListener { navHost?.openDepartmentIssuesTab("Assigned") }
        binding.btnDeptOpenInProgress.setOnClickListener { navHost?.openDepartmentIssuesTab("In Progress") }

        refreshData()
    }

    fun refreshData() {
        if (!isAdded || _binding == null) return
        binding.progressDeptDashboard.isVisible = true
        binding.tvDeptDashboardError.isVisible = false
        viewLifecycleOwner.lifecycleScope.launch {
            when (val res = repo.getDashboard()) {
                is ApiResult.Success -> {
                    binding.progressDeptDashboard.isVisible = false
                    binding.swipeDeptDashboard.isRefreshing = false
                    val d = res.data
                    d.department?.name?.let { binding.tvDeptHeaderName.text = it }
                    val s = d.summary
                    binding.tvDeptKpiSummary.text = buildString {
                        append("Total Assigned: ${s.totalComplaints}\n")
                        append("Assigned (Ready to Start): ${s.assignedComplaints}\n")
                        append("In Progress: ${s.inProgressComplaints}\n")
                        append("Resolved: ${s.resolvedComplaints} • Closed: ${s.closedComplaints}\n")
                        append("Escalated: ${s.escalatedComplaints} • Overdue (>${d.escalationThresholdHours}h): ${s.overdueComplaints}")
                    }
                    recentAdapter.submitList(d.recentlySubmitted)
                }
                is ApiResult.Error -> {
                    binding.progressDeptDashboard.isVisible = false
                    binding.swipeDeptDashboard.isRefreshing = false
                    binding.tvDeptDashboardError.isVisible = true
                    binding.tvDeptDashboardError.text = res.message
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
