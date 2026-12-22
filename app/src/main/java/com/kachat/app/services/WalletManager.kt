package com.kachat.app.services

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.kachat.app.models.WalletSourceFamily
import com.kachat.app.util.KaspaAddress
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import org.bitcoinj.crypto.ChildNumber
import org.bitcoinj.crypto.DeterministicKey
import org.bitcoinj.crypto.HDKeyDerivation
import org.bitcoinj.crypto.MnemonicCode
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * WalletManager — secure key lifecycle management.
 */
@Singleton
class WalletManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {

    companion object {
        /**
         * Bumped whenever the spending-address list changes here: hidden or shown, renamed, or a
         * new address handed out (iOS `RecentSpendingList.value = nil`, audit 2026-11-28 L12).
         * The 20 s list reuse ([com.kachat.app.ui.screens.RecentAddressListLoad]) is only fresh
         * while this is unchanged.
         */
        @Volatile
        var spendingListChanges: Long = 0L
            private set

        internal fun noteSpendingListChanged() { spendingListChanges++ }

        /** Fresh slots (owner, indices) just handed out as receive addresses: set by
         *  [AddressActivityNotifier], which starts their baselines at 0 (iOS f5def5c8
         *  `noteFreshAddressesHandedOut`). */
        @Volatile
        var freshAddressesHandedOut: ((owner: String, indices: List<Int>) -> Unit)? = null

        /** Audit 2026-12-05 M2: how far [chattingPrivateKey] looks for an earlier chatting address switched from before
         *  its index was saved. */
        private const val CHATTING_KEY_SEARCH = 500

        // Gson type tokens, resolved once. `object : TypeToken<...>() {}` allocates a fresh
        // anonymous class instance and walks reflection every time it is evaluated, and these sat
        // inside functions called on nearly every screen.
        private val ACCOUNTS_TYPE = object : TypeToken<List<Account>>() {}.type
        private val SPENDING_CACHE_TYPE = object : TypeToken<List<CachedSpendingAddress>>() {}.type
        private val USED_ADDRESSES_TYPE = object : TypeToken<Set<String>>() {}.type
        private val USED_ADDRESSES_LIST_TYPE = object : TypeToken<List<String>>() {}.type

        /** The spending and quantum chain nodes of the signed-in account, held a minute (iOS 1c54aa68
         *  `DerivedNodeCache`, audit 2026-12-10-2 L11): every spending key, address and sweep redid the PBKDF2 seed.
         *  Here, not on the instance, so it exists before any init block runs. */
        private val derivedNodes = DerivedNodeCache()

        /** The newest this many used addresses are kept per account (iOS 1c54aa68 `usedAddressCacheCap`). */
        const val USED_ADDRESS_CAP = 20_000

        /** [stored] (oldest first) with [added] after it, each once, the oldest dropped past [cap]. */
        fun usedAddressesCapped(stored: List<String>, added: List<String>, cap: Int = USED_ADDRESS_CAP): List<String> {
            val seen = LinkedHashSet(stored)
            for (address in added) seen.add(address)
            val all = seen.toList()
            return if (all.size > cap) all.drop(all.size - cap) else all
        }

        /**
         * True when [written] (the account list read back after an import / create) still holds
         * every account of [previous] with its seed and passphrase intact - the one being
         * (re)imported at [newAddress] aside, since it is the same account coming back (iOS
         * snapshotStoredWallet's read-back, 9758568 / IOS-016).
         */
        internal fun accountsKeptIntact(previous: List<Account>, written: List<Account>?, newAddress: String): Boolean {
            if (written == null || written.none { com.kachat.app.util.KaspaNetwork.isSameAccount(it.address, newAddress) }) return false
            return previous
                .filter { !com.kachat.app.util.KaspaNetwork.isSameAccount(it.address, newAddress) }
                .all { p ->
                    written.any { w ->
                        com.kachat.app.util.KaspaNetwork.isSameAccount(w.address, p.address) &&
                            w.mnemonic == p.mnemonic && (w.passphrase ?: "") == (p.passphrase ?: "") &&
                            passphraseFormOf(w) == passphraseFormOf(p)
                    }
                }
        }

        /**
         * The one place a BIP39 seed is made (audit XP-013). BIP39 says
         * seed = PBKDF2(NFKD(mnemonic), "mnemonic" + NFKD(passphrase)), as iOS, Desktop and the
         * extension do; bitcoinj's [MnemonicCode.toSeed] hashes the strings as given, so the
         * normalization happens here. [PassphraseForm.RAW] is the pre-fix Android derivation
         * (the passphrase exactly as typed), kept only for accounts saved before the fix whose
         * passphrase NFKD changes, so their addresses never move.
         */
        internal fun seedFor(
            words: List<String>,
            passphrase: String,
            form: PassphraseForm = PassphraseForm.NFKD
        ): ByteArray = when (form) {
            PassphraseForm.NFKD -> MnemonicCode.toSeed(words.map { nfkd(it) }, nfkd(passphrase))
            PassphraseForm.RAW -> MnemonicCode.toSeed(words, passphrase)
        }

        internal fun nfkd(text: String): String =
            java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFKD)

        /**
         * How [account]'s seed is made. Its [Account.passphraseForm] flag when set. A record
         * without the flag was saved before the fix: if NFKD leaves its passphrase unchanged
         * (no passphrase, ASCII, or already decomposed) both forms give the same seed, so it is
         * standard; otherwise it keeps the raw derivation it was created with.
         */
        internal fun passphraseFormOf(account: Account): PassphraseForm =
            when (account.passphraseForm) {
                PassphraseForm.RAW.stored -> PassphraseForm.RAW
                PassphraseForm.NFKD.stored -> PassphraseForm.NFKD
                else -> {
                    val pass = account.passphrase ?: ""
                    if (pass == nfkd(pass)) PassphraseForm.NFKD else PassphraseForm.RAW
                }
            }

        private const val SECURE_PREFS_NAME = "kachat_secure_prefs"
        private const val PREF_ACCOUNTS = "accounts"
        private const val PREF_ACTIVE_ADDRESS = "active_address"
        /** Deleted accounts' addresses whose local data wipe hasn't finished yet. */
        private const val PREF_PENDING_ACCOUNT_WIPES = "pending_account_wipes"
        private const val PREF_LOGGED_OUT = "logged_out"
        private const val PREF_HIDDEN_SPENDING_ADDRESSES = "hidden_spending_addresses"
        private const val PREF_SPENDING_ADDRESS_LABELS = "spending_address_labels"
        private const val PREF_SPENDING_UTXO_LABELS = "spending_utxo_labels"
        private const val PREF_SPENDING_ADDRESS_CACHE = "spending_address_cache"
        private const val PREF_USED_SPENDING_ADDRESSES = "used_spending_addresses"
        /** iOS 09c9e601: the used-address list's writes coalesced over 1 s. */
        internal const val USED_WRITE_DELAY_MS = 1_000L
        private const val PREF_MANAGE_ADDRESSES_SNAPSHOT = "manage_addresses_snapshot"
        private const val PREF_QUANTUM_SPENT_ADDRESSES = "quantum_spent_addresses"

        // bitcoinj's own `MnemonicCode.INSTANCE` static initializer loads its wordlist via
        // `Class.getResourceAsStream`, which is documented by bitcoinj itself as "Won't work on
        // Android" — it fails silently there, leaving INSTANCE null and crashing every wallet
        // create/import with an NPE. Bundle the identical wordlist bitcoinj ships internally as
        // an Android asset and initialize INSTANCE from it manually instead.
        private const val WORDLIST_ASSET_NAME = "bip39-wordlist-english.txt"
        private const val WORDLIST_SHA256 = "ad90bf3beb7b0eb7e5acd74727dc0da96e0a280a258354e7293fb7e211ac03db"

        @Volatile private var instance: WalletManager? = null

        // --- Quantum-safe chain (KIP-22; see the spending-address section below) ---------------

        /**
         * Quantum addresses live in the same Int index space as the legacy spending chain, offset
         * by this base, so every API that passes a spending index (send sources, coin control,
         * labels, the hidden set, the primary pointer, the address cache) works for both chains
         * unchanged. Index `base + n` is quantum chain index `n` (iOS
         * `WalletManager.quantumIndexBase`).
         */
        const val QUANTUM_INDEX_BASE = 1_000_000

        fun isQuantumIndex(index: Int): Boolean = index >= QUANTUM_INDEX_BASE

        /** The number people see for a spending address (iOS d1844582 `addressNumber(forIndex:)`).
         *  The Chatting Address is #0, so the legacy chain's first slot shows as #1; the quantum
         *  chain has no chatting address and starts at #0. */
        fun addressNumber(index: Int): Int =
            if (isQuantumIndex(index)) index - QUANTUM_INDEX_BASE else index + 1

        /** A spending row's number, both chains named "Address #n"; the shield is what tells the
         *  chains apart (iOS `SpendingAddressEntry.displayTitle`). In the app's language (iOS
         *  5d9bb760, audit 2026-12-01 M11: the existing "Address #%lld" key); English where no app
         *  context is set up (unit tests). */
        fun spendingAddressTitle(index: Int): String {
            val number = addressNumber(index)
            return runCatching { com.kachat.app.util.tr(com.kachat.app.R.string.address_number, number) }
                .getOrElse { "Address #$number" }
        }

        /**
         * The legacy chain's revealed bound: the stored max, widened by the primary only while the
         * primary is a legacy index - a quantum primary (index >= [QUANTUM_INDEX_BASE]) must never
         * widen the legacy chain (iOS `maxSpendingAddressIndex`). A stored max in quantum space is
         * ignored too: either term at 1,000,000+ would make every 0..max loop derive a million
         * legacy addresses (iOS 28ecee0, the launch hang).
         */
        fun legacyMaxSpendingIndex(account: Account): Int = maxOf(
            if (isQuantumIndex(account.maxSpendingAddressIndex)) 0 else account.maxSpendingAddressIndex,
            if (isQuantumIndex(account.spendingAddressIndex)) 0 else account.spendingAddressIndex,
        )

        /** [isFreshIndexTaken]'s rule, pure for tests (iOS e0ecf6ec). Either chain (iOS 7d3fc478 `isFreshIndexTaken`,
         *  kept from cf8b57dd): a quantum slot handed out (a request's, the retired Receive pointer) is taken too. */
        internal fun freshIndexTaken(index: Int, waiting: Set<Int>, handedOut: Set<Int>, receivePointer: Int?, holds: Collection<Int>): Boolean =
            index in waiting || index in handedOut || receivePointer == index || index in holds

        /** The quantum chain's floor from Receive (iOS 7d3fc478 `retireQuantumReceivePointer`, audit 2026-12-08-2 L18,
         *  2026-12-08-3 L14): the pointer while it's a quantum slot (builds 10 and 11 handed those out), else the
         *  retired one; null when neither is quantum. Fresh quantum slots (change, requests, Generate) go past it.
         *  Pure, for tests. */
        internal fun receiveQuantumFloor(pointer: Int?, retired: Int?): Int? =
            listOfNotNull(pointer?.takeIf { isQuantumIndex(it) }, retired?.takeIf { isQuantumIndex(it) }).maxOrNull()

        /** One past [legacyMax], past every slot [taken] says is handed out; bounded, so a
         *  corrupt pointer or hold can never spin here (iOS `nextFreshRegularIndex`'s 1000). */
        internal fun nextFreshIndex(legacyMax: Int, taken: (Int) -> Boolean): Int {
            var index = legacyMax + 1
            repeat(1000) {
                if (!taken(index)) return index
                index += 1
            }
            return index
        }

        /** The highest quantum chain index [account] has revealed; -1 before the first one. */
        fun maxQuantumIndex(account: Account): Int = account.maxQuantumAddressIndex ?: -1

        /** The next fresh quantum slot (public index): one past [maxQuantumIndex] (chain index;
         *  -1 = none revealed) and past every slot in [inFlight] (public indices a send picked
         *  for its change and has not revealed yet). */
        internal fun nextFreshQuantumIndex(maxQuantumIndex: Int, inFlight: Collection<Int>, receiveIndex: Int? = null): Int {
            val revealed = QUANTUM_INDEX_BASE + maxQuantumIndex + 1
            val pending = inFlight.maxOrNull()
            val next = if (pending == null) revealed else maxOf(revealed, pending + 1)
            // Past the Receive QR's slot when that is further on: warming the QR picks a slot
            // without listing it, so the chain's end doesn't cover it, and change or a request
            // must never be handed the address the QR gives out (iOS 4f8e14bb).
            return if (receiveIndex != null && receiveIndex >= next) receiveIndex + 1 else next
        }

        /** How many used slots [verifyFreshQuantumIndex] skips at most (iOS
         *  `verifiedFreshQuantumIndex`'s 20). */
        const val MAX_USED_FRESH_QUANTUM_SKIPS = 20

        /**
         * iOS `verifiedFreshQuantumIndex`'s walk (da2c8e2, IOS-101 / AND-049): [next] is the
         * fresh slot (public index) as things stand; while [isUsed] says its [address] already has
         * history it is [skip]ped (the chain's end raised past it) and the next one asked, up to
         * [MAX_USED_FRESH_QUANTUM_SKIPS] times. A slot whose address can't be derived, or whose
         * check can't be answered (null), is taken as is - an unreachable server never blocks a
         * send. [skip] answers false when the probe's account has been removed meanwhile (iOS
         * 6891935, IOS-109 / AND-056): nothing more is written, and the slot past the used one is
         * returned unchecked.
         */
        internal suspend fun firstFreshQuantumSlot(
            next: () -> Int,
            address: suspend (Int) -> String?,
            isUsed: suspend (String) -> Boolean?,
            skip: (Int) -> Boolean,
        ): Int = firstFreshQuantumSlot(next, address, isUsed, skip, unknownIsTaken = false) ?: next()

        /**
         * [firstFreshQuantumSlot], and with [unknownIsTaken] a slot whose used check couldn't be read (or whose address
         * couldn't be worked out) gives null - nothing handed out - instead of counting as fresh. Payment requests pass
         * it: a request to an address already used elsewhere is what the check is for (iOS 1c54aa68 `unknownIsTaken`,
         * audit 2026-12-10-4 L5). Change and Generate keep the old answer, so a send doesn't fail on a slow REST API.
         */
        internal suspend fun firstFreshQuantumSlot(
            next: () -> Int,
            address: suspend (Int) -> String?,
            isUsed: suspend (String) -> Boolean?,
            skip: (Int) -> Boolean,
            unknownIsTaken: Boolean,
        ): Int? {
            var index = next()
            repeat(MAX_USED_FRESH_QUANTUM_SKIPS) {
                val candidate = address(index) ?: return if (unknownIsTaken) null else index
                val used = isUsed(candidate)
                if (used == null && unknownIsTaken) {
                    runCatching { android.util.Log.i("WalletManager", "Couldn't check a fresh slot for a payment request; not handing it out") }
                    return null
                }
                if (used != true) return index
                if (!skip(index)) return index + 1
                index = next()
            }
            return index
        }

        /**
         * The public slots one allocation on an account takes (iOS fb2323e, IOS-109 / AND-056
         * follow-up): [count] in a row from THAT account's fresh slot - past [revealedMax], its
         * quantum bound, and [inFlight], its own sends' change picks - whichever account is
         * active. Null, so nothing is taken or written, when [revealedMax] is null: the account
         * has been removed since its probe started.
         */
        /** The indices of [owner]'s keys ("owner:index") in [handedOut]; an owner is a full address, so its own ':'
         *  never splits it. */
        internal fun indicesHandedOut(handedOut: Collection<String>, owner: String): List<Int> {
            val prefix = "$owner:"
            return handedOut.mapNotNull { key -> key.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)?.toIntOrNull() }
        }

        internal fun freshQuantumAllocation(revealedMax: Int?, inFlight: Collection<Int>, count: Int, receiveIndex: Int? = null): List<Int>? {
            if (revealedMax == null || count <= 0) return null
            val first = nextFreshQuantumIndex(revealedMax, inFlight, receiveIndex)
            return List(count) { first + it }
        }

        // --- Writes after a send land on the account it started on (iOS ca09dd0, IOS-109 / AND-056)

        /** Whether a write meant for [owner] may go ahead: [owner] null means the active account
         *  (always), otherwise it must still be saved - a send's account removed while the network
         *  answered gets nothing (iOS `accountStillSaved(owner)`). */
        internal fun ownerStillSaved(accounts: List<Account>, owner: String?): Boolean =
            owner == null || accounts.any { it.address == owner }

        /**
         * The account list [setSpendingAddressIndex] writes (iOS `setActiveSpendingAddress(_:owner:)`,
         * ca09dd0): [owner]'s primary moved to [index] and its own chain's bound raised to cover it -
         * a quantum index never touches the legacy bound - and every other account left as is,
         * whichever one is active. Null, so nothing is written, once [owner] has been removed.
         */
        internal fun withSpendingAddressIndex(accounts: List<Account>, owner: String, index: Int): List<Account>? {
            if (index < 0 || accounts.none { it.address == owner }) return null
            return accounts.map {
                when {
                    it.address != owner -> it
                    isQuantumIndex(index) -> it.copy(
                        spendingAddressIndex = index,
                        maxQuantumAddressIndex = maxOf(maxQuantumIndex(it), index - QUANTUM_INDEX_BASE),
                    )
                    else -> it.copy(spendingAddressIndex = index, maxSpendingAddressIndex = maxOf(it.maxSpendingAddressIndex, index))
                }
            }
        }

        /**
         * What [revealSpendingAddress] writes for one account (iOS `revealSpendingAddress(at:owner:)`,
         * ca09dd0): [account]'s record with its own chain's bound raised to [index] when it is past
         * it, and its [hidden] set with the slots the raise newly covers added and [index] itself
         * taken out (listed). Null, so nothing is written, when [account] is null - removed.
         */
        internal fun spendingReveal(account: Account?, hidden: Set<Int>, index: Int): Pair<Account, Set<Int>>? {
            if (account == null || index < 0) return null
            var record: Account = account
            var newlyCovered: List<Int> = emptyList()
            if (isQuantumIndex(index)) {
                val quantumIndex = index - QUANTUM_INDEX_BASE
                val currentMax = maxQuantumIndex(account)
                if (quantumIndex > currentMax) {
                    record = account.copy(maxQuantumAddressIndex = quantumIndex)
                    newlyCovered = ((currentMax + 1) until quantumIndex).map { QUANTUM_INDEX_BASE + it }
                }
            } else {
                val currentMax = legacyMaxSpendingIndex(account)
                if (index > currentMax) {
                    record = account.copy(maxSpendingAddressIndex = index)
                    newlyCovered = ((currentMax + 1) until index).toList()
                }
            }
            return record to (hidden + newlyCovered - index)
        }

        /** Whether [index] is a slot [account]'s chain hasn't revealed yet, so a reveal of it hands
         *  it out now (iOS 09c9e601 `revealSpendingAddress` `newlyRevealed`). */
        internal fun isNewlyRevealed(account: Account, index: Int): Boolean =
            if (isQuantumIndex(index)) index - QUANTUM_INDEX_BASE > maxQuantumIndex(account)
            else index > legacyMaxSpendingIndex(account)

        /**
         * The hidden set a reveal leaves (iOS 09c9e601 `revealSpendingAddress(at:owner:shown:)`):
         * [revealed] is [spendingReveal]'s, with [index] listed. [shown] false (a receive address
         * handed out, waiting for its first payment) keeps [index] hidden only when this call
         * newly revealed it or it was already hidden: never an address you can see (audit
         * 2026-11-28 L1, M4). Second: whether [index] now waits for its first payment.
         */
        internal fun revealHidden(revealed: Set<Int>, index: Int, shown: Boolean, newlyRevealed: Boolean, wasHidden: Boolean): Pair<Set<Int>, Boolean> {
            if (shown) return revealed to false
            val waits = newlyRevealed || wasHidden
            return (if (waits) revealed + index else revealed) to waits
        }

        /** The receive addresses waiting for a payment that now hold Kaspa: back on Manage
         *  Addresses by themselves (iOS 09c9e601 `getSpendingAddressList`). */
        internal fun fundedWaitingIndices(waiting: Set<Int>, addressByIndex: Map<Int, String>, balances: Map<String, Long>): Set<Int> =
            waiting.filter { index -> (addressByIndex[index]?.let { balances[it] } ?: 0L) > 0L }.toSet()

        /** The signature-script size a send from [spendingIndex] prices per input: a quantum
         *  source pushes its redeem script after the signature (iOS `kip22SignatureScriptSize`),
         *  anything else is the plain 66-byte Schnorr push. Null = the chatting address. */
        fun signatureScriptSize(spendingIndex: Int?): Int =
            if (spendingIndex != null && isQuantumIndex(spendingIndex)) com.kachat.app.util.KaspaMass.KIP22_SIGNATURE_SCRIPT_LEN
            else com.kachat.app.util.KaspaMass.SCHNORR_SIGNATURE_SCRIPT_LEN

        /** The legacy spending chain node m/44'/111111'/1'/0 of [seed] - see [spendingChainKey]. */
        internal fun spendingChainNode(seed: ByteArray): DeterministicKey {
            val masterKey = HDKeyDerivation.createMasterPrivateKey(seed)
            val key44h = HDKeyDerivation.deriveChildKey(masterKey, ChildNumber(44, true))
            val keyKaspaH = HDKeyDerivation.deriveChildKey(key44h, ChildNumber(111111, true))
            val keyAccountH = HDKeyDerivation.deriveChildKey(keyKaspaH, ChildNumber(1, true))
            return HDKeyDerivation.deriveChildKey(keyAccountH, ChildNumber(0, false))
        }

        /** A legacy (P2PK, version 0) spending address of [key], encoded for the network this
         *  launch runs on. */
        internal fun addressFromKey(key: DeterministicKey): String {
            val pubKey = key.pubKey
            val xOnlyPubKey = if (pubKey.size == 33) pubKey.sliceArray(1..32) else pubKey
            return KaspaAddress.encode(com.kachat.app.util.KaspaNetwork.hrp, 0x00, xOnlyPubKey)
        }

        /** The quantum chain node m/22'/111111'/0'/0 (KIP-0022) of [seed]. */
        internal fun quantumChainNode(seed: ByteArray): DeterministicKey {
            val master = HDKeyDerivation.createMasterPrivateKey(seed)
            val purpose = HDKeyDerivation.deriveChildKey(master, ChildNumber(22, true))
            val coinType = HDKeyDerivation.deriveChildKey(purpose, ChildNumber(111111, true))
            val account = HDKeyDerivation.deriveChildKey(coinType, ChildNumber(0, true))
            return HDKeyDerivation.deriveChildKey(account, ChildNumber(0, false))
        }

        /** The KIP-22 redeem script of [key]: `0x20 <x-only key> OP_CHECKSIG` - the .kachat
         *  registry's own P2PK script builder. Spends push it after the signature. */
        internal fun quantumRedeemScript(key: DeterministicKey): ByteArray {
            val pubKey = key.pubKey
            val xOnly = if (pubKey.size == 33) pubKey.sliceArray(1..32) else pubKey
            return com.kachat.app.services.kachatnames.KachatNames.Codec.p2pkScript(xOnly)
        }

        /** The quantum address at chain index [quantumIndex] under [chain]: the P2SH of its
         *  redeem script, through the same helpers the .kachat registry uses on chain every day.
         *  Encoded for the network this launch runs on. */
        internal fun quantumAddress(chain: DeterministicKey, quantumIndex: Int): String {
            val key = HDKeyDerivation.deriveChildKey(chain, ChildNumber(quantumIndex, false))
            val p2sh = com.kachat.app.services.kachatnames.KachatNames.Codec.p2shScript(quantumRedeemScript(key))
            return com.kachat.app.services.kachatnames.KachatNamesService.p2shAddress(p2sh)
                ?: throw IllegalStateException("Could not encode the quantum address")
        }

        /** [indices]' spending addresses, each chain through its own node - a quantum index never
         *  touches the legacy m/44' chain; a node is only made when one of its indices is asked. */
        internal fun deriveChainAddresses(
            indices: Collection<Int>,
            legacyNode: () -> DeterministicKey,
            quantumNode: () -> DeterministicKey,
        ): Map<Int, String> {
            val derived = HashMap<Int, String>()
            val legacy = indices.filter { it >= 0 && !isQuantumIndex(it) }
            val quantum = indices.filter { isQuantumIndex(it) }
            if (legacy.isNotEmpty()) {
                val chainKey = legacyNode()
                for (index in legacy) derived[index] = addressFromKey(HDKeyDerivation.deriveChildKey(chainKey, ChildNumber(index, false)))
            }
            if (quantum.isNotEmpty()) {
                val quantumKey = quantumNode()
                for (index in quantum) derived[index] = quantumAddress(quantumKey, index - QUANTUM_INDEX_BASE)
            }
            return derived
        }

        /** True when [address] is the active account's own chatting address - the chat with
         *  yourself (iOS `WalletManager.shared.currentWallet?.publicAddress`). */
        fun isOwnChattingAddress(address: String): Boolean {
            val own = instance?.activeAddressFlow?.value ?: return false
            return address.trim().equals(own.trim(), ignoreCase = true)
        }
    }

    init {
        if (MnemonicCode.INSTANCE == null) {
            MnemonicCode.INSTANCE = context.assets.open(WORDLIST_ASSET_NAME).use {
                MnemonicCode(it, WORDLIST_SHA256)
            }
        }
    }

    data class Account(
        val name: String,
        val address: String,
        val mnemonic: String,
        // Gson deserializes old-shape stored JSON (from before this field existed) with this
        // defaulted to 0 — verified in WalletManagerTest's Gson round-trip test, since every
        // existing on-device account depends on that being true. See deriveSpendingAddress.
        val spendingAddressIndex: Int = 0,
        // Highest spending-chain index the Manage Addresses screen has ever generated/shown —
        // distinct from [spendingAddressIndex] (which is the address "Pay in Kaspa" currently
        // sources from). Generating a new address raises this without changing which one is
        // active; same Gson zero-default behavior as spendingAddressIndex above for old JSON.
        val maxSpendingAddressIndex: Int = 0,
        // Optional BIP39 passphrase (the "25th word"). Combined with the mnemonic during seed
        // derivation (see [deriveKey]) to unlock a distinct, hidden account. Gson defaults this to
        // "" for accounts stored before this field existed (empty = no passphrase = identical
        // derivation to before), so no migration is needed — same mechanism as the two indices
        // above. Persisted inside the already-encrypted prefs, so it rides the Keystore-backed
        // encryption like the mnemonic itself.
        val passphrase: String = "",
        // [WalletSourceFamily] name — which wallet this seed was imported from, i.e. which BIP32
        // branch its identity (chatting) address lives on. Deliberately nullable rather than
        // defaulted: Gson deserializes old-shape stored JSON field-by-field without running the
        // Kotlin constructor, so an absent field lands as null, and
        // [WalletSourceFamily.fromRaw] maps null to KASPA_STANDARD — exactly what every account
        // created before this feature existed used.
        val sourceFamily: String? = null,
        // Index on the identity chain this account's chatting address is derived at. 0 for every
        // create and every plain import; nonzero only when the user picked a different address in
        // the import wizard's "Change Chatting Address" step. Same Gson zero-default behavior as
        // the two spending indices above.
        val chattingAddressIndex: Int = 0,
        // [PassphraseForm.stored]: how the BIP39 seed is made from [passphrase] (audit XP-013).
        // "nfkd" on every record saved since the fix; "raw" on a record saved before it whose
        // passphrase NFKD changes. Null only on records from before the field existed, until the
        // one-time stamp in init; [passphraseFormOf] resolves those the same way.
        val passphraseForm: String? = null,
        // The highest quantum-safe (KIP-22) chain index ever revealed, or null before the first
        // one (iOS `maxQuantumAddressIndex`'s -1). Its own bound, kept apart from
        // [maxSpendingAddressIndex]: the legacy max must never see base-space values. Nullable so
        // Gson leaves old records at "none" rather than 0 (which would reveal slot 0 unasked).
        val maxQuantumAddressIndex: Int? = null
    ) {
        /** Name and address only: the data class default would print the recovery phrase and
         *  passphrase into any log or crash report that formats an Account (audit 2026-12-07 L24).
         *  equals/hashCode/copy stay generated. */
        override fun toString(): String = "Account(name=$name, address=$address)"
    }

    /** How a passphrase enters the BIP39 seed - see [seedFor]. */
    enum class PassphraseForm(val stored: String) {
        /** BIP39: NFKD-normalized. Every account saved since audit XP-013's fix. */
        NFKD("nfkd"),
        /** The passphrase exactly as typed: Android before the fix. Legacy records only. */
        RAW("raw"),
    }

    private val gson = Gson()

    /**
     * When an account was first added to this device, in epoch millis, stamped once and never
     * moved. Keyed by address in the same encrypted prefs rather than added to [Account]: the
     * value has to survive the account record being rewritten (an import of a seed already here
     * replaces its Account wholesale), which is exactly where a field on the record would be
     * lost. Absent means the account predates this being recorded.
     */
    private fun addedAtKey(address: String) = "account_added_at_$address"

    /** Stamps [address]'s added-on date if it has none yet, on either network's encoding: the
     *  same account re-imported on the other network has already arrived (iOS isSameAccount,
     *  d23e6f7a). Idempotent. */
    private fun stampAccountAddedAt(address: String) {
        if (com.kachat.app.util.KaspaNetwork.accountAddressVariants(address).any { sharedPrefs.contains(addedAtKey(it)) }) return
        sharedPrefs.edit().putLong(addedAtKey(address), System.currentTimeMillis()).apply()
    }

    /** Epoch millis this account was added, or null for one that predates the stamp. Read under
     *  every encoding of the account, the address itself first. */
    fun accountAddedAt(address: String): Long? =
        com.kachat.app.util.KaspaNetwork.accountAddressVariants(address).firstNotNullOfOrNull { variant ->
            sharedPrefs.getLong(addedAtKey(variant), 0L).takeIf { it > 0L }
        }

    private val masterKey = MasterKey.Builder(context)
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()

    private val sharedPrefs = EncryptedSharedPreferences.create(
        context,
        SECURE_PREFS_NAME,
        masterKey,
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    /**
     * Returns true if at least one wallet has been created/imported.
     */
    fun hasWallet(): Boolean {
        return getAccounts().isNotEmpty()
    }

    /**
     * The parsed account list, held in memory.
     *
     * [getActiveAccount] and [getAddress] sit behind about 170 call sites across the app -
     * repositories, view models, composables - and every one of them used to mean a
     * SharedPreferences read, a fresh `TypeToken` anonymous class, and a full Gson parse of the
     * whole blob. `getActiveAccount` did it twice when no active address was stored. That is a
     * lot of reflection for data that changes when the user adds or switches an account.
     *
     * Invalidated by [saveAccounts] and [wipe], which are the only two things that write it.
     */
    @Volatile private var accountsCache: List<Account>? = null

    /**
     * Held by every read-modify-write of the stored account list ([updateAccounts], create,
     * import). Each one rewrites the whole list from what it read, so two at once - a background
     * index write racing a create or an import - could put back a list without the other's
     * change, a just-created account's seed included. Taken after [spendingIndexAllocationLock]
     * where both are held, never before it.
     */
    private val accountsWriteLock = Any()

    init {
        stampLegacyPassphraseForms()
    }

    /**
     * One-time, on the first launch after audit XP-013's fix: flags every saved record with the
     * passphrase form it was created with, so a record from before the fix keeps deriving the
     * same addresses ("raw" when NFKD changes its passphrase, "nfkd" otherwise) however it is
     * rewritten later. Leaves the stored list alone if it can't be read.
     */
    private fun stampLegacyPassphraseForms() {
        try {
            val json = sharedPrefs.getString(PREF_ACCOUNTS, null) ?: return
            val parsed: List<Account?> = gson.fromJson<List<Account?>>(json, ACCOUNTS_TYPE) ?: return
            if (parsed.any { it == null }) return
            val records = parsed.filterNotNull()
            if (records.none { it.passphraseForm == null }) return
            val stamped = records.map {
                if (it.passphraseForm != null) it else it.copy(passphraseForm = passphraseFormOf(it).stored)
            }
            sharedPrefs.edit().putString(PREF_ACCOUNTS, gson.toJson(stamped)).apply()
            accountsCache = null
        } catch (e: Exception) {
            // Unflagged records still resolve correctly through passphraseFormOf.
            android.util.Log.w("WalletManager", "passphrase form stamp skipped", e)
        }
    }

    private fun getAccounts(): List<Account> {
        accountsCache?.let { return it }
        val json = sharedPrefs.getString(PREF_ACCOUNTS, null) ?: return emptyList<Account>().also { accountsCache = it }
        val parsed = try {
            gson.fromJson<List<Account>>(json, ACCOUNTS_TYPE) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        // The same key's address on the network this launch runs on - an account saved as
        // kaspa: appears as its kaspatest: address on testnet and back again after (iOS
        // walletOnCurrentNetwork, bdae4b7). One key is one account on either network, so a list
        // holding both encodings keeps one (iOS updateSavedAccounts / 741c005).
        val onNetwork = parsed
            .map { it.copy(address = com.kachat.app.util.KaspaNetwork.reencode(it.address)) }
            .distinctBy { it.address.lowercase() }
        accountsCache = onNetwork
        return onNetwork
    }

    /** Thrown when an import / create would leave an account already on this device without its
     *  keys - nothing has been changed when it is thrown. */
    class AccountsNotKeptException(message: String) : Exception(message)

    private fun accountsNotKept() =
        AccountsNotKeptException(context.getString(com.kachat.app.R.string.current_account_keys_not_backed_up))

    /**
     * The accounts already saved on this device, for a write that will replace the stored list
     * (import, create). Throws [AccountsNotKeptException] when a stored list exists but can't be
     * read: [getAccounts] would read it as empty, and writing the new list would then drop every
     * other account's seed - the Android form of iOS IOS-016 (the keys must be safely kept
     * before anything is overwritten).
     */
    private fun accountsForReplacingWrite(): List<Account> {
        val json = try {
            sharedPrefs.getString(PREF_ACCOUNTS, null)
        } catch (e: Exception) {
            throw accountsNotKept()
        } ?: return emptyList()
        val parsed = try {
            gson.fromJson<List<Account>>(json, ACCOUNTS_TYPE)
        } catch (e: Exception) {
            null
        }
        @Suppress("SENSELESS_COMPARISON")
        if (parsed == null || parsed.any { it == null || it.address == null || it.mnemonic == null }) throw accountsNotKept()
        accountsCache = null
        return getAccounts()
    }

    /**
     * The stored list for a read-modify-write, or null when one is stored but can't be read:
     * [getAccounts] reads that as empty, and writing a list made from it would drop every
     * account. Call under [accountsWriteLock].
     */
    private fun accountsForUpdate(): List<Account>? {
        val json = try {
            sharedPrefs.getString(PREF_ACCOUNTS, null)
        } catch (e: Exception) {
            return null
        } ?: return emptyList()
        val readable = try {
            gson.fromJson<List<Account>>(json, ACCOUNTS_TYPE) != null
        } catch (e: Exception) {
            false
        }
        return if (readable) getAccounts() else null
    }

    /**
     * Rewrites the stored account list as [transform] makes it from the stored one, under
     * [accountsWriteLock]; [transform] returns null to write nothing. Nothing is written either
     * when the stored list can't be read (see [accountsForUpdate]). Whether it wrote.
     */
    private fun updateAccounts(transform: (List<Account>) -> List<Account>?): Boolean = synchronized(accountsWriteLock) {
        val current = accountsForUpdate()
        if (current == null) {
            android.util.Log.w("WalletManager", "stored account list unreadable: write skipped")
            return@synchronized false
        }
        val updated = transform(current) ?: return@synchronized false
        saveAccounts(updated)
        true
    }

    /**
     * Writes [accounts] synchronously and reads them back; throws [AccountsNotKeptException] (with
     * the previous list put back) unless every account of [previous] survived intact.
     */
    private fun saveAccountsKeepingExisting(accounts: List<Account>, previous: List<Account>, newAddress: String) {
        val committed = try {
            sharedPrefs.edit().putString(PREF_ACCOUNTS, gson.toJson(accounts)).commit()
        } catch (e: Exception) {
            false
        }
        val back = try {
            sharedPrefs.getString(PREF_ACCOUNTS, null)?.let { gson.fromJson<List<Account>>(it, ACCOUNTS_TYPE) }
        } catch (e: Exception) {
            null
        }
        if (!committed || !accountsKeptIntact(previous, back, newAddress)) {
            runCatching { sharedPrefs.edit().putString(PREF_ACCOUNTS, gson.toJson(previous)).commit() }
            accountsCache = null
            throw accountsNotKept()
        }
        accountsCache = accounts
        refreshPrimarySpendingIndexFlow()
    }

    /** Writes [accounts] synchronously (`commit`, so nothing queued can land after a later
     *  write); every caller holds [accountsWriteLock] - see [updateAccounts]. */
    private fun saveAccounts(accounts: List<Account>) {
        val json = gson.toJson(accounts)
        accountsCache = accounts
        sharedPrefs.edit().putString(PREF_ACCOUNTS, json).commit()
        // a new address handed out, or the highest index moved: the reused list is stale
        noteSpendingListChanged()
        // saveAccounts is the single choke point every spendingAddressIndex write goes through
        // (send rotation via setSpendingAddressIndex, manual
        // activation, import), so refreshing here keeps primarySpendingIndexFlow current no
        // matter which path rotated the primary.
        refreshPrimarySpendingIndexFlow()
    }

    /**
     * The active wallet's address, reactive to every account switch/create/import/delete —
     * ChatRepository re-scopes its contact/message queries off this so switching accounts
     * doesn't require recreating any ViewModel, and (critically) so chat data from one
     * account never leaks into another's view just because the underlying Flow was built
     * once and never re-subscribed.
     */
    private val _activeAddress = MutableStateFlow(computeActiveAddress())
    val activeAddressFlow: StateFlow<String?> = _activeAddress.asStateFlow()

    private fun computeActiveAddress(): String? = getActiveAccount()?.address

    private fun refreshActiveAddressFlow() {
        val address = computeActiveAddress()
        // its kind first: the tabs are built from it (iOS 5.6 `currentWallet willSet`)
        WalletOnly.activate(address)
        _activeAddress.value = address
    }

    init {
        // the display-name rule (addressDisplayName) reaches the active address through the
        // companion, from code Hilt does not inject
        instance = this
        // wallet-only accounts (iOS 5.6 `WalletOnly`): the signed-in one's kind, before any tab is built
        WalletOnly.init(context)
        WalletOnly.signedOut = sharedPrefs.getBoolean(PREF_LOGGED_OUT, false)
        WalletOnly.activate(_activeAddress.value)
    }

    /**
     * The active account's primary ("Pay in Kaspa") spending index, reactive to every change
     * (a spending payment no longer moves it - see KaspaWalletEngine.sendSpendingPayment), and the
     * Manage Addresses screen needs to notice PROMPTLY so the old primary row loses its star and
     * becomes hideable without waiting for a full list reload. Updated from [saveAccounts] (the
     * choke point for all account mutations) and on account switches.
     */
    private val _primarySpendingIndex = MutableStateFlow(computePrimarySpendingIndex())
    val primarySpendingIndexFlow: StateFlow<Int?> = _primarySpendingIndex.asStateFlow()

    private fun computePrimarySpendingIndex(): Int? = getActiveAccount()?.spendingAddressIndex

    private fun refreshPrimarySpendingIndexFlow() {
        _primarySpendingIndex.value = computePrimarySpendingIndex()
    }

    fun setActiveAccount(address: String) {
        sharedPrefs.edit().putString(PREF_ACTIVE_ADDRESS, address).apply()
        refreshActiveAddressFlow()
        refreshPrimarySpendingIndexFlow()
    }

    fun getActiveAccount(): Account? {
        val address = sharedPrefs.getString(PREF_ACTIVE_ADDRESS, null) ?: return getAccounts().firstOrNull()
        // Matched by key, not by string: the stored active address may be the other network's
        // encoding (iOS isSameAccount, 741c005).
        return getAccounts().find { com.kachat.app.util.KaspaNetwork.isSameAccount(it.address, address) }
    }

    fun getAllAccounts(): List<Account> = getAccounts()

    /**
     * Whether this phone holds [address]'s keys (iOS 8cb4c88e `hasKeysOnThisPhone`): every saved
     * account keeps its recovery phrase in the encrypted store here, so this is false only for a
     * record without one. Without them signing in needs the recovery phrase.
     */
    fun hasKeysOnThisPhone(address: String): Boolean =
        getAccounts().any { com.kachat.app.util.KaspaNetwork.isSameAccount(it.address, address) && it.mnemonic.isNotBlank() }

    /** One spending-chain address a user chose to hide from Manage Addresses — flat (walletAddress, index) keying, same pattern as Cold Storage's [ColdStorageManager] hidden addresses. Hiding never deletes anything; it's purely a display preference. */
    private data class HiddenSpendingAddress(val walletAddress: String, val index: Int)

    private fun getAllHiddenSpendingAddresses(): List<HiddenSpendingAddress> {
        val json = sharedPrefs.getString(PREF_HIDDEN_SPENDING_ADDRESSES, null) ?: return emptyList()
        val type = object : TypeToken<List<HiddenSpendingAddress>>() {}.type
        return gson.fromJson(json, type)
    }

    private fun saveHiddenSpendingAddresses(hidden: List<HiddenSpendingAddress>) {
        sharedPrefs.edit().putString(PREF_HIDDEN_SPENDING_ADDRESSES, gson.toJson(hidden)).apply()
        noteSpendingListChanged()
    }

    // Receive addresses hidden only while they wait for their first payment (iOS 09c9e601,
    // owner 2026-11-28: an empty receive address doesn't sit on Manage Addresses). Each comes back
    // by itself once it holds Kaspa (WalletService.getSpendingAddressList); hiding or showing one
    // by hand forgets it here.
    fun waitingReceiveIndices(walletAddress: String): Set<Int> =
        sharedPrefs.getStringSet("receive_waiting_$walletAddress", null)?.mapNotNull { it.toIntOrNull() }?.toSet() ?: emptySet()

    fun setWaitingReceiveIndices(walletAddress: String, indices: Set<Int>) {
        val key = "receive_waiting_$walletAddress"
        if (indices.isEmpty()) sharedPrefs.edit().remove(key).apply()
        else sharedPrefs.edit().putStringSet(key, indices.map { it.toString() }.toSet()).apply()
    }

    /** No longer one K hid while it waited for a payment: hidden or shown by hand (iOS 09c9e601
     *  `setSpendingAddressHidden`). */
    fun forgetWaitingReceive(walletAddress: String, index: Int) {
        val waiting = waitingReceiveIndices(walletAddress)
        if (index in waiting) setWaitingReceiveIndices(walletAddress, waiting - index)
        // nor one K hid by itself (iOS 7d3fc478, audit 2026-12-08-4 L26)
        val auto = autoHiddenIndices(walletAddress)
        if (index in auto) setAutoHiddenIndices(walletAddress, auto - index)
    }

    /** A fresh receive address handed out (Kaspa or kUSDT Receive, a card buy): revealed, so it's
     *  watched for payments, but hidden until something lands on it (iOS 09c9e601
     *  `hideWaitingReceiveAddress`). */
    fun hideWaitingReceiveAddress(walletAddress: String, index: Int) {
        setSpendingAddressHidden(walletAddress, index, hidden = true)
        noteWaitingReceive(walletAddress, index)
        noteFreshHandedOut(walletAddress, listOf(index))
    }

    /** Its first payment rings and goes in the bell, even if it lands before the catch-up's first
     *  look at it (that look would otherwise take the paid balance as its start). The active
     *  account's only, at most 50 at once (iOS f5def5c8 `noteFreshAddressesHandedOut`). */
    private fun noteFreshHandedOut(walletAddress: String, indices: Collection<Int>) {
        if (indices.isEmpty() || indices.size > 50) return
        if (getActiveAccount()?.address != walletAddress) return
        freshAddressesHandedOut?.invoke(walletAddress, indices.toList())
    }

    /** [hideWaitingReceiveAddress] for several slots in one write of each set (iOS 46bde0ad
     *  `hideWaitingReceiveAddresses`). The handed-out set keeps these slots from being recycled
     *  (Generate's hidden unused rows), on both chains (iOS 7d3fc478, kept from cf8b57dd). */
    fun hideWaitingReceiveAddresses(walletAddress: String, indices: Collection<Int>) {
        if (indices.isEmpty()) return
        setSpendingAddressesHidden(walletAddress, getHiddenSpendingIndices(walletAddress) + indices)
        setWaitingReceiveIndices(walletAddress, waitingReceiveIndices(walletAddress) + indices)
        noteFreshHandedOut(walletAddress, indices)
        val handedOut = handedOutReceiveIndices(walletAddress)
        if (!handedOut.containsAll(indices)) setHandedOutReceiveIndices(walletAddress, handedOut + indices)
    }

    private fun setHandedOutReceiveIndices(walletAddress: String, indices: Set<Int>) {
        sharedPrefs.edit().putStringSet("receive_handed_out_$walletAddress", indices.map { it.toString() }.toSet()).apply()
    }

    // Slots K covered and hid by itself, never by the person (a chain raised past them, Discover's covering): back on
    // the list once they hold Kaspa, as waiting ones are (iOS 7d3fc478 `autoHidden`, audit 2026-12-08-4 L26,
    // 2026-12-08-5 L31). Cleared by hiding or showing by hand and by Hide All. Removed with the account
    // (`spending_auto_hidden_`).
    fun autoHiddenIndices(walletAddress: String): Set<Int> =
        sharedPrefs.getStringSet("spending_auto_hidden_$walletAddress", null)?.mapNotNull { it.toIntOrNull() }?.toSet() ?: emptySet()

    fun setAutoHiddenIndices(walletAddress: String, indices: Set<Int>) {
        val key = "spending_auto_hidden_$walletAddress"
        if (indices.isEmpty()) sharedPrefs.edit().remove(key).apply()
        else sharedPrefs.edit().putStringSet(key, indices.map { it.toString() }.toSet()).apply()
    }

    /** [indices] hidden by K, not the person: plainly hidden, and back on the list once paid (L26). */
    private fun hideAutoHidden(walletAddress: String, indices: Collection<Int>) {
        if (indices.isEmpty()) return
        setSpendingAddressesHidden(walletAddress, getHiddenSpendingIndices(walletAddress) + indices)
        val auto = autoHiddenIndices(walletAddress)
        if (!auto.containsAll(indices)) setAutoHiddenIndices(walletAddress, auto + indices)
    }

    // --- Address #1 hidden until it holds something (iOS 5.6 `hideFirstAddressOnce`, owner 2026-12-17) ----------------

    private fun firstHiddenKey(owner: String) = "spending_first_hidden_v1_$owner"
    private fun madeHereKey(owner: String) = "spending_made_here_$owner"
    private fun discoverOwedKey(owner: String) = "spending_discover_owed_$owner"

    /** Nothing about [owner]'s other addresses was ever saved on this phone (iOS 5.6 `hasNoSpendingState`): no first-slot
     *  look and no saved list. */
    fun hasNoSpendingState(owner: String): Boolean =
        !sharedPrefs.contains(firstHiddenKey(owner)) && getManageAddressesSnapshot(owner) == null

    /**
     * A Discover owed to [owner] (iOS 5.6 `owesDiscover`): iOS owes one when K was deleted and put back with the keys
     * still in the Keychain, or a network is opened for the first time. An Android uninstall takes the keys with it, so
     * here it's owed after an import and on a network opened for the first time; owed until one gets through, so K
     * closed or offline in the middle of it starts it again next time.
     */
    fun owesDiscover(owner: String): Boolean = sharedPrefs.getBoolean(discoverOwedKey(owner), false)

    fun setOwesDiscover(owner: String, owed: Boolean) {
        if (owed) sharedPrefs.edit().putBoolean(discoverOwedKey(owner), true).apply()
        else sharedPrefs.edit().remove(discoverOwedKey(owner)).apply()
    }

    /**
     * Address #1 stays off Manage Addresses until it holds something (iOS 5.6, owner 2026-12-17: the list starts with
     * just the Chatting Address): the regular chain always covers its first slot, so every account listed one nobody
     * had added. Once per account, as it's signed in. Hidden by K, not the person ([autoHiddenIndices]), so Kaspa landing
     * on it brings it back by itself, and it's the first one Add Address or Receive gives out. Left alone once it's been
     * used ([firstUsedOrFunded]), named, or picked for Tips From ([tipSourceIndex]).
     */
    fun hideFirstAddressOnce(owner: String, tipSourceIndex: Int?, firstUsedOrFunded: Boolean) {
        if (sharedPrefs.getBoolean(firstHiddenKey(owner), false)) return
        sharedPrefs.edit().putBoolean(firstHiddenKey(owner), true).apply()
        if (0 in getHiddenSpendingIndices(owner) || getSpendingAddressLabels(owner)[0] != null || tipSourceIndex == 0 ||
            firstUsedOrFunded
        ) return
        hideAutoHidden(owner, listOf(0))
    }

    /** An account made on this phone, from the build that starts with no Address #1 on (iOS 5.6 `noteMadeHere`): nobody
     *  has ever seen that one, so it's the first given out. On an older or imported account it may have been shared, so
     *  it never is (iOS audit 2026-12-17 T-C, M9). */
    fun noteMadeHere(owner: String) {
        sharedPrefs.edit().putBoolean(madeHereKey(owner), true).apply()
    }

    /** Slot [index] is Address #1 of an account made here, hidden by K and nothing landed on it since (iOS 5.6
     *  `isUnseenFirst`). */
    fun isUnseenFirst(index: Int, owner: String? = null): Boolean {
        if (index != 0) return false
        val account = owner ?: getActiveAccount()?.address ?: return false
        return 0 in autoHiddenIndices(account) && sharedPrefs.getBoolean(madeHereKey(account), false)
    }

    /** [isFreshIndexTaken] for Add Address (iOS 5.6 `isTakenForAdding`), where Address #1 of a new account is free while
     *  only Receive's warm-up has it set aside: nobody has seen it, and Receive takes another. */
    fun isTakenForAdding(index: Int, owner: String? = null): Boolean {
        val account = owner ?: getActiveAccount()?.address ?: return false
        if (!isFreshIndexTaken(index, account)) return false
        val heldElsewhere = synchronized(freshRegularHolds) {
            freshRegularHolds.any { it.key.startsWith("$account|") && it.value == index }
        }
        return !isUnseenFirst(index, account) || getReceiveAddressIndex(account) != index ||
            index in waitingReceiveIndices(account) || index in handedOutReceiveIndices(account) || heldElsewhere
    }

    /** Right before it's shown as added (iOS 5.6 `takeForAdding`): Receive's warm-up starts over without it. */
    fun takeForAdding(index: Int, owner: String? = null) {
        val account = owner ?: getActiveAccount()?.address ?: return
        if (!isUnseenFirst(index, account) || getReceiveAddressIndex(account) != index) return
        sharedPrefs.edit().remove("receive_index_$account").apply()
    }

    /** Slots a chain raise or Discover covered (iOS 7d3fc478, audit 2026-12-08-3 L12, 2026-12-08-4 L25, 2026-12-08-5
     *  L31): a regular one handed out elsewhere waits for its payment, the rest are hidden by K and come back once
     *  paid. */
    fun hideCoveredSlots(walletAddress: String, covered: Collection<Int>) {
        if (covered.isEmpty()) return
        val taken = covered.filter { isFreshRegularIndexTaken(it, walletAddress) }
        hideWaitingReceiveAddresses(walletAddress, taken)
        hideAutoHidden(walletAddress, covered - taken.toSet())
    }

    /**
     * A regular address given out by hand (copied, its QR on screen a second, made with Generate, picked for a
     * request): never handed out again as fresh, even once hidden (iOS 7d3fc478 `noteAddressHandedOut`, audit
     * 2026-12-08-3 M14). From the derived-address cache and the held slots only, never a key derivation for someone
     * else's QR (audit 2026-12-08-4 L24). The Chatting Address and quantum slots are left out.
     */
    fun noteAddressHandedOut(address: String) {
        if (isLoggedOut) return
        val owner = getActiveAccount()?.address ?: return
        val wanted = address.trim().lowercase()
        if (wanted.isEmpty() || wanted == owner.lowercase()) return
        val cached = cachedSpendingAddressIndices(owner)
        // a quantum address too, from the saved list when the cache hasn't it (its public index, as Generate's checks
        // read it): one copied or shown, then hidden, never comes back as new (iOS 7612c310, audit 2026-12-08-6 L21)
        val index = cached.entries.firstOrNull { it.value.lowercase() == wanted }?.key
            ?: savedListIndex(owner, wanted)
            ?: return
        noteIndexHandedOut(index, owner)
    }

    /** [wanted]'s slot in [owner]'s saved Manage Addresses list (iOS 7612c310 `cachedSpendingAddressList`); null when it
     *  isn't there or the list can't be read. */
    private fun savedListIndex(owner: String, wanted: String): Int? = try {
        getManageAddressesSnapshot(owner)?.let { json ->
            val type = object : com.google.gson.reflect.TypeToken<List<WalletService.SpendingAddressEntry>>() {}.type
            gson.fromJson<List<WalletService.SpendingAddressEntry>?>(json, type)
                ?.firstOrNull { it.address.trim().lowercase() == wanted }?.index
        }
    } catch (e: Exception) {
        null
    }

    /** [noteAddressHandedOut] by slot, for [owner] (the active account when null). */
    fun noteIndexHandedOut(index: Int, owner: String? = null) {
        val account = owner ?: getActiveAccount()?.address ?: return
        val handedOut = handedOutReceiveIndices(account)
        if (index !in handedOut) setHandedOutReceiveIndices(account, handedOut + index)
    }

    /**
     * The Receive pointer of the builds that handed out quantum-protected addresses (Android builds 10 and 11, iOS
     * cf8b57dd): kept as handed out, and as the quantum chain's floor, when Receive moves back to the regular chain,
     * so an address once shown is never given out again (iOS 7d3fc478 `retireQuantumReceivePointer`).
     */
    fun retireQuantumReceivePointer(walletAddress: String) {
        val pointer = getReceiveAddressIndex(walletAddress)?.takeIf { isQuantumIndex(it) } ?: return
        noteIndexHandedOut(pointer, walletAddress)
        val retired = sharedPrefs.getInt("receive_retired_quantum_$walletAddress", -1).takeIf { it >= 0 }
        if (retired == null || pointer > retired) sharedPrefs.edit().putInt("receive_retired_quantum_$walletAddress", pointer).apply()
    }

    /** [receiveQuantumFloor] for [walletAddress]: fresh quantum slots go past it. */
    private fun quantumReceiveFloor(walletAddress: String): Int? = receiveQuantumFloor(
        getReceiveAddressIndex(walletAddress),
        sharedPrefs.getInt("receive_retired_quantum_$walletAddress", -1).takeIf { it >= 0 },
    )

    /**
     * Raises [walletAddress]'s quantum chain end to [quantumIndex] (chain index, not public), every
     * slot it newly covers revealed hidden as waiting (iOS 46bde0ad `raiseQuantumChainEndHidden`,
     * owner 2026-12-01: "It should only add an address to my list if I explicitly added one").
     * Watched for payments, and back on the list by itself once one holds Kaspa. No-op when the
     * end is already there. False once the account was removed.
     */
    private fun raiseQuantumChainEndHidden(walletAddress: String, quantumIndex: Int): Boolean {
        val record = getAccounts().find { it.address == walletAddress } ?: return false
        val previous = maxQuantumIndex(record)
        if (quantumIndex <= previous) return true
        ensureMaxQuantumAddressIndexAtLeast(walletAddress, quantumIndex)
        hideWaitingReceiveAddresses(walletAddress, ((previous + 1)..quantumIndex).map { QUANTUM_INDEX_BASE + it })
        return true
    }

    /** Whether [owner] is still a saved account (iOS `accountStillSaved`), active or not. */
    fun accountStillSaved(owner: String): Boolean = getAccounts().any { it.address == owner }

    /** [owner]'s primary spending index, whichever account is active; null once removed. */
    fun primarySpendingIndex(owner: String): Int? = getAccounts().find { it.address == owner }?.spendingAddressIndex

    /**
     * The bookkeeping of [SpendingChangeSettler.replaceSpendingAddress] (iOS 46bde0ad
     * `replaceSpendingAddress`), for [owner], whichever account is active: [newIndex] is shown and
     * no longer waiting; with [hidesOld] the old one is hidden AS WAITING (audit 2026-12-01-3 S3:
     * a deposit, or a coin whose send never landed, brings it back by itself) and its name moves
     * to the new one when that has none; the primary moves with the coins when it was the old
     * one. Call after [revealSpendingAddress] of [newIndex]. Nothing once [owner] was removed.
     */
    fun applySpendingReplacement(owner: String, oldIndex: Int, newIndex: Int, hidesOld: Boolean) {
        if (oldIndex == newIndex || !accountStillSaved(owner)) return
        if (hidesOld) {
            val labels = getSpendingAddressLabels(owner)
            val oldName = labels[oldIndex]?.trim().orEmpty()
            val newName = labels[newIndex]?.trim().orEmpty()
            if (oldName.isNotEmpty() && newName.isEmpty()) setSpendingAddressLabel(owner, newIndex, oldName)
        }
        val waitingBefore = waitingReceiveIndices(owner)
        var waiting = waitingBefore - newIndex
        var hidden = getHiddenSpendingIndices(owner) - newIndex
        if (hidesOld) {
            hidden = hidden + oldIndex
            waiting = waiting + oldIndex
        }
        setSpendingAddressesHidden(owner, hidden)
        if (waiting != waitingBefore) setWaitingReceiveIndices(owner, waiting)
        // the primary goes with the coins rather than staying on a hidden, empty address
        if (primarySpendingIndex(owner) == oldIndex) setSpendingAddressIndex(owner, newIndex)
    }

    // One-time tidy of empty used addresses (iOS 46bde0ad `kachat_spending_autoCleanupV1_<wallet>`,
    // owner 2026-12-01).
    private fun emptyUsedCleanupKey(owner: String) = "spending_autoCleanupV1_$owner"

    /** Whether [owner]'s one-time tidy ([hideEmptyUsedAddressesOnce]) is still to run. */
    fun needsEmptyUsedAddressCleanup(owner: String): Boolean = !sharedPrefs.getBoolean(emptyUsedCleanupKey(owner), false)

    /**
     * Once per account (iOS 46bde0ad `hideEmptyUsedAddressesOnce`, owner 2026-12-01): Manage
     * Addresses had filled with addresses K added by itself (old send change, old requests). The
     * caller's [targets] (shown, used and holding nothing, by a live read) are hidden, except
     * [keep] (Tips From, anything holding or listed for kUSDT) and the primary. Reversible in
     * Address Visibility. Only for the active account; marks the tidy done for [owner] either
     * way. Returns the indices hidden.
     */
    fun hideEmptyUsedAddressesOnce(owner: String, targets: Set<Int>, keep: Set<Int>): Set<Int> {
        if (getActiveAccount()?.address != owner || !needsEmptyUsedAddressCleanup(owner)) return emptySet()
        val hiding = targets - keep - setOfNotNull(primarySpendingIndex(owner))
        if (hiding.isNotEmpty()) {
            setSpendingAddressesHidden(owner, getHiddenSpendingIndices(owner) + hiding)
            android.util.Log.i("WalletManager", "Tidy: hid ${hiding.size} empty used addresses")
        }
        sharedPrefs.edit().putBoolean(emptyUsedCleanupKey(owner), true).apply()
        return hiding
    }

    /** [index] waits for its first payment, and is handed out for good (iOS e0ecf6ec). */
    private fun noteWaitingReceive(walletAddress: String, index: Int) {
        setWaitingReceiveIndices(walletAddress, waitingReceiveIndices(walletAddress) + index)
        val handedOut = handedOutReceiveIndices(walletAddress)
        if (index !in handedOut) {
            sharedPrefs.edit().putStringSet("receive_handed_out_$walletAddress", (handedOut + index).map { it.toString() }.toSet()).apply()
        }
    }

    // Every receive address ever handed out this way, kept after it stops waiting (Hide All, a
    // hide or show by hand): unpaid, it still reads unused on chain, and recycling it would give
    // the same address to a second payer (iOS e0ecf6ec, audit 2026-11-29). Removed with the account.
    fun handedOutReceiveIndices(walletAddress: String): Set<Int> =
        sharedPrefs.getStringSet("receive_handed_out_$walletAddress", null)?.mapNotNull { it.toIntOrNull() }?.toSet() ?: emptySet()

    // --- Fresh regular slots handed out (iOS e0ecf6ec, audit 2026-11-29) -----------------------
    //
    // A "fresh" regular address could be handed out twice: Receive's QR, a card buy's or kUSDT
    // Receive's fresh address, a swap's payout and Manage Addresses' Generate each took the lowest
    // hidden unused slot or one past the chain's end on their own, so two of them could give out
    // the same address before either was paid. Every hand-out now skips the slots the others hold:
    // receive addresses waiting for their first payment (and every one ever handed out), the
    // Receive QR's pointer, and the slots held below (shown on a screen, not yet revealed). Holds
    // are in memory, one per purpose and account: reopening the same screen gets the same address
    // while it is still past the chain's end.

    /** Who holds a fresh slot: one at a time per purpose (iOS `FreshSlotPurpose`). Receive's, Generate's and kUSDT
     *  Generate's while their slot is checked on chain (iOS 7d3fc478, audit 2026-12-08 M2, 2026-12-08-2 L16). */
    enum class FreshSlotPurpose { CARD_BUY, KUSDT_RECEIVE, TRESTLY_OPEN, SWAP_PAYOUT, RECEIVE, GENERATE, KUSDT_GENERATE }

    private val freshRegularHolds = HashMap<String, Int>()

    private fun freshHoldKey(owner: String, purpose: FreshSlotPurpose) = "$owner|${purpose.name}"

    /** Whether regular slot [index] is already handed out: waiting for its first payment (or ever
     *  handed out as a receive address), the Receive QR's pointer, or held for a purpose (other
     *  than [except]). Never a quantum slot. */
    fun isFreshRegularIndexTaken(index: Int, owner: String? = null, except: FreshSlotPurpose? = null): Boolean {
        if (isQuantumIndex(index)) return false
        val account = owner ?: getActiveAccount()?.address ?: return false
        val holds = synchronized(freshRegularHolds) { freshRegularHolds.toMap() }
        return freshIndexTaken(
            index,
            waiting = waitingReceiveIndices(account),
            handedOut = handedOutReceiveIndices(account),
            receivePointer = getReceiveAddressIndex(account),
            holds = holds.filterKeys { it.startsWith("$account|") && (except == null || it != freshHoldKey(account, except)) }.values,
        )
    }

    /** Whether slot [index], on either chain, is already handed out (iOS 7d3fc478 `isFreshIndexTaken`): a regular one
     *  as [isFreshRegularIndexTaken]; a quantum one waiting for its first payment, ever handed out (the retired Receive
     *  pointer), or a send's change still out (audit 2026-12-07-2 L21). */
    fun isFreshIndexTaken(index: Int, owner: String? = null, except: FreshSlotPurpose? = null): Boolean {
        if (!isQuantumIndex(index)) return isFreshRegularIndexTaken(index, owner, except)
        val account = owner ?: getActiveAccount()?.address ?: return false
        if (freshIndexTaken(index, waitingReceiveIndices(account), handedOutReceiveIndices(account), getReceiveAddressIndex(account), emptyList())) return true
        return synchronized(spendingIndexAllocationLock) { pendingQuantumChange[account]?.contains(index) == true }
    }

    /** One past the regular chain's end, past every slot already handed out (and [excluding]). */
    fun nextFreshRegularIndex(excluding: Set<Int> = emptySet(), except: FreshSlotPurpose? = null): Int {
        val account = getActiveAccount() ?: return 0
        return nextFreshIndex(legacyMaxSpendingIndex(account)) { it in excluding || isFreshRegularIndexTaken(it, account.address, except) }
    }

    /** A fresh regular slot held for [purpose]: the one it already holds while that is still past
     *  the chain's end and not in [excluding], else a new one past everything handed out. Null
     *  when no account is signed in. */
    fun holdFreshRegularIndex(purpose: FreshSlotPurpose, excluding: Set<Int> = emptySet()): Int? {
        if (isLoggedOut) return null
        val account = getActiveAccount() ?: return null
        val key = freshHoldKey(account.address, purpose)
        val held = synchronized(freshRegularHolds) { freshRegularHolds[key] }
        if (held != null && held > legacyMaxSpendingIndex(account) && held !in excluding &&
            !isFreshRegularIndexTaken(held, account.address, except = purpose)
        ) return held
        val index = nextFreshRegularIndex(excluding, except = purpose)
        synchronized(freshRegularHolds) { freshRegularHolds[key] = index }
        return index
    }

    /** [purpose] no longer shows its fresh slot (its screen closed unused), for [owner] (the account the hold was taken
     *  for; the active one when null, iOS 7d3fc478, audit 2026-12-08-2 L15). */
    fun releaseFreshRegularIndex(purpose: FreshSlotPurpose, owner: String? = null) {
        val account = owner ?: getActiveAccount()?.address ?: return
        synchronized(freshRegularHolds) { freshRegularHolds.remove(freshHoldKey(account, purpose)) }
    }

    /**
     * Raises the regular chain's end to [index] (no-op when it's already covered), for [owner]
     * (the active account when null). Slots it passes over that are handed out elsewhere (the
     * Receive QR's pointer, a held slot) are revealed hidden, as receive addresses waiting for
     * their first payment: watched, not listed empty, and never handed out again (iOS e0ecf6ec
     * `extendRegularChain(to:)`). Every other slot it covers is hidden too, by K, and comes back
     * on the list once it holds Kaspa (iOS 7d3fc478, audit 2026-12-08-3 L12, 2026-12-08-4 L26).
     */
    fun extendRegularChain(index: Int, owner: String? = null) {
        val account = (if (owner != null) getAccounts().find { it.address == owner } else getActiveAccount()) ?: return
        if (isQuantumIndex(index)) return
        val max = legacyMaxSpendingIndex(account)
        if (index <= max) return
        val covered = ((max + 1) until index).toList()
        val passed = covered.filter { isFreshRegularIndexTaken(it, account.address) }
        ensureMaxSpendingAddressIndexAtLeast(account.address, index)
        hideWaitingReceiveAddresses(account.address, passed)
        hideAutoHidden(account.address, covered - passed.toSet())
    }

    /** Manage Addresses' Generate (regular, iOS 7d3fc478 `generateFreshRegularAddress`): a new slot past the chain's end
     *  and past every slot handed out elsewhere, held while it's checked on chain (audit 2026-12-08-2 L16), revealed and
     *  given out (2026-12-08-3 M14). Null when no account is signed in or the account changed meanwhile (2026-12-08-3
     *  L11): the other account's chain is never raised to this one's slot. */
    suspend fun generateFreshRegularAddress(isUsed: suspend (String) -> Boolean?): Int? {
        val owner = getActiveAccount()?.address ?: return null
        val index = checkedFreshRegularIndex(FreshSlotPurpose.GENERATE, isUsed = isUsed) ?: return null
        if (getActiveAccount()?.address != owner) return null
        extendRegularChain(index, owner)
        noteIndexHandedOut(index, owner)
        return index
    }

    /**
     * A fresh regular slot past the chain's end, held for [purpose] while each candidate is checked on chain
     * ([isUsed]); used ones are passed over ([passOverUsedFreshSlot]), and one something else took meanwhile, or the
     * chain grew past, is skipped (iOS 7d3fc478 `checkedFreshRegularIndex`, audit 2026-12-08 M2, 2026-12-08-2 L15/L16).
     * The hold is let go for the account it was taken for. An unanswered check takes the slot as is. Null when no
     * account is signed in, or another one is by the time a check answers. Derives, so off the main thread.
     */
    suspend fun checkedFreshRegularIndex(
        purpose: FreshSlotPurpose,
        excluding: Set<Int> = emptySet(),
        isUsed: suspend (String) -> Boolean?,
    ): Int? {
        val owner = getActiveAccount()?.address ?: return null
        val passed = excluding.toMutableSet()
        try {
            repeat(20) {
                val index = holdFreshRegularIndex(purpose, passed) ?: return null
                val address = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    runCatching { deriveSpendingAddresses(listOf(index))[index] }.getOrNull()
                } ?: return null
                val used = isUsed(address) == true
                if (getActiveAccount()?.address != owner) return null
                if (used) {
                    passed += index
                    passOverUsedFreshSlot(index, owner)
                    return@repeat
                }
                // something took it while it was checked, or the chain grew past it
                val account = getActiveAccount() ?: return null
                if (isFreshIndexTaken(index, owner, except = purpose) || index <= legacyMaxSpendingIndex(account)) {
                    passed += index
                    return@repeat
                }
                return index
            }
            return nextFreshRegularIndex(passed)
        } finally {
            releaseFreshRegularIndex(purpose, owner)
        }
    }

    /** A fresh slot the chain says another device used (iOS 7d3fc478 `passOverUsedFreshSlot`, audit 2026-12-08 L15):
     *  covered by the chain, so nothing hands it out again, and hidden as waiting (it shows once it holds Kaspa);
     *  slots it passes that were handed out elsewhere stay waiting too. Only for [owner] while it's the active account
     *  (audit 2026-12-08-3 L11). */
    fun passOverUsedFreshSlot(index: Int, owner: String?) {
        if (owner == null || getActiveAccount()?.address != owner || isQuantumIndex(index)) return
        val account = getActiveAccount() ?: return
        val newlyCovered = index > legacyMaxSpendingIndex(account)
        extendRegularChain(index, owner)
        if (newlyCovered && getActiveAccount()?.address == owner) hideWaitingReceiveAddress(owner, index)
    }

    /**
     * Whether [address] belongs to the signed-in account where a payment target says it does (iOS
     * `isOwnRegularAddress`): the Chatting Address ([spendingIndex] null) or the regular spending
     * address derived at [spendingIndex]. Derives, so off the main thread.
     */
    fun isOwnRegularAddress(address: String, spendingIndex: Int?): Boolean {
        if (isLoggedOut) return false
        val account = getActiveAccount() ?: return false
        if (spendingIndex == null) return account.address.equals(address, ignoreCase = true)
        if (isQuantumIndex(spendingIndex)) return false
        val derived = runCatching { deriveSpendingAddress(spendingIndex) }.getOrNull() ?: return false
        return derived.equals(address, ignoreCase = true)
    }

    /**
     * Which index the Receive QR is currently handing out for [walletAddress], or null when it
     * has not chosen one yet. Persisted per wallet, and entirely separate from the primary:
     * receiving and spending are different jobs, and the QR must not change which address a
     * payment comes out of.
     */
    fun getReceiveAddressIndex(walletAddress: String): Int? =
        sharedPrefs.getInt("receive_index_$walletAddress", -1).takeIf { it >= 0 }

    fun setReceiveAddressIndex(walletAddress: String, index: Int) {
        sharedPrefs.edit().putInt("receive_index_$walletAddress", index).apply()
    }

    // --- Receive > Kaspa (iOS 4ae506da, owner 2026-12-12): a fresh quantum-resistant address -----------------------
    //
    // Its own pointer (iOS `kachat_spending_quantumReceiveIndex_<account>`), never the regular Receive pointer nor the
    // retired quantum one of builds 10 and 11. Removed with the account, carried with a Chatting Address pick.

    /** Receive > Kaspa's pointer for [walletAddress]: the quantum slot it handed out last; null before the first. */
    fun getQuantumReceiveIndex(walletAddress: String): Int? =
        sharedPrefs.getInt("receive_quantum_index_$walletAddress", -1).takeIf { it >= 0 }

    private fun setQuantumReceiveIndex(walletAddress: String, index: Int) {
        sharedPrefs.edit().putInt("receive_quantum_index_$walletAddress", index).apply()
    }

    /** Whether [address] is a send's change slot still out (iOS `isFreshChangeInFlight`). */
    fun isFreshChangeInFlight(address: String): Boolean = address.trim().lowercase() in freshChangeAddressesInFlight

    /**
     * Receive > Kaspa (iOS 4ae506da `freshQuantumReceiveSlot`): a fresh quantum-resistant address, for Kaspa only (kUSDT
     * can't be traded from one; Receive > kUSDT gives a regular address). As the regular one: the address handed out
     * last time while it's still unused and no send's change, else a fresh slot past the quantum chain's end, checked
     * on chain. Opening Receive doesn't use up a new address each time. Writes nothing: the screen shows it, then hands
     * out exactly that one with [handOutQuantumReceive]. Null when none could be worked out or checked. Derives, so
     * off the main thread.
     */
    suspend fun freshQuantumReceiveSlot(
        isUsed: suspend (String) -> Boolean?,
        cachedUsed: (String) -> Boolean?,
    ): QuantumReceiveSlot? {
        if (isLoggedOut) return null
        val owner = getActiveAccount()?.address ?: return null
        val account = spendingSweepAccount(owner) ?: return null
        fun sameOwner() = !isLoggedOut && getActiveAccount()?.address == owner
        return QuantumReceive.pick(
            pointer = getQuantumReceiveIndex(owner),
            address = { quantumReceiveAddress(account, it) },
            changeInFlight = ::isFreshChangeInFlight,
            cachedUsed = cachedUsed,
            warm = {
                quantumReceiveWarm[owner]?.takeIf { warm ->
                    QuantumReceive.warmStillFree(
                        warm,
                        nextFresh = nextFreshQuantumIndex(account),
                        handedOut = handedOutReceiveIndices(owner),
                        changeInFlight = isFreshChangeInFlight(warm.address),
                    )
                }
            },
            sameOwner = ::sameOwner,
            fresh = { verifiedFreshQuantumReceiveSlot(account, isUsed) },
            keepWarm = { quantumReceiveWarm[owner] = it },
        )
    }

    /** [freshQuantumReceiveSlot]'s fresh slot, worked out ahead so Receive > Kaspa opens at once; by account (iOS
     *  95e4fc40 `quantumReceiveWarm`). In memory. */
    private val quantumReceiveWarm = java.util.concurrent.ConcurrentHashMap<String, QuantumReceiveSlot>()

    /**
     * The address Receive > Kaspa showed, handed out now (a moment on screen, or copied; iOS 4ae506da
     * `handOutQuantumReceive`): exactly that one, remembered for next time, watched for payments and hidden until one
     * lands. Only if something else took it meanwhile (a payment request, a send's change) or it turned out used is
     * another handed out instead, and returned so the QR changes. An unanswered used check ([isUsedFresh], asked of the
     * network) keeps the one shown.
     */
    suspend fun handOutQuantumReceive(
        slot: QuantumReceiveSlot,
        cachedUsed: (String) -> Boolean?,
        isUsedFresh: suspend (String) -> Boolean?,
        isUsed: suspend (String) -> Boolean?,
    ): QuantumHandOut {
        if (isLoggedOut) return QuantumHandOut.NotNow
        val owner = getActiveAccount()?.address ?: return QuantumHandOut.NotNow
        val account = spendingSweepAccount(owner) ?: return QuantumHandOut.NotNow
        if (!isQuantumIndex(slot.index) ||
            !quantumReceiveAddress(account, slot.index).equals(slot.address, ignoreCase = true)
        ) return QuantumHandOut.NotNow
        fun sameOwner() = !isLoggedOut && getActiveAccount()?.address == owner
        return QuantumReceive.handOut(
            slot = slot,
            stillOurs = {
                QuantumReceive.stillOurs(
                    slot.index,
                    pointer = getQuantumReceiveIndex(owner),
                    nextFresh = nextFreshQuantumIndex(account),
                    handedOut = handedOutReceiveIndices(owner),
                    changeInFlight = isFreshChangeInFlight(slot.address),
                )
            },
            cachedUsed = cachedUsed,
            isUsedFresh = isUsedFresh,
            sameOwner = ::sameOwner,
            fresh = { verifiedFreshQuantumReceiveSlot(account, isUsed) },
            commit = { chosen ->
                setQuantumReceiveIndex(owner, chosen.index)
                revealSpendingAddress(owner, chosen.index, shown = false)
            },
        )
    }

    /** [account]'s quantum address at public [index], from the cache or derived. */
    private suspend fun quantumReceiveAddress(account: SpendingSweepAccount, index: Int): String? =
        if (!isQuantumIndex(index)) null
        else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { deriveSpendingAddresses(listOf(index), account)[index] }.getOrNull()
        }

    /** A fresh quantum slot for Receive > Kaspa past the chain's end, checked on chain; an unanswered check doesn't stop
     *  it (a slot past every one this account handed out), and the hand-out asks again (iOS 95e4fc40
     *  `verifiedFreshQuantumSlot(skippingHandedOut: false, holdAsChange: false, unknownIsTaken: false)`). */
    private suspend fun verifiedFreshQuantumReceiveSlot(
        account: SpendingSweepAccount,
        isUsed: suspend (String) -> Boolean?,
    ): QuantumReceiveSlot? = QuantumReceive.verifiedFreshSlot(
        nextFresh = { nextFreshQuantumIndex(account) },
        probe = { atLeast ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                firstFreshQuantumSlot(
                    next = { maxOf(nextFreshQuantumIndex(account), atLeast) },
                    address = { index -> deriveSpendingAddresses(listOf(index), account)[index] },
                    isUsed = isUsed,
                    skip = { index -> skipUsedQuantumSlot(account, index) },
                    unknownIsTaken = false,
                )
            }
        },
        address = { quantumReceiveAddress(account, it) },
        // once handed out (the retired Receive pointer, a request's), never again
        taken = { index, address -> isFreshChangeInFlight(address) || index in handedOutReceiveIndices(account.owner) },
        mark = { index -> synchronized(spendingIndexAllocationLock) { quantumSlotsHandedOut.add(handedOutKey(account.owner, index)) } },
    )

    /** Indices hidden under [walletAddress] — never deletes the address itself, just what Manage Addresses filters out. */
    fun getHiddenSpendingIndices(walletAddress: String): Set<Int> =
        getAllHiddenSpendingAddresses().filter { it.walletAddress == walletAddress }.map { it.index }.toSet()

    /** Any address may be hidden - funded ones and the current one too (iOS 245a5d2): Address
     *  Visibility brings it back, and Profile's total still counts it. */
    fun setSpendingAddressHidden(walletAddress: String, index: Int, hidden: Boolean) {
        val remaining = getAllHiddenSpendingAddresses().filterNot { it.walletAddress == walletAddress && it.index == index }
        saveHiddenSpendingAddresses(if (hidden) remaining + HiddenSpendingAddress(walletAddress, index) else remaining)
    }

    /** Replaces [walletAddress]'s whole hidden set with [indices] in one write (Address
     *  Visibility > Hide All, iOS `hideAllSpendingAddresses`). */
    fun setSpendingAddressesHidden(walletAddress: String, indices: Set<Int>) {
        val others = getAllHiddenSpendingAddresses().filterNot { it.walletAddress == walletAddress }
        saveHiddenSpendingAddresses(others + indices.sorted().map { HiddenSpendingAddress(walletAddress, it) })
    }

    /** A user-given nickname for one spending-chain address, shown in Manage Addresses in place of the default "Address #N" — same flat (walletAddress, index) keying as [HiddenSpendingAddress]. */
    private data class SpendingAddressLabel(val walletAddress: String, val index: Int, val label: String)

    /** [getAllSpendingAddressLabels], decoded once per change: address history rows ask for
     *  labels while drawing (iOS 01f71184 `spendingLabelsCache`, smoothness audit L5). Keyed by
     *  the stored text, so any write shows at once. */
    @Volatile private var spendingLabelsCache: Pair<String, List<SpendingAddressLabel>>? = null

    private fun getAllSpendingAddressLabels(): List<SpendingAddressLabel> {
        val json = sharedPrefs.getString(PREF_SPENDING_ADDRESS_LABELS, null) ?: return emptyList()
        spendingLabelsCache?.let { (text, labels) -> if (text == json) return labels }
        val type = object : TypeToken<List<SpendingAddressLabel>>() {}.type
        val decoded: List<SpendingAddressLabel> = gson.fromJson(json, type) ?: emptyList()
        spendingLabelsCache = json to decoded
        return decoded
    }

    private fun saveSpendingAddressLabels(labels: List<SpendingAddressLabel>) {
        sharedPrefs.edit().putString(PREF_SPENDING_ADDRESS_LABELS, gson.toJson(labels)).apply()
        noteSpendingListChanged()
    }

    /** Labels by index under [walletAddress] — indices with no custom label are simply absent. */
    fun getSpendingAddressLabels(walletAddress: String): Map<Int, String> =
        getAllSpendingAddressLabels().filter { it.walletAddress == walletAddress }.associate { it.index to it.label }

    fun setSpendingAddressLabel(walletAddress: String, index: Int, label: String?) {
        val remaining = getAllSpendingAddressLabels().filterNot { it.walletAddress == walletAddress && it.index == index }
        saveSpendingAddressLabels(
            if (!label.isNullOrBlank()) remaining + SpendingAddressLabel(walletAddress, index, label.trim()) else remaining
        )
    }

    /**
     * A user-given nickname for one specific UTXO at a spending address, keyed by address +
     * "txId:index" outpoint key — mirrors [ColdStorageManager]'s identical per-UTXO label scheme
     * (see that class's own copy of this pattern) so a spending address's UTXOs tab can be named
     * the same way Cold Storage's already can. Keyed by address alone (no walletAddress), since
     * a derived address string is already globally unique — same reasoning as
     * [ColdStorageManager]'s version, which needs no account-scoping either.
     */
    private data class SpendingUtxoLabel(val address: String, val outpointKey: String, val label: String)

    private fun getAllSpendingUtxoLabels(): List<SpendingUtxoLabel> {
        val json = sharedPrefs.getString(PREF_SPENDING_UTXO_LABELS, null) ?: return emptyList()
        val type = object : TypeToken<List<SpendingUtxoLabel>>() {}.type
        return gson.fromJson(json, type)
    }

    private fun saveSpendingUtxoLabels(labels: List<SpendingUtxoLabel>) {
        sharedPrefs.edit().putString(PREF_SPENDING_UTXO_LABELS, gson.toJson(labels)).apply()
    }

    fun getSpendingUtxoLabels(address: String): Map<String, String> =
        getAllSpendingUtxoLabels().filter { it.address == address }.associate { it.outpointKey to it.label }

    fun setSpendingUtxoLabel(address: String, outpointKey: String, label: String?) {
        val remaining = getAllSpendingUtxoLabels().filterNot { it.address == address && it.outpointKey == outpointKey }
        saveSpendingUtxoLabels(
            if (!label.isNullOrBlank()) remaining + SpendingUtxoLabel(address, outpointKey, label.trim()) else remaining
        )
    }

    /** Hex-encoded private key for one spending-chain address - see [getSpendingPrivateKeyBytes]. */
    fun getSpendingPrivateKeyHex(index: Int): String =
        getSpendingPrivateKeyBytes(index).joinToString("") { "%02x".format(it) }

    /**
     * Generates a fresh BIP39 mnemonic WITHOUT deriving keys or persisting anything — the wallet
     * is committed later via [commitCreatedWallet], once the user has backed up the phrase and
     * chosen whether to add a passphrase. Deferring derivation lets the optional BIP39 passphrase
     * (which changes the derived address) be known before we ever derive or save, so there is no
     * throwaway account to migrate afterwards.
     */
    fun generateMnemonic(): List<String> {
        // 24 words: 12-word creation is gone, import still takes either (iOS d063b897).
        val entropy = ByteArray(32)
        SecureRandom().nextBytes(entropy)
        return MnemonicCode.INSTANCE.toMnemonic(entropy)
    }

    /**
     * Commits a wallet generated by [generateMnemonic]: derives the address using the optional
     * BIP39 [passphrase], persists the account (with the passphrase), and makes it active. Pass
     * "" for no passphrase.
     *
     * [onBeforeSave] gets the new address just before anything is saved, and [onSaveFailed] the
     * same address if the save then fails (the exception is rethrown): a new account is marked as
     * owing its backup before its keys exist, so a process killed mid-create can't leave one that
     * is never owed it, and a failed save owes nothing (iOS `importWallet(owesBackup:)`).
     */
    fun commitCreatedWallet(
        name: String,
        mnemonic: List<String>,
        passphrase: String = "",
        onBeforeSave: (String) -> Unit = {},
        onSaveFailed: (String) -> Unit = {},
        /** What the account is (iOS 5.6 `kind`): kept before it goes live, its tabs are built from it. */
        kind: AccountKind = AccountKind.SOCIAL,
    ) {
        // A freshly created wallet is by definition a KaChat wallet: standard family, index 0.
        val address = deriveIdentityAddress(mnemonic, passphrase, WalletSourceFamily.KASPA_STANDARD, 0)
        onBeforeSave(address)
        try {
            // Read and written as one step, so no other write of the list can drop it.
            synchronized(accountsWriteLock) {
                // The accounts already here must be kept before the list is rewritten (IOS-016).
                val previous = accountsForReplacingWrite()
                val accounts = previous.toMutableList()
                // Stored in NFKD with the "nfkd" flag, as Desktop stores it (audit XP-013).
                accounts.add(
                    Account(
                        name,
                        address,
                        mnemonic.joinToString(" "),
                        passphrase = nfkd(passphrase),
                        passphraseForm = PassphraseForm.NFKD.stored
                    )
                )
                saveAccountsKeepingExisting(accounts, previous, address)
            }
        } catch (e: Exception) {
            // nothing was created, so nothing is owed
            onSaveFailed(address)
            throw e
        }
        // new words: no gift or waiting period of theirs to look for (iOS bbb15042)
        com.kachat.app.services.covenants.CovenantStore.markNew(context, address)
        stampAccountAddedAt(address)
        // nobody has seen its Address #1, which starts hidden (iOS 5.6 `noteMadeHere`, `hideFirstAddressOnce`)
        noteMadeHere(address)
        hideFirstAddressOnce(address, tipSourceIndex = null, firstUsedOrFunded = false)
        WalletOnly.set(kind, address)
        setActiveAccount(address)
    }

    /**
     * The name a new account gets, renameable later: "My Account", then "My Account 2" and on,
     * skipping any name a saved account already has (iOS d063b897 `nextDefaultAccountName`).
     */
    fun nextDefaultAccountName(): String {
        val base = context.getString(com.kachat.app.R.string.my_account)
        val taken = getAccounts().map { it.name.trim().lowercase() }.toSet()
        if (base.lowercase() !in taken) return base
        var number = 2
        while ("$base $number".lowercase() in taken) number++
        return "$base $number"
    }

    /** Log Out was the last thing done, so a cold start stays on the sign-in screen (iOS
     *  `logoutFlagKey`); its biometric gate, when turned on, stands in front of the saved accounts. */
    var isLoggedOut: Boolean
        get() = sharedPrefs.getBoolean(PREF_LOGGED_OUT, false)
        set(value) {
            // Signed out: the identity key held in memory goes too (iOS `cachedPrivateKey = nil`).
            if (value) clearIdentityKeyCache()
            sharedPrefs.edit().putBoolean(PREF_LOGGED_OUT, value).apply()
            _loggedOut.value = value
            WalletOnly.signedOut = value
        }

    private val _loggedOut = MutableStateFlow(sharedPrefs.getBoolean(PREF_LOGGED_OUT, false))

    /** [isLoggedOut], observable: per-account stores follow sign-out and sign-in with it (iOS
     *  `currentWallet` turning nil, 428a797b Profile bell). */
    val loggedOutFlow: StateFlow<Boolean> = _loggedOut.asStateFlow()

    /** The signed-in account's address: [activeAddressFlow], null while signed out. */
    val signedInAddressFlow: kotlinx.coroutines.flow.Flow<String?> =
        kotlinx.coroutines.flow.combine(activeAddressFlow, loggedOutFlow) { address, loggedOut ->
            if (loggedOut) null else address
        }.distinctUntilChanged()

    /**
     * Delivered banners (decrypted message text) and the badge they carry, when the signed-in
     * account leaves: Log Out and Delete Account (iOS 83806b3d `clearNotificationsForSignedOutAccount`).
     * A banner left behind would show the old account's messages, and its Reply would send from
     * whichever account signs in next.
     */
    fun clearNotificationsForSignedOutAccount() {
        try {
            androidx.core.app.NotificationManagerCompat.from(context).cancelAll()
        } catch (e: Exception) {
            android.util.Log.w("WalletManager", "Couldn't clear notifications: ${e.message}")
        }
    }

    /** BIP39 checksum/wordlist validity — true if [mnemonic] is a well-formed phrase. */
    fun isValidMnemonic(mnemonic: List<String>): Boolean = try {
        MnemonicCode.INSTANCE.check(mnemonic)
        true
    } catch (e: Exception) {
        false
    }

    /** The BIP39 English wordlist (2048 words), for the in-app import keyboard's autocomplete. */
    fun bip39WordList(): List<String> = MnemonicCode.INSTANCE.wordList

    /**
     * Import an existing wallet from a BIP39 mnemonic phrase. Throws [org.bitcoinj.crypto.MnemonicException]
     * if the phrase's checksum/wordlist is invalid — the caller is expected to catch this and show
     * the user an error, not let it crash silently.
     *
     * Re-importing a mnemonic that's already saved overwrites that entry's name and moves it to
     * the top rather than creating a duplicate, matching iOS's `updateSavedAccounts` behavior
     * (`WalletManager.swift:501-509`: remove any existing entry with the same address, then
     * re-insert at index 0). Carries over the existing entry's `spendingAddressIndex`/
     * `maxSpendingAddressIndex` rather than resetting them to their 0 defaults - this used to
     * silently reset the "Manage Addresses" state (which spending address is primary, how many
     * had been generated) to just address #0 any time the same account's seed phrase was
     * re-imported, matching a bug found and fixed on iOS (`WalletManager.importWallet` there had
     * the same "reconstruct a bare wallet, overwrite the real record" shape).
     *
     * [family] is the source-wallet derivation family found by import's auto-detect (see
     * [WalletSourceFamily], iOS da467165 `findImportAccounts`); [chattingAddressIndex] is the
     * identity-chain index, nonzero when that search or the import wizard's "Change Chatting
     * Address" step picked a different one. Both are persisted on the account and honored by
     * every later re-derivation.
     */
    fun importWallet(
        mnemonic: List<String>,
        name: String,
        passphrase: String = "",
        family: WalletSourceFamily = WalletSourceFamily.KASPA_STANDARD,
        chattingAddressIndex: Int = 0,
        /** What the account is from now on (iOS 5.6 `kind`); null: as it was. Importing the words again changes it. */
        kind: AccountKind? = null,
    ) {
        MnemonicCode.INSTANCE.check(mnemonic)
        // Derive with the passphrase — a different (or empty) passphrase yields a different address
        // and therefore a different account entry, which is exactly the BIP39 hidden-wallet model.
        // The family + index shape the identity path the same way (a KDX seed and a KaChat seed
        // with the same words are genuinely different accounts, on different branches).
        val address = deriveIdentityAddress(mnemonic, passphrase, family, chattingAddressIndex)
        // The accounts already here must be kept before the list is rewritten: an unreadable
        // stored list, or a write that doesn't read back with them intact, stops the import with
        // nothing changed (iOS 9758568, IOS-016). Re-importing the same account is not a loss.
        // Read and written as one step, so no other write of the list can drop it.
        synchronized(accountsWriteLock) {
            val previous = accountsForReplacingWrite()
            // Matched as an account (iOS isSameAccount, d23e6f7a): the same words entered on the
            // other network replace their entry rather than listing the account twice.
            val existing = previous.firstOrNull { com.kachat.app.util.KaspaNetwork.isSameAccount(it.address, address) }
            val accounts = previous.filter { !com.kachat.app.util.KaspaNetwork.isSameAccount(it.address, address) }.toMutableList()
            accounts.add(
                0,
                Account(
                    name = name,
                    address = address,
                    mnemonic = mnemonic.joinToString(" "),
                    spendingAddressIndex = existing?.spendingAddressIndex ?: 0,
                    maxSpendingAddressIndex = existing?.maxSpendingAddressIndex ?: 0,
                    maxQuantumAddressIndex = existing?.maxQuantumAddressIndex,
                    // Stored in NFKD with the "nfkd" flag, as Desktop stores it (audit XP-013).
                    passphrase = nfkd(passphrase),
                    sourceFamily = family.name,
                    chattingAddressIndex = chattingAddressIndex,
                    passphraseForm = PassphraseForm.NFKD.stored
                )
            )
            saveAccountsKeepingExisting(accounts, previous, address)
        }
        // Only if this address has never been seen here - re-importing a seed already on the
        // device is not the account arriving again.
        stampAccountAddedAt(address)
        // its other addresses are looked for until a Discover gets through (iOS 5.6 `owesDiscover`)
        setOwesDiscover(address, true)
        if (kind != null) WalletOnly.set(kind, address)
        setActiveAccount(address)
    }

    /**
     * Wipes all wallets from the device.
     */
    fun wipe() {
        clearIdentityKeyCache()
        sharedPrefs.edit().clear().apply()
        accountsCache = null
        spendingAddressCacheMemo = null
        usedAddressesMemo = null
        quantumSpentMemo = null
        refreshActiveAddressFlow()
        _loggedOut.value = false
    }

    /** Deleted accounts' addresses (each variant) whose local data is still being wiped: written
     *  before the account record goes, cleared once the wipe is done, so a wipe the process died
     *  in finishes on the next launch (iOS awaits it before the record is removed). */
    fun pendingAccountWipes(): Set<String> =
        sharedPrefs.getStringSet(PREF_PENDING_ACCOUNT_WIPES, null)?.toSet() ?: emptySet()

    @Synchronized
    fun addPendingAccountWipes(addresses: Collection<String>) {
        sharedPrefs.edit().putStringSet(PREF_PENDING_ACCOUNT_WIPES, pendingAccountWipes() + addresses).commit()
    }

    @Synchronized
    fun removePendingAccountWipe(address: String) {
        val left = pendingAccountWipes() - address
        sharedPrefs.edit().apply {
            if (left.isEmpty()) remove(PREF_PENDING_ACCOUNT_WIPES) else putStringSet(PREF_PENDING_ACCOUNT_WIPES, left)
        }.commit()
    }

    /**
     * Deletes a specific account.
     */
    fun deleteAccount(address: String) {
        clearIdentityKeyCache()
        updateAccounts { accounts -> accounts.filterNot { com.kachat.app.util.KaspaNetwork.isSameAccount(it.address, address) } }
        val active = sharedPrefs.getString(PREF_ACTIVE_ADDRESS, null)
        if (active != null && com.kachat.app.util.KaspaNetwork.isSameAccount(active, address)) {
            sharedPrefs.edit().remove(PREF_ACTIVE_ADDRESS).apply()
        }
        removeAccountState(address)
        refreshActiveAddressFlow()
        // only now: forgotten earlier, its tabs turned social under the delete (iOS 5.6, audit 2026-12-16 WO-7)
        WalletOnly.forget(address)
    }

    /**
     * What this store keeps about an account besides its record: its spending addresses' hidden
     * flags, labels and cache, the Receive QR's index, the Manage Addresses snapshot and when it
     * was added - gone with it, on both networks (iOS bfe9f022, Delete Account removes all local
     * data). The address-keyed sets lose only the addresses this account derived.
     */
    private fun removeAccountState(address: String) {
        // each chatting address the account used before this one too (iOS 4f8e14bb)
        val owned = listOf(address) + previousChattingAddresses(address)
        fun isThisAccount(walletAddress: String) = owned.any { com.kachat.app.util.KaspaNetwork.isSameAccount(walletAddress, it) }
        val cached = getAllCachedSpendingAddresses()
        val ownAddresses = cached.filter { isThisAccount(it.walletAddress) }.map { it.address }.toSet()
        val ownLowered = ownAddresses.map { it.lowercase() }.toSet()
        saveHiddenSpendingAddresses(getAllHiddenSpendingAddresses().filterNot { isThisAccount(it.walletAddress) })
        saveSpendingAddressLabels(getAllSpendingAddressLabels().filterNot { isThisAccount(it.walletAddress) })
        saveSpendingUtxoLabels(getAllSpendingUtxoLabels().filterNot { it.address in ownAddresses })
        spendingAddressCacheMemo = cached.filterNot { isThisAccount(it.walletAddress) }
        val quantumSpent = quantumSpentAddresses() - ownLowered
        quantumSpentMemo = quantumSpent
        val editor = sharedPrefs.edit()
            .putString(PREF_SPENDING_ADDRESS_CACHE, gson.toJson(spendingAddressCacheMemo))
            .putString(PREF_QUANTUM_SPENT_ADDRESSES, gson.toJson(quantumSpent))
        for (variant in owned.flatMap { com.kachat.app.util.KaspaNetwork.accountAddressVariants(it) }) {
            // the account's used-address list (iOS 1c54aa68, audit 2026-12-10-3 L17)
            removeUsedAddressCache(variant, editor)
            editor.remove("receive_index_$variant")
            editor.remove("receive_waiting_$variant")
            editor.remove("receive_handed_out_$variant")
            // K's own hides and the retired quantum Receive pointer (iOS 7d3fc478)
            editor.remove("spending_auto_hidden_$variant")
            // Address #1's once-only look, made here, and an owed Discover (iOS 5.6)
            editor.remove("spending_first_hidden_v1_$variant")
            editor.remove("spending_made_here_$variant")
            editor.remove("spending_discover_owed_$variant")
            editor.remove("receive_retired_quantum_$variant")
            // Receive > Kaspa's own pointer (iOS 4ae506da `quantumReceiveIndex`)
            editor.remove("receive_quantum_index_$variant")
            editor.remove(emptyUsedCleanupKey(variant))
            editor.remove("${PREF_MANAGE_ADDRESSES_SNAPSHOT}_$variant")
            editor.remove(addedAtKey(variant))
            editor.remove(previousChattingKey(variant))
        }
        editor.apply()
        // its picture on the sign-in screen and in the account switcher (iOS 8cb4c88e
        // `SavedAccountAvatars.remove`)
        runCatching { SavedAccountAvatars.removeFor(context, address) }
        // quantum-safe key pins from before they were kept per account: with the last account (iOS audit 2026-12-21 M10)
        if (getAccounts().none { !com.kachat.app.util.KaspaNetwork.isSameAccount(it.address, address) }) {
            runCatching { com.kachat.app.services.quantumsafe.QuantumSafeKeyPins.removeShared(context) }
        }
        // .kachat (iOS 148a5331 `deleteAllKachatCommitSalts`, `KachatNameReminders.removeAll`):
        // the claims' commit salts and the names' local reminders go with the account
        for (variant in owned.flatMap { com.kachat.app.util.KaspaNetwork.accountAddressVariants(it) }) {
            runCatching { com.kachat.app.services.kachatnames.KachatNamesActions.deleteAllCommitSalts(context, variant) }
            runCatching { com.kachat.app.services.kachatnames.KachatNameReminders.removeAllFor(context, variant) }
            // its quantum-safe chat keys, which chats were quantum-safe, and whether its key record went out (iOS 5.6)
            runCatching { com.kachat.app.services.quantumsafe.QuantumSafeChatKeyStore.removeAll(variant) }
            runCatching { com.kachat.app.services.quantumsafe.QuantumSafeLedger.removeAll(variant) }
            runCatching { com.kachat.app.services.quantumsafe.QuantumSafeGroupEpochs.removeAll(variant) }
            runCatching { com.kachat.app.services.quantumsafe.QuantumSafeCatchUp.removeAll(variant) }
            // everyone's keys it looked up (iOS audit 2026-12-21 M10)
            runCatching { com.kachat.app.services.quantumsafe.QuantumSafeKeyPins.removeAll(context, variant) }
            runCatching {
                context.getSharedPreferences("kachat_quantum_safe", Context.MODE_PRIVATE).edit()
                    .remove("kachat_pq_key_published_${variant.lowercase()}")
                    .remove("kachat_pq_setups_sent_${variant.lowercase()}")
                    .apply()
            }
        }
    }

    // --- Identity (chatting) derivation, family-aware -----------------------------------------
    //
    // DECISION: KaChat's own spending-address chain stays on the fixed m/44'/111111'/1' branch
    // REGARDLESS of the imported wallet's source family (see [deriveKey] below, which is now used
    // by the spending chain only). Spending addresses are funds KaChat itself derives, reveals and
    // controls (payment pools, fresh change, reservations) — they are not something the source
    // wallet ever derived, so there is nothing to "find" on the source family's branch, and
    // keeping them pinned to account 1' guarantees no source family (standard account 0', legacy
    // 972, OneKey's tweaked account-0' keys) can ever collide with them. Mirrors the identical
    // decision comment in iOS's WalletManager.

    /**
     * The family's shared base node, from which each identity index derives with one final step
     * (see [identityPrivateKeyBytes]). Deriving this once per scan/import is the expensive part
     * (PBKDF2 mnemonic-to-seed plus the hardened HMAC-SHA512 chain), so callers that need many
     * indices reuse one node — same reasoning as [spendingChainKey].
     */
    private fun identityBaseNode(
        mnemonic: List<String>,
        passphrase: String,
        family: WalletSourceFamily,
        form: PassphraseForm = PassphraseForm.NFKD
    ): DeterministicKey {
        return identityBaseNode(seedFor(mnemonic, passphrase, form), family)
    }

    /** [identityBaseNode] from an already-made [seed], so one PBKDF2 serves every family import
     *  checks (iOS da467165 `importCandidates`). */
    private fun identityBaseNode(seed: ByteArray, family: WalletSourceFamily): DeterministicKey {
        val master = HDKeyDerivation.createMasterPrivateKey(seed)
        val purpose = HDKeyDerivation.deriveChildKey(master, ChildNumber(44, true))
        return when (family) {
            // m/44'/111111'/0'/0 — OneKey shares the standard chain; only the final key is tweaked.
            WalletSourceFamily.KASPA_STANDARD, WalletSourceFamily.ONE_KEY -> {
                val coinType = HDKeyDerivation.deriveChildKey(purpose, ChildNumber(111111, true))
                val account = HDKeyDerivation.deriveChildKey(coinType, ChildNumber(0, true))
                HDKeyDerivation.deriveChildKey(account, ChildNumber(0, false))
            }
            // m/44'/972/0'/0' — 972 deliberately NOT hardened (replicates KasWare's "m/44'/972/0'"
            // string exactly); the change level is hardened, and so is the final index (applied in
            // [identityPrivateKeyBytes]).
            WalletSourceFamily.KASPA_LEGACY_972 -> {
                val coinType = HDKeyDerivation.deriveChildKey(purpose, ChildNumber(972, false))
                val account = HDKeyDerivation.deriveChildKey(coinType, ChildNumber(0, true))
                HDKeyDerivation.deriveChildKey(account, ChildNumber(0, true))
            }
            // m/44'/111111'/0' — Chainge's single 0' leaf is applied as the "index 0" step in
            // [identityPrivateKeyBytes] (iOS da467165).
            WalletSourceFamily.CHAINGE -> {
                val coinType = HDKeyDerivation.deriveChildKey(purpose, ChildNumber(111111, true))
                HDKeyDerivation.deriveChildKey(coinType, ChildNumber(0, true))
            }
        }
    }

    /** Applies the family's index rule to [baseNode]. Null for indexes the family does not have
     *  (Chainge has exactly one address) or when the key is unusable (a failed OneKey tweak). */
    private fun identityPrivateKeyBytes(
        baseNode: DeterministicKey,
        index: Int,
        family: WalletSourceFamily
    ): ByteArray? = when (family) {
        WalletSourceFamily.KASPA_STANDARD ->
            HDKeyDerivation.deriveChildKey(baseNode, ChildNumber(index, false)).privKeyBytes
        WalletSourceFamily.KASPA_LEGACY_972 ->
            HDKeyDerivation.deriveChildKey(baseNode, ChildNumber(index, true)).privKeyBytes
        WalletSourceFamily.CHAINGE ->
            if (index == 0) HDKeyDerivation.deriveChildKey(baseNode, ChildNumber(0, true)).privKeyBytes else null
        WalletSourceFamily.ONE_KEY ->
            oneKeyTweakedPrivateKey(HDKeyDerivation.deriveChildKey(baseNode, ChildNumber(index, false)).privKeyBytes)
    }

    /**
     * OneKey's BIP340 taproot-style key tweak, replicated from KasWare's
     * `_onekeyPrivateKeyFromOriginPrivateKey` (bip340.ts) and iOS's `oneKeyTweakedPrivateKey`:
     * if the compressed pubkey has an odd Y (0x03 prefix), negate the private key mod n; then add
     * taggedHash("TapTweak", xOnlyPubkey) mod n. The address derives from the tweaked key. The
     * x-only pubkey is unaffected by the negation (negating flips Y only), so it is read off the
     * original point.
     */
    private fun oneKeyTweakedPrivateKey(privateKey: ByteArray): ByteArray? = try {
        val n = com.kachat.app.util.Secp256k1.N
        val d0 = java.math.BigInteger(1, privateKey)
        if (d0.signum() <= 0 || d0 >= n) {
            null
        } else {
            val point = com.kachat.app.util.Secp256k1.G.multiply(d0).normalize()
            // Compressed prefix 0x03 == odd Y.
            val d = if (point.affineYCoord.toBigInteger().testBit(0)) n.subtract(d0) else d0
            val xOnly = to32Bytes(point.affineXCoord.toBigInteger())
            val tweak = java.math.BigInteger(1, taggedSha256("TapTweak", xOnly))
            val tweaked = d.add(tweak).mod(n)
            if (tweaked.signum() == 0) null else to32Bytes(tweaked)
        }
    } catch (e: Exception) {
        null
    }

    /** BIP340 tagged hash: SHA256(SHA256(tag) || SHA256(tag) || data). */
    private fun taggedSha256(tag: String, data: ByteArray): ByteArray {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        val tagHash = digest.digest(tag.toByteArray(Charsets.UTF_8))
        digest.reset()
        digest.update(tagHash)
        digest.update(tagHash)
        digest.update(data)
        return digest.digest()
    }

    /** Fixed-width 32-byte big-endian encoding (BigInteger.toByteArray may add a sign byte or drop leading zeros). */
    private fun to32Bytes(value: java.math.BigInteger): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(32)
        if (raw.size >= 32) {
            System.arraycopy(raw, raw.size - 32, out, 0, 32)
        } else {
            System.arraycopy(raw, 0, out, 32 - raw.size, raw.size)
        }
        return out
    }

    /** Encoded for the network this launch runs on - kaspa: or kaspatest:. */
    private fun addressFromPrivateKeyBytes(privateKey: ByteArray): String =
        KaspaAddress.encode(com.kachat.app.util.KaspaNetwork.hrp, 0x00, com.kachat.app.util.Schnorr.publicKeyXOnly(privateKey))

    /**
     * The chatting address a seed would produce with [passphrase], without committing anything.
     *
     * Exists for the passphrase step, where seeing address #0 change as you type is the only
     * direct evidence that a passphrase opens a DIFFERENT account rather than protecting the same
     * one - which is the single thing people get wrong about passphrases. Null when the words are
     * not a usable mnemonic.
     */
    fun previewIdentityAddress(
        mnemonic: List<String>,
        passphrase: String,
        family: WalletSourceFamily = WalletSourceFamily.KASPA_STANDARD,
        index: Int = 0,
    ): String? = try {
        deriveIdentityAddress(mnemonic, passphrase, family, index)
    } catch (e: Exception) {
        null
    }

    /**
     * Identity (chatting) address for one seed at one index within one source family — the single
     * place a chatting address is ever derived from.
     */
    private fun deriveIdentityAddress(
        mnemonic: List<String>,
        passphrase: String,
        family: WalletSourceFamily,
        index: Int,
        form: PassphraseForm = PassphraseForm.NFKD
    ): String {
        val base = identityBaseNode(mnemonic, passphrase, family, form)
        val privateKey = identityPrivateKeyBytes(base, index, family)
            ?: throw IllegalStateException("This wallet type has no address at index $index.")
        return addressFromPrivateKeyBytes(privateKey)
    }

    /**
     * Shared HD path walk for the SPENDING chain — `m/44'/111111'/{accountIndex}'/0/{addressIndex}`.
     * The spending-address chain lives at `accountIndex=1`, a distinct hardened branch pinned
     * regardless of the account's [WalletSourceFamily] (see the decision comment above), so it can
     * never collide with any family's identity path no matter how far its own addressIndex
     * advances. Identity keys no longer come through here — see [identityBaseNode].
     */
    private fun deriveKey(
        mnemonic: List<String>,
        accountIndex: Int = 1,
        addressIndex: Int = 0,
        passphrase: String = "",
        form: PassphraseForm = PassphraseForm.NFKD
    ): DeterministicKey {
        // The optional BIP39 passphrase feeds the PBKDF2 seed derivation ([seedFor]). Empty
        // string = no passphrase = the account's historical derivation.
        val seed = seedFor(mnemonic, passphrase, form)
        val masterKey = HDKeyDerivation.createMasterPrivateKey(seed)

        val key44h = HDKeyDerivation.deriveChildKey(masterKey, ChildNumber(44, true))
        val keyKaspaH = HDKeyDerivation.deriveChildKey(key44h, ChildNumber(111111, true))
        val keyAccountH = HDKeyDerivation.deriveChildKey(keyKaspaH, ChildNumber(accountIndex, true))
        val keyChain0 = HDKeyDerivation.deriveChildKey(keyAccountH, ChildNumber(0, false))
        return HDKeyDerivation.deriveChildKey(keyChain0, ChildNumber(addressIndex, false))
    }

    /** The active account's BIP39 passphrase (empty when it has none), used to re-derive its keys. */
    private fun activePassphrase(): String = getActiveAccount()?.passphrase ?: ""

    /** How the active account's seed is made from its passphrase (audit XP-013). */
    private fun activePassphraseForm(): PassphraseForm =
        getActiveAccount()?.let { passphraseFormOf(it) } ?: PassphraseForm.NFKD

    /** The active account's identity derivation family (KASPA_STANDARD for every account that
     *  was saved before families were stored). */
    fun activeSourceFamily(): WalletSourceFamily =
        WalletSourceFamily.fromRaw(getActiveAccount()?.sourceFamily)

    /** The identity-chain index the active account's chatting address is derived at (0 = default). */
    fun activeChattingAddressIndex(): Int = getActiveAccount()?.chattingAddressIndex ?: 0

    /**
     * Returns the primary Kaspa address for the active wallet.
     */
    fun getAddress(): String {
        return getActiveAccount()?.address ?: throw IllegalStateException("No active account")
    }

    fun getAccountName(): String {
        return getActiveAccount()?.name ?: "My Account"
    }

    /** Renames a saved account in place — used from the Profile screen's editable account name. */
    fun renameAccount(address: String, newName: String) {
        // Matched by key, not by string: the address passed may be the other network's encoding
        // (iOS 3942a5b7 renameSavedAccount). Never writes when the stored list can't be read -
        // an empty list written back would drop every account (see updateAccounts).
        updateAccounts { accounts ->
            accounts.map { if (com.kachat.app.util.KaspaNetwork.isSameAccount(it.address, address)) it.copy(name = newName) else it }
        }
    }

    fun getActiveMnemonic(): String? {
        return getActiveAccount()?.mnemonic
    }

    /** The active account's BIP39 passphrase, or null when it has none - part of the backup: the
     *  words alone restore a different, empty wallet (iOS 3076ab7, IOS-017). */
    fun getActivePassphrase(): String? = activePassphrase().takeIf { it.isNotEmpty() }

    fun getPrivateKeyHex(): String {
        return getPrivateKeyBytes().joinToString("") { "%02x".format(it) }
    }

    /**
     * The active account's identity (chatting) private key — re-derived from its persisted
     * [WalletSourceFamily] and [Account.chattingAddressIndex], so an imported KDX/OneKey seed and
     * a chosen non-default chatting index both keep producing the key that actually matches the
     * stored address. Every identity consumer (handshakes, ECIES, deterministic aliases, message
     * signing) funnels through here.
     */
    fun getPrivateKeyBytes(): ByteArray {
        // Signed out: no key at all, not one read back from the stored seed (iOS 83806b3d) - a
        // send, decrypt or push still running after Log Out must not sign as the old account.
        if (isLoggedOut) throw IllegalStateException("Signed out")
        val account = getActiveAccount() ?: throw IllegalStateException("No active account")
        val family = WalletSourceFamily.fromRaw(account.sourceFamily)
        val form = passphraseFormOf(account)
        // Derived once per account and kept in memory (iOS WalletManager `cachedPrivateKey`): the
        // seed's PBKDF2 ran on every call - about three times per message send, on the main
        // thread, and once per contact in a sweep. Keyed by everything the key is made of, so a
        // switch of account, chatting address or wallet type derives again.
        val fingerprint = identityKeyFingerprint(account.mnemonic, account.passphrase ?: "", family, form, account.chattingAddressIndex)
        cachedIdentityKey?.let { (cachedFor, key) -> if (cachedFor.contentEquals(fingerprint)) return key.copyOf() }
        val mnemonic = account.mnemonic.split(" ")
        val baseNode = identityBaseNode(mnemonic, account.passphrase ?: "", family, form)
        val key = identityPrivateKeyBytes(baseNode, account.chattingAddressIndex, family)
            ?: throw IllegalStateException("This wallet type has no address at index ${account.chattingAddressIndex}.")
        cachedIdentityKey = fingerprint to key.copyOf()
        return key
    }

    /** The active identity key and what it was derived from ([identityKeyFingerprint]); dropped
     *  whenever an account is removed or the wallet wiped. */
    @Volatile
    private var cachedIdentityKey: Pair<ByteArray, ByteArray>? = null

    private fun identityKeyFingerprint(
        mnemonic: String,
        passphrase: String,
        family: WalletSourceFamily,
        form: PassphraseForm,
        index: Int,
    ): ByteArray {
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        listOf(mnemonic, passphrase, family.name, form.name, index.toString()).forEach {
            val bytes = it.toByteArray(Charsets.UTF_8)
            digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
            digest.update(bytes)
        }
        return digest.digest()
    }

    private fun clearIdentityKeyCache() {
        cachedIdentityKey = null
        // the spending and quantum chain nodes go with it: Log Out, a switch, Delete Account (iOS 1c54aa68)
        derivedNodes.reset()
        // what gifts' and covenants' keys come from (iOS bbb15042 `resetCovenants`, audit 2026-12-04 L20)
        com.kachat.app.services.covenants.CovenantKeys.reset()
        // quantum-safe chats' keys, from the same words (iOS `resetCovenants`)
        com.kachat.app.services.quantumsafe.QuantumSafeAccount.reset()
    }

    // --- Spending address (accountIndex=1 branch) ---------------------------------------
    // Separate from the identity address above: a payment whose From is a spending address
    // spends from it with its own key and routes change to a never-used next index (see
    // KaspaWalletEngine.sendSpendingPayment). Messaging (handshakes/chat messages) is untouched —
    // still identity-address-sourced via getAddress()/getPrivateKeyBytes() above.

    private fun activeMnemonicWords(): List<String> =
        getActiveMnemonic()?.split(" ") ?: throw IllegalStateException("No active account")

    /** One derived spending-chain ADDRESS (never a key), persisted so repeat lookups skip the
     *  PBKDF2 seed derivation entirely. Addresses are deterministic per (wallet, index) — the
     *  wallet address already encodes mnemonic+passphrase, so entries never go stale. Flat
     *  (walletAddress, index) keying, same pattern as [HiddenSpendingAddress]. */
    private data class CachedSpendingAddress(val walletAddress: String, val index: Int, val address: String)

    /** Same memo as [accountsCache], for the blob [deriveSpendingAddress] consults on every
     *  single index lookup. Invalidated by [cacheSpendingAddresses] and [wipe]. */
    @Volatile private var spendingAddressCacheMemo: List<CachedSpendingAddress>? = null

    private fun getAllCachedSpendingAddresses(): List<CachedSpendingAddress> {
        spendingAddressCacheMemo?.let { return it }
        val json = sharedPrefs.getString(PREF_SPENDING_ADDRESS_CACHE, null)
            ?: return emptyList<CachedSpendingAddress>().also { spendingAddressCacheMemo = it }
        val parsed = try {
            gson.fromJson<List<CachedSpendingAddress>>(json, SPENDING_CACHE_TYPE) ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        spendingAddressCacheMemo = parsed
        return parsed
    }

    /** Every spending address this phone has derived, for every account it holds (the saved
     *  ones too, whose seeds aren't decrypted) - what a payment_notice may never claim as a
     *  contact's payment (IOS-083, iOS `cachedSpendingAddresses(ofAccount:)`). */
    fun allCachedSpendingAddresses(): List<String> = getAllCachedSpendingAddresses().map { it.address }

    /** The spending addresses this phone derived for one account (either network's form of
     *  [account]) - iOS `cachedSpendingAddresses(ofAccount:)`. */
    fun cachedSpendingAddresses(ofAccount: String): List<String> =
        getAllCachedSpendingAddresses()
            .filter { com.kachat.app.util.KaspaNetwork.isSameAccount(it.walletAddress, ofAccount) }
            .map { it.address }

    /** Whether [address] is the signed-in account's chatting address or one of its spending addresses derived on this
     *  phone (hidden ones too), from what's held only - no derivation: for screens deciding whether a coin event is
     *  theirs (iOS 1c54aa68 `isOwnHotAddress`, audit 2026-12-10-2 M7). */
    fun isOwnHotAddress(address: String): Boolean {
        val lowered = address.trim().lowercase()
        if (lowered.isEmpty()) return false
        val account = getActiveAccount()?.address ?: return false
        if (account.lowercase() == lowered) return true
        return getAllCachedSpendingAddresses().any {
            it.address.lowercase() == lowered && com.kachat.app.util.KaspaNetwork.isSameAccount(it.walletAddress, account)
        }
    }

    /** [ofAccount]'s derived-address cache by slot, no derivation (iOS 7d3fc478 `DerivedAddressStore.addresses`). */
    fun cachedSpendingAddressIndices(ofAccount: String): Map<Int, String> =
        getAllCachedSpendingAddresses()
            .filter { com.kachat.app.util.KaspaNetwork.isSameAccount(it.walletAddress, ofAccount) }
            .associate { it.index to it.address }

    private fun cacheSpendingAddresses(walletAddress: String, byIndex: Map<Int, String>) {
        if (byIndex.isEmpty()) return
        val existing = getAllCachedSpendingAddresses()
            .filterNot { it.walletAddress == walletAddress && byIndex.containsKey(it.index) }
        val added = byIndex.map { (index, address) -> CachedSpendingAddress(walletAddress, index, address) }
        val merged = existing + added
        spendingAddressCacheMemo = merged
        sharedPrefs.edit().putString(PREF_SPENDING_ADDRESS_CACHE, gson.toJson(merged)).apply()
    }

    fun deriveSpendingAddress(index: Int): String {
        val walletAddress = getActiveAccount()?.address
        if (walletAddress != null) {
            getAllCachedSpendingAddresses()
                .firstOrNull { it.walletAddress == walletAddress && it.index == index }
                ?.let { return it.address }
        }
        val address = if (isQuantumIndex(index)) {
            // the m/22' node, not the legacy chain (same cache: the index spaces cannot collide)
            quantumAddress(quantumChainKey(), index - QUANTUM_INDEX_BASE)
        } else {
            addressFromKey(deriveKey(activeMnemonicWords(), accountIndex = 1, addressIndex = index, passphrase = activePassphrase(), form = activePassphraseForm()))
        }
        if (walletAddress != null) cacheSpendingAddresses(walletAddress, mapOf(index to address))
        return address
    }

    /**
     * The shared spending-chain node (m/44'/111111'/1'/0), derived once — each
     * [deriveSpendingAddress] call redoes the expensive PBKDF2 mnemonic-to-seed plus four
     * derivations from scratch, which is fine for one lookup but dominates when a caller needs
     * every revealed address (pool validation, address-activity watch sets). Mirrors iOS's
     * `spendingChangeKey()` optimization.
     */
    private fun spendingChainKey(): DeterministicKey = heldChainNode(DerivedNodeCache.Chain.SPENDING) {
        spendingChainNode(seedFor(activeMnemonicWords(), activePassphrase(), activePassphraseForm()))
    }

    private inline fun heldChainNode(chain: DerivedNodeCache.Chain, derive: () -> DeterministicKey): DeterministicKey {
        val owner = getActiveAccount()?.address ?: return derive()
        derivedNodes.node(chain, owner)?.let { return it }
        return derive().also { derivedNodes.keep(chain, owner, it) }
    }

    // --- Quantum-safe chain (KIP-22) --------------------------------------------------------
    //
    // Path m/22'/111111'/0'/0/<n> (KIP-0022), from the same seed. The address is the P2SH of the
    // redeem script `<x-only key> OP_CHECKSIG`, so the chain shows only a hash of the key until
    // the address spends - a quantum attacker reading addresses learns nothing. Public index
    // [QUANTUM_INDEX_BASE] + n, with its own bound ([Account.maxQuantumAddressIndex]). The
    // chatting address is unchanged by design (its key is published for encryption).

    /** The quantum chain node (m/22'/111111'/0'/0), one seed derivation per call like
     *  [spendingChainKey]. */
    private fun quantumChainKey(): DeterministicKey = heldChainNode(DerivedNodeCache.Chain.QUANTUM) {
        quantumChainNode(seedFor(activeMnemonicWords(), activePassphrase(), activePassphraseForm()))
    }

    /** The active account's highest revealed quantum chain index; -1 before the first one. */
    fun maxQuantumAddressIndex(): Int = getActiveAccount()?.let { maxQuantumIndex(it) } ?: -1

    /** Raises [walletAddress]'s quantum bound to [quantumIndex] (chain index, not public). Only
     *  ever grows. */
    fun ensureMaxQuantumAddressIndexAtLeast(walletAddress: String, quantumIndex: Int) {
        // The end passing over the Receive QR's slot, picked but not shown yet, doesn't list it
        // (iOS 4f8e14bb).
        val currentMax = getAccounts().firstOrNull { it.address == walletAddress }?.let { maxQuantumIndex(it) } ?: -1
        getReceiveAddressIndex(walletAddress)?.let { receive ->
            if (receive > QUANTUM_INDEX_BASE + currentMax && receive < QUANTUM_INDEX_BASE + quantumIndex) {
                setSpendingAddressHidden(walletAddress, receive, true)
            }
        }
        updateAccounts { accounts ->
            accounts.map {
                if (it.address == walletAddress && quantumIndex > maxQuantumIndex(it)) it.copy(maxQuantumAddressIndex = quantumIndex) else it
            }
        }
    }

    /** One past every quantum slot ever revealed, in public index space - where a spend's
     *  change goes (fresh and hidden-keyed, whatever chain the spend came from). Also past any
     *  slot a send still in flight picked for its change ([pickFreshQuantumChange]), so nothing
     *  else is handed the same one before that send reveals it. */
    fun nextFreshQuantumIndex(): Int = synchronized(spendingIndexAllocationLock) {
        val active = getActiveAccount()
        nextFreshQuantumIndex(
            maxQuantumAddressIndex(),
            active?.let { pendingQuantumChange[it.address] }.orEmpty(),
            // past the retired quantum Receive pointer too (iOS 7d3fc478, audit 2026-12-08-2 L18)
            active?.let { quantumReceiveFloor(it.address) },
        )
    }

    /**
     * Checks the fresh quantum slot on chain before it is handed out (iOS
     * `verifiedFreshQuantumIndex`, da2c8e2 / IOS-101 / AND-049): the chain's end on this phone
     * can sit below slots used elsewhere (another device, a restore that ran before the sweep
     * looked far enough). While [isUsed] (the REST history check,
     * WalletService.spendingAddressUsedState) says the slot has history it is skipped and the end
     * raised, up to [MAX_USED_FRESH_QUANTUM_SKIPS] times; a check that can't be answered takes the
     * slot as is. Returns the slot (public index) - what [nextFreshQuantumIndex],
     * [pickFreshQuantumChange] and [allocateFreshQuantumIndices] hand out next, unless another
     * allocation takes it first: they stay the only allocators, under
     * [spendingIndexAllocationLock], so the in-flight guard is unchanged. Derives from the seed
     * off the main thread.
     *
     * The probe belongs to the account it started for (iOS 6891935, IOS-109 / AND-056, the
     * sweep's rule from IOS-107): [owner] (default: the active account) is taken when it starts,
     * its slots are derived from that account's own quantum chain and a used slot raises THAT
     * account's chain end, even if another account is active when a probe returns. Once the
     * account has been removed it writes nothing more.
     */
    suspend fun verifyFreshQuantumIndex(owner: String? = null, isUsed: suspend (String) -> Boolean?): Int {
        val account = spendingSweepAccount(owner) ?: return nextFreshQuantumIndex()
        return verifyFreshQuantumIndex(account, isUsed)
    }

    /** [verifyFreshQuantumIndex] for an account already taken (Generate New Address reveals on
     *  the same one it probed). */
    suspend fun verifyFreshQuantumIndex(account: SpendingSweepAccount, isUsed: suspend (String) -> Boolean?): Int =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            firstFreshQuantumSlot(
                next = { nextFreshQuantumIndex(account) },
                address = { index -> deriveSpendingAddresses(listOf(index), account)[index] },
                isUsed = isUsed,
                skip = { index -> skipUsedQuantumSlot(account, index) },
            )
        }

    /** [verifyFreshQuantumIndex] for a payment request: null - nothing handed out - when a slot's used check couldn't
     *  be read (iOS 1c54aa68 `unknownIsTaken`, audit 2026-12-10-4 L5). */
    suspend fun verifyFreshQuantumIndexForRequest(account: SpendingSweepAccount, isUsed: suspend (String) -> Boolean?): Int? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            firstFreshQuantumSlot(
                next = { nextFreshQuantumIndex(account) },
                address = { index -> deriveSpendingAddresses(listOf(index), account)[index] },
                isUsed = isUsed,
                skip = { index -> skipUsedQuantumSlot(account, index) },
                unknownIsTaken = true,
            )
        }

    /** [nextFreshQuantumIndex] for [account], whichever account is active. */
    private fun nextFreshQuantumIndex(account: SpendingSweepAccount): Int = synchronized(spendingIndexAllocationLock) {
        nextFreshQuantumIndex(
            sweepAccountRecord(account)?.let { maxQuantumIndex(it) } ?: -1,
            pendingQuantumChange[account.owner].orEmpty(),
            quantumReceiveFloor(account.owner),
        )
    }

    /** Raises [account]'s quantum bound past used public [index] (iOS
     *  `setMaxQuantumAddressIndex(index - quantumIndexBase, owner:)`), keeping hidden any slot a
     *  send in flight picked that the bound newly passes - as [allocateFreshQuantumIndices] does.
     *  False, writing nothing, once [account] has been removed (IOS-109 / AND-056). */
    private fun skipUsedQuantumSlot(account: SpendingSweepAccount, index: Int): Boolean = synchronized(spendingIndexAllocationLock) {
        val record = sweepAccountRecord(account) ?: return@synchronized false
        android.util.Log.i("WalletManager", "Quantum slot ${index - QUANTUM_INDEX_BASE} already has history - skipping it")
        // Used elsewhere (another device, before a restore): covered so it's never handed out,
        // but not listed while it's empty - it and every slot the end passes (a send's change
        // still in flight among them) hidden as waiting, back once one holds Kaspa (iOS 46bde0ad
        // `raiseQuantumChainEndHidden`, owner 2026-12-01).
        raiseQuantumChainEndHidden(record.address, index - QUANTUM_INDEX_BASE)
    }

    /** The KIP-22 redeem script of a quantum index's key, pushed after each signature when it
     *  spends; null for a legacy index. Derives from the seed. */
    fun quantumRedeemScript(index: Int): ByteArray? {
        if (!isQuantumIndex(index)) return null
        return quantumRedeemScript(HDKeyDerivation.deriveChildKey(quantumChainKey(), ChildNumber(index - QUANTUM_INDEX_BASE, false)))
    }

    /**
     * Reveals a brand-new quantum-safe slot and returns its public index - what Generate New
     * Address makes from now on (iOS `generateNextQuantumAddress`). Always extends the chain: a
     * never-spent-from address is the whole point, so nothing is recycled here.
     *
     * Past every change slot a send still has in flight, too ([nextFreshQuantumIndex], under
     * [spendingIndexAllocationLock] like every other allocation): Generate must never hand out the
     * slot a send picked for its change. Those it passes stay hidden, as a reservation leaves them
     * ([allocateFreshQuantumIndices]); their send lists them if it goes through. iOS has no
     * in-flight tracking - this is Android's own guarantee.
     */
    fun generateNextQuantumAddress(walletAddress: String): Int = synchronized(spendingIndexAllocationLock) {
        val account = getAccounts().firstOrNull { it.address == walletAddress } ?: getActiveAccount()
        val revealedMax = account?.let { maxQuantumIndex(it) } ?: -1
        val inFlight = pendingQuantumChange[walletAddress].orEmpty()
        val index = nextFreshQuantumIndex(revealedMax, inFlight, quantumReceiveFloor(walletAddress))
        // every slot skipped on the way (a send's change still out, the retired Receive pointer) stays hidden until
        // paid: only the one asked for shows (iOS 7d3fc478, audit 2026-12-07-3 L13)
        raiseQuantumChainEndHidden(walletAddress, index - QUANTUM_INDEX_BASE - 1)
        ensureMaxQuantumAddressIndexAtLeast(walletAddress, index - QUANTUM_INDEX_BASE)
        setSpendingAddressHidden(walletAddress, index, hidden = false)
        index
    }

    /** The quantum slots (public index) sends still in flight picked for their change on the
     *  active account - taken, so never recycled or handed out ([pickFreshQuantumChange]). */
    fun inFlightQuantumChange(): Set<Int> = synchronized(spendingIndexAllocationLock) {
        getActiveAccount()?.let { pendingQuantumChange[it.address]?.toSet() }.orEmpty()
    }

    /** Quantum addresses this phone has spent FROM, lowercased: the spend put their key on chain
     *  for good, so the shield comes off (iOS `qspent`). Address-keyed like the used cache - an
     *  address is one wallet's. Never unmarked: a revealed key cannot be unrevealed. */
    @Volatile private var quantumSpentMemo: Set<String>? = null

    private fun quantumSpentAddresses(): Set<String> {
        quantumSpentMemo?.let { return it }
        val json = sharedPrefs.getString(PREF_QUANTUM_SPENT_ADDRESSES, null)
            ?: return emptySet<String>().also { quantumSpentMemo = it }
        val parsed = try {
            gson.fromJson<Set<String>>(json, USED_ADDRESSES_TYPE) ?: emptySet()
        } catch (e: Exception) {
            emptySet()
        }
        quantumSpentMemo = parsed
        return parsed
    }

    /** Marks [address]'s key as revealed by a spend - the moment the app sends from it, or when
     *  the chain shows a spend made elsewhere (WalletService.quantumAddressSpentState).
     *
     *  [owner]: the account whose address spent, when the caller started before an await the
     *  person may have switched accounts across (iOS ca09dd0, IOS-109 / AND-056). The mark is
     *  address-keyed here, so it is that account's whichever is active; nothing is written once
     *  [owner] has been removed. Null = the active account. */
    fun markQuantumAddressSpent(address: String, owner: String? = null) {
        if (!ownerStillSaved(getAccounts(), owner)) return
        val lowered = address.trim().lowercase()
        if (lowered.isEmpty()) return
        val current = quantumSpentAddresses()
        if (lowered in current) return
        val updated = current + lowered
        quantumSpentMemo = updated
        sharedPrefs.edit().putString(PREF_QUANTUM_SPENT_ADDRESSES, gson.toJson(updated)).apply()
    }

    fun isQuantumAddressSpentLocally(address: String): Boolean = address.trim().lowercase() in quantumSpentAddresses()

    /** Every revealed spending address: the legacy chain (0..its bound), then the quantum chain
     *  (0..its bound), derived with one seed computation per chain - for own-address watch sets
     *  and received-pool validation. Empty if there's no active account. */
    fun allSpendingAddresses(): List<String> {
        val account = getActiveAccount() ?: return emptyList()
        val maxIndex = legacyMaxSpendingIndex(account)
        val quantumMax = maxQuantumIndex(account)
        val quantumRange = QUANTUM_INDEX_BASE until (QUANTUM_INDEX_BASE + quantumMax + 1)
        // Cache-first: this runs on the 30s address-activity poll, and the full PBKDF2 seed
        // derivation per pass was pure waste once every index has been derived once.
        val cached = getAllCachedSpendingAddresses()
            .filter { it.walletAddress == account.address }
            .associate { it.index to it.address }
        if ((0..maxIndex).all { cached.containsKey(it) } && quantumRange.all { cached.containsKey(it) }) {
            return (0..maxIndex).map { cached.getValue(it) } + quantumRange.map { cached.getValue(it) }
        }
        val chainKey = try { spendingChainKey() } catch (e: Exception) { return emptyList() }
        val derived = (0..maxIndex).associateWith { index ->
            cached[index] ?: addressFromKey(HDKeyDerivation.deriveChildKey(chainKey, ChildNumber(index, false)))
        }.toMutableMap()
        if (quantumMax >= 0) {
            val quantumKey = try { quantumChainKey() } catch (e: Exception) { null }
            if (quantumKey != null) {
                for (index in quantumRange) derived[index] = cached[index] ?: quantumAddress(quantumKey, index - QUANTUM_INDEX_BASE)
            }
        }
        cacheSpendingAddresses(account.address, derived)
        return derived.keys.sorted().map { derived.getValue(it) }
    }

    /**
     * Which of this wallet's own addresses [address] is: "Chatting Address", or a spending
     * address's name ("Address #3", or the name the person gave it). Null for anyone else's.
     * The address-to-index map is built once per account and address count, hidden addresses
     * included, from the derivation cache ([deriveSpendingAddresses]); iOS 56f004f
     * `ownAddressLabel(for:)`. Derives on a miss, so call it off the main thread.
     */
    fun ownAddressLabel(address: String): String? {
        val target = address.trim().lowercase()
        if (target.isEmpty()) return null
        val account = getActiveAccount() ?: return null
        val wallet = account.address.lowercase()
        if (target == wallet) return context.getString(com.kachat.app.services.WalletOnly.word(com.kachat.app.R.string.chatting_address))
        val maxIndex = maxOf(0, legacyMaxSpendingIndex(account))
        val quantumMax = maxQuantumIndex(account)
        val key = "$wallet|$maxIndex|q$quantumMax"
        val cached = ownAddressIndexCache
        val map = if (cached != null && cached.first == key) {
            cached.second
        } else {
            // both chains: the quantum range only once one has been revealed
            val indices = (0..maxIndex) + (QUANTUM_INDEX_BASE until QUANTUM_INDEX_BASE + quantumMax + 1)
            val built = deriveSpendingAddresses(indices).entries.associate { (index, spending) -> spending.lowercase() to index }
            // a failed derivation isn't remembered: the next call tries again
            if (built.isNotEmpty()) ownAddressIndexCache = key to built
            built
        }
        val index = map[target] ?: return null
        val named = getSpendingAddressLabels(account.address)[index]?.trim().orEmpty()
        return named.ifEmpty { spendingAddressTitle(index) }
    }

    /** [ownAddressLabel]'s address-to-index map, keyed by "wallet|highest index|q highest quantum index". */
    @Volatile private var ownAddressIndexCache: Pair<String, Map<String, Int>>? = null

    /**
     * [allSpendingAddresses] plus the chatting address, lowercased - MEMOIZED per account and
     * chain lengths (the same key as [ownAddressLabel]'s cache; iOS d80c497
     * `ownAddressSetLowercased`). The contract filter
     * ([com.kachat.app.repository.ChatRepository.isKachatContractTransaction]) and the payment
     * sync's own-address checks ask this per TRANSACTION, and [allSpendingAddresses] reads the
     * whole cached address list (or derives) every call. Derives on a miss, so call it off the
     * main thread.
     */
    fun ownAddressSetLowercased(): Set<String> {
        val account = getActiveAccount() ?: return emptySet()
        val wallet = account.address.trim().lowercase()
        val key = "$wallet|${legacyMaxSpendingIndex(account)}|q${maxQuantumIndex(account)}"
        ownAddressSetCache?.let { (cachedKey, set) -> if (cachedKey == key) return set }
        val spending = runCatching { allSpendingAddresses() }.getOrDefault(emptyList())
        val set = HashSet<String>(spending.size + 1)
        spending.mapNotNullTo(set) { it.trim().lowercase().takeIf { s -> s.isNotEmpty() } }
        set.add(wallet)
        // a failed derivation isn't remembered: the next call tries again
        if (spending.isNotEmpty()) ownAddressSetCache = key to set
        return set
    }

    /** [ownAddressSetLowercased]'s set, keyed like [ownAddressIndexCache]. */
    @Volatile private var ownAddressSetCache: Pair<String, Set<String>>? = null

    /**
     * Addresses for an arbitrary set of indices, derived with ONE seed computation.
     *
     * [deriveSpendingAddress] is the single-lookup form and redoes the BIP-39 seed derivation
     * every call - PBKDF2, 2048 rounds of HMAC-SHA512, deliberately slow. That is fine once and
     * ruinous fifty times: Address Visibility derived a whole page of rows that way from inside
     * composition, on the main thread, which is what made the screen unresponsive enough that a
     * row could not be tapped. Discovery had the same shape.
     *
     * Cache-first, like [allSpendingAddresses], so a range that has already been derived costs
     * nothing at all. Unlike that one this takes any indices, not just 0..revealed bound.
     */
    fun deriveSpendingAddresses(indices: Iterable<Int>): Map<Int, String> {
        val account = getActiveAccount() ?: return emptyMap()
        return deriveCachedSpendingAddresses(account.address, indices, cacheResults = true) { missing ->
            deriveChainAddresses(missing, { spendingChainKey() }, { quantumChainKey() })
        }
    }

    /**
     * [deriveSpendingAddresses] for the Discover sweep's own account (iOS e571f45
     * `sweepAddresses(inRange:account:)`, IOS-107): [account]'s chain nodes and its own slice of
     * the address cache, whichever account is active now. Nothing is cached once the account has
     * been removed - its results are dropped anyway.
     */
    fun deriveSpendingAddresses(indices: Iterable<Int>, account: SpendingSweepAccount): Map<Int, String> =
        deriveCachedSpendingAddresses(account.owner, indices, cacheResults = sweepAccountStillSaved(account)) { missing ->
            account.derive(missing)
        }

    /** Cache-first derivation under [walletAddress]'s slice of the address cache; [derive] fills
     *  the misses (throwing = nothing derived). */
    private fun deriveCachedSpendingAddresses(
        walletAddress: String,
        indices: Iterable<Int>,
        cacheResults: Boolean,
        derive: (List<Int>) -> Map<Int, String>,
    ): Map<Int, String> {
        val wanted = indices.filter { it >= 0 }.distinct()
        if (wanted.isEmpty()) return emptyMap()
        val cached = getAllCachedSpendingAddresses()
            .filter { it.walletAddress == walletAddress }
            .associate { it.index to it.address }
        val missing = wanted.filter { !cached.containsKey(it) }
        if (missing.isEmpty()) return wanted.associateWith { cached.getValue(it) }

        val derived = try { derive(missing) } catch (e: Exception) { return emptyMap() }
        if (cacheResults) cacheSpendingAddresses(walletAddress, derived)
        return wanted.associateWith { cached[it] ?: derived.getValue(it) }
    }

    /**
     * The Discover sweep's own copy of the account it started for (iOS e571f45
     * `SpendingSweepAccount`, IOS-107): that account's address and what both its chain nodes come
     * from - legacy m/44'/111111'/1'/0 and quantum m/22'/111111'/0'/0 - taken once at the start
     * ([spendingSweepAccount]). Every derivation and write of the sweep goes through it, so
     * switching accounts mid-sweep can't send results to the other account; they still land in
     * this one's keys. The nodes are made on first use, from one seed computation, so a sweep
     * whose addresses are all cached never runs the seed's PBKDF2.
     */
    class SpendingSweepAccount internal constructor(
        val owner: String,
        private val words: List<String>,
        private val passphrase: String,
        private val form: PassphraseForm,
    ) {
        private val seed: ByteArray by lazy { seedFor(words, passphrase, form) }
        private val changeKey: DeterministicKey by lazy { spendingChainNode(seed) }
        private val chainKey: DeterministicKey by lazy { quantumChainNode(seed) }

        /** [indices]' addresses on this account's own chains (no cache). Throws when the seed
         *  can't be made. */
        internal fun derive(indices: Collection<Int>): Map<Int, String> =
            deriveChainAddresses(indices, { changeKey }, { chainKey })
    }

    /** The sweep's account: [owner]'s saved record (default: the active account), taken now -
     *  null when no such account is saved. */
    fun spendingSweepAccount(owner: String? = null): SpendingSweepAccount? {
        val record = (if (owner == null) getActiveAccount() else getAccounts().find { it.address == owner }) ?: return null
        return SpendingSweepAccount(record.address, record.mnemonic.split(" "), record.passphrase ?: "", passphraseFormOf(record))
    }

    /** [account]'s saved record as it stands now (its bounds), whether or not it is the active
     *  one; null once it has been removed. */
    fun sweepAccountRecord(account: SpendingSweepAccount): Account? = getAccounts().find { it.address == account.owner }

    /** The sweep's results are dropped only if its account was removed meanwhile - a mere switch
     *  keeps them (iOS e571f45 `sweepAccountStillSaved`, IOS-107). */
    fun sweepAccountStillSaved(account: SpendingSweepAccount): Boolean = sweepAccountRecord(account) != null

    // --- "Ever used" cache: monotonic (a used address can never become unused), so positive
    // answers persist and skip the network history probe — mirrors iOS. Per account since iOS
    // 1c54aa68 (audit 2026-12-10-3 L17: it was one global list, never pruned, that outlived Delete
    // Account): the newest [USED_ADDRESS_CAP] of the signed-in account's, removed with the account.
    /** The signed-in account's list, in the order marked (oldest first). */
    @Volatile private var usedAddressesMemo: Set<String>? = null
    /** Whose list [usedAddressesMemo] is ("" while signed out: nothing is saved then). */
    @Volatile private var usedAddressOwner: String? = null

    private fun usedAddressOwnerNow(): String =
        (if (_loggedOut.value) null else _activeAddress.value)?.lowercase().orEmpty()

    private fun usedAddressesKey(owner: String): String = "${PREF_USED_SPENDING_ADDRESSES}_$owner"

    private fun parseUsedAddresses(json: String?): List<String> = try {
        json?.let { gson.fromJson<List<String>>(it, USED_ADDRESSES_LIST_TYPE) }.orEmpty().filterNotNull()
    } catch (e: Exception) {
        emptyList()
    }

    private fun usedAddresses(): Set<String> {
        val owner = usedAddressOwnerNow()
        usedAddressesMemo?.let { if (usedAddressOwner == owner) return it }
        synchronized(usedWriteLock) {
            usedAddressesMemo?.let { if (usedAddressOwner == owner) return it }
            // another account's list still waiting to be written goes to its own key first
            flushUsedAddressesLocked()
            var stored = if (owner.isEmpty()) emptyList() else parseUsedAddresses(sharedPrefs.getString(usedAddressesKey(owner), null))
            val legacy = sharedPrefs.getString(PREF_USED_SPENDING_ADDRESSES, null)
            if (owner.isNotEmpty() && legacy != null) {
                // once: the old global list joins this account's
                stored = usedAddressesCapped(stored, parseUsedAddresses(legacy))
                sharedPrefs.edit()
                    .putString(usedAddressesKey(owner), gson.toJson(stored))
                    .remove(PREF_USED_SPENDING_ADDRESSES)
                    .apply()
            }
            val set = LinkedHashSet(stored)
            usedAddressOwner = owner
            usedAddressesMemo = set
            return set
        }
    }

    fun isAddressKnownUsed(address: String): Boolean = address in usedAddresses()

    fun markAddressUsed(address: String) {
        if (address.isBlank()) return
        // the signed-in account's list, loaded first
        if (address in usedAddresses()) return
        synchronized(usedWriteLock) {
            val now = usedAddressesMemo ?: return
            if (address in now) return
            usedAddressesMemo = if (now.size < USED_ADDRESS_CAP) LinkedHashSet(now).apply { add(address) }
            // the oldest go first
            else LinkedHashSet(usedAddressesCapped(now.toList(), listOf(address)))
        }
        scheduleUsedAddressesWrite()
    }

    /** Delete Account: [account]'s used-address list, on disk and in memory (iOS 1c54aa68 `removeUsedAddressCache`). */
    private fun removeUsedAddressCache(account: String, editor: android.content.SharedPreferences.Editor) {
        val owner = account.lowercase()
        synchronized(usedWriteLock) {
            if (usedAddressOwner == owner) {
                usedAddressesMemo = null
                usedAddressOwner = null
            }
        }
        editor.remove(usedAddressesKey(owner))
    }

    private val usedWriteLock = Any()
    private var usedWriteScheduled = false
    private val usedWriteExecutor by lazy {
        java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "used-addresses-write").apply { isDaemon = true }
        }
    }

    /** Writes the list in memory now, under the account it belongs to. Under [usedWriteLock]. */
    private fun flushUsedAddressesLocked() {
        if (!usedWriteScheduled) return
        usedWriteScheduled = false
        val owner = usedAddressOwner?.takeIf { it.isNotEmpty() } ?: return
        val set = usedAddressesMemo ?: return
        sharedPrefs.edit().putString(usedAddressesKey(owner), gson.toJson(set.toList())).apply()
    }

    /** The used set written once a second at most, however many rows marked themselves used
     *  (iOS 09c9e601, audit 2026-11-28 M11: each "used" answer rewrote the whole list). "Used"
     *  is only a cache of what the chain says, so a write lost with the process is re-learned. */
    private fun scheduleUsedAddressesWrite() {
        synchronized(usedWriteLock) {
            if (usedWriteScheduled) return
            usedWriteScheduled = true
        }
        usedWriteExecutor.schedule({
            synchronized(usedWriteLock) { flushUsedAddressesLocked() }
        }, USED_WRITE_DELAY_MS, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    // --- Manage Addresses snapshot: opaque JSON of the last fully-loaded entry list, persisted
    // per wallet so the screen paints instantly while the live refresh runs (WalletService owns
    // the entry type and its serialization; this is just the per-wallet keyed store).
    fun getManageAddressesSnapshot(walletAddress: String): String? =
        sharedPrefs.getString("${PREF_MANAGE_ADDRESSES_SNAPSHOT}_$walletAddress", null)

    fun setManageAddressesSnapshot(walletAddress: String, json: String) {
        sharedPrefs.edit().putString("${PREF_MANAGE_ADDRESSES_SNAPSHOT}_$walletAddress", json).apply()
    }

    /** True if [address] is one of this wallet's own revealed spending-chain addresses — used to
     *  reject a received payment pool that tries to feed our own addresses back to us. */
    fun isOwnSpendingAddress(address: String): Boolean = allSpendingAddresses().contains(address)

    /** Guards every fresh-index allocation (payment change AND Request Payment reservations) so
     *  two concurrent allocators can never hand out the same index — see [allocateFreshQuantumIndices]
     *  and [pickFreshQuantumChange]. */
    private val spendingIndexAllocationLock = Any()

    /** Quantum slots (public index) that sends still in flight picked for their change, per
     *  account: not revealed yet, but taken - see [pickFreshQuantumChange]. Guarded by
     *  [spendingIndexAllocationLock]. */
    private val pendingQuantumChange = HashMap<String, MutableSet<Int>>()

    /** [pendingQuantumChange]'s addresses (lowercased), by [handedOutKey], for [OwnChangeLedger]
     *  (iOS 63daa3ed `freshChangeAddressesInFlight`). Guarded by [spendingIndexAllocationLock]. */
    private val pendingQuantumChangeAddresses = HashMap<String, String>()

    /** The change slots sends hold right now (lowercased), for [OwnChangeLedger]. */
    val freshChangeAddressesInFlight: Set<String>
        get() = synchronized(spendingIndexAllocationLock) { pendingQuantumChangeAddresses.values.toSet() }

    init {
        OwnChangeLedger.setSource("hot") { freshChangeAddressesInFlight }
        // unknown-outcome coin marks are the signed-in account's, saved for a day (iOS 1c54aa68, audit 2026-12-10-6 MO5)
        com.kachat.app.services.tokens.UnknownOutcomeOutpoints.shared.install(
            com.kachat.app.services.tokens.UnknownOutcomeOutpoints.prefsStorage(
                context.getSharedPreferences("kachat_unknown_outcome_coins", Context.MODE_PRIVATE)
            )
        ) { if (_loggedOut.value) null else _activeAddress.value }
    }

    /** Slots given to a send's change or a payment request in this run. A slot only joins the
     *  chain once its send is accepted, and until the chain shows it, a probe still calls it
     *  unused: this is what keeps the Receive QR off it meanwhile (iOS 4f8e14bb). Guarded by
     *  [spendingIndexAllocationLock]. */
    private val quantumSlotsHandedOut = HashSet<String>()

    private fun handedOutKey(owner: String, index: Int): String = "$owner:$index"

    /** [owner]'s slots handed out this run ([quantumSlotsHandedOut]): Receive > Kaspa's shown one, a request's, a
     *  change pick. A send's change and a request skip them (iOS `verifiedFreshQuantumSlot(skippingHandedOut: true)`,
     *  4ae506da: the Kaspa QR on screen is never a send's change). Guarded by [spendingIndexAllocationLock]. */
    private fun handedOutQuantumIndices(owner: String): List<Int> = indicesHandedOut(quantumSlotsHandedOut, owner)

    /**
     * Picks the fresh quantum-safe (KIP-22) slot a send's change goes to (iOS
     * `nextFreshQuantumIndex`), WITHOUT revealing it: the send reveals it once the network takes
     * the transaction ([finishQuantumChangePick]), so a failed send burns no slot. iOS picks with
     * nothing held; here the pick is held as in flight until finished, so two sends at once (or a
     * Request Payment reservation meanwhile) never get the same slot. Null when the address can't
     * be derived - the caller then sends a legacy source's change back to it, as iOS does, and
     * stops a quantum source's send (iOS da2c8e2, IOS-104).
     *
     * Slot and address both come from [account], the one its probe ran on (iOS fb2323e
     * `verifiedFreshQuantumSlot`, IOS-109 / AND-056 follow-up): its bound, its in-flight picks,
     * its own quantum chain - whichever account is active now. Null, holding nothing, once
     * [account] has been removed. Callers go through [verifiedFreshQuantumChange]. Derives from
     * the seed, so call it off the main thread.
     */
    fun pickFreshQuantumChange(account: SpendingSweepAccount): QuantumChangePick? = synchronized(spendingIndexAllocationLock) {
        val revealedMax = sweepAccountRecord(account)?.let { maxQuantumIndex(it) }
        // past every slot handed out this run too: Receive > Kaspa's shown address is never a send's change (iOS
        // 4ae506da `skippingHandedOut: true`)
        val skipped = pendingQuantumChange[account.owner].orEmpty() + handedOutQuantumIndices(account.owner)
        val index = freshQuantumAllocation(revealedMax, skipped, 1, quantumReceiveFloor(account.owner))?.single()
            ?: return@synchronized null
        val address = deriveSpendingAddresses(listOf(index), account)[index] ?: return@synchronized null
        pendingQuantumChange.getOrPut(account.owner) { HashSet() }.add(index)
        pendingQuantumChangeAddresses[handedOutKey(account.owner, index)] = address.lowercase()
        quantumSlotsHandedOut.add(handedOutKey(account.owner, index))
        QuantumChangePick(account.owner, index, address)
    }

    /**
     * A send's fresh change slot, checked on chain and picked on ONE account (iOS fb2323e
     * `verifiedFreshQuantumSlot`, IOS-109 / AND-056 follow-up): [owner] (default: the active
     * account - the one the send's source was derived from) is taken now, probed
     * ([verifyFreshQuantumIndex]) and picked ([pickFreshQuantumChange]) there, so an account
     * switch while the probe is out never hands this send the other account's unprobed slot.
     * Null when no such account is saved, it was removed meanwhile, or the address can't be
     * derived.
     */
    suspend fun verifiedFreshQuantumChange(owner: String? = null, isUsed: suspend (String) -> Boolean?): QuantumChangePick? {
        val account = spendingSweepAccount(owner) ?: return null
        // The probe awaits, and meanwhile a payment request or another send's change may take the
        // slot it checked (iOS 5d9bb760 `verifiedFreshQuantumSlot`, audit 2026-12-01 L2): the
        // pick then lands past it, on a slot no probe looked at. That one is checked too, held as
        // in flight meanwhile so nothing else takes it, and the next is tried when it has history.
        repeat(MAX_USED_FRESH_QUANTUM_SKIPS) {
            val probed = verifyFreshQuantumIndex(account, isUsed)
            val pick = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { pickFreshQuantumChange(account) }
                ?: return null
            if (pick.index == probed) return pick
            val used = try {
                isUsed(pick.address)
            } catch (e: Throwable) {
                finishQuantumChangePick(pick, reveal = false)
                throw e
            }
            if (used != true) return pick
            finishQuantumChangePick(pick, reveal = false)
            if (!skipUsedQuantumSlot(account, pick.index)) return null
        }
        return null
    }

    /** A [pickFreshQuantumChange] pick: the account it was picked under, the slot's public index
     *  and its address. */
    data class QuantumChangePick(val walletAddress: String, val index: Int, val address: String)

    /**
     * Ends a [pickFreshQuantumChange] pick. [reveal] (the send went through - its change is on the
     * slot): the quantum bound rises to cover it, the slots it newly passes are kept hidden and it
     * is listed in Manage Addresses (iOS `revealSpendingAddress(at:)`). Without [reveal] the slot
     * is simply given back. A caller that also rotates the primary onto the slot (withdraw, KNS
     * transfer) does that after revealing it.
     *
     * The reveal goes to the pick's own account - the one the send started on - even if another
     * is active when the network answers, and nowhere once it has been removed (iOS ca09dd0,
     * IOS-109 / AND-056).
     */
    fun finishQuantumChangePick(pick: QuantumChangePick, reveal: Boolean) {
        synchronized(spendingIndexAllocationLock) {
            if (reveal) revealSpendingAddress(pick.walletAddress, pick.index)
            pendingQuantumChangeAddresses.remove(handedOutKey(pick.walletAddress, pick.index))
            pendingQuantumChange[pick.walletAddress]?.let { picks ->
                picks.remove(pick.index)
                if (picks.isEmpty()) pendingQuantumChange.remove(pick.walletAddress)
            }
        }
    }

    /**
     * Lists spending [index] on [owner]'s Manage Addresses (iOS `revealSpendingAddress(at:owner:)`,
     * ca09dd0): its own chain's bound raised to cover it, the slots that newly covers kept hidden
     * (so revealing a far-out row doesn't flood the list), and [index] itself un-hidden - written
     * to [owner]'s record and hidden set whichever account is active, so a send that ends after
     * an account switch lists its change on the account it started on (IOS-109 / AND-056). False,
     * writing nothing, once [owner] has been removed.
     *
     * [shown] false (iOS 09c9e601 `shown: false`): revealed, so it's watched, but hidden, for a
     * receive address waiting for its first payment - only when this call newly revealed it or it
     * was hidden already, never an address you can see (audit 2026-11-28 L1, M4).
     */
    fun revealSpendingAddress(owner: String, index: Int, shown: Boolean = true): Boolean = synchronized(spendingIndexAllocationLock) {
        val result = synchronized(accountsWriteLock) {
            val accounts = accountsForUpdate() ?: return@synchronized null
            val stored = accounts.find { it.address == owner }
            val before = getHiddenSpendingIndices(owner)
            val (record, revealed) = spendingReveal(stored, before, index) ?: return@synchronized null
            val newlyRevealed = stored != null && isNewlyRevealed(stored, index)
            if (record != stored) saveAccounts(accounts.map { if (it.address == owner) record else it })
            revealHidden(revealed, index, shown, newlyRevealed, wasHidden = index in before) to (revealed - before - index)
        } ?: return@synchronized false
        val (hidden, waits) = result.first
        setSpendingAddressesHidden(owner, hidden)
        if (waits) {
            noteWaitingReceive(owner, index)
            noteFreshHandedOut(owner, listOf(index))
        }
        // the slots it newly covered: one handed out elsewhere waits for its payment, the rest are hidden by K and come
        // back once paid (iOS 7d3fc478, audit 2026-12-08-4 L25, L26)
        hideCoveredSlots(owner, result.second)
        true
    }

    /**
     * Reveals and returns [count] brand-new QUANTUM-SAFE slots (KIP-22) in one atomic step — what
     * Request Payment's Fresh Address reserves (iOS `reserveFreshSpendingAddresses`: fresh
     * addresses handed out are exactly what the quantum chain is for - never revealed, never
     * funded, key hidden until they spend). Indices start strictly past the quantum chain's
     * all-time max and past every change slot a send still has in flight
     * ([pickFreshQuantumChange]), and the max is bumped to cover them BEFORE returning, so: (a)
     * they have never been revealed, funded, or offered before, and (b) no later change address or
     * reservation can ever land on the same index — both go through [spendingIndexAllocationLock].
     * Returns (public index, address) pairs; empty on failure. The legacy chain is never grown
     * from here.
     */
    fun allocateFreshQuantumIndices(count: Int, account: SpendingSweepAccount): List<Pair<Int, String>> = synchronized(spendingIndexAllocationLock) {
        // [account]'s own slots, bound and in-flight picks - the account its probe ran on, even
        // if another is active now; nothing is reserved or written once it has been removed (iOS
        // fb2323e, IOS-109 / AND-056 follow-up)
        val record = sweepAccountRecord(account) ?: return@synchronized emptyList()
        val revealedMax = maxQuantumIndex(record)
        // past any slot handed out this run (Receive > Kaspa's shown one: iOS 4ae506da `skippingHandedOut: true`)
        val inFlight = pendingQuantumChange[account.owner].orEmpty() + handedOutQuantumIndices(account.owner)
        // past any slot a send in flight picked for its change, too - kept hidden as the bound
        // passes it, as a reveal past it would; its send lists it if it goes through
        // past the retired quantum Receive pointer too (iOS 7d3fc478, audit 2026-12-08-3 L14)
        val indices = freshQuantumAllocation(revealedMax, inFlight, count, quantumReceiveFloor(account.owner)) ?: return@synchronized emptyList()
        val derived = try { account.derive(indices) } catch (e: Exception) { return@synchronized emptyList() }
        val result = indices.map { index -> index to (derived[index] ?: return@synchronized emptyList()) }
        indices.forEach { quantumSlotsHandedOut.add(handedOutKey(account.owner, it)) }
        cacheSpendingAddresses(account.owner, result.toMap())
        // Watched from now on, but off Manage Addresses until something is paid to it, like
        // Receive's fresh address (iOS 46bde0ad, owner 2026-12-01: only an address you added
        // yourself shows empty). A slot it passes over (a send's change still in flight) is
        // hidden the same way; that send shows it if its change lands there.
        raiseQuantumChainEndHidden(account.owner, indices.last() - QUANTUM_INDEX_BASE)
        result
    }

    /**
     * The address [allocateFreshQuantumIndices] hands out next - the quantum slot after the last
     * revealed one - DERIVED, not reserved: Request Payment shows it under Fresh Address before
     * anything is copied, shared or sent, so opening the screen and cancelling uses no address up
     * (iOS `spendingAddress(at: nextFreshQuantumIndex())`). Slot and address from [account], the
     * one its probe ran on (iOS fb2323e `verifiedFreshQuantumSlot()?.address`, IOS-109 / AND-056
     * follow-up). Null when it can't be derived or [account] has been removed. Derives from the
     * seed, so call it off the main thread.
     */
    fun nextFreshSpendingAddress(account: SpendingSweepAccount): String? {
        val index = synchronized(spendingIndexAllocationLock) {
            freshQuantumAllocation(sweepAccountRecord(account)?.let { maxQuantumIndex(it) }, pendingQuantumChange[account.owner].orEmpty(), 1, quantumReceiveFloor(account.owner))?.single()
        } ?: return null
        return deriveSpendingAddresses(listOf(index), account)[index]
    }

    /** The signing key of spending index [index], on whichever chain it lives. Signed out: no key,
     *  as [getPrivateKeyBytes] - a send still running after Log Out must not sign as the old
     *  account. */
    fun getSpendingPrivateKeyBytes(index: Int): ByteArray =
        if (isLoggedOut) {
            throw IllegalStateException("Signed out")
        } else if (isQuantumIndex(index)) {
            HDKeyDerivation.deriveChildKey(quantumChainKey(), ChildNumber(index - QUANTUM_INDEX_BASE, false)).privKeyBytes
        } else {
            deriveKey(activeMnemonicWords(), accountIndex = 1, addressIndex = index, passphrase = activePassphrase(), form = activePassphraseForm()).privKeyBytes
        }

    /** The spending address a "Pay in Kaspa" send should currently source funds from/top up. */
    fun currentSpendingAddress(): String {
        val index = getActiveAccount()?.spendingAddressIndex ?: throw IllegalStateException("No active account")
        return deriveSpendingAddress(index)
    }

    /** Sets an explicit index as the one "Pay in Kaspa" sources from — used by the wallet-import
     *  gap-limit scan, by manually activating an address from the Manage Addresses screen, and by
     *  a send's primary following its change. A quantum index extends its own chain; the legacy
     *  max must never see base-space values (iOS `setActiveSpendingAddress`).
     *
     *  [address] is the account whose primary moves - for a send, the one it started on, even if
     *  another is active by the time the network answers (iOS ca09dd0 `owner`, IOS-109 / AND-056).
     *  Another account's move changes nothing on screen: [primarySpendingIndexFlow] follows the
     *  active account only. False, writing nothing, once [address] has been removed. */
    fun setSpendingAddressIndex(address: String, index: Int): Boolean =
        updateAccounts { accounts -> withSpendingAddressIndex(accounts, address, index) }

    /** Derives one more spending-chain address for the Manage Addresses screen to show, without changing which one is currently active. Returns the new highest index. */
    fun generateNextSpendingAddress(address: String): Int {
        var newMax = 0
        updateAccounts { accounts ->
            accounts.map {
                if (it.address == address) {
                    newMax = legacyMaxSpendingIndex(it) + 1
                    it.copy(maxSpendingAddressIndex = newMax)
                } else it
            }
        }
        return newMax
    }

    /**
     * Raises [Account.maxSpendingAddressIndex] to at least [minIndex] without touching which
     * address is currently active — used after a "Discover Addresses" scan turns up on-chain
     * history past what the Manage Addresses screen currently shows (e.g. KAS sent directly to
     * an address before it was ever generated locally).
     */
    fun ensureMaxSpendingAddressIndexAtLeast(address: String, minIndex: Int) {
        updateAccounts { accounts ->
            accounts.map {
                // Legacy chain only: a quantum index here would make the legacy chain a million long.
                if (it.address == address && !isQuantumIndex(minIndex) && minIndex > it.maxSpendingAddressIndex) {
                    it.copy(maxSpendingAddressIndex = minIndex)
                } else it
            }
        }
    }

    // --- Chatting-address scanning + switching (import wizard) --------------------------------

    /**
     * Every wallet type's addresses for these words, before there's an account: each family over
     * the indices [indicesFor] gives it, families in [WalletSourceFamily] order and each family's
     * addresses in index order. One seed serves them all. Empty when the words aren't usable
     * (iOS da467165 `importCandidates`).
     */
    fun importCandidates(
        mnemonic: List<String>,
        passphrase: String,
        indicesFor: (WalletSourceFamily) -> IntRange,
    ): List<com.kachat.app.models.ImportAccountCandidate> {
        val seed = try {
            seedFor(mnemonic, passphrase, PassphraseForm.NFKD)
        } catch (e: Exception) {
            return emptyList()
        }
        return try {
            WalletSourceFamily.entries.flatMap { family ->
                val baseNode = identityBaseNode(seed, family)
                indicesFor(family).mapNotNull { index ->
                    val privateKey = identityPrivateKeyBytes(baseNode, index, family) ?: return@mapNotNull null
                    com.kachat.app.models.ImportAccountCandidate(family, index, addressFromPrivateKeyBytes(privateKey))
                }
            }
        } catch (e: Exception) {
            emptyList()
        } finally {
            seed.fill(0)
        }
    }

    /** Address #0 of every wallet type these words could be: the rows "See Every Wallet Type"
     *  offers. Needs no network (iOS da467165 `importAddressesAtZero`). */
    fun importAddressesAtZero(mnemonic: List<String>, passphrase: String): List<com.kachat.app.models.ImportAccountCandidate> =
        importCandidates(mnemonic, passphrase) { 0..0 }

    fun deriveChattingAddresses(indices: IntRange): List<Pair<Int, String>> {
        val account = getActiveAccount() ?: return emptyList()
        val family = WalletSourceFamily.fromRaw(account.sourceFamily)
        val baseNode = try {
            identityBaseNode(account.mnemonic.split(" "), account.passphrase ?: "", family, passphraseFormOf(account))
        } catch (e: Exception) {
            return emptyList()
        }
        return indices.mapNotNull { index ->
            if (index < 0) return@mapNotNull null
            val privateKey = identityPrivateKeyBytes(baseNode, index, family) ?: return@mapNotNull null
            index to addressFromPrivateKeyBytes(privateKey)
        }
    }

    /**
     * Switches the active account's identity to the chatting address at [index] on its own source
     * family's identity chain, and returns the new address.
     *
     * This is a CLEAN identity selection, not a migration: nothing is moved or deleted. The old
     * address's conversation history stays on-chain and in its own address-scoped storage (every
     * ChatRepository query is scoped by [activeAddressFlow]); switching simply parks it there. The
     * account entry is rewritten in place — same seed, same passphrase, same family, now living at
     * a different address — and the stale old entry is dropped so the saved-accounts list doesn't
     * keep a dead index-0 row forever (matches iOS's `setChattingAddress`). The spending-chain
     * indices carry over unchanged: the spending chain is pinned to m/44'/111111'/1' and is
     * therefore identical for both identities of this seed.
     *
     * Making the new address active goes through [setActiveAccount], the same account-switch
     * machinery every account switch uses, so [activeAddressFlow] re-emits and every scoped
     * consumer (chat repository, push registration, balance/spending refresh) re-scopes itself.
     */
    fun switchChattingAddress(index: Int): String {
        require(index >= 0) { "Invalid chatting address index" }
        val account = getActiveAccount() ?: throw IllegalStateException("No active account")
        if (index == account.chattingAddressIndex) return account.address
        val family = WalletSourceFamily.fromRaw(account.sourceFamily)
        val mnemonic = account.mnemonic.split(" ")
        val newAddress = deriveIdentityAddress(mnemonic, account.passphrase ?: "", family, index, passphraseFormOf(account))
        val switched = account.copy(address = newAddress, chattingAddressIndex = index)
        // Drop both the old entry and any pre-existing entry for the new address, then insert the
        // switched account at the top — the same "remove, re-insert at 0" shape importWallet uses.
        val saved = updateAccounts { accounts ->
            val kept = accounts.filter { it.address != account.address && it.address != newAddress }
            listOf(switched) + kept
        }
        // Never made active without its record: the stored list couldn't be read.
        if (!saved) throw IllegalStateException("The saved accounts couldn't be read, so the chatting address wasn't changed.")
        movePreviousChattingAddresses(from = account.address, to = newAddress)
        // Audit 2026-12-05 M2: where the old key is, for gifts it made ([chattingPrivateKey])
        sharedPrefs.edit().putInt(chattingIndexKey(account.address), account.chattingAddressIndex).apply()
        // the spending chain's state is kept under the chatting address: carried over (the caller then runs a Discover),
        // so a restore's addresses don't vanish from Wallet and handed-out slots aren't handed out again (iOS 1c54aa68
        // `carrySpendingState`, audit 2026-12-10-2 M3)
        carrySpendingState(from = account.address, to = newAddress)
        setActiveAccount(newAddress)
        return newAddress
    }

    /**
     * The Welcome Guide's Chatting Address pick moves the account to another address of the same words. The spending
     * chain is the words' own, but its state is kept under the chatting address, so it is carried over: names, hidden,
     * handed-out, waiting and auto-hidden slots, the Receive pointer, the retired quantum pointer and the derived
     * addresses. Copied, never moved or deleted: what the new address already has is kept, index sets are merged, the
     * Receive pointers take the larger (iOS 1c54aa68 `carrySpendingState`). The chain's bounds are the account record's
     * own here, and moved with it.
     */
    private fun carrySpendingState(from: String, to: String) {
        if (from == to) return
        val editor = sharedPrefs.edit()
        for (prefix in listOf("receive_waiting_", "receive_handed_out_", "spending_auto_hidden_")) {
            val old = runCatching { sharedPrefs.getStringSet(prefix + from, null) }.getOrNull() ?: continue
            val new = runCatching { sharedPrefs.getStringSet(prefix + to, null) }.getOrNull().orEmpty()
            editor.putStringSet(prefix + to, old + new)
        }
        for (prefix in listOf("receive_index_", "receive_retired_quantum_", "receive_quantum_index_")) {
            val old = runCatching { sharedPrefs.getInt(prefix + from, -1) }.getOrDefault(-1)
            val new = runCatching { sharedPrefs.getInt(prefix + to, -1) }.getOrDefault(-1)
            if (old >= 0 && (new < 0 || (prefix == "receive_retired_quantum_" && old > new))) editor.putInt(prefix + to, old)
        }
        if (runCatching { sharedPrefs.getBoolean(emptyUsedCleanupKey(from), false) }.getOrDefault(false)) {
            editor.putBoolean(emptyUsedCleanupKey(to), true)
        }
        editor.apply()
        runCatching {
            val hidden = getAllHiddenSpendingAddresses()
            val have = hidden.filter { it.walletAddress == to }.map { it.index }.toSet()
            val carried = hidden.filter { it.walletAddress == from && it.index !in have }.map { it.copy(walletAddress = to) }
            if (carried.isNotEmpty()) saveHiddenSpendingAddresses(hidden + carried)
        }
        runCatching {
            val labels = getAllSpendingAddressLabels()
            val have = labels.filter { it.walletAddress == to }.map { it.index }.toSet()
            val carried = labels.filter { it.walletAddress == from && it.index !in have }.map { it.copy(walletAddress = to) }
            if (carried.isNotEmpty()) saveSpendingAddressLabels(labels + carried)
        }
        runCatching {
            val cached = getAllCachedSpendingAddresses()
            val have = cached.filter { it.walletAddress == to }.map { it.index }.toSet()
            val carried = cached.filter { it.walletAddress == from && it.index !in have }.associate { it.index to it.address }
            cacheSpendingAddresses(to, carried)
        }
        noteSpendingListChanged()
    }

    // Previous chatting addresses (iOS 4f8e14bb)

    private fun previousChattingKey(address: String) = "previous_chatting_addresses_$address"

    private fun storedPreviousChattingAddresses(address: String): List<String>? {
        val json = sharedPrefs.getString(previousChattingKey(address), null) ?: return null
        return try {
            gson.fromJson<List<String>>(json, object : com.google.gson.reflect.TypeToken<List<String>>() {}.type)
        } catch (e: Exception) {
            null
        }
    }

    /** The chatting addresses this account used before its current one. Their messages, contacts
     *  and the rest stay on the phone, under those addresses, until the account is removed. One
     *  since added as an account of its own is left out: from then on that data is that account's. */
    private fun previousChattingAddresses(ofAccount: String): List<String> {
        val stored = com.kachat.app.util.KaspaNetwork.accountAddressVariants(ofAccount)
            .firstNotNullOfOrNull { storedPreviousChattingAddresses(it) }.orEmpty()
        val saved = getAccounts()
        return stored.filter { old ->
            !com.kachat.app.util.KaspaNetwork.isSameAccount(old, ofAccount) &&
                saved.none { com.kachat.app.util.KaspaNetwork.isSameAccount(it.address, old) }
        }
    }

    /** [ofAccount] on both networks, then each previous chatting address on both networks: where
     *  this account's local data is. Read it before the account is removed. */
    fun addressesHoldingLocalData(ofAccount: String): List<String> =
        (listOf(ofAccount) + previousChattingAddresses(ofAccount)).flatMap { com.kachat.app.util.KaspaNetwork.accountAddressVariants(it) }

    // Audit 2026-12-05 M2: Kaspa Gifts and invites made from an earlier chatting address stay listed and come back.

    private fun chattingIndexKey(address: String) =
        "chatting_address_index_" + com.kachat.app.util.KaspaNetwork.reencode(address, "kaspa").lowercase()

    /** [ofAccount]'s earlier chatting addresses, on the network this launch runs on. */
    fun previousChattingAddressesOnNetwork(ofAccount: String): List<String> =
        previousChattingAddresses(ofAccount).map { com.kachat.app.util.KaspaNetwork.reencode(it) }.distinctBy { it.lowercase() }

    /**
     * The private key of [address] when it's a chatting address of the signed-in [ofAccount]'s own words (any index of
     * its family's identity chain); null otherwise. The words take a moment: never on the main thread.
     */
    fun chattingPrivateKey(ofAccount: String, address: String): ByteArray? {
        if (isLoggedOut) return null
        val account = getActiveAccount() ?: return null
        if (!com.kachat.app.util.KaspaNetwork.isSameAccount(account.address, ofAccount)) return null
        if (com.kachat.app.util.KaspaNetwork.isSameAccount(address, account.address)) return runCatching { getPrivateKeyBytes() }.getOrNull()
        if (account.mnemonic.isBlank()) return null
        val target = runCatching { KaspaAddress.decode(address.trim()) }.getOrNull()
            ?.takeIf { (version, key) -> version.toInt() == 0 && key.size == 32 }?.second ?: return null
        val family = WalletSourceFamily.fromRaw(account.sourceFamily)
        val base = try {
            identityBaseNode(account.mnemonic.split(" "), account.passphrase ?: "", family, passphraseFormOf(account))
        } catch (e: Exception) {
            return null
        }
        val saved = sharedPrefs.getInt(chattingIndexKey(address), -1)
        val order = (if (saved >= 0) sequenceOf(saved) else emptySequence()) + (0 until CHATTING_KEY_SEARCH).asSequence()
        for (index in order) {
            val key = identityPrivateKeyBytes(base, index, family) ?: continue
            val xOnly = runCatching { com.kachat.app.util.Schnorr.publicKeyXOnly(key) }.getOrNull() ?: continue
            if (xOnly.contentEquals(target)) {
                if (index != saved) sharedPrefs.edit().putInt(chattingIndexKey(address), index).apply()
                return key
            }
        }
        return null
    }

    /** [from] is now behind [to]: its list moves over with it, under both networks' encodings.
     *  Coming back to an old address takes it off. */
    private fun movePreviousChattingAddresses(from: String, to: String) {
        val addresses = (previousChattingAddresses(from) + from)
            .filter { !com.kachat.app.util.KaspaNetwork.isSameAccount(it, to) }
        val editor = sharedPrefs.edit()
        for (variant in com.kachat.app.util.KaspaNetwork.accountAddressVariants(from)) editor.remove(previousChattingKey(variant))
        for (variant in com.kachat.app.util.KaspaNetwork.accountAddressVariants(to)) {
            if (addresses.isEmpty()) editor.remove(previousChattingKey(variant))
            else editor.putString(previousChattingKey(variant), gson.toJson(addresses))
        }
        editor.apply()
    }

    /** The alias I watch for incoming deterministic-alias messages from this contact. Throws
     *  when the active account changed between reading its address and its key (iOS dfaba68):
     *  an alias is never derived for one account from another's key. */
    fun myDeterministicAlias(contactAddress: String): String =
        myDeterministicAlias(contactAddress, getPrivateKeyBytes(), getAddress())

    /** [myDeterministicAlias] for [myAddress] with [privateKey] - refused (throws) unless the
     *  key is [myAddress]'s own ([com.kachat.app.util.AccountKey]). */
    fun myDeterministicAlias(contactAddress: String, privateKey: ByteArray, myAddress: String): String {
        check(com.kachat.app.util.AccountKey.belongsTo(privateKey, myAddress)) { "Not this account's key" }
        val theirPubKey = KaspaAddress.decode(contactAddress).second
        val myPubKey = KaspaAddress.decode(myAddress).second
        return com.kachat.app.util.KasiaCipher.deriveDeterministicAlias(privateKey, theirPubKey, contextXOnlyPubKey = myPubKey)
    }

    /** The alias I tag outgoing deterministic-alias messages to this contact with. */
    fun theirDeterministicAlias(contactAddress: String): String {
        val theirPubKey = KaspaAddress.decode(contactAddress).second
        return com.kachat.app.util.KasiaCipher.deriveDeterministicAlias(getPrivateKeyBytes(), theirPubKey, contextXOnlyPubKey = theirPubKey)
    }
}
