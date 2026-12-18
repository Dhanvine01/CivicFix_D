package com.example.activities

import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.fragments.citizen.CitizenNavigationHost
import com.example.fragments.citizen.NotificationsFragment
import com.example.models.Issue
import com.example.network.ApiClient
import com.example.network.SessionExpiryBus
import kotlinx.coroutines.launch

/**
 * Standalone Notifications screen wrapping NotificationsFragment so Citizens,
 * Department Admins, and Super Admins can view and mark notifications read from any portal.
 */
class NotificationsActivity : AppCompatActivity(), CitizenNavigationHost {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContentView(R.layout.activity_notifications)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.notificationsActivityContainer, NotificationsFragment())
                .commit()
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SessionExpiryBus.sessionExpired.collect {
                    startActivity(
                        RoleRouter.createLoginIntent(
                            this@NotificationsActivity,
                            sessionExpired = true,
                            revokedReason = SessionExpiryBus.consumeReason()
                        )
                    )
                    finish()
                }
            }
        }
    }

    override fun updateUnreadBadge(count: Int) = Unit
    override fun openMyComplaintsTab(statusFilter: String?) = finish()
    override fun openNotificationsTab() = Unit
    override fun openReportIssue() = Unit
    override fun openComplaintDetail(issue: Issue) = openComplaintDetailById(issue.id, issue.complaintReference)
    override fun openComplaintDetailById(issueId: Int, complaintRef: String?) {
        val user = ApiClient.getSessionManager().getCachedUser()
        val intent = when {
            user?.isSuperAdmin == true -> AdminComplaintDetailActivity.createIntent(this, issueId, complaintRef)
            user?.isDepartmentAdmin == true -> DepartmentIssueDetailActivity.createIntent(this, issueId, complaintRef)
            else -> ComplaintDetailActivity.createIntent(this, issueId, complaintRef)
        }
        startActivity(intent)
    }
    override fun openServerSettings() = Unit
    override fun requestLogout() = Unit
}
