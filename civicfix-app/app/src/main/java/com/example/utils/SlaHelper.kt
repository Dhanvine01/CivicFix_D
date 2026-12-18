package com.example.utils

import com.example.models.DepartmentAdminAccount
import java.util.Locale

/**
 * Feature 15 (SLA Management) & Feature 16 (Workload Visibility) pure helpers.
 * Computes SLA status strictly from real backend fields (hoursElapsed, hoursOverdue, slaHours, status)
 * without fabricating deadlines or server state.
 */
enum class SlaHealth {
    COMPLETED,
    ON_TRACK,
    APPROACHING_DEADLINE,
    OVERDUE,
    UNKNOWN
}

data class SlaAssessment(
    val health: SlaHealth,
    val label: String,
    val targetHours: Int,
    val elapsedHours: Double?,
    val remainingHours: Double?,
    val overdueHours: Double?
)

object SlaHelper {

    const val DEFAULT_SLA_HOURS = 72

    fun evaluate(
        status: String?,
        submittedAtIso: String?,
        hoursElapsedFromServer: Double? = null,
        hoursOverdueFromServer: Double? = null,
        slaTargetHours: Int = DEFAULT_SLA_HOURS,
        nowEpochMs: Long = System.currentTimeMillis(),
        slaStatusFromServer: String? = null,
        resolutionDueAtIso: String? = null
    ): SlaAssessment {
        val safeTarget = slaTargetHours.coerceAtLeast(1)
        val normStatus = status?.trim()?.lowercase(Locale.US).orEmpty()
        val normSlaStatus = slaStatusFromServer?.trim()?.lowercase(Locale.US).orEmpty()

        if (normStatus == "resolved" || normStatus == "closed" || normStatus == "rejected" || normSlaStatus == "met") {
            val closedLabel = if (normSlaStatus == "met") "SLA Met (${safeTarget}h target)" else "SLA Closed ($status)"
            return SlaAssessment(
                health = SlaHealth.COMPLETED,
                label = closedLabel,
                targetHours = safeTarget,
                elapsedHours = hoursElapsedFromServer,
                remainingHours = null,
                overdueHours = null
            )
        }

        val elapsed = hoursElapsedFromServer ?: computeElapsedHours(submittedAtIso, nowEpochMs)
        val explicitOverdue = hoursOverdueFromServer?.takeIf { it > 0.0 }

        // If backend provides resolution_due_at, compute remaining/overdue relative to that exact SLA policy deadline
        val dueMs = EvidenceTimelineBuilder.parseEpochMs(resolutionDueAtIso)
        if (dueMs > 0L) {
            val remainingFromDue = (dueMs - nowEpochMs) / 3_600_000.0
            if (remainingFromDue <= 0.0 || normSlaStatus == "breached" || normSlaStatus == "escalated") {
                val overdue = explicitOverdue ?: (-remainingFromDue).coerceAtLeast(0.0)
                val prefix = if (normSlaStatus == "escalated") "SLA Escalated" else "SLA Breached"
                return SlaAssessment(
                    health = SlaHealth.OVERDUE,
                    label = String.format(Locale.US, "%s (+%.1fh / %dh policy)", prefix, overdue, safeTarget),
                    targetHours = safeTarget,
                    elapsedHours = elapsed,
                    remainingHours = 0.0,
                    overdueHours = overdue
                )
            }
            if (normSlaStatus == "at_risk" || remainingFromDue <= minOf(12.0, safeTarget * 0.25)) {
                return SlaAssessment(
                    health = SlaHealth.APPROACHING_DEADLINE,
                    label = String.format(Locale.US, "SLA At Risk: %.1fh left (%dh policy)", remainingFromDue, safeTarget),
                    targetHours = safeTarget,
                    elapsedHours = elapsed,
                    remainingHours = remainingFromDue,
                    overdueHours = null
                )
            }
            return SlaAssessment(
                health = SlaHealth.ON_TRACK,
                label = String.format(Locale.US, "SLA On Track: %.1fh left (%dh policy)", remainingFromDue, safeTarget),
                targetHours = safeTarget,
                elapsedHours = elapsed,
                remainingHours = remainingFromDue,
                overdueHours = null
            )
        }

        if (explicitOverdue != null || normSlaStatus == "breached" || normSlaStatus == "escalated") {
            val overdue = explicitOverdue ?: elapsed?.let { (it - safeTarget).coerceAtLeast(0.0) } ?: 0.0
            val label = if (overdue > 0.0) {
                String.format(Locale.US, "SLA Overdue (+%.1fh / %dh target)", overdue, safeTarget)
            } else {
                "SLA ${normSlaStatus.replaceFirstChar { it.uppercase() }} (${safeTarget}h target)"
            }
            return SlaAssessment(
                health = SlaHealth.OVERDUE,
                label = label,
                targetHours = safeTarget,
                elapsedHours = elapsed,
                remainingHours = 0.0,
                overdueHours = overdue
            )
        }

        if (normSlaStatus == "at_risk") {
            val remaining = elapsed?.let { (safeTarget - it).coerceAtLeast(0.0) }
            return SlaAssessment(
                health = SlaHealth.APPROACHING_DEADLINE,
                label = if (remaining != null) {
                    String.format(Locale.US, "SLA At Risk: %.1fh left (%dh target)", remaining, safeTarget)
                } else {
                    "SLA At Risk (${safeTarget}h target)"
                },
                targetHours = safeTarget,
                elapsedHours = elapsed,
                remainingHours = remaining,
                overdueHours = null
            )
        }

        if (elapsed == null || elapsed < 0.0) {
            return SlaAssessment(
                health = if (normSlaStatus == "on_track") SlaHealth.ON_TRACK else SlaHealth.UNKNOWN,
                label = if (normSlaStatus == "on_track") "SLA On Track (${safeTarget}h target)" else "SLA Target: ${safeTarget}h",
                targetHours = safeTarget,
                elapsedHours = null,
                remainingHours = null,
                overdueHours = null
            )
        }

        val remaining = safeTarget - elapsed
        return when {
            remaining <= 0.0 -> {
                val overdue = -remaining
                SlaAssessment(
                    health = SlaHealth.OVERDUE,
                    label = String.format(Locale.US, "SLA Overdue (+%.1fh / %dh target)", overdue, safeTarget),
                    targetHours = safeTarget,
                    elapsedHours = elapsed,
                    remainingHours = 0.0,
                    overdueHours = overdue
                )
            }
            remaining <= minOf(12.0, safeTarget * 0.25) -> {
                SlaAssessment(
                    health = SlaHealth.APPROACHING_DEADLINE,
                    label = String.format(Locale.US, "SLA Approaching: %.1fh left (%dh target)", remaining, safeTarget),
                    targetHours = safeTarget,
                    elapsedHours = elapsed,
                    remainingHours = remaining,
                    overdueHours = null
                )
            }
            else -> {
                SlaAssessment(
                    health = SlaHealth.ON_TRACK,
                    label = String.format(Locale.US, "SLA On Track: %.1fh left (%dh target)", remaining, safeTarget),
                    targetHours = safeTarget,
                    elapsedHours = elapsed,
                    remainingHours = remaining,
                    overdueHours = null
                )
            }
        }
    }

    private fun computeElapsedHours(submittedAtIso: String?, nowEpochMs: Long): Double? {
        val submittedMs = EvidenceTimelineBuilder.parseEpochMs(submittedAtIso)
        if (submittedMs <= 0L) return null
        val diffMs = nowEpochMs - submittedMs
        if (diffMs < 0L) return 0.0
        return diffMs / 3_600_000.0
    }

    /**
     * Sorts active Department Admins ascending by live active workload (`effectiveWorkload`)
     * so Super Admins immediately see the least-loaded administrator in a department.
     */
    fun sortAdminsByLowestWorkload(admins: List<DepartmentAdminAccount>): List<DepartmentAdminAccount> {
        return admins.sortedWith(
            compareBy<DepartmentAdminAccount> { it.effectiveWorkload }
                .thenBy { it.name.lowercase(Locale.US) }
        )
    }
}
