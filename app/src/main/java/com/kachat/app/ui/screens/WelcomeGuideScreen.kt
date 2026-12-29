package com.kachat.app.ui.screens

import com.kachat.app.R
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.Crossfade
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.RadioButtonUnchecked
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.services.covenants.KaspaGiftLinkRouter
import com.kachat.app.ui.theme.IosSymbols
import com.kachat.app.ui.theme.KPalette
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.viewmodels.WalletViewModel

/**
 * The guide's steps, only these (iOS f4e704f4, owner 2026-12-25): the language, the currency, and for an account made from a
 * gift or invite link the gift itself; then straight into K. How K uses Kaspa, Your Chatting Address, choosing another one and
 * sharing it were steps until then.
 */
private enum class WelcomeGuideStep {
    LANGUAGE, CURRENCY,
    /** A new account made from a gift or invite link (owner, 2026-12-05; iOS d866f750): the gift, to open, right after the
     *  currency (so its worth shows in it). Only with such a link. */
    GIFT,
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

/** The globe's teal (the sign-in screen's), for the glow, the heroes and the buttons. */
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
 * a big glowing icon, larger and brighter text.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WelcomeGuideScreen(
    walletViewModel: WalletViewModel,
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
    // The steps this run shows: the gift's only with a link (iOS d866f750 `order`).
    val order = WelcomeGuideStep.entries.filter { it != WelcomeGuideStep.GIFT || giftLink != null }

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
        // iOS leaves no single word on the last line
        style = androidx.compose.material3.LocalTextStyle.current.copy(lineBreak = androidx.compose.ui.text.style.LineBreak.Heading),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 28.dp),
    )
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

/** Text sizes from here up are the accessibility ones: the steps go without their picture. */
private const val GUIDE_LARGE_TEXT = 1.5f

/** Language and Currency: a list that scrolls, between the title and the fixed bar. */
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
        // at the largest text sizes its room goes to the words, so Next stays on screen (iOS 3404f8b7)
        if (androidx.compose.ui.platform.LocalDensity.current.fontScale < GUIDE_LARGE_TEXT) {
            GuideHero(icon, 80.dp)
            Spacer(Modifier.height(18.dp))
        }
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
 * - unlike language, this takes effect immediately with no Activity recreation, so there's no restart/reload concern.
 */
@Composable
private fun WelcomeGuideCurrencyStep(
    walletViewModel: WalletViewModel,
    onPrevious: (() -> Unit)?,
    onNext: () -> Unit,
    /** The guide's last step (no gift to open): Finish, not Next. */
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
