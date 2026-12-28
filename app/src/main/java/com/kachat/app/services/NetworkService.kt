package com.kachat.app.services

import android.util.Log
import com.kachat.app.repository.AppSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class NetworkService @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val settings: AppSettingsRepository,
    private val okHttpClient: OkHttpClient
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _kaspaRestApi = MutableStateFlow<KaspaRestApi?>(null)
    val kaspaRestApi: StateFlow<KaspaRestApi?> = _kaspaRestApi

    private val _indexerApi = MutableStateFlow<KasiaIndexerApi?>(null)
    val indexerApi: StateFlow<KasiaIndexerApi?> = _indexerApi

    // Push registration lives on the same host as the indexer (indexer.kachat.app).
    private val _pushApi = MutableStateFlow<PushApi?>(null)
    val pushApi: StateFlow<PushApi?> = _pushApi

    // Declared before init: the settings observers build the clients with it right away.
    private val restGson = com.google.gson.GsonBuilder()
        .registerTypeAdapterFactory(com.kachat.app.util.UtxoMath.RestUtxoGuard)
        .create()

    /** Every answer from the indexer counts toward or against an outage ([IndexerHealth]). */
    private val indexerClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .addInterceptor(IndexerHealthInterceptor(::networkIsOnline, ::networkIsMetered) { lastNetworkChangeAtMs })
            .build()
    }

    /** When the phone last changed network: a timeout just after is the handoff, not the indexer
     *  (audit 2026-11-27 R8). */
    @Volatile private var lastNetworkChangeAtMs = 0L
    @Volatile private var lastNetwork: android.net.Network? = null

    /** The REST URL [kaspaRestApi] was built for, so a history page's retry can build its own. */
    @Volatile private var kaspaRestUrl: String? = null

    /** A history page's first try: the shared connection pool, 10 s idle (iOS 9e6d97bf). */
    private val historyFirstTryClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .connectTimeout(HISTORY_FIRST_TRY_TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(HISTORY_FIRST_TRY_TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(HISTORY_FIRST_TRY_TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
    @Volatile private var historyFirstTryApi: KaspaRestApi? = null

    /** `addresses/active`'s own client (iOS 47463893 `AddressActivityService.timeout`): testnet's server takes 13 to 27
     *  seconds over 100 different addresses, mainnet's about 1, so a stalled request is given up on after 45 s on
     *  testnet and 20 s on mainnet - on testnet the shared client's 30 s ended good answers and sent Discover to
     *  its slow fallback sweep. */
    private val addressActivityClient: OkHttpClient by lazy {
        val seconds = if (com.kachat.app.util.KaspaNetwork.isTestnet) ADDRESS_ACTIVITY_TESTNET_TIMEOUT_S else ADDRESS_ACTIVITY_MAINNET_TIMEOUT_S
        okHttpClient.newBuilder()
            .readTimeout(seconds, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(seconds, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
    @Volatile private var addressActivityApi: KaspaRestApi? = null

    /** The REST API for `addresses/active` ([AddressActivityService]), on [addressActivityClient]; null before the
     *  REST URL has loaded. */
    fun addressActivityApi(): KaspaRestApi? = addressActivityApi ?: _kaspaRestApi.value

    /** The Explorer's server, made once ([secondHistoryApi]). */
    private val explorerHistoryApi: KaspaRestApi? by lazy {
        createApi<KaspaRestApi>(com.kachat.app.services.explorer.ExplorerApi.serverUrl())
    }

    /** A second server to ask an address's history of (iOS f4e704f4 `freshAddressUsedState`): the Explorer's, when K's own
     *  address is the one set. Never past a server someone chose: theirs again then. */
    fun secondHistoryApi(): KaspaRestApi? {
        val builtIn = AppSettingsRepository.defaultKaspaRestUrl(com.kachat.app.util.KaspaNetwork.launch)
        val isBuiltIn = kaspaRestUrl?.trim()?.trimEnd('/') == builtIn.trim().trimEnd('/')
        return if (isBuiltIn) explorerHistoryApi else _kaspaRestApi.value
    }

    /** One try of a history page: [api], and [close] once the try is over. */
    class HistoryPageApi(val api: KaspaRestApi, private val ownPool: okhttp3.ConnectionPool?) {
        fun close() { ownPool?.evictAll() }
    }

    /**
     * The REST API for try [attempt] of one address-history page (iOS 9e6d97bf
     * `fetchFullTransactionsResult`): the first try on the shared connection, 10 s idle; a retry
     * on a connection of its own, 20 s, dropped after. A pooled HTTP/2 connection that died
     * quietly (the phone slept, the network changed) held every try until its timeout, and only a
     * force close brought history back. Null before the REST URL has loaded.
     */
    fun historyPageApi(attempt: Int): HistoryPageApi? {
        if (attempt == 0) {
            val api = historyFirstTryApi ?: _kaspaRestApi.value ?: return null
            return HistoryPageApi(api, null)
        }
        val url = kaspaRestUrl ?: return _kaspaRestApi.value?.let { HistoryPageApi(it, null) }
        val pool = okhttp3.ConnectionPool()
        val client = okHttpClient.newBuilder()
            .connectionPool(pool)
            .connectTimeout(HISTORY_RETRY_TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(HISTORY_RETRY_TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS)
            .writeTimeout(HISTORY_RETRY_TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val api = createApi<KaspaRestApi>(url, client) ?: return _kaspaRestApi.value?.let { HistoryPageApi(it, null) }
        return HistoryPageApi(api, pool)
    }

    /** One history page ([HistoryPages]), null when no try got it. [waitsForLimit] false: for a caller with another way to
     *  know, which a minute's wait for the server's allowance would only hold up (iOS 9eb1c52b). */
    suspend fun <T : Any> historyPage(waitsForLimit: Boolean = true, read: suspend (KaspaRestApi) -> T): T? =
        HistoryPages.page("${kaspaRestUrl?.trim()?.trimEnd('/')} $lastNetworkChangeAtMs", waitsForLimit, ::historyPageApi, read = read)

    /** An address's history on the Kaspa REST API, for what is read from the chain while the
     *  indexer is down (iOS 4f8e14bb). */
    val chainHistory = ChainHistoryReader { _kaspaRestApi.value }

    init {
        IndexerHealth.init(context)
        watchNetworkChanges()
        observeSettings()
    }

    private fun watchNetworkChanges() {
        try {
            (context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager)
                ?.registerDefaultNetworkCallback(object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: android.net.Network) {
                        // The first answer is the network the app started on, not a change.
                        val previous = lastNetwork
                        lastNetwork = network
                        if (previous != null && previous != network) lastNetworkChangeAtMs = System.currentTimeMillis()
                    }

                    override fun onLost(network: android.net.Network) {
                        lastNetworkChangeAtMs = System.currentTimeMillis()
                    }
                })
        } catch (e: Exception) {
            Log.w("NetworkService", "Could not watch network changes: ${e.message}")
        }
    }

    /** Cellular or a metered hotspot: a timeout there may be the signal, not the indexer. */
    private fun networkIsMetered(): Boolean = try {
        (context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager)
            ?.isActiveNetworkMetered == true
    } catch (_: Exception) {
        false
    }

    /** A weak signal looks like a dead server: a phone with no connection says nothing about it. */
    private fun networkIsOnline(): Boolean = try {
        val connectivity = context.getSystemService(android.content.Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        connectivity == null || connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (_: Exception) {
        true
    }

    private fun observeSettings() {
        scope.launch {
            settings.kaspaRestUrl.collectLatest { url ->
                createApi<KaspaRestApi>(url)?.let {
                    historyFirstTryApi = createApi<KaspaRestApi>(url, historyFirstTryClient)
                    addressActivityApi = createApi<KaspaRestApi>(url, addressActivityClient)
                    kaspaRestUrl = url
                    _kaspaRestApi.value = it
                }
            }
        }
        scope.launch {
            settings.indexerUrl.collectLatest { url ->
                // Blank = no server (testnet has no KaChat indexers yet) - never keep the
                // other network's client.
                // A different indexer in Settings (or none) ends what was known about the old one.
                IndexerHealth.indexerChanged(url)
                if (url.isBlank()) {
                    _indexerApi.value = null
                } else {
                    createApi<KasiaIndexerApi>(url, indexerClient)?.let {
                        _indexerApi.value = ResilientIndexerApi(it, chainHistory, scope)
                    }
                }
            }
        }
        scope.launch {
            // Push registration has its own configurable host (mirrors iOS's pushIndexerURL),
            // defaulting to the same indexer.kachat.app.
            settings.pushIndexerUrl.collectLatest { url ->
                // Blank = no server (testnet has no KaChat indexers yet) - never keep the
                // other network's client.
                if (url.isBlank()) _pushApi.value = null else createApi<PushApi>(url)?.let { _pushApi.value = it }
            }
        }
    }

    /**
     * A malformed URL (e.g. mistyped in Connection Settings) must not crash the app —
     * this used to throw straight out of a background coroutine with no catch anywhere
     * above it. On invalid input, log and keep whatever API client was already active.
     */
    private inline fun <reified T> createApi(baseUrl: String, client: OkHttpClient = okHttpClient): T? {
        return try {
            val sanitizedUrl = if (baseUrl.endsWith("/")) baseUrl else "$baseUrl/"
            Retrofit.Builder()
                .baseUrl(sanitizedUrl)
                .client(client)
                // UTXO answers above the Kaspa supply are refused as they're decoded (iOS 283cd28, IOS-020)
                .addConverterFactory(GsonConverterFactory.create(restGson))
                .build()
                .create(T::class.java)
        } catch (e: Exception) {
            Log.w("NetworkService", "Invalid base URL, keeping previous API client: $baseUrl", e)
            null
        }
    }

    companion object {
        /** A history page's first try, on the shared connection (iOS 9e6d97bf). */
        const val HISTORY_FIRST_TRY_TIMEOUT_S = 10L
        /** A history page's retry, on a connection of its own (iOS 9e6d97bf). */
        const val HISTORY_RETRY_TIMEOUT_S = 20L
        /** `addresses/active` (iOS 47463893): see [addressActivityClient]. */
        const val ADDRESS_ACTIVITY_MAINNET_TIMEOUT_S = 20L
        const val ADDRESS_ACTIVITY_TESTNET_TIMEOUT_S = 45L
    }
}
