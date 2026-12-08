package com.kachat.app.util

import android.content.Context
import com.google.gson.JsonParser
import com.kachat.app.R
import com.kachat.app.services.covenants.KaspaGiftLink

/**
 * The words [dmNotificationText] uses that come from string resources. [ENGLISH] is what tests use.
 */
data class DmNotificationLabels(
    val sentVideo: String,
    val sentFile: String,
    val newMessage: String,
    val receivedPayment: String = "Received payment",
    val paymentRequest: String = "Requested for payment",
    val sentVoice: String = "Sent a voice message",
    val sentPhoto: String = "Sent a photo",
    val chessGame: String = "♟️ Chess game",
    val chessInvite: String = "♟️ Invited you to a game of chess",
    val chessAccepted: String = "♟️ Accepted your chess game",
    val chessDeclined: String = "♟️ Declined your chess game",
    /** "♟️ Played from → to" for a move's two squares. */
    val chessMove: (from: String, to: String) -> String = { from, to -> "♟️ Played $from → $to" },
    val chessLostOnTime: String = "♟️ Lost on time",
    val chessResigned: String = "♟️ Resigned the chess game",
    /** A 1:1 reaction, as iOS's notification service words it (NotificationService
     *  .reactionPreviewText, in every language since iOS 01f71184, audit 2026-11-27 R7). */
    val reacted: (emoji: String) -> String = { "Reacted $it to your message" },
    val removedReaction: (emoji: String) -> String = { "Removed their $it reaction" },
    /** "Sent you kUSDT": a dollar payment in a chat (iOS "Sent you %@", 2026-11-22). */
    val sentYouToken: (symbol: String) -> String = { "Sent you $it" },
    /** "🎁 Sent you a Kaspa gift" for a message holding a gift link, else null: its text is what
     *  opens the gift (iOS 7d1617b9 `formatNotificationBody`). */
    val gift: (text: String) -> String? = { if (KaspaGiftLink.isIn(it)) "🎁 Sent you a Kaspa gift" else null },
) {
    companion object {
        val ENGLISH = DmNotificationLabels(sentVideo = "Sent a video", sentFile = "Sent a file", newMessage = "New message")

        fun from(context: Context) = DmNotificationLabels(
            sentVideo = context.getString(R.string.dm_notif_sent_video),
            sentFile = context.getString(R.string.dm_notif_sent_file),
            newMessage = context.getString(R.string.dm_notif_new_message),
            receivedPayment = context.getString(R.string.dm_notif_received_payment),
            paymentRequest = context.getString(R.string.dm_notif_payment_request),
            sentVoice = context.getString(R.string.dm_notif_sent_voice),
            sentPhoto = context.getString(R.string.dm_notif_sent_photo),
            chessGame = context.getString(R.string.chess_game_2),
            chessInvite = context.getString(R.string.chess_notif_invite),
            chessAccepted = context.getString(R.string.chess_notif_accepted),
            chessDeclined = context.getString(R.string.chess_notif_declined),
            chessMove = { from, to -> context.getString(R.string.chess_notif_move, from, to) },
            chessLostOnTime = context.getString(R.string.chess_notif_lost_on_time),
            chessResigned = context.getString(R.string.chess_notif_resigned),
            sentYouToken = { symbol -> context.getString(R.string.push_sent_you_token, symbol) },
            gift = { text -> KaspaGiftLink.preview(context, text, sentYou = true) },
            reacted = { emoji -> context.getString(R.string.rel_bell_reacted_to_your_message, emoji) },
            removedReaction = { emoji -> context.getString(R.string.rel_bell_removed_reaction, emoji) },
        )
    }
}

/**
 * The body of a 1:1 notification for a decrypted message - one rule for both banner sources: the
 * FCM push handler and the in-app poller (ChatRepository.processContextualMessage). The title is
 * already the sender's name, so none of these repeat it (iOS `ChatService.formatNotificationBody`).
 *
 * Every known envelope gets its placeholder. Any other file - a video, a PDF, anything - says
 * "Sent a video" / "Sent a file" as on iOS instead of showing its JSON with the base64 data in it
 * (audit AND-007). And whatever still looks like JSON after that is "New message": never the raw
 * envelope on a lock screen (iOS NotificationService).
 */
fun dmNotificationText(plaintext: String, labels: DmNotificationLabels = DmNotificationLabels.ENGLISH): String {
    // A payment_notice reads like a payment, not like its JSON envelope - and without an amount:
    // it is only what the sender claims, and the app checks it against the chain before the chat
    // shows one (iOS paymentNoticePreviewText, IOS-080). One naming a payment to anything but our
    // chatting address never gets this far: both callers keep it silent (XP-023).
    // A kUSDT token_payment_notice (Send Dollars) reads like a Kaspa payment under the sender's
    // name: "Sent you kUSDT", no amount - the app's own banner says it once the coin checks out
    // (iOS paymentNoticePreviewText, owner 2026-11-22). Any other token: "Received payment".
    val pool = PaymentPoolProtocol.parse(plaintext)
    if (pool is PaymentPoolProtocol.Envelope.TokenNotice && pool.content.token.equals("kusdt", ignoreCase = true)) {
        return labels.sentYouToken("kUSDT")
    }
    if (pool is PaymentPoolProtocol.Envelope.Notice || pool is PaymentPoolProtocol.Envelope.TokenNotice) return labels.receivedPayment
    // A reaction says what it was (iOS NotificationService.reactionPreviewText): "Reacted 👍 to
    // your message", or "Removed their 👍 reaction". One whose emoji isn't one emoji is kept
    // silent by the push handler before it gets here; if one does, it's never its JSON.
    MessageReaction.parseOrNull(plaintext)?.let { reaction ->
        if (reaction.emoji.isEmpty()) return labels.newMessage
        return if (reaction.action == "remove") labels.removedReaction(reaction.emoji) else labels.reacted(reaction.emoji)
    }
    // A reply says its own words, or "Sent a photo" when it is one, never what it quotes (iOS
    // MessageReplyCodec.unwrappedText in formatNotificationBody, NotificationService.unwrapReplyText).
    MessageReply.parseOrNull(plaintext)?.let { reply -> return dmNotificationText(reply.text, labels) }
    // A gift link is a card in the chat, and whoever reads it can take the gift: never in a banner.
    labels.gift(plaintext)?.let { return it }
    if (VoiceMessage.parseOrNull(plaintext) != null) return labels.sentVoice
    if (ImageMessage.parseOrNull(plaintext) != null) return labels.sentPhoto
    // What happened in the game, as iOS says it (formatNotificationBody / the extension's
    // chessPreviewText), not a bare "Chess game".
    ChessMessage.parseOrNull(plaintext)?.let { envelope ->
        return when (envelope) {
            is ChessEnvelope.Invite -> labels.chessInvite
            is ChessEnvelope.Response -> if (envelope.content.accepted) labels.chessAccepted else labels.chessDeclined
            is ChessEnvelope.Move -> labels.chessMove(envelope.content.from, envelope.content.to)
            is ChessEnvelope.Resign -> if (envelope.content.reason == "timeout") labels.chessLostOnTime else labels.chessResigned
        }
    }
    VoiceMessage.parseAnyFileOrNull(plaintext)?.let { file ->
        val mime = file.mimeType.lowercase()
        return when {
            mime.startsWith("video/") -> labels.sentVideo
            mime.startsWith("image/") -> labels.sentPhoto
            mime.startsWith("audio/") -> labels.sentVoice
            else -> labels.sentFile
        }
    }
    if (looksLikeJsonEnvelope(plaintext)) return labels.newMessage
    // The chat shows a payment request link as a card, so the banner says what it is instead of
    // printing the link (iOS bfe9f022 NotificationService.paymentRequestPreviewText).
    if (holdsPaymentRequestLink(plaintext)) return labels.paymentRequest
    return plaintext
}

/** A message holding a payment request link, in any of its forms (kachat://, share.kdigitalfreedom.app
 *  and kachat.app, which older versions wrote). */
internal fun holdsPaymentRequestLink(text: String): Boolean {
    val lowered = text.lowercase()
    return (lowered.contains("kachat://pay/") || lowered.contains("share.kdigitalfreedom.app/pay/") ||
        lowered.contains("kachat.app/pay/")) && lowered.contains("amount=")
}

/**
 * Whether [text] is a JSON envelope rather than words someone typed: it starts `{"` (an envelope,
 * even one cut short), or it is a whole JSON object. `{hi}` or `{ not json` stay text.
 */
internal fun looksLikeJsonEnvelope(text: String): Boolean {
    val trimmed = text.trim()
    if (!trimmed.startsWith("{")) return false
    if (trimmed.startsWith("{\"")) return true
    return try {
        JsonParser.parseString(trimmed).isJsonObject && trimmed.endsWith("}")
    } catch (e: Exception) {
        false
    }
}
