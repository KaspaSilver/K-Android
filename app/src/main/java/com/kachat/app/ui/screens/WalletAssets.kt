package com.kachat.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kachat.app.R
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.ui.theme.iosGlass
import com.kachat.app.util.IosHaptic
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.rememberHaptics
import com.kachat.app.viewmodels.KasPriceViewModel

/** The pages pushed on the Wallet tab since iOS a512e744 (owner 2026-12-02), the dock still showing. */
object WalletRoutes {
    // ASSETS ("wallet_assets", Kaspa and kUSDT a row each) left with kUSDT (iOS cf8b57dd): Wallet's
    // Kaspa row opens Manage Addresses.
    const val PORTFOLIO = "wallet_portfolio"
    const val COLD_STORAGE = "wallet_cold_storage"
    /** Every Kaspa Gift given ([com.kachat.app.ui.screens.covenants.KaspaGiftsScreen], iOS bbb15042), on Wallet for a
     *  gift-opened notice; Kaspa Hub > Covenants pushes its own ([com.kachat.app.ui.screens.covenants.CovenantsRoutes]). */
    const val GIFTS = "wallet_gifts"
    /** Kaspa Gifts' first screen opens these (iOS b4ca4a7b `KaspaGiftsHomeView`): the gifts given
     *  ([com.kachat.app.ui.screens.covenants.KaspaGiftsScreen]), Gift Requests, and one of its lists ([giftRequestsPage]). */
    const val GIFTS_GIVEN = "wallet_gifts_given"
    const val GIFT_REQUESTS = "wallet_gift_requests"
    const val GIFT_REQUESTS_PAGE = "wallet_gift_requests/{page}"
    fun giftRequestsPage(page: String) = "wallet_gift_requests/$page"
    /** The pages a gift-opened route ([gifts]) and a gift-request route ([requests]) open, bottom first: both taken at
     *  once, Gift Requests on top of Kaspa Gifts, so neither closes the other's screen (audit 2026-12-07 L31). */
    fun giftRoutesToOpen(gifts: Boolean, requests: Boolean): List<String> =
        listOfNotNull(GIFTS.takeIf { gifts }, GIFT_REQUESTS.takeIf { requests })
    // COVENANTS and WAITING_PERIODS left for Kaspa Hub > Covenants (iOS 52d9b709):
    // [com.kachat.app.ui.screens.covenants.CovenantsRoutes].
}

/** Kaspa's mark, 36 across. */
@Composable
private fun KaspaAssetIcon(modifier: Modifier = Modifier) {
    Icon(
        painterResource(R.drawable.ic_kaspa_logo),
        contentDescription = null,
        tint = Color.Unspecified,
        modifier = modifier.size(36.dp),
    )
}

/**
 * Wallet's Kaspa row (iOS cf8b57dd, ea45b47c `WalletAssetsRow`; owner 2026-12-02, Assets with kUSDT beside it
 * until Trestly closed): the Kaspa logo; "Kaspa" with what it's worth beside it, everything held on a full-width
 * line of its own, then "Tap to Manage Addresses". A tap opens Manage Addresses ([onOpen]; it opened Assets, which listed
 * Kaspa and kUSDT, before).
 */
@Composable
internal fun WalletAssetsRow(
    kaspaSompi: Long?,
    priceViewModel: KasPriceViewModel,
    onOpen: () -> Unit,
) {
    val colors = LocalAppColors.current
    val haptic = rememberHaptics()
    // What it's worth in your currency: nothing on testnet or with no price (iOS `kaspaValue`)
    val worth = kaspaSompi?.let { kaspaFiatText(it, priceViewModel) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .iosGlass(18.dp)
            .clickable {
                haptic(IosHaptic.IMPACT_LIGHT)
                onOpen()
            }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        KaspaAssetIcon()
        // the amount on a line of its own, the width of the card: a long balance beside the name and "Tap to Manage
        // Addresses" cut both short (iOS ea45b47c, owner 2026-12-07)
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    stringResource(R.string.kaspa),
                    color = colors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.alignByBaseline(),
                )
                Spacer(Modifier.weight(1f).widthIn(min = 8.dp))
                if (worth != null) {
                    Text(
                        worth, color = colors.textSecondary, fontSize = 15.sp, maxLines = 1,
                        style = TextStyle(fontFeatureSettings = "tnum"), modifier = Modifier.alignByBaseline(),
                    )
                }
            }
            KachatFitText(
                kaspaSompi?.let { KaspaUnit.groupedAmount(it) } ?: "--",
                color = colors.textPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold,
                minScale = 0.5f,
            )
            // what a tap leads to (iOS 5cea3c5d, owner 2026-12-06)
            KachatFitText(
                stringResource(R.string.w5cea_tap_to_manage_addresses),
                color = colors.textSecondary,
                fontSize = 12.sp,
                fontWeight = FontWeight.Normal,
                minScale = 0.8f,
            )
        }
        CardChevron()
    }
}
