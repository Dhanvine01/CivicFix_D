const cron = require('node-cron');
const env = require('../config/env');
const { query, withTransaction } = require('../config/db');
const logger = require('../utils/logger');
const { createNotification } = require('./notificationService');
const slaService = require('./slaService');

let scheduledTask = null;
let isJobRunning = false;

/**
 * Scans for unresolved complaints exceeding their SLA or configured threshold
 * and evaluates SLA warnings/breaches using a single scheduler loop.
 */
const processOverdueComplaints = async () => {
  if (isJobRunning) {
    logger.warn('Escalation job is already running; skipping overlapping cycle.');
    return { skipped: true, escalatedCount: 0 };
  }

  isJobRunning = true;
  const thresholdHours = env.escalationThresholdHours;

  try {
    // 1. Evaluate policy-driven SLA warnings and breaches
    let slaSummary = {
      evaluated_count: 0,
      warnings_triggered_count: 0,
      breaches_triggered_count: 0,
    };
    try {
      slaSummary = await slaService.evaluateActiveIssueSlas();
    } catch (slaErr) {
      logger.error('Policy-based SLA evaluation encountered an error', {
        error: slaErr.message,
      });
    }

    // 2. Fallback threshold scan for any overdue complaints without a recent escalation_logs entry
    const overdueSelectSql = `
      SELECT
        i.id,
        i.complaint_reference,
        i.user_id,
        i.title,
        i.status,
        i.submitted_at,
        COALESCE(el.max_level, 0) AS current_max_level,
        el.last_escalated_at
      FROM issues i
      LEFT JOIN (
        SELECT
          issue_id,
          MAX(escalation_level) AS max_level,
          MAX(escalated_at) AS last_escalated_at
        FROM escalation_logs
        GROUP BY issue_id
      ) el ON el.issue_id = i.id
      WHERE i.status NOT IN ('Resolved', 'Closed', 'Rejected')
        AND i.submitted_at <= NOW() - ($1::int * INTERVAL '1 hour')
        AND (
          el.last_escalated_at IS NULL
          OR el.last_escalated_at <= NOW() - ($1::int * INTERVAL '1 hour')
        )
      ORDER BY i.submitted_at ASC
      LIMIT 100
    `;

    const { rows: overdueIssues } = await query(overdueSelectSql, [thresholdHours]);

    if (overdueIssues.length === 0) {
      return {
        skipped: false,
        escalatedCount: slaSummary.breaches_triggered_count || 0,
        slaSummary,
      };
    }

    const { rows: admins } = await query(
      `SELECT id FROM users WHERE role = 'super_admin' AND is_active = TRUE`
    );

    let escalatedCount = 0;

    for (const issue of overdueIssues) {
      const nextLevel = Number(issue.current_max_level) + 1;
      const hoursOpen = Math.floor(
        (Date.now() - new Date(issue.submitted_at).getTime()) / (1000 * 60 * 60)
      );
      const reason = `Complaint "${issue.complaint_reference}" remained in "${issue.status}" status for ${hoursOpen} hours (SLA threshold: ${thresholdHours} hours). Automatically escalated to Level ${nextLevel}.`;

      await withTransaction(async (client) => {
        await client.query(
          `INSERT INTO escalation_logs (issue_id, escalation_reason, escalation_level)
           VALUES ($1, $2, $3)`,
          [issue.id, reason, nextLevel]
        );

        await client.query(
          `UPDATE issues
           SET sla_status = 'breached',
               sla_breached_at = COALESCE(sla_breached_at, CURRENT_TIMESTAMP),
               updated_at = CURRENT_TIMESTAMP
           WHERE id = $1`,
          [issue.id]
        );

        await createNotification(
          {
            userId: issue.user_id,
            issueId: issue.id,
            title: `Complaint Escalated (Level ${nextLevel})`,
            message: `Your complaint ${issue.complaint_reference} ("${issue.title}") has exceeded the ${thresholdHours}-hour resolution window and has been escalated to Level ${nextLevel} review.`,
            type: 'escalation_alert',
          },
          client
        );

        for (const admin of admins) {
          await createNotification(
            {
              userId: admin.id,
              issueId: issue.id,
              title: `SLA Breach Alert: ${issue.complaint_reference}`,
              message: reason,
              type: 'escalation_alert',
            },
            client
          );
        }
      });

      escalatedCount += 1;
    }

    logger.info('Escalation check completed.', {
      escalatedCount,
      thresholdHours,
      slaSummary,
    });
    return {
      skipped: false,
      escalatedCount: escalatedCount + (slaSummary.breaches_triggered_count || 0),
      slaSummary,
    };
  } catch (err) {
    logger.error('Failed to process overdue complaints during escalation cycle.', {
      error: err.message,
    });
    return { skipped: false, escalatedCount: 0, error: err.message };
  } finally {
    isJobRunning = false;
  }
};

/**
 * Starts the cron scheduler if ESCALATION_CRON_ENABLED=true.
 */
const startEscalationScheduler = () => {
  if (!env.escalationCronEnabled) {
    logger.info('Escalation scheduler is disabled via ESCALATION_CRON_ENABLED=false.');
    return null;
  }

  if (scheduledTask) {
    return scheduledTask;
  }

  const scheduleExpr = env.escalationCronSchedule;
  if (!cron.validate(scheduleExpr)) {
    logger.error('Invalid ESCALATION_CRON_SCHEDULE expression; scheduler not started.', {
      scheduleExpr,
    });
    return null;
  }

  scheduledTask = cron.schedule(scheduleExpr, async () => {
    logger.debug('Triggering scheduled SLA escalation check...');
    await processOverdueComplaints();
  });

  logger.info('SLA Escalation scheduler started.', {
    schedule: scheduleExpr,
    thresholdHours: env.escalationThresholdHours,
  });

  return scheduledTask;
};

const stopEscalationScheduler = () => {
  if (scheduledTask) {
    scheduledTask.stop();
    scheduledTask = null;
    logger.info('SLA Escalation scheduler stopped.');
  }
};

module.exports = {
  processOverdueComplaints,
  startEscalationScheduler,
  stopEscalationScheduler,
};
