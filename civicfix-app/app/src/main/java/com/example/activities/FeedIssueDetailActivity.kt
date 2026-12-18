package com.example.activities

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.EditText
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.example.R
import com.example.adapters.FeedCommentAdapter
import com.example.databinding.ActivityFeedIssueDetailBinding
import com.example.models.CreateSubscriptionRequest
import com.example.models.FeedComment
import com.example.models.Issue
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.SessionExpiryBus
import com.example.repositories.FeedRepository
import com.example.repositories.IssueRepository
import com.example.repositories.V3CivicRepository
import com.example.utils.DateFormatter
import com.example.utils.EdgeToEdgeHelper
import com.example.utils.MediaUrlHelper
import com.example.utils.PriorityBadgeHelper
import com.example.utils.StatusBadgeHelper
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch

class FeedIssueDetailActivity : AppCompatActivity() {

    private lateinit var binding: ActivityFeedIssueDetailBinding
    private val feedRepository = FeedRepository()
    private val issueRepository = IssueRepository()
    private val v3Repository = V3CivicRepository()
    private lateinit var commentAdapter: FeedCommentAdapter

    private var issueId: Int = -1
    private var shareToken: String? = null
    private var currentIssue: Issue? = null
    private var activeSubscriptionId: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        binding = ActivityFeedIssueDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)

        EdgeToEdgeHelper.applySystemBarsPadding(binding.headerFeedDetail, applyTop = true, applyBottom = false)
        EdgeToEdgeHelper.applySystemBarsPadding(binding.layoutCommentComposer, applyTop = false, applyBottom = true, includeIme = true)

        issueId = intent.getIntExtra(EXTRA_ISSUE_ID, -1)
        shareToken = intent.getStringExtra(EXTRA_SHARE_TOKEN)?.trim()?.takeIf { it.isNotEmpty() }
        if (issueId <= 0 && shareToken == null) {
            finish()
            return
        }

        val currentUser = ApiClient.getSessionManager().getCachedUser()
        commentAdapter = FeedCommentAdapter(
            currentUserId = currentUser?.id ?: -1,
            isSuperAdmin = currentUser?.isSuperAdmin == true,
            onDeleteClick = { comment -> deleteComment(comment) },
            onReportClick = { comment -> showReportDialog("comment", commentId = comment.id) }
        )
        binding.rvFeedComments.layoutManager = LinearLayoutManager(this)
        binding.rvFeedComments.adapter = commentAdapter

        binding.btnFeedDetailBack.setOnClickListener { finish() }
        binding.btnFeedDetailRetry.setOnClickListener { loadDetailAndComments() }
        binding.btnFeedDetailShare.setOnClickListener { currentIssue?.let { shareIssue(it) } }
        binding.btnFeedDetailReport.setOnClickListener {
            if (issueId > 0) showReportDialog("issue", reportIssueId = issueId)
        }
        binding.btnFeedDetailSupport.setOnClickListener { toggleSupport() }
        binding.btnFeedDetailSubscribe.setOnClickListener { toggleSubscription() }
        binding.btnPostComment.setOnClickListener { postComment() }

        observeSessionExpiry()
        loadDetailAndComments()
    }

    private fun observeSessionExpiry() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                SessionExpiryBus.sessionExpired.collect {
                    startActivity(
                        RoleRouter.createLoginIntent(
                            this@FeedIssueDetailActivity,
                            sessionExpired = true,
                            revokedReason = SessionExpiryBus.consumeReason()
                        )
                    )
                    finish()
                }
            }
        }
    }

    private fun loadDetailAndComments() {
        binding.progressFeedDetail.isVisible = true
        binding.cardFeedDetailError.isVisible = false
        lifecycleScope.launch {
            val res = if (issueId > 0) {
                feedRepository.getFeedIssueDetail(issueId)
            } else {
                feedRepository.getSharedIssue(shareToken.orEmpty())
            }
            when (res) {
                is ApiResult.Success -> {
                    binding.progressFeedDetail.isVisible = false
                    binding.cardFeedDetailError.isVisible = false
                    issueId = res.data.id
                    currentIssue = res.data
                    bindIssue(res.data)
                    if (issueId > 0) {
                        loadComments()
                        loadSubscriptionStatus()
                    }
                }
                is ApiResult.Error -> {
                    binding.progressFeedDetail.isVisible = false
                    if (currentIssue == null) {
                        binding.cardFeedDetailContent.isVisible = false
                        binding.cardFeedDetailError.isVisible = true
                        binding.tvFeedDetailError.text = res.message
                    } else {
                        Snackbar.make(binding.root, res.message, Snackbar.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private suspend fun loadComments() {
        if (issueId <= 0) return
        when (val res = feedRepository.getComments(issueId)) {
            is ApiResult.Success -> {
                commentAdapter.submitList(res.data.items)
                binding.tvFeedCommentsEmpty.isVisible = res.data.items.isEmpty()
            }
            is ApiResult.Error -> {
                Snackbar.make(binding.root, res.message, Snackbar.LENGTH_SHORT).show()
            }
        }
    }

    private fun bindIssue(issue: Issue) {
        binding.cardFeedDetailContent.isVisible = true
        binding.tvFeedDetailRef.text = issue.complaintReference
        binding.tvFeedDetailTitle.text = issue.title
        binding.tvFeedDetailDescription.text = issue.description
        binding.tvFeedDetailAddress.text = listOfNotNull(
            issue.address.takeIf { it.isNotBlank() },
            issue.locality?.takeIf { it.isNotBlank() }?.let { "Locality: $it" }
        ).joinToString("\n")

        StatusBadgeHelper.applyToBadge(this, binding.tvFeedDetailStatus, issue.status)
        PriorityBadgeHelper.applyToBadge(this, binding.tvFeedDetailPriority, issue.priorityLevel, issue.priorityScore)

        val meta = listOfNotNull(
            issue.categoryName?.takeIf { it.isNotBlank() },
            issue.citizen?.name?.takeIf { it.isNotBlank() }?.let { "By $it" },
            issue.submittedAt.takeIf { it.isNotBlank() }?.let { DateFormatter.formatDateTime(it) }
        ).joinToString(" • ")
        binding.tvFeedDetailMeta.text = meta

        val resolvedImageUrl = MediaUrlHelper.resolveAbsoluteUrl(issue.effectiveImageUrl)
        val hasPhoto = resolvedImageUrl != null || !issue.imagePath.isNullOrBlank()
        binding.ivFeedDetailPhoto.isVisible = hasPhoto
        if (hasPhoto) {
            val urlToLoad = resolvedImageUrl ?: MediaUrlHelper.feedIssueImageUrl(issue.id)
            binding.ivFeedDetailPhoto.load(
                urlToLoad,
                ApiClient.getAuthenticatedImageLoader()
            ) {
                placeholder(R.drawable.ic_image_placeholder)
                error(R.drawable.ic_image_placeholder)
            }
        }

        updateSupportButton(issue)

        val locality = issue.locality?.takeIf { it.isNotBlank() }
        binding.btnFeedDetailLocalityMemory.isVisible = locality != null
        binding.btnFeedDetailLocalityMemory.setOnClickListener {
            if (locality != null) {
                startActivity(CivicMemoryActivity.createIntent(this, locality))
            }
        }
    }

    private fun updateSupportButton(issue: Issue) {
        binding.btnFeedDetailSupport.text = if (issue.userHasSupported) {
            "${getString(R.string.feed_supported_action)} (${issue.supporterCount})"
        } else {
            "${getString(R.string.feed_support_action)} (${issue.supporterCount})"
        }
    }

    private fun toggleSupport() {
        val issue = currentIssue ?: return
        binding.btnFeedDetailSupport.isEnabled = false
        lifecycleScope.launch {
            val res = if (issue.userHasSupported) {
                issueRepository.unsupportIssue(issue.id)
            } else {
                issueRepository.supportIssue(issue.id)
            }
            binding.btnFeedDetailSupport.isEnabled = true
            when (res) {
                is ApiResult.Success -> {
                    val updated = issue.copy(
                        supporterCount = res.data.supporterCount,
                        userHasSupported = res.data.supported
                    )
                    currentIssue = updated
                    updateSupportButton(updated)
                }
                is ApiResult.Error -> {
                    Snackbar.make(binding.root, res.message, Snackbar.LENGTH_SHORT).show()
                }
            }
        }
    }

    private suspend fun loadSubscriptionStatus() {
        if (issueId <= 0) return
        when (val res = v3Repository.getSubscriptions(subscriptionType = "issue")) {
            is ApiResult.Success -> {
                activeSubscriptionId = res.data.firstOrNull { it.issueId == issueId && it.isActive }?.id
                updateSubscribeButton()
            }
            is ApiResult.Error -> Unit
        }
    }

    private fun updateSubscribeButton() {
        val subscribed = activeSubscriptionId != null
        binding.btnFeedDetailSubscribe.setText(
            if (subscribed) R.string.v3_sub_subscribed_issue else R.string.v3_sub_subscribe_issue
        )
    }

    private fun toggleSubscription() {
        if (issueId <= 0) return
        binding.btnFeedDetailSubscribe.isEnabled = false
        val existingId = activeSubscriptionId
        lifecycleScope.launch {
            if (existingId != null) {
                when (val res = v3Repository.deleteSubscription(existingId)) {
                    is ApiResult.Success -> {
                        activeSubscriptionId = null
                        updateSubscribeButton()
                        Snackbar.make(binding.root, R.string.v3_sub_removed_toast, Snackbar.LENGTH_SHORT).show()
                    }
                    is ApiResult.Error -> Snackbar.make(binding.root, res.message, Snackbar.LENGTH_LONG).show()
                }
            } else {
                when (
                    val res = v3Repository.createSubscription(
                        CreateSubscriptionRequest(subscriptionType = "issue", issueId = issueId)
                    )
                ) {
                    is ApiResult.Success -> {
                        activeSubscriptionId = res.data.id
                        updateSubscribeButton()
                        Snackbar.make(binding.root, R.string.v3_sub_added_toast, Snackbar.LENGTH_SHORT).show()
                    }
                    is ApiResult.Error -> Snackbar.make(binding.root, res.message, Snackbar.LENGTH_LONG).show()
                }
            }
            binding.btnFeedDetailSubscribe.isEnabled = true
        }
    }

    private fun postComment() {
        if (issueId <= 0) return
        val text = binding.etNewComment.text?.toString()?.trim().orEmpty()
        if (text.length < 2) {
            Snackbar.make(binding.root, "Comment must be at least 2 characters.", Snackbar.LENGTH_SHORT).show()
            return
        }
        binding.btnPostComment.isEnabled = false
        lifecycleScope.launch {
            when (val res = feedRepository.addComment(issueId, text)) {
                is ApiResult.Success -> {
                    binding.etNewComment.setText("")
                    loadComments()
                }
                is ApiResult.Error -> {
                    Snackbar.make(binding.root, res.message, Snackbar.LENGTH_LONG).show()
                }
            }
            binding.btnPostComment.isEnabled = true
        }
    }

    private fun deleteComment(comment: FeedComment) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete Comment?")
            .setMessage("Remove this comment permanently?")
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton("Delete") { _, _ ->
                lifecycleScope.launch {
                    when (val res = feedRepository.deleteComment(comment.id)) {
                        is ApiResult.Success -> loadComments()
                        is ApiResult.Error -> Snackbar.make(binding.root, res.message, Snackbar.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun showReportDialog(
        targetType: String,
        reportIssueId: Int? = null,
        commentId: Int? = null
    ) {
        val input = EditText(this).apply {
            hint = getString(R.string.feed_report_reason_hint)
            minLines = 2
            setPadding(48, 32, 48, 24)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.feed_report_dialog_title)
            .setView(input)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.feed_report_action) { _, _ ->
                val reason = input.text?.toString()?.trim().orEmpty()
                if (reason.length < 5) {
                    Snackbar.make(binding.root, "Please provide a reason (min 5 characters).", Snackbar.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    when (
                        val res = feedRepository.reportAbuse(
                            targetType = targetType,
                            issueId = reportIssueId,
                            commentId = commentId,
                            reason = reason
                        )
                    ) {
                        is ApiResult.Success -> {
                            Snackbar.make(binding.root, R.string.feed_report_submitted, Snackbar.LENGTH_LONG).show()
                        }
                        is ApiResult.Error -> {
                            Snackbar.make(binding.root, res.message, Snackbar.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .show()
    }

    private fun shareIssue(issue: Issue) {
        val text = buildString {
            append("${issue.title} (${issue.complaintReference})\n")
            append("Status: ${issue.status} • Supporters: ${issue.supporterCount}\n")
            issue.shareToken?.takeIf { it.isNotBlank() }?.let {
                append(MediaUrlHelper.sharedIssueUrl(it))
            }
        }
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, issue.title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.feed_share_chooser_title)))
    }

    companion object {
        private const val EXTRA_ISSUE_ID = "extra_feed_issue_id"
        private const val EXTRA_SHARE_TOKEN = "extra_feed_share_token"

        fun createIntent(context: Context, issueId: Int): Intent {
            return Intent(context, FeedIssueDetailActivity::class.java).apply {
                putExtra(EXTRA_ISSUE_ID, issueId)
            }
        }

        fun createIntentForShareToken(context: Context, shareToken: String): Intent {
            return Intent(context, FeedIssueDetailActivity::class.java).apply {
                putExtra(EXTRA_SHARE_TOKEN, shareToken)
            }
        }
    }
}
