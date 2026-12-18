package com.example.fragments.citizen

import com.example.models.Issue

/**
 * Navigation and chrome contract between Citizen Fragments and CitizenMainActivity.
 */
interface CitizenNavigationHost {
    fun updateUnreadBadge(count: Int)
    fun openMyComplaintsTab(statusFilter: String? = null)
    fun openNotificationsTab()
    fun openReportIssue()
    fun openComplaintDetail(issue: Issue)
    fun openComplaintDetailById(issueId: Int, complaintRef: String? = null)
    fun openServerSettings()
    fun requestLogout()
}
