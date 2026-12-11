package com.kachat.app.services.covenants

import android.content.Context
import android.content.SharedPreferences

/**
 * Where Kaspa Gifts and Covenants keep what they know, by account address (so by network too, as every store here):
 * addresses, amounts and times only. No key, secret or link is ever saved: the words bring those back.
 * iOS bbb15042 keeps the same under `kachat_gifts_*` and `kachat_waiting_*`.
 */
internal object CovenantStore {
    private const val PREFS = "kachat_covenants"

    fun prefs(context: Context): SharedPreferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun giftsGiven(wallet: String) = "gifts_given_${wallet.lowercase()}"
    fun giftsOpened(wallet: String) = "gifts_opened_${wallet.lowercase()}"
    fun giftsOver(wallet: String) = "gifts_over_${wallet.lowercase()}"
    fun giftsLooked(wallet: String) = "gifts_looked_${wallet.lowercase()}"
    /** Gifts this account opened whose note to the giver isn't filed yet (iOS 7d3fc478 `kachat_gifts_opened_unnoted_`,
     *  audit 2026-12-07-3 M8). */
    fun giftsUnnoted(wallet: String) = "gifts_opened_unnoted_${wallet.lowercase()}"

    fun waits(wallet: String) = "waiting_waits_${wallet.lowercase()}"
    fun holds(wallet: String) = "waiting_holds_${wallet.lowercase()}"
    fun looked(wallet: String) = "waiting_looked_${wallet.lowercase()}"
    fun coins(wallet: String) = "waiting_coins_${wallet.lowercase()}"
    fun current(wallet: String) = "waiting_current_${wallet.lowercase()}"
    fun addresses(wallet: String) = "waiting_addresses_${wallet.lowercase()}"
    fun lookUp(wallet: String) = "waiting_lookup_${wallet.lowercase()}"

    // with each list's set-aside copy (`<key>_unreadable`, iOS 1c54aa68 `SavedList.setAside`)
    fun giftKeys(wallet: String) = listOf(
        giftsGiven(wallet), com.kachat.app.util.SavedJsonList.asideKey(giftsGiven(wallet)), giftsOpened(wallet), giftsOver(wallet),
        giftsLooked(wallet), giftsUnnoted(wallet),
    )
    fun waitingKeys(wallet: String) = listOf(
        waits(wallet), holds(wallet), com.kachat.app.util.SavedJsonList.asideKey(holds(wallet)), looked(wallet), coins(wallet),
        current(wallet), lookUp(wallet), addresses(wallet),
    )

    /** New words: no gift or waiting period of theirs to look for (iOS `WalletManager.createWallet`). */
    fun markNew(context: Context, wallet: String) {
        prefs(context).edit().putBoolean(giftsLooked(wallet), true).putBoolean(looked(wallet), true)
            // nor invites made on another phone for a day (iOS 7e0a520b `InviteManager.lookedKey`)
            .putLong(com.kachat.app.services.invites.InviteManager.lookedKey(wallet), System.currentTimeMillis())
            .apply()
    }
}
