package com.example.network

import com.example.models.AccountLifecycleRequest
import com.example.models.AccountabilityData
import com.example.models.AchievementRulesListData
import com.example.models.AchievementsMeData
import com.example.models.AdminDashboardData
import com.example.models.AdminDuplicateDecisionRequest
import com.example.models.AdminDuplicateReviewsListData
import com.example.models.AdminFraudAssessmentItem
import com.example.models.AdminFraudAssessmentsListData
import com.example.models.AdminFraudDecisionRequest
import com.example.models.AdminIssueDetail
import com.example.models.AiAnalysisResult
import com.example.models.AiConfirmRequest
import com.example.models.AiIssueSummaryData
import com.example.models.AiStatusData
import com.example.models.ApiResponse
import com.example.models.AssignIssueRequest
import com.example.models.AuditChainVerificationData
import com.example.models.AuditLogItem
import com.example.models.AuthData
import com.example.models.Category
import com.example.models.CivicLensRequest
import com.example.models.CivicLensReport
import com.example.models.CivicLensSurveyRequest
import com.example.models.CivicLensSurveyAck
import com.example.models.CitizenDuplicateDecisionRequest
import com.example.models.CitizenDuplicateDecisionResult
import com.example.models.CitizenFraudVerificationSummary
import com.example.models.CitizenFullProfileData
import com.example.models.CitizenIssuesSummaryData
import com.example.models.CitizenRecognitionItem
import com.example.models.CitizenRecognitionListData
import com.example.models.CitizenSelfTrustResponse
import com.example.models.CitizenTrustAppealRequest
import com.example.models.CreateRecognitionCategoryRequest
import com.example.models.ManualTrustActionRequest
import com.example.models.ManualTrustActionResult
import com.example.models.NominateCitizenRequest
import com.example.models.RecognitionCandidatesCompareData
import com.example.models.RecognitionCategoriesData
import com.example.models.RecognitionCategoryItem
import com.example.models.RecognitionDecisionRequest
import com.example.models.RecognitionsListData
import com.example.models.SuperAdminUsersDirectoryData
import com.example.models.CommunityImpactData
import com.example.models.ComplaintLinksSummaryData
import com.example.models.ConfirmResolutionRequest
import com.example.models.ContributionAdjustRequest
import com.example.models.ContributionLeaderboardData
import com.example.models.ContributionLedgerItem
import com.example.models.ContributionMeData
import com.example.models.ContributionRuleItem
import com.example.models.CreateCommentRequest
import com.example.models.CreateDepartmentAdminRequest
import com.example.models.CreateDepartmentRequest
import com.example.models.CreateFeedbackRequest
import com.example.models.CreateGuidanceRequest
import com.example.models.CreateInspectionRequest
import com.example.models.CreateJurisdictionRequest
import com.example.models.CreateModerationReportRequest
import com.example.models.CreateOfflineDraftRequest
import com.example.models.CreateSlaPolicyRequest
import com.example.models.CreateSubscriptionRequest
import com.example.models.CreateVerificationRequestBody
import com.example.models.CreateVoiceDraftRequest
import com.example.models.CreatedComplaintLink
import com.example.models.DashboardInsightsData
import com.example.models.DeletedCommentData
import com.example.models.DeletedIssueData
import com.example.models.DeletedOfflineDraftData
import com.example.models.DeletedSubscriptionData
import com.example.models.Department
import com.example.models.DepartmentAdminAccount
import com.example.models.DepartmentAnalyticsLeaderboardData
import com.example.models.DepartmentPerformanceRow
import com.example.models.DepartmentRatingSummary
import com.example.models.DescriptionActionData
import com.example.models.DescriptionActionRequest
import com.example.models.DisputeResolutionRequest
import com.example.models.DuplicateCheckData
import com.example.models.EnhancedLeaderboardData
import com.example.models.EscalateIssueRequest
import com.example.models.FeedComment
import com.example.models.FeedbackItem
import com.example.models.FieldInspectionItem
import com.example.models.ImproveDescriptionRequest
import com.example.models.ImproveDescriptionResponse
import com.example.models.InspectionsListData
import com.example.models.IssueMilestoneItem
import com.example.models.IssueMilestonesData
import com.example.models.LinkComplaintsRequest
import com.example.models.LocalityIntelligenceData
import com.example.models.PredictiveMaintenanceData
import com.example.models.RecordMilestoneRequest
import com.example.models.ResolveVerificationRequestBody
import com.example.models.TrustAssessmentData
import com.example.models.VerificationDecisionRequest
import com.example.models.VerificationDecisionResult
import com.example.models.VerificationQueueListData
import com.example.models.VerificationRequestItem
import com.example.models.VerificationRequestsListData
import com.example.models.VerificationScoreWeights
import com.example.models.FraudAppealRequest
import com.example.models.FraudFlagItem
import com.example.models.FraudReviewRequest
import com.example.models.GuidanceArticle
import com.example.models.HealthData
import com.example.models.HeatmapData
import com.example.models.HotspotAlertItem
import com.example.models.Issue
import com.example.models.IssueFeedbackData
import com.example.models.IssueTimelineData
import com.example.models.JurisdictionDetectData
import com.example.models.JurisdictionItem
import com.example.models.JurisdictionsListData
import com.example.models.LanguagesConfigData
import com.example.models.LocalityItem
import com.example.models.LocalityMemoryData
import com.example.models.LoginRequest
import com.example.models.MapPin
import com.example.models.ModerateCommentRequest
import com.example.models.ModerationReportItem
import com.example.models.NotificationItem
import com.example.models.OfflineServerDraftItem
import com.example.models.OfflineSyncResponseData
import com.example.models.PredictiveHotspotsData
import com.example.models.PriorityFactorsRequest
import com.example.models.ReadAllData
import com.example.models.ReassignIssueRequest
import com.example.models.RecurringClustersData
import com.example.models.RegisterRequest
import com.example.models.RejectIssueRequest
import com.example.models.ReopenIssueRequest
import com.example.models.ResolutionEvidenceItem
import com.example.models.ReviewModerationReportRequest
import com.example.models.SlaEvaluateResult
import com.example.models.SlaOverviewData
import com.example.models.SlaPolicyItem
import com.example.models.StartWorkRequest
import com.example.models.StatusHistoryItem
import com.example.models.SubscriptionItem
import com.example.models.SupportToggleData
import com.example.models.TranslatePreviewData
import com.example.models.TranslatePreviewRequest
import com.example.models.TransparencySummaryData
import com.example.models.UnreadCountData
import com.example.models.UpdateContributionRuleRequest
import com.example.models.UpdateDepartmentAdminRequest
import com.example.models.UpdateDepartmentRequest
import com.example.models.UpdateGuidanceRequest
import com.example.models.UpdateIssueJurisdictionRequest
import com.example.models.UpdateJurisdictionRequest
import com.example.models.UpdateProfileRequest
import com.example.models.UpdateSlaPolicyRequest
import com.example.models.UpdateStatusRequest
import com.example.models.UpdateVoiceDraftRequest
import com.example.models.User
import com.example.models.VerifyIssueRequest
import com.example.models.VoiceDraftItem
import com.example.models.WardDashboardData
import com.example.models.WorkloadSuggestionData
import okhttp3.MultipartBody
import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Streaming

/**
 * Complete Retrofit API contract verified against CivicFix Backend V2 & V2.1 (API_REFERENCE_V2.md).
 * Base URL ends with `/` (e.g., http://192.0.2.10:3000/).
 */
interface ApiService {

    // -------------------------------------------------------------------------
    // 1. Health & Categories (Public)
    // -------------------------------------------------------------------------

    @GET("api/health")
    suspend fun getHealth(): Response<ApiResponse<HealthData>>

    @GET("api/categories")
    suspend fun getCategories(
        @Query("lang") lang: String? = null
    ): Response<ApiResponse<List<Category>>>

    // -------------------------------------------------------------------------
    // 2. Authentication & Profile (/api/auth)
    // -------------------------------------------------------------------------

    @POST("api/auth/register")
    suspend fun register(@Body request: RegisterRequest): Response<ApiResponse<AuthData>>

    @POST("api/auth/login")
    suspend fun login(@Body request: LoginRequest): Response<ApiResponse<AuthData>>

    @GET("api/auth/me")
    suspend fun getMe(): Response<ApiResponse<User>>

    @GET("api/auth/profile")
    suspend fun getProfile(): Response<ApiResponse<User>>

    @PUT("api/auth/profile")
    suspend fun updateProfile(@Body request: UpdateProfileRequest): Response<ApiResponse<User>>

    // -------------------------------------------------------------------------
    // 3. AI Issue Detection (/api/ai) — Feature 1
    // -------------------------------------------------------------------------

    @GET("api/ai/status")
    suspend fun getAiStatus(): Response<ApiResponse<AiStatusData>>

    @Multipart
    @POST("api/ai/analyze-image")
    suspend fun analyzeIssueImage(
        @Part image: MultipartBody.Part
    ): Response<ApiResponse<AiAnalysisResult>>

    @GET("api/ai/analyses/my")
    suspend fun getMyAiAnalyses(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null
    ): Response<ApiResponse<List<AiAnalysisResult>>>

    @POST("api/ai/analyses/{id}/confirm")
    suspend fun confirmAiAnalysis(
        @Path("id") analysisId: Int,
        @Body request: AiConfirmRequest
    ): Response<ApiResponse<AiAnalysisResult>>

    // -------------------------------------------------------------------------
    // 4. Complaints, Duplicates, Support, Resolution Verification & Sharing (/api/issues)
    // -------------------------------------------------------------------------

    @GET("api/issues/shared/{shareToken}")
    suspend fun getSharedIssue(@Path("shareToken") shareToken: String): Response<ApiResponse<Issue>>

    @Multipart
    @POST("api/issues")
    suspend fun createIssue(
        @Part("category_id") categoryId: RequestBody,
        @Part("title") title: RequestBody,
        @Part("description") description: RequestBody,
        @Part("latitude") latitude: RequestBody,
        @Part("longitude") longitude: RequestBody,
        @Part("address") address: RequestBody,
        @Part image: MultipartBody.Part? = null,
        @Part("locality") locality: RequestBody? = null,
        @Part("is_public") isPublic: RequestBody? = null,
        @Part("is_anonymous") isAnonymous: RequestBody? = null,
        @Part("ai_analysis_id") aiAnalysisId: RequestBody? = null,
        @Part("original_language") originalLanguage: RequestBody? = null,
        @Part("voice_draft_id") voiceDraftId: RequestBody? = null,
        @Part("jurisdiction_id") jurisdictionId: RequestBody? = null,
        @Part("client_sync_id") clientSyncId: RequestBody? = null,
        @Part("captured_offline_at") capturedOfflineAt: RequestBody? = null
    ): Response<ApiResponse<Issue>>

    @GET("api/issues")
    suspend fun getRoleScopedIssues(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null,
        @Query("status") status: String? = null,
        @Query("priority_level") priorityLevel: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("department_id") departmentId: Int? = null,
        @Query("jurisdiction_id") jurisdictionId: Int? = null,
        @Query("locality") locality: String? = null,
        @Query("search") search: String? = null
    ): Response<ApiResponse<List<Issue>>>

    @GET("api/issues/my/summary")
    suspend fun getMyIssuesSummary(): Response<ApiResponse<CitizenIssuesSummaryData>>

    @GET("api/issues/my")
    suspend fun getMyIssues(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null,
        @Query("status") status: String? = null,
        @Query("priority_level") priorityLevel: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("locality") locality: String? = null,
        @Query("search") search: String? = null,
        @Query("sort_by") sortBy: String? = null,
        @Query("sort_order") sortOrder: String? = null
    ): Response<ApiResponse<List<Issue>>>

    @GET("api/issues/duplicates/check")
    suspend fun checkDuplicateIssues(
        @Query("latitude") latitude: Double,
        @Query("longitude") longitude: Double,
        @Query("category_id") categoryId: Int,
        @Query("title") title: String? = null,
        @Query("description") description: String? = null,
        @Query("locality") locality: String? = null,
        @Query("radius_meters") radiusMeters: Int? = null,
        @Query("window_days") windowDays: Int? = null
    ): Response<ApiResponse<DuplicateCheckData>>

    @GET("api/issues/{id}")
    suspend fun getIssueById(@Path("id") id: Int): Response<ApiResponse<Issue>>

    @GET("api/issues/{id}/history")
    suspend fun getIssueHistory(@Path("id") id: Int): Response<ApiResponse<List<StatusHistoryItem>>>

    @Multipart
    @PUT("api/issues/{id}")
    suspend fun updatePendingIssue(
        @Path("id") id: Int,
        @Part("category_id") categoryId: RequestBody? = null,
        @Part("title") title: RequestBody? = null,
        @Part("description") description: RequestBody? = null,
        @Part("latitude") latitude: RequestBody? = null,
        @Part("longitude") longitude: RequestBody? = null,
        @Part("address") address: RequestBody? = null,
        @Part image: MultipartBody.Part? = null
    ): Response<ApiResponse<Issue>>

    @PUT("api/issues/{id}")
    suspend fun reopenResolvedIssue(
        @Path("id") id: Int,
        @Body request: ReopenIssueRequest
    ): Response<ApiResponse<Issue>>

    @DELETE("api/issues/{id}")
    suspend fun deleteIssue(@Path("id") id: Int): Response<ApiResponse<DeletedIssueData>>

    @POST("api/issues/{id}/support")
    suspend fun supportIssue(@Path("id") id: Int): Response<ApiResponse<SupportToggleData>>

    @DELETE("api/issues/{id}/support")
    suspend fun unsupportIssue(@Path("id") id: Int): Response<ApiResponse<SupportToggleData>>

    @GET("api/issues/{id}/resolution-evidence")
    suspend fun getIssueEvidence(@Path("id") id: Int): Response<ApiResponse<List<ResolutionEvidenceItem>>>

    @POST("api/issues/{id}/confirm-resolution")
    suspend fun confirmResolution(
        @Path("id") id: Int,
        @Body request: ConfirmResolutionRequest = ConfirmResolutionRequest()
    ): Response<ApiResponse<Issue>>

    @POST("api/issues/{id}/dispute-resolution")
    suspend fun disputeResolution(
        @Path("id") id: Int,
        @Body request: DisputeResolutionRequest
    ): Response<ApiResponse<Issue>>

    @GET("api/issues/{id}/timeline")
    suspend fun getIssueTimeline(@Path("id") id: Int): Response<ApiResponse<IssueTimelineData>>

    @POST("api/issues/{id}/feedback")
    suspend fun submitIssueFeedback(
        @Path("id") id: Int,
        @Body request: CreateFeedbackRequest
    ): Response<ApiResponse<FeedbackItem>>

    @PATCH("api/issues/{id}/jurisdiction")
    suspend fun updateIssueJurisdiction(
        @Path("id") id: Int,
        @Body request: UpdateIssueJurisdictionRequest
    ): Response<ApiResponse<Issue>>

    // -------------------------------------------------------------------------
    // 5. CivicFeed (/api/feed) — Feature 3
    // -------------------------------------------------------------------------

    @GET("api/feed")
    suspend fun getCivicFeed(
        @Query("tab") tab: String = "latest",
        @Query("latitude") latitude: Double? = null,
        @Query("longitude") longitude: Double? = null,
        @Query("radius_km") radiusKm: Double? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("department_id") departmentId: Int? = null,
        @Query("jurisdiction_id") jurisdictionId: Int? = null,
        @Query("status") status: String? = null,
        @Query("locality") locality: String? = null,
        @Query("search") search: String? = null,
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null
    ): Response<ApiResponse<List<Issue>>>

    @GET("api/feed/issues/{id}")
    suspend fun getFeedIssueDetail(@Path("id") id: Int): Response<ApiResponse<Issue>>

    @POST("api/feed/issues/{id}/support")
    suspend fun supportFeedIssue(@Path("id") id: Int): Response<ApiResponse<SupportToggleData>>

    @DELETE("api/feed/issues/{id}/support")
    suspend fun unsupportFeedIssue(@Path("id") id: Int): Response<ApiResponse<SupportToggleData>>

    @GET("api/feed/issues/{id}/comments")
    suspend fun getFeedComments(
        @Path("id") id: Int,
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null
    ): Response<ApiResponse<List<FeedComment>>>

    @POST("api/feed/issues/{id}/comments")
    suspend fun createFeedComment(
        @Path("id") id: Int,
        @Body request: CreateCommentRequest
    ): Response<ApiResponse<FeedComment>>

    @DELETE("api/feed/comments/{commentId}")
    suspend fun deleteFeedComment(@Path("commentId") commentId: Int): Response<ApiResponse<DeletedCommentData>>

    @POST("api/feed/reports")
    suspend fun createModerationReport(
        @Body request: CreateModerationReportRequest
    ): Response<ApiResponse<ModerationReportItem>>

    // -------------------------------------------------------------------------
    // 6. Interactive Civic Map & Heatmap (/api/map) — Features 4 & 5
    // -------------------------------------------------------------------------

    @retrofit2.http.POST("api/civic-lens/analyze")
    suspend fun analyzeCivicLensArea(@retrofit2.http.Body request: CivicLensRequest): Response<ApiResponse<CivicLensReport>>
    @retrofit2.http.POST("api/civic-lens/satisfaction")
    suspend fun submitCivicLensSatisfaction(@retrofit2.http.Body request:CivicLensSurveyRequest):Response<ApiResponse<CivicLensSurveyAck>>

    @GET("api/map/issues")
    suspend fun getMapIssues(
        @Query("min_lat") minLat: Double? = null,
        @Query("max_lat") maxLat: Double? = null,
        @Query("min_lng") minLng: Double? = null,
        @Query("max_lng") maxLng: Double? = null,
        @Query("latitude") latitude: Double? = null,
        @Query("longitude") longitude: Double? = null,
        @Query("radius_km") radiusKm: Double? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("locality") locality: String? = null,
        @Query("jurisdiction_id") jurisdictionId: Int? = null,
        @Query("status") status: String? = null,
        @Query("priority_level") priorityLevel: String? = null,
        @Query("date_from") dateFrom: String? = null,
        @Query("date_to") dateTo: String? = null,
        @Query("limit") limit: Int? = 250
    ): Response<ApiResponse<List<MapPin>>>

    @GET("api/map/heatmap")
    suspend fun getMapHeatmap(
        @Query("date_from") dateFrom: String? = null,
        @Query("date_to") dateTo: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("locality") locality: String? = null,
        @Query("jurisdiction_id") jurisdictionId: Int? = null,
        @Query("status") status: String? = null,
        @Query("grid_precision") gridPrecision: Int? = 2
    ): Response<ApiResponse<HeatmapData>>

    // -------------------------------------------------------------------------
    // 7. Departments & Analytics (/api/departments, /api/analytics) — Features 7 & 10
    // -------------------------------------------------------------------------

    @GET("api/departments")
    suspend fun getDepartments(
        @Query("jurisdiction") jurisdiction: String? = null,
        @Query("include_inactive") includeInactive: Boolean? = null
    ): Response<ApiResponse<List<Department>>>

    @POST("api/departments")
    suspend fun createDepartment(@Body request: CreateDepartmentRequest): Response<ApiResponse<Department>>

    @PUT("api/departments/{id}")
    suspend fun updateDepartment(
        @Path("id") id: Int,
        @Body request: UpdateDepartmentRequest
    ): Response<ApiResponse<Department>>

    @GET("api/departments/{id}/analytics")
    suspend fun getDepartmentAnalyticsById(
        @Path("id") id: Int,
        @Query("date_from") dateFrom: String? = null,
        @Query("date_to") dateTo: String? = null
    ): Response<ApiResponse<DepartmentPerformanceRow>>

    @GET("api/analytics/departments")
    suspend fun getDepartmentsAnalytics(
        @Query("jurisdiction") jurisdiction: String? = null,
        @Query("date_from") dateFrom: String? = null,
        @Query("date_to") dateTo: String? = null
    ): Response<ApiResponse<DepartmentAnalyticsLeaderboardData>>

    @GET("api/analytics/accountability")
    suspend fun getPublicAccountability(): Response<ApiResponse<AccountabilityData>>

    // -------------------------------------------------------------------------
    // 8. CivicMemory (/api/localities) — Feature 9
    // -------------------------------------------------------------------------

    @GET("api/localities")
    suspend fun getLocalities(
        @Query("search") search: String? = null,
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null
    ): Response<ApiResponse<List<LocalityItem>>>

    @GET("api/localities/recurring")
    suspend fun getRecurringClusters(
        @Query("locality") locality: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("latitude") latitude: Double? = null,
        @Query("longitude") longitude: Double? = null,
        @Query("radius_km") radiusKm: Double? = null
    ): Response<ApiResponse<RecurringClustersData>>

    @GET("api/localities/{locality}/memory")
    suspend fun getLocalityMemory(
        @Path("locality") locality: String,
        @Query("months") months: Int? = 12
    ): Response<ApiResponse<LocalityMemoryData>>

    // -------------------------------------------------------------------------
    // 9. Citizen Feedback (/api/feedback) — Feature 10
    // -------------------------------------------------------------------------

    @POST("api/feedback")
    suspend fun submitFeedback(@Body request: CreateFeedbackRequest): Response<ApiResponse<FeedbackItem>>

    @GET("api/feedback/my")
    suspend fun getMyFeedback(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null
    ): Response<ApiResponse<List<FeedbackItem>>>

    @GET("api/feedback/departments")
    suspend fun getDepartmentFeedbackRatings(): Response<ApiResponse<List<DepartmentRatingSummary>>>

    @GET("api/feedback/issue/{issueId}")
    suspend fun getIssueFeedback(@Path("issueId") issueId: Int): Response<ApiResponse<IssueFeedbackData>>

    // -------------------------------------------------------------------------
    // 10. Role-Aware Compatibility Administration (/api/admin)
    // -------------------------------------------------------------------------

    @GET("api/admin/dashboard")
    suspend fun getAdminDashboard(): Response<ApiResponse<AdminDashboardData>>

    @GET("api/admin/issues")
    suspend fun getAdminIssues(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null,
        @Query("status") status: String? = null,
        @Query("priority_level") priorityLevel: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("department_id") departmentId: Int? = null,
        @Query("locality") locality: String? = null,
        @Query("search") search: String? = null,
        @Query("location") location: String? = null,
        @Query("assigned_department") assignedDepartment: String? = null,
        @Query("date_from") dateFrom: String? = null,
        @Query("date_to") dateTo: String? = null,
        @Query("sort_by") sortBy: String? = null,
        @Query("sort_order") sortOrder: String? = null
    ): Response<ApiResponse<List<Issue>>>

    @GET("api/admin/issues/overdue")
    suspend fun getOverdueIssues(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null,
        @Query("status") status: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("department_id") departmentId: Int? = null
    ): Response<ApiResponse<List<Issue>>>

    @GET("api/admin/issues/escalated")
    suspend fun getEscalatedIssues(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("department_id") departmentId: Int? = null
    ): Response<ApiResponse<List<Issue>>>

    @GET("api/admin/issues/{id}")
    suspend fun getAdminIssueDetail(@Path("id") id: Int): Response<ApiResponse<AdminIssueDetail>>

    @PUT("api/admin/issues/{id}/status")
    suspend fun updateAdminIssueStatus(
        @Path("id") id: Int,
        @Body request: UpdateStatusRequest
    ): Response<ApiResponse<Issue>>

    @Multipart
    @POST("api/admin/issues/{id}/evidence")
    suspend fun uploadResolutionEvidence(
        @Path("id") id: Int,
        @Part image: MultipartBody.Part,
        @Part("notes") notes: RequestBody? = null,
        @Part("mark_resolved") markResolved: RequestBody? = null,
        @Part("client_upload_id") clientUploadId: RequestBody? = null
    ): Response<ApiResponse<ResolutionEvidenceItem>>

    @PUT("api/admin/issues/{id}/priority-factors")
    suspend fun updatePriorityFactors(
        @Path("id") id: Int,
        @Body request: PriorityFactorsRequest
    ): Response<ApiResponse<Issue>>

    @PUT("api/admin/moderation/comments/{commentId}")
    suspend fun moderateComment(
        @Path("commentId") commentId: Int,
        @Body request: ModerateCommentRequest
    ): Response<ApiResponse<FeedComment>>

    @PUT("api/admin/moderation/reports/{reportId}")
    suspend fun reviewModerationReport(
        @Path("reportId") reportId: Int,
        @Body request: ReviewModerationReportRequest
    ): Response<ApiResponse<ModerationReportItem>>

    // -------------------------------------------------------------------------
    // 11. Super Administrator Dedicated API (/api/super-admin) — V2.1 RBAC
    // -------------------------------------------------------------------------

    @GET("api/super-admin/dashboard")
    suspend fun getSuperAdminDashboard(): Response<ApiResponse<AdminDashboardData>>

    @GET("api/super-admin/issues/unassigned")
    suspend fun getSuperAdminUnassignedIssues(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null,
        @Query("status") status: String? = null,
        @Query("priority_level") priorityLevel: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("search") search: String? = null
    ): Response<ApiResponse<List<Issue>>>

    @GET("api/super-admin/issues")
    suspend fun getSuperAdminIssues(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null,
        @Query("status") status: String? = null,
        @Query("priority_level") priorityLevel: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("department_id") departmentId: Int? = null,
        @Query("locality") locality: String? = null,
        @Query("search") search: String? = null,
        @Query("sort_by") sortBy: String? = null,
        @Query("sort_order") sortOrder: String? = null
    ): Response<ApiResponse<List<Issue>>>

    @GET("api/super-admin/issues/{id}")
    suspend fun getSuperAdminIssueDetail(@Path("id") id: Int): Response<ApiResponse<AdminIssueDetail>>

    @POST("api/super-admin/issues/{id}/verify")
    suspend fun verifyIssue(
        @Path("id") id: Int,
        @Body request: VerifyIssueRequest = VerifyIssueRequest()
    ): Response<ApiResponse<Issue>>

    @POST("api/super-admin/issues/{id}/assign")
    suspend fun assignIssue(
        @Path("id") id: Int,
        @Body request: AssignIssueRequest
    ): Response<ApiResponse<Issue>>

    @POST("api/super-admin/issues/{id}/reassign")
    suspend fun reassignIssue(
        @Path("id") id: Int,
        @Body request: ReassignIssueRequest
    ): Response<ApiResponse<Issue>>

    @POST("api/super-admin/issues/{id}/reject")
    suspend fun rejectIssue(
        @Path("id") id: Int,
        @Body request: RejectIssueRequest
    ): Response<ApiResponse<Issue>>

    @GET("api/super-admin/escalations")
    suspend fun getSuperAdminEscalations(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("department_id") departmentId: Int? = null
    ): Response<ApiResponse<List<Issue>>>

    @GET("api/super-admin/overdue")
    suspend fun getSuperAdminOverdue(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null,
        @Query("status") status: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("department_id") departmentId: Int? = null
    ): Response<ApiResponse<List<Issue>>>

    @GET("api/super-admin/department-admins")
    suspend fun getSuperAdminDepartmentAdmins(
        @Query("department_id") departmentId: Int? = null,
        @Query("is_active") isActive: Boolean? = null,
        @Query("search") search: String? = null,
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null
    ): Response<ApiResponse<List<DepartmentAdminAccount>>>

    @POST("api/super-admin/department-admins")
    suspend fun createDepartmentAdmin(
        @Body request: CreateDepartmentAdminRequest
    ): Response<ApiResponse<DepartmentAdminAccount>>

    @GET("api/super-admin/department-admins/{id}")
    suspend fun getDepartmentAdminById(@Path("id") id: Int): Response<ApiResponse<DepartmentAdminAccount>>

    @PATCH("api/super-admin/department-admins/{id}")
    suspend fun updateDepartmentAdmin(
        @Path("id") id: Int,
        @Body request: UpdateDepartmentAdminRequest
    ): Response<ApiResponse<DepartmentAdminAccount>>

    @PATCH("api/super-admin/department-admins/{id}/activate")
    suspend fun activateDepartmentAdmin(
        @Path("id") id: Int,
        @Body request: AccountLifecycleRequest = AccountLifecycleRequest()
    ): Response<ApiResponse<DepartmentAdminAccount>>

    @PATCH("api/super-admin/department-admins/{id}/deactivate")
    suspend fun deactivateDepartmentAdmin(
        @Path("id") id: Int,
        @Body request: AccountLifecycleRequest = AccountLifecycleRequest()
    ): Response<ApiResponse<DepartmentAdminAccount>>

    @GET("api/super-admin/departments")
    suspend fun getSuperAdminDepartments(
        @Query("include_inactive") includeInactive: Boolean? = true,
        @Query("jurisdiction") jurisdiction: String? = null
    ): Response<ApiResponse<List<Department>>>

    @POST("api/super-admin/departments")
    suspend fun createSuperAdminDepartment(
        @Body request: CreateDepartmentRequest
    ): Response<ApiResponse<Department>>

    @PATCH("api/super-admin/departments/{id}")
    suspend fun updateSuperAdminDepartment(
        @Path("id") id: Int,
        @Body request: UpdateDepartmentRequest
    ): Response<ApiResponse<Department>>

    @GET("api/super-admin/analytics/departments")
    suspend fun getSuperAdminDepartmentAnalytics(
        @Query("jurisdiction") jurisdiction: String? = null,
        @Query("date_from") dateFrom: String? = null,
        @Query("date_to") dateTo: String? = null
    ): Response<ApiResponse<DepartmentAnalyticsLeaderboardData>>

    @GET("api/super-admin/moderation/reports")
    suspend fun getSuperAdminModerationReports(
        @Query("status") status: String? = null,
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null
    ): Response<ApiResponse<List<ModerationReportItem>>>

    @GET("api/super-admin/audit-logs")
    suspend fun getSuperAdminAuditLogs(
        @Query("action") action: String? = null,
        @Query("target_type") targetType: String? = null,
        @Query("target_id") targetId: Int? = null,
        @Query("department_id") departmentId: Int? = null,
        @Query("actor_user_id") actorUserId: Int? = null,
        @Query("date_from") dateFrom: String? = null,
        @Query("date_to") dateTo: String? = null,
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null
    ): Response<ApiResponse<List<AuditLogItem>>>

    @GET("api/super-admin/audit-logs/verify")
    suspend fun verifySuperAdminAuditChain(): Response<ApiResponse<AuditChainVerificationData>>

    // Super Admin Citizen Directory, Manual Trust & Recognition Management
    @GET("api/super-admin/users")
    suspend fun getSuperAdminUsersDirectory(
        @Query("role") role: String? = null,
        @Query("citizen_only") citizenOnly: Boolean? = null,
        @Query("search") search: String? = null,
        @Query("locality") locality: String? = null,
        @Query("trust_status") trustStatus: String? = null,
        @Query("sort_by") sortBy: String? = "verified_impact",
        @Query("sort_order") sortOrder: String? = "desc",
        @Query("page") page: Int? = 1,
        @Query("limit") limit: Int? = 20
    ): Response<ApiResponse<SuperAdminUsersDirectoryData>>

    @GET("api/super-admin/users/{id}")
    suspend fun getSuperAdminCitizenProfile(@Path("id") userId: Int): Response<ApiResponse<CitizenFullProfileData>>

    @POST("api/super-admin/users/{id}/trust")
    suspend fun updateCitizenManualTrustStatus(
        @Path("id") userId: Int,
        @Body request: ManualTrustActionRequest
    ): Response<ApiResponse<ManualTrustActionResult>>

    @GET("api/super-admin/recognition-categories")
    suspend fun getRecognitionCategories(
        @Query("active_only") activeOnly: Boolean? = null
    ): Response<ApiResponse<RecognitionCategoriesData>>

    @POST("api/super-admin/recognition-categories")
    suspend fun createRecognitionCategory(
        @Body request: CreateRecognitionCategoryRequest
    ): Response<ApiResponse<RecognitionCategoryItem>>

    @GET("api/super-admin/recognitions/candidates/compare")
    suspend fun compareRecognitionCandidates(
        @Query("timeframe") timeframe: String? = "all",
        @Query("locality") locality: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("limit") limit: Int? = 20
    ): Response<ApiResponse<RecognitionCandidatesCompareData>>

    @GET("api/super-admin/recognitions")
    suspend fun getSuperAdminRecognitions(
        @Query("status") status: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("citizen_id") citizenId: Int? = null,
        @Query("year") year: Int? = null,
        @Query("page") page: Int? = 1,
        @Query("limit") limit: Int? = 25
    ): Response<ApiResponse<RecognitionsListData>>

    @POST("api/super-admin/recognitions/nominate")
    suspend fun nominateCitizenForRecognition(
        @Body request: NominateCitizenRequest
    ): Response<ApiResponse<CitizenRecognitionItem>>

    @POST("api/super-admin/recognitions/{id}/decide")
    suspend fun decideOrAwardRecognition(
        @Path("id") recognitionId: Int,
        @Body request: RecognitionDecisionRequest
    ): Response<ApiResponse<CitizenRecognitionItem>>

    @Streaming
    @GET("api/super-admin/recognitions/{id}/certificate.pdf")
    suspend fun downloadSuperAdminCertificatePdf(@Path("id") recognitionId: Int): Response<ResponseBody>

    // -------------------------------------------------------------------------
    // 12. Department Administrator Dedicated API (/api/department-admin) — V2.1 RBAC
    // -------------------------------------------------------------------------

    @GET("api/department-admin/dashboard")
    suspend fun getDepartmentAdminDashboard(): Response<ApiResponse<AdminDashboardData>>

    @GET("api/department-admin/issues")
    suspend fun getDepartmentAdminIssues(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null,
        @Query("status") status: String? = null,
        @Query("priority_level") priorityLevel: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("search") search: String? = null,
        @Query("sort_by") sortBy: String? = null,
        @Query("sort_order") sortOrder: String? = null
    ): Response<ApiResponse<List<Issue>>>

    @GET("api/department-admin/issues/{id}")
    suspend fun getDepartmentAdminIssueDetail(@Path("id") id: Int): Response<ApiResponse<AdminIssueDetail>>

    @PATCH("api/department-admin/issues/{id}/start")
    suspend fun departmentAdminStartWork(
        @Path("id") id: Int,
        @Body request: StartWorkRequest = StartWorkRequest()
    ): Response<ApiResponse<Issue>>

    @Multipart
    @POST("api/department-admin/issues/{id}/resolve")
    suspend fun departmentAdminResolveIssue(
        @Path("id") id: Int,
        @Part image: MultipartBody.Part,
        @Part("notes") notes: RequestBody? = null,
        @Part("client_upload_id") clientUploadId: RequestBody? = null
    ): Response<ApiResponse<Issue>>

    @PATCH("api/department-admin/issues/{id}/escalate")
    suspend fun departmentAdminEscalateIssue(
        @Path("id") id: Int,
        @Body request: EscalateIssueRequest
    ): Response<ApiResponse<Issue>>

    @GET("api/department-admin/analytics")
    suspend fun getDepartmentAdminAnalytics(
        @Query("date_from") dateFrom: String? = null,
        @Query("date_to") dateTo: String? = null
    ): Response<ApiResponse<DepartmentPerformanceRow>>

    @GET("api/department-admin/audit-logs")
    suspend fun getDepartmentAdminAuditLogs(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null
    ): Response<ApiResponse<List<AuditLogItem>>>

    @PATCH("api/super-admin/issues/{id}/status")
    suspend fun patchSuperAdminIssueStatus(
        @Path("id") id: Int,
        @Body request: UpdateStatusRequest
    ): Response<ApiResponse<Issue>>

    @PATCH("api/department-admin/issues/{id}/status")
    suspend fun patchDepartmentAdminIssueStatus(
        @Path("id") id: Int,
        @Body request: UpdateStatusRequest
    ): Response<ApiResponse<Issue>>

    // -------------------------------------------------------------------------
    // 13. Notifications (/api/notifications)
    // -------------------------------------------------------------------------

    @GET("api/notifications")
    suspend fun getNotifications(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null,
        @Query("is_read") isRead: Boolean? = null
    ): Response<ApiResponse<List<NotificationItem>>>

    @GET("api/notifications/unread-count")
    suspend fun getUnreadNotificationCount(): Response<ApiResponse<UnreadCountData>>

    @PUT("api/notifications/{id}/read")
    suspend fun markNotificationRead(@Path("id") id: Int): Response<ApiResponse<NotificationItem>>

    @PUT("api/notifications/read-all")
    suspend fun markAllNotificationsRead(): Response<ApiResponse<ReadAllData>>

    // -------------------------------------------------------------------------
    // 14. Multilingual & Translation Preview (/api/languages, /api/translate) — Feature 11
    // -------------------------------------------------------------------------

    @GET("api/languages")
    suspend fun getLanguages(): Response<ApiResponse<LanguagesConfigData>>

    @POST("api/translate/preview")
    suspend fun previewTranslation(
        @Body request: TranslatePreviewRequest
    ): Response<ApiResponse<TranslatePreviewData>>

    // -------------------------------------------------------------------------
    // 15. Voice Drafts (/api/voice/drafts) — Feature 12
    // -------------------------------------------------------------------------

    @POST("api/voice/drafts")
    suspend fun createVoiceDraft(
        @Body request: CreateVoiceDraftRequest
    ): Response<ApiResponse<VoiceDraftItem>>

    @GET("api/voice/drafts")
    suspend fun getVoiceDrafts(
        @Query("page") page: Int? = null,
        @Query("limit") limit: Int? = null
    ): Response<ApiResponse<List<VoiceDraftItem>>>

    @PATCH("api/voice/drafts/{id}")
    suspend fun updateVoiceDraft(
        @Path("id") id: Int,
        @Body request: UpdateVoiceDraftRequest
    ): Response<ApiResponse<VoiceDraftItem>>

    // -------------------------------------------------------------------------
    // 16. Offline Drafts & Idempotent Sync (/api/offline/*) — Feature 13
    // -------------------------------------------------------------------------

    @POST("api/offline/drafts")
    suspend fun createOfflineServerDraft(
        @Body request: CreateOfflineDraftRequest
    ): Response<ApiResponse<OfflineServerDraftItem>>

    @GET("api/offline/drafts")
    suspend fun getOfflineServerDrafts(): Response<ApiResponse<List<OfflineServerDraftItem>>>

    @DELETE("api/offline/drafts/{clientSyncId}")
    suspend fun deleteOfflineServerDraft(
        @Path("clientSyncId") clientSyncId: String
    ): Response<ApiResponse<DeletedOfflineDraftData>>

    @Multipart
    @POST("api/offline/sync")
    suspend fun syncOfflineIssue(
        @Part("client_sync_id") clientSyncId: RequestBody,
        @Part("captured_offline_at") capturedOfflineAt: RequestBody?,
        @Part("category_id") categoryId: RequestBody,
        @Part("title") title: RequestBody,
        @Part("description") description: RequestBody,
        @Part("latitude") latitude: RequestBody,
        @Part("longitude") longitude: RequestBody,
        @Part("address") address: RequestBody,
        @Part image: MultipartBody.Part? = null,
        @Part("locality") locality: RequestBody? = null,
        @Part("is_public") isPublic: RequestBody? = null,
        @Part("is_anonymous") isAnonymous: RequestBody? = null,
        @Part("ai_analysis_id") aiAnalysisId: RequestBody? = null,
        @Part("original_language") originalLanguage: RequestBody? = null,
        @Part("jurisdiction_id") jurisdictionId: RequestBody? = null,
        @Part("voice_draft_id") voiceDraftId: RequestBody? = null
    ): Response<ApiResponse<OfflineSyncResponseData>>

    // -------------------------------------------------------------------------
    // 17. Smart Jurisdictions & Ward Dashboard (/api/jurisdictions, /api/wards) — Features 14 & 19
    // -------------------------------------------------------------------------

    @GET("api/jurisdictions")
    suspend fun getJurisdictions(
        @Query("include_inactive") includeInactive: Boolean? = null,
        @Query("city") city: String? = null,
        @Query("type") type: String? = null
    ): Response<ApiResponse<JurisdictionsListData>>

    @GET("api/jurisdictions/detect")
    suspend fun detectJurisdiction(
        @Query("latitude") latitude: Double,
        @Query("longitude") longitude: Double
    ): Response<ApiResponse<JurisdictionDetectData>>

    @POST("api/jurisdictions")
    suspend fun createJurisdiction(
        @Body request: CreateJurisdictionRequest
    ): Response<ApiResponse<JurisdictionItem>>

    @PATCH("api/jurisdictions/{id}")
    suspend fun updateJurisdiction(
        @Path("id") id: Int,
        @Body request: UpdateJurisdictionRequest
    ): Response<ApiResponse<JurisdictionItem>>

    @GET("api/wards/dashboard")
    suspend fun getWardsDashboard(
        @Query("department_id") departmentId: Int? = null,
        @Query("date_from") dateFrom: String? = null,
        @Query("date_to") dateTo: String? = null
    ): Response<ApiResponse<WardDashboardData>>

    // -------------------------------------------------------------------------
    // 18. SLA Policies, Overview & Evaluation (/api/sla/*) — Feature 15
    // -------------------------------------------------------------------------

    @GET("api/sla/policies")
    suspend fun getSlaPolicies(
        @Query("include_inactive") includeInactive: Boolean? = null
    ): Response<ApiResponse<List<SlaPolicyItem>>>

    @POST("api/sla/policies")
    suspend fun createSlaPolicy(
        @Body request: CreateSlaPolicyRequest
    ): Response<ApiResponse<SlaPolicyItem>>

    @PATCH("api/sla/policies/{id}")
    suspend fun updateSlaPolicy(
        @Path("id") id: Int,
        @Body request: UpdateSlaPolicyRequest
    ): Response<ApiResponse<SlaPolicyItem>>

    @GET("api/sla/overview")
    suspend fun getSlaOverview(
        @Query("department_id") departmentId: Int? = null
    ): Response<ApiResponse<SlaOverviewData>>

    @POST("api/sla/evaluate")
    suspend fun evaluateSla(): Response<ApiResponse<SlaEvaluateResult>>

    // -------------------------------------------------------------------------
    // 19. Workload Balancing Recommendations (/api/workload/*) — Feature 16
    // -------------------------------------------------------------------------

    @GET("api/workload/suggest-assignee")
    suspend fun suggestWorkloadAssignee(
        @Query("department_id") departmentId: Int,
        @Query("issue_id") issueId: Int? = null
    ): Response<ApiResponse<WorkloadSuggestionData>>

    // -------------------------------------------------------------------------
    // 20. Predictive Civic Hotspots (/api/predictions/*) — Feature 17
    // -------------------------------------------------------------------------

    @GET("api/predictions/hotspots")
    suspend fun getPredictiveHotspots(
        @Query("lookback_days") lookbackDays: Int? = 90,
        @Query("min_cluster_size") minClusterSize: Int? = 3,
        @Query("grid_precision") gridPrecision: Int? = 2,
        @Query("category_id") categoryId: Int? = null,
        @Query("department_id") departmentId: Int? = null
    ): Response<ApiResponse<PredictiveHotspotsData>>

    @GET("api/predictions/alerts")
    suspend fun getHotspotAlerts(
        @Query("status") status: String? = "active",
        @Query("limit") limit: Int? = 30
    ): Response<ApiResponse<List<HotspotAlertItem>>>

    @PATCH("api/predictions/alerts/{id}/acknowledge")
    suspend fun acknowledgeHotspotAlert(
        @Path("id") id: Int,
        @Body body: Map<String, String>
    ): Response<ApiResponse<HotspotAlertItem>>

    // -------------------------------------------------------------------------
    // 21. Citizen Subscriptions (/api/subscriptions) — Feature 18
    // -------------------------------------------------------------------------

    @POST("api/subscriptions")
    suspend fun createSubscription(
        @Body request: CreateSubscriptionRequest
    ): Response<ApiResponse<SubscriptionItem>>

    @GET("api/subscriptions")
    suspend fun getSubscriptions(
        @Query("subscription_type") subscriptionType: String? = null
    ): Response<ApiResponse<List<SubscriptionItem>>>

    @DELETE("api/subscriptions/{id}")
    suspend fun deleteSubscription(
        @Path("id") id: Int
    ): Response<ApiResponse<DeletedSubscriptionData>>

    // -------------------------------------------------------------------------
    // 22. Public Transparency Portal (/api/transparency/*) — Feature 20
    // -------------------------------------------------------------------------

    @GET("api/transparency/summary")
    suspend fun getTransparencySummary(
        @Query("date_from") dateFrom: String? = null,
        @Query("date_to") dateTo: String? = null
    ): Response<ApiResponse<TransparencySummaryData>>

    @GET("api/transparency/issues")
    suspend fun getTransparencyIssues(
        @Query("page") page: Int? = 1,
        @Query("limit") limit: Int? = 20,
        @Query("status") status: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("department_id") departmentId: Int? = null,
        @Query("jurisdiction_id") jurisdictionId: Int? = null,
        @Query("locality") locality: String? = null
    ): Response<ApiResponse<List<Issue>>>

    // -------------------------------------------------------------------------
    // 23. Bilingual Grievance Guidance (/api/guidance) — Feature 21
    // -------------------------------------------------------------------------

    @GET("api/guidance")
    suspend fun getGuidanceArticles(
        @Query("lang") lang: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("department_id") departmentId: Int? = null,
        @Query("include_unpublished") includeUnpublished: Boolean? = null
    ): Response<ApiResponse<List<GuidanceArticle>>>

    @POST("api/guidance")
    suspend fun createGuidanceArticle(
        @Body request: CreateGuidanceRequest
    ): Response<ApiResponse<GuidanceArticle>>

    @PATCH("api/guidance/{id}")
    suspend fun updateGuidanceArticle(
        @Path("id") id: Int,
        @Body request: UpdateGuidanceRequest
    ): Response<ApiResponse<GuidanceArticle>>

    // -------------------------------------------------------------------------
    // 24. Automated Fraud / Spam Detection & Appeals (/api/fraud/*) — Feature 24
    // -------------------------------------------------------------------------

    @GET("api/fraud/flags")
    suspend fun getFraudFlags(
        @Query("status") status: String? = null,
        @Query("page") page: Int? = 1,
        @Query("limit") limit: Int? = 30
    ): Response<ApiResponse<List<FraudFlagItem>>>

    @GET("api/fraud/my-flags")
    suspend fun getMyFraudFlags(
        @Query("page") page: Int? = 1,
        @Query("limit") limit: Int? = 30
    ): Response<ApiResponse<List<FraudFlagItem>>>

    @POST("api/fraud/flags/{id}/appeal")
    suspend fun appealFraudFlag(
        @Path("id") flagId: Int,
        @Body request: FraudAppealRequest
    ): Response<ApiResponse<FraudFlagItem>>

    @PATCH("api/fraud/flags/{id}/review")
    suspend fun reviewFraudFlag(
        @Path("id") flagId: Int,
        @Body request: FraudReviewRequest
    ): Response<ApiResponse<FraudFlagItem>>

    // -------------------------------------------------------------------------
    // 25. Community Contribution Points & Leaderboard (/api/contributions/*) — Feature 25
    // -------------------------------------------------------------------------

    @GET("api/contributions/me")
    suspend fun getMyContributions(): Response<ApiResponse<ContributionMeData>>

    @GET("api/contributions/leaderboard")
    suspend fun getContributionLeaderboard(
        @Query("limit") limit: Int? = 25
    ): Response<ApiResponse<ContributionLeaderboardData>>

    @GET("api/contributions/rules")
    suspend fun getContributionRules(): Response<ApiResponse<List<ContributionRuleItem>>>

    @PATCH("api/contributions/rules/{actionCode}")
    suspend fun updateContributionRule(
        @Path("actionCode") actionCode: String,
        @Body request: UpdateContributionRuleRequest
    ): Response<ApiResponse<ContributionRuleItem>>

    // -------------------------------------------------------------------------
    // 26. V4 Advanced AI, Verification Trust Scoring, Linking, Lifecycle & Engagement
    // -------------------------------------------------------------------------

    @POST("api/ai/improve-description")
    suspend fun improveDescription(
        @Body request: ImproveDescriptionRequest
    ): Response<ApiResponse<ImproveDescriptionResponse>>

    @PATCH("api/ai/improve-description/{id}/action")
    suspend fun recordDescriptionAction(
        @Path("id") id: Int,
        @Body request: DescriptionActionRequest
    ): Response<ApiResponse<DescriptionActionData>>

    @GET("api/issues/{id}/ai-summary")
    suspend fun getIssueAiSummary(
        @Path("id") issueId: Int,
        @Query("force") force: Boolean? = null
    ): Response<ApiResponse<AiIssueSummaryData>>

    @POST("api/issues/{id}/ai-summary/regenerate")
    suspend fun regenerateIssueAiSummary(
        @Path("id") issueId: Int
    ): Response<ApiResponse<AiIssueSummaryData>>

    @GET("api/analytics/ai-insights")
    suspend fun getDashboardInsights(
        @Query("department_id") departmentId: Int? = null,
        @Query("locality") locality: String? = null,
        @Query("period_days") periodDays: Int? = 30
    ): Response<ApiResponse<DashboardInsightsData>>

    @GET("api/issues/{id}/links")
    suspend fun getComplaintLinks(
        @Path("id") issueId: Int
    ): Response<ApiResponse<ComplaintLinksSummaryData>>

    @POST("api/issues/links")
    suspend fun linkComplaints(
        @Body request: LinkComplaintsRequest
    ): Response<ApiResponse<CreatedComplaintLink>>

    @DELETE("api/issues/links/{linkId}")
    suspend fun unlinkComplaint(
        @Path("linkId") linkId: Int,
        @Query("reason") reason: String? = null
    ): Response<ApiResponse<CreatedComplaintLink>>

    @GET("api/issues/{id}/milestones")
    suspend fun getIssueMilestones(
        @Path("id") issueId: Int
    ): Response<ApiResponse<IssueMilestonesData>>

    @POST("api/issues/{id}/milestones")
    suspend fun recordIssueMilestone(
        @Path("id") issueId: Int,
        @Body request: RecordMilestoneRequest
    ): Response<ApiResponse<IssueMilestoneItem>>

    @GET("api/issues/{id}/inspections")
    suspend fun getIssueInspections(
        @Path("id") issueId: Int
    ): Response<ApiResponse<InspectionsListData>>

    @POST("api/issues/{id}/inspections")
    suspend fun createIssueInspection(
        @Path("id") issueId: Int,
        @Body request: CreateInspectionRequest
    ): Response<ApiResponse<FieldInspectionItem>>

    @GET("api/issues/{id}/verification-requests")
    suspend fun getVerificationRequests(
        @Path("id") issueId: Int
    ): Response<ApiResponse<VerificationRequestsListData>>

    @POST("api/issues/{id}/verification-requests")
    suspend fun submitVerificationRequestOrAppeal(
        @Path("id") issueId: Int,
        @Body request: CreateVerificationRequestBody
    ): Response<ApiResponse<VerificationRequestItem>>

    @PATCH("api/verification-requests/{requestId}/resolve")
    suspend fun resolveVerificationRequest(
        @Path("requestId") requestId: Int,
        @Body request: ResolveVerificationRequestBody
    ): Response<ApiResponse<VerificationRequestItem>>

    @GET("api/verification/weights")
    suspend fun getVerificationWeights(): Response<ApiResponse<VerificationScoreWeights>>

    @PATCH("api/verification/weights")
    suspend fun updateVerificationWeights(
        @Body weights: VerificationScoreWeights
    ): Response<ApiResponse<VerificationScoreWeights>>

    @GET("api/verification/queue")
    suspend fun getVerificationQueue(
        @Query("status") status: String? = null,
        @Query("limit") limit: Int? = 30
    ): Response<ApiResponse<VerificationQueueListData>>

    @GET("api/issues/{id}/trust-assessment")
    suspend fun getTrustAssessment(
        @Path("id") issueId: Int
    ): Response<ApiResponse<TrustAssessmentData>>

    @POST("api/issues/{id}/trust-assessment/evaluate")
    suspend fun evaluateTrustAssessment(
        @Path("id") issueId: Int
    ): Response<ApiResponse<TrustAssessmentData>>

    @POST("api/verification/issues/{id}/decide")
    suspend fun decideVerification(
        @Path("id") issueId: Int,
        @Body request: VerificationDecisionRequest
    ): Response<ApiResponse<VerificationDecisionResult>>

    @GET("api/contributions/achievements/me")
    suspend fun getMyAchievements(): Response<ApiResponse<AchievementsMeData>>

    @GET("api/contributions/leaderboard/enhanced")
    suspend fun getEnhancedLeaderboard(
        @Query("timeframe") timeframe: String? = "all",
        @Query("locality") locality: String? = null,
        @Query("category_id") categoryId: Int? = null,
        @Query("limit") limit: Int? = 25
    ): Response<ApiResponse<EnhancedLeaderboardData>>

    @GET("api/contributions/trust-status/me")
    suspend fun getMyTrustStatusAndRecognitions(): Response<ApiResponse<CitizenSelfTrustResponse>>

    @POST("api/contributions/trust-appeal")
    suspend fun submitCitizenTrustAppeal(
        @Body request: CitizenTrustAppealRequest
    ): Response<ApiResponse<Map<String, Any?>>>

    @GET("api/contributions/recognitions/me")
    suspend fun getMyRecognitions(): Response<ApiResponse<CitizenRecognitionListData>>

    @Streaming
    @GET("api/contributions/recognitions/{id}/certificate.pdf")
    suspend fun downloadMyRecognitionCertificatePdf(@Path("id") recognitionId: Int): Response<ResponseBody>

    @POST("api/contributions/adjust")
    suspend fun adjustContribution(
        @Body request: ContributionAdjustRequest
    ): Response<ApiResponse<ContributionLedgerItem>>

    @GET("api/contributions/achievement-rules")
    suspend fun getAchievementRules(): Response<ApiResponse<AchievementRulesListData>>

    @GET("api/impact/dashboard")
    suspend fun getCommunityImpactDashboard(
        @Query("locality") locality: String? = null
    ): Response<ApiResponse<CommunityImpactData>>

    @GET("api/localities/intelligence")
    suspend fun getLocalityIntelligence(
        @Query("locality") locality: String? = null
    ): Response<ApiResponse<LocalityIntelligenceData>>

    @GET("api/predictions/maintenance")
    suspend fun getPredictiveMaintenance(
        @Query("locality") locality: String? = null
    ): Response<ApiResponse<PredictiveMaintenanceData>>

    @POST("api/issues/{id}/duplicate-decision")
    suspend fun submitCitizenDuplicateDecision(
        @Path("id") issueId: Int,
        @Body request: CitizenDuplicateDecisionRequest
    ): Response<ApiResponse<CitizenDuplicateDecisionResult>>

    @GET("api/admin/duplicates")
    suspend fun getAdminDuplicates(
        @Query("status") status: String? = null,
        @Query("limit") limit: Int? = 50
    ): Response<ApiResponse<AdminDuplicateReviewsListData>>

    @POST("api/admin/duplicates/{matchId}/decide")
    suspend fun decideAdminDuplicate(
        @Path("matchId") matchId: Int,
        @Body request: AdminDuplicateDecisionRequest
    ): Response<ApiResponse<Map<String, Any?>>>

    @GET("api/issues/{id}/fraud-verification")
    suspend fun getCitizenFraudVerification(
        @Path("id") issueId: Int
    ): Response<ApiResponse<CitizenFraudVerificationSummary>>

    @Multipart
    @PATCH("api/issues/{id}/evidence-clarification")
    suspend fun submitEvidenceClarification(
        @Path("id") issueId: Int,
        @Part("description") description: RequestBody? = null,
        @Part("latitude") latitude: RequestBody? = null,
        @Part("longitude") longitude: RequestBody? = null,
        @Part("address") address: RequestBody? = null,
        @Part image: MultipartBody.Part? = null
    ): Response<ApiResponse<CitizenFraudVerificationSummary>>

    @GET("api/admin/fraud/assessments")
    suspend fun getAdminFraudAssessments(
        @Query("risk_classification") riskClassification: String? = null,
        @Query("verification_status") verificationStatus: String? = null,
        @Query("limit") limit: Int? = 50
    ): Response<ApiResponse<AdminFraudAssessmentsListData>>

    @GET("api/admin/fraud/assessments/{issueId}")
    suspend fun getAdminFraudAssessmentDetail(
        @Path("issueId") issueId: Int
    ): Response<ApiResponse<AdminFraudAssessmentItem>>

    @POST("api/admin/fraud/assessments/{issueId}/decide")
    suspend fun decideAdminFraud(
        @Path("issueId") issueId: Int,
        @Body request: AdminFraudDecisionRequest
    ): Response<ApiResponse<AdminFraudAssessmentItem>>
}
