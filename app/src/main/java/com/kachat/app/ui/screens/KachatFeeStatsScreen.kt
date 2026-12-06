package com.kachat.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBackIosNew
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.kachat.app.R
import com.kachat.app.services.kachatnames.KachatNamesRegistry
import com.kachat.app.ui.theme.IosRoundedFontFamily
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.formatFiatAmount
import com.kachat.app.viewmodels.KasPriceViewModel

/**
 * Usernames > the stats button (top left): what usernames have paid the network over the last 24
 * hours (iOS 1de489f0, owner 2026-12-02), the last 7 days, the last 30 days and all time ([KachatNamesRegistry.feeStats]), in KAS and the app's
 * currency. A name's price goes to Kaspa miners as the transaction fee; K takes nothing
 * (iOS 30eefd5b `KachatFeeStatsView`).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KachatFeeStatsScreen(registry: KachatNamesRegistry, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val colors = LocalAppColors.current
    var stats by remember { mutableStateOf<KachatNamesRegistry.FeeStats?>(null) }
    var failed by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    // bumped by Try Again and pull to refresh
    var attempt by remember { mutableIntStateOf(0) }
    val pullState = rememberPullToRefreshState()

    suspend fun load() {
        if (loading) return
        loading = true
        try {
            stats = registry.feeStats()
            failed = false
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            if (stats == null) failed = true
        } finally {
            loading = false
        }
    }
    LaunchedEffect(attempt) { if (stats == null || attempt > 0) load() }
    // All Time counted from the genesis for an old chain copy: shown once it's in (iOS 46bde0ad,
    // audit 2026-12-01-2 L25)
    val feeTotalsRevision by registry.feeTotalsRevision.collectAsState()
    val openedAtRevision = remember { feeTotalsRevision }
    LaunchedEffect(feeTotalsRevision) { if (feeTotalsRevision != openedAtRevision) load() }
    LaunchedEffect(pullState.isRefreshing) {
        if (pullState.isRefreshing) {
            load()
            pullState.endRefresh()
        }
    }

    val priceViewModel: KasPriceViewModel = hiltViewModel()
    val currency by priceViewModel.currency.collectAsState()
    val price by priceViewModel.currentPriceUsd.collectAsState()
    // null sompi: the source can't tell (iOS 5d9bb760)
    val fiatText: (Long?) -> String? = { sompi ->
        if (sompi == null) null
        else price?.takeIf { it > 0 }?.let { "≈ " + formatFiatAmount(sompi / 100_000_000.0 * it, currency) }
    }

    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            IosToolbarRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.background)
                    .statusBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                leading = {
                    ToolbarGlassGroup {
                        ToolbarIconButton(Icons.Filled.ArrowBackIosNew, stringResource(R.string.back), onBack, tint = colors.textPrimary, iconSize = 20.dp)
                    }
                },
                principal = {
                    Text(stringResource(R.string.kn_fee_stats_title), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1)
                },
                trailing = {},
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).nestedScroll(pullState.nestedScrollConnection)) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 20.dp)
                    .padding(bottom = LocalDockInset.current),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val shown = stats
                when {
                    shown != null -> {
                        FeeAllTimeCard(shown.total, fiatText(shown.total))
                        FeePeriodCard(stringResource(R.string.dock12_last_24_hours), shown.last24h, fiatText(shown.last24h), Modifier.fillMaxWidth())
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            FeePeriodCard(stringResource(R.string.kn_fee_stats_last7), shown.last7d, fiatText(shown.last7d), Modifier.weight(1f))
                            FeePeriodCard(stringResource(R.string.kn_fee_stats_last30), shown.last30d, fiatText(shown.last30d), Modifier.weight(1f))
                        }
                        Text(
                            stringResource(R.string.kn_fee_stats_note),
                            color = colors.textSecondary,
                            fontSize = 13.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 12.dp).padding(top = 4.dp),
                        )
                    }
                    failed -> Column(
                        Modifier.padding(top = 80.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(stringResource(R.string.kn_fee_stats_failed), color = colors.textSecondary)
                        Button(
                            onClick = { attempt += 1 },
                            colors = ButtonDefaults.buttonColors(containerColor = KaspaTeal),
                        ) { Text(stringResource(R.string.try_again)) }
                    }
                    else -> CircularProgressIndicator(color = KaspaTeal, modifier = Modifier.padding(top = 80.dp))
                }
            }
            PullToRefreshContainer(state = pullState, modifier = Modifier.align(Alignment.TopCenter))
        }
    }
}

/** Null [sompi]: the source can't tell (the chain copy's oldest events were trimmed), shown as "–"
 *  (iOS 5d9bb760, audit 2026-12-01 M10). */
@Composable
private fun FeeAllTimeCard(sompi: Long?, fiat: String?) {
    val colors = LocalAppColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(colors.surface)
            .padding(vertical = 24.dp, horizontal = 16.dp)
            .semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Filled.BarChart, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(26.dp))
        Text(stringResource(R.string.ex_period_all), color = colors.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        KachatFitText(
            sompi?.let { feeKasText(it, feeLocale()) } ?: "\u2013",
            color = colors.textPrimary,
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = IosRoundedFontFamily,
            minScale = 0.5f,
        )
        if (fiat != null) Text(fiat, color = colors.textSecondary, fontSize = 15.sp)
    }
}

@Composable
private fun FeePeriodCard(title: String, sompi: Long?, fiat: String?, modifier: Modifier) {
    val colors = LocalAppColors.current
    Column(
        modifier
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surface)
            .padding(16.dp)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(title, color = colors.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        KachatFitText(
            sompi?.let { feeKasText(it, feeLocale()) } ?: "\u2013",
            color = colors.textPrimary,
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = IosRoundedFontFamily,
            minScale = 0.5f,
        )
        Text(fiat ?: " ", color = colors.textSecondary, fontSize = 13.sp, maxLines = 1)
    }
}

/** K's language for the numbers, not the phone's region (iOS 46bde0ad, audit 2026-12-01-2 L31):
 *  the activity's configuration carries the language picked in Settings. */
@Composable
private fun feeLocale(): java.util.Locale =
    androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: java.util.Locale.getDefault()

/** Whole KAS, grouped ("37,222 KAS"); under 100 KAS, two decimals (iOS 30eefd5b `kasText`). */
internal fun feeKasText(sompi: Long, locale: java.util.Locale = java.util.Locale.getDefault()): String {
    val kas = sompi / 100_000_000.0
    val formatter = java.text.NumberFormat.getNumberInstance(locale).apply {
        isGroupingUsed = true
        maximumFractionDigits = if (kas < 100) 2 else 0
    }
    return "${formatter.format(kas)} ${KaspaUnit.symbol}"
}
