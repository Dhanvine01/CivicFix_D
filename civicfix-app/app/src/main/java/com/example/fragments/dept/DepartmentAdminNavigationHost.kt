package com.example.fragments.dept

import com.example.models.Issue

interface DepartmentAdminNavigationHost {
    fun openDepartmentIssuesTab(statusFilter: String? = null)
    fun openDepartmentIssueDetail(issue: Issue)
    fun openDepartmentIssueDetailById(issueId: Int, complaintRef: String? = null)
    fun openNotifications()
    fun openCivicMap()
    fun openServerSettings()
    fun requestLogout()
}
