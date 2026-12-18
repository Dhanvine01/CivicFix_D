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
import com.example.databinding.ActivityCitizenMainBinding
import com.example.fragments.citizen.CitizenDashboardFragment
import com.example.fragments.citizen.CitizenNavigationHost
import com.example.fragments.citizen.CitizenProfileFragment
import com.example.fragments.citizen.CivicFeedFragment
import com.example.fragments.citizen.CivicMapFragment
import com.example.fragments.citizen.MyComplaintsFragment
import com.example.models.Issue
import com.example.network.ApiClient
import com.example.network.SessionExpiryBus
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch

/**
 * Citizen Portal Navigation Shell (V2.1).
 * Hosts 5 tabs: Home, CivicFeed, Civic Map/Heatmap, My Complaints, and Profile.
 * Enforces strict Citizen-only access and routes Notifications to NotificationsActivity.
 */
class CitizenMainActivity : AppCompatActivity(), CitizenNavigationHost {

    private lateinit var binding: ActivityCitizenMainBinding
    private var activeTabId: Int = R.id.nav_citizen_home
    private var pendingComplaintsStatusFilter: String? = null

    private val complaintDetailLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            refreshCitizenScreens()
        }
    }

    private val reportIssueLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            refreshCitizenScreens()

            val data = result.data
            val openDetails = data?.getBooleanExtra(ReportIssueActivity.EXTRA_OPEN_CREATED_DETAILS, false) == true
            val createdId = data?.getIntExtra(ReportIssueActivity.EXTRA_CREATED_ISSUE_ID, -1) ?: -1
            val createdRef = data?.getStringExtra(ReportIssueActivity.EXTRA_CREATED_ISSUE_REF)
            if (openDetails && createdId > 0) {
                openComplaintDetailById(createdId, createdRef)
            }
        }
    }

    private fun refreshCitizenScreens() {
        (supportFragmentManager.findFragmentByTag(TAG_HOME) as? CitizenDashboardFragment)?.refreshDashboard()
        (supportFragmentManager.findFragmentByTag(TAG_FEED) as? CivicFeedFragment)?.refreshFeed()
        (supportFragmentManager.findFragmentByTag(TAG_COMPLAINTS) as? MyComplaintsFragment)?.refreshComplaints()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        binding = ActivityCitizenMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        if (!ensureValidCitizenSession()) return

        activeTabId = savedInstanceState?.getInt(STATE_ACTIVE_TAB, R.id.nav_citizen_home)
            ?: R.id.nav_citizen_home

        setupBottomNavigation()
        setupBackNavigation()
        observeSessionExpiry()

        if (savedInstanceState == null) {
            showTab(R.id.nav_citizen_home)
        }
    }

    override fun onResume() {
        super.onResume()
        ensureValidCitizenSession()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_ACTIVE_TAB, activeTabId)
    }

    private fun ensureValidCitizenSession(): Boolean {
        val session = ApiClient.getSessionManager()
        val user = session.getCachedUser()
        if (user == null || !session.isLoggedIn()) {
            startActivity(RoleRouter.createLoginIntent(this))
            finish()
            return false
        }
        if (!user.isCitizen) {
            startActivity(RoleRouter.createRoleHomeIntent(this, user))
            finish()
            return false
        }
        return true
    }

    private fun setupBottomNavigation() {
        binding.bottomNavCitizen.setOnItemSelectedListener { item ->
            if (item.itemId == activeTabId && supportFragmentManager.findFragmentById(R.id.citizenFragmentContainer) != null) {
                return@setOnItemSelectedListener true
            }
            showTab(item.itemId)
            true
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (activeTabId != R.id.nav_citizen_home) {
                    binding.bottomNavCitizen.selectedItemId = R.id.nav_citizen_home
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

        if (tabId == R.id.nav_citizen_complaints && target is MyComplaintsFragment) {
            target.applyStatusFilter(pendingComplaintsStatusFilter)
            pendingComplaintsStatusFilter = null
        }

        supportFragmentManager.beginTransaction()
            .replace(R.id.citizenFragmentContainer, target, tag)
            .commit()
    }

    private fun createFragmentForTab(tabId: Int): Fragment {
        return when (tabId) {
            R.id.nav_citizen_home -> CitizenDashboardFragment()
            R.id.nav_citizen_feed -> CivicFeedFragment()
            R.id.nav_citizen_map -> CivicMapFragment()
            R.id.nav_citizen_complaints -> {
                val filter = pendingComplaintsStatusFilter
                pendingComplaintsStatusFilter = null
                MyComplaintsFragment.newInstance(filter)
            }
            R.id.nav_citizen_profile -> CitizenProfileFragment()
            else -> CitizenDashboardFragment()
        }
    }

    private fun tagForTab(tabId: Int): String = when (tabId) {
        R.id.nav_citizen_home -> TAG_HOME
        R.id.nav_citizen_feed -> TAG_FEED
        R.id.nav_citizen_map -> TAG_MAP
        R.id.nav_citizen_complaints -> TAG_COMPLAINTS
        R.id.nav_citizen_profile -> TAG_PROFILE
        else -> TAG_HOME
    }

    private fun observeSessionExpiry() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SessionExpiryBus.sessionExpired.collect {
                    startActivity(
                        RoleRouter.createLoginIntent(
                            this@CitizenMainActivity,
                            sessionExpired = true,
                            revokedReason = SessionExpiryBus.consumeReason()
                        )
                    )
                    finish()
                }
            }
        }
    }

    // --- CitizenNavigationHost ---

    override fun updateUnreadBadge(count: Int) {
        // Notification bell in dashboard header already shows live unread count;
        // notifications open in NotificationsActivity.
    }

    override fun openMyComplaintsTab(statusFilter: String?) {
        pendingComplaintsStatusFilter = statusFilter
        if (binding.bottomNavCitizen.selectedItemId == R.id.nav_citizen_complaints) {
            val fragment = supportFragmentManager.findFragmentById(R.id.citizenFragmentContainer)
            if (fragment is MyComplaintsFragment) {
                fragment.applyStatusFilter(statusFilter)
                pendingComplaintsStatusFilter = null
            }
        } else {
            binding.bottomNavCitizen.selectedItemId = R.id.nav_citizen_complaints
        }
    }

    override fun openNotificationsTab() {
        startActivity(Intent(this, NotificationsActivity::class.java))
    }

    override fun openReportIssue() {
        reportIssueLauncher.launch(Intent(this, ReportIssueActivity::class.java))
    }

    override fun openComplaintDetail(issue: Issue) {
        openComplaintDetailById(issue.id, issue.complaintReference)
    }

    override fun openComplaintDetailById(issueId: Int, complaintRef: String?) {
        complaintDetailLauncher.launch(
            ComplaintDetailActivity.createIntent(this, issueId, complaintRef)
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
        private const val STATE_ACTIVE_TAB = "state_active_tab"
        private const val TAG_HOME = "tab_citizen_home"
        private const val TAG_FEED = "tab_citizen_feed"
        private const val TAG_MAP = "tab_citizen_map"
        private const val TAG_COMPLAINTS = "tab_citizen_complaints"
        private const val TAG_PROFILE = "tab_citizen_profile"
    }
}
