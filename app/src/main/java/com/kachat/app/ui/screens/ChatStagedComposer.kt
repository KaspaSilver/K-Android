package com.kachat.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.services.tokens.KusdtTransfer
import com.kachat.app.services.tokens.TokenAmount
import com.kachat.app.ui.theme.IosActivityIndicator
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.StagedTokenSend
import com.kachat.app.viewmodels.TokenViewModel

// A 1:1 chat's composer with a payment waiting in it (iOS 7d3fc478, owner 2026-12-08): Send KAS's
// Review and Send > kUSDT's Review stage what they built in the message bubble as a card, over the
// text (a Kaspa payment's memo; text typed beside kUSDT goes after it as a message), and the Send
// arrow sends it. Its X takes it away and leaves the text.

private val StagedCardShape = RoundedCornerShape(14.dp)

/** The card's frame: as the iPhone's, a faint fill (`KPalette.subtleFill`, iOS 63daa3ed) with an accent outline. */
@Composable
private fun Modifier.stagedCardFrame(): Modifier = this
    .fillMaxWidth()
    .padding(bottom = 8.dp)
    .background(com.kachat.app.ui.theme.KPalette.subtleFill, StagedCardShape)
    .border(1.dp, KaspaTeal.copy(alpha = 0.4f), StagedCardShape)

/** The card's X, or a spinner while it goes out. */
@Composable
private fun StagedCardClose(isSending: Boolean, onCancel: () -> Unit) {
    if (isSending) {
        IosActivityIndicator(modifier = Modifier.size(18.dp))
    } else {
        IconButton(onClick = onCancel, modifier = Modifier.size(32.dp)) {
            Icon(
                Icons.Filled.Cancel,
                contentDescription = stringResource(R.string.cancel),
                tint = LocalAppColors.current.textSecondary,
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

/**
 * The Kaspa payment waiting in the composer (iOS 7d3fc478 `stagedPaymentCard`): its amount, where it
 * leaves from (and that its coins were picked), the Review's notes under it, and an X. A tap opens
 * UTXO Selection ([onPickCoins]; null for a quantum source, whose coins are never picked - then it
 * is no button for TalkBack either, audit 2026-12-08-2 L12).
 */
@Composable
internal fun StagedPaymentCard(
    amountSompi: Long,
    sourceTitle: String,
    coinsPicked: Boolean,
    isSending: Boolean,
    /** What the Review said before sending (iOS audit 2026-12-08 M8): each with whether it warns. */
    notes: List<Pair<String, Boolean>>,
    onPickCoins: (() -> Unit)?,
    onCancel: () -> Unit,
) {
    val colors = LocalAppColors.current
    val utxoSelection = stringResource(R.string.utxo_selection)
    Column(
        modifier = Modifier
            .stagedCardFrame()
            .then(
                if (onPickCoins != null && !isSending) Modifier.clickable(role = Role.Button, onClickLabel = utxoSelection, onClick = onPickCoins)
                else Modifier
            )
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(R.drawable.ic_kaspa_logo),
                contentDescription = null,
                modifier = Modifier.size(34.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "${KaspaUnit.plain(amountSompi)} ${KaspaUnit.symbol}",
                    color = colors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    buildString {
                        append(stringResource(R.string.from))
                        append(' ')
                        append(sourceTitle)
                        if (coinsPicked) {
                            append(" · ")
                            append(utxoSelection)
                        }
                    },
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            StagedCardClose(isSending, onCancel)
        }
        notes.forEach { (text, warns) ->
            Text(text, color = if (warns) colors.warning else colors.textSecondary, fontSize = 12.sp)
        }
    }
}

/**
 * The kUSDT waiting in the composer (iOS 7d3fc478 `stagedTokenCard`): its amount, where it leaves
 * from and the KAS that goes with it, read as one with who it goes to (iOS audit 2026-12-08-4 L5),
 * and an X of its own.
 */
@Composable
internal fun StagedTokenCard(
    staged: StagedTokenSend,
    recipientName: String,
    isSending: Boolean,
    tokenViewModel: TokenViewModel,
    onCancel: () -> Unit,
) {
    val colors = LocalAppColors.current
    val prepared = staged.prepared
    val holdingLabel = com.kachat.app.ui.screens.tokens.rememberHoldingLabel(prepared.holding, tokenViewModel)
    val amount = TokenAmount.amount(prepared.amount, staged.token)
    val detail = "${stringResource(R.string.from)} $holdingLabel · ${stringResource(R.string.token_goes_with_it)} ${KaspaUnit.amount(prepared.kasToRecipient)}"
    Row(
        modifier = Modifier.stagedCardFrame().padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        com.kachat.app.ui.screens.tokens.TokenIcon(staged.token, size = 34.dp)
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .semantics(mergeDescendants = true) { contentDescription = "$amount, $detail, $recipientName" },
        ) {
            Text(amount, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, color = colors.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        // no X on one whose answer was lost: it may have gone (iOS 7612c310, audit 2026-12-08-6 L2)
        if (isSending || com.kachat.app.util.ChatStaging.canDismiss(staged, isSending = false)) StagedCardClose(isSending, onCancel)
    }
}

/** What the Send arrow with kUSDT staged came to. */
internal sealed class StagedTokenResult {
    object Sent : StagedTokenResult()
    /** Nothing went; [message] says why. */
    data class NotSent(val message: String) : StagedTokenResult()
}

/**
 * The Send arrow with kUSDT staged (iOS 7d3fc478 `sendStagedToken`): the transfer goes - built
 * again first if the node refused it before ([StagedTokenSend.needsRebuild]) or it waited past two
 * minutes ([TokenViewModel.send]), never paying more than the card showed - and the chat [chat]
 * gets its bubble and notice ([TokenViewModel.send]'s `chatContact`). An answer that was lost keeps
 * the card to resend the very same transaction.
 */
internal suspend fun sendStagedToken(
    staged: StagedTokenSend,
    chat: String,
    tokenViewModel: TokenViewModel,
    chatViewModel: com.kachat.app.viewmodels.ChatViewModel,
    changedMessage: String,
    notConfirmedMessage: String,
    failedMessage: String,
): StagedTokenResult {
    var current = staged
    val builtTxid = staged.prepared.txid
    if (!current.outcomeUnknown && current.needsRebuild) {
        val built = current.prepared
        val rebuilt = tokenViewModel.prepare(built.holding, built.recipient, built.amount, built.recipientLabel).getOrElse { e ->
            return StagedTokenResult.NotSent(com.kachat.app.util.UserFacingError.message(e, failedMessage))
        }
        // only what the card showed: a costlier rebuild waits for a look
        if (KusdtTransfer.changedSinceReview(built, rebuilt)) {
            chatViewModel.updateStagedToken(builtTxid) { it.copy(prepared = rebuilt, needsRebuild = false) }
            return StagedTokenResult.NotSent(changedMessage)
        }
        current = current.copy(prepared = rebuilt, needsRebuild = false)
        chatViewModel.updateStagedToken(builtTxid) { current }
    }
    val txid = current.prepared.txid
    return when (
        val outcome = tokenViewModel.send(
            reviewed = current.prepared,
            outcomeUnknown = current.outcomeUnknown,
            fromId = current.prepared.holding.id,
            recipient = current.prepared.recipient,
            amount = current.prepared.amount,
            chatContact = chat,
            token = current.token,
        )
    ) {
        is TokenViewModel.SendOutcome.Sent -> {
            chatViewModel.clearStagedToken(txid)
            StagedTokenResult.Sent
        }
        is TokenViewModel.SendOutcome.NotConfirmed -> {
            // it may have landed: Send goes again with this same transaction
            chatViewModel.updateStagedToken(txid) { it.copy(prepared = outcome.prepared, outcomeUnknown = true) }
            StagedTokenResult.NotSent(notConfirmedMessage)
        }
        is TokenViewModel.SendOutcome.Changed -> {
            val rebuilt = outcome.rebuilt
            chatViewModel.updateStagedToken(txid) { if (rebuilt != null) it.copy(prepared = rebuilt, needsRebuild = false) else it.copy(needsRebuild = true) }
            StagedTokenResult.NotSent(changedMessage)
        }
        is TokenViewModel.SendOutcome.Failed -> {
            // a coin it spends may have gone to another send meanwhile: built again on the next
            // Send, never paying more (iOS audit 2026-12-08-5 L2)
            chatViewModel.updateStagedToken(txid) { stagedNow ->
                val rebuilt = outcome.rebuilt
                if (rebuilt != null) stagedNow.copy(prepared = rebuilt) else stagedNow.copy(needsRebuild = true)
            }
            StagedTokenResult.NotSent(outcome.message)
        }
    }
}
