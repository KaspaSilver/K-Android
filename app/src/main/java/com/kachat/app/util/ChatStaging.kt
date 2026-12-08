package com.kachat.app.util

import com.kachat.app.services.tokens.KusdtTransfer
import com.kachat.app.services.tokens.WalletToken

/**
 * A kUSDT transfer built in a 1:1 chat's Send > kUSDT steps, waiting in that chat's composer as a
 * card until the Send arrow sends it (iOS 7d3fc478 `ChatDetailView.StagedTokenSend`, owner
 * 2026-12-08).
 */
data class StagedTokenSend(
    /** The chat it was built in, lowercased: shown and sent only there (iOS audit 2026-12-08-4 H3). */
    val chat: String,
    val token: WalletToken,
    val prepared: KusdtTransfer.Prepared,
    /** Its last send's answer was lost: Send goes again with this very transaction, never a
     *  rebuilt one (it can't pay twice). */
    val outcomeUnknown: Boolean = false,
    /** The node refused it (a coin spent since by another send): built again before the next
     *  Send (iOS audit 2026-12-08-5 L2). */
    val needsRebuild: Boolean = false,
)

/** The chat composer's staged payment and kUSDT card, and the gift link that goes into its
 *  message field (iOS 7d3fc478). Pure, for tests. */
object ChatStaging {
    /** [staged], when it belongs to [chat] (the chat on screen). */
    fun here(staged: StagedTokenSend?, chat: String): StagedTokenSend? =
        staged?.takeIf { it.chat == chat.lowercase() }

    /** [chat]'s own card among the staged ones, one per chat (iOS 7612c310 `stagedTokens`, audit 2026-12-08-6 L2). */
    fun here(staged: Map<String, StagedTokenSend>, chat: String): StagedTokenSend? = staged[chat.lowercase()]

    /** [staged] put in its chat's place: another chat's card is never replaced, and this chat's
     *  one whose answer was lost never is either (Send resends that one first) - null then (L2). */
    fun staging(all: Map<String, StagedTokenSend>, staged: StagedTokenSend): Map<String, StagedTokenSend>? {
        if (all[staged.chat]?.outcomeUnknown == true) return null
        return all + (staged.chat to staged)
    }

    /** The card that is still the transaction [txid], changed ([change] null: it goes); a newer
     *  card is never touched by an older send's answer. */
    fun updating(
        all: Map<String, StagedTokenSend>,
        txid: String,
        change: (StagedTokenSend) -> StagedTokenSend?,
    ): Map<String, StagedTokenSend> {
        val entry = all.entries.firstOrNull { it.value.prepared.txid == txid } ?: return all
        val changed = change(entry.value)
        return if (changed == null) all - entry.key else all + (entry.key to changed)
    }

    /** Whether a card's X is offered: never on one whose answer was lost, which may have gone (L2). */
    fun canDismiss(staged: StagedTokenSend, isSending: Boolean): Boolean = !isSending && !staged.outcomeUnknown

    /** Whether a gift's link waits instead of going into the composer (iOS 7612c310 `placeGiftLink`):
     *  something else holds it (a staged payment's memo, a kUSDT card, an edit), or a Send waits for its
     *  speed's estimate with the text it was tapped with (audit 2026-12-08-6 L9). */
    fun holdsGiftLink(isMemo: Boolean, editing: Boolean, cardHere: Boolean, sendWaitsForEstimate: Boolean): Boolean =
        isMemo || editing || cardHere || sendWaitsForEstimate

    /** Whether a gift's link that went into its own chat's draft should say so: another chat is on
     *  screen (iOS 7612c310, audit 2026-12-08-6 L5). */
    fun saysLinkWentToItsChat(chatOnScreen: String?, giftChat: String): Boolean =
        chatOnScreen != null && !chatOnScreen.equals(giftChat, ignoreCase = true)

    /** Whether a built transfer may be staged in [chat]: it pays that chat's person. */
    fun paysChat(prepared: KusdtTransfer.Prepared, chat: String): Boolean =
        prepared.recipient.equals(chat, ignoreCase = true)

    /** A gift's link put into the message field: after what's typed, on its own line (iOS
     *  `placeGiftLink`). */
    fun appendLink(typed: String, url: String): String {
        val trimmed = typed.trim()
        return if (trimmed.isEmpty()) url else "$trimmed\n$url"
    }

    /** What's typed, as the staged payment's memo: trimmed, at most [max] characters. */
    fun memo(text: String, max: Int): String = text.trim().take(max)

    /** After the staged payment went: the composer clears only when it still holds the memo that
     *  went; anything typed since stays (iOS audit 2026-12-08-2 L9). */
    fun clearsComposerAfterSend(composerText: String, sentMemo: String): Boolean =
        composerText.trim() == sentMemo.trim()
}
