package com.example.repositories

import com.example.models.CivicLensReport
import com.example.models.CivicLensRequest
import com.example.models.CivicLensSurveyRequest
import com.example.models.CivicLensSurveyAck
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import com.example.utils.SessionManager

class CivicLensRepository(private val sessionManager: SessionManager = ApiClient.getSessionManager()) {
    suspend fun analyze(request: CivicLensRequest): ApiResult<CivicLensReport> =
        safeApiCall(sessionManager.getBaseUrl()) { ApiClient.getService().analyzeCivicLensArea(request) }
    suspend fun submitSurvey(request:CivicLensSurveyRequest):ApiResult<CivicLensSurveyAck> =
        safeApiCall(sessionManager.getBaseUrl()){ApiClient.getService().submitCivicLensSatisfaction(request)}
}
