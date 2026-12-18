package com.example.utils

import com.example.models.Issue
import com.example.models.User

enum class SharedIssueDestination {
    SUPER_ADMIN_DETAIL,
    DEPARTMENT_ISSUE_DETAIL,
    CITIZEN_COMPLAINT_DETAIL,
    PUBLIC_FEED_DETAIL
}

/**
 * Parses CivicFix complaint share links/tokens and enforces role-based destination routing
 * without ever bypassing department isolation for department administrators.
 */
object ShareLinkHelper {

    private val HTTP_SHARED_PATH_REGEX = Regex(
        """https?://[^\s]+?/api/issues/shared/([A-Za-z0-9._~-]+)""",
        RegexOption.IGNORE_CASE
    )
    private val CUSTOM_SCHEME_REGEX = Regex(
        """civicfix://(?:issues/)?shared/([A-Za-z0-9._~-]+)""",
        RegexOption.IGNORE_CASE
    )
    private val RELATIVE_SHARED_PATH_REGEX = Regex(
        """(?:^|[\s/])api/issues/shared/([A-Za-z0-9._~-]+)""",
        RegexOption.IGNORE_CASE
    )
    private val BARE_TOKEN_REGEX = Regex("^[A-Za-z0-9._~-]{6,128}$")

    fun extractShareToken(rawInput: String?): String? {
        val trimmed = rawInput?.trim()?.takeIf { it.isNotEmpty() } ?: return null

        HTTP_SHARED_PATH_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { token ->
            return sanitizeToken(token)
        }
        CUSTOM_SCHEME_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { token ->
            return sanitizeToken(token)
        }
        RELATIVE_SHARED_PATH_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { token ->
            return sanitizeToken(token)
        }

        if (!trimmed.contains(' ') && !trimmed.contains('\n') && !trimmed.contains('/')) {
            val cleaned = sanitizeToken(trimmed)
            if (cleaned != null && BARE_TOKEN_REGEX.matches(cleaned)) {
                return cleaned
            }
        }
        return null
    }

    private fun sanitizeToken(raw: String): String? {
        val stripped = raw
            .substringBefore('?')
            .substringBefore('#')
            .trim()
            .trimEnd('.', ',', ';', ')', ']')
        return stripped.takeIf { it.length >= 6 && BARE_TOKEN_REGEX.matches(it) }
    }

    fun resolveTargetDestination(user: User?, issue: Issue): SharedIssueDestination {
        if (user == null || !user.isActive || user.isLegacyAdmin) {
            return SharedIssueDestination.PUBLIC_FEED_DETAIL
        }
        if (user.isSuperAdmin) {
            return SharedIssueDestination.SUPER_ADMIN_DETAIL
        }
        if (user.isDepartmentAdmin) {
            val userDeptId = user.departmentId
            return if (userDeptId != null && issue.departmentId != null && issue.departmentId == userDeptId) {
                SharedIssueDestination.DEPARTMENT_ISSUE_DETAIL
            } else {
                SharedIssueDestination.PUBLIC_FEED_DETAIL
            }
        }
        if (user.isCitizen && issue.userId > 0 && issue.userId == user.id) {
            return SharedIssueDestination.CITIZEN_COMPLAINT_DETAIL
        }
        return SharedIssueDestination.PUBLIC_FEED_DETAIL
    }
}
