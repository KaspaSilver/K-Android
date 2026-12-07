package com.kachat.app.services.covenants

import android.content.Context
import android.util.Log
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.kachat.app.R
import com.kachat.app.repository.ChatRepository
import com.kachat.app.services.WalletManager
import com.kachat.app.util.StartupSafety
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A gift request as a message in a 1:1 chat (iOS cbf88b2d `GiftRequestChat`, owner 2026-12-06: "it is them chatting with you
 * already"). On the owner's side the asker joins Chats with their message and a Send a Gift button; on the asker's side the
 * owner's chat shows what they asked. Nothing is sent for it: the row's txid is the request's own, and only this phone knows
 * the row is one (`kachat_gift_request_rows_v1_<wallet>`). A gift is the chat's own Send KAS (any From address; the payment
 * notice shows it to them either way).
 */
@Singleton
class GiftRequestChat @Inject constructor(
    @ApplicationContext private val context: Context,
    private val walletManager: WalletManager,
    private val chatRepository: dagger.Lazy<ChatRepository>,
) {
    sealed class Card {
        /** Yours, as the asker, gone out. */
        data object Asked : Card()

        /** Yours, waiting for the pot's turn (when, epoch ms; null while it's being sent): the countdown is in the chat, not
         *  a toast (owner, 2026-12-06). */
        data class Sending(val at: Long?) : Card()

        /** Yours, kept: it goes the next time K opens. */
        data object Later : Card()

        /** Yours, and it can't go: why. */
        data class Failed(val why: String) : Card()
        data object Waiting : Card()
        data class Gifted(val sompi: Long) : Card()
        data object Ignored : Card()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + StartupSafety.logOnlyHandler(TAG))
    private val prefs by lazy { CovenantStore.prefs(context) }

    /** Guards everything below. Never held over a suspension. */
    private val lock = Any()
    private var isLoaded = false
    private var loadedFor: String? = null

    private val _ids = MutableStateFlow<Set<String>>(emptySet())

    /** The rows of the signed-in account's chats that are gift requests, lowercase, oldest first. */
    val ids: StateFlow<Set<String>> = _ids.asStateFlow()

    private val _failures = MutableStateFlow<Map<String, String>>(emptyMap())

    /** Asked requests that can't go, by row: why ([markFailed]). */
    val failures: StateFlow<Map<String, String>> = _failures.asStateFlow()

    init {
        // Log Out and a switch: the next account's own rows
        scope.launch { walletManager.signedInAddressFlow.collect { load() } }
    }

    private fun signedIn(): String? = if (walletManager.loggedOutFlow.value) null else walletManager.activeAddressFlow.value?.lowercase()

    /** The signed-in account's rows, read again after a switch. */
    private fun load(): String? {
        synchronized(lock) {
            val wallet = signedIn()
            if (isLoaded && wallet == loadedFor) return wallet
            isLoaded = true
            loadedFor = wallet
            _ids.value = if (wallet == null) emptySet() else decodeIds(prefs.getString(key(wallet), null))
            _failures.value = if (wallet == null) emptyMap() else decodeFailures(prefs.getString(failedKey(wallet), null))
            return wallet
        }
    }

    /** Some chat of this account holds one. */
    val hasAny: Boolean get() = load() != null && _ids.value.isNotEmpty()

    fun contains(txId: String): Boolean {
        load()
        return txId.lowercase() in _ids.value
    }

    /** An asked request that can't go: its row says why from now on. */
    fun markFailed(txId: String, why: String) {
        val account = load() ?: return
        synchronized(lock) {
            if (account != loadedFor) return
            val next = _failures.value + (txId.lowercase() to why)
            _failures.value = next
            prefs.edit().putString(failedKey(account), encodeFailures(next)).apply()
        }
    }

    /**
     * The request in [address]'s chat, once: accepted, as New Chat adds someone. Someone blocked, or a chat deleted after
     * the request, stays that way. Never throws.
     */
    suspend fun post(txId: String, address: String, message: String, atMs: Long, isOutgoing: Boolean) {
        try {
            val account = load() ?: return
            val id = txId.lowercase()
            val with = address.trim().lowercase()
            synchronized(lock) {
                if (account != loadedFor || id in _ids.value || with == account) return
            }
            val chats = chatRepository.get()
            if (chats.isChatBlocked(with)) return
            if (chats.isBelowDeletionFloor(chats.deletionFloor(with), id, atMs)) return
            synchronized(lock) {
                if (account != loadedFor || id in _ids.value) return
                val next = LinkedHashSet(_ids.value).apply { add(id) }
                _ids.value = next
                prefs.edit().putString(key(account), encodeIds(next.toList().takeLast(KEPT))).apply()
            }
            val trimmed = message.trim()
            chats.fileGiftRequestRow(
                txId = id, address = with, content = trimmed.ifEmpty { bareText(isOutgoing) }, atMs = atMs, isOutgoing = isOutgoing,
                account = account,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "A gift request's row wasn't filed: ${e.message}")
        }
    }

    companion object {
        private const val TAG = "GiftRequestChat"
        private const val KEPT = 2_000

        /** Which rows of [wallet]'s chats are gift requests (iOS `kachat_gift_request_rows_v1_<wallet>`). */
        fun key(wallet: String): String = "kachat_gift_request_rows_v1_${wallet.lowercase()}"

        /** Asked ones that can't go, and why (iOS `kachat_gift_request_rows_failed_v1_<wallet>`). */
        fun failedKey(wallet: String): String = "kachat_gift_request_rows_failed_v1_${wallet.lowercase()}"

        /**
         * The asker's row for a request (iOS `askId`): made when it's asked, before it goes out (its transaction isn't known
         * until then), the same for a request resumed later. SHA-256 hex of "kachat-giftask-row:<account>:<owner>:<message>".
         */
        fun askId(account: String, owner: String, message: String): String {
            val data = "kachat-giftask-row:${account.lowercase()}:${owner.lowercase()}:$message".toByteArray(Charsets.UTF_8)
            return MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        }

        /** The text a request with no message of its own reads as (the chat list's preview and the banner too). */
        fun bareText(isOutgoing: Boolean): String = if (isOutgoing) {
            covenantText(R.string.rq8_you_asked_bare, "You asked for a gift.")
        } else {
            covenantText(R.string.rq8_asked_you_bare, "Asked you for a gift.")
        }

        /**
         * What a row shows, null for any other message (iOS `card(for:)`). [txId] is the row's; your own reads the countdown
         * while it's this account's request on its way ([countdownAccount], [countdownRowId], [phase]), else why it can't
         * go, else Asked; theirs reads its answer in [requests].
         */
        fun card(
            txId: String,
            isOutgoing: Boolean,
            ids: Set<String>,
            account: String?,
            phase: GiftRequestCountdown.Phase?,
            countdownAccount: String?,
            countdownRowId: String?,
            failures: Map<String, String>,
            requests: List<GiftRequestManager.Request>,
        ): Card? {
            val id = txId.lowercase()
            if (id !in ids) return null
            if (isOutgoing) {
                if (countdownRowId == id && countdownAccount == account?.lowercase() && phase != null) {
                    return when (phase) {
                        is GiftRequestCountdown.Phase.Waiting -> Card.Sending(phase.at)
                        GiftRequestCountdown.Phase.Sent -> Card.Asked
                        GiftRequestCountdown.Phase.Later -> Card.Later
                        is GiftRequestCountdown.Phase.Failed -> Card.Failed(phase.why)
                    }
                }
                failures[id]?.let { return Card.Failed(it) }
                return Card.Asked
            }
            return when (val answer = requests.firstOrNull { it.id.lowercase() == id }?.answer) {
                is GiftRequestManager.Request.Answer.Gifted -> Card.Gifted(answer.sompi)
                GiftRequestManager.Request.Answer.Ignored -> Card.Ignored
                else -> Card.Waiting
            }
        }

        /** The request waiting from [address], the newest (iOS `waitingRequest(from:)`). */
        fun waitingRequest(requests: List<GiftRequestManager.Request>, address: String): GiftRequestManager.Request? =
            requests.filter { it.isWaiting && it.address.equals(address, ignoreCase = true) }.maxByOrNull { it.at }

        internal fun encodeIds(ids: List<String>): String = JsonArray().apply { ids.forEach { add(it) } }.toString()

        internal fun decodeIds(text: String?): Set<String> {
            if (text.isNullOrEmpty()) return emptySet()
            return runCatching { JsonParser.parseString(text).asJsonArray.mapTo(LinkedHashSet()) { it.asString.lowercase() } }
                .getOrDefault(emptySet())
        }

        internal fun encodeFailures(failures: Map<String, String>): String =
            JsonObject().apply { failures.forEach { (id, why) -> addProperty(id, why) } }.toString()

        internal fun decodeFailures(text: String?): Map<String, String> {
            if (text.isNullOrEmpty()) return emptyMap()
            return runCatching {
                JsonParser.parseString(text).asJsonObject.entrySet().associate { (id, why) -> id.lowercase() to why.asString }
            }.getOrDefault(emptyMap())
        }
    }
}
