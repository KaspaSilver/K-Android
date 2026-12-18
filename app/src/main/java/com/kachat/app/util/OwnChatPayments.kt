package com.kachat.app.util

import com.kachat.app.models.MessageEntity

/**
 * Payments filed in Your Address (your own chat), whose card names the other side (iOS c0c4ee64, owner 2026-12-14).
 *
 * A Posts tip, received or sent, is never a row in a chat with the other person: it's filed in Your Address, read, its
 * text ending in "From: <address>" (received) or "To: <address>" (sent), which the payment card shows as "From @name" /
 * "To @name" (iOS `ChatService.tipRowForOwnChat`, `MessageBubbleView.paymentCardParts`). A payment from someone who isn't a
 * contact was already filed there with its "From:" line.
 */
object OwnChatPayments {
    /** [message] as Your Address files it: in the account's own chat, read, its last line naming the other side. */
    fun tipRow(message: MessageEntity): MessageEntity {
        val other = message.contactId
        val marker = if (message.direction == "sent") "To:" else "From:"
        val line = "$marker $other"
        val body = message.plaintextBody.orEmpty()
        val content = if (body.endsWith("\n$line")) body else "$body\n$line"
        return message.copy(contactId = message.walletAddress, plaintextBody = content, isRead = true)
    }

    /** Whether [message] is a payment in a chat with someone else (a tip found there goes to Your Address). */
    fun isPaymentWithOther(message: MessageEntity): Boolean =
        message.type == "pay" && !message.contactId.equals(message.walletAddress, ignoreCase = true)

    /**
     * The card's text without its last line, and the address that line names, when the last line is "<label>: <address>"
     * (the label may be translated). Null when it isn't. Read only on rows in Your Address, where K itself wrote that line
     * last: in another chat a payer's memo could end in a line naming anyone (iOS audit 2026-12-16 T11).
     */
    fun splitCounterparty(content: String?): Pair<String, String>? {
        val text = content ?: return null
        val newline = text.lastIndexOf('\n').takeIf { it >= 0 } ?: return null
        val words = text.substring(newline + 1).trim().split(' ').filter { it.isNotEmpty() }
        if (words.size != 2 || !words[0].endsWith(":") || !KaspaAddress.isValid(words[1])) return null
        return text.substring(0, newline) to words[1]
    }
}
