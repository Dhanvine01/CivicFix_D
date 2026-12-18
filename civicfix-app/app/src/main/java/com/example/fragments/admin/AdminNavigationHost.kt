package com.example.fragments.admin

import com.example.models.Issue
import com.example.viewmodels.GovernanceSection

/**
 * Navigation and chrome contract between Admin Fragments and AdminMainActivity.
 */
interface AdminNavigationHost {
    fun updateEscalatedBadge(count: Int)
    fun openAdminComplaintsTab(statusFilter: String? = null)
    fun openAdminEscalatedTab(showOverdueTab: Boolean = false)
    fun openGovernanceSection(section: GovernanceSection) {}
    fun openAdminComplaintDetail(issue: Issue)
    fun openAdminComplaintDetailById(issueId: Int, complaintRef: String? = null)
    fun openServerSettings()
    fun requestLogout()
}
