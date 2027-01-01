package com.kachat.app.util

import com.google.gson.Gson

/**
 * An edit to one of the sender's OWN earlier text messages. Nothing on chain changes: the edit is
 * a new transaction that names the original by [targetTxId] and carries the new [text], and every
 * client shows the newest edit's text in place of the original with a small "edited" mark. Same
 * envelope-in-content pattern as [MessageReactionContent] — embedded in the normal encrypted
 * contextual content (1:1) or the group-encrypted message (groups) — and never rendered as a
 * bubble of its own. Rules, the same on every platform:
 * only the original sender's edits count; the newest by block time wins; text only (a payment,
 * voice message, photo, chess move or call line is never editable). Wire format in MESSAGING.md
 * ("Message Edits"); field-for-field identical to iOS's `MessageEditContent`.
 */
data class MessageEditContent(
    val type: String = "edit",
    val targetTxId: String,
    val text: String
)

object MessageEdit {
    private val gson = Gson()

    /** Matches iOS `MessageEditCodec.maxLength`, in characters as a person counts them ([length]). A longer one is refused before
     *  the composer empties ([fits]); it went out cut before (iOS 02665da9, audit 2027-01-01). One received is still cut ([clip]). */
    const val MAX_LENGTH = 4_000

    /** How many characters [text] has, an emoji of several code points as one (Swift's `String.count`). */
    fun length(text: String): Int {
        val characters = java.text.BreakIterator.getCharacterInstance()
        characters.setText(text)
        var count = 0
        while (characters.next() != java.text.BreakIterator.DONE) count++
        return count
    }

    fun fits(text: String): Boolean = text.length <= MAX_LENGTH || length(text) <= MAX_LENGTH

    /** The first [MAX_LENGTH] characters, never cutting one in two. */
    fun clip(text: String): String {
        if (text.length <= MAX_LENGTH) return text
        val characters = java.text.BreakIterator.getCharacterInstance()
        characters.setText(text)
        val end = characters.next(MAX_LENGTH)
        return if (end == java.text.BreakIterator.DONE) text else text.substring(0, end)
    }

    fun encode(targetTxId: String, text: String): String {
        return gson.toJson(MessageEditContent(targetTxId = targetTxId, text = clip(text)))
    }

    /**
     * Parses [text] as an edit envelope if it looks like one, else null — same {-prefix +
     * size-guard + explicit type check as [MessageReply.parseOrNull], for the same hot-path
     * scrolling reason.
     */
    fun parseOrNull(text: String?): MessageEditContent? {
        if (text.isNullOrBlank() || text.length > 100_000 || text.trimStart().firstOrNull() != '{') return null
        return try {
            val parsed = gson.fromJson(text, MessageEditContent::class.java) ?: return null
            @Suppress("SENSELESS_COMPARISON")
            if (parsed.type == "edit" && parsed.targetTxId != null && parsed.targetTxId.isNotEmpty() && parsed.text != null) parsed else null
        } catch (e: Exception) {
            // Same broad catch as MessageReply.parseOrNull — Gson can hand back a null in a
            // non-null field for an absent key and NPE rather than throw JsonSyntaxException.
            null
        }
    }

    /**
     * The message's content as it reads after the edit: a reply keeps its quote and gets the new
     * text; plain text is simply replaced.
     */
    fun apply(edit: String, to: String?): String {
        val quote = MessageReply.parseOrNull(to)
        if (quote != null) {
            return MessageReply.encode(
                replyToId = quote.replyToId,
                replyToSender = quote.replyToSender,
                replyToPreview = quote.replyToPreview,
                text = edit
            )
        }
        return edit
    }

    /** The text a composer starts from when editing [content] — a reply's own text, else the text itself. */
    fun unwrappedText(content: String?): String {
        return MessageReply.parseOrNull(content)?.text ?: (content ?: "")
    }

    /**
     * Whether [body] is (probably) an edit envelope - including one a push server cut off or
     * re-spaced. An edit is never announced: it changes an earlier message in place, so every
     * push path drops it rather than bannering anything (MESSAGING.md "Message Edits"; iOS
     * `isEditEnvelope`).
     */
    fun isEditEnvelope(body: String): Boolean {
        val text = body.trim()
        if (parseOrNull(text) != null) return true
        return text.startsWith("{") && text.replace(" ", "").contains("\"type\":\"edit\"")
    }

    /**
     * Whether an edit may be offered on [content]: plain text, or a reply with text — never an
     * envelope of any kind (payment notice, voice, photo, chess, call, reaction, pool...).
     */
    fun isEditable(content: String?): Boolean {
        val unwrapped = unwrappedText(content).trim()
        return unwrapped.isNotEmpty() && unwrapped.firstOrNull() != '{'
    }
}
