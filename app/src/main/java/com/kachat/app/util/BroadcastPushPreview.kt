package com.kachat.app.util

import java.util.Base64

/**
 * Turns the body a public-room push arrives with into something a person can read.
 *
 * The push server builds that body from the room message, and has been seen sending it on raw:
 * a reply's whole JSON envelope, the same envelope cut off at the server's preview length (or
 * re-serialized with spaces) so it no longer parses, the whole `kchat:1:bcast:<room>:` payload,
 * or the message still base64-encoded. Each of those reached the notification as gibberish. This
 * undoes all of them, and no JSON ever reaches a lock screen: an envelope this cannot read still
 * says what it is. Mirrors iOS's notification service extension (iOS 8c5af1a, b8c49c7, 111eb6f).
 */
object BroadcastPushPreview {

    /** The on-chain payload prefixes a room message can arrive with, room name included. */
    private val PAYLOAD_PREFIXES = listOf("kchat:1:bcast:", "ciph_msg:1:bcast:")

    /**
     * Whether [body] is (probably) an edit envelope - including one the server cut off or
     * re-spaced. An edit is never announced: it changes an earlier message in place, so every
     * push path drops it rather than bannering anything (MESSAGING.md "Message Edits";
     * iOS `isEditEnvelope`).
     */
    fun isEditEnvelope(body: String): Boolean {
        val text = body.trim()
        if (MessageEdit.parseOrNull(text) != null) return true
        return text.startsWith("{") && text.replace(" ", "").contains("\"type\":\"edit\"")
    }

    /** "🎁 Sent you a Kaspa gift" for a message holding a gift link, else null: its text is what
     *  opens the gift, so it never reaches a banner (iOS 7d1617b9 `paymentRequestPreviewText`). */
    fun giftPreview(text: String): String? {
        if (!com.kachat.app.services.covenants.KaspaGiftLink.isIn(text)) return null
        return runCatching { com.kachat.app.services.covenants.KaspaGiftLink.preview(AppText.context(), text, sentYou = true) }
            .getOrNull() ?: "🎁 Sent you a Kaspa gift"
    }

    /** A gift link in what's shown, or anywhere in the body as it came, is never shown (iOS f5def5c8
     *  `publicChatPreviewText`). */
    fun clean(body: String): String = readable(body).let { giftPreview(it) ?: giftPreview(body) ?: it }

    private fun readable(body: String): String {
        var text = body.trim()

        // The whole on-chain payload, prefix and room name included: keep what follows them.
        for (prefix in PAYLOAD_PREFIXES) {
            if (text.startsWith(prefix)) {
                val rest = text.removePrefix(prefix)
                val colon = rest.indexOf(':')
                if (colon >= 0) text = rest.substring(colon + 1).trim()
            }
        }

        // One unbroken base64 run is the message sent on undecoded: decode it when that yields
        // readable text, and carry on with the result.
        if (!text.startsWith("{") && text.length >= 16 && text.all { it.isLetterOrDigit() && it.code < 128 || it in "+/=-_" }) {
            decodeBase64Text(text)?.let { text = it }
        }

        if (!text.startsWith("{")) return text.ifEmpty { body }

        // in the app's language (iOS audit 2026-11-27 R7); English where none is set up (tests)
        MessageReaction.parseOrNull(text)?.let { reaction -> return say(com.kachat.app.R.string.rel_bell_reacted, "Reacted ${reaction.emoji}", reaction.emoji) }
        if (MessageEdit.parseOrNull(text) != null) return say(com.kachat.app.R.string.rel_bell_edited_message, "Edited a message")
        if (ChessMessage.parseOrNull(text) != null) return say(com.kachat.app.R.string.chess_game_2, "♟️ Chess game")
        // KaChat has no calls (iOS 7c5c22e3): never a call envelope's raw JSON.
        if (CallSignal.isCallSignal(text)) return say(com.kachat.app.R.string.dm_notif_new_message, "New message")
        MessageReply.parseOrNull(text)?.let { return it.text }

        // Still JSON: most likely a reply envelope cut off at the server's preview length (or
        // re-serialized with spaces), so it no longer parses. Pull the reply's own text out of
        // what is there.
        val compact = text.replace(" ", "")
        if (compact.contains("\"type\":\"reply\"")) {
            looseJsonString("text", text)?.let { return it }
            // The cut came before the reply's own text (the target's txid and sender alone fill
            // most of a 150-character preview): its words are not in this push at all.
            return say(com.kachat.app.R.string.rel_bell_replied_to_message, "Replied to a message")
        }
        // Any other envelope that reached here: never the raw JSON on a lock screen.
        if (compact.contains("\"mimeType\":\"audio")) return "🎤 Audio message"
        if (compact.contains("\"mimeType\":\"image")) return "📷 Photo"
        if (compact.contains("\"mimeType\":\"video")) return "🎬 Video"
        if (compact.contains("\"type\":\"edit\"")) return say(com.kachat.app.R.string.rel_bell_edited_message, "Edited a message")
        looseJsonString("text", text)?.let { return it }
        return say(com.kachat.app.R.string.dm_notif_new_message, "New message")
    }

    /** A preview word in Settings > Language's language ([tr]), or [english] where the app's
     *  text isn't set up (unit tests). */
    private fun say(res: Int, english: String, vararg args: Any): String =
        runCatching { tr(res, *args) }.getOrDefault(english)

    private fun decodeBase64Text(run: String): String? = runCatching {
        var candidate = run.replace('-', '+').replace('_', '/')
        while (candidate.length % 4 != 0) candidate += "="
        val decoded = String(Base64.getDecoder().decode(candidate), Charsets.UTF_8)
        // Only take it if it reads as text: no control characters beyond line breaks and tabs,
        // and no replacement characters from bytes that were never UTF-8.
        if (decoded.isEmpty() || decoded.any { (it < ' ' && it != '\n' && it != '\t') || it == '�' }) {
            null
        } else {
            decoded.replace("⁠", "").trim().ifEmpty { null }
        }
    }.getOrNull()

    /**
     * The value of a string field in JSON that may be truncated: everything after `"name":"` up to
     * the closing quote, or to the end when the cut came first. Common escapes are undone.
     */
    private fun looseJsonString(name: String, json: String): String? {
        // `"text":"` with or without whitespace around the colon - the server has been seen
        // re-serializing the envelope with spaces.
        val match = Regex("\"" + Regex.escape(name) + "\"\\s*:\\s*\"").find(json) ?: return null
        val out = StringBuilder()
        var escaped = false
        for (c in json.substring(match.range.last + 1)) {
            when {
                escaped -> {
                    out.append(
                        when (c) {
                            'n' -> '\n'
                            't' -> '\t'
                            else -> c
                        }
                    )
                    escaped = false
                }
                c == '\\' -> escaped = true
                c == '"' -> break
                else -> out.append(c)
            }
        }
        return out.toString().trim().ifEmpty { null }
    }
}
