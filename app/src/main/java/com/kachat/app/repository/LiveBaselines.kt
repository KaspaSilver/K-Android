package com.kachat.app.repository

import java.util.concurrent.ConcurrentHashMap

/**
 * Where each account's history ends and live traffic begins: the moment it first synced on this
 * phone (`AppSettingsRepository.liveNotificationBaseline`). Anything before it lands read and never
 * notifies. Kept per account, so a sync that outlives an account switch still judges its messages
 * by its own account's (iOS 345a03c3 `historyFloorMs`).
 *
 * iOS also saves how far an account had been read when it was left, as its switch forgets the sync
 * cursors. Here the cursors and each message's read mark stay in the database across a switch, so
 * nothing already fetched is ever new again.
 */
internal class LiveBaselines {
    private val byAccount = ConcurrentHashMap<String, Long>()

    fun isKnown(account: String): Boolean = byAccount.containsKey(account)

    fun set(account: String, baselineMs: Long) {
        byAccount[account] = baselineMs
    }

    /** Delete Account: a later import of it starts over. */
    fun forget(account: String) {
        byAccount.remove(account)
    }

    /** Before [account]'s baseline. Everything is while that isn't known yet; an unknown block time
     *  always is. */
    fun isHistory(blockTimeMs: Long?, account: String): Boolean =
        (blockTimeMs ?: 0L) < (byAccount[account] ?: Long.MAX_VALUE)
}
