package com.example.activities

import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.ActivityDepartmentAdminMainBinding
import com.example.fragments.admin.AdminProfileFragment
import com.example.fragments.dept.DepartmentAdminNavigationHost
import com.example.fragments.dept.DepartmentAnalyticsFragment
import com.example.fragments.dept.DepartmentDashboardFragment
import com.example.fragments.dept.DepartmentIssuesFragment
import com.example.models.Issue
import com.example.network.ApiClient
import com.example.network.SessionExpiryBus
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/**
 * Department Administrator Portal Shell (V2.1).
 * Strictly enforces `user.isDepartmentAdmin` and isolates navigation to department-scoped tabs:
 * Home Dashboard, Assigned Issues, Department Analytics & Audit Logs, and Profile.
 */
class DepartmentAdminMainActivity : AppCompatActivity(), DepartmentAdminNavigationHost {

    private lateinit var binding: ActivityDepartmentAdminMainBinding
    private var activeTabId: Int = R.id.nav_dept_dashboard
    private var pendingStatusFilter: String? = null

    private val detailLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            refreshDepartmentScreens()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        binding = ActivityDepartmentAdminMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (!ensureValidDepartmentAdminSession()) return

        activeTabId = savedInstanceState?.getInt(STATE_ACTIVE_TAB, R.id.nav_dept_dashboard)
            ?: R.id.nav_dept_dashboard

        binding.bottomNavDeptAdmin.setOnItemSelectedListener { item ->
            if (item.itemId == activeTabId && supportFragmentManager.findFragmentById(R.id.deptAdminFragmentContainer) != null) {
                return@setOnItemSelectedListener true
            }
            showTab(item.itemId)
            true
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (activeTabId != R.id.nav_dept_dashboard) {
                    binding.bottomNavDeptAdmin.selectedItemId = R.id.nav_dept_dashboard
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SessionExpiryBus.sessionExpired.collect {
                    startActivity(
                        RoleRouter.createLoginIntent(
                            this@DepartmentAdminMainActivity,
                            sessionExpired = true,
                            revokedReason = SessionExpiryBus.consumeReason()
                        )
                    )
                    finish()
                }
            }
        }

        if (savedInstanceState == null) {
            showTab(R.id.nav_dept_dashboard)
        }
    }

    override fun onResume() {
        super.onResume()
        ensureValidDepartmentAdminSession()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_ACTIVE_TAB, activeTabId)
    }

    private fun ensureValidDepartmentAdminSession(): Boolean {
        val session = ApiClient.getSessionManager()
        val user = session.getCachedUser()
        if (user == null || !session.isLoggedIn()) {
            startActivity(RoleRouter.createLoginIntent(this))
            finish()
            return false
        }
        if (!user.isDepartmentAdmin) {
            startActivity(RoleRouter.createRoleHomeIntent(this, user))
            finish()
            return false
        }
        return true
    }

    private fun showTab(tabId: Int) {
        activeTabId = tabId
        val tag = tagForTab(tabId)
        val existing = supportFragmentManager.findFragmentByTag(tag)
        val target: Fragment = existing ?: when (tabId) {
            R.id.nav_dept_dashboard -> DepartmentDashboardFragment()
            R.id.nav_dept_issues -> {
                val filter = pendingStatusFilter
                pendingStatusFilter = null
                DepartmentIssuesFragment.newInstance(filter)
            }
            R.id.nav_dept_analytics -> DepartmentAnalyticsFragment()
            R.id.nav_dept_profile -> AdminProfileFragment()
            else -> DepartmentDashboardFragment()
        }
        if (tabId == R.id.nav_dept_issues && target is DepartmentIssuesFragment && pendingStatusFilter != null) {
            target.applyStatusFilter(pendingStatusFilter)
            pendingStatusFilter = null
        }
        supportFragmentManager.beginTransaction()
            .replace(R.id.deptAdminFragmentContainer, target, tag)
            .commit()
    }

    private fun tagForTab(tabId: Int): String = when (tabId) {
        R.id.nav_dept_dashboard -> TAG_DASHBOARD
        R.id.nav_dept_issues -> TAG_ISSUES
        R.id.nav_dept_analytics -> TAG_ANALYTICS
        R.id.nav_dept_profile -> TAG_PROFILE
        else -> TAG_DASHBOARD
    }

    private fun refreshDepartmentScreens() {
        (supportFragmentManager.findFragmentByTag(TAG_DASHBOARD) as? DepartmentDashboardFragment)?.refreshData()
        (supportFragmentManager.findFragmentByTag(TAG_ISSUES) as? DepartmentIssuesFragment)?.refreshData()
        (supportFragmentManager.findFragmentByTag(TAG_ANALYTICS) as? DepartmentAnalyticsFragment)?.refreshData()
    }

    override fun openDepartmentIssuesTab(statusFilter: String?) {
        pendingStatusFilter = statusFilter
        if (binding.bottomNavDeptAdmin.selectedItemId == R.id.nav_dept_issues) {
            val f = supportFragmentManager.findFragmentById(R.id.deptAdminFragmentContainer)
            if (f is DepartmentIssuesFragment) {
                f.applyStatusFilter(statusFilter)
                pendingStatusFilter = null
            }
        } else {
            binding.bottomNavDeptAdmin.selectedItemId = R.id.nav_dept_issues
        }
    }

    override fun openDepartmentIssueDetail(issue: Issue) {
        openDepartmentIssueDetailById(issue.id, issue.complaintReference)
    }

    override fun openDepartmentIssueDetailById(issueId: Int, complaintRef: String?) {
        detailLauncher.launch(DepartmentIssueDetailActivity.createIntent(this, issueId, complaintRef))
    }

    override fun openNotifications() {
        startActivity(Intent(this, NotificationsActivity::class.java))
    }

    override fun openCivicMap() {
        startActivity(Intent(this, CivicMapActivity::class.java))
    }

    override fun openServerSettings() = Unit

    override fun requestLogout() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.logout_confirm_title)
            .setMessage(R.string.logout_confirm_message)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_logout) { _, _ ->
                ApiClient.getSessionManager().clearSession()
                startActivity(RoleRouter.createLoginIntent(this))
                finish()
            }
            .show()
    }

    companion object {
        private const val STATE_ACTIVE_TAB = "state_dept_active_tab"
        private const val TAG_DASHBOARD = "tag_dept_dashboard"
        private const val TAG_ISSUES = "tag_dept_issues"
        private const val TAG_ANALYTICS = "tag_dept_analytics"
        private const val TAG_PROFILE = "tag_dept_profile"
    }
}
