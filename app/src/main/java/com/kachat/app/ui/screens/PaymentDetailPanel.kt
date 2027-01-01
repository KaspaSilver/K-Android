package com.kachat.app.ui.screens

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import com.kachat.app.R
import com.kachat.app.models.KaspaExplorer
import com.kachat.app.models.MessageEntity
import com.kachat.app.models.addressDisplayName
import com.kachat.app.services.AccountKind
import com.kachat.app.services.KaPostTipLedger
import com.kachat.app.services.SlowSends
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelQuestion
import com.kachat.app.ui.screens.tokens.paymentCardToken
import com.kachat.app.ui.theme.IosSymbols
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.OwnChatPayments
import com.kachat.app.util.PaymentDisplayText
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** What can be done with a tapped payment, in order; Close is last. */
internal enum class PaymentChoice {
    RAISE_FEE, VIEW_POST, EXPLORER, SEND_MESSAGE, COPY_ID, CLOSE;

    companion object {
        /** [hasPosts]: no Posts on a Chat Only account. */
        fun of(isTip: Boolean, isOnChain: Boolean, isSlow: Boolean, hasPosts: Boolean, hasOtherSide: Boolean): List<PaymentChoice> = buildList {
            if (isSlow) add(RAISE_FEE)
            if (isTip && hasPosts) add(VIEW_POST)
            if (isOnChain) add(EXPLORER)
            if (isTip && hasOtherSide) add(SEND_MESSAGE)
            if (isOnChain) add(COPY_ID)
            add(CLOSE)
        }
    }
}

/**
 * A tapped payment bubble, in the app's pop-up (iOS 12f86a71 `tappedPayment`, owner 2027-01-01; a half sheet before, and a tip
 * opened its post at once): what moved, and what can be done with it. One still waiting to go on chain has no transaction
 * yet, so it says so. [message] null: none.
 */
@Composable
internal fun PaymentDetailPanel(message: MessageEntity?, explorer: KaspaExplorer, onDone: () -> Unit) {
    // the chat's: gone with it, so a slow answer opens nothing over wherever you went
    val scope = rememberCoroutineScope()
    if (message == null) return
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    val isSent = message.direction == "sent"
    // "From: <address>" is K's own line only in Your Address, as on its card
    val split = remember(message) {
        if (message.contactId.equals(message.walletAddress, ignoreCase = true)) OwnChatPayments.splitCounterparty(message.plaintextBody) else null
    }
    val parts = remember(message) { parsePaymentCardParts(split?.first ?: message.plaintextBody) }
    val otherSide = split?.second.takeIf { parts != null }
    val token = remember(message) { paymentCardToken(message.plaintextBody) }
    val tipsRead by KaPostTipLedger.revision.collectAsState()
    val tippedPost = remember(message, tipsRead) { if (token == null) KaPostTipLedger.postId(context, message.id) else null }
    val isOnChain = !message.id.startsWith("pending_") && message.deliveryStatus != "pending" && message.deliveryStatus != "failed"
    // out, and not in a block yet (iOS 47463893 `SlowSends.peek`, owner 2026-12-17)
    val slow = remember(message) { SlowSends.shared?.peek(message.id)?.takeIf { System.currentTimeMillis() - it.startedAtMs > 10_000L } }

    val title = stringResource(
        when {
            tippedPost != null -> if (isSent) R.string.sent_tip else R.string.received_tip
            isSent -> R.string.sent
            else -> R.string.payment_received
        }
    )
    val note = buildList {
        otherSide?.let { add(stringResource(if (isSent) R.string.a56chats_payment_to else R.string.a56chats_payment_from, addressDisplayName(it))) }
        if (parts == null) add(PaymentDisplayText.paymentDisplayText(message.plaintextBody.orEmpty())) else parts.second?.let(::add)
        add(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(message.blockTimestamp)))
        if (!isOnChain) add(stringResource(R.string.payment_not_on_chain_yet))
    }.joinToString("\n")
    val copied = stringResource(R.string.transaction_id_copied)
    val unreachable = stringResource(R.string.vault56_couldnt_reach)

    /** The chat with whoever a tip is from, or went to. A tip can be paid from any address of the tipper's, and only their
     *  Chatting Address has a chat: the one whose key signed the tip. */
    fun openTipChat() {
        // one you sent went to the poster's Chatting Address
        if (isSent) {
            otherSide?.let { ProfileDeepLink.request(it, openChat = true) }
            return
        }
        scope.launch {
            val tipper = KaPostTipLedger.tipperAddress(context, message.id)
            if (tipper != null) ProfileDeepLink.request(tipper, openChat = true) else IosToasts.error(unreachable)
        }
    }

    val choices = PaymentChoice.of(
        isTip = tippedPost != null, isOnChain = isOnChain, isSlow = slow != null,
        hasPosts = AccountKind.isWhole, hasOtherSide = otherSide != null,
    ).map { choice ->
        when (choice) {
            PaymentChoice.RAISE_FEE -> FloatingActionItem(
                stringResource(R.string.slow_send_raise_the_fee), IosSymbols.Hourglass,
                hint = stringResource(R.string.slow_send_row_subtitle), showsHint = true,
            ) { slow?.let { SlowSendRoute.open(it.id) } }
            PaymentChoice.VIEW_POST -> FloatingActionItem(stringResource(R.string.s57_view_post), IosSymbols.TextBubble) {
                tippedPost?.let { openKaChatLink(context, KaChatLinkRef.KaPost(txId = it), fromChat = true) }
            }
            PaymentChoice.EXPLORER -> FloatingActionItem(stringResource(R.string.view_in_explorer), Icons.Outlined.Explore) {
                uriHandler.openUri(explorer.txUrl(message.id))
            }
            PaymentChoice.SEND_MESSAGE -> FloatingActionItem(stringResource(R.string.s57_send_message), IosSymbols.BubbleLeft) { openTipChat() }
            PaymentChoice.COPY_ID -> FloatingActionItem(stringResource(R.string.copy_transaction_id), Icons.Default.ContentCopy) {
                clipboard.setText(AnnotatedString(message.id))
                IosToasts.show(copied)
            }
            PaymentChoice.CLOSE -> FloatingActionItem(stringResource(R.string.close), Icons.Default.Close, startsGroup = true)
        }
    }
    PanelQuestion(
        question = PanelMenu.Question(
            title, note, amount = parts?.let { "${it.first} ${token?.symbol ?: KaspaUnit.symbol}" }.orEmpty(),
        ),
        choices = choices,
        onDone = onDone,
    )
}
