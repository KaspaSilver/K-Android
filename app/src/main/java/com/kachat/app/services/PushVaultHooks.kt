package com.kachat.app.services

/**
 * What push needs from the Timed Vaults, set by the vault code (until it does, none and nothing):
 * - [addresses]: this account's vault addresses a withdrawal would be spent from, as the registration sends them
 *   (`vault_addresses`, iOS 8004db51 `PushNotificationManager.collectVaultAddresses` → `WaitingPeriodManager.pushAddresses`):
 *   a `vault_spent` push the moment one is spent, so a withdrawal nobody started here is seen while it can still be
 *   cancelled (kachat-indexer docs/VAULT_SPENT_PUSH.md).
 * - [isQuietReceive]: a closed Timed Vault's coins coming back, which K says once with the total (iOS 8004db51
 *   `QuietReceives`, `shared_quiet_receives_v1`): their Received KAS pushes show nothing.
 */
object PushVaultHooks {
    @Volatile
    var addresses: () -> List<String> = { emptyList() }

    @Volatile
    var isQuietReceive: (txId: String) -> Boolean = { false }

    /** Sorted and without repeats, as every other address list the registration sends. */
    fun currentAddresses(): List<String> = runCatching { addresses() }.getOrDefault(emptyList())
        .map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSortedSet().toList()

    fun quiet(txId: String?): Boolean =
        txId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { runCatching { isQuietReceive(it) }.getOrDefault(false) } ?: false
}
