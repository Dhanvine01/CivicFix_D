package com.example.network

import android.content.Context
import android.util.Log
import coil.ImageLoader
import com.example.BuildConfig
import com.example.models.ContributionLeaderboardAdapterFactory
import com.example.models.DepartmentLeaderboardAdapterFactory
import com.example.models.FlexibleBooleanMapAdapterFactory
import com.example.models.FlexibleStringListAdapterFactory
import com.example.models.IssueTimelineAdapterFactory
import com.example.models.JurisdictionsListAdapterFactory
import com.example.models.PredictiveHotspotsAdapterFactory
import com.example.models.WardDashboardAdapterFactory
import com.example.models.WrappedListOrArrayAdapterFactory
import com.example.utils.SessionManager
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.util.concurrent.TimeUnit

/**
 * Dynamic Retrofit, OkHttp, and authenticated Coil ImageLoader provider.
 * Rebuilds cleanly whenever the user updates the backend Server URL at runtime.
 */
object ApiClient {

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var sessionManager: SessionManager? = null

    @Volatile
    private var okHttpClient: OkHttpClient? = null

    @Volatile
    private var apiService: ApiService? = null

    @Volatile
    private var imageLoader: ImageLoader? = null

    @Volatile
    private var activeBaseUrl: String = ""

    internal fun createMoshi(): Moshi {
        return Moshi.Builder()
            .add(FlexibleBooleanMapAdapterFactory)
            .add(DepartmentLeaderboardAdapterFactory)
            .add(JurisdictionsListAdapterFactory)
            .add(WardDashboardAdapterFactory)
            .add(PredictiveHotspotsAdapterFactory)
            .add(IssueTimelineAdapterFactory)
            .add(ContributionLeaderboardAdapterFactory)
            .add(WrappedListOrArrayAdapterFactory)
            .add(FlexibleStringListAdapterFactory)
            .addLast(KotlinJsonAdapterFactory())
            .build()
    }

    private val moshi: Moshi by lazy { createMoshi() }

    fun init(context: Context, manager: SessionManager) {
        appContext = context.applicationContext
        sessionManager = manager
    }

    fun getSessionManager(): SessionManager {
        return requireNotNull(sessionManager) { "ApiClient.init() must be called in CivicFixApp" }
    }

    @Synchronized
    fun getOkHttpClient(): OkHttpClient {
        val existing = okHttpClient
        if (existing != null) return existing

        val manager = getSessionManager()
        val logging = createSanitizedLoggingInterceptor()

        val built = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(40, TimeUnit.SECONDS)
            .writeTimeout(35, TimeUnit.SECONDS)
            .addInterceptor(AuthInterceptor(manager))
            .addInterceptor(UnauthorizedInterceptor(manager))
            .addInterceptor(logging)
            .build()

        okHttpClient = built
        return built
    }

    @Synchronized
    fun getService(): ApiService {
        val currentUrl = getSessionManager().getBaseUrl()
        val existing = apiService
        if (existing != null && activeBaseUrl == currentUrl) {
            return existing
        }

        val retrofit = Retrofit.Builder()
            .baseUrl(currentUrl)
            .client(getOkHttpClient())
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()

        val created = retrofit.create(ApiService::class.java)
        activeBaseUrl = currentUrl
        apiService = created
        return created
    }

    /**
     * Builds a temporary Retrofit service targeting an unsaved candidate Base URL
     * so ServerSettingsActivity can verify GET /api/health before persisting it.
     */
    fun createTransientService(candidateRawUrl: String): ApiService {
        val normalized = SessionManager.normalizeBaseUrl(candidateRawUrl)
        val probeClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .addInterceptor(createSanitizedLoggingInterceptor())
            .build()

        return Retrofit.Builder()
            .baseUrl(normalized)
            .client(probeClient)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(ApiService::class.java)
    }

    private fun createSanitizedLoggingInterceptor(): HttpLoggingInterceptor {
        return HttpLoggingInterceptor { message ->
            if (BuildConfig.DEBUG) {
                runCatching { Log.d("CivicFixHttp", message) }
            }
        }.apply {
            // Level.BASIC logs only method, URL, status, timing & size — never headers, passwords, or JWT/API keys.
            level = if (BuildConfig.DEBUG) {
                HttpLoggingInterceptor.Level.BASIC
            } else {
                HttpLoggingInterceptor.Level.NONE
            }
            redactHeader("Authorization")
            redactHeader("Cookie")
            redactHeader("X-API-Key")
        }
    }

    /**
     * Authenticated Coil ImageLoader sharing our OkHttpClient + AuthInterceptor so
     * protected image requests (/api/issues/:id/image, /api/feed/issues/:id/image,
     * /api/issues/:id/evidence/:evidenceId/image) include Authorization: Bearer <jwt>.
     */
    @Synchronized
    fun getAuthenticatedImageLoader(): ImageLoader {
        val existing = imageLoader
        if (existing != null) return existing

        val context = requireNotNull(appContext) { "ApiClient.init() must be called in CivicFixApp" }
        val built = ImageLoader.Builder(context)
            .okHttpClient { getOkHttpClient() }
            .crossfade(true)
            .build()

        imageLoader = built
        return built
    }

    @Synchronized
    fun reset() {
        apiService = null
        activeBaseUrl = ""
    }
}
