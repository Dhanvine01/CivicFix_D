package com.example.models

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class CivicLensGeometry(@Json(name = "type") val type: String = "Polygon", @Json(name = "coordinates") val coordinates: List<List<List<Double>>>)
@JsonClass(generateAdapter = true)
data class CivicLensRequest(@Json(name = "geometry") val geometry: CivicLensGeometry, @Json(name = "date_from") val dateFrom: String? = null, @Json(name = "date_to") val dateTo: String? = null)
@JsonClass(generateAdapter = true)
data class CivicLensSurveyRequest(@Json(name="latitude") val latitude:Double,@Json(name="longitude") val longitude:Double,@Json(name="serviceRating") val serviceRating:Int,@Json(name="responseRating") val responseRating:Int,@Json(name="workQualityRating") val workQualityRating:Int)
@JsonClass(generateAdapter = true)
data class CivicLensSurveyAck(@Json(name="id") val id:Long=0,@Json(name="created_at") val createdAt:String?=null)
@JsonClass(generateAdapter = true)
data class CivicLensScore(@Json(name = "value") val value: Double? = null, @Json(name = "status") val status: String = "insufficient_data", @Json(name = "formula") val formula: String = "", @Json(name = "components") val components: Map<String, Double?> = emptyMap(), @Json(name = "coverage") val coverage: Map<String, Int> = emptyMap())
@JsonClass(generateAdapter = true)
data class CivicLensWork(@Json(name = "total") val total: Int = 0, @Json(name = "resolved") val resolved: Int = 0, @Json(name = "pending") val pending: Int = 0, @Json(name = "ongoing") val ongoing: Int = 0, @Json(name = "overdue") val overdue: Int = 0, @Json(name = "resolution_percentage") val resolutionPercentage: Double? = null)
@JsonClass(generateAdapter = true)
data class CivicLensEfficiency(@Json(name = "average_resolution_hours") val averageHours: Double? = null, @Json(name = "median_resolution_hours") val medianHours: Double? = null, @Json(name = "resolved_within_deadline_percentage") val withinDeadlinePercentage: Double? = null)
@JsonClass(generateAdapter = true)
data class CivicLensQuality(@Json(name = "reopened") val reopened: Int = 0, @Json(name = "repeated_complaints") val repeatedComplaints: Int = 0, @Json(name = "feedback_count") val feedbackCount: Int = 0, @Json(name = "quality_score") val qualityScore: Double? = null)
@JsonClass(generateAdapter = true)
data class CivicLensSatisfaction(@Json(name = "status") val status: String = "insufficient_data", @Json(name = "ratings_count") val ratingsCount: Int = 0, @Json(name = "minimum_ratings_required") val minimumRatingsRequired: Int = 5, @Json(name = "average_rating") val averageRating: Double? = null, @Json(name = "positive") val positive: Int = 0, @Json(name = "neutral") val neutral: Int = 0, @Json(name = "negative") val negative: Int = 0, @Json(name = "locality_survey_status") val localitySurveys: String? = null)
@JsonClass(generateAdapter = true)
data class CivicLensDepartment(@Json(name = "name") val name: String, @Json(name = "total") val total: Int = 0, @Json(name = "resolved") val resolved: Int = 0, @Json(name = "pending") val pending: Int = 0, @Json(name = "overdue") val overdue: Int = 0, @Json(name = "average_resolution_hours") val averageHours: Double? = null)
@JsonClass(generateAdapter = true)
data class CivicLensEvidence(@Json(name = "complaint_reference") val complaintReference: String, @Json(name = "status") val status: String, @Json(name = "submitted_at") val submittedAt: String? = null, @Json(name = "resolved_at") val resolvedAt: String? = null, @Json(name = "department") val department: String? = null, @Json(name = "category") val category: String? = null, @Json(name = "sla_status") val slaStatus: String? = null, @Json(name = "has_resolution_evidence") val hasResolutionEvidence: Boolean = false, @Json(name = "service_rating") val serviceRating: Int? = null)
@JsonClass(generateAdapter = true)
data class CivicLensReport(@Json(name = "score") val score: CivicLensScore, @Json(name = "work") val work: CivicLensWork, @Json(name = "efficiency") val efficiency: CivicLensEfficiency, @Json(name = "quality") val quality: CivicLensQuality, @Json(name = "satisfaction") val satisfaction: CivicLensSatisfaction, @Json(name = "accountability") val accountability: Map<String, Any?> = emptyMap(), @Json(name = "distribution") val distribution: Map<String, Any?> = emptyMap(), @Json(name = "trend") val trend: Map<String, Any?> = emptyMap(), @Json(name = "evidence") val evidence: List<CivicLensEvidence> = emptyList())
