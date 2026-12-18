package com.example.network

import android.util.Log
import com.example.BuildConfig
import com.example.models.ApiResponse
import com.example.models.FieldValidationError
import kotlinx.coroutines.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import retrofit2.Response
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Executes Retrofit calls safely and parses the backend's unified JSON error envelope:
 * { "success": false, "message": "...", "error": { "code": "...", "details": [...] } }
 */
suspend fun <T> safeApiCall(
    currentBaseUrl: String,
    call: suspend () -> Response<ApiResponse<T>>
): ApiResult<T> {
    return try {
        val response = call()
        if (response.isSuccessful) {
            val body = response.body()
            if (body != null && body.success && body.data != null) {
                ApiResult.Success(
                    data = body.data,
                    message = body.message,
                    meta = body.meta
                )
            } else {
                ApiResult.Error(
                    message = body?.message?.takeIf { it.isNotBlank() }
                        ?: "Unexpected empty response from server.",
                    httpStatus = response.code()
                )
            }
        } else {
            val err = parseErrorResponse(response.code(), response.errorBody()?.string())
            if (BuildConfig.DEBUG) {
                runCatching {
                    Log.w(
                        "CivicFixApi",
                        "HTTP ${response.code()} on ${response.raw().request.method} ${response.raw().request.url.encodedPath}: code=${err.code ?: "NONE"} msg=${err.message}"
                    )
                }
            }
            err
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (e: SocketTimeoutException) {
        logNetworkFailure("TIMEOUT", currentBaseUrl, e)
        ApiResult.Error(
            message = "Connection timed out contacting $currentBaseUrl. Verify the backend server is running and reachable on your Wi-Fi network.",
            code = "TIMEOUT",
            isNetworkError = true
        )
    } catch (e: ConnectException) {
        logNetworkFailure("CONNECTION_REFUSED", currentBaseUrl, e)
        ApiResult.Error(
            message = "Cannot connect to $currentBaseUrl. Check that Node.js is running on port 3000 and Windows Firewall allows inbound port 3000.",
            code = "CONNECTION_REFUSED",
            isNetworkError = true
        )
    } catch (e: UnknownHostException) {
        logNetworkFailure("UNKNOWN_HOST", currentBaseUrl, e)
        ApiResult.Error(
            message = "Unable to resolve server address ($currentBaseUrl). Check your Wi-Fi connection and Server URL settings.",
            code = "UNKNOWN_HOST",
            isNetworkError = true
        )
    } catch (io: IOException) {
        logNetworkFailure("NETWORK_ERROR", currentBaseUrl, io)
        ApiResult.Error(
            message = "Network error communicating with $currentBaseUrl: ${io.localizedMessage ?: "I/O failure"}",
            code = "NETWORK_ERROR",
            isNetworkError = true
        )
    } catch (e: Exception) {
        if (BuildConfig.DEBUG) {
            runCatching {
                Log.e("CivicFixApi", "Unexpected client exception (${e.javaClass.simpleName}): ${e.localizedMessage}", e)
            }
        }
        ApiResult.Error(
            message = e.localizedMessage ?: "An unexpected error occurred.",
            code = "CLIENT_ERROR"
        )
    }
}

private fun logNetworkFailure(code: String, baseUrl: String, err: Throwable) {
    if (BuildConfig.DEBUG) {
        runCatching {
            Log.w(
                "CivicFixApi",
                "Network failure [$code] contacting $baseUrl (${err.javaClass.simpleName}): ${err.message}"
            )
        }
    }
}

internal fun parseErrorResponse(httpStatus: Int, rawErrorBody: String?): ApiResult.Error {
    if (rawErrorBody.isNullOrBlank()) {
        return ApiResult.Error(
            message = defaultMessageForStatus(httpStatus),
            httpStatus = httpStatus
        )
    }

    return try {
        val json = JSONObject(rawErrorBody)
        val message = json.optString("message").takeIf { it.isNotBlank() }
            ?: defaultMessageForStatus(httpStatus)
        val errorObj = json.optJSONObject("error")
        val code = errorObj?.optString("code")?.takeIf { it.isNotBlank() }
        val fieldErrors = mutableListOf<FieldValidationError>()

        val detailsVal = errorObj?.opt("details")
        if (detailsVal is JSONArray) {
            for (i in 0 until detailsVal.length()) {
                val item = detailsVal.optJSONObject(i) ?: continue
                val field = item.optString("field")
                val msg = item.optString("message")
                if (field.isNotBlank() && msg.isNotBlank()) {
                    fieldErrors.add(FieldValidationError(field, msg))
                }
            }
        }

        val combinedMessage = if (fieldErrors.isNotEmpty() && message.startsWith("Validation failed", true)) {
            fieldErrors.first().message
        } else {
            message
        }

        ApiResult.Error(
            message = combinedMessage,
            code = code,
            httpStatus = httpStatus,
            fieldErrors = fieldErrors
        )
    } catch (_: Exception) {
        ApiResult.Error(
            message = defaultMessageForStatus(httpStatus),
            httpStatus = httpStatus
        )
    }
}

private fun defaultMessageForStatus(status: Int): String = when (status) {
    400 -> "Invalid request. Please check the fields and try again."
    401 -> "Authentication failed or session expired. Please sign in again."
    403 -> "You do not have permission to perform this action."
    404 -> "The requested resource was not found on the server."
    409 -> "This record already exists or conflicts with the current workflow state."
    413 -> "The uploaded file exceeds the 5 MB server limit. Please choose a smaller image."
    429 -> "Too many requests right now. Please wait a moment and try again."
    503 -> "Service or PostgreSQL database is temporarily unavailable."
    in 500..599 -> "Server error ($status). Please check the backend logs."
    else -> "Request failed with HTTP status $status."
}
