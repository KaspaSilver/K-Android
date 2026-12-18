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

    // Timed Vaults (iOS 0c5a227d `WaitingPeriodManager.*Key`, `kachat_vault_*_v4_`): earlier contracts' keys are removed, never read
    fun holds(wallet: String) = "vault_holds_v4_${wallet.lowercase()}"
    /** The vaults, the deleted ones, and what's still to be done for them (iOS `Saved`). */
    fun vaults(wallet: String) = "vaults_v4_${wallet.lowercase()}"
    fun onSafe(wallet: String) = "vault_safe_v4_${wallet.lowercase()}"
    fun coins(wallet: String) = "vault_coins_v4_${wallet.lowercase()}"
    fun current(wallet: String) = "vault_current_v4_${wallet.lowercase()}"
    fun addresses(wallet: String) = "vault_addresses_v4_${wallet.lowercase()}"
    fun lookUp(wallet: String) = "vault_lookup_v4_${wallet.lowercase()}"
    fun sentAt(wallet: String) = "vault_sent_v4_${wallet.lowercase()}"
    fun payer(wallet: String) = "vault_payer_${wallet.lowercase()}"
    fun takeOut(wallet: String) = "vault_take_out_${wallet.lowercase()}"
    /** From Waiting Period and the vaults of earlier contracts (testnet): removed, never read. */
    fun oldWaitingKeys(wallet: String) = listOf(
        "waiting_waits_", "waiting_holds_", "waiting_holds_unreadable_", "waiting_looked_", "waiting_coins_", "waiting_current_",
        "waiting_addresses_", "waiting_lookup_",
    ).map { it + wallet.lowercase() } + com.kachat.app.util.SavedJsonList.asideKey("waiting_holds_${wallet.lowercase()}")

    // with each list's set-aside copy (`<key>_unreadable`, iOS 1c54aa68 `SavedList.setAside`)
    fun giftKeys(wallet: String) = listOf(
        giftsGiven(wallet), com.kachat.app.util.SavedJsonList.asideKey(giftsGiven(wallet)), giftsOpened(wallet), giftsOver(wallet),
        giftsLooked(wallet), giftsUnnoted(wallet),
    )
    fun waitingKeys(wallet: String) = listOf(
        vaults(wallet), com.kachat.app.util.SavedJsonList.asideKey(vaults(wallet)), holds(wallet), com.kachat.app.util.SavedJsonList.asideKey(holds(wallet)),
        onSafe(wallet), coins(wallet), current(wallet), lookUp(wallet), addresses(wallet), sentAt(wallet), payer(wallet), takeOut(wallet),
    ) + oldWaitingKeys(wallet)

    /** New words: no gift or waiting period of theirs to look for (iOS `WalletManager.createWallet`). */
    fun markNew(context: Context, wallet: String) {
        prefs(context).edit().putBoolean(giftsLooked(wallet), true)
            // nor invites made on another phone for a day (iOS 7e0a520b `InviteManager.lookedKey`)
            .putLong(com.kachat.app.services.invites.InviteManager.lookedKey(wallet), System.currentTimeMillis())
            .apply()
    }
}
