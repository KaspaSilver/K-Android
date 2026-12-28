package com.kachat.app.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.google.gson.Gson
import com.kachat.app.models.PendingKnsCommit
import com.kachat.app.util.KaspaNetwork
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Typed wrapper around DataStore<Preferences>.
 * Equivalent to AppSettings in the iOS app.
 *
 * Provides reactive Flows for all settings so the UI updates automatically.
 */
@Singleton
class AppSettingsRepository @Inject constructor(
    private val dataStore: DataStore<Preferences>
) {

    companion object {
        // Matches Screens.kt's QUICK_REACTION_EMOJIS / iOS's AppSettings.defaultQuickReactionEmojis.
        val DEFAULT_QUICK_REACTION_EMOJIS = listOf("👍", "❤️", "😂", "😮", "😢", "🙏")

        // Network
        val KEY_NETWORK          = stringPreferencesKey("network")           // "mainnet" | "testnet"
        val KEY_INDEXER_URL      = stringPreferencesKey("indexer_url")
        // No longer read or written: K reads no .kas names (2026-11-23, iOS 518fdc8c). Any value
        // an older build left in the DataStore is inert; the key stays declared so it is obvious
        // the name is taken rather than free to reuse.
        @Suppress("unused")
        val KEY_KNS_API_URL      = stringPreferencesKey("kns_api_url")
        val KEY_KASPA_REST_URL   = stringPreferencesKey("kaspa_rest_url")
        // Push-registration host (FCM device registration; mirrors iOS's pushIndexerURL). Same
        // domain by default, but configurable so push can point at a different indexer.
        val KEY_PUSH_INDEXER_URL = stringPreferencesKey("push_indexer_url")
        // Where .kachat names and profiles are read (Connection Settings > Domains; iOS
        // `kachatNamesIndexerURL`, 7abc06e). Its own field, apart from the message indexer, so a
        // names indexer can be run on its own. Unset = the message indexer, where names were read
        // before the field existed.
        val KEY_KACHAT_NAMES_INDEXER_URL = stringPreferencesKey("kachat_names_indexer_url")
        // Trestly's API (kusdt-open's coordinator): where kUSDT balances are looked up
        // (`/tokens?owner=`), each answer checked on the node (iOS 5b7c772c `trestlyAPIURL`).
        // KaChat only reads it; buying and swapping happen in KaPay. Unset/blank = the network's.
        val KEY_TRESTLY_API_URL = stringPreferencesKey("trestly_api_url")
        // A user-pinned "host:port" gRPC node - when non-blank, NodePoolManager stops
        // discovery (seeds/DNS/peer-gossip) entirely and only ever connects to this address,
        // Kaspium-style. Empty string = disabled (normal pool discovery).
        val KEY_TRUSTED_NODE_ADDRESS = stringPreferencesKey("trusted_node_address")
        // User-saved node addresses for quick copy/paste into the Kaspa Node field above -
        // Gson-encoded list, same pattern as KEY_PENDING_KNS_COMMIT below.
        val KEY_SAVED_NODE_ADDRESSES = stringPreferencesKey("saved_node_addresses")
        // NodePoolManager's persisted last-known-good gRPC nodes (comma-joined "host:port"
        // list, best-latency first). Written whenever the automatic-discovery pool has Active
        // nodes; read back on cold start and on a pinned->automatic switch so the pool dials
        // recently-proven nodes immediately instead of waiting on the hardcoded bootstrap
        // seeds (which go stale) or a fresh DNS-seed resolution.
        val KEY_KNOWN_GOOD_NODES = stringPreferencesKey("known_good_node_addresses")
        /** Testnet's own last-known-good list - one saved node list per network (iOS 8f98312). */
        val KEY_KNOWN_GOOD_NODES_TESTNET = stringPreferencesKey("known_good_node_addresses.testnet")
        /** The connection settings of the network NOT in use, kept while it is switched away
         *  from (iOS `AppSettings.connectionProfiles`). Gson [ConnectionProfile]. */
        fun connectionProfileKey(network: com.kachat.app.util.KaspaNetwork.Type) =
            stringPreferencesKey("connection_profile_" + network.raw)
        /** Which network's connection settings KEY_INDEXER_URL ... KEY_SAVED_NODE_ADDRESSES hold
         *  ("mainnet"/"testnet"). Unset (before the IOS-002 port) = the launch network's. */
        val KEY_CONNECTION_KEYS_NETWORK = stringPreferencesKey("connection_keys_network")

        // Defaults matching the iOS app
        const val DEFAULT_INDEXER_URL    = "https://indexer.kachat.app"
        // Superseded defaults, migrated away on read (see `indexerUrl` below): kasia.fyi is offline
        // and never ran the group-chat REST endpoints; kasia.wtf was the previous community default,
        // replaced by KaChat's own indexer, first at kachat.duckdns.org and now indexer.kachat.app.
        const val LEGACY_DEFAULT_INDEXER_URL = "https://indexer.kasia.fyi"
        const val LEGACY_DEFAULT_INDEXER_URL_KASIA_WTF = "https://indexer.kasia.wtf"
        /** KaChat's own indexer under its DuckDNS name, the default until it moved to
         *  indexer.kachat.app (2026-10-28). Moved forward by [replacingRetiredDefaultIndexer]. */
        const val LEGACY_DEFAULT_INDEXER_URL_DUCKDNS = "https://kachat.duckdns.org"

        /** A stored mainnet indexer URL with a superseded default (kasia.fyi, kasia.wtf, the
         *  DuckDNS name) moved to [DEFAULT_INDEXER_URL]; anything else - a custom indexer - is kept. */
        internal fun migratedIndexerUrl(stored: String): String {
            val normalized = stored.trim().trimEnd('/')
            if (normalized.equals(LEGACY_DEFAULT_INDEXER_URL, ignoreCase = true) ||
                normalized.equals(LEGACY_DEFAULT_INDEXER_URL_KASIA_WTF, ignoreCase = true)
            ) return DEFAULT_INDEXER_URL
            // The retired testnet default in a mainnet field clears like on testnet - and blank
            // on mainnet means the default.
            return replacingRetiredDefaultIndexer(stored).ifBlank { DEFAULT_INDEXER_URL }
        }

        /** An indexer, push or `.kachat` names URL still on a retired DuckDNS default moves on:
         *  the mainnet one to the current default, the testnet one to blank (testnet has no
         *  default). Anything else, a custom server included, is kept as it is. Case, trailing
         *  slashes and a missing https:// don't make a different host (iOS fc4aedb8
         *  `replacingRetiredDefaultIndexer`). */
        internal fun replacingRetiredDefaultIndexer(url: String): String {
            var normalized = url.trim().lowercase().trimEnd('/')
            if (normalized.isEmpty()) return url
            if (!normalized.contains("://")) normalized = "https://$normalized"
            return when (normalized) {
                LEGACY_DEFAULT_INDEXER_URL_DUCKDNS -> DEFAULT_INDEXER_URL
                LEGACY_TESTNET_INDEXER_URL -> ""
                else -> url
            }
        }
        const val DEFAULT_KASPA_REST_URL = "https://api.kaspa.org"
        /** Testnet-10 (Toccata covenants; the node pool's testnet seeds are on 16210). */
        const val DEFAULT_KASPA_TESTNET_REST_URL = "https://api-tn10.kaspa.org"
        /** Retired TN11 (503) - migrated forward on read (iOS a67a1c2). */
        const val LEGACY_DEFAULT_KASPA_TESTNET_REST_URL = "https://api-tn11.kaspa.org"
        /** The retired testnet-10 default. Testnet has no default indexer: its chat, push and
         *  `.kachat` names fields start blank (every indexer and push call is skipped then) until
         *  someone enters a server; a saved copy of this is cleared ([replacingRetiredDefaultIndexer]). */
        const val LEGACY_TESTNET_INDEXER_URL = "https://tnkachat.duckdns.org:7443"

        /** A stored testnet indexer URL: blank when unset, the retired defaults moved on. */
        internal fun testnetIndexerUrl(stored: String?): String =
            stored?.takeIf { it.isNotBlank() }?.let { replacingRetiredDefaultIndexer(it) } ?: ""

        fun defaultKaspaRestUrl(network: com.kachat.app.util.KaspaNetwork.Type) =
            if (network == com.kachat.app.util.KaspaNetwork.Type.MAINNET) DEFAULT_KASPA_REST_URL else DEFAULT_KASPA_TESTNET_REST_URL

        /** Trestly's own deployments (kusdt-open `wallet/extension/src/config/defaults.ts`; iOS
         *  `AppSettings.defaultTrestlyAPIURL(for:)`). */
        const val DEFAULT_TRESTLY_API_URL = "https://api.trestly.io/api/v1"
        const val DEFAULT_TRESTLY_TESTNET_API_URL = "https://testnet.trestly.io/api/v1"

        fun defaultTrestlyApiUrl(network: com.kachat.app.util.KaspaNetwork.Type) =
            if (network == com.kachat.app.util.KaspaNetwork.Type.MAINNET) DEFAULT_TRESTLY_API_URL else DEFAULT_TRESTLY_TESTNET_API_URL
        const val DEFAULT_PUSH_INDEXER_URL = DEFAULT_INDEXER_URL
        /**
         * Once deleted the DataStore keys of KaPosts, Public Chats and the post translator (they
         * left on 2026-10-24). Since iOS 148a5331 KaChat is the all-in-one app again and those are
         * back, so the pass deletes nothing: their keys are theirs to use. It only marks itself
         * done.
         */
        private val RETIRED_KEY_PREFIXES = emptyList<String>()
        private val KEY_RETIRED_FEATURES_CLEANED = booleanPreferencesKey("retired_features_cleaned_v1")

        /**
         * Once deleted the keys of the second cut (iOS d54ea87): the dock and Kaspa Hub layouts,
         * and Portfolio's and Swap's settings. Since iOS 148a5331 the dock, the Hub and Portfolio
         * are back, so it deletes only what stays retired: Swap's settings (iOS
         * `defaultsPrefixesV2 = ["kachat_swap_"]`; the old dock keys are left alone, as the new
         * dock's may match them). [removeRetiredFeatureKeys] runs it once.
         */
        private val RETIRED_KEY_PREFIXES_V2 = listOf("swap_")
        private val KEY_RETIRED_FEATURES_V2_CLEANED = booleanPreferencesKey("retired_features_cleaned_v2")

        /**
         * DataStore keys Simple Mode left behind (iOS eb2ccac): its on/off flag and the
         * "Who will use KaChat?" marker. [removeRetiredFeatureKeys] deletes them once.
         */
        private val RETIRED_KEY_PREFIXES_V3 = listOf("child_mode_enabled", "user_type_choice_state")
        private val KEY_RETIRED_FEATURES_V3_CLEANED = booleanPreferencesKey("retired_features_cleaned_v3")

        // KaChat ships pinned to Kaspium's public node out of the box, rather than defaulting
        // to full seed/DNS/peer-gossip discovery - the "Use Default" button in Connection
        // Settings resets back to this same address after a user has typed something else.
        // This is Kaspium's own default again (iOS 148a5331, owner's call 2026-11-21: Kaspium
        // moved back to it; a valid certificate, mainnet, synced, UTXO index on) - TLS-secured,
        // hence "grpcs://" (see KaspadConnection.kt's parseNodeAddress).
        const val DEFAULT_TRUSTED_NODE_ADDRESS = "grpcs://node.kaspium.io"

        /** Testnet-10's default (iOS c0c4ee64 `defaultTestnetNodeAddress`, owner 2026-12-14): a public kaspa.stream
         *  node over wRPC, as kaspa.stream's resolvers hand out. Before it, testnet scanned. */
        const val DEFAULT_TESTNET_NODE_ADDRESS = "wss://alpha-10.kaspa.stream/kaspa/testnet-10/wrpc/json"

        /** The network's default node: what Default (Recommended) picks in Connection Settings (iOS
         *  `defaultNodeAddress(for:)`). */
        fun defaultNodeAddress(network: com.kachat.app.util.KaspaNetwork.Type): String =
            if (network == com.kachat.app.util.KaspaNetwork.Type.MAINNET) DEFAULT_TRUSTED_NODE_ADDRESS else DEFAULT_TESTNET_NODE_ADDRESS

        /** Testnet kept from before it had a default node (scanning) takes the default, once (iOS c0c4ee64
         *  `kachat_tn10_default_node_v1`). */
        private val KEY_TN10_DEFAULT_NODE_APPLIED = booleanPreferencesKey("kachat_tn10_default_node_v1")

        /** Earlier defaults, moved to [DEFAULT_TRUSTED_NODE_ADDRESS] when read (iOS 148a5331
         *  `legacyDefaultTrustedNodeAddresses`): toccata.kaspium.io (Kaspium's stopgap while
         *  node.kaspium.io's certificate had expired) no longer answers. */
        private val LEGACY_DEFAULT_TRUSTED_NODE_ADDRESSES = setOf("grpcs://toccata.kaspium.io")

        /** A retired default node becomes today's; anything the person typed is kept (iOS
         *  148a5331 `replacingRetiredDefaultNode`). */
        fun replacingRetiredDefaultNode(address: String): String =
            if (address.trim().lowercase() in LEGACY_DEFAULT_TRUSTED_NODE_ADDRESSES) DEFAULT_TRUSTED_NODE_ADDRESS else address

        val KEY_ACTIVE_ADDRESS   = stringPreferencesKey("active_address")
        
        // How hard chat photos get compressed before sending — mirrors iOS's
        // `chatPhotoQualityPreset` setting. Only affects photos sent, not received.
        // Which block explorer website "Go to Explorer" links open in.
        val KEY_KASPA_EXPLORER = stringPreferencesKey("kaspa_explorer")
        /** A pick made since K's own Explorer became everyone's default (iOS
         *  `kachat_k_explorer_default_migrated`). */
        val KEY_K_EXPLORER_DEFAULT_MIGRATED = booleanPreferencesKey("k_explorer_default_migrated")
        // Per-group hidden/muted member sets - each entry is "{groupId}|{address}", flattened
        // into one Set<String> rather than a nested map since DataStore preferences only have
        // flat native collection types. Mirrors iOS's GroupChatService.groupHiddenMembers/
        // groupMutedMembers (there, a real [String: Set<String>] via UserDefaults-JSON).
        val KEY_GROUP_HIDDEN_MEMBERS = stringSetPreferencesKey("group_hidden_members")
        val KEY_GROUP_MUTED_MEMBERS  = stringSetPreferencesKey("group_muted_members")
        // Group ids with "Only Notify if I'm Mentioned" on - mirrors iOS's
        // GroupChatService.groupMentionsOnlyNotifications.
        val KEY_GROUP_MENTIONS_ONLY  = stringSetPreferencesKey("group_mentions_only")
        val KEY_GROUP_SILENT         = stringSetPreferencesKey("group_silent")

        // Notifications — mirrors iOS's notificationMode/sound/vibration settings, minus
        // the remote-push mode (there's no FCM/APNs-equivalent registration wired up yet,
        // see NotificationHelper — only local notifications while the app process is alive).
        val KEY_NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        val KEY_NOTIFICATION_SOUND    = booleanPreferencesKey("notification_sound_enabled")
        val KEY_NOTIFICATION_VIBRATION = booleanPreferencesKey("notification_vibration_enabled")

        // Settings > Notifications > Wallet. Local notifications when any of your spending or
        // cold storage addresses receives Kaspa from an external source — see
        // AddressActivityNotifier. Default ON, mirrors iOS's addressActivityNotificationsEnabled.
        val KEY_ADDRESS_ACTIVITY_NOTIFICATIONS = booleanPreferencesKey("address_activity_notifications_enabled")
        /** Receive notifications for the wallet's own spending addresses (Manage Addresses).
         *  Default on (iOS ba352a2). */
        val KEY_SPENDING_RECEIVE_NOTIFICATIONS = booleanPreferencesKey("spending_receive_notifications_enabled")
        val KEY_SHOW_FEE_ESTIMATE = booleanPreferencesKey("show_fee_estimate")

        // Customizable double-tap quick-reaction set - see QUICK_REACTION_EMOJIS's default and
        // QuickReactionBar (Screens.kt) / QuickReactionBarView (iOS) for where this is read.
        val KEY_QUICK_REACTION_EMOJIS = stringPreferencesKey("quick_reaction_emojis")

        // A single in-flight KNS commit awaiting its reveal — see PendingKnsCommit.
        val KEY_PENDING_KNS_COMMIT = stringPreferencesKey("pending_kns_commit")

        // Device-level message retention (Forever / 30 / 90 days / 1 year) - see BackupRetention.
        val KEY_BACKUP_RETENTION = stringPreferencesKey("backup_retention")

        // Settings > Appearance > Theme (iOS 63daa3ed `AppSettings.appearance`, owner 2026-12-10):
        // System / Light / Dark, stored as the enum's name; nothing stored is System. A key of its
        // own: K was dark only from 2026-12-03, and "appearance" and "dark_mode_enabled", saved
        // before that, are read by nothing - everyone starts on System, as on iOS.
        val KEY_APP_APPEARANCE = stringPreferencesKey("app_appearance")

        /** What [KEY_APP_APPEARANCE] holds, read: System for nothing or anything unknown. Pure. */
        fun storedAppearance(stored: String?): com.kachat.app.models.AppAppearance =
            com.kachat.app.models.AppAppearance.fromName(stored) ?: com.kachat.app.models.AppAppearance.SYSTEM

        // Settings > Security. Both on by default — the seed phrase and account login were gated
        // behind device authentication unconditionally before these toggles existed.
        val KEY_BIOMETRIC_SEED_PHRASE_ENABLED = booleanPreferencesKey("biometric_seed_phrase_enabled")
        val KEY_BIOMETRIC_ACCOUNT_LOGIN_ENABLED = booleanPreferencesKey("biometric_account_login_enabled")
        val KEY_BIOMETRIC_SPENDING_KEY_ENABLED = booleanPreferencesKey("biometric_spending_key_enabled")
        // Settings > Connection Settings > Diagnostics. Default OFF: at the 2s sync-loop cadence,
        // per-request success logging is pure logcat noise, so only failures and slow requests are
        // logged unconditionally (see AppModule.provideOkHttpClient). This opt-in turns the full
        // per-request HttpLoggingInterceptor back on for debugging. Matches the iOS toggle.
        val KEY_VERBOSE_API_LOGGING = booleanPreferencesKey("verbose_api_logging")
        // Settings > Customization > Currency. Fiat currency for the Send screens' KAS price
        // (KasPriceRepository) - lowercase ISO 4217 code, doubling as the literal CoinGecko
        // `vs_currency` value (see CoinGeckoApi). Global, not per-account.
        val KEY_CURRENCY = stringPreferencesKey("currency")
        // An onboarding wizard run (auto-presented after create/import) is in progress and hasn't
        // reached Finish yet — killing the app mid-wizard re-presents the FULL guide at next
        // launch. Set when the guide auto-presents, cleared ONLY by its Finish button. Mirrors
        // iOS's "kachat_onboarding_wizard_pending" marker.
        val KEY_ONBOARDING_WIZARD_PENDING = booleanPreferencesKey("onboarding_wizard_pending")
    }

    // -------------------------------------------------------------------------
    // Reactive flows (collect in ViewModel with .stateIn)
    // -------------------------------------------------------------------------

    /** The selected network, "mainnet" or "testnet" - Settings > Connection's Testnet switch
     *  (iOS bdae4b7). Its own store (KaspaNetwork): it must be known before any service starts. */
    val network: Flow<String> = com.kachat.app.util.KaspaNetwork.selected.map { it.raw }

    // MARK: - Connection settings: running vs selected network (iOS e6f664f, IOS-002 / AND-003)
    //
    // The Testnet switch takes effect at the next launch, all at once. Flipping it swaps the
    // connection settings in the DataStore (switchNetwork), so the editable keys hold the CHOSEN
    // network's values - Connection Settings shows and edits those - while the running network's
    // values are set aside in its own profile. Everything the running app connects with (the
    // indexer, REST, push, the node pool, .kachat) reads the
    // flows below that resolve against [KaspaNetwork.launch], so nothing moves until the restart.
    // Connection Settings reads the `selected*` flows instead.

    private val gson = Gson()

    /** The network whose values the editable connection keys hold. */
    private fun liveKeysNetwork(prefs: Preferences): KaspaNetwork.Type =
        prefs[KEY_CONNECTION_KEYS_NETWORK]?.let { KaspaNetwork.Type.fromRaw(it) } ?: KaspaNetwork.launch

    private fun liveKeysProfile(prefs: Preferences) = ConnectionProfile(
        indexerUrl = prefs[KEY_INDEXER_URL],
        pushIndexerUrl = prefs[KEY_PUSH_INDEXER_URL],
        kachatNamesIndexerUrl = prefs[KEY_KACHAT_NAMES_INDEXER_URL],
        kaspaRestUrl = prefs[KEY_KASPA_REST_URL],
        trustedNodeAddress = prefs[KEY_TRUSTED_NODE_ADDRESS],
        savedNodeAddresses = prefs[KEY_SAVED_NODE_ADDRESSES],
        trestlyApiUrl = prefs[KEY_TRESTLY_API_URL],
    )

    /** [network]'s set-aside profile; null when there is none, or when it was written by a
     *  release build that renamed its fields (ConnectionProfile.decode) - the network's defaults
     *  then apply, and [switchNetwork] drops the record (audit AND-001). */
    private fun storedProfile(prefs: Preferences, network: KaspaNetwork.Type): ConnectionProfile? =
        prefs[connectionProfileKey(network)]?.let { ConnectionProfile.decode(it) }

    /** [network]'s connection settings: the editable keys when they hold that network's, else the
     *  profile they were set aside in, else the network's defaults. */
    private fun connectionProfile(prefs: Preferences, network: KaspaNetwork.Type): ConnectionProfile =
        if (liveKeysNetwork(prefs) == network) liveKeysProfile(prefs)
        else storedProfile(prefs, network) ?: ConnectionProfile.defaults(network)

    /** The running network's settings - what every live client uses until the next launch. */
    private val runningConnection: Flow<Pair<ConnectionProfile, KaspaNetwork.Type>> =
        dataStore.data.map { connectionProfile(it, KaspaNetwork.launch) to KaspaNetwork.launch }

    /** The Testnet switch's network's settings - what Connection Settings shows and edits. */
    private val selectedConnection: Flow<Pair<ConnectionProfile, KaspaNetwork.Type>> =
        combine(dataStore.data, KaspaNetwork.selected) { prefs, network -> connectionProfile(prefs, network) to network }

    private fun Flow<Pair<ConnectionProfile, KaspaNetwork.Type>>.resolve(
        value: (ConnectionProfile, KaspaNetwork.Type) -> String,
    ): Flow<String> = map { (profile, network) -> value(profile, network) }.distinctUntilChanged()

    /** A blank field means the network's own default: the mainnet host on mainnet, none on
     *  testnet (it has no KaChat indexer); a custom URL is kept. */
    private fun indexerOrDefault(stored: String?, default: String, network: KaspaNetwork.Type): String {
        val value = stored?.takeIf { it.isNotBlank() }
        if (network == KaspaNetwork.Type.TESTNET) return testnetIndexerUrl(value)
        // A push host saved on an old default moves to the current one, as the indexer does.
        return value?.let { migratedIndexerUrl(it) } ?: default
    }

    // Transforms away superseded default indexers on read (rather than a one-time write-back
    // migration) - anyone who saved settings on an old default (kasia.fyi, or the previous
    // community default kasia.wtf, or KaChat's own at its old kachat.duckdns.org name) is moved to
    // the current default (indexer.kachat.app). Custom indexers the user typed are kept as-is.
    private fun resolveIndexerUrl(profile: ConnectionProfile, network: KaspaNetwork.Type): String {
        val stored = profile.indexerUrl?.takeIf { url -> url.isNotBlank() }
        if (network == KaspaNetwork.Type.TESTNET) return testnetIndexerUrl(stored)
        return stored?.let { migratedIndexerUrl(it) } ?: DEFAULT_INDEXER_URL
    }

    /** The .kachat names indexer: its own field when set, else the message indexer (iOS 7abc06e).
     *  It started as a copy of the message indexer, so it can hold the same superseded defaults,
     *  which move the same way. */
    private fun resolveKachatNamesIndexerUrl(profile: ConnectionProfile, network: KaspaNetwork.Type): String {
        val stored = profile.kachatNamesIndexerUrl?.takeIf { it.isNotBlank() } ?: return resolveIndexerUrl(profile, network)
        if (network == KaspaNetwork.Type.TESTNET) return testnetIndexerUrl(stored)
        return migratedIndexerUrl(stored)
    }

    // The rest stay overridable, but a BLANK stored value is treated as unset rather than passed
    // through - an empty base URL builds a request no HTTP client will send.
    private fun resolveKaspaRestUrl(profile: ConnectionProfile, network: KaspaNetwork.Type): String {
        val stored = profile.kaspaRestUrl?.takeIf { url -> url.isNotBlank() }
            // TN11's API is retired; its old default moves to TN10 (a custom URL is left alone).
            ?.let { url -> if (url == LEGACY_DEFAULT_KASPA_TESTNET_REST_URL) DEFAULT_KASPA_TESTNET_REST_URL else url }
        return stored ?: defaultKaspaRestUrl(network)
    }

    // Falls back to DEFAULT_TRUSTED_NODE_ADDRESS only when the key has never been written at
    // all (a fresh install) - once the user explicitly saves "" (clearing it via the Kaspa Node
    // field), that's a real stored value distinct from "never touched", so it correctly stays
    // empty (normal discovery) instead of snapping back to the default on every read.
    /** Trestly's API: blank or unset (settings from before kUSDT) is the network's default. */
    private fun resolveTrestlyApiUrl(profile: ConnectionProfile, network: KaspaNetwork.Type): String =
        profile.trestlyApiUrl?.trim()?.takeIf { it.isNotEmpty() } ?: defaultTrestlyApiUrl(network)

    private fun resolveTrustedNodeAddress(profile: ConnectionProfile, network: KaspaNetwork.Type): String =
        profile.trustedNodeAddress?.let { replacingRetiredDefaultNode(it) } ?: defaultNodeAddress(network)

    private fun resolveSavedNodeAddresses(profile: ConnectionProfile): List<com.kachat.app.models.SavedNodeAddress> =
        profile.savedNodeAddresses?.let { json ->
            try {
                gson.fromJson(json, Array<com.kachat.app.models.SavedNodeAddress>::class.java).toList()
            } catch (e: Exception) {
                emptyList()
            }
        } ?: emptyList()

    // The running network's endpoints - every live client.
    val indexerUrl: Flow<String> = runningConnection.resolve(::resolveIndexerUrl)
    val kachatNamesIndexerUrl: Flow<String> = runningConnection.resolve(::resolveKachatNamesIndexerUrl)
    val kaspaRestUrl: Flow<String> = runningConnection.resolve(::resolveKaspaRestUrl)
    val pushIndexerUrl: Flow<String> = runningConnection.resolve { p, n -> indexerOrDefault(p.pushIndexerUrl, DEFAULT_PUSH_INDEXER_URL, n) }
    /** Trestly's API, where kUSDT balances are looked up (Connection Settings' Trestly API URL). */
    val trestlyApiUrl: Flow<String> = runningConnection.resolve(::resolveTrestlyApiUrl)
    val trustedNodeAddress: Flow<String> = runningConnection.resolve { p, n -> resolveTrustedNodeAddress(p, n) }
    val savedNodeAddresses: Flow<List<com.kachat.app.models.SavedNodeAddress>> =
        runningConnection.map { (p, _) -> resolveSavedNodeAddresses(p) }.distinctUntilChanged()

    // The Testnet switch's network's values, for Connection Settings: after a switch they are the
    // chosen network's, which the app connects with from the next launch.
    val selectedIndexerUrl: Flow<String> = selectedConnection.resolve(::resolveIndexerUrl)
    val selectedKachatNamesIndexerUrl: Flow<String> = selectedConnection.resolve(::resolveKachatNamesIndexerUrl)
    val selectedKaspaRestUrl: Flow<String> = selectedConnection.resolve(::resolveKaspaRestUrl)
    val selectedPushIndexerUrl: Flow<String> = selectedConnection.resolve { p, n -> indexerOrDefault(p.pushIndexerUrl, DEFAULT_PUSH_INDEXER_URL, n) }
    val selectedTrestlyApiUrl: Flow<String> = selectedConnection.resolve(::resolveTrestlyApiUrl)
    val selectedTrustedNodeAddress: Flow<String> = selectedConnection.resolve { p, n -> resolveTrustedNodeAddress(p, n) }
    val selectedSavedNodeAddresses: Flow<List<com.kachat.app.models.SavedNodeAddress>> =
        selectedConnection.map { (p, _) -> resolveSavedNodeAddresses(p) }.distinctUntilChanged()

    /**
     * The chats and bots pinned into the Chats tab's circle rows, newest pin first - ids
     * "c:<address>" / "b:<address>" (iOS 948c57ec), saved per wallet like iOS's
     * `kachat_chat_circle_pins_<address>` (a062577). Order matters, so it is one newline-joined
     * string rather than a string set; neither a group id nor an address can hold a newline. A
     * pin left from a public room ("r:<room>") matches no circle and is simply never shown.
     */
    private fun chatCirclePinsKey(walletAddress: String) =
        stringPreferencesKey("kachat_chat_circle_pins_${walletAddress.lowercase()}")

    fun chatCirclePins(walletAddress: String): Flow<List<String>> =
        dataStore.data.map { prefs ->
            prefs[chatCirclePinsKey(walletAddress)]?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()
        }

    suspend fun setChatCirclePins(walletAddress: String, pins: List<String>) =
        dataStore.edit { it[chatCirclePinsKey(walletAddress)] = pins.joinToString("\n") }

    /**
     * The group chats pinned on Group Chats, newest pin first, saved per wallet like iOS's
     * `kachat_group_pins_<address>` (a53d343). Null until first saved, so the first read can carry
     * over the groups pinned in the old Chats circles row ("g:" ids in [chatCirclePins]).
     */
    private fun groupPinsKey(walletAddress: String) =
        stringPreferencesKey("kachat_group_pins_${walletAddress.lowercase()}")

    fun groupPins(walletAddress: String): Flow<List<String>?> =
        dataStore.data.map { prefs ->
            prefs[groupPinsKey(walletAddress)]?.split('\n')?.filter { it.isNotEmpty() }
        }

    suspend fun setGroupPins(walletAddress: String, pins: List<String>) =
        dataStore.edit { it[groupPinsKey(walletAddress)] = pins.joinToString("\n") }

    /**
     * The public rooms pinned up into the Chats circles row (room names), newest pin first, saved
     * per wallet like iOS's `kachat_room_pins_<address>` (2026-11-23). A room name holds no
     * whitespace (the protocol forbids it), so newlines join them.
     */
    private fun roomPinsKey(walletAddress: String) =
        stringPreferencesKey("kachat_room_pins_${walletAddress.lowercase()}")

    fun roomPins(walletAddress: String): Flow<List<String>> =
        dataStore.data.map { prefs ->
            prefs[roomPinsKey(walletAddress)]?.split('\n')?.filter { it.isNotEmpty() } ?: emptyList()
        }

    suspend fun setRoomPins(walletAddress: String, pins: List<String>) =
        dataStore.edit { it[roomPinsKey(walletAddress)] = pins.joinToString("\n") }

    // Last-known-good automatic-discovery nodes — see KEY_KNOWN_GOOD_NODES.
    val knownGoodNodeAddresses: Flow<List<String>> = dataStore.data.map { prefs ->
        prefs[knownGoodNodesKey]?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
    }

    val activeAddress: Flow<String?> = dataStore.data.map {
        it[KEY_ACTIVE_ADDRESS]
    }

    /** K's own Explorer for everyone on the update that added it (iOS bfb902b7
     *  `kExplorerDefaultMigration`, owner 2026-11-26: "by default all users are directed to K
     *  explorer, they can go in and change"): a pick made before it reads as K; one made after
     *  sticks. */
    val kaspaExplorer: Flow<com.kachat.app.models.KaspaExplorer> = dataStore.data.map {
        com.kachat.app.models.KaspaExplorer.stored(it[KEY_KASPA_EXPLORER], it[KEY_K_EXPLORER_DEFAULT_MIGRATED] == true)
    }

    /** See KEY_APP_APPEARANCE: the stored choice, else System. */
    val appearance: Flow<com.kachat.app.models.AppAppearance> = dataStore.data.map { prefs ->
        storedAppearance(prefs[KEY_APP_APPEARANCE])
    }

    /** Lowercase ISO 4217 code (e.g. "usd", "eur") - see KEY_CURRENCY. */
    val currency: Flow<String> = dataStore.data.map { it[KEY_CURRENCY] ?: "usd" }

    val biometricSeedPhraseEnabled: Flow<Boolean> = dataStore.data.map { it[KEY_BIOMETRIC_SEED_PHRASE_ENABLED] ?: true }
    // Asked when signing back in to a saved account: off by default so a phone with no screen lock
    // can still get in; people can turn it on in Settings > Security (owner's call, 2026-11-05).
    val biometricAccountLoginEnabled: Flow<Boolean> = dataStore.data.map { it[KEY_BIOMETRIC_ACCOUNT_LOGIN_ENABLED] ?: false }
    /** Gates the "Export" button on a spending address's own screen - separate from
     *  [biometricSeedPhraseEnabled] since revealing one address's own derived key is lower-stakes
     *  than the wallet's whole seed phrase, but still sensitive enough to gate independently. */
    val biometricSpendingKeyEnabled: Flow<Boolean> = dataStore.data.map { it[KEY_BIOMETRIC_SPENDING_KEY_ENABLED] ?: true }
    /** True while an auto-presented onboarding wizard run hasn't reached Finish — see [KEY_ONBOARDING_WIZARD_PENDING]. */
    val onboardingWizardPending: Flow<Boolean> = dataStore.data.map { it[KEY_ONBOARDING_WIZARD_PENDING] ?: false }
    /** Opt-in per-request HTTP logging, default OFF — see [KEY_VERBOSE_API_LOGGING]. */
    val verboseApiLogging: Flow<Boolean> = dataStore.data.map { it[KEY_VERBOSE_API_LOGGING] ?: false }

    val notificationsEnabled: Flow<Boolean> = dataStore.data.map {
        it[KEY_NOTIFICATIONS_ENABLED] ?: true
    }

    val notificationSoundEnabled: Flow<Boolean> = dataStore.data.map {
        it[KEY_NOTIFICATION_SOUND] ?: true
    }

    val notificationVibrationEnabled: Flow<Boolean> = dataStore.data.map {
        it[KEY_NOTIFICATION_VIBRATION] ?: true
    }

    val addressActivityNotificationsEnabled: Flow<Boolean> = dataStore.data.map {
        it[KEY_ADDRESS_ACTIVITY_NOTIFICATIONS] ?: true
    }

    /** See [KEY_SPENDING_RECEIVE_NOTIFICATIONS]. */
    val spendingReceiveNotifications: Flow<Boolean> = dataStore.data.map {
        it[KEY_SPENDING_RECEIVE_NOTIFICATIONS] ?: true
    }

    val showFeeEstimate: Flow<Boolean> = dataStore.data.map {
        it[KEY_SHOW_FEE_ESTIMATE] ?: true
    }

    /** Falls back to [DEFAULT_QUICK_REACTION_EMOJIS] (matches the default in `Screens.kt`'s
     *  `QUICK_REACTION_EMOJIS` / iOS's `AppSettings.defaultQuickReactionEmojis`) if never
     *  customized, or if a stored value somehow isn't exactly 6 entries. */
    val quickReactionEmojis: Flow<List<String>> = dataStore.data.map { prefs ->
        val stored = prefs[KEY_QUICK_REACTION_EMOJIS]?.let { json ->
            try {
                Gson().fromJson(json, Array<String>::class.java).toList()
            } catch (e: Exception) {
                null
            }
        }
        stored?.takeIf { it.size == 6 } ?: DEFAULT_QUICK_REACTION_EMOJIS
    }

    val groupHiddenMembers: Flow<Set<String>> = dataStore.data.map { it[KEY_GROUP_HIDDEN_MEMBERS] ?: emptySet() }
    val groupMutedMembers: Flow<Set<String>> = dataStore.data.map { it[KEY_GROUP_MUTED_MEMBERS] ?: emptySet() }
    val groupMentionsOnly: Flow<Set<String>> = dataStore.data.map { it[KEY_GROUP_MENTIONS_ONLY] ?: emptySet() }

    /** [groupMentionsOnly] as notifications apply it: empty while mentions are off
     *  (MentionsFeature) - nobody can mention you then, so "only if mentioned" would silence the
     *  group. The stored choice is left alone for when mentions return (iOS 08dd836). */
    val groupMentionsOnlyApplied: Flow<Set<String>> =
        if (com.kachat.app.util.MentionsFeature.ENABLED) groupMentionsOnly else kotlinx.coroutines.flow.flowOf(emptySet())

    /**
     * Groups muted outright - no banner ever, mentioned or not. Sits ABOVE [groupMentionsOnly]:
     * silent wins, and it is checked before the fallback that fires when a push cannot be
     * ingested.
     */
    val groupSilent: Flow<Set<String>> = dataStore.data.map { it[KEY_GROUP_SILENT] ?: emptySet() }

    suspend fun hideGroupMember(groupId: String, address: String) = dataStore.edit {
        it[KEY_GROUP_HIDDEN_MEMBERS] = (it[KEY_GROUP_HIDDEN_MEMBERS] ?: emptySet()) + "$groupId|$address"
    }

    suspend fun unhideGroupMember(groupId: String, address: String) = dataStore.edit {
        it[KEY_GROUP_HIDDEN_MEMBERS] = (it[KEY_GROUP_HIDDEN_MEMBERS] ?: emptySet()) - "$groupId|$address"
    }

    suspend fun muteGroupMember(groupId: String, address: String) = dataStore.edit {
        it[KEY_GROUP_MUTED_MEMBERS] = (it[KEY_GROUP_MUTED_MEMBERS] ?: emptySet()) + "$groupId|$address"
    }

    suspend fun unmuteGroupMember(groupId: String, address: String) = dataStore.edit {
        it[KEY_GROUP_MUTED_MEMBERS] = (it[KEY_GROUP_MUTED_MEMBERS] ?: emptySet()) - "$groupId|$address"
    }

    suspend fun setGroupMentionsOnly(groupId: String, enabled: Boolean) = dataStore.edit {
        val current = it[KEY_GROUP_MENTIONS_ONLY] ?: emptySet()
        it[KEY_GROUP_MENTIONS_ONLY] = if (enabled) current + groupId else current - groupId
    }

    suspend fun setGroupSilent(groupId: String, enabled: Boolean) = dataStore.edit {
        val current = it[KEY_GROUP_SILENT] ?: emptySet()
        it[KEY_GROUP_SILENT] = if (enabled) current + groupId else current - groupId
    }

    /** Off by default — the user must explicitly turn this on, unlike iOS's iCloud sync. */
    val backupRetention: Flow<com.kachat.app.models.BackupRetention> = dataStore.data.map {
        com.kachat.app.models.BackupRetention.fromName(it[KEY_BACKUP_RETENTION])
    }

    val pendingKnsCommit: Flow<PendingKnsCommit?> = dataStore.data.map { prefs ->
        prefs[KEY_PENDING_KNS_COMMIT]?.let { json ->
            try {
                Gson().fromJson(json, PendingKnsCommit::class.java)
            } catch (e: Exception) {
                null
            }
        }
    }

    /**
     * Whether the payment sync has read this wallet address's WHOLE transaction history once on
     * this device (back to the message-retention cutoff), as iOS's first payment phase does after
     * an import (`fetchNewMessages` with `lastPollTime == 0` -> `fetchFullTransactionsPaginated`
     * from block time 0). Until it has, the next full sync pages through all of it, so a fresh
     * import gets back its payment chats: payments it sent (a chat with each destination) and
     * payments it received (the payer's chat, or the self-chat for a stranger). Set only once a
     * scan fetched every page; cleared by a wipe so the re-sync reads it all again. Keyed
     * per-address since a device can hold multiple saved accounts.
     *
     * This replaced `payment_sync_baseline_<address>`, a first-run floor below which every
     * payment was dropped - a fresh import restored none of its payment history (iOS restores
     * all of it). That key is no longer read.
     */
    fun paymentHistoryScanned(address: String): Flow<Boolean> = dataStore.data.map {
        it[paymentHistoryScannedKey(address)] ?: false
    }

    /**
     * Per-account "live" baseline: the first moment this account ever synced on THIS device —
     * which is exactly the import/restore moment for a freshly imported account. Anything
     * on-chain OLDER than it is history being backfilled: inserted as already-read and never
     * notified, so importing an account doesn't replay every past 1:1/group message as a fresh
     * unread notification. Anything newer is live traffic and behaves normally. Get-or-init:
     * the first caller stamps "now".
     */
    suspend fun liveNotificationBaseline(address: String): Long {
        val key = liveNotificationBaselineKey(address)
        dataStore.data.first()[key]?.let { return it }
        val now = System.currentTimeMillis()
        dataStore.edit { it[key] = now }
        return now
    }

    /** Removes the baseline so the NEXT sync stamps a fresh "now" — used when an account's local
     *  data is wiped, so a later re-import treats the whole history as silent read backfill. */
    suspend fun clearLiveNotificationBaseline(address: String) {
        dataStore.edit { it.remove(liveNotificationBaselineKey(address)) }
    }

    /**
     * How far into the `handshakes/by-receiver` stream this wallet has already synced — the
     * indexer's `block_time` cursor, so a sync only asks for what's genuinely new since last time
     * instead of re-fetching the same recent window every cycle. Keyed per-address like
     * [paymentHistoryScanned]. Unlike contextual messages (per-contact-per-alias, so tracked in Room
     * — see [com.kachat.app.models.MessageSyncCursorEntity]), handshakes-by-receiver is a single
     * stream for the whole wallet, so a DataStore value is enough.
     */
    fun handshakeSyncCursor(address: String): Flow<Long?> = dataStore.data.map {
        it[handshakeSyncCursorKey(address)]
    }

    /**
     * Per-account toggle for whether the "Setup Guide" re-entry points (the Profile screen's
     * "Welcome Guide" row and the "Edit KNS Profile" screen's "Setup Guide" section) are shown.
     * Keyed per-address like [paymentHistoryScanned] so switching accounts on the same device
     * doesn't carry the choice over. Defaults to `true` (unset key) to match pre-existing
     * behavior for anyone who had these guides visible before this toggle existed.
     */
    fun showSetupGuides(address: String): Flow<Boolean> = dataStore.data.map {
        it[showSetupGuidesKey(address)] ?: true
    }

    // -------------------------------------------------------------------------
    // Write helpers (suspend — call from coroutine / ViewModel)
    // -------------------------------------------------------------------------

    /**
     * Connection Settings' Save (iOS `ConnectionSettingsView.saveSettings`): the server addresses of the network its fields
     * show, already with https:// in front. A blank one goes back to the network's default ([ConnectionUrls]).
     */
    suspend fun setConnectionUrls(urls: ConnectionUrls) = dataStore.edit { prefs ->
        fun put(key: Preferences.Key<String>, value: String) { if (value.isBlank()) prefs.remove(key) else prefs[key] = value }
        put(KEY_INDEXER_URL, urls.indexer)
        put(KEY_PUSH_INDEXER_URL, urls.push)
        put(KEY_KACHAT_NAMES_INDEXER_URL, urls.names)
        put(KEY_KASPA_REST_URL, urls.kaspaRest)
    }
    /** Connection Settings' Trestly API URL; blank goes back to the network's default. */
    suspend fun setTrestlyApiUrl(value: String) = dataStore.edit { it[KEY_TRESTLY_API_URL] = value.trim() }

    /**
     * KaPosts, Public Chats and the post translator (iOS e2f6732), then the dock layouts,
     * Portfolio and Swap (iOS d54ea87) left the app on 2026-10-24 (iOS `RetiredFeatureCleanup`):
     * every DataStore key they wrote is deleted, once, so nothing of them lingers on the phone.
     */
    suspend fun removeRetiredFeatureKeys() = dataStore.edit { prefs ->
        for ((marker, prefixes) in listOf(
            KEY_RETIRED_FEATURES_CLEANED to RETIRED_KEY_PREFIXES,
            KEY_RETIRED_FEATURES_V2_CLEANED to RETIRED_KEY_PREFIXES_V2,
            KEY_RETIRED_FEATURES_V3_CLEANED to RETIRED_KEY_PREFIXES_V3,
        )) {
            if (prefs[marker] == true) continue
            for (key in prefs.asMap().keys.toList()) {
                if (prefixes.any { key.name.startsWith(it) }) prefs.remove(key)
            }
            prefs[marker] = true
        }
        // testnet kept from before it had a default node (scanning) takes the default, once (iOS c0c4ee64): the live keys
        // when they're testnet's, else the profile set aside for it is left to the switch above
        if (prefs[KEY_TN10_DEFAULT_NODE_APPLIED] != true && liveKeysNetwork(prefs) == com.kachat.app.util.KaspaNetwork.Type.TESTNET) {
            if (prefs[KEY_TRUSTED_NODE_ADDRESS]?.trim().isNullOrEmpty()) prefs[KEY_TRUSTED_NODE_ADDRESS] = DEFAULT_TESTNET_NODE_ADDRESS
            prefs[KEY_TN10_DEFAULT_NODE_APPLIED] = true
        }
    }
    suspend fun setTrustedNodeAddress(value: String) = dataStore.edit { it[KEY_TRUSTED_NODE_ADDRESS] = value }
    suspend fun setKnownGoodNodeAddresses(addresses: List<String>) = dataStore.edit {
        it[knownGoodNodesKey] = addresses.joinToString(",")
    }

    /** The node pool runs on the launch network, and keeps that network's own list. */
    private val knownGoodNodesKey
        get() = if (com.kachat.app.util.KaspaNetwork.isTestnet) KEY_KNOWN_GOOD_NODES_TESTNET else KEY_KNOWN_GOOD_NODES

    /**
     * Settings > Connection > Testnet (iOS `SettingsViewModel.switchNetwork(to:)`, e6f664f). Only
     * records the choice: the running app stays on [KaspaNetwork.launch] - wallet address, node
     * pool, indexer, REST, push - and the whole switch happens at the next launch
     * ([KaspaNetwork.init] starts on the chosen network). Choosing the running network again
     * cancels it.
     *
     * Each network keeps its own connection settings (iOS `AppSettings.switchNetwork(to:)`): the
     * editable keys take the chosen network's (or its defaults, the first time), so Connection
     * Settings shows and edits what the app will use after the restart, and the values they held
     * are set aside in their network's profile - where the live clients keep reading the running
     * network's from until then (see runningConnection).
     */
    suspend fun switchNetwork(to: com.kachat.app.util.KaspaNetwork.Type) {
        dataStore.edit { prefs ->
            val current = liveKeysNetwork(prefs)
            if (to != current) {
                prefs[connectionProfileKey(current)] = ConnectionProfile.encode(liveKeysProfile(prefs))
                // A record an obfuscated build wrote is reset here, once: the chosen network
                // starts from its defaults instead of misreading it (audit AND-001).
                prefs[connectionProfileKey(to)]?.takeIf { ConnectionProfile.isForeignRecord(it) }?.let {
                    android.util.Log.w("AppSettings", "Dropped an unreadable ${to.raw} connection profile")
                    prefs.remove(connectionProfileKey(to))
                }
                val next = storedProfile(prefs, to) ?: ConnectionProfile.defaults(to)
                fun put(key: androidx.datastore.preferences.core.Preferences.Key<String>, value: String?) {
                    if (value == null) prefs.remove(key) else prefs[key] = value
                }
                put(KEY_INDEXER_URL, next.indexerUrl)
                put(KEY_PUSH_INDEXER_URL, next.pushIndexerUrl)
                put(KEY_KACHAT_NAMES_INDEXER_URL, next.kachatNamesIndexerUrl)
                put(KEY_KASPA_REST_URL, next.kaspaRestUrl)
                // testnet kept from before it had a default node (scanning): the default, once (iOS c0c4ee64)
                val nextNode = if (to == com.kachat.app.util.KaspaNetwork.Type.TESTNET && next.trustedNodeAddress?.trim().isNullOrEmpty() &&
                    prefs[KEY_TN10_DEFAULT_NODE_APPLIED] != true
                ) DEFAULT_TESTNET_NODE_ADDRESS else next.trustedNodeAddress
                if (to == com.kachat.app.util.KaspaNetwork.Type.TESTNET) prefs[KEY_TN10_DEFAULT_NODE_APPLIED] = true
                put(KEY_TRUSTED_NODE_ADDRESS, nextNode)
                put(KEY_SAVED_NODE_ADDRESSES, next.savedNodeAddresses)
                put(KEY_TRESTLY_API_URL, next.trestlyApiUrl)
                prefs[KEY_CONNECTION_KEYS_NETWORK] = to.raw
            }
            // The choice for the next launch, recorded inside the edit so the settings and the
            // switch are written together.
            com.kachat.app.util.KaspaNetwork.select(to)
        }
    }
    suspend fun addSavedNodeAddress(entry: com.kachat.app.models.SavedNodeAddress) = dataStore.edit { prefs ->
        val current = prefs[KEY_SAVED_NODE_ADDRESSES]?.let { json ->
            try {
                Gson().fromJson(json, Array<com.kachat.app.models.SavedNodeAddress>::class.java).toList()
            } catch (e: Exception) {
                emptyList()
            }
        } ?: emptyList()
        prefs[KEY_SAVED_NODE_ADDRESSES] = Gson().toJson(current + entry)
    }
    suspend fun removeSavedNodeAddress(id: String) = dataStore.edit { prefs ->
        val current = prefs[KEY_SAVED_NODE_ADDRESSES]?.let { json ->
            try {
                Gson().fromJson(json, Array<com.kachat.app.models.SavedNodeAddress>::class.java).toList()
            } catch (e: Exception) {
                emptyList()
            }
        } ?: emptyList()
        prefs[KEY_SAVED_NODE_ADDRESSES] = Gson().toJson(current.filterNot { it.id == id })
    }
    suspend fun setActiveAddress(value: String) = dataStore.edit { it[KEY_ACTIVE_ADDRESS] = value }
    suspend fun setKaspaExplorer(value: com.kachat.app.models.KaspaExplorer) = dataStore.edit {
        it[KEY_KASPA_EXPLORER] = value.name
        it[KEY_K_EXPLORER_DEFAULT_MIGRATED] = true
    }
    suspend fun setVerboseApiLogging(value: Boolean) = dataStore.edit { it[KEY_VERBOSE_API_LOGGING] = value }
    suspend fun setAppearance(value: com.kachat.app.models.AppAppearance) = dataStore.edit { it[KEY_APP_APPEARANCE] = value.name }
    suspend fun setCurrency(value: String) = dataStore.edit { it[KEY_CURRENCY] = value }
    suspend fun setBiometricSeedPhraseEnabled(value: Boolean) = dataStore.edit { it[KEY_BIOMETRIC_SEED_PHRASE_ENABLED] = value }
    suspend fun setBiometricAccountLoginEnabled(value: Boolean) = dataStore.edit { it[KEY_BIOMETRIC_ACCOUNT_LOGIN_ENABLED] = value }
    suspend fun setBiometricSpendingKeyEnabled(value: Boolean) = dataStore.edit { it[KEY_BIOMETRIC_SPENDING_KEY_ENABLED] = value }
    /** The onboarding wizard auto-presented — an unfinished run must re-present at next launch. */
    suspend fun markOnboardingWizardPending() = dataStore.edit { it[KEY_ONBOARDING_WIZARD_PENDING] = true }
    /** Only the wizard's Finish button clears this. */
    suspend fun clearOnboardingWizardPending() = dataStore.edit { it[KEY_ONBOARDING_WIZARD_PENDING] = false }
    suspend fun setNotificationsEnabled(value: Boolean) = dataStore.edit { it[KEY_NOTIFICATIONS_ENABLED] = value }
    suspend fun setShowFeeEstimate(value: Boolean) = dataStore.edit { it[KEY_SHOW_FEE_ESTIMATE] = value }
    suspend fun setQuickReactionEmojis(value: List<String>) = dataStore.edit { it[KEY_QUICK_REACTION_EMOJIS] = Gson().toJson(value) }
    suspend fun setNotificationSoundEnabled(value: Boolean) = dataStore.edit { it[KEY_NOTIFICATION_SOUND] = value }
    suspend fun setNotificationVibrationEnabled(value: Boolean) = dataStore.edit { it[KEY_NOTIFICATION_VIBRATION] = value }
    suspend fun setAddressActivityNotificationsEnabled(value: Boolean) = dataStore.edit { it[KEY_ADDRESS_ACTIVITY_NOTIFICATIONS] = value }
    suspend fun setSpendingReceiveNotifications(value: Boolean) = dataStore.edit { it[KEY_SPENDING_RECEIVE_NOTIFICATIONS] = value }

    suspend fun setBackupRetention(value: com.kachat.app.models.BackupRetention) = dataStore.edit { it[KEY_BACKUP_RETENTION] = value.name }
    suspend fun clearPendingKnsCommit() = dataStore.edit { it.remove(KEY_PENDING_KNS_COMMIT) }
    suspend fun setPaymentHistoryScanned(address: String, value: Boolean) = dataStore.edit { it[paymentHistoryScannedKey(address)] = value }

    /**
     * Received payments whose signatures couldn't be checked yet, for [wallet] (iOS 5806362
     * `kachat_held_payments_<wallet>`): txid (lowercased) -> when it was first held (epoch ms).
     * The payment sync re-reads and checks them on every sync for up to 7 days
     * ([com.kachat.app.repository.ChatRepository.heldPaymentsDue]); never shown unverified.
     */
    suspend fun heldPayments(wallet: String): Map<String, Long> {
        val raw = dataStore.data.first()[heldPaymentsKey(wallet)] ?: return emptyMap()
        return runCatching {
            @Suppress("UNCHECKED_CAST")
            (Gson().fromJson(raw, Map::class.java) as Map<String, Any?>)
                .mapNotNull { (txId, at) -> (at as? Number)?.toLong()?.let { txId to it } }
                .toMap()
        }.getOrDefault(emptyMap())
    }

    suspend fun setHeldPayments(wallet: String, held: Map<String, Long>) = dataStore.edit {
        if (held.isEmpty()) it.remove(heldPaymentsKey(wallet)) else it[heldPaymentsKey(wallet)] = Gson().toJson(held)
    }
    suspend fun setHandshakeSyncCursor(address: String, value: Long) = dataStore.edit { it[handshakeSyncCursorKey(address)] = value }

    /** Cursor for the OUTGOING handshakes/by-sender restore pass — separate stream, separate cursor. */
    fun handshakeOutSyncCursor(address: String): Flow<Long?> = dataStore.data.map {
        it[handshakeOutSyncCursorKey(address)]
    }

    suspend fun setHandshakeOutSyncCursor(address: String, value: Long) = dataStore.edit { it[handshakeOutSyncCursorKey(address)] = value }
    suspend fun setShowSetupGuides(address: String, value: Boolean) = dataStore.edit { it[showSetupGuidesKey(address)] = value }

    /** The rest of what's kept per account here: it's going off this device (iOS bfe9f022). */
    suspend fun removeWalletData(address: String) = dataStore.edit {
        it.remove(chatCirclePinsKey(address))
        it.remove(groupPinsKey(address))
        it.remove(roomPinsKey(address))
        it.remove(heldPaymentsKey(address))
        it.remove(showSetupGuidesKey(address))
    }

    private fun paymentHistoryScannedKey(address: String) = booleanPreferencesKey("payment_history_scanned_$address")
    private fun heldPaymentsKey(wallet: String) = stringPreferencesKey("kachat_held_payments_${wallet.lowercase()}")
    private fun liveNotificationBaselineKey(address: String) = longPreferencesKey("live_notification_baseline_$address")
    private fun handshakeSyncCursorKey(address: String) = longPreferencesKey("handshake_sync_cursor_$address")
    private fun handshakeOutSyncCursorKey(address: String) = longPreferencesKey("handshake_out_sync_cursor_$address")
    private fun showSetupGuidesKey(address: String) = booleanPreferencesKey("show_setup_guides_$address")

    // -------------------------------------------------------------------------
    // KaPost (back 2026-11-21, iOS 148a5331; from KaPost's AppSettingsRepository). New members
    // only. Stored under KaPost's own key names, so nothing here collides with KaChat's.
    // -------------------------------------------------------------------------

    /** KaPost, its notifications and post translation run on KaChat's own indexer (iOS
     *  `AppSettings.kaPostIndexerURL` / `translationServiceURL` are `indexerURL`): blank on
     *  testnet, where KaPost is off. */
    val kapostIndexerUrl: Flow<String> get() = indexerUrl
    val translationServiceUrl: Flow<String> get() = indexerUrl

    private fun kapostsFollowingKey(walletAddress: String) = stringSetPreferencesKey("kaposts_following_$walletAddress")
    private fun kapostsMutedKey(walletAddress: String) = stringSetPreferencesKey("kaposts_muted_$walletAddress")
    private fun kapostsBlockedKey(walletAddress: String) = stringSetPreferencesKey("kaposts_blocked_$walletAddress")
    private fun kaPostsTipSourceKey(walletAddress: String) =
        androidx.datastore.preferences.core.intPreferencesKey("kaposts_tip_source_${walletAddress.trim().lowercase()}")

    /** Who this account follows on KaPost, per account. */
    fun kapostsFollowing(walletAddress: String): Flow<Set<String>> =
        dataStore.data.map { it[kapostsFollowingKey(walletAddress)] ?: emptySet() }
    /** Deletes the old device-wide follow set (it leaked across accounts); the chain rebuilds it. */
    suspend fun clearLegacyKapostsFollowing() = dataStore.edit { it.remove(KaPostKeys.FOLLOWING) }

    /** Muted and blocked accounts, per account: hidden in KaPost and in Public Chats. */
    fun kapostsMuted(walletAddress: String): Flow<Set<String>> =
        dataStore.data.map { it[kapostsMutedKey(walletAddress)] ?: emptySet() }
    fun kapostsBlocked(walletAddress: String): Flow<Set<String>> =
        dataStore.data.map { it[kapostsBlockedKey(walletAddress)] ?: emptySet() }
    suspend fun setKapostsMuted(walletAddress: String, value: Set<String>) =
        dataStore.edit { it[kapostsMutedKey(walletAddress)] = value }
    suspend fun setKapostsBlocked(walletAddress: String, value: Set<String>) =
        dataStore.edit { it[kapostsBlockedKey(walletAddress)] = value }

    /** Read and write in one DataStore edit, so two quick changes (or a change during the chain
     *  follow import) can't overwrite each other. Returns the set written. */
    suspend fun updateKapostsFollowing(walletAddress: String, transform: (Set<String>) -> Set<String>): Set<String> {
        var written: Set<String> = emptySet()
        dataStore.edit { prefs ->
            written = transform(prefs[kapostsFollowingKey(walletAddress)] ?: emptySet())
            prefs[kapostsFollowingKey(walletAddress)] = written
        }
        return written
    }

    /** Mute and block lists changed in one DataStore edit ([updateKapostsFollowing]). */
    suspend fun updateKapostsModeration(
        walletAddress: String,
        transform: (muted: Set<String>, blocked: Set<String>) -> Pair<Set<String>, Set<String>>,
    ) {
        dataStore.edit { prefs ->
            val oldMuted = prefs[kapostsMutedKey(walletAddress)] ?: emptySet()
            val oldBlocked = prefs[kapostsBlockedKey(walletAddress)] ?: emptySet()
            val (muted, blocked) = transform(oldMuted, oldBlocked)
            // only what changed is written: an absent list stays absent (the legacy migration
            // reads "no lists of its own yet" from that)
            if (muted != oldMuted) prefs[kapostsMutedKey(walletAddress)] = muted
            if (blocked != oldBlocked) prefs[kapostsBlockedKey(walletAddress)] = blocked
        }
    }

    /** Adopts the pre-scoping mute/block lists for [walletAddress] when it is the only account and
     *  has no lists of its own yet. Idempotent. */
    suspend fun migrateLegacyKapostsModeration(walletAddress: String, singleAccount: Boolean) {
        dataStore.edit { prefs ->
            val hasLegacy = prefs.contains(KaPostKeys.MUTED) || prefs.contains(KaPostKeys.BLOCKED)
            if (!hasLegacy) return@edit
            val hasScoped = prefs.contains(kapostsMutedKey(walletAddress)) || prefs.contains(kapostsBlockedKey(walletAddress))
            if (hasScoped || !singleAccount) return@edit
            prefs[kapostsMutedKey(walletAddress)] = prefs[KaPostKeys.MUTED] ?: emptySet()
            prefs[kapostsBlockedKey(walletAddress)] = prefs[KaPostKeys.BLOCKED] ?: emptySet()
            prefs.remove(KaPostKeys.MUTED)
            prefs.remove(KaPostKeys.BLOCKED)
        }
    }

    /** Delete Account: one account's KaPost follows, mutes, blocks and Tips From (iOS ee5ec98). */
    suspend fun removeKaPostsAccountData(walletAddress: String) = dataStore.edit {
        it.remove(kapostsFollowingKey(walletAddress))
        it.remove(kapostsMutedKey(walletAddress))
        it.remove(kapostsBlockedKey(walletAddress))
        it.remove(kaPostsTipSourceKey(walletAddress))
    }

    /** KaPost Settings > Tips From: the spending address [walletAddress] tips from, by index;
     *  null = the chatting address. */
    fun kaPostsTipSourceIndex(walletAddress: String): Flow<Int?> =
        dataStore.data.map { it[kaPostsTipSourceKey(walletAddress)] }
    suspend fun setKaPostsTipSourceIndex(walletAddress: String, index: Int?) = dataStore.edit {
        val key = kaPostsTipSourceKey(walletAddress)
        if (index != null) it[key] = index else it.remove(key)
    }

    /** Tips From moves from [fromIndex] to [toIndex] when it is [fromIndex], in one edit (iOS
     *  46bde0ad `KaPostsTipSourceStore.followChange`, audit 2026-12-01-2 M4; the rule is
     *  [com.kachat.app.services.KaPostsTipSourceFollow.followed]). */
    suspend fun followKaPostsTipSource(walletAddress: String, fromIndex: Int, toIndex: Int) = dataStore.edit {
        val key = kaPostsTipSourceKey(walletAddress)
        com.kachat.app.services.KaPostsTipSourceFollow.followed(it[key], fromIndex, toIndex)?.let { moved -> it[key] = moved }
    }

    /** Tips From moves from [fromIndex] to [toIndex] (null = the chatting address) when it is [fromIndex], in one edit: a
     *  Multi Send that emptied a quantum pick with no fresh slot for its change (iOS 953af3a1 `sendMulti`, audit 2026-12-21
     *  L-Sends). */
    suspend fun moveKaPostsTipSource(walletAddress: String, fromIndex: Int, toIndex: Int?) = dataStore.edit {
        val key = kaPostsTipSourceKey(walletAddress)
        if (it[key] != fromIndex) return@edit
        if (toIndex != null) it[key] = toIndex else it.remove(key)
    }

    // Settings > KaPost > Notifications: which KaPost activity notifies (all on by default).
    val kaPostsNotifyLikes: Flow<Boolean> = dataStore.data.map { it[KaPostKeys.NOTIFY_LIKES] ?: true }
    val kaPostsNotifyReposts: Flow<Boolean> = dataStore.data.map { it[KaPostKeys.NOTIFY_REPOSTS] ?: true }
    val kaPostsNotifyFollows: Flow<Boolean> = dataStore.data.map { it[KaPostKeys.NOTIFY_FOLLOWS] ?: true }
    val kaPostsNotifyDislikes: Flow<Boolean> = dataStore.data.map { it[KaPostKeys.NOTIFY_DISLIKES] ?: true }
    val kaPostsNotifyComments: Flow<Boolean> = dataStore.data.map { it[KaPostKeys.NOTIFY_COMMENTS] ?: true }
    val kaPostsNotifyMentions: Flow<Boolean> = dataStore.data.map { it[KaPostKeys.NOTIFY_MENTIONS] ?: true }
    suspend fun setKaPostsNotifyLikes(value: Boolean) = dataStore.edit { it[KaPostKeys.NOTIFY_LIKES] = value }
    suspend fun setKaPostsNotifyReposts(value: Boolean) = dataStore.edit { it[KaPostKeys.NOTIFY_REPOSTS] = value }
    suspend fun setKaPostsNotifyFollows(value: Boolean) = dataStore.edit { it[KaPostKeys.NOTIFY_FOLLOWS] = value }
    suspend fun setKaPostsNotifyDislikes(value: Boolean) = dataStore.edit { it[KaPostKeys.NOTIFY_DISLIKES] = value }
    suspend fun setKaPostsNotifyComments(value: Boolean) = dataStore.edit { it[KaPostKeys.NOTIFY_COMMENTS] = value }
    suspend fun setKaPostsNotifyMentions(value: Boolean) = dataStore.edit { it[KaPostKeys.NOTIFY_MENTIONS] = value }

    /** Whether a KaPost activity of this kind notifies (iOS `AppSettings.shouldNotifyKaPostsAction`):
     *  vote + downvote = dislike, vote = like, reply = comment, quote = repost. Unknown kinds do. */
    suspend fun shouldNotifyKaPostsAction(contentType: String?, voteType: String?): Boolean {
        // Posts switched off (Settings > Customization > Kaspa Hub): every kind off, pushes
        // included (iOS 09c9e601, audit 2026-11-28 M3: the App Group's kinds set is empty).
        if (!com.kachat.app.ui.KaPostsFeature.isEnabled) return false
        val prefs = dataStore.data.first()
        return when (contentType) {
            "vote" -> if (voteType == "downvote") prefs[KaPostKeys.NOTIFY_DISLIKES] ?: true
                      else prefs[KaPostKeys.NOTIFY_LIKES] ?: true
            "reply" -> prefs[KaPostKeys.NOTIFY_COMMENTS] ?: true
            "quote" -> prefs[KaPostKeys.NOTIFY_REPOSTS] ?: true
            "follow" -> prefs[KaPostKeys.NOTIFY_FOLLOWS] ?: true
            "mention" -> prefs[KaPostKeys.NOTIFY_MENTIONS] ?: true
            else -> true
        }
    }

    /** The push twin of [shouldNotifyKaPostsAction]: the push's `kaposts_kind`, or failing that its
     *  server-written (never localized) wording. */
    suspend fun shouldNotifyKaPostsPush(kind: String?, body: String): Boolean {
        // Posts switched off: no KaPost push shows, an unknown kind included (iOS 09c9e601 M3)
        if (!com.kachat.app.ui.KaPostsFeature.isEnabled) return false
        val (contentType, voteType) = when (kind) {
            "vote_up" -> "vote" to "upvote"
            "vote_down" -> "vote" to "downvote"
            "reply" -> "reply" to null
            "quote", "repost" -> "quote" to null
            "follow" -> "follow" to null
            "mention" -> "mention" to null
            null -> {
                val lowered = body.lowercase()
                when {
                    lowered.contains("disliked your") -> "vote" to "downvote"
                    lowered.contains("liked your") -> "vote" to "upvote"
                    lowered.contains("replied to your") -> "reply" to null
                    lowered.contains("quoted your") || lowered.contains("reposted your") -> "quote" to null
                    lowered.contains("followed you") -> "follow" to null
                    lowered.contains("mentioned you") -> "mention" to null
                    else -> return true
                }
            }
            else -> return true
        }
        return shouldNotifyKaPostsAction(contentType, voteType)
    }

    /** KaPost Settings' instant tip in sompi; null asks for an amount every time. */
    val kaPostsDefaultTipSompi: Flow<Long?> = dataStore.data.map {
        it[KaPostKeys.DEFAULT_TIP_SOMPI]?.takeIf { sompi -> sompi > 0 }
    }

    /** The same instant tip set in a currency instead: the amount and its lowercase code. */
    val kaPostsDefaultTipFiat: Flow<Pair<Double, String>?> = dataStore.data.map { prefs ->
        val amount = prefs[KaPostKeys.DEFAULT_TIP_FIAT]?.takeIf { it > 0 } ?: return@map null
        amount to (prefs[KaPostKeys.DEFAULT_TIP_FIAT_CURRENCY] ?: prefs[KEY_CURRENCY] ?: "usd")
    }

    /** KaPost Settings > Tip In: ASK until Kaspa or kUSDT is picked. */
    val kaPostsTipAsset: Flow<KaPostsTipAsset> = dataStore.data.map { KaPostsTipAsset.fromRaw(it[KaPostKeys.TIP_ASSET]) }

    /** What a tap on Tip sends now: an instant tip amount means Kaspa (iOS `kaPostsTipAssetInUse`). */
    val kaPostsTipAssetInUse: Flow<KaPostsTipAsset> =
        combine(kaPostsTipAsset, kaPostsDefaultTipSompi, kaPostsDefaultTipFiat) { asset, sompi, fiat ->
            KaPostsTipAsset.inUse(asset, sompi, fiat)
        }.distinctUntilChanged()

    /** KaPost Settings > Cool down before post: off by default (iOS `kaPostsCooldownEnabled`). */
    val kaPostsCooldownEnabled: Flow<Boolean> = dataStore.data.map { it[KaPostKeys.COOLDOWN_ENABLED] ?: false }

    /** Tip In; ASK removes the key. */
    suspend fun setKaPostsTipAsset(value: KaPostsTipAsset) = dataStore.edit {
        val raw = value.raw
        if (raw == null) it.remove(KaPostKeys.TIP_ASSET) else it[KaPostKeys.TIP_ASSET] = raw
    }

    /** An instant tip in KAS; it replaces one set in a currency. Null clears both. */
    suspend fun setKaPostsDefaultTipSompi(value: Long?) = dataStore.edit {
        if (value != null && value > 0) it[KaPostKeys.DEFAULT_TIP_SOMPI] = value
        else it.remove(KaPostKeys.DEFAULT_TIP_SOMPI)
        it.remove(KaPostKeys.DEFAULT_TIP_FIAT)
        it.remove(KaPostKeys.DEFAULT_TIP_FIAT_CURRENCY)
    }

    /** An instant tip in [currency] (lowercase code); it replaces one set in KAS. */
    suspend fun setKaPostsDefaultTipFiat(amount: Double, currency: String) = dataStore.edit {
        if (amount <= 0) return@edit
        it[KaPostKeys.DEFAULT_TIP_FIAT] = amount
        it[KaPostKeys.DEFAULT_TIP_FIAT_CURRENCY] = currency
        it.remove(KaPostKeys.DEFAULT_TIP_SOMPI)
    }

    suspend fun setKaPostsCooldownEnabled(value: Boolean) = dataStore.edit { it[KaPostKeys.COOLDOWN_ENABLED] = value }

    /** KaPost's DataStore keys, as KaPost named them. */
    private object KaPostKeys {
        val FOLLOWING = stringSetPreferencesKey("kaposts_following")
        val MUTED = stringSetPreferencesKey("kaposts_muted")
        val BLOCKED = stringSetPreferencesKey("kaposts_blocked")
        val NOTIFY_LIKES = booleanPreferencesKey("kaposts_notify_likes")
        val NOTIFY_REPOSTS = booleanPreferencesKey("kaposts_notify_reposts")
        val NOTIFY_FOLLOWS = booleanPreferencesKey("kaposts_notify_follows")
        val NOTIFY_DISLIKES = booleanPreferencesKey("kaposts_notify_dislikes")
        val NOTIFY_COMMENTS = booleanPreferencesKey("kaposts_notify_comments")
        val NOTIFY_MENTIONS = booleanPreferencesKey("kaposts_notify_mentions")
        val DEFAULT_TIP_SOMPI = longPreferencesKey("kaposts_default_tip_sompi")
        val DEFAULT_TIP_FIAT = androidx.datastore.preferences.core.doublePreferencesKey("kaposts_default_tip_fiat")
        val DEFAULT_TIP_FIAT_CURRENCY = stringPreferencesKey("kaposts_default_tip_fiat_currency")
        val TIP_ASSET = stringPreferencesKey("kaposts_tip_asset")
        val COOLDOWN_ENABLED = booleanPreferencesKey("kaposts_cooldown_on")
    }
}

/** The server addresses Connection Settings edits (iOS `ConnectionSettingsView`'s fields); blank: the network's default. */
data class ConnectionUrls(val indexer: String, val push: String, val names: String, val kaspaRest: String) {
    /** One asks for cleartext http: nothing is saved while it does. */
    val hasCleartext: Boolean get() = listOf(indexer, push, names, kaspaRest).any { it.trim().lowercase().startsWith("http://") }

    /** Trimmed, with https:// in front of whatever has no scheme (iOS `normalizedHTTPSURL`). */
    fun normalized(): ConnectionUrls = ConnectionUrls(https(indexer), https(push), https(names), https(kaspaRest))

    private fun https(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.isEmpty() || trimmed.lowercase().startsWith("https://")) trimmed else "https://$trimmed"
    }
}

/**
 * One network's connection settings - see [AppSettingsRepository.switchNetwork] (iOS
 * `ConnectionProfile`). Stored raw: null is "never set" (the network's default), "" is "none".
 */
data class ConnectionProfile(
    val indexerUrl: String? = null,
    val pushIndexerUrl: String? = null,
    /** Where .kachat names are read (iOS 7abc06e); null = the message indexer. */
    val kachatNamesIndexerUrl: String? = null,
    val kaspaRestUrl: String? = null,
    val trustedNodeAddress: String? = null,
    /** Gson list of SavedNodeAddress, as stored under KEY_SAVED_NODE_ADDRESSES. */
    val savedNodeAddresses: String? = null,
    /** Trestly's API (iOS 5b7c772c); null = the network's default, so profiles set aside by
     *  builds before kUSDT still read. */
    val trestlyApiUrl: String? = null,
) {
    companion object {
        /** Every field name above, as Gson writes them. app/proguard-rules.pro keeps these names
         *  in release builds; ConnectionProfileStoreTest checks the set against the class. */
        internal val FIELDS = setOf(
            "indexerUrl", "pushIndexerUrl", "kachatNamesIndexerUrl", "kaspaRestUrl", "trustedNodeAddress",
            "savedNodeAddresses", "trestlyApiUrl",
        )

        /** Fields a record written before 2026-10-24 still carries - the KaPosts, Public Chats and
         *  translation addresses (iOS e2f6732). Ignored when read, and never foreign. */
        private val RETIRED_FIELDS = setOf("kapostIndexerUrl", "broadcastIndexerUrl", "translationServiceUrl")

        private val gson = com.google.gson.Gson()

        fun encode(profile: ConnectionProfile): String = gson.toJson(profile)

        /** A record written with renamed fields (a release build without the keep rule). */
        fun isForeignRecord(json: String): Boolean = com.kachat.app.util.PersistedJson.hasForeignFields(json, FIELDS + RETIRED_FIELDS)

        /** The stored profile; null when it does not parse or [isForeignRecord] - never a
         *  profile read out of a record that is not one. */
        fun decode(json: String): ConnectionProfile? {
            if (isForeignRecord(json)) return null
            return try { gson.fromJson(json, ConnectionProfile::class.java) } catch (e: Exception) { null }
        }

        /** What a network starts with. Testnet: the public testnet-10 REST API, automatic node
         *  discovery, and no KaChat indexer for chat and push (unset = the network's default,
         *  which on testnet is none). */
        fun defaults(network: com.kachat.app.util.KaspaNetwork.Type): ConnectionProfile =
            if (network == com.kachat.app.util.KaspaNetwork.Type.MAINNET) {
                ConnectionProfile()
            } else {
                ConnectionProfile(
                    indexerUrl = null,
                    pushIndexerUrl = null,
                    kaspaRestUrl = AppSettingsRepository.DEFAULT_KASPA_TESTNET_REST_URL,
                    // testnet-10's own default node (iOS c0c4ee64, owner 2026-12-14; Automatic Scan before)
                    trustedNodeAddress = AppSettingsRepository.DEFAULT_TESTNET_NODE_ADDRESS,
                    savedNodeAddresses = "[]",
                )
            }
    }
}
