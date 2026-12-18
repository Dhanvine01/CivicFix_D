package com.example.utils

import com.example.network.ApiClient

/**
 * Builds authenticated image and share URLs from the active backend Base URL.
 */
object MediaUrlHelper {

    fun issueImageUrl(issueId: Int): String {
        val base = ApiClient.getSessionManager().getBaseUrl().trimEnd('/')
        return "$base/api/issues/$issueId/image"
    }

    fun feedIssueImageUrl(issueId: Int): String {
        val base = ApiClient.getSessionManager().getBaseUrl().trimEnd('/')
        return "$base/api/feed/issues/$issueId/image"
    }

    fun evidenceImageUrl(issueId: Int, evidenceId: Int): String {
        val base = ApiClient.getSessionManager().getBaseUrl().trimEnd('/')
        return "$base/api/issues/$issueId/resolution-evidence/$evidenceId/image"
    }

    fun evidenceImageUrl(issueId: Int, ev: com.example.models.ResolutionEvidenceItem): String {
        resolveAbsoluteUrl(ev.imageUrl)?.let { return it }
        return evidenceImageUrl(issueId, ev.id)
    }

    fun sharedIssueUrl(shareToken: String): String {
        val base = ApiClient.getSessionManager().getBaseUrl().trimEnd('/')
        return "$base/api/issues/shared/$shareToken"
    }

    fun resolveAbsoluteUrl(rawUrl: String?): String? {
        return ApiClient.getSessionManager().resolveAbsoluteUrl(rawUrl)
    }
}
