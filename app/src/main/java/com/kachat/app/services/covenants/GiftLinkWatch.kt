package com.kachat.app.services.covenants

import android.content.Context
import android.util.Log
import com.kachat.app.R
import com.kachat.app.models.KachatNameLabel
import com.kachat.app.repository.ChatRepository
import com.kachat.app.services.AddressBookManager
import com.kachat.app.services.GlobalNotificationCenterStore
import com.kachat.app.services.NotificationHelper
import com.kachat.app.services.WalletManager
import com.kachat.app.services.invites.InviteManager
import com.kachat.app.services.kachatnames.KachatNamesRegistry
import com.kachat.app.services.kachatnames.KachatNamesService
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.StartupSafety
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Gift and invite links this account gave that wait to be opened (iOS d866f750 `GiftLinkWatch`). Their addresses go to the
 * push service as `gift_addresses`, which sends `gift_opened` when one is spent (owner, 2026-12-05: "for this alone we can
 * introduce the indexer to have notifications when closed"; kachat-indexer docs/GIFT_OPENED_PUSH.md), the indexer's only
 * part in gifts and invites. The push handler words that push from [kindOf] (address -> "gift" | "invite"), which keeps
 * links after they're over: the push comes after.
 *
 * Gifts and invites made from this account's earlier Chatting Addresses are in it too (audit 2026-12-05 M2): the managers
 * list them all, each under the address that made it.
 */
@Singleton
class GiftLinkWatch @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val gifts: dagger.Lazy<KaspaGiftManager>,
    private val invites: dagger.Lazy<InviteManager>,
    private val chatRepository: dagger.Lazy<ChatRepository>,
    private val addressBook: dagger.Lazy<AddressBookManager>,
    private val namesRegistry: dagger.Lazy<KachatNamesRegistry>,
    private val notificationCenter: dagger.Lazy<GlobalNotificationCenterStore>,
    private val notificationHelper: dagger.Lazy<NotificationHelper>,
    /** Whoever opened it, in the giver's Message & Gift Requests (iOS 0e2946a6). */
    private val giftRequestChat: dagger.Lazy<GiftRequestChat>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + StartupSafety.logOnlyHandler(TAG))
    private val lock = Any()

    /** Waiting links by address: "gift" or "invite". */
    fun waiting(): Map<String, String> =
        GiftLinkWatchRules.waiting(gifts = gifts.get().waitingAddresses, invites = invites.get().waitingAddresses)

    /** The waiting links newest first, gifts and invites together (iOS b4ca4a7b `waitingNewestFirst`). */
    fun waitingNewestFirst(): List<String> =
        GiftLinkWatchRules.newestFirst(gifts = gifts.get().waitingAddresses, invites = invites.get().waitingAddresses)

    /** The registration's `gift_addresses` (iOS `collectGiftAddresses`): the newest 100 (audit 2026-12-05-2 L10). */
    fun pushAddresses(): List<String> = waitingNewestFirst().take(GiftLinkWatchRules.MAX_PUSHED)

    /** After gifts or invites change: the push handler's list, then the push registration, only when what it watches
     *  changed (audit 2026-12-05-2 L10: [pushed] is a StateFlow, which drops an equal value). */
    fun changed() {
        scope.launch { changedNow() }
    }

    private fun changedNow() {
        val now = waiting()
        // the shared invite pot, for the push handler: an invite paid back to it was cancelled or went back, never opened
        // (audit 2026-12-05-2 M1)
        val pot = runCatching { invites.get().potAddress }.getOrNull()?.lowercase()
        // each account's own lists, so Delete Account takes only its own (audit 2026-12-07 L12)
        val owner = signedIn()?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        // links made under an earlier chatting address are still this account's: their lists move to the one in use, so
        // the push handler, which asks by it, keeps wording their pushes (iOS 7d3fc478 `moveOwners`, audits 2026-12-07-3
        // L12, 2026-12-07-4 L22: nothing re-stamped them)
        val earlier = owner?.let { me ->
            runCatching { walletManager.previousChattingAddressesOnNetwork(me) }.getOrDefault(emptyList())
                .map { it.trim().lowercase() }.filter { it.isNotEmpty() && it != me }.distinct()
        }.orEmpty()
        synchronized(lock) {
            if (readInvitePot(context) != pot) writeInvitePot(context, pot)
            if (owner != null) {
                val moved = earlier.map { it to readKnown(context, it) }.filter { it.second.isNotEmpty() }
                val movedEnds = earlier.map { it to readExpiries(context, it) }.filter { it.second.isNotEmpty() }
                val before = readKnown(context, owner)
                val known = GiftLinkWatchRules.known(moved.fold(emptyMap<String, String>()) { all, (_, links) -> all + links } + before, now)
                if (known != before) writeKnown(context, owner, known)
                for ((old, _) in moved) writeKnown(context, old, emptyMap())
                // when each gift ends, for the push handler: one back on the giver's address before then was taken back by
                // hand, never "Nobody opened your gift link" (iOS 1e8a5e22 `expiriesKey`, audit 2026-12-06 M11)
                val ownEnds = readExpiries(context, owner)
                val endsBefore = movedEnds.fold(emptyMap<String, Long>()) { all, (_, ends) -> all + ends } + ownEnds
                // and when each invite goes back to the pot (iOS 03fbc59c): canceled before then, nobody opened it after
                val ends = GiftLinkWatchRules.expiries(
                    endsBefore, gifts.get().given.value.map { it.address to it.expiresAt } + invites.get().linkEnds.toList(), known.keys,
                )
                // compared with the list in use's own: what moved in is written even when nothing else changed
                if (ends != ownEnds) writeExpiries(context, owner, ends)
                for ((old, _) in movedEnds) writeExpiries(context, old, emptyMap())
            }
        }
        pushed.value = pushAddresses()
    }

    /** The reads [followOpened] started, while they go on. Under [lock]. */
    private var follow: Job? = null

    /**
     * A `gift_opened` push came, or was tapped (iOS 68c27b0d `followOpened`): the gifts and invites are read now and again
     * over the next few minutes ([GiftLinkWatchRules.FOLLOW_WAITS_S]). The push leaves as soon as the spend is seen, before
     * the Kaspa REST API's history has it, so one read right then found no spend, filed nothing and never looked again until
     * K's next opening: the opener never reached Message & Gift Requests (owner, 2026-12-07). [restart] false leaves reads
     * already going alone (a gift or invite seen gone with no spend in the history yet).
     */
    fun followOpened(restart: Boolean = true) {
        synchronized(lock) {
            // A running follow is never cancelled: it may be mid-way through a take-back or a note. A restart starts its
            // schedule over instead (iOS 7d3fc478 `followGeneration`, audit 2026-12-07-2 L3).
            val account = signedIn()?.lowercase()
            // another account's ends by itself at its next step; this one's starts
            if (follow?.isActive == true && followAccount == account) {
                if (restart) {
                    followGeneration++
                    // its wait ends now, so the restart reads at once, not after up to 300 s (iOS 7d3fc478, audit
                    // 2026-12-07-3 M2)
                    followWake.trySend(Unit)
                }
                return
            }
            followAccount = account
            follow = scope.launch {
                val waits = GiftLinkWatchRules.FOLLOW_WAITS_S
                var step = 0
                var generation = synchronized(lock) { followGeneration }
                while (step < waits.size) {
                    // a wait a push or a sign-out wakes ([followWake]); none when a push came during the last reads (iOS
                    // 7d3fc478 `napFollow`, audits 2026-12-07-3 M2, 2026-12-07-4 L1)
                    if (waits[step] > 0 && synchronized(lock) { followGeneration } == generation) {
                        kotlinx.coroutines.withTimeoutOrNull(waits[step] * 1_000L) { followWake.receive() }
                    }
                    // signed out or switched: this account's follow is over
                    if (signedIn()?.lowercase() != account) return@launch
                    val now = synchronized(lock) { followGeneration }
                    val restarted = now != generation
                    generation = now
                    try {
                        gifts.get().run()
                        invites.get().run()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.w(TAG, "Looking at gifts after their push: ${e.message}")
                    }
                    step = GiftLinkWatchRules.nextFollowStep(step, restarted, waits.size, synchronized(lock) { followGeneration } != generation)
                }
            }
        }
    }

    /** Bumped to start a running follow's schedule over ([followOpened]). Under [lock]. */
    private var followGeneration = 0

    /** The account [follow] reads for, lowercased. Under [lock]. */
    private var followAccount: String? = null

    private fun signedIn(): String? = if (walletManager.loggedOutFlow.value) null else walletManager.activeAddressFlow.value

    /** What K calls whoever opened it: your name for them, else a username confirmed on chain to be theirs, else null. */
    suspend fun name(of: String?): String? {
        val address = of?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        savedName(address)?.let { return it }
        return verifiedUsername(address)?.let { KachatNameLabel.display(it) }
    }

    /**
     * Who gave a gift, on its link screen (iOS 68c27b0d `KaspaGiftLinkView.giverName`, owner 2026-12-07: never just
     * "Someone"): your own name for them, else "@name" once the registry confirms the giver's address holds it.
     */
    suspend fun giverName(address: String): String? {
        val giver = address.trim().lowercase().takeIf { it.isNotEmpty() } ?: return null
        savedName(giver)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return verifiedUsername(giver)?.let { "@" + KachatNameLabel.display(it) }
    }

    /** Your name for [address] (lowercased): the chat's, else the Address Book's. */
    private suspend fun savedName(address: String): String? {
        val contact = try {
            chatRepository.get().getContact(address)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        contact?.alias?.takeIf { it.isNotBlank() }?.let { return it }
        return addressBook.get().entry(address)?.customName?.takeIf { it.isNotBlank() }
    }

    /** The username the registry confirms [address] holds, bare; null with the names off. */
    private suspend fun verifiedUsername(address: String): String? {
        if (!KachatNamesService.isEnabled) return null
        return try {
            namesRegistry.get().verifiedUsername(address)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Someone opened a gift or an invite this account gave: a row in the bell, and a banner while K is open when it's news
     * (under 3 minutes old) and its push didn't already show it. [kind]: [GIFT] or [INVITE]; [sompi] only for a gift.
     */
    fun announceOpened(kind: String, txId: String, opener: String?, sompi: Long?, atMs: Long, owner: String? = null) {
        // a gift or invite this phone took back is never "opened" (iOS 7aea37ee, found testing 2026-12-10): [announceReturned] says so
        if (wasTakenBackHere(context, txId)) return
        // a spend not yet in a block reads 0 from the REST API: now, never Dec 31, 1969 (iOS 68c27b0d, owner 2026-12-07)
        val at = GiftRequestChat.datedOrNow(atMs)
        scope.launch { announceNow(kind, txId, opener, sompi, at, owner) }
    }

    private suspend fun announceNow(kind: String, txId: String, opener: String?, sompi: Long?, atMs: Long, owner: String?) {
        // the account whose manager read it: a switch in between announces nothing on the next one (iOS b4ca4a7b)
        val account = owner ?: signedIn() ?: return
        if (!signedIn().equals(account, ignoreCase = true)) return
        val who = name(opener)
        if (!signedIn().equals(account, ignoreCase = true)) return
        val amount = sompi?.let { "${KaspaUnit.plain(it)} ${KaspaUnit.symbol}" }
        val title: String
        val body: String
        if (kind == INVITE) {
            title = covenantText(R.string.inv7e_your_invite_was_opened, "Your invite was opened")
            body = who?.let { covenantText(R.string.giftd8_joined_k_with_your_invite, "$it joined K with your invite.", it) }
                ?: covenantText(R.string.inv7e_someone_new_is_on_k, "Someone new is on K because of you.")
        } else {
            title = covenantText(R.string.giftd8_your_gift_was_opened, "Your gift was opened")
            // no ": " with nothing after it without an amount (audit 2026-12-05-2 L13)
            body = when {
                who != null && amount != null -> covenantText(R.string.giftd8_opened_your_gift, "$who opened your gift: $amount", who, amount)
                amount != null -> covenantText(R.string.giftd8_someone_opened_your_gift, "Someone opened your gift: $amount", amount)
                who != null -> covenantText(R.string.ntfb4_opened_your_gift_no_amount, "$who opened your gift.", who)
                else -> covenantText(R.string.ntfb4_someone_opened_your_gift_no_amount, "Someone opened your gift.")
            }
        }
        // whoever opened it, in Message & Gift Requests with what they opened (iOS 0e2946a6, owner 2026-12-07): a reply or
        // Accept moves them to Chats
        val openerAddress = opener?.lowercase()
        // only for an opening of the last week: a restore reads every gift ever opened, and dozens of old chats appearing
        // at once is noise, not news (iOS 7d3fc478, audit 2026-12-07-2 M2)
        if (openerAddress != null && com.kachat.app.util.KaspaAddress.isValidOnNetwork(openerAddress) &&
            GiftLinkWatchRules.notesOpener(atMs, System.currentTimeMillis())
        ) {
            val text = when {
                kind == INVITE -> covenantText(R.string.gn0e_joined_with_invite, "Joined K with your invite.")
                amount != null -> covenantText(R.string.gn0e_opened_your_gift, "Opened your gift: $amount", amount)
                else -> covenantText(R.string.gn0e_opened_your_gift_bare, "Opened your gift.")
            }
            if (signedIn().equals(account, ignoreCase = true)) {
                giftRequestChat.get().postNote(
                    id = txId, address = openerAddress, text = text,
                    icon = if (kind == INVITE) GiftRequestChat.NOTE_INVITE else GiftRequestChat.NOTE_GIFT,
                    atMs = atMs, accepted = false,
                )
            }
        }
        // a blocked address rings nothing and isn't in the bell (iOS 7d3fc478, audit 2026-12-08-3 L26)
        if (openerAddress != null && runCatching { chatRepository.get().isChatBlocked(openerAddress) }.getOrDefault(false)) return
        val now = System.currentTimeMillis()
        if (now - atMs < 86_400_000L) {
            // its tap opens the opener's chat, else Kaspa Gifts (iOS 46d49917; audit 2026-12-05-2 L8)
            notificationCenter.get().record(
                id = GiftLinkWatchRules.bellId(kind, txId), source = "wallet", title = title, body = body, timestampMs = atMs,
                targetId = BELL_TARGET,
            )
        }
        if (GiftLinkWatchRules.isNews(atMs, now)) {
            notificationHelper.get().showGiftOpened(
                title, body, txId, fromPush = false, opener = openerAddress,
                // an invite's falls back to Chats' Invites (iOS 7d3fc478, audit 2026-12-07-4 L4)
                event = if (kind == INVITE) GiftOpenedChatRoute.EVENT_INVITE_OPENED else null,
            )
        }
    }

    /**
     * One this account gave came home, nobody having opened it in time (iOS e15d1503, owner 2026-12-05): "Your gift has
     * returned" in the bell, and a banner while K is open when it's news and its push (`gift_opened`) didn't already say
     * so. One taken back [byHand] says "Your gift was returned", never opened (iOS 5f571d4d, owner 2026-12-25). One bell
     * row per gift ([address]); one banner per transaction ([txId]).
     */
    fun announceReturned(address: String, txId: String?, sompi: Long, atMs: Long, owner: String, byHand: Boolean) {
        scope.launch {
            if (!signedIn().equals(owner, ignoreCase = true)) return@launch
            val amount = "${KaspaUnit.plain(sompi)} ${KaspaUnit.symbol}"
            val title = if (byHand) covenantText(R.string.s561_gift_was_returned, "Your gift was returned")
            else covenantText(R.string.e15d_gift_returned_title, "Your gift has returned")
            val body = if (byHand) covenantText(R.string.s561_is_yours_again, "$amount is yours again.", amount)
            else covenantText(R.string.covcorebb_nobody_opened_your_gift, "Nobody opened your gift link, so $amount is yours again.", amount)
            val now = System.currentTimeMillis()
            if (now - atMs < 86_400_000L) {
                notificationCenter.get().record(
                    id = "gift-back-$address", source = "wallet", title = title, body = body, timestampMs = atMs,
                    targetId = BELL_TARGET,
                )
            }
            if (GiftLinkWatchRules.isNews(atMs, now)) {
                // its tap goes to Kaspa Gifts at once (iOS 7d3fc478 `returnedTxIds`, audit 2026-12-07-3 M1)
                notificationHelper.get().showGiftOpened(
                    title, body, txId?.takeIf { it.isNotBlank() } ?: "gift-back:$address", fromPush = false,
                    event = GiftOpenedChatRoute.EVENT_RETURNED,
                )
            }
        }
    }

    companion object {
        private const val TAG = "GiftLinkWatch"
        const val GIFT = "gift"
        const val INVITE = "invite"

        /** Ends the follow's current wait: a push came, or the account left (iOS 7d3fc478 `wakeFollow`, audits 2026-12-07-3
         *  M2, 2026-12-07-4 L1). Conflated: one waiting wake is enough. */
        private val followWake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

        /** Log Out, a switch, Delete Account: the follow belonged to the account leaving. Woken, it finds the account gone and
         *  ends; a read already running is never cancelled (it may be mid-way through a take-back; iOS 7d3fc478
         *  `stopFollowing`, audit 2026-12-07-4 L1). */
        fun stopFollowing() {
            followWake.trySend(Unit)
        }

        /** What goes to the push service as it changes: the registration follows ([com.kachat.app.services.PushRegistrationManager]). */
        val pushed = MutableStateFlow<List<String>>(emptyList())

        private const val PREFS = "kachat_gift_links"
        private const val KEY = "shared_gift_links_v1"
        /** The shared invite pot's address, for the push handler (iOS b4ca4a7b `invitePotKey`, audit 2026-12-05-2 M1). */
        private const val INVITE_POT_KEY = "shared_invite_pot_v1"
        /** When each gift ends (address -> epoch ms), for the push handler (iOS 1e8a5e22 `expiriesKey`, audit 2026-12-06 M11),
         *  and when each invite goes back to the pot (iOS 03fbc59c). */
        private const val EXPIRIES_KEY = "shared_gift_expiries_v1"
        /** Gifts this phone took back by hand: their spends' txids, newest last (iOS 1e8a5e22 `takenBackKey`). */
        private const val TAKEN_BACK_KEY = "shared_gift_taken_back_v1"

        /** A bell row's target that opens Kaspa Gifts (iOS b4ca4a7b `GiftLinkWatch.bellTarget`, audit 2026-12-05-2 L8). */
        const val BELL_TARGET = GiftsRoute.BELL_TARGET

        /** "gift" or "invite" for a link address this phone gave, waiting or over; null for one it doesn't know. */
        fun kindOf(context: Context, address: String?): String? =
            address?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { readKnown(context, null)[it] }

        /** The same for a link [owner] gave (or one in the shared list from before audit 2026-12-07 L12, whose account isn't
         *  known): the push handler announces only those (iOS bf7867f7, audit 2026-12-07 L13). */
        fun kindOf(context: Context, address: String?, owner: String): String? {
            val link = address?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
            readKnown(context, owner.trim().lowercase())[link]?.let { return it }
            return runCatching {
                val json = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
                json?.let { org.json.JSONObject(it).optString(link).takeIf { kind -> kind.isNotEmpty() } }
            }.getOrNull()
        }

        /**
         * Delete Account: the push handler's list goes with it (iOS b4ca4a7b `forget`, audit 2026-12-05-2 L11), and the
         * gifts' ends (iOS 1e8a5e22): [owner]'s only, as each account keeps its own (audit 2026-12-07 L12). The lists from
         * before that, whose account isn't known, and the registration's list go only with [everyone] (no account left) or
         * [wasActive] (the registration's). The take-backs stay, every account's (iOS 65001a63: only transaction ids, the
         * newest 100 each; gone, a gift taken back by hand could ring "Nobody opened your gift").
         */
        fun forget(context: Context, owner: String, everyone: Boolean, wasActive: Boolean) {
            if (everyone || wasActive) pushed.value = emptyList()
            runCatching {
                val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                synchronized(ledgerLock) {
                    val gone = GiftLinkWatchRules.keysToForget(prefs.all.keys, FORGOTTEN_KEYS, owner, everyone)
                    if (gone.isNotEmpty()) prefs.edit().apply { gone.forEach { remove(it) } }.commit()
                }
            }
        }

        /**
         * Before its spend goes out: a gift [owner] took back by hand on this phone (iOS 1e8a5e22 `noteTakenBack`, audit
         * 2026-12-06 M11), or an invite it sent back. Its push (`gift_opened`) says it was returned or canceled, never opened
         * and never "Nobody opened your gift link" (iOS 5f571d4d, 03fbc59c). Written at once (`commit`): the push can come
         * before anything else would save it.
         */
        fun noteTakenBack(context: Context, owner: String, txId: String) {
            runCatching {
                val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val key = GiftLinkWatchRules.ownerKey(TAKEN_BACK_KEY, owner)
                synchronized(ledgerLock) {
                    val before = prefs.getString(key, null)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
                    val after = GiftLinkWatchRules.takenBackAdding(before, txId)
                    if (after != before) prefs.edit().putString(key, after.joinToString(",")).commit()
                }
            }
        }

        /** What a `gift_opened` push for the link [address] ([kind]) is about ([GiftLinkWatchRules.pushNews]), from every
         *  account's lists on this phone: [txId] its spend, [paid] its outputs, [own] this account's addresses. */
        internal fun pushNews(
            context: Context, kind: String, address: String, txId: String?, paid: List<Pair<String, Long>>, own: Set<String>,
            nowMs: Long = System.currentTimeMillis(),
        ): GiftPushNews = GiftLinkWatchRules.pushNews(
            isInvite = kind == INVITE, ledger = readTakenBack(context), txId = txId, paid = paid, pot = readInvitePot(context), own = own,
            endsAt = readAllExpiries(context)[address.trim().lowercase()], nowMs = nowMs,
        )

        /** The push handler ran out of time: whether the push is of a link that came back (this phone sent it back, or it paid
         *  the invite pot), whose own words from the server ("Your gift was opened.") would be wrong. */
        fun sentBackOrToPot(context: Context, txId: String?, paid: List<Pair<String, Long>>): Boolean =
            GiftLinkWatchRules.sentBackOrToPot(readTakenBack(context), txId, paid, readInvitePot(context))

        /** Whether this phone took a gift back with that spend ([noteTakenBack]): never "opened" (iOS 7aea37ee
         *  `wasTakenBackHere`, found testing 2026-12-10). Every account's take-backs. */
        fun wasTakenBackHere(context: Context, txId: String?): Boolean {
            val id = txId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
            return id in readTakenBack(context)
        }

        /** Every account's take-backs (the lists outlive Delete Account, iOS 65001a63). */
        private fun readTakenBack(context: Context): List<String> {
            val prefs = runCatching { context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }.getOrNull()
                ?: return emptyList()
            return runCatching {
                prefs.all.filter { (key, value) -> GiftLinkWatchRules.isKeyOf(TAKEN_BACK_KEY, key) && value is String }
                    .flatMap { (_, value) -> (value as String).split(',').filter { it.isNotEmpty() } }
            }.getOrDefault(emptyList())
        }

        private val ledgerLock = Any()

        /** The lists Delete Account removes ([forget]): the links and their ends, never the take-backs (iOS 65001a63). */
        internal val FORGOTTEN_KEYS = listOf(KEY, EXPIRIES_KEY)

        /** The take-backs' list, which outlives Delete Account (iOS 65001a63). */
        internal const val TAKEN_BACK_LIST = TAKEN_BACK_KEY

        /** The JSON objects under [base], every account's (and the shared one from before), or [owner]'s alone. */
        private fun readObjects(context: Context, base: String, owner: String?): List<org.json.JSONObject> = runCatching {
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val texts = if (owner != null) {
                listOfNotNull(prefs.getString(GiftLinkWatchRules.ownerKey(base, owner), null))
            } else {
                prefs.all.filter { (key, value) -> GiftLinkWatchRules.isKeyOf(base, key) && value is String }.values.map { it as String }
            }
            texts.mapNotNull { runCatching { org.json.JSONObject(it) }.getOrNull() }
        }.getOrDefault(emptyList())

        private fun readExpiries(context: Context, owner: String): Map<String, Long> =
            buildMap<String, Long> { for (obj in readObjects(context, EXPIRIES_KEY, owner)) for (key in obj.keys()) put(key, obj.optLong(key)) }

        private fun readAllExpiries(context: Context): Map<String, Long> =
            buildMap<String, Long> { for (obj in readObjects(context, EXPIRIES_KEY, null)) for (key in obj.keys()) put(key, obj.optLong(key)) }

        private fun writeExpiries(context: Context, owner: String, ends: Map<String, Long>) {
            val json = org.json.JSONObject().apply { ends.forEach { (k, v) -> put(k, v) } }.toString()
            runCatching {
                context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(GiftLinkWatchRules.ownerKey(EXPIRIES_KEY, owner), json).apply()
            }
        }

        private fun readInvitePot(context: Context): String? = runCatching {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(INVITE_POT_KEY, null)
        }.getOrNull()?.takeIf { it.isNotEmpty() }

        private fun writeInvitePot(context: Context, pot: String?) {
            runCatching {
                val editor = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                if (pot.isNullOrEmpty()) editor.remove(INVITE_POT_KEY) else editor.putString(INVITE_POT_KEY, pot)
                editor.apply()
            }
        }

        /** [owner]'s links, or with null every account's (the push handler's: a push may be for any of them). */
        private fun readKnown(context: Context, owner: String?): Map<String, String> =
            buildMap<String, String> { for (obj in readObjects(context, KEY, owner)) for (key in obj.keys()) put(key, obj.optString(key)) }

        private fun writeKnown(context: Context, owner: String, known: Map<String, String>) {
            val json = org.json.JSONObject().apply { known.forEach { (k, v) -> put(k, v) } }.toString()
            runCatching {
                context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(GiftLinkWatchRules.ownerKey(KEY, owner), json).apply()
            }
        }
    }
}

/** What a `gift_opened` push is about ([GiftLinkWatchRules.pushNews]). */
internal enum class GiftPushNews { SILENT, GIFT_RETURNED, GIFT_RAN_OUT, INVITE_CANCELED, INVITE_RAN_OUT, OPENED }

/** [GiftLinkWatch]'s rules, pure (iOS d866f750). */
internal object GiftLinkWatchRules {
    /** The push service keeps at most this many per device. */
    const val MAX_PUSHED = 100

    /** [GiftLinkWatch.followOpened]'s waits before each read, seconds, each after the last read (iOS 68c27b0d): now, then
     *  over the next minutes while the REST API's history catches up with the spend. */
    val FOLLOW_WAITS_S: List<Long> = listOf(0L, 4L, 10L, 20L, 40L, 75L, 150L, 300L)

    /**
     * A gift or invite whose Kaspa was seen gone with no spend in the history yet starts [GiftLinkWatch.followOpened] once
     * (iOS 68c27b0d `followedGone`): nothing left on it ([held]), one this account sent out ([funded]: its txid is known,
     * since right after K opens what's known of it is nothing yet), and not followed before ([followedBefore]).
     */
    fun followsGone(held: Boolean, funded: Boolean, followedBefore: Boolean): Boolean = !held && funded && !followedBefore

    /** A gift funded at [createdAt] whose coin may well be read by now: one funded under 3 minutes ago may not be in the
     *  coins yet, and starts no follow (iOS 7d3fc478, audit 2026-12-07-2 L3). */
    fun fundedLongEnough(createdAt: Long, now: Long): Boolean = now - createdAt >= 180_000L

    /**
     * [GiftLinkWatch.followOpened]'s next step after a read (iOS 7d3fc478, audit 2026-12-07-2 L3): restarted (a push came
     * during the wait) goes back to the first wait after now; a push during the read itself ([bumpedDuringRead]) at the
     * last step starts over rather than ending. [count] steps in all.
     */
    fun nextFollowStep(step: Int, restarted: Boolean, count: Int, bumpedDuringRead: Boolean): Int {
        val next = if (restarted) 1 else step + 1
        return if (next >= count && bumpedDuringRead) 1 else next
    }

    /** After opening a gift, its address is read after waits of these seconds, each after the last read, until the chain
     *  shows the spend, which files the giver's note (iOS 7d3fc478 `[6, 20, 60]`, audit 2026-12-07-2 L2). */
    val AFTER_SPEND_READS_S: List<Long> = listOf(6L, 20L, 60L)

    /** Whoever opened a gift or invite at [atMs] gets a note in the giver's Message & Gift Requests only within a week: a
     *  restore reads every one ever opened (iOS 7d3fc478, audit 2026-12-07-2 M2). */
    fun notesOpener(atMs: Long, nowMs: Long): Boolean = nowMs - atMs < 7 * 86_400_000L

    /** How many times a tapped opened notice looks for the opener's chat, 500 ms apart: 30 tries, 15 s; the wait ends
     *  early on a move elsewhere or an account change (iOS 7d3fc478 `openGiftNotification`, audits 2026-12-07-2 M1,
     *  2026-12-07-3 M1, 2026-12-07-4 M5: the reads that file its row may still be going). */
    const val OPENER_CHAT_TRIES = 30

    /**
     * Who opened it, from a `gift_opened` push's outputs (iOS 7d3fc478 `opener(inPush:)`): the largest one going neither back
     * to the link ([link]) nor to this account ([own], lowercased); null for none.
     */
    fun openerInPush(paid: List<Pair<String, Long>>, link: String?, own: Set<String>): String? {
        val back = link?.trim()?.lowercase()
        return paid.filter { (to, _) -> to.lowercase() != back && to.lowercase() !in own }.maxByOrNull { it.second }?.first?.lowercase()
    }

    /** The push handler's list keeps links after they're over, up to this many. */
    const val MAX_KNOWN = 300

    /** [owner]'s own key for one of the push handler's lists ([base]), lowercased (audit 2026-12-07 L12). */
    fun ownerKey(base: String, owner: String): String = "${base}_${owner.trim().lowercase()}"

    /** [key] is one of [base]'s lists: the shared one from before, or an account's ([ownerKey]). */
    fun isKeyOf(base: String, key: String): Boolean = key == base || key.startsWith("${base}_")

    /**
     * What Delete Account removes of [keys] (audit 2026-12-07 L12): [owner]'s own lists of each of [bases]; with [everyone]
     * (no account left) every list, the shared ones from before too.
     */
    fun keysToForget(keys: Collection<String>, bases: List<String>, owner: String, everyone: Boolean): List<String> =
        if (everyone) {
            keys.filter { key -> bases.any { isKeyOf(it, key) } }
        } else {
            val own = bases.map { ownerKey(it, owner) }.toSet()
            keys.filter { it in own }
        }

    /** Waiting links by address, lowercased; an invite's address wins over a gift's (iOS: invites go in last). */
    fun waiting(gifts: List<String>, invites: List<String>): Map<String, String> {
        val links = LinkedHashMap<String, String>()
        for (address in gifts) links[address.lowercase()] = GiftLinkWatch.GIFT
        for (address in invites) links[address.lowercase()] = GiftLinkWatch.INVITE
        return links
    }

    /**
     * The waiting links newest first, gifts and invites together (iOS b4ca4a7b `waitingNewestFirst`): each list comes
     * newest first, and they're taken in turn, each address once. `gift_addresses` is its first [MAX_PUSHED] (audit
     * 2026-12-05-2 L10: past 100, the newest, not the first by address).
     */
    fun newestFirst(gifts: List<String>, invites: List<String>): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>()
        for (index in 0 until maxOf(gifts.size, invites.size)) {
            for (list in listOf(gifts, invites)) {
                if (index < list.size && seen.add(list[index])) out.add(list[index])
            }
        }
        return out
    }

    /** Sompi's unit as the account's network names it (audit 2026-12-05-2 L13): "TKAS" on testnet, else "KAS". */
    fun unit(account: String?): String =
        if (account?.trim()?.lowercase()?.substringBefore(':', "") == "kaspatest") "TKAS" else "KAS"

    /** A gift's push paid back to the shared invite pot: an invite cancelled or gone back, never opened (M1). */
    fun paidInvitePot(paid: List<Pair<String, Long>>, pot: String?): Boolean {
        val target = pot?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return false
        return paid.any { it.first == target }
    }

    /** What the push handler knows: what it knew with [now] over it; past [MAX_KNOWN], ones no longer waiting go first. */
    fun known(before: Map<String, String>, now: Map<String, String>): Map<String, String> {
        val known = LinkedHashMap(before)
        known.putAll(now)
        if (known.size > MAX_KNOWN) {
            for (key in known.keys.toList()) {
                if (now.containsKey(key)) continue
                known.remove(key)
                if (known.size <= MAX_KNOWN) break
            }
        }
        return known
    }

    /** The take-backs this phone keeps for the push handler (iOS 1e8a5e22 `noteTakenBack`). */
    const val MAX_TAKEN_BACK = 100

    /** The push service's clock and this phone's may differ: a couple of minutes' room before a gift's end. */
    const val END_SLACK_MS = 120_000L

    /** The ledger with [txId] added (lowercased), once, keeping the newest [MAX_TAKEN_BACK] (iOS 1e8a5e22). */
    fun takenBackAdding(ledger: List<String>, txId: String): List<String> {
        val id = txId.trim().lowercase()
        if (id.isEmpty() || id in ledger) return ledger
        return (ledger + id).takeLast(MAX_TAKEN_BACK)
    }

    /**
     * What a `gift_opened` push for a link this account gave says (iOS 5f571d4d and 03fbc59c `describeGiftOpened`), in this
     * order: sent back by this phone (its spend [txId] in [ledger]), it was returned or canceled, never opened (iOS
     * cf8b57dd, owner 2026-12-07); paid into the shared invite [pot], an invite is back there, and a gift says nothing;
     * gone home to one of [own], a gift was returned by hand or ran out ([endsAt], epoch ms), and an invite says nothing;
     * else someone opened it.
     */
    fun pushNews(
        isInvite: Boolean, ledger: List<String>, txId: String?, paid: List<Pair<String, Long>>, pot: String?, own: Set<String>,
        endsAt: Long?, nowMs: Long,
    ): GiftPushNews {
        val backInPot = if (inviteRanOut(endsAt, nowMs)) GiftPushNews.INVITE_RAN_OUT else GiftPushNews.INVITE_CANCELED
        return when {
            sentBackOrToPot(ledger, txId, emptyList(), null) -> if (isInvite) backInPot else GiftPushNews.GIFT_RETURNED
            paidInvitePot(paid, pot) -> if (isInvite) backInPot else GiftPushNews.SILENT
            // the largest output going home, never any: the opener picks the outputs (iOS 65001a63)
            wentHome(paid, own) -> when {
                isInvite -> GiftPushNews.SILENT
                takenBackByHand(ledger, txId, endsAt, nowMs) -> GiftPushNews.GIFT_RETURNED
                else -> GiftPushNews.GIFT_RAN_OUT
            }
            else -> GiftPushNews.OPENED
        }
    }

    /** An invite back in the pot: nobody opened it once [endsAt] is past, else it was canceled. Its transaction doesn't say
     *  which, so the time does (iOS 03fbc59c `describeInviteReturned`). */
    fun inviteRanOut(endsAt: Long?, nowMs: Long): Boolean = endsAt != null && nowMs >= endsAt

    /** When an invite made at [createdAt] goes back to the pot by itself, epoch ms: [linkBackDaa] is in DAA scores, ten a
     *  second, and a little early, as it's counted in blocks (iOS 03fbc59c `InviteManager.linkEnds`). */
    fun inviteEndsAt(createdAt: Long, linkBackDaa: Long): Long = createdAt + linkBackDaa * 98L

    /** Its spend ([txId]) is one this phone sent back ([ledger]: a gift taken back, an invite cancelled or gone back to the
     *  pot), or it paid the shared invite [pot]: never "opened" (iOS cf8b57dd, owner 2026-12-07). */
    fun sentBackOrToPot(ledger: List<String>, txId: String?, paid: List<Pair<String, Long>>, pot: String?): Boolean {
        val id = txId?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
        if (id != null && id in ledger) return true
        return paidInvitePot(paid, pot)
    }

    /**
     * A gift back on the giver's own address that was taken back by hand (audit 2026-12-06 M11): this phone did it ([txId]
     * in its [ledger]), or it came before the gift's end ([endsAt], epoch ms): the network takes one back on its own only
     * from its end on. A couple of minutes' room for this phone's clock.
     */
    fun takenBackByHand(ledger: List<String>, txId: String?, endsAt: Long?, nowMs: Long): Boolean {
        if (txId != null && txId.trim().lowercase() in ledger) return true
        return endsAt != null && nowMs < endsAt - END_SLACK_MS
    }

    /** When each gift or invite the push handler knows ends: [given]'s (address to its end), only for addresses in [known]. */
    fun expiries(before: Map<String, Long>, given: List<Pair<String, Long>>, known: Set<String>): Map<String, Long> {
        val ends = LinkedHashMap(before)
        for ((address, expiresAt) in given) {
            val key = address.lowercase()
            if (key in known) ends[key] = expiresAt
        }
        return ends.filterKeys { it in known }
    }

    /** Who opened it: the largest output that isn't back to the link's own address (iOS `opener`). */
    /** A gift_opened push's spend went home: its largest output paid one of [own] (iOS 65001a63, Desktop's audit 2026-12-07
     *  L8: any output did before, and whoever opens it picks the outputs). */
    fun wentHome(paid: List<Pair<String, Long>>, own: Set<String>): Boolean =
        paid.maxByOrNull { it.second }?.first?.lowercase()?.let { it in own } ?: false

    fun opener(outputs: List<Pair<String?, Long>>, link: String): String? =
        outputs.filter { it.first?.lowercase() != link.lowercase() }.maxByOrNull { it.second }?.first

    /** The bell row's id: one per opening. */
    fun bellId(kind: String, txId: String): String = "$kind-opened-${txId.lowercase()}"

    /** Recent enough for a banner while K is open (iOS `InAppBanner.isRecent`): 0 is not in a block yet. */
    fun isNews(atMs: Long, nowMs: Long): Boolean = atMs <= 0L || nowMs - atMs <= 3 * 60 * 1000L

    /** A `gift_opened` push's `outputs`, a JSON array of `{"address", "amount"}` (amounts as text or numbers). */
    fun outputs(json: String?): List<Pair<String, Long>> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            com.google.gson.JsonParser.parseString(json).asJsonArray.mapNotNull { element ->
                val output = element.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val to = output.get("address")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.lowercase()
                    ?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                val amount = output.get("amount")?.takeIf { it.isJsonPrimitive }?.asString?.trim()?.toLongOrNull() ?: 0L
                to to amount
            }
        }.getOrDefault(emptyList())
    }

    /** Sompi as KAS text without trailing zeros; null for none (iOS NotificationService `kasText`). */
    fun kasText(sompi: String?): String? {
        val value = sompi?.trim()?.toLongOrNull()?.takeIf { it > 0L } ?: return null
        return String.format(java.util.Locale.US, "%.8f", value / 100_000_000.0).trimEnd('0').trimEnd('.')
    }
}
