package com.kachat.app.services.publicchats

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.kachat.app.repository.AppSettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Public Chats' own settings, kept in the app's settings store (the same DataStore
 * [AppSettingsRepository] reads, under the keys KaPost's Android app used):
 * - the room indexer: the message indexer (iOS 148a5331 `AppSettings.publicChatIndexerURL` is
 *   `indexerURL`), so there is no Public Chats entry in Connection Settings;
 * - each room's own indexer, per network and per account (Room Info, iOS `PublicChatService.setIndexerOverride`,
 *   per account since iOS bf7867f7);
 * - the default rooms switched off in Edit Default Public Chats live with the read markers
 *   ([com.kachat.app.services.BroadcastReadStateStore]), per account, as on iOS.
 */
@Singleton
class PublicChatSettings @Inject constructor(
    private val dataStore: DataStore<Preferences>,
    private val appSettings: AppSettingsRepository,
    // whose rooms' own indexers are read (iOS bf7867f7 `setOverridesWallet`, audit 2026-12-07 L3)
    private val walletManager: com.kachat.app.services.WalletManager,
) {
    /** The app-wide room indexer: the message indexer (blank on testnet, which has none yet). */
    val broadcastIndexerUrl: Flow<String> get() = appSettings.indexerUrl

    /** The explorer a room's "View on explorer" opens (Settings > Kaspa Explorer). */
    val kaspaExplorer: Flow<com.kachat.app.models.KaspaExplorer> get() = appSettings.kaspaExplorer

    /** Per-room overrides are kept per network (iOS 421a832): a mainnet room's indexer is not
     *  asked on testnet. Per account too (iOS bf7867f7, audit 2026-12-07 L3): one account's
     *  indexer isn't another's, and Delete Account removes it ([removeIndexerOverrides]). Null
     *  with no account signed in. */
    private fun overridesKey(wallet: String?) = wallet?.let {
        stringPreferencesKey(walletOverridesKeyName(it, com.kachat.app.util.KaspaNetwork.isTestnet))
    }

    /** Per-room indexer overrides of the signed-in account. A room absent from the map follows
     *  [broadcastIndexerUrl]. The first account signed in after the update takes the rooms every
     *  account shared before (iOS bf7867f7 `migrateSharedIndexerOverrides`). */
    val broadcastIndexerOverrides: Flow<Map<String, String>> =
        kotlinx.coroutines.flow.combine(
            dataStore.data,
            walletManager.signedInAddressFlow.onEach { wallet -> if (wallet != null) migrateSharedOverrides(wallet) },
        ) { prefs, wallet ->
            overridesKey(wallet)?.let { parseOverrides(prefs[it].orEmpty()) } ?: emptyMap()
        }.distinctUntilChanged()

    /** Points one room at its own indexer. A blank [url] clears the override. Nothing with no
     *  account signed in (iOS bf7867f7). */
    suspend fun setBroadcastIndexerOverride(channel: String, url: String) {
        val wallet = walletManager.signedInAddressFlow.first() ?: return
        val key = channel.trim().lowercase()
        val trimmed = url.trim()
        dataStore.edit { prefs ->
            val prefsKey = overridesKey(wallet) ?: return@edit
            val current = parseOverrides(prefs[prefsKey].orEmpty()).toMutableMap()
            if (trimmed.isEmpty()) current.remove(key) else current[key] = trimmed
            if (current.isEmpty()) prefs.remove(prefsKey) else prefs[prefsKey] = encodeOverrides(current)
        }
    }

    /** Once: the shared key's rooms go to the account signed in, and the shared key goes (iOS
     *  bf7867f7 `migrateSharedIndexerOverrides`). Per network, as the keys are. */
    private suspend fun migrateSharedOverrides(wallet: String) {
        val testnet = com.kachat.app.util.KaspaNetwork.isTestnet
        val shared = if (testnet) KEY_OVERRIDES_TESTNET else KEY_OVERRIDES
        if (dataStore.data.first()[shared] == null) return
        dataStore.edit { prefs ->
            val old = prefs[shared] ?: return@edit
            val own = stringPreferencesKey(walletOverridesKeyName(wallet, testnet))
            if (parseOverrides(old).isNotEmpty() && prefs[own] == null) prefs[own] = old
            prefs.remove(shared)
        }
    }

    /** Delete Account: that account's room indexers, on both networks (iOS bf7867f7
     *  `removeIndexerOverrides(forWallet:)`, audit 2026-12-07 L3). */
    suspend fun removeIndexerOverrides(wallet: String) {
        dataStore.edit { prefs ->
            for (testnet in listOf(false, true)) prefs.remove(stringPreferencesKey(walletOverridesKeyName(wallet, testnet)))
        }
    }

    /** Whether room senders' .kas avatars load (an avatar URL is anyone's, so it can be turned off). */
    val broadcastShowKnsAvatars: Flow<Boolean> = dataStore.data.map { it[KEY_SHOW_KNS_AVATARS] ?: true }

    /**
     * Accounts blocked in KaPost, per account: their room messages and pushes are left out too
     * (iOS 9e22075 `PublicChatStore.blockedSenders`). The same keys KaPost's block list uses, so
     * a Block from a room and one from a post are one list.
     */
    fun kapostsBlocked(walletAddress: String): Flow<Set<String>> =
        dataStore.data.map { it[blockedKey(walletAddress)] ?: emptySet() }

    fun kapostsMuted(walletAddress: String): Flow<Set<String>> =
        dataStore.data.map { it[mutedKey(walletAddress)] ?: emptySet() }

    suspend fun setKapostsBlocked(walletAddress: String, value: Set<String>) =
        dataStore.edit { it[blockedKey(walletAddress)] = value }

    suspend fun setKapostsMuted(walletAddress: String, value: Set<String>) =
        dataStore.edit { it[mutedKey(walletAddress)] = value }

    internal companion object {
        /** The one key every account shared before (mainnet the original), moved into the first
         *  account signed in after the update. */
        private val KEY_OVERRIDES = stringPreferencesKey("broadcast_indexer_overrides")
        private val KEY_OVERRIDES_TESTNET = stringPreferencesKey("broadcast_indexer_overrides.testnet")
        private val KEY_SHOW_KNS_AVATARS = booleanPreferencesKey("broadcast_show_kns_avatars")

        private fun blockedKey(walletAddress: String) = stringSetPreferencesKey("kaposts_blocked_$walletAddress")
        private fun mutedKey(walletAddress: String) = stringSetPreferencesKey("kaposts_muted_$walletAddress")

        /** One account's room indexers on one network: the shared key + "_" + the lowercased
         *  address (iOS bf7867f7 `walletIndexerOverridesKey`). */
        fun walletOverridesKeyName(wallet: String, testnet: Boolean): String =
            (if (testnet) "broadcast_indexer_overrides.testnet" else "broadcast_indexer_overrides") + "_" + wallet.lowercase()

        fun encodeOverrides(overrides: Map<String, String>): String =
            overrides.entries.joinToString("\n") { "${it.key}\u0000${it.value}" }

        fun parseOverrides(raw: String): Map<String, String> =
            raw.split('\n').mapNotNull { line ->
                val parts = line.split('\u0000')
                if (parts.size == 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) parts[0] to parts[1] else null
            }.toMap()
    }
}
