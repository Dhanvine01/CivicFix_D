package com.example.models

import com.squareup.moshi.Json
import com.squareup.moshi.JsonAdapter
import com.squareup.moshi.JsonClass
import com.squareup.moshi.JsonReader
import com.squareup.moshi.JsonWriter
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import java.lang.reflect.WildcardType

@JsonClass(generateAdapter = true)
data class UserDepartmentInfo(
    @Json(name = "id") val id: Int,
    @Json(name = "name") val name: String,
    @Json(name = "code") val code: String? = null,
    @Json(name = "jurisdiction") val jurisdiction: String? = null,
    @Json(name = "is_active") val isActive: Boolean = true
)

@JsonClass(generateAdapter = true)
data class User(
    @Json(name = "id") val id: Int,
    @Json(name = "name") val name: String,
    @Json(name = "email") val email: String,
    @Json(name = "phone") val phone: String? = null,
    @Json(name = "role") val role: String,
    @Json(name = "is_active") val isActive: Boolean = true,
    @Json(name = "department_id") val departmentId: Int? = null,
    @Json(name = "department") val department: UserDepartmentInfo? = null,
    @Json(name = "capabilities") val capabilities: Map<String, Boolean>? = null,
    @Json(name = "legacy_role_migration_required") val legacyRoleMigrationRequired: Boolean? = null,
    @Json(name = "created_at") val createdAt: String? = null,
    @Json(name = "updated_at") val updatedAt: String? = null,
    @Json(name = "profile_photo_path") val profilePhotoPath: String? = null,
    @Json(name = "locality") val locality: String? = null,
    @Json(name = "manual_trust_status") val manualTrustStatus: String = "unverified",
    @Json(name = "is_manually_trusted") val isManuallyTrusted: Boolean = false,
    @Json(name = "manual_trust_reason") val manualTrustReason: String? = null,
    @Json(name = "manual_trust_updated_at") val manualTrustUpdatedAt: String? = null
) {
    val isSuperAdmin: Boolean
        get() = role.equals("super_admin", ignoreCase = true)

    val isDepartmentAdmin: Boolean
        get() = role.equals("department_admin", ignoreCase = true)

    val isLegacyAdmin: Boolean
        get() = role.equals("admin", ignoreCase = true)

    /** True for any active V2.1 administrative role (super_admin or department_admin) */
    val isAdmin: Boolean
        get() = isSuperAdmin || isDepartmentAdmin || isLegacyAdmin

    val isCitizen: Boolean
        get() = role.equals("citizen", ignoreCase = true)

    val departmentName: String?
        get() = department?.name?.takeIf { it.isNotBlank() }

    val enabledCapabilities: List<String>
        get() = capabilities?.filterValues { it }?.keys?.toList().orEmpty()

    fun hasCapability(capability: String): Boolean = capabilities?.get(capability) == true

    val roleDisplayLabel: String
        get() = when {
            isSuperAdmin -> "Super Administrator"
            isDepartmentAdmin -> departmentName?.let { "Dept Admin • $it" } ?: "Department Administrator"
            isCitizen -> "Citizen"
            else -> role
        }
}

/**
 * Moshi JsonAdapter.Factory for Map<String, Boolean> fields (such as User.capabilities).
 * Accepts both JSON objects ({"cap": true}) and legacy JSON arrays (["cap"]),
 * and safely handles null/non-boolean values without failing login deserialization.
 */
object FlexibleBooleanMapAdapterFactory : JsonAdapter.Factory {

    override fun create(
        type: Type,
        annotations: MutableSet<out Annotation>,
        moshi: Moshi
    ): JsonAdapter<*>? {
        if (annotations.isNotEmpty()) return null
        if (Types.getRawType(type) != Map::class.java) return null
        val paramType = type as? ParameterizedType ?: return null
        val typeArgs = paramType.actualTypeArguments
        if (typeArgs.size != 2 || typeArgs[0] != String::class.java) return null
        val valueType = (typeArgs[1] as? WildcardType)?.upperBounds?.firstOrNull() ?: typeArgs[1]
        if (valueType != Boolean::class.javaObjectType && valueType != Boolean::class.javaPrimitiveType) {
            return null
        }
        return FlexibleBooleanMapAdapter
    }

    private object FlexibleBooleanMapAdapter : JsonAdapter<Map<String, Boolean>>() {
        override fun fromJson(reader: JsonReader): Map<String, Boolean>? {
            return when (reader.peek()) {
                JsonReader.Token.NULL -> {
                    reader.nextNull<Unit>()
                    null
                }
                JsonReader.Token.BEGIN_OBJECT -> {
                    val result = linkedMapOf<String, Boolean>()
                    reader.beginObject()
                    while (reader.hasNext()) {
                        val key = reader.nextName()
                        when (reader.peek()) {
                            JsonReader.Token.BOOLEAN -> result[key] = reader.nextBoolean()
                            JsonReader.Token.NUMBER -> result[key] = reader.nextDouble() != 0.0
                            JsonReader.Token.STRING -> {
                                val str = reader.nextString().trim()
                                when {
                                    str.equals("true", ignoreCase = true) || str == "1" -> result[key] = true
                                    str.equals("false", ignoreCase = true) || str == "0" -> result[key] = false
                                    str.isNotEmpty() -> result[key] = true
                                }
                            }
                            JsonReader.Token.NULL -> reader.nextNull<Unit>()
                            else -> reader.skipValue()
                        }
                    }
                    reader.endObject()
                    result
                }
                JsonReader.Token.BEGIN_ARRAY -> {
                    val result = linkedMapOf<String, Boolean>()
                    reader.beginArray()
                    while (reader.hasNext()) {
                        when (reader.peek()) {
                            JsonReader.Token.STRING -> {
                                val key = reader.nextString().trim()
                                if (key.isNotEmpty()) result[key] = true
                            }
                            else -> reader.skipValue()
                        }
                    }
                    reader.endArray()
                    result
                }
                else -> {
                    reader.skipValue()
                    null
                }
            }
        }

        override fun toJson(writer: JsonWriter, value: Map<String, Boolean>?) {
            if (value == null) {
                writer.nullValue()
                return
            }
            writer.beginObject()
            value.forEach { (key, enabled) ->
                writer.name(key).value(enabled)
            }
            writer.endObject()
        }
    }
}

@JsonClass(generateAdapter = true)
data class AuthData(
    @Json(name = "token") val token: String,
    @Json(name = "token_type") val tokenType: String? = "Bearer",
    @Json(name = "expires_in") val expiresIn: String? = null,
    @Json(name = "user") val user: User
)

@JsonClass(generateAdapter = true)
data class LoginRequest(
    @Json(name = "email") val email: String,
    @Json(name = "password") val password: String
)

@JsonClass(generateAdapter = true)
data class RegisterRequest(
    @Json(name = "name") val name: String,
    @Json(name = "email") val email: String,
    @Json(name = "password") val password: String,
    @Json(name = "phone") val phone: String? = null
)

@JsonClass(generateAdapter = true)
data class UpdateProfileRequest(
    @Json(name = "name") val name: String? = null,
    @Json(name = "phone") val phone: String? = null,
    @Json(name = "current_password") val currentPassword: String? = null,
    @Json(name = "new_password") val newPassword: String? = null
)
