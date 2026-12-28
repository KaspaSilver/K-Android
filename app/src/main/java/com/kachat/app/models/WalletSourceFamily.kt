package com.kachat.app.models

import com.kachat.app.R

/**
 * Identity derivation-path family of the wallet a seed phrase was imported from. Different Kaspa
 * wallets put the same seed's funds and KNS domains on different BIP32 branches; import checks
 * every family for the words and opens the likeliest (iOS da467165,
 * [com.kachat.app.services.WalletService.findImportAccounts]). Ported from iOS's
 * `WalletSourceFamily` (`Services/WalletManager.swift`), whose rules were replicated from
 * KasWare's ADDRESS_TYPES/RESTORE_WALLETS constants and its `hd-keyring.ts` `_pubkeyFromIndex`
 * derivation switch.
 *
 * - [KASPA_STANDARD]: `m/44'/111111'/0'/0/{i}` (receive chain, normal final index). KaChat's own
 *   family, and also what KasWare, Kaspium, Kastle, Core Golang CLI, OKX and Ledger seed imports
 *   land on. (Kastle derives `m/44'/111111'/{account}'/0/{index}`; account 0 is byte-identical to
 *   this, and its secondary variant `m/44'/111111'/0'/0/{accountIndex}` falls inside the same
 *   scan range, so it needs no derivation code of its own.)
 * - [KASPA_LEGACY_972]: `m/44'/972/0'/0'/{i'}` — KDX and the Kaspanet Web Wallet. NOTE: 972 is
 *   deliberately NOT hardened (KasWare's hdPath string "m/44'/972/0'" has no apostrophe on 972
 *   and their keyring derives it normally), while the change level AND the final index ARE
 *   hardened.
 * - [CHAINGE]: `m/44'/111111'/0'/0'` — a single hardened leaf; Chainge wallets have exactly ONE
 *   address per seed, so only index 0 exists (iOS da467165 checks it on import).
 * - [ONE_KEY]: the standard `m/44'/111111'/0'/0/{i}` key, then a BIP340 taproot-style tweak —
 *   negate the private key when its compressed pubkey has an odd Y (0x03 prefix), then add
 *   taggedHash("TapTweak", xOnlyPubkey) mod n. The address derives from the tweaked key.
 *
 * Persisted by [name] on [com.kachat.app.services.WalletManager.Account.sourceFamily] — do not
 * rename the entries. A null/unknown stored value means [KASPA_STANDARD], which is exactly what
 * every account created before this feature existed used. The order is iOS's `allCases`: import's
 * ranking breaks ties by it, so the standard wallet wins when nothing tells them apart.
 */
enum class WalletSourceFamily {
    KASPA_STANDARD,
    KASPA_LEGACY_972,
    CHAINGE,
    ONE_KEY;

    /**
     * How import names this wallet type. Standard covers KaChat, KasWare, Kaspium, Kastle, Core
     * Golang CLI, OKX and Ledger, which all use the same addresses (iOS da467165 `displayName`).
     */
    fun displayName(context: android.content.Context): String = when (this) {
        KASPA_STANDARD -> context.getString(R.string.standard_kaspa_wallet)
        KASPA_LEGACY_972 -> "KDX / Kaspanet Web"
        CHAINGE -> "Chainge"
        ONE_KEY -> "OneKey"
    }

    /**
     * How many addresses import's auto-detect checks: the standard chain as deep as the old chatting address picker
     * went, since an account may still chat from any of them (iOS 03fbc59c, audit 2026-12-26 M3); the others only have
     * to be recognised (iOS da467165).
     */
    val importSearchDepth: IntRange
        get() = when (this) {
            KASPA_STANDARD -> 0..99
            KASPA_LEGACY_972, ONE_KEY -> 0..19
            CHAINGE -> 0..0
        }

    companion object {
        fun fromRaw(raw: String?): WalletSourceFamily =
            entries.firstOrNull { it.name == raw } ?: KASPA_STANDARD
    }
}

/** Which wallet type and address an import should open (iOS da467165). The default, Standard
 *  #0, is what import falls back to when nothing is found or the search can't run. */
data class ImportAccountChoice(
    val family: WalletSourceFamily = WalletSourceFamily.KASPA_STANDARD,
    val index: Int = 0,
)

/** An address import's auto-detect looked at
 *  ([com.kachat.app.services.WalletService.findImportAccounts], iOS da467165). */
data class ImportAccountCandidate(
    val family: WalletSourceFamily,
    val index: Int,
    val address: String,
    val balanceSompi: Long = 0L,
    val hasHistory: Boolean = false,
) {
    val choice: ImportAccountChoice get() = ImportAccountChoice(family, index)
    val id: String get() = "${family.name}-$index"

    companion object {
        /** How many emptied addresses past #0 import looks at, the last ones used first. */
        private const val MOVED_LOOKED_AT = 8

        /** How many addresses [movedAsks] asks about, at most. */
        private const val MOVED_ASKED = 12

        /**
         * The addresses import counts as used (iOS 03fbc59c): every #0 with history, and the last ones used past it -
         * emptied addresses of a long-used wallet could be dozens. [lastUsed] is each address's last use, null when it
         * wasn't answered in time: #0's alone is known then, as before.
         */
        fun withHistory(
            candidates: List<ImportAccountCandidate>,
            usedAtZero: Set<String>,
            lastUsed: Map<String, Long>?,
        ): Set<String> {
            if (lastUsed == null) return usedAtZero
            val pastZero = candidates.filter { it.index > 0 }.mapTo(HashSet()) { it.address }
            return usedAtZero + lastUsed.keys.filter { it !in pastZero } +
                lastUsed.entries.filter { it.key in pastZero }.sortedByDescending { it.value }.take(MOVED_LOOKED_AT).map { it.key }
        }

        /**
         * The positions in [found] ([ranked]'s order) to ask for notes K wrote to itself, to find an account whose
         * Chatting Address an older K moved off #0 (iOS 03fbc59c `likeliestMovedAccount`, audit 2026-12-26 M3). Empty
         * when nothing past #0 was found.
         */
        fun movedAsks(found: List<ImportAccountCandidate>): List<Int> {
            val standard = found.indices.filter { found[it].family == WalletSourceFamily.KASPA_STANDARD }
            if (standard.none { found[it].index > 0 }) return emptyList()
            return standard.take(MOVED_ASKED)
        }

        /**
         * The moved account's position in [found]: the first asked address that has notes of its own, when #0 has said it
         * has none itself - no answer from it is never "none". [answers] by position; null or absent = no answer. Null
         * when that isn't plain.
         */
        fun likeliestMoved(found: List<ImportAccountCandidate>, asked: List<Int>, answers: Map<Int, Boolean?>): Int? {
            if (asked.any { found[it].index == 0 && answers[it] != false }) return null
            return asked.filter { answers[it] == true }.minOrNull()
        }

        /** [found] with the one at [position] first, the others in their order. */
        fun leading(found: List<ImportAccountCandidate>, position: Int?): List<ImportAccountCandidate> {
            if (position == null || position <= 0 || position >= found.size) return found
            return listOf(found[position]) + found.filterIndexed { at, _ -> at != position }
        }

        /**
         * The candidates with funds or history, likeliest first: the wallet type holding the most
         * comes first, and each type's addresses are in index order, so the first entry is the
         * likeliest account. Empty when nothing has any activity (iOS da467165
         * `findImportAccounts`). [balances] by address (missing = 0); [withHistory] the addresses
         * with at least one transaction.
         */
        fun ranked(
            candidates: List<ImportAccountCandidate>,
            balances: Map<String, Long>,
            withHistory: Set<String>,
        ): List<ImportAccountCandidate> {
            val totals = mutableMapOf<WalletSourceFamily, Long>()
            val active = candidates.mapNotNull { candidate ->
                val checked = candidate.copy(
                    balanceSompi = balances[candidate.address] ?: 0L,
                    hasHistory = candidate.address in withHistory,
                )
                if (checked.balanceSompi <= 0L && !checked.hasHistory) return@mapNotNull null
                totals[checked.family] = (totals[checked.family] ?: 0L) + checked.balanceSompi
                checked
            }
            // Ties go to the earlier type, so the standard wallet wins when nothing tells them apart.
            return active.sortedWith(
                compareByDescending<ImportAccountCandidate> { totals[it.family] ?: 0L }
                    .thenBy { it.family.ordinal }
                    .thenBy { it.index }
            )
        }
    }
}
