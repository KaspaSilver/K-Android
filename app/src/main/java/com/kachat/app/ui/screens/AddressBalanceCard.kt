package com.kachat.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaNetwork
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.formatFiatAmount
import com.kachat.app.viewmodels.KasPriceViewModel

/** "1,234.5 KAS": [amount], with the thousands grouped the way this phone writes them (iOS
 *  5b7c772c `KaspaUnit.groupedAmount`). */
fun KaspaUnit.groupedAmount(sompi: Long): String = "${KaspaAmountGrouping.grouped(plain(sompi))} $symbol"

/** "1,234.50000000": all eight decimals, grouped (iOS 5b7c772c `KaspaUnit.groupedExact`, Manage
 *  Addresses' balances). */
fun KaspaUnit.groupedExact(sompi: Long): String =
    KaspaAmountGrouping.grouped("${sompi / 100_000_000L}." + String.format(java.util.Locale.US, "%08d", sompi % 100_000_000L))

/**
 * The balance at the top of an address's own page (Chatting Address, a Manage Addresses address,
 * a kUSDT address): the address's name, its balance large, and a line under it (iOS 5b7c772c
 * `AddressBalanceCard`, from KaPay). The same accent card as Wallet's balance card.
 *
 * [detail] is under the amount: worth in your currency, or what a kUSDT address holds with it.
 * [footer] goes under that.
 */
@Composable
fun AddressBalanceCard(
    label: String,
    amount: String,
    detail: String?,
    modifier: Modifier = Modifier,
    /** The full address under the name, on an address's own page (iOS 824a30bb, owner
     *  2026-11-26): Manage Addresses' cards no longer show it. */
    address: String? = null,
    footer: @Composable ColumnScope.() -> Unit = {},
) {
    val colors = LocalAppColors.current
    Column(
        modifier = modifier
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)
            .fillMaxWidth()
            .balanceCardBackground()
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, color = colors.textSecondary, fontSize = 15.sp, maxLines = 1)
        if (address != null) {
            // Wraps anywhere with no hyphen (`wrappingAnywhere`); read out as the address itself.
            Text(
                address.wrappingAnywhere(),
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .padding(bottom = 4.dp)
                    .semantics { contentDescription = address },
            )
        }
        KachatFitText(
            amount,
            color = colors.textPrimary,
            fontSize = LargeTitleSize,
            fontWeight = FontWeight.Bold,
            minScale = 0.5f,
        )
        if (detail != null) {
            Text(detail, color = colors.textSecondary, fontSize = 15.sp)
        }
        footer()
    }
}

/**
 * A Kaspa address's card (iOS 5b7c772c `KaspaAddressBalanceCard`): [sompi] exact and grouped, with
 * its worth in your currency on mainnet (testnet coins aren't worth anything).
 */
@Composable
fun KaspaAddressBalanceCard(
    label: String,
    sompi: Long,
    modifier: Modifier = Modifier,
    /** The full address under the name (iOS 824a30bb), on the address's own page. */
    address: String? = null,
    /** What makes the total up, under a divider (iOS 09c9e601: Manage Addresses' Total Balance,
     *  Chatting and Spending). A null amount isn't known yet: a dash. */
    parts: List<Pair<String, Long?>> = emptyList(),
    priceViewModel: KasPriceViewModel = hiltViewModel(),
) {
    AddressBalanceCard(
        label = label,
        // grouped, without trailing zeros (iOS 8004db51 `groupedAmount`)
        amount = KaspaUnit.groupedAmount(sompi),
        detail = kaspaFiatText(sompi, priceViewModel),
        modifier = modifier,
        address = address,
    ) {
        if (parts.isNotEmpty()) {
            val colors = LocalAppColors.current
            HorizontalDivider(color = colors.divider, thickness = 0.5.dp, modifier = Modifier.padding(vertical = 8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.Top,
            ) {
                parts.forEach { (partLabel, partSompi) ->
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(partLabel, color = colors.textSecondary, fontSize = 12.sp, maxLines = 1)
                        KachatFitText(
                            partSompi?.let { KaspaUnit.groupedAmount(it) } ?: "--",
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            minScale = 0.7f,
                        )
                    }
                }
            }
        }
    }
}

/**
 * An amount's worth in your currency on mainnet ("$1.91"); null on testnet or before the price is
 * known (iOS 824a30bb `KaspaFiatText.text`).
 */
@Composable
fun kaspaFiatText(sompi: Long, priceViewModel: KasPriceViewModel = hiltViewModel()): String? {
    val price by priceViewModel.currentPriceUsd.collectAsState()
    val currency by priceViewModel.currency.collectAsState()
    return price?.takeIf { !KaspaNetwork.isTestnet && it > 0.0 }?.let { p ->
        formatFiatAmount(sompi / 100_000_000.0 * p, currency)
    }
}

/**
 * For showing an address on screen only (iOS 824a30bb `String.wrappingAnywhere`): zero-width spaces
 * between the characters, so it wraps anywhere with no hyphen. A hyphenated long address ("jusm-")
 * reads as part of it. Never copy or send this form.
 */
fun String.wrappingAnywhere(): String {
    if (length < 2) return this
    val out = StringBuilder(length * 2)
    var i = 0
    while (i < length) {
        val cp = codePointAt(i)
        if (i > 0) out.append('\u200B')
        out.appendCodePoint(cp)
        i += Character.charCount(cp)
    }
    return out.toString()
}
