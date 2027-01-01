package com.kachat.app.services

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.google.gson.JsonElement
import com.kachat.app.MainActivity
import com.kachat.app.R
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.util.AppActiveGate
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaTransactionSigner
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.SavedJsonList
import com.kachat.app.util.StartupSafety
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Payments that went out and aren't in a block yet (iOS 47463893 `SlowSends`, owner 2026-12-17: the least fee is always
 * what a send starts with; one that doesn't go through fast says so, and its fee can be raised). A node swaps a waiting
 * payment for another that spends the same coins at a higher rate (`SubmitTransactionReplacement`,
 * [NodePoolManager.replaceTransaction]), so only one of the two can ever land: raising a fee never pays twice.
 *
 * Watched: payments from Send Kaspa, a chat, a gift (through [KaspaWalletEngine.sendKaspa]'s `slowSend`). Never vault
 * actions, websites' sends, Cold Storage, multisig, kUSDT or messages. Kept per account
 * (`kachat_slow_sends_v1_<account>`), at most [SlowSendRules.MAX_WATCHED]. The pure rules are [SlowSendRules].
 */
@Singleton
class SlowSends @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val nodePoolManager: NodePoolManager,
    private val settings: AppSettingsRepository,
    private val notificationHelper: NotificationHelper,
    private val notificationCenter: dagger.Lazy<GlobalNotificationCenterStore>,
    private val walletEngine: dagger.Lazy<KaspaWalletEngine>,
    private val chatPaymentSender: dagger.Lazy<ChatPaymentSender>,
    private val chatRepository: dagger.Lazy<com.kachat.app.repository.ChatRepository>,
    private val giftManager: dagger.Lazy<com.kachat.app.services.covenants.KaspaGiftManager>,
    /** A gift request's Gifted follows Raise the Fee, and waits again when its payment is dropped (iOS 953af3a1). */
    private val giftRequestManager: dagger.Lazy<com.kachat.app.services.covenants.GiftRequestManager>,
    private val swapService: dagger.Lazy<SwapService>,
    private val addressActivityNotifier: dagger.Lazy<AddressActivityNotifier>,
    private val addressBook: dagger.Lazy<AddressBookManager>,
    /** The network's wait curve (iOS `WaitingPeriodManager.networkRate(within:)`, `networkWait(atRate:)`). */
    private val waitingPeriodManager: dagger.Lazy<com.kachat.app.services.covenants.WaitingPeriodManager>,
    private val inheritanceManager: dagger.Lazy<com.kachat.app.services.covenants.InheritanceManager>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + StartupSafety.logOnlyHandler(TAG))
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Guards everything below. Never held over a suspension. */
    private val lock = Any()

    private val _waiting = MutableStateFlow<List<SlowSendPending>>(emptyList())
    /** The signed-in account's waiting payments, the newest last. */
    val waiting: StateFlow<List<SlowSendPending>> = _waiting.asStateFlow()

    /** Saved entries this build can't read, kept as they are ([SavedJsonList]). */
    private var unreadable: List<JsonElement> = emptyList()
    /** When each one was first found by no node, and how many looks in a row since: one bad read is never "dropped"
     *  (audit 2026-12-17-2 H1). */
    private val unknownSince = HashMap<String, Pair<Long, Int>>()
    private var account: String? = null
    private var loop: Job? = null
    /** The ones a screen is showing right now: no banner for those. */
    private val onScreen = HashSet<String>()
    /** Banners posted, and when ([post], iOS `InAppBanner.claim`). */
    private val posted = HashMap<String, Long>()

    init {
        instance = this
        // an Inheritance Vault's address whose date has passed, or a deleted vault's: never raised to (iOS `raise`,
        // `InheritanceManager.shared.refusal(item.recipient)`)
        recipientRefusal = { inheritanceManager.get().refusal(it)?.message }
        // Coins sends spent are kept with their account across a relaunch (iOS 47463893 `saveSpentOutpoints`).
        OutpointReservations.shared.install(
            OutpointReservations.prefsStorage(context.getSharedPreferences(OutpointReservations.PREFS, Context.MODE_PRIVATE))
        ) { currentAccount() }
        // On every app-active and sign-in: what was left waiting is watched again (iOS `startForegroundContactSweep` ->
        // `SlowSends.shared.run()`), and the account's held coins are back in every pick's way.
        scope.launch {
            combine(notificationHelper.appForegroundFlow, walletManager.signedInAddressFlow) { open, address -> address to open }
                .distinctUntilChanged()
                .collect { (address, open) ->
                    if (address == null) {
                        reset()
                        return@collect
                    }
                    OutpointReservations.shared.loadSaved(address, com.kachat.app.services.tokens.UnknownOutcomeOutpoints.shared.keys())
                    if (open) run()
                }
        }
    }

    private fun currentAccount(): String? =
        runCatching { if (walletManager.isLoggedOut) null else walletManager.getAddress() }.getOrNull()?.takeIf { it.isNotBlank() }

    // MARK: Saved

    /** The signed-in account's list in memory. Called with [lock] held. */
    private fun load() {
        val current = currentAccount()
        if (current.equals(account, ignoreCase = true) && (current == null) == (account == null)) return
        loop?.cancel()
        loop = null
        onScreen.clear()
        account = current
        unknownSince.clear()
        if (current == null) {
            _waiting.value = emptyList()
            unreadable = emptyList()
            return
        }
        val read = SavedJsonList.read(prefs.getString(key(current), null)) { decode(it) }
        _waiting.value = read.items
        unreadable = read.unreadable
    }

    /** Called with [lock] held. */
    private fun save() {
        val owner = account ?: return
        val list = _waiting.value
        if (list.isEmpty() && unreadable.isEmpty()) prefs.edit().remove(key(owner)).apply()
        else prefs.edit().putString(key(owner), SavedJsonList.keeping(encode(list), unreadable)).apply()
    }

    /** What a screen may read without loading. */
    fun peek(txId: String): SlowSendPending? = synchronized(lock) {
        if (!currentAccount().equals(account, ignoreCase = true)) return null
        _waiting.value.firstOrNull { txId.lowercase() in it.txIds }
    }

    /** Log Out, a switch, Delete Account: nothing of the last account's stays in memory. */
    fun reset() = synchronized(lock) {
        loop?.cancel()
        loop = null
        account = null
        _waiting.value = emptyList()
        unreadable = emptyList()
        unknownSince.clear()
        onScreen.clear()
    }

    /** Delete Account: [walletAddress]'s saved list and held coins (iOS `SlowSends.key`, `spentOutpointsKey`). */
    fun removeAllData(walletAddress: String) {
        synchronized(lock) {
            if (account.equals(walletAddress, ignoreCase = true)) {
                loop?.cancel()
                loop = null
                account = null
                _waiting.value = emptyList()
                unreadable = emptyList()
            }
            prefs.edit().remove(key(walletAddress)).apply()
        }
        context.getSharedPreferences(OutpointReservations.PREFS, Context.MODE_PRIVATE).edit()
            .remove(OutpointReservations.storageKey(walletAddress)).apply()
    }

    fun pending(txId: String): SlowSendPending? = synchronized(lock) {
        load()
        _waiting.value.firstOrNull { txId.lowercase() in it.txIds }
    }

    // MARK: Watching

    /**
     * Right after a send went out ([KaspaWalletEngine.sendKaspa]). [sources]: the spending index of each address it spends
     * from, none for the chatting one. Only a plain one whose every coin is known is watched.
     */
    fun watch(
        tx: RawTransaction, txId: String, spent: List<UtxoEntry>, sources: Map<String, Int>, owner: String, recipient: String,
        chat: SlowSendChat? = null, keepsAmount: Boolean = false,
    ) {
        synchronized(lock) {
            load()
            val id = txId.lowercase()
            if (!owner.equals(account, ignoreCase = true) || _waiting.value.any { id in it.txIds }) return
            val byOutpoint = HashMap<String, UtxoEntry>()
            spent.forEach { byOutpoint.putIfAbsent("${it.outpoint.transactionId.lowercase()}:${it.outpoint.index}", it) }
            val coins = tx.inputs.mapNotNull { input ->
                val coin = byOutpoint["${input.previousOutpoint.transactionId.lowercase()}:${input.previousOutpoint.index}"] ?: return@mapNotNull null
                val address = KaspaAddress.addressFromScriptPublicKey(coin.utxoEntry.scriptPublicKey.scriptPublicKey) ?: return@mapNotNull null
                SlowSendCoin(
                    txId = coin.outpoint.transactionId, index = coin.outpoint.index, sompi = coin.utxoEntry.amount, address = address,
                    spendingIndex = sources.entries.firstOrNull { it.key.equals(address, ignoreCase = true) }?.value,
                )
            }
            // a plain one, all of it known: anything else isn't rebuilt here
            if (!SlowSendRules.isWatchable(tx, coins.size) || tx.outputs.any { it.scriptPublicKey.version != 0 }) return
            val item = SlowSendPending(
                id = id, txIds = listOf(id), amounts = listOf(tx.outputs[0].amount), owner = owner, coins = coins,
                outputs = tx.outputs.map { SlowSendOut(it.amount, it.scriptPublicKey.scriptPublicKey.lowercase()) },
                payload = tx.payload.orEmpty(), recipient = recipient, least = SlowSendRules.leastFee(tx),
                startedAtMs = System.currentTimeMillis(), chat = chat, keepsAmount = keepsAmount,
            )
            _waiting.value = (_waiting.value + item).takeLast(SlowSendRules.MAX_WATCHED)
            save()
            start()
        }
    }

    /** What it pays can't change (a swap's deposit: the exchange was made for that amount). */
    fun keepAmount(txId: String): Unit = update(txId) { it.copy(keepsAmount = true) }

    /** Its id went to somebody else (a website): a replacement's they would never hear of. */
    fun forget(txId: String) = synchronized(lock) {
        load()
        _waiting.value = _waiting.value.filterNot { txId.lowercase() in it.txIds }
        save()
    }

    /** Coins something sent just spent, which may be what a waiting one leaves over. */
    fun noteSpent(outpoints: List<Outpoint>): Unit = synchronized(lock) {
        if (_waiting.value.isEmpty()) return
        val parents = outpoints.map { it.transactionId.lowercase() }.toSet()
        var changed = false
        _waiting.value = _waiting.value.map { item ->
            if (!item.isSpentOn && item.txIds.any { it in parents }) {
                changed = true
                item.copy(isSpentOn = true)
            } else item
        }
        if (changed) save()
    }

    /** Where it is, as far as a node can say. Waiting only when a node holds it. */
    suspend fun look(pending: SlowSendPending): SlowSendRules.Landing {
        val addresses = pending.outputs.mapNotNull { KaspaAddress.addressFromScriptPublicKey(it.script) }.distinct()
        suspend fun landed(): String? {
            val coins = try {
                nodePoolManager.getUtxosByAddressesFromNodes(addresses)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } ?: return null
            return coins.firstOrNull { it.utxoEntry.blockDaaScore > 0 && it.outpoint.transactionId.lowercase() in pending.txIds }
                ?.outpoint?.transactionId?.lowercase()
        }
        // a node holding it first: while it waits, no coin read (iOS 953af3a1, audit 2026-12-21 B3). A try a node still holds
        // a moment after another landed only delays the answer to the next look; a raise then is refused by the node, never
        // paid twice.
        for (txId in pending.txIds.asReversed()) {
            if (nodePoolManager.isWaitingInMempool(txId)) return SlowSendRules.Landing.Waiting
        }
        landed()?.let { return SlowSendRules.Landing.Landed(it) }
        // paid, and spent again already
        if (System.currentTimeMillis() - pending.startedAtMs > SlowSendRules.REST_LOOK_AFTER_MS) {
            for (txId in pending.txIds) if (nodePoolManager.isAcceptedByBuiltInRest(txId)) return SlowSendRules.Landing.Landed(txId)
        }
        return SlowSendRules.Landing.Unknown
    }

    /** Until it's in a block, [withinMs] at most: Waiting only when a node still has it waiting at the end. */
    suspend fun landing(txId: String, withinMs: Long = 10_000L): SlowSendRules.Landing {
        val found = pending(txId) ?: return SlowSendRules.Landing.Unknown
        synchronized(lock) { onScreen += found.id }
        val end = System.currentTimeMillis() + withinMs
        var last: SlowSendRules.Landing = SlowSendRules.Landing.Unknown
        while (System.currentTimeMillis() < end) {
            val now = pending(txId) ?: break
            last = look(now)
            if (last is SlowSendRules.Landing.Landed) {
                done(now.id, last.txId)
                return last
            }
            delay(700)
        }
        // nothing is shown about it: it's watched here
        if (last != SlowSendRules.Landing.Waiting) synchronized(lock) { onScreen -= found.id }
        return last
    }

    /** A screen about it is up: no banner over that. */
    fun hold(id: String) = synchronized(lock) { onScreen += id }

    /** The screen that showed it is gone: it's watched here again. They know it's waiting, so it's a quiet row in the bell. */
    fun leave(id: String) {
        val told = synchronized(lock) {
            if (!onScreen.remove(id)) return
            val item = _waiting.value.firstOrNull { it.id == id } ?: return
            if (item.isTold) return
            item
        }
        // a quiet row in the bell; a chat-only account has none, so it's told (iOS 5.7, audit 2026-12-31-2 L)
        scope.launch { tell(told.id, rings = ChatOnly.isOn) }
    }

    fun leaveAll() = synchronized(lock) { onScreen.toList() }.forEach(::leave)

    private suspend fun tell(id: String, rings: Boolean) {
        val item = synchronized(lock) {
            val found = _waiting.value.firstOrNull { it.id == id } ?: return
            _waiting.value = _waiting.value.map { if (it.id == id) it.copy(isTold = true) else it }
            save()
            found
        }
        val title = text(R.string.slow_send_still_waiting_title)
        val body = text(R.string.slow_send_tap_to_raise) + " " + summary(item)
        runCatching {
            notificationCenter.get().record(
                id = "slow-send-${item.id}", source = "wallet", title = title, body = body,
                timestampMs = System.currentTimeMillis(), targetId = BELL_TARGET + item.id,
            )
        }
        if (rings) post(tapped = "slow-${item.id}", title = title, body = body, sound = true, routes = true)
    }

    /** The try that landed and what it paid, by the payment's id, while K runs: Sent says that one's (iOS 38e3570e, audit
     *  2026-12-28). */
    private val landedNow = java.util.concurrent.ConcurrentHashMap<String, Pair<String, Long>>()
    fun landedTry(id: String): Pair<String, Long>? = landedNow[id]
    fun landedSompi(txId: String): Long? = landedNow.values.firstOrNull { it.first == txId }?.second

    private suspend fun done(id: String, landed: String) {
        val item = synchronized(lock) { _waiting.value.firstOrNull { it.id == id } } ?: return
        landedNow[id] = landed to item.amountOf(landed)
        // an earlier try got there before the last one reached every node: what the others left over never exists
        walletEngine.get().dropOfferedChange(item.txIds.filter { it != landed })
        if (item.shownId != landed) follow(item, from = item.shownId, to = landed)
        val showsBanner = synchronized(lock) {
            unknownSince.remove(id)
            _waiting.value = _waiting.value.filterNot { it.id == id }
            save()
            val shown = item.isTold && id !in onScreen
            onScreen -= id
            shown
        }
        runCatching { notificationCenter.get().remove("slow-send-$id") }
        if (showsBanner) post(tapped = "$id-through", title = text(R.string.slow_send_went_through), body = summary(item), sound = false, routes = false)
    }

    /** What names this payment by its id goes with the try that counts. */
    private suspend fun follow(item: SlowSendPending, from: String, to: String) {
        item.chat?.let { chat ->
            runCatching { chatPaymentSender.get().movePaymentRow(item.owner, from, to, chat, was = item.amountOf(from), sompi = item.amountOf(to)) }
                .onFailure { if (it is CancellationException) throw it }
        }
        runCatching { giftManager.get().sendReplaced(item.owner, from, to, item.amountOf(to)) }
        // a gift request's Gifted names the try that counts (iOS 953af3a1, audit 2026-12-21 L-Gifts)
        runCatching { giftRequestManager.get().sendReplaced(item.owner, from, to, item.amountOf(to)) }
        runCatching { swapService.get().sendReplaced(from, to) }
        runCatching { addressActivityNotifier.get().markOwnTransaction(to) }
    }

    suspend fun summary(item: SlowSendPending): String =
        text(R.string.slow_send_summary, "${KaspaUnit.plain(item.sompi)} ${KaspaUnit.symbol}", name(item.recipient))

    /** What K itself calls [address]: a gift's, or one of the account's own. */
    fun knownName(address: String): String? {
        if (runCatching { giftManager.get().given.value.any { it.address.equals(address, ignoreCase = true) } }.getOrDefault(false)) {
            return text(R.string.linksbb_kaspa_gift)
        }
        return runCatching { walletManager.ownAddressLabel(address) }.getOrNull()
    }

    /** [knownName], the chat's or the Address Book's name, else the address cut short. */
    suspend fun name(address: String): String = kotlinx.coroutines.withContext(Dispatchers.Default) { nameOff(address) }

    private suspend fun nameOff(address: String): String {
        knownName(address)?.let { return it }
        val contact = try {
            chatRepository.get().getContact(address)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        contact?.alias?.takeIf { it.isNotBlank() }?.let { return it }
        runCatching { addressBook.get().entry(address)?.customName }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        return "${address.take(12)}…${address.takeLast(6)}"
    }

    /** On opening K too: what was left waiting. */
    fun run() = synchronized(lock) {
        load()
        start()
    }

    /** Called with [lock] held. */
    private fun start() {
        if (loop?.isActive == true || _waiting.value.isEmpty()) return
        val owner = account
        loop = scope.launch {
            var round = 0
            while (isActive) {
                // quick at first, then with everything else that asks the network
                if (SlowSendRules.quickRound(round)) delay(5_000) else ForegroundBeat.sleepUntilNextBeat(4_000)
                round++
                AppActiveGate.awaitActive()
                if (!isActive || synchronized(lock) { !owner.equals(account, ignoreCase = true) }) return@launch
                lookAll()
                if (synchronized(lock) { _waiting.value.isEmpty() }) break
            }
            synchronized(lock) { if (loop === coroutineContext[Job]) loop = null }
        }
    }

    private suspend fun lookAll() {
        val items = synchronized(lock) { _waiting.value.filter { it.id !in onScreen } }
        for (item in items) {
            val owner = synchronized(lock) { account }
            val now = look(item)
            val kept = synchronized(lock) {
                if (owner == null || !owner.equals(account, ignoreCase = true)) return
                _waiting.value.firstOrNull { it.id == item.id }
            } ?: return
            val age = System.currentTimeMillis() - item.startedAtMs
            if (now is SlowSendRules.Landing.Landed) {
                done(item.id, now.txId)
                continue
            }
            if (now == SlowSendRules.Landing.Waiting) {
                // its coins stay out of every pick for as long as it waits
                OutpointReservations.shared.reserve(item.coins.map { Outpoint(it.txId, it.index) }, item.owner)
            }
            if (now == SlowSendRules.Landing.Unknown) {
                val drop = synchronized(lock) {
                    val seen = unknownSince[item.id] ?: (System.currentTimeMillis() to 0)
                    unknownSince[item.id] = seen.first to (seen.second + 1)
                    // longer than its coins stay held back, and over several looks: a node's bad answer, or one node evicting
                    // it, isn't "dropped"
                    SlowSendRules.isDropped(age, System.currentTimeMillis() - seen.first, seen.second + 1)
                }
                if (drop) {
                    dropped(item)
                    continue
                }
            } else {
                synchronized(lock) { unknownSince.remove(item.id) }
            }
            val tells = synchronized(lock) { SlowSendRules.tellsNow(now, kept.isTold, age, item.id in onScreen) }
            if (tells) tell(item.id, rings = true)
        }
    }

    /** No node holds it any more: they drop one that waited a day. Its coins still there, nothing was paid, and that's said. */
    private suspend fun dropped(item: SlowSendPending) {
        val owner = synchronized(lock) { account }
        val there = try {
            nodePoolManager.getUtxosByAddressesFromNodes(item.coins.map { it.address }.distinct())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return
        synchronized(lock) {
            if (owner == null || !owner.equals(account, ignoreCase = true)) return
            _waiting.value = _waiting.value.filterNot { it.id == item.id }
            save()
            unknownSince.remove(item.id)
        }
        runCatching { notificationCenter.get().remove("slow-send-${item.id}") }
        val unspent = there.map { "${it.outpoint.transactionId.lowercase()}:${it.outpoint.index}" }.toSet()
        if (!item.coins.all { "${it.txId.lowercase()}:${it.index}" in unspent }) return
        // sent again, it spends these same coins first, so both can't land: no longer held back, and marked to lead the next pick
        val outpoints = item.coins.map { Outpoint(it.txId, it.index) }
        OutpointReservations.shared.releaseSpent(outpoints, item.owner)
        com.kachat.app.services.tokens.UnknownOutcomeOutpoints.shared.mark(outpoints, item.owner)
        // its row in the chat goes, as a lost try's does: no try can land now, and a notice read back never files it again
        // (iOS 953af3a1, audit 2026-12-21 M7); never for a try the built-in REST API says was accepted: a node behind can't
        // make that permanent (audit 2026-12-21 review)
        var accepted = false
        for (txId in item.txIds) {
            if (nodePoolManager.isAcceptedByBuiltInRest(txId)) {
                accepted = true
                break
            }
        }
        val stillOwner = synchronized(lock) { owner.equals(account, ignoreCase = true) }
        if (item.chat != null && !accepted && stillOwner) {
            runCatching { chatPaymentSender.get().dropPaymentRows(item.owner, item.txIds) }
                .onFailure { if (it is CancellationException) throw it }
            // a gift it paid for a request: that request waits again
            runCatching { giftRequestManager.get().sendDropped(item.owner, item.txIds) }
        }
        val title = text(R.string.slow_send_didnt_go_through)
        val body = summary(item) + ". " + text(R.string.slow_send_dropped_body)
        runCatching {
            notificationCenter.get().record(
                id = "slow-send-dropped-${item.id}", source = "wallet", title = title, body = body,
                timestampMs = System.currentTimeMillis(), targetId = null,
            )
        }
        post(tapped = "${item.id}-dropped", title = title, body = body, sound = true, routes = true)
    }

    // MARK: Its fee

    /** Raise the Fee's numbers for [item]: null when no fee replaces it. */
    suspend fun quote(item: SlowSendPending): SlowSendQuote? {
        // the network's own curve, as Timed Vaults read it (iOS `quote`: `networkRate(within: 10)`, `networkWait(atRate:)`)
        val manager = waitingPeriodManager.get()
        val rate = manager.networkRate(10.0)
        val seconds = manager.networkWait(item.rate(item.outputs, item.fee))
        return SlowSendRules.quote(item, rate, seconds)
    }

    /** Why a raise didn't go (iOS `SlowSends.Failure`). */
    enum class Failure { LANDED, TOO_LOW, DEPENDED_ON, NOT_ENOUGH, AMOUNT_FIXED, GONE }

    class RaiseException(val failure: Failure, message: String) : IllegalStateException(message)

    private fun failure(kind: Failure) = RaiseException(kind, failureText(kind))

    fun failureText(kind: Failure): String = text(
        when (kind) {
            Failure.LANDED -> R.string.slow_send_landed
            Failure.TOO_LOW -> R.string.slow_send_too_low
            Failure.DEPENDED_ON -> R.string.slow_send_depended_on
            Failure.NOT_ENOUGH -> R.string.slow_send_not_enough
            Failure.AMOUNT_FIXED -> R.string.a20_amount_fixed
            Failure.GONE -> R.string.slow_send_gone
        }
    )

    /** The same payment, same coins, at [fee]. Returns its new id. */
    suspend fun raise(id: String, fee: Long): String = kotlinx.coroutines.withContext(Dispatchers.Default) { raiseOff(id, fee) }

    private suspend fun raiseOff(id: String, fee: Long): String {
        val before = pending(id) ?: throw failure(Failure.GONE)
        val owner = synchronized(lock) { account } ?: throw failure(Failure.GONE)
        if (!owner.equals(before.owner, ignoreCase = true)) throw failure(Failure.GONE)
        val first = look(before)
        if (first is SlowSendRules.Landing.Landed) {
            done(before.id, first.txId)
            throw failure(Failure.LANDED)
        }
        // as it is now, not before the look: something sent meanwhile may spend its change (`isSpentOn`). From here to the
        // replacement's submit nothing waits.
        if (synchronized(lock) { !owner.equals(account, ignoreCase = true) }) throw failure(Failure.GONE)
        val item = pending(id) ?: throw failure(Failure.GONE)
        // where it goes is checked again: an Inheritance Vault's day may have passed since (audit 2026-12-17-2)
        recipientRefusal?.invoke(item.recipient)?.let { throw IllegalStateException(it) }
        val outputs = item.outputsAt(fee) ?: throw failure(if (item.amountIsFixed) Failure.AMOUNT_FIXED else Failure.NOT_ENOUGH)
        if (!item.replaces(fee)) throw failure(Failure.TOO_LOW)
        val old = item.shownId
        // a message since then spends its change: that one would go with it
        if (item.isSpentOn) throw failure(Failure.DEPENDED_ON)
        val transaction = build(item, outputs)
        val txId = com.kachat.app.util.KaspaTransactionId.compute(transaction).lowercase()
        // kept before it goes: whichever of them lands is known
        update(item.id) { it.copy(txIds = it.txIds + txId, amounts = it.amounts + outputs[0].sompi, outputs = outputs, follows = old) }
        // its leftover reads as K's own on the push too, as the first try's did
        OwnChangeLedger.carry(context, item.txIds, txId)
        // nothing sent meanwhile may build on what the try it replaces left over (audit 2026-12-17-2 M3)
        val offered = walletEngine.get().withdrawOfferedChange(old)
        try {
            nodePoolManager.replaceTransaction(transaction)
        } catch (unknown: SendOutcomeUnknownException) {
            // nobody can say which try counts yet: the row stays where it is, and nothing is offered from either, until one
            // lands (`done`)
            Log.w(TAG, "${old.take(12)}: the raise's answer was lost (${txId.take(12)})")
            return txId
        } catch (e: Exception) {
            if (e is CancellationException && e !is kotlinx.coroutines.TimeoutCancellationException) throw e
            // its id stays known: a node that didn't answer may have taken it, and it spends the same coins, so it can only
            // be one of them
            update(item.id) { it.copy(outputs = item.outputs, follows = item.follows ?: old) }
            walletEngine.get().restoreOfferedChange(offered)
            val after = look(pending(id) ?: item)
            if (after is SlowSendRules.Landing.Landed) {
                done(item.id, after.txId)
                throw failure(Failure.LANDED)
            }
            val text = e.message.orEmpty().lowercase()
            if ("in the mempool" in text || "fee" in text) throw failure(Failure.TOO_LOW)
            throw e
        }
        if (synchronized(lock) { !owner.equals(account, ignoreCase = true) }) return txId
        Log.i(TAG, "${old.take(12)} replaced by ${txId.take(12)}")
        update(item.id) { it.copy(follows = null) }
        walletEngine.get().sendReplaced(txId, transaction, offered)
        pending(txId)?.let { follow(it, from = old, to = txId) }
        return txId
    }

    private fun update(txId: String, change: (SlowSendPending) -> SlowSendPending): Unit = synchronized(lock) {
        load()
        val id = txId.lowercase()
        if (_waiting.value.none { id in it.txIds || it.id == id }) return
        _waiting.value = _waiting.value.map { if (id in it.txIds || it.id == id) change(it) else it }
        save()
    }

    /** The same payment, its coins each signed as their own address: the chatting key for the Chatting Address, a
     *  spending address's own (with its redeem script when quantum-safe), refused when an index is now another address
     *  or another account's key would sign. */
    private fun build(item: SlowSendPending, outputs: List<SlowSendOut>): RawTransaction {
        data class Signer(val key: ByteArray, val redeem: ByteArray?)
        val signers = HashMap<String, Signer>()
        for (coin in item.coins) {
            val address = coin.address.lowercase()
            if (signers.containsKey(address)) continue
            val index = coin.spendingIndex
            if (index == null) {
                val key = runCatching { walletManager.getPrivateKeyBytes() }.getOrNull() ?: throw failure(Failure.GONE)
                if (!coin.address.equals(item.owner, ignoreCase = true) || !com.kachat.app.util.AccountKey.belongsTo(key, item.owner)) {
                    throw failure(Failure.GONE)
                }
                signers[address] = Signer(key, null)
                continue
            }
            val derived = runCatching { walletManager.deriveSpendingAddress(index) }.getOrNull()
            if (derived == null || !derived.equals(coin.address, ignoreCase = true)) throw failure(Failure.GONE)
            val key = runCatching { walletManager.getSpendingPrivateKeyBytes(index) }.getOrNull() ?: throw failure(Failure.GONE)
            val redeem = if (WalletManager.isQuantumIndex(index)) walletManager.quantumRedeemScript(index) ?: throw failure(Failure.GONE) else null
            signers[address] = Signer(key, redeem)
        }
        val utxos = item.coins.map { coin ->
            UtxoEntry(
                address = coin.address,
                outpoint = Outpoint(coin.txId, coin.index),
                utxoEntry = UtxoData(
                    amount = coin.sompi, scriptPublicKey = ScriptPublicKey(KaspaAddress.getScriptPublicKey(coin.address)),
                    blockDaaScore = 0, isCoinbase = false,
                ),
            )
        }
        val unsigned = RawTransaction(
            version = 0,
            inputs = item.coins.map { RawInput(previousOutpoint = Outpoint(it.txId, it.index), signatureScript = "", sequence = 0, sigOpCount = 1) },
            outputs = outputs.map { RawOutputWithVersion(it.sompi, ScriptPublicKeyWithVersion(it.script, 0)) },
            payload = item.payload.ifEmpty { null },
        )
        // each key signs its own coins: a sighash never reads another input's signature script
        val signedBy = signers.mapValues { (_, signer) -> KaspaTransactionSigner.signTransaction(unsigned, utxos, signer.key, signer.redeem) }
        return unsigned.copy(inputs = unsigned.inputs.mapIndexed { index, input ->
            val signed = signedBy.getValue(item.coins[index].address.lowercase())
            input.copy(signatureScript = signed.inputs[index].signatureScript)
        })
    }

    // MARK: Notifications

    private fun text(id: Int, vararg args: Any): String {
        val base = runCatching { com.kachat.app.util.AppText.context() }.getOrDefault(context)
        return if (args.isEmpty()) base.getString(id) else base.getString(id, *args)
    }

    /** The banner (thread `slow-sends`): with K open too, as iOS's in-app banner. [routes]: its tap opens the payment, or
     *  for one that didn't go through the bell. */
    private suspend fun post(tapped: String, title: String, body: String, sound: Boolean, routes: Boolean) {
        if (walletManager.isLoggedOut) return
        // as iOS's `InAppBanner.post`: only while K is in front, and once for each in a quarter of an hour
        if (!notificationHelper.appForegroundFlow.value) return
        val now = System.currentTimeMillis()
        val first = synchronized(posted) {
            posted.entries.removeAll { now - it.value >= 15 * 60_000L }
            posted.putIfAbsent(tapped.lowercase(), now) == null
        }
        if (!first) return
        if (!runCatching { settings.notificationsEnabled.first() }.getOrDefault(true)) return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (routes) putExtra(EXTRA_TAPPED, tapped)
        }
        val notificationId = "slow-sends:$tapped".hashCode()
        val pendingIntent = PendingIntent.getActivity(context, notificationId, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val soundEnabled = sound && runCatching { settings.notificationSoundEnabled.first() }.getOrDefault(true)
        val vibrationEnabled = sound && runCatching { settings.notificationVibrationEnabled.first() }.getOrDefault(true)
        val notification = NotificationCompat.Builder(context, NotificationHelper.channelFor(soundEnabled, vibrationEnabled))
            .setSmallIcon(R.drawable.ic_kachat_logo)
            .apply {
                // Settings > Notifications > Show in Notifications (iOS NotificationPrivacy.inApp)
                val shown = com.kachat.app.services.NotificationPrivacy.applied(context, title, body, isMessage = false)
                setContentTitle(shown.title)
                setContentText(shown.text)
                setStyle(NotificationCompat.BigTextStyle().bigText(shown.text))
            }
            .setGroup(THREAD)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSilent(!soundEnabled && !vibrationEnabled)
            .apply { if (!soundEnabled) setSound(null) }
            .build()
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (_: SecurityException) {
        }
    }

    companion object {
        private const val TAG = "SlowSends"
        private const val PREFS = "kachat_slow_sends"
        /** The banners' thread (iOS `slow-sends`). */
        const val THREAD = "slow-sends"
        /** On a banner's tap: "slow-<id>" opens its payment, "<id>-dropped" the bell (iOS `openTapped`). */
        const val EXTRA_TAPPED = "slow_send_tapped"
        /** A bell row's target that opens the payment (iOS `SlowSends.bellTarget`). */
        const val BELL_TARGET = "route:slow-send:"

        /** Where an account's waiting payments are saved (iOS `SlowSends.key`). */
        fun key(owner: String): String = "kachat_slow_sends_v1_${owner.lowercase()}"

        @Volatile private var instance: SlowSends? = null

        /** The app-wide watcher once Hilt has built it (KaChatApplication does, at startup). */
        val shared: SlowSends? get() = instance

        /** Coins a submit spends ([NodePoolManager.submitConfirmingKnown]): a waiting payment whose change they are can't
         *  have its fee raised any more. */
        fun noteSpentIfRunning(outpoints: List<Outpoint>) {
            if (outpoints.isNotEmpty()) instance?.noteSpent(outpoints)
        }

        /** Why a payment to [address] can't go now, null when it can: an Inheritance Vault whose day has passed (iOS
         *  `InheritanceManager.refusal`, audit 2026-12-17-2). Set by whoever knows. */
        @Volatile var recipientRefusal: ((String) -> String?)? = null

        // MARK: Saved form (org.json, so a minified build reads what it wrote)

        internal fun encode(list: List<SlowSendPending>): String = JSONArray().apply { list.forEach { put(encodeOne(it)) } }.toString()

        internal fun encodeOne(item: SlowSendPending): JSONObject = JSONObject().apply {
            put("id", item.id)
            put("txIds", JSONArray(item.txIds))
            put("amounts", JSONArray(item.amounts))
            put("owner", item.owner)
            put("coins", JSONArray().apply {
                item.coins.forEach { coin ->
                    put(JSONObject().apply {
                        put("txId", coin.txId); put("index", coin.index); put("sompi", coin.sompi); put("address", coin.address)
                        coin.spendingIndex?.let { put("spendingIndex", it) }
                    })
                }
            })
            put("outputs", JSONArray().apply { item.outputs.forEach { put(JSONObject().put("sompi", it.sompi).put("script", it.script)) } })
            put("payload", item.payload)
            put("recipient", item.recipient)
            put("least", item.least)
            put("startedAt", item.startedAtMs)
            item.chat?.let { chat ->
                put("chat", JSONObject().apply {
                    put("contact", chat.contact); put("memo", chat.memo); put("tells", chat.tells)
                    chat.tipPostId?.let { put("tipPostId", it) }
                })
            }
            put("isTold", item.isTold)
            put("isSpentOn", item.isSpentOn)
            item.follows?.let { put("follows", it) }
            put("keepsAmount", item.keepsAmount)
        }

        internal fun decode(element: JsonElement): SlowSendPending? {
            val o = JSONObject(element.toString())
            fun strings(key: String): List<String> = o.getJSONArray(key).let { a -> (0 until a.length()).map { a.getString(it) } }
            val coins = o.getJSONArray("coins").let { a ->
                (0 until a.length()).map { i ->
                    val c = a.getJSONObject(i)
                    SlowSendCoin(
                        txId = c.getString("txId"), index = c.getInt("index"), sompi = c.getLong("sompi"), address = c.getString("address"),
                        spendingIndex = if (c.has("spendingIndex")) c.getInt("spendingIndex") else null,
                    )
                }
            }
            val outputs = o.getJSONArray("outputs").let { a ->
                (0 until a.length()).map { i -> a.getJSONObject(i).let { SlowSendOut(it.getLong("sompi"), it.getString("script")) } }
            }
            val chat = o.optJSONObject("chat")?.let { c ->
                SlowSendChat(
                    contact = c.getString("contact"), memo = c.optString("memo"),
                    tipPostId = c.optString("tipPostId").takeIf { c.has("tipPostId") && it.isNotEmpty() }, tells = c.optBoolean("tells"),
                )
            }
            val txIds = strings("txIds")
            if (txIds.isEmpty() || coins.isEmpty() || outputs.isEmpty()) return null
            return SlowSendPending(
                id = o.getString("id"), txIds = txIds,
                amounts = o.optJSONArray("amounts")?.let { a -> (0 until a.length()).map { a.getLong(it) } }.orEmpty(),
                owner = o.getString("owner"), coins = coins, outputs = outputs, payload = o.optString("payload"),
                recipient = o.getString("recipient"), least = o.getLong("least"), startedAtMs = o.getLong("startedAt"), chat = chat,
                isTold = o.optBoolean("isTold"), isSpentOn = o.optBoolean("isSpentOn"),
                follows = o.optString("follows").takeIf { o.has("follows") && it.isNotEmpty() },
                keepsAmount = o.optBoolean("keepsAmount"),
            )
        }
    }
}
