package com.kachat.app.ui.screens

import com.kachat.app.R
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.Image
import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AlternateEmail
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.WavingHand
import androidx.compose.material.icons.outlined.Badge
import androidx.compose.material.icons.outlined.IosShare
import androidx.compose.material.icons.outlined.MonetizationOn
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.kachat.app.services.covenants.KaspaGiftLinkRouter
import com.kachat.app.ui.theme.IosSymbols
import com.kachat.app.ui.theme.KPalette
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.viewmodels.ConnectionViewModel
import com.kachat.app.viewmodels.WalletViewModel

/**
 * The guide's steps (iOS 824a30bb, owner 2026-11-26): no Fund Your Chatting Address step ("5 Kaspa
 * lets you send around 2,500 messages" is on the fees step) and no Connect to a Node step (a
 * newcomer wouldn't know what it means, so K starts on the default node and the choice lives in
 * Settings > Connection Settings > Node). The last step shares the chatting address.
 */
private enum class WelcomeGuideStep {
    // no Welcome to K step (iOS a7670f6b, owner 2026-12-10): the guide opens on the language
    LANGUAGE, CURRENCY,
    /** A new account made from a gift or invite link (owner, 2026-12-05; iOS d866f750): the gift, to open, right after the
     *  currency (so its worth shows in it) and before How K Uses Kaspa. Only with such a link. */
    GIFT,
    FEES, ADDRESS_EXPLAINER,
    // no How Your Address Works follow-up step (iOS a7670f6b, owner 2026-12-10)
    SHARE_ADDRESS,
}

/**
 * A new account's onboarding run is on its way, from the moment the shell sends for it until the guide is up (iOS e15d1503
 * `WelcomeGuideView.isOnboardingRunPending`): read live by the gift link host, which could run first and take the link, and
 * the guide then skipped its gift or invite step.
 */
object WelcomeGuideRun {
    @Volatile
    var isOnboardingRunPending: Boolean = false
}

/**
 * The gift or invite link a new account came in with, taken from [KaspaGiftLinkRouter] for the guide's own step (iOS
 * d866f750 `giftLink`, `giftLeftUnopened`). Held for the process rather than the screen: picking a language recreates the
 * Activity and starts the guide again. Memory only, as the router's.
 */
private object WelcomeGuideGift {
    var link by mutableStateOf<KaspaGiftLinkRouter.Link?>(null)

    /** Left on the gift step without opening it: shown again once the guide is done, as any waiting link. */
    var leftUnopened by mutableStateOf(false)
}

// MARK: - Look (iOS 63daa3ed `GuideStyle`)

/** The globe's teal (the sign-in screen's), for the glow, the heroes and the cards' badges. */
private val GuideGlow = Color(0xFF6BEDCC)

/** The page: the sign-in screen's dark teal in Dark, white in Light. */
@Composable
private fun guidePage(): Color = if (LocalAppColors.current.isDark) Color(0xFF070D0E) else Color.White

/** Body text: near the title's colour, so it reads at a glance. */
@Composable
private fun guideBodyText(): Color = LocalAppColors.current.textPrimary.copy(alpha = 0.84f)

/**
 * First-run guided walkthrough shown automatically right after an account is added — whether
 * created or imported (see `WalletViewModel.pendingWelcomeGuide`) — and replayable any time from
 * the Profile screen. One screen driven by a step enum ([WelcomeGuideStep]).
 *
 * Bolder and easier to read (iOS 63daa3ed, owner 2026-12-10): a teal glow behind every step, the steps as dots at the top,
 * a big glowing icon, larger and brighter text, cards with their icon in a badge. No step scrolls but Language and
 * Currency ([GuideFitted] shrinks the icon first).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WelcomeGuideScreen(
    walletViewModel: WalletViewModel,
    connectionViewModel: ConnectionViewModel = hiltViewModel(),
    /**
     * Explicit presentation context, supplied by the presenter and NEVER inferred from persisted
     * markers (matches iOS): true only for auto-presented onboarding runs (create AND import,
     * including re-presentations of an interrupted run) — those are fully unskippable end to
     * end, from Language through Finish. Help replays leave this false and keep Skip and
     * back-dismiss.
     */
    isOnboardingRun: Boolean = false,
    onFinished: () -> Unit
) {
    var step by remember { mutableStateOf(WelcomeGuideStep.LANGUAGE) }
    val chattingAddress by walletViewModel.address.collectAsState()
    val justImportedWallet by walletViewModel.justImportedWallet.collectAsState()

    // Skip gating: an onboarding run is unskippable END TO END (top-bar Skip hidden and system back
    // swallowed until Finish); a replay skips any time.
    val canSkip = !isOnboardingRun
    androidx.activity.compose.BackHandler(enabled = !canSkip) {
        // Swallowed - onboarding runs must reach Finish.
    }

    // The gift or invite link this new account came with: the guide shows it itself, so nothing pops up over the guide or
    // after it (iOS d866f750 `takeGiftLink`; K Desktop needed a toast for that).
    val giftLink = if (isOnboardingRun) WelcomeGuideGift.link else null
    LaunchedEffect(isOnboardingRun) {
        if (!isOnboardingRun) return@LaunchedEffect
        // up: the guide takes the link from here (iOS e15d1503)
        WelcomeGuideRun.isOnboardingRunPending = false
        // no starter tips in the launch the guide ran in (iOS 63daa3ed `StarterTips.heldThisLaunch`)
        StarterTips.heldThisLaunch = true
        KaspaGiftLinkRouter.pending.collect { pending ->
            if (pending == null || WelcomeGuideGift.link != null || step.ordinal > WelcomeGuideStep.CURRENCY.ordinal) return@collect
            // asking for one is a chat: a wallet-only account is told once the guide is done (iOS 5.6)
            if (com.kachat.app.services.WalletOnly.isOn && pending is KaspaGiftLinkRouter.Link.Ask) return@collect
            // only the link taken here leaves the router: one stored meanwhile stays, never cleared unseen, and the one taken
            // never shows again after the guide (iOS 1e8a5e22, audit 2026-12-06 L14)
            if (!KaspaGiftLinkRouter.pending.compareAndSet(pending, null)) return@collect
            WelcomeGuideGift.leftUnopened = false
            WelcomeGuideGift.link = pending
        }
    }
    // The steps this run shows: the gift's only with a link (iOS d866f750 `order`). A wallet-only account's has nothing
    // about messages or the address to chat from (iOS 5.6).
    val walletOnly = com.kachat.app.services.WalletOnly.isOn
    val order = WelcomeGuideStep.entries.filter {
        (it != WelcomeGuideStep.GIFT || giftLink != null) && (!walletOnly || it.ordinal <= WelcomeGuideStep.GIFT.ordinal)
    }

    // One step back. Null on the first step (Language) so the shared button row renders Previous disabled there.
    val goBack: (() -> Unit)? = order.indexOf(step).let { at ->
        if (at <= 0) null else {
            { step = order[at - 1] }
        }
    }

    val sayHiContext = LocalContext.current.applicationContext
    // The guide's end: a gift left unopened on its step comes up again now, as a link waiting for the guide always did
    // (iOS d866f750 `finishGuide`).
    val finish: () -> Unit = {
        val held = WelcomeGuideGift.link
        if (isOnboardingRun && held != null) {
            // unless another link came in during the guide, which keeps its place (iOS b4ca4a7b)
            if (WelcomeGuideGift.leftUnopened) KaspaGiftLinkRouter.pending.compareAndSet(null, held)
            WelcomeGuideGift.link = null
            WelcomeGuideGift.leftUnopened = false
        }
        // an invite opened in the guide, whose Say Hi was tapped: their chat, now the guide is out of the way (iOS b4ca4a7b,
        // audit 2026-12-05-2 M14)
        val hi = com.kachat.app.services.covenants.InviteSayHi.pending
        com.kachat.app.services.covenants.InviteSayHi.pending = null
        onFinished()
        if (hi != null) {
            // after the guide has gone, whatever becomes of this screen (iOS: 0.9 s)
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(
                { openChatInKaChat(sayHiContext, hi) },
                900L,
            )
        }
    }

    /** The step after [current], or the end (iOS 5.6 `goOn`). */
    fun goOn(current: WelcomeGuideStep) {
        val at = order.indexOf(current)
        if (at < 0 || at + 1 >= order.size) {
            walletViewModel.clearOnboardingWizardPending()
            finish()
        } else step = order[at + 1]
    }

    Box(Modifier.fillMaxSize()) {
        GuideBackdrop()
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            // The bar: Skip only on replays (an onboarding run has no way out until Finish, back swallowed too), the steps
            // as dots in the middle (iOS 63daa3ed `progressDots`). Previous lives in the bottom bar next to Next.
            Box(
                Modifier.fillMaxWidth().statusBarsPadding().height(44.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (canSkip) {
                    SheetBarButton(
                        stringResource(R.string.skip),
                        onClick = onFinished,
                        modifier = Modifier.align(Alignment.CenterStart).padding(start = 12.dp),
                    )
                }
                GuideProgressDots(count = order.size, at = order.indexOf(step).coerceAtLeast(0))
            }
            Crossfade(
                targetState = step,
                animationSpec = tween(220),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                label = "welcomeGuideStep",
            ) { shown ->
                Box(Modifier.fillMaxSize()) {
                    when (shown) {
                        WelcomeGuideStep.LANGUAGE -> WelcomeGuideLanguageStep(
                            walletViewModel = walletViewModel,
                            onPrevious = goBack,
                            onNext = { step = WelcomeGuideStep.CURRENCY }
                        )
                        WelcomeGuideStep.CURRENCY -> WelcomeGuideCurrencyStep(
                            walletViewModel = walletViewModel,
                            onPrevious = goBack,
                            isLast = order.lastOrNull() == WelcomeGuideStep.CURRENCY,
                            onNext = { goOn(WelcomeGuideStep.CURRENCY) }
                        )
                        // The gift's own screen (iOS d866f750): its buttons go on with the guide instead of closing it.
                        WelcomeGuideStep.GIFT -> giftLink?.let { link ->
                            com.kachat.app.ui.screens.covenants.GiftOrInviteContent(
                                link = link,
                                walletViewModel = walletViewModel,
                                onClose = {},
                                onBusyChange = {},
                                onDone = { leftUnopened ->
                                    WelcomeGuideGift.leftUnopened = leftUnopened
                                    goOn(WelcomeGuideStep.GIFT)
                                },
                            )
                        }
                        WelcomeGuideStep.FEES -> WelcomeGuideFeesStep(
                            // "Change Chatting Address" is offered ONLY on import onboarding runs: a
                            // freshly created wallet has nothing but index 0, and a Help replay must never
                            // let the user re-pick an identity behind their existing conversations. It
                            // lived on the funding step until that step left (iOS 824a30bb).
                            walletViewModel = walletViewModel,
                            canChangeChattingAddress = isOnboardingRun && justImportedWallet,
                            onPrevious = goBack,
                            onNext = { step = WelcomeGuideStep.ADDRESS_EXPLAINER }
                        )
                        WelcomeGuideStep.ADDRESS_EXPLAINER -> WelcomeGuideAddressExplainerStep(
                            chattingAddress = chattingAddress,
                            onPrevious = goBack,
                            onNext = { step = WelcomeGuideStep.SHARE_ADDRESS }
                        )
                        // The guide's final step (iOS 824a30bb): share the chatting address so people
                        // can reach you.
                        WelcomeGuideStep.SHARE_ADDRESS -> WelcomeGuideShareStep(
                            chattingAddress = chattingAddress,
                            onPrevious = goBack,
                            onNext = {
                                // Reaching Finish is what completes an onboarding run — clear the
                                // persisted re-presentation marker (no-op on replays, which never set it).
                                walletViewModel.clearOnboardingWizardPending()
                                finish()
                            }
                        )
                    }
                }
            }
        }
    }
}

/** The page behind every step: dark teal (white in Light) with the globe's glow at the top (iOS 63daa3ed `GuideBackdrop`). */
@Composable
private fun GuideBackdrop() {
    val page = guidePage()
    BoxWithConstraints(Modifier.fillMaxSize().background(page)) {
        val widthPx = constraints.maxWidth.toFloat()
        val heightPx = constraints.maxHeight.toFloat()
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    colors = listOf(GuideGlow.copy(alpha = 0.20f), Color.Transparent),
                    center = Offset(widthPx * 0.5f, heightPx * 0.2f),
                    radius = (widthPx * 0.85f).coerceAtLeast(1f),
                )
            )
        )
    }
}

/** Where this step is among the run's steps, as dots (iOS 63daa3ed `progressDots`). */
@Composable
private fun GuideProgressDots(count: Int, at: Int) {
    val colors = LocalAppColors.current
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.clearAndSetSemantics {},
    ) {
        repeat(count) { index ->
            val width by animateDpAsState(
                if (index == at) 22.dp else 8.dp,
                spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow),
                label = "guideDot",
            )
            Box(
                Modifier
                    .size(width = width, height = 8.dp)
                    .clip(CircleShape)
                    .background(if (index <= at) KaspaTeal else colors.textPrimary.copy(alpha = 0.18f))
            )
        }
    }
}

/** A step's icon, big, in a glowing teal circle (iOS 63daa3ed `GuideHero`). */
@Composable
private fun GuideHero(icon: ImageVector, size: Dp) {
    val accent = KaspaTeal
    Box(
        Modifier.size(size + 34.dp).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.matchParentSize().clip(CircleShape).background(GuideGlow.copy(alpha = 0.10f)))
        Box(
            Modifier
                .size(size)
                .shadow(18.dp, CircleShape, clip = false, ambientColor = accent.copy(alpha = 0.6f), spotColor = accent.copy(alpha = 0.6f))
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(GuideGlow, accent))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = Color.Black, modifier = Modifier.size(size * 0.46f))
        }
    }
}

@Composable
private fun GuideTitle(text: String) {
    Text(
        text,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        fontWeight = FontWeight.Bold,
        color = LocalAppColors.current.textPrimary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
    )
}

@Composable
private fun GuideBody(text: String) {
    Text(
        text,
        fontSize = 17.sp,
        lineHeight = 25.sp,
        color = guideBodyText(),
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp),
    )
}

/** The cards of a step, 12 apart, 24 in from the edges. */
@Composable
private fun GuideCards(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        content = content,
    )
}

/** A point on a step: its icon in a glowing badge, a bold title and a short line under it (iOS 63daa3ed `guideCard`). */
@Composable
private fun GuideCard(icon: ImageVector, title: String, caption: String, address: String = "", @DrawableRes logo: Int? = null) {
    val colors = LocalAppColors.current
    val accent = KaspaTeal
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KPalette.cardBase)
            .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.20f), accent.copy(alpha = 0.03f))))
            .border(1.dp, accent.copy(alpha = 0.28f), shape)
            .semantics(mergeDescendants = true) {}
            .padding(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // `logo`: an image drawn in the badge's place (the Kaspa logo, iOS a7670f6b owner 2026-12-10)
        if (logo != null) {
            Image(
                painter = painterResource(logo),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .size(40.dp)
                    .shadow(6.dp, CircleShape, clip = false, ambientColor = accent.copy(alpha = 0.45f), spotColor = accent.copy(alpha = 0.45f)),
            )
        } else Box(
            Modifier
                .size(40.dp)
                .shadow(6.dp, CircleShape, clip = false, ambientColor = accent.copy(alpha = 0.45f), spotColor = accent.copy(alpha = 0.45f))
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(GuideGlow, accent))),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = Color.Black, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.textPrimary)
            if (address.isNotEmpty()) {
                MiddleEllipsisText(
                    address,
                    // the accent, not the fixed mint: it read on Light's white card (iOS 1c54aa68, audit 2026-12-10-6 UI1)
                    color = KaspaTeal,
                    fontSize = 13.sp,
                    fontFamily = FontFamily.Monospace,
                )
            }
            Text(caption, fontSize = 15.sp, lineHeight = 20.sp, color = guideBodyText())
        }
    }
}

/**
 * Every step fits the screen, with nothing to scroll (iOS 63daa3ed `fitted`, owner 2026-12-10): its big icon shrinks, then
 * goes, before anything would. Only past that (a small phone at a very large text size) does the step scroll, rather than
 * cut anything off. Centred in the space it has.
 */
@Composable
private fun GuideFitted(heroSize: Dp, modifier: Modifier = Modifier, content: @Composable (Dp?) -> Unit) {
    val scroll = rememberScrollState()
    SubcomposeLayout(modifier) { constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val probe = Constraints(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = Constraints.Infinity)
        val options: List<Dp?> = listOf(heroSize, minOf(heroSize, 64.dp), null)
        var chosen: List<Placeable>? = null
        for ((index, hero) in options.withIndex()) {
            val measured = subcompose("fit$index") { content(hero) }.map { it.measure(probe) }
            if ((measured.maxOfOrNull { it.height } ?: 0) <= height) {
                chosen = measured
                break
            }
        }
        val placeables = chosen ?: subcompose("scroll") {
            Column(Modifier.fillMaxSize().verticalScroll(scroll)) { content(null) }
        }.map { it.measure(Constraints(minWidth = width, maxWidth = width, minHeight = 0, maxHeight = height)) }
        layout(width, height) {
            placeables.forEach { it.place(0, ((height - it.height) / 2).coerceAtLeast(0)) }
        }
    }
}

/** A step: its hero, title and body, and what else it shows ([extra]), fitted above the fixed Previous / Next bar (iOS
 *  63daa3ed `scaffold`). */
@Composable
private fun GuideScaffold(
    icon: ImageVector,
    title: String,
    body: String,
    onPrevious: (() -> Unit)?,
    onNext: () -> Unit,
    heroSize: Dp = 104.dp,
    nextLabel: String = stringResource(R.string.next),
    extra: @Composable ColumnScope.() -> Unit = {},
) {
    Column(Modifier.fillMaxSize()) {
        GuideFitted(heroSize, Modifier.weight(1f).fillMaxWidth()) { hero ->
            Column(
                Modifier.fillMaxWidth().padding(vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                if (hero != null) GuideHero(icon, hero)
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    GuideTitle(title)
                    GuideBody(body)
                }
                extra()
            }
        }
        WelcomeGuideButtonRow(onPrevious = onPrevious, onNext = onNext, nextLabel = nextLabel)
    }
}

/**
 * The fixed two-button bar every guide step ends with: Previous on the left, Next (or Finish)
 * on the right, always in the exact same position so the guide can be tapped through without
 * chasing buttons (iOS 63daa3ed `guideBottomBar`). On the first step (Language) [onPrevious] is null and
 * Previous renders disabled and dimmed rather than vanishing, so Next never shifts.
 */
@Composable
private fun WelcomeGuideButtonRow(
    onPrevious: (() -> Unit)?,
    onNext: () -> Unit,
    nextLabel: String = stringResource(R.string.next),
) {
    val colors = LocalAppColors.current
    val accent = KaspaTeal
    val shape = RoundedCornerShape(16.dp)
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            Modifier
                .weight(1f)
                .heightIn(min = 54.dp)
                .alpha(if (onPrevious != null) 1f else 0.35f)
                .clip(shape)
                .background(colors.textPrimary.copy(alpha = 0.08f))
                .border(1.dp, KPalette.hairline, shape)
                .clickable(enabled = onPrevious != null, role = Role.Button) { onPrevious?.invoke() },
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.previous), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        }
        Box(
            Modifier
                .weight(1f)
                .heightIn(min = 54.dp)
                .shadow(10.dp, shape, clip = false, ambientColor = accent.copy(alpha = 0.5f), spotColor = accent.copy(alpha = 0.5f))
                .clip(shape)
                .background(Brush.verticalGradient(listOf(GuideGlow, accent)))
                .clickable(role = Role.Button, onClick = onNext),
            contentAlignment = Alignment.Center,
        ) {
            Text(nextLabel, color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/** A language or currency to pick: bigger, and the picked one lit in teal (iOS 63daa3ed `GuideChoiceRow`). */
@Composable
private fun GuideChoiceRow(title: String, isSelected: Boolean, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val accent = KaspaTeal
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(shape)
            .background(if (isSelected) accent.copy(alpha = 0.18f) else KPalette.cardBase)
            .border(if (isSelected) 1.5.dp else 1.dp, if (isSelected) accent else KPalette.hairline, shape)
            .clickable(onClick = onClick)
            .semantics { selected = isSelected }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            color = colors.textPrimary,
            fontSize = 17.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.weight(1f).padding(vertical = 12.dp)
        )
        Icon(
            if (isSelected) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (isSelected) accent else colors.textPrimary.copy(alpha = 0.25f),
            modifier = Modifier.size(24.dp)
        )
    }
}

/** Language and Currency: the two steps whose list scrolls (iOS 63daa3ed: every other step fits the screen). */
@Composable
private fun GuideListStep(
    icon: ImageVector,
    title: String,
    body: String,
    onPrevious: (() -> Unit)?,
    onNext: () -> Unit,
    /** Null: the button row's own (Next). */
    nextLabel: String? = null,
    rows: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(12.dp))
        GuideHero(icon, 80.dp)
        Spacer(Modifier.height(18.dp))
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            GuideTitle(title)
            GuideBody(body)
        }
        Spacer(Modifier.height(18.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            content = rows,
        )
        Spacer(Modifier.height(10.dp))
        if (nextLabel != null) WelcomeGuideButtonRow(onPrevious = onPrevious, onNext = onNext, nextLabel = nextLabel)
        else WelcomeGuideButtonRow(onPrevious = onPrevious, onNext = onNext)
    }
}

/**
 * Picking a language here applies it immediately via [applyAppLanguage], which recreates the
 * Activity (see [applyAppLanguage]'s doc). [WalletViewModel.markPendingWelcomeGuide] is re-armed
 * first so the guide automatically restarts from the beginning - this time actually rendered in
 * the new language - once the recreated Activity's `MainShell` observes the flag again.
 */
@Composable
private fun WelcomeGuideLanguageStep(walletViewModel: WalletViewModel, onPrevious: (() -> Unit)?, onNext: () -> Unit) {
    val current = currentAppLanguage()
    GuideListStep(
        icon = IosSymbols.Globe, // iOS "globe"
        title = stringResource(R.string.choose_your_language),
        body = stringResource(R.string.select_the_language_youd_like_to),
        onPrevious = onPrevious,
        onNext = onNext,
    ) {
        AppLanguage.entries.forEach { language ->
            GuideChoiceRow(
                title = if (language == AppLanguage.SYSTEM) stringResource(R.string.system_default) else language.displayName,
                isSelected = current == language,
            ) {
                // No-op re-tap of the already-active language (most commonly "System",
                // the pre-checked top row) must not re-arm the restart flag below:
                // setApplicationLocales() only recreates the Activity on an actual
                // locale change, so with no change this composable never gets torn
                // down to consume the flag itself - it would loop this same still-alive
                // MainShell back to a fresh "welcome_guide" destination on every tap,
                // resetting the wizard to its first step with no way to progress past here.
                if (language != current) {
                    walletViewModel.markPendingWelcomeGuide()
                    applyAppLanguage(language)
                }
            }
        }
    }
}

/**
 * Only affects Portfolio's live KAS price/value display (see `CoinGeckoApi`/`PortfolioRepository`)
 * - unlike language, this takes effect immediately with no Activity recreation, so the guide
 * simply continues to Fees on tap with no restart/reload concern.
 */
@Composable
private fun WelcomeGuideCurrencyStep(
    walletViewModel: WalletViewModel,
    onPrevious: (() -> Unit)?,
    onNext: () -> Unit,
    /** The guide's last step (a wallet-only account's, iOS 5.6): Finish, not Next. */
    isLast: Boolean = false,
) {
    val currencyCode by walletViewModel.currency.collectAsState()
    val current = AppCurrency.fromCode(currencyCode)
    GuideListStep(
        icon = IosSymbols.DollarsignCircle, // iOS "dollarsign.circle"
        title = stringResource(R.string.choose_your_currency),
        body = stringResource(R.string.select_the_currency_youd_like_prices),
        onPrevious = onPrevious,
        onNext = onNext,
        nextLabel = if (isLast) stringResource(R.string.finish) else null,
    ) {
        AppCurrency.entries.forEach { currency ->
            GuideChoiceRow(title = currency.displayName, isSelected = current == currency) {
                if (current != currency) walletViewModel.setCurrency(currency.code)
            }
        }
    }
}

/**
 * How K Uses Kaspa (iOS 63daa3ed: three short cards in place of one long paragraph, owner 2026-12-10), and on an import's
 * onboarding run, Change Chatting Address (an imported seed may hold its real identity at a nonzero index). The picker
 * takes over the step while open and pops back here on Back or after a switch.
 */
@Composable
private fun WelcomeGuideFeesStep(
    walletViewModel: WalletViewModel,
    canChangeChattingAddress: Boolean,
    onPrevious: (() -> Unit)?,
    onNext: () -> Unit
) {
    var showChattingAddressPicker by remember { mutableStateOf(false) }
    if (showChattingAddressPicker) {
        ChattingAddressPickerScreen(
            walletViewModel = walletViewModel,
            onBack = { showChattingAddressPicker = false },
            onSwitched = { showChattingAddressPicker = false }
        )
        return
    }
    GuideScaffold(
        icon = IosSymbols.Network, // iOS "network"
        title = stringResource(R.string.how_kachat_uses_kaspa),
        body = stringResource(R.string.tips63_fees_body),
        onPrevious = onPrevious,
        onNext = onNext,
    ) {
        GuideCards {
            GuideCard(
                icon = IosSymbols.PaperplaneFill,
                title = stringResource(R.string.tips63_fee_tiny_title),
                caption = stringResource(R.string.tips63_fee_tiny_caption),
            )
            GuideCard(
                icon = IosSymbols.ShieldLefthalfFilled,
                title = stringResource(R.string.tips63_fee_secure_title),
                caption = stringResource(R.string.tips63_fee_secure_caption),
            )
            GuideCard(
                icon = Icons.Filled.Bolt,
                logo = R.drawable.ic_kaspa_logo,
                title = stringResource(R.string.tips63_fee_little_title),
                caption = stringResource(R.string.tips63_fee_little_caption),
            )
        }
        if (canChangeChattingAddress) {
            Row(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) {
                        walletViewModel.resetChattingAddressScan()
                        showChattingAddressPicker = true
                    }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // iOS Label(systemImage: "person.text.rectangle")
                Icon(IosSymbols.PersonTextRectangle, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.change_chatting_address), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Your Chatting Address (iOS 63daa3ed two cards; a7670f6b dropped the follow-up step). */
@Composable
private fun WelcomeGuideAddressExplainerStep(chattingAddress: String?, onPrevious: (() -> Unit)?, onNext: () -> Unit) {
    GuideScaffold(
        icon = IosSymbols.PersonTextRectangleFill, // iOS "person.text.rectangle.fill"
        title = com.kachat.app.services.accountString(R.string.welcome_your_chatting_address),
        body = stringResource(R.string.welcome_chatting_address_phone_number),
        onPrevious = onPrevious,
        onNext = onNext,
    ) {
        GuideCards {
            GuideCard(
                icon = IosSymbols.BubbleLeftAndBubbleRightFill,
                title = stringResource(R.string.welcome_how_people_reach_you),
                address = chattingAddress.orEmpty(),
                caption = stringResource(R.string.welcome_how_people_reach_you_caption),
            )
            // a username makes the address easy to find (iOS 824a30bb)
            GuideCard(
                icon = Icons.Filled.AlternateEmail,
                title = stringResource(R.string.welcome2_get_username),
                caption = stringResource(R.string.welcome2_get_username_caption),
            )
        }
    }
}

/**
 * Share Your Chatting Address, the guide's last step (iOS 824a30bb `shareAddressStep`, restyled 63daa3ed): its QR, the
 * address, Share (the system share sheet) and Copy Share Link, as Profile's Share Profile has them (the same link), then
 * Finish. A small hero, so the QR, the address and its buttons fit above the bar.
 */
@Composable
private fun WelcomeGuideShareStep(chattingAddress: String?, onPrevious: (() -> Unit)?, onNext: () -> Unit) {
    val colors = LocalAppColors.current
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    val haptic = com.kachat.app.util.rememberHaptics()
    val address = chattingAddress.orEmpty()
    val shareUrl = remember(address) { if (address.isEmpty()) null else KaChatLink.profileWebUrl(address) }
    val accent = KaspaTeal
    GuideScaffold(
        icon = IosSymbols.SquareAndArrowUp, // iOS "square.and.arrow.up"
        heroSize = 64.dp,
        title = stringResource(R.string.welcome2_share_title),
        body = stringResource(R.string.welcome2_share_body),
        nextLabel = stringResource(R.string.finish),
        onPrevious = onPrevious,
        onNext = onNext,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (address.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .shadow(16.dp, RoundedCornerShape(20.dp), clip = false,
                            ambientColor = GuideGlow.copy(alpha = 0.35f), spotColor = GuideGlow.copy(alpha = 0.35f))
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White)
                        // an edge, so the white card shows on Light's white page (iOS 1c54aa68, audit 2026-12-10-6 L10)
                        .border(1.dp, com.kachat.app.ui.theme.KPalette.hairline, RoundedCornerShape(20.dp))
                        .padding(12.dp)
                        .size(168.dp),
                ) {
                    androidx.compose.foundation.Image(
                        painter = rememberQrBitmapPainter(address),
                        contentDescription = stringResource(R.string.qr_code),
                        modifier = Modifier.size(168.dp),
                    )
                }
                Text(
                    address,
                    fontSize = 15.sp,
                    fontFamily = FontFamily.Monospace,
                    color = colors.textPrimary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 24.dp)
                )
            }
            if (shareUrl != null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(CircleShape)
                            .background(accent)
                            .clickable(role = Role.Button) {
                                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(android.content.Intent.EXTRA_TEXT, shareUrl)
                                }
                                runCatching { context.startActivity(android.content.Intent.createChooser(send, null)) }
                            },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(IosSymbols.SquareAndArrowUp, contentDescription = null, tint = Color.Black, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.share), color = Color.Black, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(44.dp)
                            .clip(CircleShape)
                            .background(accent.copy(alpha = 0.15f))
                            .clickable(role = Role.Button) {
                                clipboardManager.setText(AnnotatedString(shareUrl))
                                haptic(com.kachat.app.util.IosHaptic.SUCCESS)
                                IosToasts.show(context.getString(R.string.share_link_copied))
                            },
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(IosSymbols.Link, contentDescription = null, tint = accent, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.copy_share_link), color = accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
    }
}
