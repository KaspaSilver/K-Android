package com.kachat.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.kachat.app.R
import com.kachat.app.services.NodeAnswerWatch
import com.kachat.app.services.covenants.GiftAskLink
import com.kachat.app.services.covenants.KaspaGiftLink
import com.kachat.app.services.covenants.KaspaGiftState
import com.kachat.app.services.invites.InviteLink
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.rememberHaptics
import com.kachat.app.viewmodels.InviteViewModel
import com.kachat.app.viewmodels.KaspaGiftViewModel
import kotlinx.coroutines.CancellationException

/**
 * The look every covenant link in a post shares (iOS 217f59ed `KaPostCovenantCard`, owner 2026-12-09: gift, invite and
 * referral links are native cards, as an arcade challenge is): the kind's icon with the person's picture on it, what it
 * is, a line or two, and one button. A tap anywhere does what the button says.
 */
@Composable
internal fun KaPostCovenantCard(
    icon: ImageVector,
    /** Whose picture sits on the icon: the giver, the inviter, the one asking. Null for your own. */
    person: String?,
    eyebrow: String,
    title: String,
    detail: String?,
    button: String,
    /** The accent pill; off, a grey one (Opened, Expired). */
    buttonIsLive: Boolean,
    /** Off in the composer: a preview, its button does nothing there (iOS `removablePreview`). */
    interactive: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KaspaTeal.copy(alpha = 0.08f))
            .border(1.dp, KaspaTeal.copy(alpha = 0.35f), shape)
            .then(
                if (interactive) Modifier.clickable(role = Role.Button) {
                    haptic(IosHaptic.IMPACT_LIGHT)
                    onClick()
                } else Modifier
            )
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp)) {
            Box(
                Modifier.size(40.dp).background(KaspaTeal.copy(alpha = 0.15f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
            }
            if (person != null) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 4.dp, y = 4.dp)
                        .size(24.dp)
                        .background(colors.background, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    ContactAvatar(imageUrl = null, fallbackText = "", size = 20.dp, address = person)
                }
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(eyebrow.uppercase(), color = KaspaTeal, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Text(
                title, color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (detail != null) {
                Text(detail, color = colors.textSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(
            button,
            // black on the accent, the rule in both themes (iOS 1c54aa68, audit 2026-12-10-6 UI)
            color = if (buttonIsLive) Color.Black else colors.textSecondary,
            fontSize = 15.sp,
            fontWeight = if (buttonIsLive) FontWeight.Bold else FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .background(if (buttonIsLive) KaspaTeal else colors.textSecondary.copy(alpha = 0.18f), CircleShape)
                .padding(horizontal = if (buttonIsLive) 16.dp else 14.dp, vertical = 8.dp),
        )
    }
}

/** Who a card names (iOS 217f59ed `KaPostCovenantCard.name`): the post's own name for its author when it's them, else
 *  your name for them or their username once confirmed. */
private suspend fun covenantPersonName(
    address: String,
    author: String?,
    authorName: String?,
    lookUp: suspend (String) -> String?,
): String? {
    if (author != null && address.equals(author, ignoreCase = true) && !authorName.isNullOrEmpty()) return authorName
    return try {
        lookUp(address)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}

@Composable
private fun checkingLine(): String {
    // "Checking…", or that no Kaspa node answers (iOS `NodeAnswerWatch.checking`)
    val noNode by NodeAnswerWatch.noNode.collectAsState()
    return stringResource(if (noNode) R.string.a7dchat2_no_node_answered else R.string.indexer_status_checking)
}

/**
 * A gift link in a post (iOS 217f59ed `KaPostGiftCard`, owner 2026-12-09): who gave it, whether it's still there (read
 * from the node as the gift's screen reads it, each time the card shows) and Open. The amount stays a surprise for
 * anyone but the giver, as on the gift's screen. [author] and [authorName]: the post's author and the name the feed
 * shows for them, so a giver who posted their own gift is named the same. Null in the composer.
 */
@Composable
internal fun KaPostGiftCard(
    link: KaspaGiftLink,
    author: String? = null,
    authorName: String? = null,
    /** Off in the composer: a preview of how the post will look. */
    interactive: Boolean = true,
    viewModel: KaspaGiftViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val manager = viewModel.manager
    val address = link.gift.address
    val giver = link.gift.senderAddress
    val states by manager.states.collectAsState()
    val openedHereSet by manager.openedHere.collectAsState()
    val state = states[address] ?: KaspaGiftState.Unknown
    val isOwn = remember(link) { manager.isOwn(link) }
    val openedHere = address in openedHereSet
    var giverName by remember(giver, authorName) { mutableStateOf<String?>(null) }
    LaunchedEffect(address, authorName) {
        if (address.isEmpty()) return@LaunchedEffect
        if (!isOwn) giverName = covenantPersonName(giver, author, authorName) { viewModel.giverName(it) }
        if (state.isOver) return@LaunchedEffect
        // at most once a minute per address, not each time it scrolls into view (iOS 1c54aa68, audit 2026-12-10 L3)
        PostCardRefreshThrottle.refresh(address) { manager.refresh(link.gift) }
    }
    val checking = checkingLine()
    val firstToOpen = stringResource(R.string.linksbb_first_to_open_gets_it)
    val stateLine: String? = when (state) {
        is KaspaGiftState.Opened -> stringResource(if (openedHere) com.kachat.app.services.WalletOnly.word(R.string.covuibb_its_yours) else R.string.covuibb_already_opened)
        is KaspaGiftState.Returned -> stringResource(R.string.covuibb_not_opened_in_time)
        KaspaGiftState.Unknown -> checking
        KaspaGiftState.Empty -> stringResource(R.string.covuibb_still_on_its_way)
        is KaspaGiftState.Waiting -> if (isOwn) stringResource(R.string.covuibb_own_link) else null
    }
    val fromLine = giverName?.let { stringResource(R.string.pr_from_name, it) }
    // who gave it on top (the amount for your own), what's become of it under that
    val title = when {
        state is KaspaGiftState.Waiting && isOwn -> "${KaspaUnit.plain(state.amount)} ${KaspaUnit.symbol}"
        fromLine != null -> fromLine
        else -> if (state.isOver) stateLine.orEmpty() else firstToOpen
    }
    val detail = when {
        state is KaspaGiftState.Waiting && isOwn -> stateLine
        fromLine != null -> stateLine ?: firstToOpen
        else -> if (state.isOver) null else stateLine
    }
    KaPostCovenantCard(
        icon = com.kachat.app.ui.theme.IosSymbols.GiftFill,
        person = if (isOwn) null else giver,
        eyebrow = stringResource(R.string.linksbb_kaspa_gift),
        title = title,
        detail = detail,
        button = stringResource(
            when {
                state is KaspaGiftState.Returned -> R.string.kn_status_expired
                state is KaspaGiftState.Opened -> R.string.covuibb_opened
                isOwn -> R.string.pr_card_view
                else -> R.string.kp55_open
            }
        ),
        buttonIsLive = !state.isOver,
        interactive = interactive,
        onClick = { openKaChatLink(context, KaChatLinkRef.Gift(link)) },
    )
}

/**
 * An invite link in a post (iOS 217f59ed `KaPostInviteCard`, owner 2026-12-09): who it's from, whether it's still there
 * (read as the invite's screen reads it) and Open. Its 0.2 KAS is the same for everyone, so nothing is hidden.
 */
@Composable
internal fun KaPostInviteCard(
    link: InviteLink,
    author: String? = null,
    authorName: String? = null,
    /** Off in the composer: a preview of how the post will look. */
    interactive: Boolean = true,
    viewModel: InviteViewModel = hiltViewModel(),
    giftViewModel: KaspaGiftViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val manager = viewModel.manager
    val address = link.address.orEmpty()
    val inviter = link.inviterAddress
    // read again when anything the manager knows changes
    val states by manager.states.collectAsState()
    val openedHereSet by manager.openedHere.collectAsState()
    val state = remember(states, address) { manager.state(address) }
    val isOwn = remember(link) { manager.isOwn(link) }
    val openedHere = address in openedHereSet
    var inviterName by remember(inviter, authorName) { mutableStateOf<String?>(null) }
    LaunchedEffect(address, authorName) {
        if (address.isEmpty()) return@LaunchedEffect
        inviterName = covenantPersonName(inviter, author, authorName) { giftViewModel.giverName(it) }
        if (state.isOver) return@LaunchedEffect
        PostCardRefreshThrottle.refresh(address) { manager.refresh(link) }
    }
    val checking = checkingLine()
    val forSomeoneNew = stringResource(R.string.inv7e_for_someone_new)
    val stateLine: String? = when (state) {
        is KaspaGiftState.Opened -> stringResource(if (openedHere) com.kachat.app.services.WalletOnly.word(R.string.covuibb_its_yours) else R.string.invui7e_already_opened)
        is KaspaGiftState.Returned -> stringResource(R.string.invui7e_went_back)
        KaspaGiftState.Unknown -> checking
        KaspaGiftState.Empty -> stringResource(R.string.invui7e_still_on_its_way)
        is KaspaGiftState.Waiting -> null
    }
    val fromLine = inviterName?.let { stringResource(R.string.pr_from_name, it) }
    val ownLine = stringResource(R.string.inv7e_own_invite)
    val title = when {
        isOwn && !state.isOver -> ownLine
        fromLine != null -> fromLine
        else -> if (state.isOver) stateLine.orEmpty() else forSomeoneNew
    }
    val detail = when {
        isOwn && !state.isOver -> null
        fromLine != null -> stateLine ?: forSomeoneNew
        else -> if (state.isOver) null else stateLine
    }
    KaPostCovenantCard(
        icon = Icons.Default.Email,
        person = if (isOwn) null else inviter,
        eyebrow = stringResource(R.string.inv7e_invite_to_k),
        title = title,
        detail = detail,
        button = stringResource(
            when {
                state is KaspaGiftState.Returned -> R.string.kn_status_expired
                state is KaspaGiftState.Opened -> R.string.covuibb_opened
                isOwn -> R.string.pr_card_view
                else -> R.string.kp55_open
            }
        ),
        buttonIsLive = !state.isOver,
        interactive = interactive,
        onClick = { openKaChatLink(context, KaChatLinkRef.Invite(link)) },
    )
}

/**
 * A referral (gift request) link in a post (iOS 217f59ed `KaPostGiftAskCard`, owner 2026-12-09): whose it is and Ask
 * for a Gift. Nothing is read: the link never runs out, and what its pot holds is the owner's business.
 */
@Composable
internal fun KaPostGiftAskCard(
    link: GiftAskLink,
    author: String? = null,
    authorName: String? = null,
    /** Off in the composer: a preview of how the post will look. */
    interactive: Boolean = true,
    walletViewModel: com.kachat.app.viewmodels.WalletViewModel = hiltViewModel(),
    giftViewModel: KaspaGiftViewModel = hiltViewModel(),
) {
    val context = LocalContext.current
    val me by walletViewModel.address.collectAsState()
    val isOwn = me?.equals(link.address, ignoreCase = true) == true
    var name by remember(link.address, authorName) { mutableStateOf<String?>(null) }
    LaunchedEffect(link.address, authorName) {
        name = covenantPersonName(link.address, author, authorName) { giftViewModel.giverName(it) }
    }
    KaPostCovenantCard(
        // Profile's Referral Link symbol (iOS 289a5fed)
        icon = Icons.Filled.Link,
        person = if (isOwn) null else link.address,
        eyebrow = stringResource(R.string.grui_b4_link_label),
        // whose it is, as K names them (iOS `ContactsManager.displayName`)
        title = name ?: com.kachat.app.models.addressDisplayName(link.address),
        detail = stringResource(R.string.grui_b4_card_sub),
        button = stringResource(if (isOwn) R.string.pr_card_view else R.string.grui_b4_ask_for_gift),
        buttonIsLive = true,
        interactive = interactive,
        onClick = { openKaChatLink(context, KaChatLinkRef.GiftAsk(link)) },
    )
}

/**
 * A gift or invite card in a post asks the network at most once a minute per address, not each time it scrolls into view;
 * between asks it shows the manager's last known state. A second card for the same link waits for the read under way
 * (iOS 1c54aa68 `PostCardRefreshThrottle`, audits 2026-12-10 L3, 2026-12-10-2 L4).
 */
internal object PostCardRefreshThrottle {
    private const val SPACING_MS = 60_000L
    private val lastAsked = HashMap<String, Long>()
    private val inFlight = HashMap<String, kotlinx.coroutines.Deferred<Unit>>()

    suspend fun refresh(address: String, read: suspend () -> Unit) {
        var mine: kotlinx.coroutines.CompletableDeferred<Unit>? = null
        val running: kotlinx.coroutines.Deferred<Unit>? = synchronized(this) {
            inFlight[address] ?: run {
                if (!mayRefresh(address, System.currentTimeMillis())) return
                mine = kotlinx.coroutines.CompletableDeferred<Unit>().also { inFlight[address] = it }
                null
            }
        }
        if (running != null) {
            running.await()
            return
        }
        val own = mine ?: return
        try {
            read()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        } finally {
            synchronized(this) { inFlight.remove(address) }
            own.complete(Unit)
        }
    }

    /** Whether a minute passed since [address] was last asked about; noted as asked when it did. Called locked. */
    private fun mayRefresh(address: String, now: Long): Boolean {
        val last = lastAsked[address]
        if (last != null && now - last < SPACING_MS) return false
        if (lastAsked.size > 500) lastAsked.entries.removeAll { now - it.value >= SPACING_MS }
        lastAsked[address] = now
        return true
    }
}
