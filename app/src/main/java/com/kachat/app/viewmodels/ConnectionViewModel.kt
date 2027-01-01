package com.kachat.app.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kachat.app.repository.AppSettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import javax.inject.Inject

/** How long the pool must stay empty before the dot is allowed to turn red. */
private const val DISCONNECT_GRACE_MS = 8_000L

/** How often Connection Status re-reads the indexer's state (iOS: with the node list, every 2 s). */
private const val INDEXER_STATE_POLL_MS = 2_000L

enum class ConnectionStatus {
    CONNECTED, DEGRADED, DISCONNECTED
}

/**
 * Pure threshold logic, extracted so it's directly unit-testable without needing
 * a real NodePoolManager/AppSettingsRepository — see ConnectionViewModel.status.
 * Same latency threshold as [deriveDotColorHex] (which derives from this) so the
 * "Status"/"Pool Health" text on screen can never say something that contradicts
 * the dot's color: red whenever there's no active node at all (regardless of
 * latency), otherwise green under 300ms and orange at 300ms or above.
 */
internal fun deriveConnectionStatus(
    activeNodes: List<NodeInfo>,
    /** Red is reserved for SUSTAINED disconnection: an empty pool during startup probing,
     *  failover, or a WiFi-cellular handoff reads DEGRADED (orange) until the emptiness has
     *  persisted past the grace window. Defaults true so direct calls keep the strict
     *  "empty means disconnected" semantics the unit tests pin. */
    disconnectedGraceElapsed: Boolean = true,
): ConnectionStatus {
    val bestLatencyMs = activeNodes.firstOrNull()?.latency?.removeSuffix("ms")?.toIntOrNull()
    return when {
        activeNodes.isEmpty() || bestLatencyMs == null ->
            if (disconnectedGraceElapsed) ConnectionStatus.DISCONNECTED else ConnectionStatus.DEGRADED
        bestLatencyMs < 300 -> ConnectionStatus.CONNECTED
        else -> ConnectionStatus.DEGRADED
    }
}

internal fun dotColorHexFor(status: ConnectionStatus): Long = when (status) {
    ConnectionStatus.CONNECTED -> 0xFF4CD964
    ConnectionStatus.DEGRADED -> 0xFFF39C12
    ConnectionStatus.DISCONNECTED -> 0xFFFF3B30
}

/** What the dot on Settings' Connection Status row shows, in words (iOS 3c319357 `ConnectionStatusRow.stateKey`): orange
 *  is Connecting until there is a node, then Degraded, as the page itself says of a slow one. */
internal fun connectionStatusWordRes(status: ConnectionStatus, hasNode: Boolean): Int = when (status) {
    ConnectionStatus.CONNECTED -> com.kachat.app.R.string.connected
    ConnectionStatus.DEGRADED -> if (hasNode) com.kachat.app.R.string.degraded else com.kachat.app.R.string.s57_connecting
    ConnectionStatus.DISCONNECTED -> com.kachat.app.R.string.disconnected
}

/** Connection dot color — delegates to [deriveConnectionStatus] so it can never diverge from the status text. */
internal fun deriveDotColorHex(activeNodes: List<NodeInfo>, disconnectedGraceElapsed: Boolean = true): Long =
    dotColorHexFor(deriveConnectionStatus(activeNodes, disconnectedGraceElapsed))

/** Connection Status's Push Notifications row (iOS 1c54aa68 `pushStatusRows`). [reason]: why it's failing. */
data class PushRowStatus(val state: State, val reason: String? = null) {
    enum class State { REGISTERED, FAILING, NOT_REGISTERED }
}

/** Registered while push is active; Failing, with the reason, when the last registration failed; else Not
 *  Registered. Pure, for the tests. */
internal fun pushRowStatus(active: Boolean, diagnostics: com.kachat.app.services.PushState.PushDiagnostics): PushRowStatus {
    if (active) return PushRowStatus(PushRowStatus.State.REGISTERED)
    val reason = diagnostics.lastError?.trim()?.takeIf { it.isNotEmpty() }
    val failedRegistration = diagnostics.lastAttemptSucceeded == false && diagnostics.lastAction?.startsWith("register") == true
    return if (failedRegistration && reason != null) PushRowStatus(PushRowStatus.State.FAILING, reason)
    else PushRowStatus(PushRowStatus.State.NOT_REGISTERED)
}

data class NodeInfo(
    val ip: String,
    val type: String, // Seed, Manual
    val latency: String,
    val daaScore: String,
    val status: String, // Active, Quarantined, Suspect, Candidate
    val color: Long // Hex color for status
)

@HiltViewModel
class ConnectionViewModel @Inject constructor(
    private val settings: AppSettingsRepository,
    private val nodePoolManager: com.kachat.app.services.NodePoolManager,
    private val networkService: com.kachat.app.services.NetworkService,
    private val pushState: com.kachat.app.services.PushState,
    private val pushRegistrationManager: dagger.Lazy<com.kachat.app.services.PushRegistrationManager>,
    private val kachatRegistry: dagger.Lazy<com.kachat.app.services.kachatnames.KachatNamesRegistry>,
) : ViewModel() {

    /** A pinned node K can't use (a ws:// node on a public host), for Connection Status's Pinned Node: Not Used row
     *  (iOS 1c54aa68, audit 2026-12-10-5 M13). */
    val unusablePinnedNode: StateFlow<String?> = nodePoolManager.unusablePinnedNode

    /** Push registration's state for Connection Status (iOS 1c54aa68 `pushStatusRows`, audit 2026-12-10-5 L6): null
     *  while K's notifications are off, when the row isn't shown; Not Registered on a network with no push service. */
    val pushStatus: StateFlow<PushRowStatus?> = combine(
        settings.notificationsEnabled, pushState.pushActive, pushState.diagnostics,
    ) { enabled, active, diagnostics ->
        if (!enabled) null else pushRowStatus(active, diagnostics)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _isRetryingPush = MutableStateFlow(false)
    val isRetryingPush: StateFlow<Boolean> = _isRetryingPush.asStateFlow()

    /** Connection Status's Retry under a failing push registration: registers again now and waits for the answer. */
    fun retryPushRegistration() {
        if (_isRetryingPush.value) return
        _isRetryingPush.value = true
        viewModelScope.launch {
            try {
                pushRegistrationManager.get().registerAndWait()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // the failure is in the diagnostics the row shows
            } finally {
                _isRetryingPush.value = false
            }
        }
    }

    val activeNodes: StateFlow<List<NodeInfo>> = nodePoolManager.activeNodes
    val allNodes: StateFlow<List<NodeInfo>> = nodePoolManager.allNodes

    /** True when probing has concluded no Kaspa gRPC node is reachable at all on this network
     *  (port blocked, poisoned DNS with dead seeds, or no uplink) — drives the honest
     *  explanation on the connection status screen. See NodePoolManager.nodeConnectionsBlocked. */
    val nodeConnectionsBlocked: StateFlow<Boolean> = nodePoolManager.nodeConnectionsBlocked

    /** True while public wss nodes stand in for gRPC nodes that can't be reached (iOS 961fc05a
     *  `NodePoolService.usingPublicFallback`): Connection Status says so under the protocol. */
    val usingPublicFallback: StateFlow<Boolean> = nodePoolManager.usingPublicFallback

    /** The node requests go to now (iOS `primaryEndpoint`), for the protocol and node rows. */
    val primaryAddress: StateFlow<String?> = nodePoolManager.primaryAddress

    /** Wall-clock ms when the active-node list last became empty; null while any node is
     *  active. Tracked by an always-live collector, NOT inside the WhileSubscribed pipelines,
     *  so leaving and re-entering a screen can never reset the disconnection stopwatch. */
    private val emptySinceMs = MutableStateFlow<Long?>(
        if (nodePoolManager.activeNodes.value.isEmpty()) System.currentTimeMillis() else null
    )

    init {
        viewModelScope.launch {
            nodePoolManager.activeNodes.collect { nodes ->
                emptySinceMs.value =
                    if (nodes.isEmpty()) (emptySinceMs.value ?: System.currentTimeMillis()) else null
            }
        }
    }

    /** Emits the graced status: orange immediately when the pool empties (startup probing,
     *  failover, network handoff), red only once the emptiness has persisted for the grace
     *  window - the dot must never show red unless the user is truly disconnected. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private fun statusFlow(): Flow<ConnectionStatus> =
        combine(activeNodes, emptySinceMs) { nodes, since -> nodes to since }
            .transformLatest { (nodes, since) ->
                val elapsedMs = since?.let { System.currentTimeMillis() - it }
                val graceElapsed = elapsedMs != null && elapsedMs >= DISCONNECT_GRACE_MS
                emit(deriveConnectionStatus(nodes, graceElapsed))
                if (since != null && !graceElapsed) {
                    delay(DISCONNECT_GRACE_MS - (elapsedMs ?: 0L))
                    emit(deriveConnectionStatus(nodes, disconnectedGraceElapsed = true))
                }
            }

    private fun initialGracedStatus(): ConnectionStatus {
        val since = emptySinceMs.value
        val graceElapsed = since != null && System.currentTimeMillis() - since >= DISCONNECT_GRACE_MS
        return deriveConnectionStatus(nodePoolManager.activeNodes.value, graceElapsed)
    }

    /** Real status derived from the live node pool — no more hardcoded CONNECTED. */
    val status: StateFlow<ConnectionStatus> = statusFlow()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), initialGracedStatus())

    /**
     * The message indexer's state for Connection Status's Indexer Status row (iOS 8cb4c88e): null
     * ("Checking…") until the first read, then read every 2 s while the screen shows it, with one
     * probe ([com.kachat.app.services.probeIndexer]) as it opens so the row says how the indexer is now, not how it was. The
     * request goes through the indexer client, so its answer counts in [IndexerHealth] like any
     * other. Restarts (and asks again) each time the screen opens.
     */
    val indexerState: StateFlow<com.kachat.app.services.IndexerHealth.ConnectionState?> = kotlinx.coroutines.flow.channelFlow {
        fun read() = com.kachat.app.services.IndexerHealth.connectionState(indexerConfigured = networkService.indexerApi.value != null)
        send(read())
        launch {
            checkIndexerNow()
            send(read())
        }
        while (true) {
            delay(INDEXER_STATE_POLL_MS)
            send(read())
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(stopTimeoutMillis = 0, replayExpirationMillis = 0), null)

    /** One cheap request (iOS `KasiaAPIClient.checkIndexerNow`); nothing when no indexer is set. */
    private suspend fun checkIndexerNow() {
        val api = networkService.indexerApi.value ?: return
        try {
            // `/metrics`, then `/stats` and `/broadcast-channels` when it answers with an HTTP
            // error (iOS 46bde0ad `probeIndexer`, audit 2026-12-01-3 U1)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.kachat.app.services.probeIndexer { path, step -> api.probe(path, step) }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            // the indexer client's interceptor has already counted it
        }
    }

    /** Connection dot color: green under 300ms, orange at 300ms+, red only after sustained disconnection. */
    val dotColorHex: StateFlow<Long> = statusFlow()
        .map(::dotColorHexFor)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), dotColorHexFor(initialGracedStatus()))

    /** Real "Xs/Xm/Xh ago" string, ticking every second, sourced from the pool's most recent successful probe. */
    val lastSyncAt: StateFlow<String> = flow {
        while (true) {
            val ts = nodePoolManager.lastSuccessAt()
            // In the app's language: "Never" and the abbreviated "40m ago" iOS's
            // RelativeDateTimeFormatter (.abbreviated, CLDR's narrow form) writes (iOS 5d9bb760, audit 2026-12-01 L32).
            emit(if (ts == null) neverText() else lastSyncAgoText((System.currentTimeMillis() - ts) / 1000))
            delay(1000)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), neverText())

    private fun neverText(): String =
        try { com.kachat.app.util.tr(com.kachat.app.R.string.ui_never) } catch (e: Exception) { "Never" }

    private fun lastSyncAgoText(secondsAgo: Long): String {
        val seconds = secondsAgo.coerceAtLeast(0)
        val (amount, unit) = when {
            seconds < 60 -> seconds to android.icu.text.RelativeDateTimeFormatter.RelativeUnit.SECONDS
            seconds < 3600 -> seconds / 60 to android.icu.text.RelativeDateTimeFormatter.RelativeUnit.MINUTES
            seconds < 86_400 -> seconds / 3600 to android.icu.text.RelativeDateTimeFormatter.RelativeUnit.HOURS
            else -> seconds / 86_400 to android.icu.text.RelativeDateTimeFormatter.RelativeUnit.DAYS
        }
        return try {
            android.icu.text.RelativeDateTimeFormatter.getInstance(
                android.icu.util.ULocale.forLocale(com.kachat.app.util.AppText.locale),
                null,
                android.icu.text.RelativeDateTimeFormatter.Style.NARROW,
                android.icu.text.DisplayContext.CAPITALIZATION_NONE,
            ).format(amount.toDouble(), android.icu.text.RelativeDateTimeFormatter.Direction.LAST, unit)
        } catch (e: Exception) {
            "${seconds}s ago"
        }
    }

    val network: StateFlow<String> = settings.network.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), "Mainnet")
    // Connection Settings shows the Testnet switch's network's values: after a switch they are
    // the chosen network's, which the app connects with from the next launch (iOS e6f664f). The
    // running app keeps using its own network's until then (AppSettingsRepository).
    val indexerUrl: StateFlow<String> = settings.selectedIndexerUrl.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), "")
    val kachatNamesIndexerUrl: StateFlow<String> = settings.selectedKachatNamesIndexerUrl.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), "")
    val kaspaRestApiUrl: StateFlow<String> = settings.selectedKaspaRestUrl.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), "")
    /** The indexer the running app is connected to, for the connection status screen. */
    val runningIndexerUrl: StateFlow<String> = settings.indexerUrl.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), "")
    /** The push service the running app registers with, for the same screen. */
    val runningPushIndexerUrl: StateFlow<String> = settings.pushIndexerUrl.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), "")
    val pushIndexerUrl: StateFlow<String> = settings.selectedPushIndexerUrl.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), "")
    val trustedNodeAddress: StateFlow<String> = settings.selectedTrustedNodeAddress.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), "")
    /**
     * True when node selection is AUTOMATIC (no pinned node, the pool discovers and picks),
     * false when pinned to a specific node (the shipped default or the user's own) - see
     * [AppSettingsRepository.trustedNodeAddress]: blank means discovery, non-blank means pinned.
     * Null until the stored value has actually been read, so the connection status screen can
     * keep pool-only sections hidden for that first frame instead of flashing them at a pinned
     * user (or vice versa) while DataStore loads.
     */
    // The running pool's selection (the status screen describes the live pool).
    val nodeSelectionIsAutomatic: StateFlow<Boolean?> = settings.trustedNodeAddress
        .map { it.trim().isBlank() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val savedNodeAddresses: StateFlow<List<com.kachat.app.models.SavedNodeAddress>> =
        settings.selectedSavedNodeAddresses.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), emptyList())

    /** Opt-in per-request HTTP logging (Diagnostics section), default OFF. */
    val verboseApiLogging: StateFlow<Boolean> =
        settings.verboseApiLogging.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** Settings > Connection > Testnet: only records the choice; the switch, with each network's
     *  own connection settings, happens at the next launch (iOS `SettingsViewModel.switchNetwork(to:)`,
     *  e6f664f). Choosing the running network again cancels it. */
    fun switchNetwork(to: com.kachat.app.util.KaspaNetwork.Type) { viewModelScope.launch { settings.switchNetwork(to) } }
    /** Connection Settings' Save: the server addresses, each with https:// in front (iOS `saveSettings`). A new names indexer is
     *  checked right away, not at the next stale refresh, so names show from it as soon as Save is tapped. */
    fun saveConnectionUrls(urls: com.kachat.app.repository.ConnectionUrls) {
        viewModelScope.launch {
            val before = settings.kachatNamesIndexerUrl.first()
            settings.setConnectionUrls(urls.normalized())
            if (settings.kachatNamesIndexerUrl.first() == before) return@launch
            try {
                kachatRegistry.get().refresh()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("ConnectionViewModel", "Names couldn't be read from the new indexer", e)
            }
        }
    }

    fun setTrustedNodeAddress(value: String) { viewModelScope.launch { settings.setTrustedNodeAddress(value) } }
    fun setVerboseApiLogging(value: Boolean) { viewModelScope.launch { settings.setVerboseApiLogging(value) } }
    fun addSavedNodeAddress(label: String, address: String) {
        viewModelScope.launch {
            settings.addSavedNodeAddress(com.kachat.app.models.SavedNodeAddress(label = label, address = address))
        }
    }
    fun removeSavedNodeAddress(id: String) { viewModelScope.launch { settings.removeSavedNodeAddress(id) } }

    // iOS ConnectionStatusDetailView: Refresh Pool and Reconnect each spin in their row while
    // they run, and every pool action is disabled until both are done.
    private val _isRefreshingPool = MutableStateFlow(false)
    val isRefreshingPool: StateFlow<Boolean> = _isRefreshingPool.asStateFlow()
    private val _isReconnecting = MutableStateFlow(false)
    val isReconnecting: StateFlow<Boolean> = _isReconnecting.asStateFlow()

    private fun poolBusy() = _isRefreshingPool.value || _isReconnecting.value

    fun refreshPool() {
        if (poolBusy()) return
        _isRefreshingPool.value = true
        viewModelScope.launch {
            try { nodePoolManager.refreshNow().join() } finally { _isRefreshingPool.value = false }
        }
    }

    /** "Clear" in the confirmation: the pool is emptied, then the app reconnects (iOS clears, then
     *  runs its Reconnect, whose spinner shows meanwhile). */
    fun clearPool() {
        if (poolBusy()) return
        _isReconnecting.value = true
        viewModelScope.launch {
            try { nodePoolManager.clearPool().join() } finally { _isReconnecting.value = false }
        }
    }

    fun reconnect() {
        if (poolBusy()) return
        _isReconnecting.value = true
        viewModelScope.launch {
            try { nodePoolManager.reconnect().join() } finally { _isReconnecting.value = false }
        }
    }
    fun addManualEndpoint(address: String) { nodePoolManager.addManualEndpoint(address) }
}
