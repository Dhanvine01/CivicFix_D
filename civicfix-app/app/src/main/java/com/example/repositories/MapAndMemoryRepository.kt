package com.example.repositories

import com.example.models.HeatmapData
import com.example.models.LocalityItem
import com.example.models.LocalityMemoryData
import com.example.models.MapPin
import com.example.models.PaginationMeta
import com.example.models.RecurringClustersData
import com.example.network.ApiClient
import com.example.network.ApiResult
import com.example.network.safeApiCall
import com.example.utils.SessionManager

data class PaginatedLocalities(
    val items: List<LocalityItem>,
    val pagination: PaginationMeta
)

/**
 * Repository for Features 4, 5, and 9: Interactive Civic Map (/api/map/issues),
 * Civic Heatmap (/api/map/heatmap), and CivicMemory (/api/localities/...).
 */
class MapAndMemoryRepository(
    private val sessionManager: SessionManager = ApiClient.getSessionManager()
) {

    suspend fun getMapIssues(
        categoryId: Int? = null,
        status: String? = null,
        priorityLevel: String? = null,
        locality: String? = null,
        jurisdictionId: Int? = null,
        dateFrom: String? = null,
        dateTo: String? = null,
        latitude: Double? = null,
        longitude: Double? = null,
        radiusKm: Double? = null,
        limit: Int = 250
    ): ApiResult<List<MapPin>> {
        val cleanStatus = status?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        val cleanPriority = priorityLevel?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        val cleanLocality = locality?.trim()?.takeIf { it.isNotEmpty() }
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getMapIssues(
                latitude = latitude,
                longitude = longitude,
                radiusKm = radiusKm,
                categoryId = categoryId,
                locality = cleanLocality,
                jurisdictionId = jurisdictionId,
                status = cleanStatus,
                priorityLevel = cleanPriority,
                dateFrom = dateFrom,
                dateTo = dateTo,
                limit = limit
            )
        }
    }

    suspend fun getHeatmap(
        categoryId: Int? = null,
        status: String? = null,
        locality: String? = null,
        jurisdictionId: Int? = null,
        dateFrom: String? = null,
        dateTo: String? = null,
        gridPrecision: Int = 2
    ): ApiResult<HeatmapData> {
        val cleanStatus = status?.takeIf { it.isNotBlank() && !it.equals("All", ignoreCase = true) }
        val cleanLocality = locality?.trim()?.takeIf { it.isNotEmpty() }
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getMapHeatmap(
                dateFrom = dateFrom,
                dateTo = dateTo,
                categoryId = categoryId,
                locality = cleanLocality,
                jurisdictionId = jurisdictionId,
                status = cleanStatus,
                gridPrecision = gridPrecision.coerceIn(1, 4)
            )
        }
    }

    suspend fun getLocalities(search: String? = null, page: Int = 1, limit: Int = 30): ApiResult<PaginatedLocalities> {
        val cleanSearch = search?.trim()?.takeIf { it.isNotEmpty() }
        val res = safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getLocalities(search = cleanSearch, page = page, limit = limit)
        }
        return when (res) {
            is ApiResult.Success -> ApiResult.Success(
                data = PaginatedLocalities(
                    items = res.data,
                    pagination = res.meta?.pagination ?: PaginationMeta(page = page, limit = limit, total = res.data.size)
                ),
                message = res.message,
                meta = res.meta
            )
            is ApiResult.Error -> res
        }
    }

    suspend fun getRecurringClusters(
        locality: String? = null,
        categoryId: Int? = null
    ): ApiResult<RecurringClustersData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getRecurringClusters(
                locality = locality?.trim()?.takeIf { it.isNotEmpty() },
                categoryId = categoryId
            )
        }
    }

    suspend fun getLocalityMemory(locality: String, months: Int = 12): ApiResult<LocalityMemoryData> {
        return safeApiCall(sessionManager.getBaseUrl()) {
            ApiClient.getService().getLocalityMemory(
                locality = locality.trim(),
                months = months.coerceIn(1, 36)
            )
        }
    }
}
