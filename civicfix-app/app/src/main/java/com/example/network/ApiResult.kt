package com.example.network

import com.example.models.ApiMeta
import com.example.models.FieldValidationError

/**
 * Type-safe wrapper for all backend API responses.
 */
sealed class ApiResult<out T> {
    data class Success<T>(
        val data: T,
        val message: String = "",
        val meta: ApiMeta? = null
    ) : ApiResult<T>()

    data class Error(
        val message: String,
        val code: String? = null,
        val httpStatus: Int? = null,
        val fieldErrors: List<FieldValidationError> = emptyList(),
        val isNetworkError: Boolean = false
    ) : ApiResult<Nothing>() {
        fun fieldError(fieldName: String): String? {
            return fieldErrors.firstOrNull { it.field.equals(fieldName, ignoreCase = true) }?.message
        }
    }
}
