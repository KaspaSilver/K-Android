package com.kachat.app.di

import android.content.Context
import android.util.Log
import com.kachat.app.BuildConfig
import com.kachat.app.util.ApiLogging
import com.kachat.app.util.shortenAddresses
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.services.database.KaChatDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import com.kachat.app.services.CoinGeckoApi
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

// DataStore extension — creates a single instance per app. A settings file that can't be read
// (cut off by a crash or a full disk mid-write) starts over empty instead of every read throwing.
private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(
    name = "kachat_settings",
    corruptionHandler = androidx.datastore.core.handlers.ReplaceFileCorruptionHandler { emptyPreferences() },
)

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    /**
     * DataStore for app settings (network endpoints, preferences).
     * Replaces UserDefaults from iOS.
     */
    @Provides
    @Singleton
    fun provideDataStore(@ApplicationContext context: Context): DataStore<Preferences> {
        return context.dataStore
    }

    /**
     * App settings repository — wraps DataStore with typed accessors.
     */
    @Provides
    @Singleton
    fun provideAppSettingsRepository(dataStore: DataStore<Preferences>): AppSettingsRepository {
        return AppSettingsRepository(dataStore)
    }

    /**
     * Room database — local message and contact storage.
     * Equivalent to Core Data in the iOS app.
     */
    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): KaChatDatabase {
        return Room.databaseBuilder(
            context,
            KaChatDatabase::class.java,
            "kachat.db"
        )
            .addMigrations(*KaChatDatabase.ALL_MIGRATIONS)
            // Only the 1.0.x databases, from before the migrations above begin. A schema change with
            // no Migration must fail in testing, not silently wipe everyone's contacts and messages.
            .fallbackToDestructiveMigrationFrom(*(1..14).toList().toIntArray())
            .build()
    }

    /**
     * OkHttp client for REST API calls (Kaspa REST, Kasia Indexer, KNS API).
     * Phase 3 will add auth interceptors and node-failover logic.
     */
    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient {
        // Per-request success logging is deliberately absent: the chat sync loop fires a request
        // roughly every 2 seconds, so success lines are pure logcat noise. Two interceptors below:
        //
        // 1. An always-on line for failures (exceptions, non-2xx) and slow requests (> 2s, tagged
        //    SLOW) — the only per-request logging in normal operation, matching iOS.
        // 2. HttpLoggingInterceptor, gated behind the persisted "Verbose API Logging" toggle
        //    (Settings > Connection Settings > Diagnostics, default OFF — see ApiLogging).
        //    Request/response bodies include encrypted message payloads and signed transaction
        //    data — BODY level is only useful for local debugging and must never ship in a
        //    release build (logcat is readable by anything with log access on a rooted device,
        //    or captured in bug reports), so release verbose logging caps at BASIC (one line per
        //    request/response, no bodies).
        // Every line it writes goes through shortenAddresses: request URLs carry full addresses
        // (`/addresses/kaspa:…/balance`), and logcat goes out in the diagnostics export.
        val verboseLogger = HttpLoggingInterceptor(object : HttpLoggingInterceptor.Logger {
            override fun log(message: String) {
                Log.i(VERBOSE_LOG_TAG, shortenAddresses(message))
            }
        }).apply {
            level = if (BuildConfig.DEBUG) HttpLoggingInterceptor.Level.BODY else HttpLoggingInterceptor.Level.BASIC
            // BODY logs headers too: the credentials K sends (a basic auth, the ChangeNOW
            // key, a session cookie) show as ██ instead (audit 2026-12-07 L23).
            REDACTED_HTTP_HEADERS.forEach { redactHeader(it) }
        }
        return OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val request = chain.request()
                val startNs = System.nanoTime()
                val response = try {
                    chain.proceed(request)
                } catch (e: Exception) {
                    val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
                    Log.w(API_LOG_TAG, shortenAddresses("FAIL ${request.method} ${request.url} after ${elapsedMs}ms: $e"))
                    throw e
                }
                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000
                if (!response.isSuccessful) {
                    Log.w(API_LOG_TAG, shortenAddresses("HTTP ${response.code} ${request.method} ${request.url} in ${elapsedMs}ms"))
                } else if (elapsedMs > SLOW_REQUEST_THRESHOLD_MS) {
                    Log.w(API_LOG_TAG, shortenAddresses("SLOW ${request.method} ${request.url} took ${elapsedMs}ms"))
                }
                response
            }
            .addInterceptor { chain ->
                if (ApiLogging.verbose) verboseLogger.intercept(chain) else chain.proceed(chain.request())
            }
            // A rate-limited GET (HTTP 429) is retried once after the server's Retry-After,
            // when that's within a send's patience, instead of failing the caller outright. One that
            // asks for longer is handed back at once: a try before then only fails again, and a
            // history page waits it out itself (HistoryPages, iOS 9eb1c52b). The
            // same allowance iOS makes for its message fetches and price lookups. Reads only:
            // a POST (a transaction submit, a push registration) must not be replayed blind.
            .addInterceptor { chain ->
                val request = chain.request()
                val response = chain.proceed(request)
                if (response.code != 429 || request.method != "GET") return@addInterceptor response
                val retryAfterMs = response.header("Retry-After")?.trim()?.toLongOrNull()
                    ?.let { it * 1000L }
                    ?.coerceAtLeast(500L)
                    ?: DEFAULT_RATE_LIMIT_WAIT_MS
                if (retryAfterMs > MAX_RATE_LIMIT_WAIT_MS) return@addInterceptor response
                Log.w(API_LOG_TAG, shortenAddresses("HTTP 429 ${request.url} - retrying once in ${retryAfterMs}ms"))
                response.close()
                try {
                    Thread.sleep(retryAfterMs)
                } catch (e: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw java.io.InterruptedIOException("interrupted while waiting out a rate limit")
                }
                chain.proceed(request)
            }
            .build()
    }

    private const val API_LOG_TAG = "ApiLog"
    /** HttpLoggingInterceptor's own lines (its default logger writes under "okhttp.OkHttpClient"). */
    private const val VERBOSE_LOG_TAG = "okhttp.OkHttpClient"
    /** Headers verbose logging never prints (audit 2026-12-07 L23); HttpLoggingInterceptor matches them case-insensitively. */
    private val REDACTED_HTTP_HEADERS = listOf(
        "Authorization", "Proxy-Authorization", "Cookie", "Set-Cookie", "x-changenow-api-key",
    )

    /** How long a rate-limited GET waits before its one retry when the server gives no
     *  Retry-After, and the most it will honor when it does - a send cannot sit for a minute. */
    private const val DEFAULT_RATE_LIMIT_WAIT_MS = 2_000L
    private const val MAX_RATE_LIMIT_WAIT_MS = 5_000L

    /** Anything slower than this on a healthy endpoint is worth a line even on success. */
    private const val SLOW_REQUEST_THRESHOLD_MS = 2_000L

    @Provides
    @Singleton
    fun provideCoinGeckoApi(okHttpClient: OkHttpClient): CoinGeckoApi {
        return Retrofit.Builder()
            .baseUrl("https://api.coingecko.com/")
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(CoinGeckoApi::class.java)
    }

}
