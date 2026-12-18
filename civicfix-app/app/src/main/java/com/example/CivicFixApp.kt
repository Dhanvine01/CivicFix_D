package com.example

import android.app.Application
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.example.network.ApiClient
import com.example.utils.LocaleHelper
import com.example.utils.MapsSdkManager
import com.example.utils.SessionManager

/**
 * Application entry point initializing Keystore-backed SessionManager, saved app locale,
 * dynamic Retrofit ApiClient, Coil's global authenticated ImageLoader, and MapLibre Native.
 */
class CivicFixApp : Application(), ImageLoaderFactory {

    lateinit var sessionManager: SessionManager
        private set

    override fun onCreate() {
        super.onCreate()
        installCrashDiagnosticsHandler()
        sessionManager = SessionManager(this)
        sessionManager.applySavedTheme()
        LocaleHelper.applyLanguage(sessionManager.getAppLanguage())
        ApiClient.init(this, sessionManager)
        runCatching { MapsSdkManager.ensureInitialized(this) }
    }

    private fun installCrashDiagnosticsHandler() {
        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            // Logs thread & stack trace without touching SessionManager, tokens, or credentials
            Log.e(
                "CivicFixCrash",
                "Uncaught exception on thread=${thread.name}: ${throwable.javaClass.simpleName}",
                throwable
            )
            defaultHandler?.uncaughtException(thread, throwable)
        }
    }

    override fun newImageLoader(): ImageLoader {
        return ApiClient.getAuthenticatedImageLoader()
    }
}
