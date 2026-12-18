package com.example.activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.databinding.ActivitySharedIssueBinding
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.SessionExpiryBus
import com.example.repositories.FeedRepository
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.ShareLinkHelper
import com.example.utils.SharedIssueDestination
import kotlinx.coroutines.launch

/**
 * Resolves shared complaint links (GET /api/issues/shared/:shareToken) from OS deep links
 * or in-app share link input, verifies session/RBAC state, and opens the role-appropriate detail screen.
 */
class SharedIssueRouterActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySharedIssueBinding
    private val feedRepository = FeedRepository()
    private var shareToken: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        binding = ActivitySharedIssueBinding.inflate(layoutInflater)
        setContentView(binding.root)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.rootSharedIssue)

        shareToken = resolveIncomingShareToken(intent)
        val token = shareToken
        if (token.isNullOrBlank()) {
            showError(getString(R.string.feed_shared_link_invalid), isNetworkError = false)
            binding.btnSharedRetry.isVisible = false
        } else {
            val session = ApiClient.getSessionManager()
            val cachedUser = session.getCachedUser()
            if (!session.isLoggedIn() || cachedUser == null || !cachedUser.isActive || cachedUser.isLegacyAdmin) {
                startActivity(RoleRouter.createLoginIntent(this, pendingShareToken = token))
                finish()
                return
            }
            observeSessionExpiry(token)
            resolveAndRoute(token)
        }

        binding.btnSharedRetry.setOnClickListener {
            shareToken?.let { resolveAndRoute(it) }
        }
        binding.btnSharedServerSettings.isVisible = false
        binding.btnSharedBackHome.setOnClickListener {
            val user = ApiClient.getSessionManager().getCachedUser()
            if (user != null) {
                startActivity(RoleRouter.createRoleHomeIntent(this, user))
            } else {
                startActivity(RoleRouter.createLoginIntent(this))
            }
            finish()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val newToken = resolveIncomingShareToken(intent)
        if (!newToken.isNullOrBlank()) {
            shareToken = newToken
            resolveAndRoute(newToken)
        }
    }

    private fun observeSessionExpiry(token: String) {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SessionExpiryBus.sessionExpired.collect {
                    startActivity(
                        RoleRouter.createLoginIntent(
                            this@SharedIssueRouterActivity,
                            sessionExpired = true,
                            revokedReason = SessionExpiryBus.consumeReason(),
                            pendingShareToken = token
                        )
                    )
                    finish()
                }
            }
        }
    }

    private fun resolveAndRoute(token: String) {
        binding.layoutSharedLoading.isVisible = true
        binding.cardSharedError.isVisible = false
        lifecycleScope.launch {
            when (val res = feedRepository.getSharedIssue(token)) {
                is ApiResult.Success -> {
                    val issue = res.data
                    val user = ApiClient.getSessionManager().getCachedUser()
                    val destination = ShareLinkHelper.resolveTargetDestination(user, issue)
                    val targetIntent = when (destination) {
                        SharedIssueDestination.SUPER_ADMIN_DETAIL ->
                            AdminComplaintDetailActivity.createIntent(
                                this@SharedIssueRouterActivity,
                                issue.id,
                                issue.complaintReference
                            )
                        SharedIssueDestination.DEPARTMENT_ISSUE_DETAIL ->
                            DepartmentIssueDetailActivity.createIntent(
                                this@SharedIssueRouterActivity,
                                issue.id,
                                issue.complaintReference
                            )
                        SharedIssueDestination.CITIZEN_COMPLAINT_DETAIL ->
                            ComplaintDetailActivity.createIntent(
                                this@SharedIssueRouterActivity,
                                issue.id,
                                issue.complaintReference
                            )
                        SharedIssueDestination.PUBLIC_FEED_DETAIL ->
                            FeedIssueDetailActivity.createIntentForShareToken(
                                this@SharedIssueRouterActivity,
                                token
                            )
                    }
                    startActivity(targetIntent)
                    finish()
                }
                is ApiResult.Error -> {
                    showError(res.message, isNetworkError = res.isNetworkError)
                }
            }
        }
    }

    private fun showError(message: String, isNetworkError: Boolean) {
        binding.layoutSharedLoading.isVisible = false
        binding.cardSharedError.isVisible = true
        binding.tvSharedErrorMessage.text = message
        binding.btnSharedRetry.isVisible = shareToken != null
        binding.btnSharedServerSettings.isVisible = false
    }

    private fun resolveIncomingShareToken(intent: Intent?): String? {
        if (intent == null) return null
        intent.getStringExtra(EXTRA_SHARE_TOKEN)?.let { direct ->
            ShareLinkHelper.extractShareToken(direct)?.let { return it }
        }
        intent.dataString?.let { uriStr ->
            ShareLinkHelper.extractShareToken(uriStr)?.let { return it }
        }
        return null
    }

    companion object {
        private const val EXTRA_SHARE_TOKEN = "extra_shared_router_token"

        fun createIntent(context: Context, shareToken: String): Intent {
            return Intent(context, SharedIssueRouterActivity::class.java).apply {
                putExtra(EXTRA_SHARE_TOKEN, shareToken)
            }
        }
    }
}
