package com.kachat.app.util

import com.google.gson.Gson

/**
 * A message that replies to an earlier one — embedded as JSON directly in the same plaintext
 * content used for plain text (no separate wire type), matching the same approach [VoiceMessage]
 * already uses. Shared by both 1:1 chats and broadcast rooms: [replyToSender] is a Kaspa address
 * in both cases (the other party's address in a 1:1 chat, or the original poster's address in a
 * broadcast), and [replyToPreview] is captured at reply-creation time (a short snippet of the
 * original message, or "🎤 Audio message" if that was a voice note) so the quote still renders
 * even if the original message itself has since been deleted/pruned or its sender hidden.
 */
data class MessageReplyContent(
    val type: String = "reply",
    val replyToId: String,
    val replyToSender: String,
    val replyToPreview: String,
    val text: String
) {
    /** An app that doesn't know gifts quotes a gift's link whole, and its code opens the gift (iOS
     *  7d1617b9 `shownPreview`, audit 2026-12-04 L10). */
    val shownPreview: String get() = MessageReply.giftPreview(replyToPreview) ?: replyToPreview
}

object MessageReply {
    private val gson = Gson()
    private const val PREVIEW_MAX_LENGTH = 80

    /** The biggest photo or voice note that still fits one transaction inside a reply. The envelope
     *  takes it off the binary media frame: base64 in JSON, then base64 (1:1) or hex (groups) again,
     *  with at most 49,700 bytes of payload in a transaction. A bigger one goes without its quote. */
    private const val ONE_TO_ONE_MEDIA_BYTES = 26_000
    private const val GROUP_MEDIA_BYTES = 16_500

    fun carriesMedia(bytes: Int, forGroup: Boolean): Boolean = bytes <= if (forGroup) GROUP_MEDIA_BYTES else ONE_TO_ONE_MEDIA_BYTES

    /** "🎁 Kaspa gift" for a text with a gift's link in it, else null: the link is what opens the gift,
     *  so lists, quotes and banners never show it. English where no language is set up (tests). */
    fun giftPreview(text: String): String? {
        if (!com.kachat.app.services.covenants.KaspaGiftLink.isIn(text)) return null
        return runCatching { com.kachat.app.services.covenants.KaspaGiftLink.preview(AppText.context(), text) }.getOrNull() ?: "🎁 Kaspa gift"
    }

    fun encode(replyToId: String, replyToSender: String, replyToPreview: String, text: String): String {
        return gson.toJson(
            MessageReplyContent(
                replyToId = replyToId,
                replyToSender = replyToSender,
                replyToPreview = replyToPreview.take(PREVIEW_MAX_LENGTH),
                text = text
            )
        )
    }

    /**
     * The one-line quote a reply carries of the message it answers (iOS
     * `MessageReplyCodec.previewText`): a reply is unwrapped to its own text, and nothing raw -
     * no reaction, media or chess JSON, and no Nextcloud share URL (the sender's own server,
     * which the quote would put on chain for good) - is quoted. The labels are iOS's own, in
     * English as iOS writes them: the quote is part of the message both phones show.
     */
    fun previewText(content: String?): String {
        val unwrapped = parseOrNull(content)?.text ?: content.orEmpty()
        MessageReaction.parseOrNull(unwrapped)?.let { return "Reacted ${it.emoji}" }
        giftPreview(unwrapped)?.let { return it }
        val mime = InlineMediaSniff.mimeType(unwrapped)?.lowercase()
        if (mime?.startsWith("audio/") == true) return "🎤 Audio message"
        if (mime == "image/gif") return "GIF"
        if (mime?.startsWith("image/") == true) return "📷 Photo"
        ChessMessage.parseOrNull(unwrapped)?.let { envelope ->
            if (envelope is ChessEnvelope.Invite) {
                envelope.content.tcMinutes?.let { minutes -> return "♟️ Chess - $minutes | ${envelope.content.tcIncSeconds ?: 0}" }
            }
            return "♟️ Chess"
        }
        if (mime != null) return if (mime.startsWith("video/")) "🎬 Video" else "📎 File"
        if (isFileEnvelope(unwrapped)) return "📎 File"
        NextcloudShareSniff.previewLabel(unwrapped)?.let { return it }
        return unwrapped
    }

    private val FILE_TYPE = Regex("\"type\"\\s*:\\s*\"file\"")

    /** Any `{"type":"file"}` envelope, from its head (iOS `InlineMediaSniff.isFileEnvelope`). */
    private fun isFileEnvelope(text: String): Boolean {
        val head = text.take(2048).trim()
        return head.firstOrNull() == '{' && FILE_TYPE.containsMatchIn(head)
    }

    /**
     * Parses [text] as a reply if it looks like one, else returns null — a plain text message
     * never accidentally renders as a reply just because it happens to start with `{`, since this
     * also requires the explicit "reply" type marker.
     *
     * This runs on every message bubble's composition, for every visible/newly-appearing row,
     * uncached — a hot path when scrolling. A reply envelope is always small (a short reply-to
     * preview plus the reply text itself), but a photo/file message's envelope is ALSO valid JSON
     * starting with `{` (see ImageMessage/VoiceMessage) — without this size guard, every image
     * message's multi-KB-to-multi-MB base64 payload got a real Gson parse attempt here, just to
     * fail the type == "reply" check (or NPE and get caught) afterward. Scrolling fast through a
     * photo-heavy chat's history — revealing many such messages at once — made that add up to a
     * real freeze on the main thread (Compose's own layout/recomposition work competing with it).
     */
    fun parseOrNull(text: String?): MessageReplyContent? {
        if (text.isNullOrBlank() || text.length > 100_000 || text.trimStart().firstOrNull() != '{') return null
        // A reply's JSON always holds its "reply" type value: anything without it is answered
        // with no decode (iOS PayloadSniff, audit 2026-11-27 C1).
        if (!PayloadSniff.mayBeReply(text)) return null
        return try {
            // Every field must be there as a string, as iOS's JSONDecoder requires
            // (MessageReplyCodec.parse): Gson leaves a missing key null in a non-null field, and a
            // half-empty reply crashed the chat it sits in on every open.
            val json = com.google.gson.JsonParser.parseString(text)
            if (!json.isJsonObject) return null
            val obj = json.asJsonObject
            fun string(key: String): String? =
                obj.get(key)?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString
            if (string("type") != "reply") return null
            MessageReplyContent(
                replyToId = string("replyToId") ?: return null,
                replyToSender = string("replyToSender") ?: return null,
                replyToPreview = string("replyToPreview") ?: return null,
                text = string("text") ?: return null,
            )
        } catch (e: Exception) {
            // Same broad catch as VoiceMessage.parseOrNull — Gson's reflection-based Kotlin
            // deserialization doesn't honor non-null defaults for absent JSON keys, so a
            // non-nullable field can still come back null at runtime and NPE rather than throw
            // a JsonSyntaxException.
            null
        }
    }
}
