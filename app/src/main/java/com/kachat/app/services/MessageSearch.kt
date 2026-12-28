package com.kachat.app.services

import com.kachat.app.models.MessageEntity
import com.kachat.app.util.MessageReply

/**
 * Searching the words of every message on this phone (iOS 0cfb9cd4 `MessageSearch`, owner 2026-12-25: "like iMessage
 * it actually shows messages so you can click and go right to it"): private chats, groups, public chats and bots. Chats'
 * list shows the hits under the chats that match by name, and a tap opens the chat at that message
 * ([MessageJumpRoute]).
 *
 * The rules, pure; the reading and the pace are [com.kachat.app.viewmodels.MessageSearchViewModel]'s.
 */
object MessageSearch {
    /** Newest first; a letter alone can match everything. */
    const val MAX_HITS = 300

    /** A photo's or voice note's content is a blob of many KB; nobody's words are. The stores' queries leave out what is
     *  longer, so those are never loaded, let alone decrypted (iOS audit 2026-12-26 M5). */
    const val MAX_STORED_BYTES = 24_000

    /** The words typed. */
    fun wordsOf(query: String): List<String> = query.split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** Every word typed has to be in the message, anywhere, whatever the case or accents. [messages] newest first;
     *  [shown] are the places the list shows; [isCancelled] is asked now and then. */
    fun find(
        words: List<String>,
        messages: List<SearchableMessage>,
        shown: Set<MessagePlace>,
        deleted: Set<String> = emptySet(),
        isCancelled: () -> Boolean = { false },
    ): List<MessageHit> {
        val wanted = words.map { FoldedText.fold(it) }
        if (wanted.isEmpty() || wanted.any { it.isEmpty() }) return emptyList()
        val found = ArrayList<MessageHit>()
        val seen = HashSet<String>()
        for ((index, message) in messages.withIndex()) {
            if (index % 256 == 0 && isCancelled()) return emptyList()
            if (message.place !in shown || message.txId in deleted) continue
            if (!wanted.all { message.folded.contains(it) }) continue
            val hit = MessageHit(
                place = message.place, txId = message.txId, senderAddress = message.senderAddress,
                isOutgoing = message.isOutgoing, dateMs = message.dateMs, snippet = snippet(message.text, words),
            )
            if (!seen.add(hit.id)) continue
            found.add(hit)
            if (found.size == MAX_HITS) break
        }
        return found
    }

    /** The first match with a few words before it, on one line of text, so a long message shows why it was found. */
    fun snippet(text: String, words: List<String>): MessageSnippet {
        val flat = text.split(LINE_BREAKS).filter { it.isNotEmpty() }.joinToString(" ")
        val wanted = words.map { FoldedText.fold(it) }.filter { it.isNotEmpty() }
        val folded = FoldedText.of(flat)
        val first = wanted.mapNotNull { folded.rangeOf(it, 0)?.first }.minOrNull() ?: 0
        var start = 0
        if (first > 32) {
            val near = first - 24
            // from the start of a word, when there is one before the match
            val gap = (near until first).firstOrNull { flat[it].isWhitespace() }
            start = if (gap != null) gap + 1 else near
            // never half an emoji
            if (start in 1 until flat.length && flat[start].isLowSurrogate() && flat[start - 1].isHighSurrogate()) start--
        }
        var end = minOf(start + 180, flat.length)
        if (end in 1 until flat.length && flat[end].isLowSurrogate() && flat[end - 1].isHighSurrogate()) end--
        val shown = (if (start > 0) "…" else "") + flat.substring(start, end) + (if (end < flat.length) "…" else "")
        val foldedShown = FoldedText.of(shown)
        val marks = ArrayList<IntRange>()
        for (word in wanted) {
            var from = 0
            while (true) {
                val match = foldedShown.rangeOf(word, from) ?: break
                marks.add(match.first..match.last)
                from = match.nextFolded
            }
        }
        return MessageSnippet(shown, marks.sortedBy { it.first })
    }

    private val LINE_BREAKS = Regex("[\\n\\r\\u000B\\u000C\\u0085\\u2028\\u2029]+")
}

/** Where a message is: a private chat, a group, a public chat or a bot's chat (iOS `MessageHit.Place`). */
sealed interface MessagePlace {
    /** Two messages of one place never share a transaction; two places can. */
    val key: String

    data class Chat(val address: String) : MessagePlace { override val key get() = "c:$address" }
    data class Group(val id: String) : MessagePlace { override val key get() = "g:$id" }
    data class Room(val name: String) : MessagePlace { override val key get() = "r:$name" }
    data class Bot(val address: String) : MessagePlace { override val key get() = "b:$address" }
}

/** One message as search reads it (iOS `SearchableMessage`). */
class SearchableMessage(
    val place: MessagePlace,
    val txId: String,
    val senderAddress: String?,
    val isOutgoing: Boolean,
    val dateMs: Long,
    val text: String,
) {
    /** [text] without case and accents, worked out by the first search that looks at it. */
    val folded: String by lazy(LazyThreadSafetyMode.PUBLICATION) { FoldedText.fold(text) }

    companion object {
        /** The words a message shows, or null when it has none: a photo, a voice note, a game's move, a placeholder.
         *  [linkPreview] says what stands for a gift or invite link in it: that link is what opens it, so it's never
         *  spelled out in a list. */
        fun words(content: String?, linkPreview: (String) -> String? = { MessageReply.giftPreview(it) }): String? {
            if (content.isNullOrEmpty() || MessageEntity.isHiddenPlaceholder(content)) return null
            // a character is at most three bytes, so the count is only taken near the limit
            if (content.length > MessageSearch.MAX_STORED_BYTES ||
                (content.length * 3 > MessageSearch.MAX_STORED_BYTES && content.toByteArray(Charsets.UTF_8).size > MessageSearch.MAX_STORED_BYTES)
            ) return null
            val text = (MessageReply.parseOrNull(content)?.text ?: content).trim()
            if (text.isEmpty() || (text.startsWith("{") && text.contains("\"type\""))) return null
            return linkPreview(text) ?: text
        }
    }
}

/** The words around the first match; [marks] are every match in [text], as character ranges. */
data class MessageSnippet(val text: String, val marks: List<IntRange>)

/** One message found (iOS `MessageHit`). */
data class MessageHit(
    val place: MessagePlace,
    val txId: String,
    val senderAddress: String?,
    val isOutgoing: Boolean,
    val dateMs: Long,
    val snippet: MessageSnippet,
) {
    val id: String get() = "${place.key}|$txId"
}

/**
 * Text without case and accents, as iOS compares it (`.caseInsensitive, .diacriticInsensitive`), with where each of its
 * characters came from, so a match can be marked in the text itself.
 */
class FoldedText private constructor(private val folded: String, private val origins: IntArray?, private val length: Int) {
    /** [first] and [last]: the match in the original text; [nextFolded]: where to look on from. */
    class Match(val first: Int, val last: Int, val nextFolded: Int)

    /** The first place [word] (already folded) is found at or after [from] in the folded text. */
    fun rangeOf(word: String, from: Int): Match? {
        if (word.isEmpty()) return null
        val at = folded.indexOf(word, from)
        if (at < 0) return null
        val next = at + word.length
        if (origins == null) return Match(at, next - 1, next)
        // up to the next letter's start, so an accent written on its own is marked with its letter
        val end = if (next < origins.size) origins[next] else length
        return Match(origins[at], maxOf(origins[at], end - 1), next)
    }

    companion object {
        fun fold(text: String): String {
            if (isPlain(text)) return text.lowercase(java.util.Locale.ROOT)
            return build(text, null)
        }

        fun of(text: String): FoldedText {
            if (isPlain(text)) return FoldedText(text.lowercase(java.util.Locale.ROOT), null, text.length)
            val origins = ArrayList<Int>(text.length + 8)
            val folded = build(text, origins)
            return FoldedText(folded, origins.toIntArray(), text.length)
        }

        private fun isPlain(text: String): Boolean = text.all { it.code < 0x80 }

        private fun isAccent(c: Char): Boolean = c.code in 0x0300..0x036F

        private fun build(text: String, origins: MutableList<Int>?): String {
            val out = StringBuilder(text.length)
            fun put(c: Char, at: Int) {
                val lower = c.lowercaseChar()
                out.append(if (lower == 'ς') 'σ' else lower)
                origins?.add(at)
            }
            for ((index, c) in text.withIndex()) {
                when {
                    c.code < 0x80 -> put(c, index)
                    isAccent(c) -> Unit
                    // Latin, Greek and Cyrillic letters with an accent built in; other scripts' marks are letters of
                    // their own (a Korean syllable is never taken apart)
                    c.code < 0x0510 || c.code in 0x1E00..0x1FFF -> {
                        val parts = java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD)
                        if (parts.any { isAccent(it) }) parts.forEach { if (!isAccent(it)) put(it, index) } else put(c, index)
                    }
                    else -> put(c, index)
                }
            }
            return out.toString()
        }
    }
}

/**
 * The message a tapped search result opens its chat at (iOS `MessageJumpRoute`). The chat's screen takes it as it
 * appears, or at once if it's already up, and scrolls there once the message is loaded.
 */
object MessageJumpRoute {
    /** A chat that never opened must not scroll the next one opened much later. */
    internal const val VALID_FOR_MS = 10_000L

    data class Pending(val place: MessagePlace, val txId: String, val atMs: Long)

    private val _pending = kotlinx.coroutines.flow.MutableStateFlow<Pending?>(null)

    /** What waits to be taken; a screen already showing the chat watches it. */
    val pending: kotlinx.coroutines.flow.StateFlow<Pending?> get() = _pending

    fun set(hit: MessageHit, nowMs: Long = System.currentTimeMillis()) {
        _pending.value = Pending(hit.place, hit.txId, nowMs)
    }

    /** The message to go to, once, for the chat whose screen asks. */
    @Synchronized
    fun take(nowMs: Long = System.currentTimeMillis(), isHere: (MessagePlace) -> Boolean): String? {
        val route = _pending.value ?: return null
        if (!isHere(route.place)) return null
        _pending.value = null
        return route.txId.takeIf { nowMs - route.atMs in 0 until VALID_FOR_MS }
    }

    /** Waits until [isReady], [timeoutMs] at most; false when it never was (iOS `TakesMessageJump.wait`). */
    suspend fun wait(timeoutMs: Long, isReady: () -> Boolean): Boolean {
        var waited = 0L
        while (true) {
            if (isReady()) return true
            if (waited >= timeoutMs) return false
            kotlinx.coroutines.delay(40)
            waited += 40
        }
    }
}
