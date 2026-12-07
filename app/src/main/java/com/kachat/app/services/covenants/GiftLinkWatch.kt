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
import kotlinx.coroutines.SupervisorJob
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
        synchronized(lock) {
            if (readInvitePot(context) != pot) writeInvitePot(context, pot)
            val before = readKnown(context)
            val known = GiftLinkWatchRules.known(before, now)
            if (known != before) writeKnown(context, known)
            // when each gift ends, for the push handler: one back on the giver's address before then was taken back by
            // hand, never "Nobody opened your gift link" (iOS 1e8a5e22 `expiriesKey`, audit 2026-12-06 M11)
            val endsBefore = readExpiries(context)
            val ends = GiftLinkWatchRules.expiries(endsBefore, gifts.get().given.value.map { it.address to it.expiresAt }, known.keys)
            if (ends != endsBefore) writeExpiries(context, ends)
        }
        pushed.value = pushAddresses()
    }

    /** A `gift_opened` push while K is open (iOS d866f750 `handleRemoteNotification`): K reads what became of it now, not on
     *  the next opening. */
    fun lookAgain() {
        scope.launch {
            try {
                gifts.get().run()
                invites.get().run()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Looking at gifts after their push: ${e.message}")
            }
        }
    }

    private fun signedIn(): String? = if (walletManager.loggedOutFlow.value) null else walletManager.activeAddressFlow.value

    /** What K calls whoever opened it: your name for them, else a username confirmed on chain to be theirs, else null. */
    suspend fun name(of: String?): String? {
        val address = of?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val contact = try {
            chatRepository.get().getContact(address)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        contact?.alias?.takeIf { it.isNotBlank() }?.let { return it }
        addressBook.get().entry(address)?.customName?.takeIf { it.isNotBlank() }?.let { return it }
        if (!KachatNamesService.isEnabled) return null
        val username = try {
            namesRegistry.get().verifiedUsername(address)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return null
        return KachatNameLabel.display(username)
    }

    /**
     * Someone opened a gift or an invite this account gave: a row in the bell, and a banner while K is open when it's news
     * (under 3 minutes old) and its push didn't already show it. [kind]: [GIFT] or [INVITE]; [sompi] only for a gift.
     */
    fun announceOpened(kind: String, txId: String, opener: String?, sompi: Long?, atMs: Long, owner: String? = null) {
        scope.launch { announceNow(kind, txId, opener, sompi, atMs, owner) }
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
        val now = System.currentTimeMillis()
        if (now - atMs < 86_400_000L) {
            // its tap opens Kaspa Gifts (audit 2026-12-05-2 L8)
            notificationCenter.get().record(
                id = GiftLinkWatchRules.bellId(kind, txId), source = "wallet", title = title, body = body, timestampMs = atMs,
                targetId = BELL_TARGET,
            )
        }
        if (GiftLinkWatchRules.isNews(atMs, now)) notificationHelper.get().showGiftOpened(title, body, txId, fromPush = false)
    }

    /**
     * One this account gave came home, nobody having opened it in time (iOS e15d1503, owner 2026-12-05): "Your gift has
     * returned" in the bell, and a banner while K is open when it's news and its push (`gift_opened`) didn't already say
     * so. One bell row per gift ([address]); one banner per transaction ([txId]).
     */
    fun announceReturned(address: String, txId: String?, sompi: Long, atMs: Long, owner: String) {
        scope.launch {
            if (!signedIn().equals(owner, ignoreCase = true)) return@launch
            val amount = "${KaspaUnit.plain(sompi)} ${KaspaUnit.symbol}"
            val title = covenantText(R.string.e15d_gift_returned_title, "Your gift has returned")
            val body = covenantText(R.string.covcorebb_nobody_opened_your_gift, "Nobody opened your gift link, so $amount is yours again.", amount)
            val now = System.currentTimeMillis()
            if (now - atMs < 86_400_000L) {
                notificationCenter.get().record(
                    id = "gift-back-$address", source = "wallet", title = title, body = body, timestampMs = atMs,
                    targetId = BELL_TARGET,
                )
            }
            if (GiftLinkWatchRules.isNews(atMs, now)) {
                notificationHelper.get().showGiftOpened(title, body, txId?.takeIf { it.isNotBlank() } ?: "gift-back:$address", fromPush = false)
            }
        }
    }

    companion object {
        private const val TAG = "GiftLinkWatch"
        const val GIFT = "gift"
        const val INVITE = "invite"

        /** What goes to the push service as it changes: the registration follows ([com.kachat.app.services.PushRegistrationManager]). */
        val pushed = MutableStateFlow<List<String>>(emptyList())

        private const val PREFS = "kachat_gift_links"
        private const val KEY = "shared_gift_links_v1"
        /** The shared invite pot's address, for the push handler (iOS b4ca4a7b `invitePotKey`, audit 2026-12-05-2 M1). */
        private const val INVITE_POT_KEY = "shared_invite_pot_v1"
        /** When each gift ends (address -> epoch ms), for the push handler (iOS 1e8a5e22 `expiriesKey`, audit 2026-12-06 M11). */
        private const val EXPIRIES_KEY = "shared_gift_expiries_v1"
        /** Gifts this phone took back by hand: their spends' txids, newest last (iOS 1e8a5e22 `takenBackKey`). */
        private const val TAKEN_BACK_KEY = "shared_gift_taken_back_v1"

        /** A bell row's target that opens Kaspa Gifts (iOS b4ca4a7b `GiftLinkWatch.bellTarget`, audit 2026-12-05-2 L8). */
        const val BELL_TARGET = GiftsRoute.BELL_TARGET

        /** "gift" or "invite" for a link address this phone gave, waiting or over; null for one it doesn't know. */
        fun kindOf(context: Context, address: String?): String? =
            address?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }?.let { readKnown(context)[it] }

        /** The shared invite pot (lowercased), as [changed] last saw it: an invite paid back to it was cancelled or went
         *  back, never opened (audit 2026-12-05-2 M1). */
        fun invitePot(context: Context): String? = readInvitePot(context)

        /** Delete Account: the push handler's list goes with it (iOS b4ca4a7b `forget`, audit 2026-12-05-2 L11), and the
         *  gifts' ends and take-backs (iOS 1e8a5e22). */
        fun forget(context: Context) {
            pushed.value = emptyList()
            runCatching {
                context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .remove(KEY).remove(EXPIRIES_KEY).remove(TAKEN_BACK_KEY).apply()
            }
        }

        /**
         * Before its spend goes out: a gift taken back by hand on this phone (iOS 1e8a5e22 `noteTakenBack`, audit 2026-12-06
         * M11). Its push (`gift_opened`) isn't news, and isn't "Nobody opened your gift link" either. Written at once
         * (`commit`): the push can come before anything else would save it.
         */
        fun noteTakenBack(context: Context, txId: String) {
            runCatching {
                val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                synchronized(ledgerLock) {
                    val before = prefs.getString(TAKEN_BACK_KEY, null)?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
                    val after = GiftLinkWatchRules.takenBackAdding(before, txId)
                    if (after != before) prefs.edit().putString(TAKEN_BACK_KEY, after.joinToString(",")).commit()
                }
            }
        }

        /** The push handler's question (audit 2026-12-06 M11): a gift back on the giver's own address that this phone took
         *  back by hand, or that came before its end ([txId] its spend, [address] the gift's). */
        fun wasTakenBackByHand(context: Context, txId: String?, address: String, nowMs: Long = System.currentTimeMillis()): Boolean {
            val prefs = runCatching { context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }.getOrNull()
                ?: return false
            val ledger = runCatching { prefs.getString(TAKEN_BACK_KEY, null) }.getOrNull()?.split(',')?.filter { it.isNotEmpty() }.orEmpty()
            val endsAt = readExpiries(context)[address.trim().lowercase()]
            return GiftLinkWatchRules.takenBackByHand(ledger, txId, endsAt, nowMs)
        }

        private val ledgerLock = Any()

        private fun readExpiries(context: Context): Map<String, Long> = runCatching {
            val json = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(EXPIRIES_KEY, null)
                ?: return@runCatching emptyMap<String, Long>()
            val obj = org.json.JSONObject(json)
            buildMap<String, Long> { for (key in obj.keys()) put(key, obj.optLong(key)) }
        }.getOrDefault(emptyMap())

        private fun writeExpiries(context: Context, ends: Map<String, Long>) {
            val json = org.json.JSONObject().apply { ends.forEach { (k, v) -> put(k, v) } }.toString()
            runCatching {
                context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(EXPIRIES_KEY, json).apply()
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

        private fun readKnown(context: Context): Map<String, String> = runCatching {
            val json = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
                ?: return@runCatching emptyMap<String, String>()
            val obj = org.json.JSONObject(json)
            buildMap<String, String> { for (key in obj.keys()) put(key, obj.optString(key)) }
        }.getOrDefault(emptyMap())

        private fun writeKnown(context: Context, known: Map<String, String>) {
            val json = org.json.JSONObject().apply { known.forEach { (k, v) -> put(k, v) } }.toString()
            runCatching {
                context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, json).apply()
            }
        }
    }
}

/** [GiftLinkWatch]'s rules, pure (iOS d866f750). */
internal object GiftLinkWatchRules {
    /** The push service keeps at most this many per device. */
    const val MAX_PUSHED = 100

    /** The push handler's list keeps links after they're over, up to this many. */
    const val MAX_KNOWN = 300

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
     * A gift back on the giver's own address that was taken back by hand (audit 2026-12-06 M11): this phone did it ([txId]
     * in its [ledger]), or it came before the gift's end ([endsAt], epoch ms): the network takes one back on its own only
     * from its end on. A couple of minutes' room for this phone's clock.
     */
    fun takenBackByHand(ledger: List<String>, txId: String?, endsAt: Long?, nowMs: Long): Boolean {
        if (txId != null && txId.trim().lowercase() in ledger) return true
        return endsAt != null && nowMs < endsAt - END_SLACK_MS
    }

    /** When each gift the push handler knows ends: [given]'s (address to its end), only for addresses in [known]. */
    fun expiries(before: Map<String, Long>, given: List<Pair<String, Long>>, known: Set<String>): Map<String, Long> {
        val ends = LinkedHashMap(before)
        for ((address, expiresAt) in given) {
            val key = address.lowercase()
            if (key in known) ends[key] = expiresAt
        }
        return ends.filterKeys { it in known }
    }

    /** Who opened it: the largest output that isn't back to the link's own address (iOS `opener`). */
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
