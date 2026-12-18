package com.example.models

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass

@JsonClass(generateAdapter = true)
data class DatabaseHealth(
    @Json(name = "connected") val connected: Boolean = false,
    @Json(name = "server_time") val serverTime: String? = null
)

@JsonClass(generateAdapter = true)
data class HealthData(
    @Json(name = "status") val status: String = "",
    @Json(name = "service") val service: String? = null,
    @Json(name = "uptime_seconds") val uptimeSeconds: Int? = null,
    @Json(name = "database") val database: DatabaseHealth? = null,
    @Json(name = "timestamp") val timestamp: String? = null
)
