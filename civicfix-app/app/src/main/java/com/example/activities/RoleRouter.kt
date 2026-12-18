package com.example.activities

import android.content.Context
import android.content.Intent
import com.example.R
import com.example.models.User
import com.example.network.ApiClient

/**
 * Centralizes three-level RBAC navigation across Citizen, Department Admin,
 * Super Admin, Login, and shared complaint deep-link resumption.
 * Quarantines legacy `admin` accounts.
 */
object RoleRouter {
    const val EXTRA_SESSION_EXPIRED = "extra_session_expired"
    const val EXTRA_AUTH_REVOKED_REASON = "extra_auth_revoked_reason"
    const val EXTRA_PENDING_SHARE_TOKEN = "extra_pending_share_token"

    fun createRoleHomeIntent(context: Context, user: User): Intent {
        if (!user.isActive) {
            ApiClient.getSessionManager().clearSession()
            return createLoginIntent(
                context = context,
                sessionExpired = false,
                revokedReason = context.getString(R.string.error_account_revoked_default)
            )
        }
        return when {
            user.isSuperAdmin -> Intent(context, AdminMainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            user.isDepartmentAdmin -> Intent(context, DepartmentAdminMainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            user.isCitizen -> Intent(context, CitizenMainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            }
            user.isLegacyAdmin -> {
                ApiClient.getSessionManager().clearSession()
                createLoginIntent(
                    context = context,
                    sessionExpired = false,
                    revokedReason = context.getString(R.string.error_legacy_admin_quarantined)
                )
            }
            else -> {
                ApiClient.getSessionManager().clearSession()
                createLoginIntent(
                    context = context,
                    sessionExpired = false,
                    revokedReason = context.getString(R.string.error_account_revoked_default)
                )
            }
        }
    }

    fun navigateAfterAuth(
        activity: android.app.Activity,
        user: User,
        pendingShareToken: String? = null
    ) {
        val homeIntent = createRoleHomeIntent(activity, user)
        val cleanToken = pendingShareToken?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanToken != null && user.isActive && !user.isLegacyAdmin &&
            (user.isSuperAdmin || user.isDepartmentAdmin || user.isCitizen)
        ) {
            val sharedIntent = SharedIssueRouterActivity.createIntent(activity, cleanToken)
            activity.startActivities(arrayOf(homeIntent, sharedIntent))
        } else {
            activity.startActivity(homeIntent)
        }
        activity.finish()
    }

    fun createLoginIntent(
        context: Context,
        sessionExpired: Boolean = false,
        revokedReason: String? = null,
        pendingShareToken: String? = null
    ): Intent {
        return Intent(context, LoginActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra(EXTRA_SESSION_EXPIRED, sessionExpired)
            if (!revokedReason.isNullOrBlank()) {
                putExtra(EXTRA_AUTH_REVOKED_REASON, revokedReason)
            }
            if (!pendingShareToken.isNullOrBlank()) {
                putExtra(EXTRA_PENDING_SHARE_TOKEN, pendingShareToken.trim())
            }
        }
    }
}
