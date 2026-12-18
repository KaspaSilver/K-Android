package com.kachat.app.ui.screens.portfolio

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.screens.CardChevron
import com.kachat.app.ui.screens.KachatFitText
import com.kachat.app.ui.theme.IosActivityIndicator
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.iosGlass
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.rememberHaptics
import com.kachat.app.viewmodels.PortfolioViewModel
import java.util.Locale

/**
 * A chart's card: what it is and its figure, the move over the range its chart is on, and the line
 * itself, the whole width. Tap it for the full chart. Wallet's Kaspa price and Portfolio's Value
 * (iOS a512e744 `TrendCard`, owner 2026-12-02).
 */
@Composable
internal fun TrendCard(
    /** 36 across. */
    icon: @Composable () -> Unit,
    title: String,
    value: String,
    changePercent: Double?,
    rangeLabel: String,
    points: List<Pair<Long, Double>>,
    /** In the line's place while there's too little to draw; null: a spinner. */
    placeholder: String? = null,
    /** "as of 2:14 PM" under a value that is old: the value is dimmed and no change is shown (iOS 1c54aa68,
     *  audit 2026-12-10-5 M8). */
    staleNote: String? = null,
    /** The line under the figures. Off where the screen is short of room (Wallet with banners up, iOS 1b1327c7
     *  `TrendCard.showsLine`, owner 2026-12-14). */
    showsLine: Boolean = true,
    onTap: () -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .iosGlass(18.dp)
            .clickable {
                haptic(IosHaptic.IMPACT_LIGHT)
                onTap()
            }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            icon()
            Text(title, color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.End,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                KachatFitText(
                    value,
                    color = if (staleNote == null) colors.textPrimary else colors.textSecondary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    minScale = 0.6f,
                )
                if (staleNote != null) {
                    KachatFitText(staleNote, color = colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Normal, minScale = 0.7f)
                } else if (changePercent != null) {
                    val up = changePercent >= 0
                    val tint = if (up) colors.success else colors.danger
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            if (up) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                            contentDescription = null,
                            tint = tint,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            "${String.format(Locale.US, "%.2f", kotlin.math.abs(changePercent))}%",
                            color = tint,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                        Text(
                            rangeLabel,
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }
            CardChevron()
        }
        if (showsLine) Box(Modifier.fillMaxWidth().height(60.dp), contentAlignment = Alignment.Center) {
            when {
                points.size >= 2 -> TrendLine(points)
                placeholder != null -> Text(
                    placeholder,
                    color = colors.textSecondary,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
                else -> IosActivityIndicator()
            }
        }
    }
}

/** The card's line, drawn once as a path: no axes or scrubbing, those are the full chart's (iOS
 *  a512e744 `TrendLine`). */
@Composable
private fun TrendLine(points: List<Pair<Long, Double>>) {
    val accent = KaspaTeal
    Spacer(
        Modifier
            .fillMaxSize()
            .drawWithCache {
                val placed = trendLineOffsets(points, size.width, size.height, inset = 2.dp.toPx())
                val line = Path()
                placed.forEachIndexed { index, at -> if (index == 0) line.moveTo(at.x, at.y) else line.lineTo(at.x, at.y) }
                val area = Path().apply {
                    addPath(line)
                    lineTo(size.width, size.height)
                    lineTo(0f, size.height)
                    close()
                }
                val fill = Brush.verticalGradient(listOf(accent.copy(alpha = 0.28f), accent.copy(alpha = 0.02f)))
                val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                onDrawBehind {
                    drawPath(area, fill)
                    drawPath(line, accent, style = stroke)
                }
            },
    )
}

/** Where each of [points] sits in a [width] by [height] card, time across and value up, [inset] clear
 *  of the top and bottom. A value that never moved is a line through the middle, not along the
 *  bottom. Pure. */
internal fun trendLineOffsets(points: List<Pair<Long, Double>>, width: Float, height: Float, inset: Float): List<Offset> {
    if (points.isEmpty()) return emptyList()
    val low = points.minOf { it.second }
    val span = points.maxOf { it.second } - low
    val start = points.first().first
    val duration = (points.last().first - start).coerceAtLeast(1L).toDouble()
    val room = (height - inset * 2).coerceAtLeast(1f)
    return points.map { (time, value) ->
        val down = if (span > 0.0) 1.0 - (value - low) / span else 0.5
        Offset((width * ((time - start) / duration)).toFloat(), (inset + room * down).toFloat())
    }
}

/** The price and the chart's line kept current: when the screen comes on, and when the app comes back
 *  to it, the next day too (iOS 345a03c3 `willEnterForeground`, audit 2026-12-03 M20). An observer
 *  added to a resumed owner hears ON_RESUME at once. */
@Composable
internal fun RefreshChartOnResume(viewModel: PortfolioViewModel) {
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(owner, viewModel) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                viewModel.refreshChartIfStale()
                // rows that couldn't be read are read again once K is back (iOS 1c54aa68, audit 2026-12-10-6 R2)
                viewModel.retryUnreadableLedger()
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

/** Kaspa's price at the top of the Wallet tab (iOS a512e744 `WalletPriceCard`, owner 2026-12-02; it
 *  was one of Portfolio's two squares). [viewModel] is the one the chart it opens reads. */
@Composable
internal fun WalletPriceCard(
    viewModel: PortfolioViewModel,
    /** The chart line; off when Wallet is short of room (iOS 1b1327c7). */
    showsLine: Boolean = true,
    onOpen: () -> Unit,
) {
    val price by viewModel.currentPriceUsd.collectAsState()
    val change24h by viewModel.priceChange24h.collectAsState()
    val history by viewModel.priceHistory.collectAsState()
    val rangeDays by viewModel.priceRangeDays.collectAsState()
    val currencyCode by viewModel.currency.collectAsState()
    // a stale price shows "as of" its time, never a change (iOS 1c54aa68, audit 2026-12-10-5 M8)
    val priceIsStale by com.kachat.app.util.KasPriceAge.isStale.collectAsState()
    val priceFetchedAt by com.kachat.app.util.KasPriceAge.fetchedAt.collectAsState()
    val asOfTemplate = stringResource(R.string.a1c54_wallet_price_as_of)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val staleNote = if (priceIsStale && price != null) com.kachat.app.util.KasPriceAge.asOf(priceFetchedAt, asOfTemplate, locale) else null
    RefreshChartOnResume(viewModel)
    TrendCard(
        icon = {
            Image(
                painter = painterResource(R.drawable.ic_kaspa_logo),
                contentDescription = null,
                modifier = Modifier.size(36.dp).clip(CircleShape),
            )
        },
        title = stringResource(R.string.a51wallet_kaspa_price),
        value = price?.let { formatUsdPrice(it, currencyCode) } ?: "—",
        changePercent = if (staleNote != null) null else PortfolioViewModel.priceCardChange(rangeDays, change24h, history),
        rangeLabel = if (history.size >= 2) rangeLabelFor(rangeDays, viewModel.yearToDateDays()) else "24h",
        points = history,
        staleNote = staleNote,
        showsLine = showsLine,
        onTap = onOpen,
    )
}

/** What the price card's line takes, with the gap above it: Wallet works out whether it fits (iOS 1b1327c7
 *  `TrendCard.lineHeight`). */
internal val TrendCardLineHeight = 70.dp

/** Worth nothing is only said with a price: without one ([value] null) it's a dash (iOS 345a03c3
 *  `worth`, audit 2026-12-03 M21). */
internal fun portfolioWorth(value: Double?, currencyCode: String): String =
    // off mainnet too: testnet Kaspa isn't worth mainnet's price (iOS 1c54aa68, audit 2026-12-10-5 L4)
    value?.takeIf { portfolioValuesOnMainnet() }?.let { formatPortfolioFiat(it, currencyCode) } ?: "—"

/** Portfolio values are only shown on mainnet: its entries aren't kept per network, and testnet Kaspa isn't worth
 *  mainnet's price (iOS 1c54aa68 `valuesOnMainnet`, audit 2026-12-10-5 L4). */
internal fun portfolioValuesOnMainnet(): Boolean = !com.kachat.app.util.KaspaNetwork.isTestnet

/** The portfolio's value over time, the whole width (iOS a512e744 `valueCard`); dots while the eye
 *  hides amounts. */
@Composable
internal fun PortfolioValueCard(viewModel: PortfolioViewModel, onOpen: () -> Unit) {
    val history by viewModel.valueHistory.collectAsState()
    val summary by viewModel.summary.collectAsState()
    val price by viewModel.currentPriceUsd.collectAsState()
    val hidden by viewModel.valuesHidden.collectAsState()
    val rangeDays by viewModel.priceRangeDays.collectAsState()
    val currencyCode by viewModel.currency.collectAsState()
    val activeId by viewModel.activePortfolioId.collectAsState()
    val cardSummaries by viewModel.cardSummaries.collectAsState()
    TrendCard(
        icon = {
            Box(
                Modifier.size(36.dp).clip(CircleShape).background(KaspaTeal.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) { UptrendChartGlyph(size = 19.dp, color = KaspaTeal) }
        },
        title = stringResource(R.string.kp_value_8dce1),
        value = if (hidden) MASKED_AMOUNT else portfolioWorth(summary.currentValue.takeIf { price != null }, currencyCode),
        // at 24 hours, the cards' own figure: the value shown against 24 hours ago (iOS e15d1503; they disagreed before)
        changePercent = if (!portfolioValuesOnMainnet()) null
            else (if (rangeDays == 1) activeId?.let { cardSummaries[it]?.todayChangePercent } else null)
                ?: PortfolioViewModel.computeRangeChange(history)?.second,
        rangeLabel = rangeLabelFor(rangeDays, viewModel.yearToDateDays()),
        // no line off mainnet: it's the holdings at mainnet's price
        points = if (portfolioValuesOnMainnet()) history else emptyList(),
        placeholder = stringResource(R.string.kp_not_enough_history_yet_check_back_7c2eb),
        onTap = onOpen,
    )
}

/** What every portfolio is worth together, on Wallet's Portfolio square (iOS a512e744
 *  `WalletPortfolioValueText`): dots while Portfolio's eye or Wallet's hides amounts (iOS 217f59ed), null with
 *  no portfolio or no price. */
@Composable
internal fun walletPortfolioValueText(viewModel: PortfolioViewModel): String? {
    val total by viewModel.totalValue.collectAsState()
    val hidden by viewModel.valuesHidden.collectAsState()
    val walletHidden by viewModel.walletValuesHidden.collectAsState()
    val currencyCode by viewModel.currency.collectAsState()
    // nothing off mainnet (iOS 1c54aa68, audit 2026-12-10-5 L4)
    return total?.takeIf { portfolioValuesOnMainnet() }?.let { if (hidden || walletHidden) MASKED_AMOUNT else formatPortfolioFiat(it, currencyCode) }
}
