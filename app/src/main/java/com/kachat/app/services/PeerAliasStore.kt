package com.kachat.app.services

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Every alias a contact has been seen sending to us under, per wallet.
 *
 * A 1:1 message is found on the indexer by (sender, alias), so an alias this device does not know
 * is a conversation it cannot hear. The contact row keeps ONE alias - the last handshake's - but
 * a peer can hold several: iOS keeps every legacy alias it has ever had for a conversation and
 * sends under the alphabetically first, which need not be the last one it announced, and aliases
 * restored or generated later are never announced at all. iOS's own receive path queries all of
 * its incoming aliases (ChatService.incomingAliases); this is Android's copy of that set, filled
 * from every handshake and from the peer's own transactions (see ChatRepository.discoverPeerAliases).
 */
@Singleton
class PeerAliasStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("kachat_peer_aliases", Context.MODE_PRIVATE)

    private fun key(wallet: String, contact: String) = "${wallet.lowercase()}|${contact.lowercase()}"

    // Audit 2026-12-05 M3: kept oldest first under this key (comma-joined), so only the newest
    // few are kept. The older unordered set under [key] is read once, then moved here.
    private fun orderedKey(wallet: String, contact: String) = "${key(wallet, contact)}|ordered"

    fun aliases(wallet: String, contact: String): Set<String> = load(wallet, contact).toSet()

    /** Oldest first. Drops what isn't the real alias format and keeps the newest
     *  [PeerAliasPolicy.MAX_PER_CHAT], writing back when that changed anything, so a store filled
     *  before the check heals. */
    @Synchronized
    private fun load(wallet: String, contact: String): List<String> {
        val ordered = prefs.getString(orderedKey(wallet, contact), null)?.split(',')?.filter { it.isNotEmpty() }
        val legacy = runCatching { prefs.getStringSet(key(wallet, contact), null)?.toSet() }.getOrNull()
        if (ordered == null && legacy == null) return emptyList()
        val healed = PeerAliasPolicy.heal(legacy.orEmpty(), ordered.orEmpty(), PeerAliasPolicy.MAX_PER_CHAT)
        if (legacy != null || healed != ordered) save(wallet, contact, healed)
        return healed
    }

    private fun save(wallet: String, contact: String, aliases: List<String>) {
        val editor = prefs.edit().remove(key(wallet, contact))
        if (aliases.isEmpty()) editor.remove(orderedKey(wallet, contact))
        else editor.putString(orderedKey(wallet, contact), aliases.joinToString(","))
        editor.apply()
    }

    /** Adds [alias] if it is in the real format; returns true when it was new. Only the newest
     *  [maxKept] are kept for this contact (16, accepted or not: iOS f5def5c8). */
    @Synchronized
    fun add(wallet: String, contact: String, alias: String, maxKept: Int = PeerAliasPolicy.MAX_PER_CHAT): Boolean {
        val clean = alias.trim()
        if (!PeerAliasPolicy.isValid(clean)) return false
        val current = load(wallet, contact)
        if (clean in current) return false
        save(wallet, contact, PeerAliasPolicy.heal(emptyList(), current + clean, maxKept))
        return true
    }

    /** Everything kept for [wallet]: it's going off this device (iOS bfe9f022). */
    @Synchronized
    fun removeAllData(wallet: String) {
        val prefix = "${wallet.lowercase()}|"
        val editor = prefs.edit()
        prefs.all.keys.filter { it.startsWith(prefix) }.forEach { editor.remove(it) }
        editor.apply()
    }
}
