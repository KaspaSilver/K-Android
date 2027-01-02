package com.kachat.app.ui.screens.portfolio

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.kachat.app.R
import com.kachat.app.models.RealizedPL
import com.kachat.app.ui.screens.LocalDockInset
import com.kachat.app.ui.screens.SheetBarBackButton
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.iosGlass
import com.kachat.app.viewmodels.PortfolioViewModel

/**
 * Every year's realized profit or loss in the active portfolio, newest first, under what they come to
 * together. A past year with no sells isn't listed. iOS e0b9b90f `RealizedPLHistoryScreen` (owner 2027-01-02).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RealizedPLHistoryScreen(navController: NavController, viewModel: PortfolioViewModel) {
    val years by viewModel.realizedPLByYear.collectAsState()
    val currencyCode by viewModel.currency.collectAsState()
    val valuesHidden by viewModel.valuesHidden.collectAsState()
    val colors = LocalAppColors.current
    CompositionLocalProvider(LocalPortfolioValuesHidden provides valuesHidden) {
        Scaffold(
            containerColor = colors.background,
            // Runs on under the dock, as iOS's content runs on under its tab bar.
            contentWindowInsets = WindowInsets(0),
            topBar = {
                CenterAlignedTopAppBar(
                    title = { Text(stringResource(R.string.s57_realized_pl), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp) },
                    navigationIcon = { SheetBarBackButton({ navController.popBackStack() }, Modifier.padding(start = 12.dp)) },
                    colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
                )
            }
        ) { padding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (years.size > 1) {
                    val total = RealizedPL.allTime(years)
                    Column(
                        modifier = Modifier.padding(bottom = 4.dp).semantics(mergeDescendants = true) {},
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(stringResource(R.string.ex_period_all), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 20.sp)
                        Text(
                            realizedPLAmount(total, currencyCode), color = realizedPLColor(total, currencyCode),
                            fontWeight = FontWeight.Bold, fontSize = 34.sp, maxLines = 1
                        )
                    }
                }
                for (pl in years) YearCard(pl, currencyCode)
                if (years.size == 1) {
                    Text(stringResource(R.string.s57_no_past_sells), color = colors.textSecondary, fontSize = 15.sp)
                }
                Text(stringResource(R.string.s57_fifo_note), color = colors.textSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(LocalDockInset.current))
            }
        }
    }
}

@Composable
private fun YearCard(pl: RealizedPL, currencyCode: String) {
    val colors = LocalAppColors.current
    val notes = (if (pl.sellCount == 0) listOf(stringResource(R.string.portfolio_no_sells_this_year)) else emptyList()) + realizedPLCaveats(pl)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .iosGlass(18.dp)
            .padding(16.dp)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(pl.year.toString(), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.alignByBaseline())
            Spacer(Modifier.weight(1f))
            Text(
                realizedPLAmount(pl, currencyCode), color = realizedPLColor(pl, currencyCode),
                fontWeight = FontWeight.Bold, fontSize = 20.sp, maxLines = 1, modifier = Modifier.alignByBaseline()
            )
        }
        if (pl.sellCount > 0) {
            HorizontalDivider(color = colors.divider, thickness = 0.5.dp)
            YearRow(stringResource(R.string.s57_sold_for), realizedPLMoney(pl.proceeds, pl, currencyCode))
            YearRow(stringResource(R.string.s57_cost), realizedPLMoney(pl.costBasis, pl, currencyCode))
            YearRow(stringResource(R.string.s57_sells), pl.sellCount.toString())
        }
        if (notes.isNotEmpty()) Text(notes.joinToString(" "), color = colors.textSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun YearRow(title: String, value: String) {
    val colors = LocalAppColors.current
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, color = colors.textSecondary, fontSize = 15.sp)
        Spacer(Modifier.weight(1f))
        Text(value, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1)
    }
}
