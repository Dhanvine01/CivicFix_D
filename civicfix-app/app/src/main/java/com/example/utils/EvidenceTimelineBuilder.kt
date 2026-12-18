package com.example.utils

import com.example.models.AdminIssueDetail
import com.example.models.BackendTimelineEvent
import com.example.models.EscalationLog
import com.example.models.Issue
import com.example.models.IssueAssignmentItem
import com.example.models.ResolutionEvidenceItem
import com.example.models.StatusHistoryItem
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Feature 22: Chronological Evidence & Audit Timeline Builder.
 * Merges complaint creation, status transitions, department assignments, escalations,
 * and resolution evidence items into one chronological event stream using real backend data.
 */
enum class TimelineEventType {
    CREATED,
    STATUS_CHANGE,
    ASSIGNMENT,
    ESCALATION,
    RESOLUTION_EVIDENCE
}

data class UnifiedTimelineEvent(
    val id: String,
    val type: TimelineEventType,
    val title: String,
    val subtitle: String,
    val actorLabel: String?,
    val notes: String?,
    val timestampRaw: String,
    val sortEpochMs: Long,
    val evidenceImageUrl: String? = null
)

object EvidenceTimelineBuilder {

    fun buildForCitizenIssue(
        issue: Issue,
        history: List<StatusHistoryItem>,
        evidence: List<ResolutionEvidenceItem>,
        evidenceUrlProvider: (issueId: Int, evidenceId: Int) -> String = { iId, eId ->
            MediaUrlHelper.evidenceImageUrl(iId, eId)
        }
    ): List<UnifiedTimelineEvent> {
        val events = mutableListOf<UnifiedTimelineEvent>()

        // 1. Creation event (if not already represented as initial Pending history entry)
        val hasInitialPending = history.any {
            it.previousStatus.isNullOrBlank() && it.newStatus.equals("Pending", ignoreCase = true)
        }
        if (!hasInitialPending && issue.submittedAt.isNotBlank()) {
            events += UnifiedTimelineEvent(
                id = "created_${issue.id}",
                type = TimelineEventType.CREATED,
                title = "Complaint Registered (${issue.complaintReference})",
                subtitle = "Initial Status: Pending",
                actorLabel = issue.citizen?.name?.takeIf { it.isNotBlank() }?.let { "Citizen: $it" } ?: "Citizen Report",
                notes = issue.locality?.takeIf { it.isNotBlank() }?.let { "Locality: $it" },
                timestampRaw = issue.submittedAt,
                sortEpochMs = parseEpochMs(issue.submittedAt)
            )
        }

        // 2. Status history transitions
        history.forEach { item ->
            val transitionTitle = if (item.previousStatus.isNullOrBlank()) {
                "Status Set to ${item.newStatus}"
            } else {
                "${item.previousStatus} → ${item.newStatus}"
            }
            val actor = buildActorLabel(item.updatedByName, item.updatedByRole)
            events += UnifiedTimelineEvent(
                id = "status_${item.id}",
                type = TimelineEventType.STATUS_CHANGE,
                title = transitionTitle,
                subtitle = "Workflow Transition",
                actorLabel = actor,
                notes = item.remarks?.takeIf { it.isNotBlank() },
                timestampRaw = item.createdAt,
                sortEpochMs = parseEpochMs(item.createdAt)
            )
        }

        // 3. Resolution evidence uploads
        evidence.forEach { ev ->
            val ts = ev.createdAt.orEmpty()
            val statusLabel = (ev.verificationStatus ?: "pending").replaceFirstChar { it.uppercase() }
            events += UnifiedTimelineEvent(
                id = "evidence_${ev.id}",
                type = TimelineEventType.RESOLUTION_EVIDENCE,
                title = "Resolution Evidence Uploaded ($statusLabel)",
                subtitle = "After-Work Photo Proof",
                actorLabel = ev.uploadedByName?.takeIf { it.isNotBlank() }?.let { "Uploaded by $it" },
                notes = ev.notes?.takeIf { it.isNotBlank() },
                timestampRaw = ts,
                sortEpochMs = parseEpochMs(ts),
                evidenceImageUrl = evidenceUrlProvider(issue.id, ev.id)
            )
        }

        return sortChronologically(events)
    }

    fun buildForAdminIssue(
        detail: AdminIssueDetail,
        evidenceUrlProvider: (issueId: Int, evidenceId: Int) -> String = { iId, eId ->
            MediaUrlHelper.evidenceImageUrl(iId, eId)
        }
    ): List<UnifiedTimelineEvent> {
        val events = mutableListOf<UnifiedTimelineEvent>()

        val hasInitialPending = detail.statusHistory.any {
            it.previousStatus.isNullOrBlank() && it.newStatus.equals("Pending", ignoreCase = true)
        }
        if (!hasInitialPending && detail.submittedAt.isNotBlank()) {
            events += UnifiedTimelineEvent(
                id = "created_${detail.id}",
                type = TimelineEventType.CREATED,
                title = "Complaint Registered (${detail.complaintReference})",
                subtitle = "Citizen Submission",
                actorLabel = detail.citizen?.name?.takeIf { it.isNotBlank() }?.let { "Citizen: $it" },
                notes = detail.locality?.takeIf { it.isNotBlank() }?.let { "Locality: $it" },
                timestampRaw = detail.submittedAt,
                sortEpochMs = parseEpochMs(detail.submittedAt)
            )
        }

        detail.statusHistory.forEach { item ->
            val transitionTitle = if (item.previousStatus.isNullOrBlank()) {
                "Status Set to ${item.newStatus}"
            } else {
                "${item.previousStatus} → ${item.newStatus}"
            }
            events += UnifiedTimelineEvent(
                id = "status_${item.id}",
                type = TimelineEventType.STATUS_CHANGE,
                title = transitionTitle,
                subtitle = "Workflow Transition",
                actorLabel = buildActorLabel(item.updatedByName, item.updatedByRole),
                notes = item.remarks?.takeIf { it.isNotBlank() },
                timestampRaw = item.createdAt,
                sortEpochMs = parseEpochMs(item.createdAt)
            )
        }

        detail.assignments.forEach { a: IssueAssignmentItem ->
            val ts = a.assignedAt ?: a.createdAt.orEmpty()
            val dept = a.departmentName ?: "Department #${a.departmentId ?: "-"}"
            val officer = a.assignedAdminName ?: a.assignedToName
            val activeTag = if (a.isActive) " [ACTIVE]" else ""
            events += UnifiedTimelineEvent(
                id = "assignment_${a.id}",
                type = TimelineEventType.ASSIGNMENT,
                title = "Assigned to $dept$activeTag",
                subtitle = officer?.let { "Officer: $it" } ?: "Department Routing",
                actorLabel = a.assignedByName?.takeIf { it.isNotBlank() }?.let { "Routed by $it" },
                notes = listOfNotNull(
                    a.reason?.takeIf { it.isNotBlank() }?.let { "Reason: $it" },
                    a.remarks?.takeIf { it.isNotBlank() }
                ).joinToString(" • ").takeIf { it.isNotBlank() },
                timestampRaw = ts,
                sortEpochMs = parseEpochMs(ts)
            )
        }

        detail.escalationLogs.forEach { esc: EscalationLog ->
            val ts = esc.escalatedAt
            events += UnifiedTimelineEvent(
                id = "escalation_${esc.id}",
                type = TimelineEventType.ESCALATION,
                title = "Escalation Level ${esc.escalationLevel}",
                subtitle = "SLA / Dispute Escalation",
                actorLabel = null,
                notes = esc.escalationReason.takeIf { it.isNotBlank() },
                timestampRaw = ts,
                sortEpochMs = parseEpochMs(ts)
            )
        }

        detail.resolutionEvidence.forEach { ev ->
            val ts = ev.effectiveCreatedAt.orEmpty()
            val statusLabel = (ev.verificationStatus ?: "pending").replaceFirstChar { it.uppercase() }
            events += UnifiedTimelineEvent(
                id = "evidence_${ev.id}",
                type = TimelineEventType.RESOLUTION_EVIDENCE,
                title = "Resolution Evidence Uploaded ($statusLabel)",
                subtitle = "After-Work Photo Proof",
                actorLabel = ev.uploadedByName?.takeIf { it.isNotBlank() }?.let { "Uploaded by $it" },
                notes = ev.notes?.takeIf { it.isNotBlank() },
                timestampRaw = ts,
                sortEpochMs = parseEpochMs(ts),
                evidenceImageUrl = evidenceUrlProvider(detail.id, ev.id)
            )
        }

        return sortChronologically(events)
    }

    /**
     * Maps backend GET /api/issues/:id/timeline events directly into UnifiedTimelineEvent records.
     */
    fun fromBackendTimeline(
        issueId: Int,
        backendEvents: List<BackendTimelineEvent>,
        evidenceUrlProvider: (issueId: Int, evidenceId: Int) -> String = { iId, eId ->
            MediaUrlHelper.evidenceImageUrl(iId, eId)
        }
    ): List<UnifiedTimelineEvent> {
        val mapped = backendEvents.mapIndexed { idx, ev ->
            val rawType = ev.effectiveType
            val mappedType = when {
                rawType.contains("creat") || rawType.contains("submit") -> TimelineEventType.CREATED
                rawType.contains("assign") || rawType.contains("reassign") -> TimelineEventType.ASSIGNMENT
                rawType.contains("escalat") || rawType.contains("breach") || rawType.contains("sla") -> TimelineEventType.ESCALATION
                rawType.contains("evidence") || rawType.contains("photo") -> TimelineEventType.RESOLUTION_EVIDENCE
                else -> TimelineEventType.STATUS_CHANGE
            }
            val resolvedEvidenceUrl = ev.imageUrl?.takeIf { it.isNotBlank() }?.let { MediaUrlHelper.resolveAbsoluteUrl(it) }
                ?: ev.evidenceId?.takeIf { it > 0 }?.let { evidenceUrlProvider(issueId, it) }
            val subtitle = ev.subtitle?.takeIf { it.isNotBlank() }
                ?: rawType.replace('_', ' ').replaceFirstChar { it.uppercase() }
            val notes = listOfNotNull(
                ev.description?.takeIf { it.isNotBlank() },
                ev.details?.takeIf { it.isNotBlank() },
                ev.notes?.takeIf { it.isNotBlank() }
            ).distinct().joinToString(" • ").takeIf { it.isNotBlank() }
            val ts = ev.effectiveTimestamp
            UnifiedTimelineEvent(
                id = ev.id ?: ev.eventId ?: "timeline_${issueId}_$idx",
                type = mappedType,
                title = ev.effectiveTitle,
                subtitle = subtitle,
                actorLabel = buildActorLabel(ev.actorName, ev.actorRole),
                notes = notes,
                timestampRaw = ts,
                sortEpochMs = parseEpochMs(ts),
                evidenceImageUrl = resolvedEvidenceUrl
            )
        }
        return sortChronologically(mapped)
    }

    private fun sortChronologically(events: List<UnifiedTimelineEvent>): List<UnifiedTimelineEvent> {
        return events.sortedWith(
            compareBy<UnifiedTimelineEvent> { it.sortEpochMs }
                .thenBy { typeOrder(it.type) }
                .thenBy { it.id }
        )
    }

    private fun typeOrder(type: TimelineEventType): Int = when (type) {
        TimelineEventType.CREATED -> 0
        TimelineEventType.STATUS_CHANGE -> 1
        TimelineEventType.ASSIGNMENT -> 2
        TimelineEventType.RESOLUTION_EVIDENCE -> 3
        TimelineEventType.ESCALATION -> 4
    }

    private fun buildActorLabel(name: String?, role: String?): String? {
        val cleanName = name?.trim()?.takeIf { it.isNotEmpty() }
        val cleanRole = role?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            cleanName != null && cleanRole != null -> "By $cleanName ($cleanRole)"
            cleanName != null -> "By $cleanName"
            cleanRole != null -> "By $cleanRole"
            else -> null
        }
    }

    fun parseEpochMs(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        val trimmed = raw.trim()
        val formats = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd HH:mm:ss"
        )
        for (pattern in formats) {
            try {
                val sdf = SimpleDateFormat(pattern, Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val parsed = sdf.parse(trimmed)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
            }
        }
        return 0L
    }
}
