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

    // Timed Vaults (iOS 0c5a227d `WaitingPeriodManager.*Key`, `kachat_vault_*_v6_` since 734f65fe): earlier contracts' keys are removed, never read
    fun holds(wallet: String) = "vault_holds_v6_${wallet.lowercase()}"
    /** The vaults, the deleted ones, and what's still to be done for them (iOS `Saved`). */
    fun vaults(wallet: String) = "vaults_v6_${wallet.lowercase()}"
    fun onSafe(wallet: String) = "vault_safe_v6_${wallet.lowercase()}"
    fun coins(wallet: String) = "vault_coins_v6_${wallet.lowercase()}"
    fun current(wallet: String) = "vault_current_v6_${wallet.lowercase()}"
    /** Kept across the 2026-12-21 and 2026-12-31 contracts: every send still refuses the addresses of vaults deleted before. */
    fun addresses(wallet: String) = "vault_addresses_v4_${wallet.lowercase()}"
    fun lookUp(wallet: String) = "vault_lookup_v6_${wallet.lowercase()}"
    fun sentAt(wallet: String) = "vault_sent_v6_${wallet.lowercase()}"
    /** The old contracts' addresses are in the deleted vaults' list (iOS 734f65fe `retiredKey`, audit 2026-12-21 L-Vaults). */
    fun retired(wallet: String) = "vault_v5_retired_${wallet.lowercase()}"
    fun payer(wallet: String) = "vault_payer_${wallet.lowercase()}"
    fun takeOut(wallet: String) = "vault_take_out_${wallet.lowercase()}"
    /** Returns keep a fresh address of their own: one shared with a Take Out tied the two together (iOS 75f61141, audit 2026-12-20). */
    fun returns(wallet: String) = "vault_returns_${wallet.lowercase()}"
    /** From Waiting Period and the vaults of earlier contracts (testnet): removed, never read. */
    fun oldWaitingKeys(wallet: String) = listOf(
        "waiting_waits_", "waiting_holds_", "waiting_holds_unreadable_", "waiting_looked_", "waiting_coins_", "waiting_current_",
        "waiting_addresses_", "waiting_lookup_",
        // the contracts before Put Back could go straight to the vault's address now (2026-12-21); the deleted vaults' addresses stay refused
        "vault_holds_v4_", "vaults_v4_", "vault_safe_v4_", "vault_coins_v4_", "vault_current_v4_", "vault_lookup_v4_", "vault_sent_v4_",
        "vault_v4_retired_",
        // before an escape's fee depended on what moves (2026-12-31)
        "vault_holds_v5_", "vaults_v5_", "vault_safe_v5_", "vault_coins_v5_", "vault_current_v5_", "vault_lookup_v5_", "vault_sent_v5_",
    ).map { it + wallet.lowercase() } +
        listOf("waiting_holds_", "vault_holds_v4_", "vaults_v4_", "vault_holds_v5_", "vaults_v5_").map { com.kachat.app.util.SavedJsonList.asideKey(it + wallet.lowercase()) }

    // with each list's set-aside copy (`<key>_unreadable`, iOS 1c54aa68 `SavedList.setAside`)
    fun giftKeys(wallet: String) = listOf(
        giftsGiven(wallet), com.kachat.app.util.SavedJsonList.asideKey(giftsGiven(wallet)), giftsOpened(wallet), giftsOver(wallet),
        giftsLooked(wallet), giftsUnnoted(wallet),
    )
    fun waitingKeys(wallet: String) = listOf(
        vaults(wallet), com.kachat.app.util.SavedJsonList.asideKey(vaults(wallet)), holds(wallet), com.kachat.app.util.SavedJsonList.asideKey(holds(wallet)),
        onSafe(wallet), coins(wallet), current(wallet), lookUp(wallet), addresses(wallet), sentAt(wallet), retired(wallet), payer(wallet), takeOut(wallet),
        returns(wallet),
    ) + oldWaitingKeys(wallet)

    /** New words: no gift or waiting period of theirs to look for (iOS `WalletManager.createWallet`). */
    fun markNew(context: Context, wallet: String) {
        val edit = prefs(context).edit()
        // on either network (iOS `accountAddressVariants`); a time, never `true`, which now means "never looked" (iOS 953af3a1,
        // audit 2026-12-21 L-Gifts)
        for (variant in com.kachat.app.util.KaspaNetwork.accountAddressVariants(wallet)) {
            edit.putLong(giftsLooked(variant), System.currentTimeMillis())
                // nor invites made on another phone for a day (iOS 7e0a520b `InviteManager.lookedKey`)
                .putLong(com.kachat.app.services.invites.InviteManager.lookedKey(variant), System.currentTimeMillis())
        }
        edit.apply()
    }
}
