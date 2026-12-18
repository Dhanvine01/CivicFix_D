const express = require('express');
const router = express.Router();

const healthRoutes = require('./healthRoutes');
const authRoutes = require('./authRoutes');
const issueRoutes = require('./issueRoutes');
const feedRoutes = require('./feedRoutes');
const mapRoutes = require('./mapRoutes');
const civicLensRoutes = require('./civicLensRoutes');
const aiRoutes = require('./aiRoutes');
const adminRoutes = require('./adminRoutes');
const superAdminRoutes = require('./superAdminRoutes');
const departmentAdminRoutes = require('./departmentAdminRoutes');
const departmentRoutes = require('./departmentRoutes');
const categoryRoutes = require('./categoryRoutes');
const notificationRoutes = require('./notificationRoutes');
const feedbackRoutes = require('./feedbackRoutes');
const analyticsRoutes = require('./analyticsRoutes');
const localityRoutes = require('./localityRoutes');
const accessibilityRoutes = require('./accessibilityRoutes');
const jurisdictionRoutes = require('./jurisdictionRoutes');
const workflowAndTrustRoutes = require('./workflowAndTrustRoutes');
const v4EnhancementsRoutes = require('./v4EnhancementsRoutes');

// Health check
router.use('/health', healthRoutes);

// Core V1 & V2 Routes
router.use('/auth', authRoutes);
router.use('/issues', issueRoutes);
router.use('/feed', feedRoutes);
router.use('/map', mapRoutes);
router.use('/civic-lens', civicLensRoutes);
router.use('/ai', aiRoutes);

// Three-Level RBAC Admin Routes
router.use('/super-admin', superAdminRoutes);
router.use('/department-admin', departmentAdminRoutes);
router.use('/admin', adminRoutes); // Backward-compatible role-aware admin routes

// Reference, Feedback, Notifications & Analytics Routes
router.use('/departments', departmentRoutes);
router.use('/categories', categoryRoutes);
router.use('/notifications', notificationRoutes);
router.use('/feedback', feedbackRoutes);
router.use('/analytics', analyticsRoutes);
router.use('/localities', localityRoutes);

// Phases 2-5 Feature Routes (Multilingual, Voice, Offline Sync, Jurisdictions, Wards, SLA, Workload, Predictions, Subscriptions, Transparency, Guidance, Fraud, Contributions)
router.use('/', accessibilityRoutes);
router.use('/', jurisdictionRoutes);
router.use('/', workflowAndTrustRoutes);
router.use('/', v4EnhancementsRoutes);

module.exports = router;
