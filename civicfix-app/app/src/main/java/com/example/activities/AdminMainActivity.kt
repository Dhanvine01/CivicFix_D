package com.example.activities

import android.content.Intent
import android.os.Bundle
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.ActivityAdminMainBinding
import com.example.fragments.admin.AdminComplaintsFragment
import com.example.fragments.admin.AdminDashboardFragment
import com.example.fragments.admin.AdminNavigationHost
import com.example.fragments.admin.AdminProfileFragment
import com.example.fragments.admin.EscalatedIssuesFragment
import com.example.fragments.admin.SuperAdminGovernanceFragment
import com.example.viewmodels.GovernanceSection
import com.example.models.Issue
import com.example.network.ApiClient
import com.example.network.SessionExpiryBus
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/**
 * Super Administrator Portal Navigation Shell (V2.1).
 * Strictly enforces super_admin-only role access (redirects department_admin -> DepartmentAdminMainActivity
 * and citizen -> CitizenMainActivity), hosts Dashboard, Complaints, Escalated/Overdue, Governance,
 * and Admin Profile tabs.
 */
class AdminMainActivity : AppCompatActivity(), AdminNavigationHost {

    private lateinit var binding: ActivityAdminMainBinding
    private var activeTabId: Int = R.id.nav_admin_dashboard
    private var pendingComplaintsStatusFilter: String? = null
    private var pendingShowOverdueTab: Boolean = false
    private var pendingGovernanceSection: GovernanceSection? = null

    private val adminDetailLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            refreshAdminScreens()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        binding = ActivityAdminMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (!ensureValidAdminSession()) return

        activeTabId = savedInstanceState?.getInt(STATE_ACTIVE_TAB, R.id.nav_admin_dashboard)
            ?: R.id.nav_admin_dashboard

        setupBottomNavigation()
        setupBackNavigation()
        observeSessionExpiry()

        if (savedInstanceState == null) {
            showTab(R.id.nav_admin_dashboard)
        }
    }

    override fun onResume() {
        super.onResume()
        ensureValidAdminSession()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_ACTIVE_TAB, activeTabId)
    }

    private fun ensureValidAdminSession(): Boolean {
        val session = ApiClient.getSessionManager()
        val user = session.getCachedUser()
        if (user == null || !session.isLoggedIn()) {
            startActivity(RoleRouter.createLoginIntent(this))
            finish()
            return false
        }
        if (!user.isSuperAdmin) {
            startActivity(RoleRouter.createRoleHomeIntent(this, user))
            finish()
            return false
        }
        return true
    }

    private fun setupBottomNavigation() {
        binding.bottomNavAdmin.setOnItemSelectedListener { item ->
            if (item.itemId == activeTabId && supportFragmentManager.findFragmentById(R.id.adminFragmentContainer) != null) {
                return@setOnItemSelectedListener true
            }
            showTab(item.itemId)
            true
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (activeTabId != R.id.nav_admin_dashboard) {
                    binding.bottomNavAdmin.selectedItemId = R.id.nav_admin_dashboard
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun showTab(tabId: Int) {
        activeTabId = tabId
        val tag = tagForTab(tabId)
        val existing = supportFragmentManager.findFragmentByTag(tag)
        val target: Fragment = existing ?: createFragmentForTab(tabId)

        if (tabId == R.id.nav_admin_complaints && target is AdminComplaintsFragment) {
            target.applyStatusFilter(pendingComplaintsStatusFilter)
            pendingComplaintsStatusFilter = null
        } else if (tabId == R.id.nav_admin_escalated && target is EscalatedIssuesFragment) {
            target.selectMode(showOverdue = pendingShowOverdueTab)
            pendingShowOverdueTab = false
        } else if (tabId == R.id.nav_admin_governance && target is SuperAdminGovernanceFragment) {
            pendingGovernanceSection?.let { target.openSection(it) }
            pendingGovernanceSection = null
        }

        supportFragmentManager.beginTransaction()
            .replace(R.id.adminFragmentContainer, target, tag)
            .commit()
    }

    private fun createFragmentForTab(tabId: Int): Fragment {
        return when (tabId) {
            R.id.nav_admin_dashboard -> AdminDashboardFragment()
            R.id.nav_admin_complaints -> {
                val filter = pendingComplaintsStatusFilter
                pendingComplaintsStatusFilter = null
                AdminComplaintsFragment.newInstance(filter)
            }
            R.id.nav_admin_escalated -> {
                val showOverdue = pendingShowOverdueTab
                pendingShowOverdueTab = false
                EscalatedIssuesFragment.newInstance(showOverdue)
            }
            R.id.nav_admin_governance -> {
                val sec = pendingGovernanceSection
                pendingGovernanceSection = null
                SuperAdminGovernanceFragment.newInstance(sec)
            }
            R.id.nav_admin_profile -> AdminProfileFragment()
            else -> AdminDashboardFragment()
        }
    }

    private fun tagForTab(tabId: Int): String = when (tabId) {
        R.id.nav_admin_dashboard -> TAG_DASHBOARD
        R.id.nav_admin_complaints -> TAG_COMPLAINTS
        R.id.nav_admin_escalated -> TAG_ESCALATED
        R.id.nav_admin_governance -> TAG_GOVERNANCE
        R.id.nav_admin_profile -> TAG_PROFILE
        else -> TAG_DASHBOARD
    }

    private fun refreshAdminScreens() {
        (supportFragmentManager.findFragmentByTag(TAG_DASHBOARD) as? AdminDashboardFragment)
            ?.refreshDashboard()
        (supportFragmentManager.findFragmentByTag(TAG_COMPLAINTS) as? AdminComplaintsFragment)
            ?.refreshComplaints()
        (supportFragmentManager.findFragmentByTag(TAG_ESCALATED) as? EscalatedIssuesFragment)
            ?.refreshList()
    }

    private fun observeSessionExpiry() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SessionExpiryBus.sessionExpired.collect {
                    startActivity(
                        RoleRouter.createLoginIntent(
                            this@AdminMainActivity,
                            sessionExpired = true,
                            revokedReason = SessionExpiryBus.consumeReason()
                        )
                    )
                    finish()
                }
            }
        }
    }

    // --- AdminNavigationHost ---

    override fun updateEscalatedBadge(count: Int) {
        if (count > 0) {
            val badge = binding.bottomNavAdmin.getOrCreateBadge(R.id.nav_admin_escalated)
            badge.isVisible = true
            badge.number = count
            badge.backgroundColor = ContextCompat.getColor(this, R.color.civic_error)
            badge.badgeTextColor = ContextCompat.getColor(this, R.color.white)
        } else {
            binding.bottomNavAdmin.removeBadge(R.id.nav_admin_escalated)
        }
    }

    override fun openAdminComplaintsTab(statusFilter: String?) {
        pendingComplaintsStatusFilter = statusFilter
        if (binding.bottomNavAdmin.selectedItemId == R.id.nav_admin_complaints) {
            val fragment = supportFragmentManager.findFragmentById(R.id.adminFragmentContainer)
            if (fragment is AdminComplaintsFragment) {
                fragment.applyStatusFilter(statusFilter)
                pendingComplaintsStatusFilter = null
            }
        } else {
            binding.bottomNavAdmin.selectedItemId = R.id.nav_admin_complaints
        }
    }

    override fun openAdminEscalatedTab(showOverdueTab: Boolean) {
        pendingShowOverdueTab = showOverdueTab
        if (binding.bottomNavAdmin.selectedItemId == R.id.nav_admin_escalated) {
            val fragment = supportFragmentManager.findFragmentById(R.id.adminFragmentContainer)
            if (fragment is EscalatedIssuesFragment) {
                fragment.selectMode(showOverdue = showOverdueTab)
                pendingShowOverdueTab = false
            }
        } else {
            binding.bottomNavAdmin.selectedItemId = R.id.nav_admin_escalated
        }
    }

    override fun openGovernanceSection(section: GovernanceSection) {
        pendingGovernanceSection = section
        if (binding.bottomNavAdmin.selectedItemId == R.id.nav_admin_governance) {
            val fragment = supportFragmentManager.findFragmentById(R.id.adminFragmentContainer)
            if (fragment is SuperAdminGovernanceFragment) {
                fragment.openSection(section)
                pendingGovernanceSection = null
            }
        } else {
            binding.bottomNavAdmin.selectedItemId = R.id.nav_admin_governance
        }
    }

    override fun openAdminComplaintDetail(issue: Issue) {
        openAdminComplaintDetailById(issue.id, issue.complaintReference)
    }

    override fun openAdminComplaintDetailById(issueId: Int, complaintRef: String?) {
        adminDetailLauncher.launch(
            AdminComplaintDetailActivity.createIntent(this, issueId, complaintRef)
        )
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
        private const val STATE_ACTIVE_TAB = "state_admin_active_tab"
        private const val TAG_DASHBOARD = "tab_admin_dashboard"
        private const val TAG_COMPLAINTS = "tab_admin_complaints"
        private const val TAG_ESCALATED = "tab_admin_escalated"
        private const val TAG_GOVERNANCE = "tab_admin_governance"
        private const val TAG_PROFILE = "tab_admin_profile"
    }
}
