package com.example.utils

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.models.OfflineComplaintDraft
import com.example.models.OfflineDraftEnvelope
import com.example.models.OfflineDraftStatus
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.io.File
import java.security.GeneralSecurityException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Persistence contract for offline complaint drafts so both Android EncryptedSharedPreferences
 * and pure JVM unit tests can share identical serialization & queue transition logic.
 */
interface OfflineDraftPersistence {
    fun readJson(): String?
    fun writeJson(json: String)
}

class EncryptedOfflineDraftPersistence(private val appContext: Context) : OfflineDraftPersistence {
    private val prefs: SharedPreferences by lazy { createEncryptedPrefs(appContext) }

    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        return try {
            buildEncryptedPrefs(context)
        } catch (_: GeneralSecurityException) {
            context.deleteSharedPreferences(PREFS_NAME)
            buildEncryptedPrefs(context)
        } catch (_: Exception) {
            context.deleteSharedPreferences(PREFS_NAME)
            buildEncryptedPrefs(context)
        }
    }

    private fun buildEncryptedPrefs(context: Context): SharedPreferences {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        return EncryptedSharedPreferences.create(
            context,
            PREFS_NAME,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    override fun readJson(): String? = prefs.getString(KEY_DRAFTS_JSON, null)

    override fun writeJson(json: String) {
        prefs.edit().putString(KEY_DRAFTS_JSON, json).apply()
    }

    companion object {
        private const val PREFS_NAME = "civicfix_offline_drafts_secure"
        private const val KEY_DRAFTS_JSON = "offline_drafts_json"
    }
}

/**
 * Feature 13: Local encrypted store for offline complaint drafts & photo copies.
 * Preserves drafts safely across app restarts without introducing Room/SQLite.
 */
class OfflineDraftStore(
    private val persistence: OfflineDraftPersistence,
    private val photoDir: File? = null
) {
    private val moshi: Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    private val envelopeAdapter = moshi.adapter(OfflineDraftEnvelope::class.java)

    @Synchronized
    fun getAllDrafts(): List<OfflineComplaintDraft> {
        val raw = persistence.readJson()?.takeIf { it.isNotBlank() } ?: return emptyList()
        return runCatching {
            envelopeAdapter.fromJson(raw)?.drafts.orEmpty()
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun getPendingCount(): Int = getAllDrafts().count { it.isSyncable }

    @Synchronized
    fun getById(clientRequestId: String): OfflineComplaintDraft? =
        getAllDrafts().firstOrNull { it.clientRequestId == clientRequestId }

    @Synchronized
    fun saveDraft(draft: OfflineComplaintDraft): OfflineComplaintDraft {
        val current = getAllDrafts().toMutableList()
        val idx = current.indexOfFirst { it.clientRequestId == draft.clientRequestId }
        val updated = draft.copy(updatedAtIso = nowIso())
        if (idx >= 0) {
            current[idx] = updated
        } else {
            current.add(0, updated)
        }
        persistList(current)
        return updated
    }

    @Synchronized
    fun createAndSaveDraft(
        categoryId: Int,
        categoryName: String,
        title: String,
        description: String,
        latitude: Double,
        longitude: Double,
        address: String,
        locality: String?,
        isPublic: Boolean,
        sourcePhotoFile: File?,
        aiAnalysisId: Int?,
        initialStatus: OfflineDraftStatus = OfflineDraftStatus.PENDING_SYNC,
        clientRequestId: String = UUID.randomUUID().toString(),
        originalLanguage: String? = null,
        jurisdictionId: Int? = null,
        voiceDraftId: Int? = null
    ): OfflineComplaintDraft {
        val storedPhotoPath = persistPhotoCopy(clientRequestId, sourcePhotoFile)
        val now = nowIso()
        val draft = OfflineComplaintDraft(
            clientRequestId = clientRequestId,
            categoryId = categoryId,
            categoryName = categoryName,
            title = title.trim(),
            description = description.trim(),
            latitude = latitude,
            longitude = longitude,
            address = address.trim(),
            locality = locality?.trim()?.takeIf { it.isNotEmpty() },
            isPublic = isPublic,
            localPhotoPath = storedPhotoPath,
            aiAnalysisId = aiAnalysisId,
            status = initialStatus.name,
            createdAtIso = now,
            updatedAtIso = now,
            originalLanguage = originalLanguage,
            jurisdictionId = jurisdictionId,
            voiceDraftId = voiceDraftId
        )
        return saveDraft(draft)
    }

    @Synchronized
    fun updateStatus(
        clientRequestId: String,
        status: OfflineDraftStatus,
        lastError: String? = null,
        submittedIssueId: Int? = null,
        submittedReference: String? = null,
        markAttempted: Boolean = false
    ): OfflineComplaintDraft? {
        val current = getAllDrafts().toMutableList()
        val idx = current.indexOfFirst { it.clientRequestId == clientRequestId }
        if (idx < 0) return null
        val existing = current[idx]
        val now = nowIso()
        val updated = existing.copy(
            status = status.name,
            updatedAtIso = now,
            lastAttemptAtIso = if (markAttempted) now else existing.lastAttemptAtIso,
            lastError = lastError,
            submittedIssueId = submittedIssueId ?: existing.submittedIssueId,
            submittedReference = submittedReference ?: existing.submittedReference
        )
        current[idx] = updated
        persistList(current)
        return updated
    }

    /**
     * Recovers drafts stuck in SYNCING state (e.g., if process died mid-request) back to FAILED
     * so the citizen can inspect/retry safely without leaving orphaned spinner rows.
     */
    @Synchronized
    fun recoverInterruptedSyncs(): Int {
        val current = getAllDrafts()
        var recovered = 0
        val next = current.map { draft ->
            if (draft.parsedStatus == OfflineDraftStatus.SYNCING) {
                recovered++
                draft.copy(
                    status = OfflineDraftStatus.FAILED.name,
                    lastError = draft.lastError ?: "Previous sync was interrupted before server confirmation. Tap Retry to verify and submit.",
                    updatedAtIso = nowIso()
                )
            } else {
                draft
            }
        }
        if (recovered > 0) persistList(next)
        return recovered
    }

    @Synchronized
    fun deleteDraft(clientRequestId: String): Boolean {
        val current = getAllDrafts().toMutableList()
        val target = current.firstOrNull { it.clientRequestId == clientRequestId } ?: return false
        target.localPhotoPath?.let { path ->
            runCatching { File(path).delete() }
        }
        current.removeAll { it.clientRequestId == clientRequestId }
        persistList(current)
        return true
    }

    @Synchronized
    fun clearSubmittedDrafts(): Int {
        val current = getAllDrafts()
        val toRemove = current.filter { it.parsedStatus == OfflineDraftStatus.SUBMITTED }
        toRemove.forEach { d ->
            d.localPhotoPath?.let { runCatching { File(it).delete() } }
        }
        persistList(current.filterNot { it.parsedStatus == OfflineDraftStatus.SUBMITTED })
        return toRemove.size
    }

    private fun persistPhotoCopy(clientRequestId: String, sourceFile: File?): String? {
        if (sourceFile == null || !sourceFile.exists() || sourceFile.length() <= 0L) return null
        val dir = photoDir ?: return sourceFile.absolutePath
        return runCatching {
            if (!dir.exists()) dir.mkdirs()
            val dest = File(dir, "draft_${clientRequestId}.jpg")
            sourceFile.copyTo(dest, overwrite = true)
            dest.absolutePath
        }.getOrNull()
    }

    private fun persistList(drafts: List<OfflineComplaintDraft>) {
        val json = envelopeAdapter.toJson(OfflineDraftEnvelope(drafts = drafts))
        persistence.writeJson(json)
    }

    companion object {
        fun forContext(context: Context): OfflineDraftStore {
            val appCtx = context.applicationContext
            val photoDir = File(appCtx.filesDir, "offline_drafts")
            return OfflineDraftStore(
                persistence = EncryptedOfflineDraftPersistence(appCtx),
                photoDir = photoDir
            )
        }

        fun nowIso(): String {
            val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            sdf.timeZone = TimeZone.getTimeZone("UTC")
            return sdf.format(Date())
        }
    }
}
