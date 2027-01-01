package com.kachat.app.ui.screens

import com.kachat.app.util.tr
import com.kachat.app.ui.theme.iosShadow
import android.content.Context
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.Cancel
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Sell
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshContainer
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.text.drawText
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import com.kachat.app.ui.components.FloatingActionItem
import com.kachat.app.ui.components.PanelMenu
import com.kachat.app.ui.components.PanelMenuOverlay
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.kachat.app.R
import com.kachat.app.services.WalletManager
import com.kachat.app.services.WalletService
import com.kachat.app.services.kachatnames.Event
import com.kachat.app.services.kachatnames.GapInfo
import com.kachat.app.services.kachatnames.KachatNames
import com.kachat.app.services.kachatnames.KachatNamesActions
import com.kachat.app.services.kachatnames.KachatNamesRegistry
import com.kachat.app.services.kachatnames.KachatNamesService
import com.kachat.app.services.kachatnames.KachatSocialImageResolver
import com.kachat.app.services.kachatnames.Lookup
import com.kachat.app.services.kachatnames.NameInfo
import com.kachat.app.services.kachatnames.OfferInfo
import com.kachat.app.services.kachatnames.Params
import com.kachat.app.services.kachatnames.PendingRegistration
import com.kachat.app.services.kachatnames.Plan
import com.kachat.app.services.kachatnames.Profile
import com.kachat.app.services.kachatnames.SocialProfile
import com.kachat.app.services.kachatnames.SocialSource
import com.kachat.app.services.kachatnames.Status
import com.kachat.app.services.kachatnames.nowMs
import com.kachat.app.ui.theme.IosActivityIndicator
import com.kachat.app.ui.theme.IosAlertDialog
import com.kachat.app.ui.theme.KaspaTeal
import com.kachat.app.ui.theme.LocalAppColors
import com.kachat.app.util.KaspaAddress
import com.kachat.app.util.KaspaUnit
import com.kachat.app.util.authenticateWithDeviceCredential
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject

// ---------------------------------------------------------------------------------------------
// The live `.kachat` screens, where the registry is live (testnet-10, and mainnet since iOS ef6b21e;
// with a verified registry manifest) - a port
// of iOS KaChat/Views/Ecosystem/KachatNamesLiveViews.swift (KaChat 5df42b4): the hub's search,
// registrations in flight, Marketplace / My Names / Activity, the name detail with its actions,
// every transaction sheet, Your Domains > .kachat and the address profile editor. Where the
// registry isn't launched, the same screens show empty under "Coming soon" (iOS 7227d69). Every spending or destructive action shows its cost first, asks to confirm, then
// passes the device's own lock (authenticateWithDeviceCredential, iOS DeviceAuth) before anything
// is signed.
//
// iOS presents its sheets as full-height page sheets with Cancel top left; here, as in the rest of
// the .kachat port (KachatFormSheet), a sheet is a full-screen swap with Cancel top left.
// ---------------------------------------------------------------------------------------------

// MARK: - Amounts

/** "35 TKAS", "0.2 TKAS", "1.99831 TKAS": exact, trailing zeros dropped (iOS `KaspaUnit.amount`). */
fun KaspaUnit.amount(sompi: Long): String = "${plain(sompi)} $symbol"

/** "+1.99 TKAS" / "-36.002 TKAS". */
fun KaspaUnit.signed(delta: Long): String = if (delta >= 0) "+${amount(delta)}" else "-${amount(-delta)}"

// MARK: - Shared pieces

object KachatLive {
    /** The registry is live on this network (testnet-10 and mainnet) - reads and actions run. Not
     *  the .kachat UI, which is on everywhere ([KachatNamesService.isEnabled], iOS 7227d69). */
    val isEnabled: Boolean get() = KachatNamesService.isLaunched

    /** testnet-10 and mainnet run at 10 blocks per second */
    const val DAA_PER_SECOND: Long = 10

    /**
     * MAINNET.md C6 (iOS 0312a3f `KachatLiveNameDetail.currentOffers`): an offer is bound to a
     * seller key, so one made to this owner before the name last left them - and came back - could
     * be accepted again. Only offers made since the current owner got the name are shown for them;
     * others to other sellers (declined, on their way back to the buyer) stay.
     */
    fun currentOffers(offers: List<OfferInfo>, owner: ByteArray, history: List<Event>): List<OfferInfo> {
        val ownershipOps = setOf("register", "import", "transfer", "sale", "offer_accepted", "offer_accept")
        // a username sent to its own owner is invites being made: offers made before it still stand (iOS 7e0a520b)
        val since = history.filter { it.op in ownershipOps && !it.isInvite }.mapNotNull { it.at }.maxOrNull() ?: return offers
        return offers.filter { o ->
            val created = o.createdAt
            if (!o.seller.contentEquals(owner) || created == null) return@filter true
            created >= since
        }
    }

    /** An event party: an address (indexer) or an x-only key in hex (walker), as a short address. */
    fun party(s: String?): String? {
        if (s.isNullOrEmpty()) return null
        if (s.startsWith("kaspa")) return KachatNamesRegistry.shortAddress(s)
        val key = runCatching { KachatNames.unhex32(s) }.getOrNull()
        val a = key?.let { KachatNamesRegistry.address(it) }
        return a?.let { KachatNamesRegistry.shortAddress(it) } ?: s
    }

    fun eventIcon(op: String): ImageVector = when (op) {
        "register" -> KachatSymbols.AtBadgePlus
        "transfer" -> Icons.Default.SwapHoriz
        "list" -> Icons.Outlined.Sell
        "delist" -> KachatSymbols.TagSlash
        "sale", "offer_accepted" -> Icons.Outlined.ShoppingCart
        "extend" -> KachatSymbols.CalendarBadgePlus
        "renew" -> Icons.Default.Refresh
        "release" -> com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward
        "reclaim" -> Icons.Default.Recycling
        // registry v5's import from the old registry (iOS dd836cb `arrow.down.doc`)
        "import" -> Icons.Outlined.FileDownload
        else -> Icons.Outlined.PanTool
    }

    @StringRes
    fun eventTitle(op: String): Int = when (op) {
        "register" -> R.string.kn_ev_registered
        "transfer" -> R.string.kn_ev_transferred
        "list" -> R.string.kn_ev_listed
        "delist" -> R.string.kn_ev_delisted
        "sale" -> R.string.kn_ev_sold
        "offer_accepted", "offer_accept" -> R.string.kn_ev_offer_accepted
        "extend" -> R.string.kn_ev_extended
        "renew" -> R.string.kn_ev_renewed
        "release" -> R.string.kn_ev_released
        "reclaim" -> R.string.kn_ev_reclaimed
        "import" -> R.string.kn_ev_imported
        "offer" -> R.string.kn_ev_offer_made
        "offer_withdraw" -> R.string.kn_ev_offer_withdrawn
        "offer_refund" -> R.string.kn_ev_offer_refunded
        "offer_decline" -> R.string.kn_ev_offer_declined
        else -> R.string.km_activity
    }

    /** Why a typed name is not a name. */
    @StringRes
    fun invalidReason(name: String): Int? {
        val b = name.toByteArray(Charsets.UTF_8)
        if (b.isEmpty() || b.size > 32) return R.string.kn_invalid_length
        if (!b.all { val x = it.toInt() and 0xff; x in 0x61..0x7a || x in 0x30..0x39 || x == 0x2d }) return R.string.kn_invalid_chars
        if (b.first().toInt() == 0x2d || b.last().toInt() == 0x2d) return R.string.kn_invalid_hyphen
        return null
    }

    /** iOS `.dateTime.year().month().day()` / `.formatted(date: .abbreviated)` / `KachatLive.day`:
     *  "Oct 2, 2026". */
    fun date(ms: Long): String = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(ms))

    /**
     * A unix-ms day as a row value ("Oct 12, 2027"), with the time when it is within two days
     * (testnet's 24-hour periods, or a renewal that opens tomorrow): iOS 49c0baa `KachatLive.day`
     * and `KachatNamesActions.dayString`.
     */
    fun day(ms: Long): String =
        if (kotlin.math.abs(ms - KachatNames.nowMs()) < 2 * 86_400_000L) {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ms))
        } else {
            date(ms)
        }

    /** The registry parameters, once the manifest is verified (iOS `KachatLive.params`, bd2c54a). */
    fun params(service: KachatNamesService): Params? = service.manifest.value?.params

    /** Whether a period is a year (mainnet), not a short test clock (testnet's 24 hours; iOS 49c0baa). */
    fun yearlyPeriods(p: Params?): Boolean = (p?.periodMs ?: KachatNames.YEAR_MS) == KachatNames.YEAR_MS

    /**
     * A length of time ("10m", "10d") in the app's language (iOS 49c0baa `KachatLive.duration`):
     * days from a day up, else hours and minutes from an hour up, else minutes; zero units dropped.
     */
    fun duration(ms: Long, context: Context): String {
        val s = ms / 1000
        val parts = when {
            s >= 86_400 -> listOf(KachatNamesActions.TimeLeftUnit.DAY to s / 86_400)
            s >= 3600 -> listOf(KachatNamesActions.TimeLeftUnit.HOUR to s / 3600, KachatNamesActions.TimeLeftUnit.MINUTE to (s % 3600) / 60)
                .filter { it.second > 0 }
            else -> listOf(KachatNamesActions.TimeLeftUnit.MINUTE to s / 60)
        }
        return timeLeft(parts, context)
    }

    /**
     * What registering [name] costs for its first period (registry v4: fixed, baked into the
     * pinned templates; iOS c8f1086 `KachatLive.price`). Each further period costs [renewPrice].
     */
    fun price(registry: KachatNamesRegistry, name: String): Long? {
        val prices = registry.registerPrices ?: return null
        if (prices.size != 5) return null
        return prices[KachatNames.Codec.tier(name.toByteArray(Charsets.UTF_8).size)]
    }

    /** What one more period of [name] costs: extend, renew, and registering past the first period
     *  (iOS c8f1086 `KachatLive.renewPrice`). */
    fun renewPrice(registry: KachatNamesRegistry, name: String): Long? {
        val prices = registry.renewPrices ?: return null
        if (prices.size != 5) return null
        return prices[KachatNames.Codec.tier(name.toByteArray(Charsets.UTF_8).size)]
    }

    /** Whether extending [info] by [years] fills its period to exactly `maxYears` (iOS
     *  `KachatExtendSheet.fillsPeriod`, bd2c54a; periodMs from 49c0baa). */
    fun fillsPeriod(info: NameInfo, years: Long, p: Params): Boolean {
        val start = info.periodStart ?: return false
        return info.expiresAt + years * p.periodMs == start + p.maxYears * p.periodMs
    }

    /**
     * "2d 4h" / "3h 12m" / "5m" in the app's language: iOS's abbreviated `DateComponentsFormatter`
     * (ba07975 `KachatOfferRow.expiresIn`, now 7f50e84 `KachatOfferState.timeLeft`) is ICU's narrow measure format.
     */
    fun timeLeft(parts: List<Pair<KachatNamesActions.TimeLeftUnit, Long>>, context: Context): String {
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        val measures = parts.map { (unit, value) ->
            android.icu.util.Measure(
                value,
                when (unit) {
                    KachatNamesActions.TimeLeftUnit.DAY -> android.icu.util.MeasureUnit.DAY
                    KachatNamesActions.TimeLeftUnit.HOUR -> android.icu.util.MeasureUnit.HOUR
                    KachatNamesActions.TimeLeftUnit.MINUTE -> android.icu.util.MeasureUnit.MINUTE
                }
            )
        }
        // One formatter per language, not one per call: the Expired page ticks every tile's
        // countdown once a second (iOS defda2e). Formatted under the lock, as ICU formatters are
        // not documented as safe to share across threads.
        synchronized(measureFormats) {
            val format = measureFormats.getOrPut(locale) {
                android.icu.text.MeasureFormat.getInstance(locale, android.icu.text.MeasureFormat.FormatWidth.NARROW)
            }
            return format.formatMeasures(*measures.toTypedArray())
        }
    }

    private val measureFormats = HashMap<Locale, android.icu.text.MeasureFormat>()

    /**
     * Time left until a moment, for a live countdown (iOS cb3c27d `KachatLive.countdown`): "2d 5h"
     * while days remain, else "1:04:09" or "4:09" (hours, minutes, seconds).
     */
    fun countdown(ms: Long, context: Context): String {
        val s = maxOf(ms, 0L) / 1000
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        return when {
            s >= 86_400 -> timeLeft(
                listOf(KachatNamesActions.TimeLeftUnit.DAY to s / 86_400, KachatNamesActions.TimeLeftUnit.HOUR to (s % 86_400) / 3600)
                    .filter { it.second > 0 },
                context
            )
            s >= 3600 -> String.format(locale, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
            else -> String.format(locale, "%d:%02d", s / 60, s % 60)
        }
    }

    /** iOS `.relative(presentation: .named)`: "2 hours ago", "yesterday". */
    fun relative(ms: Long): String =
        DateUtils.getRelativeTimeSpanString(ms, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()

    /** What the transaction does to the wallet: its outputs to the wallet minus its inputs from it. */
    fun balanceChange(plan: Plan, me: ByteArray): Long {
        val mine = KachatNames.Codec.p2pkScript(me)
        val received = plan.unsignedTx.outputs.filter { it.script.contentEquals(mine) }.sumOf { it.value }
        val spent = plan.entries.filter { it.script.contentEquals(mine) }.sumOf { it.amount }
        return received - spent
    }
}

/**
 * The actions' and registration driver's errors, the way iOS shows them: its five `ActionError`s
 * and the messages it builds are localized (KachatNamesActions.swift `errorDescription`); the
 * Kotlin services keep them in English, so they are matched and translated here. Anything else
 * (node, REST, builder) shows as it is, as on iOS.
 */
fun Context.kachatErrorText(e: Throwable): String {
    val m = e.message ?: e.toString()
    return when (e) {
        is KachatNamesActions.ActionError.NoWallet -> getString(R.string.kn_err_no_wallet_open)
        is KachatNamesActions.ActionError.KeyMismatch -> getString(R.string.kn_err_key_mismatch)
        is KachatNamesActions.ActionError.NoSalt -> getString(R.string.kn_err_no_salt)
        is KachatNamesActions.ActionError.AlreadyClaiming ->
            getString(R.string.kn_err_claim_in_progress, com.kachat.app.models.KachatNameLabel.display(e.name))
        is KachatNamesActions.ActionError.InvalidKey -> {
            val what = when (m.removeSuffix(" is not a valid key (not on the secp256k1 curve).")) {
                "The new owner" -> getString(R.string.kn_the_new_owner)
                "Your key" -> getString(R.string.kn_your_key)
                "The buyer" -> getString(R.string.kn_the_buyer)
                else -> return m
            }
            getString(R.string.kn_err_invalid_key, what)
        }
        is KachatNamesActions.ActionError.RenewalNotOpen -> getString(R.string.kn_renewal_opens_on, KachatLive.day(e.opensMs))
        is KachatNamesActions.ActionError.PeriodFull -> getString(R.string.kn_err_period_full_longest, KachatLive.day(e.renewalOpensMs))
        is KachatNamesActions.ActionError.PeriodUnknown -> getString(R.string.kn_err_period_unknown)
        // localized on iOS too (ba07975)
        is KachatNamesActions.ActionError.OfferExpired -> getString(R.string.kn_err_offer_expired)
        is KachatNamesActions.ActionError.OfferDeclined -> getString(R.string.kn_err_offer_declined)
        // localized on iOS too (49c0baa)
        is KachatNamesActions.ActionError.OwnName -> getString(R.string.kn_err_offer_own_name)
        is KachatNamesActions.ActionError.OfferTooLong -> getString(R.string.kn_err_offer_max_days)
        // localized on iOS too (0312a3f)
        is KachatNamesActions.ActionError.OfferPastExpiry -> getString(R.string.kn_err_offer_past_expiry)
        // localized on iOS too (4f5d95e)
        is KachatNamesActions.ActionError.PriceChanged -> getString(R.string.kn_err_price_changed, KaspaUnit.groupedAmount(e.price))
        // localized on iOS too (7e2b6cd, 218dc42)
        is KachatNamesActions.ActionError.FeeChanged -> getString(R.string.kn_err_fee_changed, KaspaUnit.groupedAmount(e.fee))
        // localized on iOS too (dd836cb)
        is KachatNamesActions.ActionError.RegistrationNotOpen -> getString(R.string.kn_registration_not_open, KachatLive.day(e.opensMs))
        // localized on iOS too (71128c4)
        is KachatNamesActions.ActionError.ExpiredTooLongToRenew -> getString(R.string.kn_err_renew_expired_too_long)
        is KachatNamesActions.ActionError.OfferNameNotActive -> getString(R.string.kn_err_offer_name_not_active)
        is KachatNamesActions.ActionError.AcceptNameExpired -> getString(R.string.kn_err_accept_name_expired)
        is KachatNamesActions.ActionError.BuyNameExpired -> getString(R.string.names56_buy_name_expired)
        is KachatNamesService.ServiceError.RegistryUpgrading -> getString(R.string.kn_registry_being_upgraded)
        // localized on iOS too (ef6b21e)
        is KachatNamesService.ServiceError.TestnetOnly -> getString(R.string.kachat_names_not_live_here)
        // localized on iOS too (d36fc42 `wrongAddressNetwork`)
        is KachatNamesService.ServiceError.WrongAddressNetwork -> getString(R.string.kn_err_wrong_address_network)
        // the rest of the service's errors, localized on iOS too; their details (why, what,
        // transaction ids) stay as the code wrote them (iOS 5d9bb760, audit 2026-12-01 M11)
        is KachatNamesService.ServiceError.NoManifest -> getString(R.string.names_err_no_manifest, e.why)
        is KachatNamesService.ServiceError.DryRunManifest -> getString(R.string.names_err_dry_run_manifest)
        is KachatNamesService.ServiceError.WrongNodeNetwork ->
            getString(R.string.names_err_wrong_node_network, e.network, KachatNamesService.networkName)
        is KachatNamesService.ServiceError.KeyMismatch -> getString(R.string.names_err_key_mismatch)
        is KachatNamesService.ServiceError.NotOnChain -> getString(R.string.names_err_not_on_chain, e.what)
        is KachatNamesService.ServiceError.BadProfile -> getString(R.string.names_err_bad_profile, e.why)
        is KachatNamesService.ServiceError.SubmitMismatch -> getString(R.string.names_err_submit_mismatch, e.got, e.expected)
        is KachatNamesActions.ActionError.NotRegisterable -> when {
            m == "An expired name can't be listed. Renew it first." -> getString(R.string.kn_err_expired_list)
            m.endsWith(" is already registered.") -> getString(R.string.kn_err_already_registered, m.removeSuffix(" is already registered."))
            else -> m
        }
        // a dropped connection, a node or server that didn't answer: never the exception's own
        // developer text (audit LOW L12)
        is java.io.IOException, is io.grpc.StatusRuntimeException, is io.grpc.StatusException ->
            getString(R.string.send_failure_network_hint)
        // A sentence written for people as it is; else the driver's own notes, else one of a
        // few translated sentences picked from the detail, never the detail itself (iOS
        // 46bde0ad, audit 2026-12-01-2 L28).
        is KachatNames.Failure -> e.peopleSentence
            ?: kachatPendingError(m).takeIf { it != m }
            ?: kachatPendingError(e.shownKey)
        else -> kachatPendingError(m)
    }
}

/** The English sentences [KachatNames.Failure.shownKey] picks from, in the picked language. */
private fun Context.kachatShownFailure(key: String): String? = when (key) {
    KachatNames.Failure.SHOWN_UPGRADING -> getString(R.string.kn_registry_being_upgraded)
    KachatNames.Failure.SHOWN_UPDATE_K -> getString(R.string.names46_update_k_usernames)
    KachatNames.Failure.SHOWN_NOT_ENOUGH_KAS -> getString(com.kachat.app.services.WalletOnly.word(R.string.kn_not_enough_to_combine))
    KachatNames.Failure.SHOWN_NAME_LENGTH -> getString(R.string.kn_invalid_length)
    KachatNames.Failure.SHOWN_NAME_CHARACTERS -> getString(R.string.kn_invalid_chars)
    KachatNames.Failure.SHOWN_NAME_HYPHEN -> getString(R.string.kn_invalid_hyphen)
    KachatNames.Failure.SHOWN_STILL_LOADING -> getString(R.string.names46_usernames_still_loading)
    KachatNames.Failure.SHOWN_CANT_CHECK -> getString(R.string.kcn_kp_the_registry_can_t_be_checked_04a09)
    KachatNames.Failure.SHOWN_SOMETHING_WRONG -> getString(R.string.names46_usernames_went_wrong)
    else -> null
}

/** A registration's `lastError`: the driver's own messages are localized (iOS 1ed6e57). */
fun Context.kachatPendingError(m: String): String {
    FREEING_NAME.matchEntire(m)?.let { return getString(R.string.kn_freeing_name, it.groupValues[1]) }
    // a commit waiting for registry v5's migration deadline (iOS dd836cb)
    REGISTRATION_NOT_OPEN.matchEntire(m)?.groupValues?.get(1)?.toLongOrNull()?.let {
        return getString(R.string.kn_registration_not_open, KachatLive.day(it))
    }
    // a failure's shown sentence, kept by the driver (iOS 46bde0ad, audit 2026-12-01-2 L28)
    kachatShownFailure(m)?.let { return it }
    return when (m) {
        "The commit never reached the chain." -> getString(R.string.kn_err_commit_never)
        "The commit is no longer on chain." -> getString(R.string.kn_err_commit_gone)
        // the busy-network notes (iOS b219bb0)
        KachatNamesActions.COMMIT_WAITING_BUSY -> getString(R.string.kn_commit_waiting_busy)
        KachatNamesActions.COMMIT_SENT_AGAIN -> getString(R.string.kn_commit_sent_again)
        // combining many small coins first (iOS f1c16ec)
        KachatNamesActions.COMBINING_COINS -> getString(R.string.kn_combining_coins)
        KachatNamesActions.NOT_ENOUGH_TO_COMBINE -> getString(com.kachat.app.services.WalletOnly.word(R.string.kn_not_enough_to_combine))
        else -> when {
            // the builder's "<op>: insufficient funds: need ..." (audit LOW L12)
            m.contains("insufficient funds") -> getString(R.string.kn_err_not_enough_kas)
            // an exception with no message of its own, saved as its class name
            // ("java.net.SocketTimeoutException")
            DEVELOPER_TEXT.containsMatchIn(m) -> getString(R.string.send_failure_network_hint)
            else -> m
        }
    }
}

/** An exception's class name, which is all `toString()` gives for one with no message. */
private val DEVELOPER_TEXT = Regex("^(java|javax|kotlin|kotlinx|okhttp3|okio|io\\.grpc|android)\\.[\\w.$]+(Exception|Error)\\b")

/** [KachatNamesActions.freeingName] (iOS eea52b2). */
private val FREEING_NAME = Regex("Freeing (.+) for you\\.\\.\\.")

/** [KachatNamesActions.registrationNotOpenNote] (iOS dd836cb). */
private val REGISTRATION_NOT_OPEN = Regex("Names are moving to the new registry\\. New names can be claimed from (\\d+)\\.")

/** iOS `Haptics.success()`. */
private fun android.view.View.successHaptic() = com.kachat.app.util.Haptics.perform(this, com.kachat.app.util.IosHaptic.SUCCESS)

/** The device lock before any `.kachat` transaction is signed - the gate the seed phrase and
 *  private keys use (chat payments have none to copy), iOS `DeviceAuth.authenticate`. */
private fun Context.kachatAuthorize(onFailure: () -> Unit = {}, onSuccess: () -> Unit) {
    authenticateWithDeviceCredential(title = getString(R.string.kn_auth_reason), onSuccess = onSuccess, onFailure = onFailure)
}

// MARK: - The view model

/**
 * The live screens' state and services (iOS `KachatHubModel`, plus the singletons iOS reaches as
 * `.shared`). Hub state lives here; the detail and the sheets read the registry and run actions
 * through [registry] and [actions]. Created on testnet only - mainnet never constructs it: the
 * screens that show there (the hub's pages, Your Domains, an address's .kachat tab, the profile
 * editor) take a null model and draw their empty, "Coming soon" state (iOS 7227d69).
 */
@HiltViewModel
class KachatLiveViewModel @Inject constructor(
    val service: KachatNamesService,
    val registry: KachatNamesRegistry,
    val actions: KachatNamesActions,
    /** Social profiles (avatar, banner, bio) looked up on this device (iOS
     *  `KachatSocialImageResolver.shared`, ad32798). */
    val social: KachatSocialImageResolver,
    /** The chatting address's balance, which every name action spends from and pays back to
     *  (iOS `WalletManager.shared.currentWallet?.balanceSompi`, 8ecc38c). */
    val wallet: WalletService,
    /** The block explorer picked in Settings, for the finished-transaction sheet (iOS 0870fcc). */
    val settings: com.kachat.app.repository.AppSettingsRepository,
    private val walletManager: WalletManager,
    /** Own-address balance changes, which end the "not enough funds" popup's wait. */
    val addressActivity: com.kachat.app.services.AddressActivityNotifier,
) : ViewModel() {
    sealed class Search {
        object Idle : Search()
        object Checking : Search()
        data class Invalid(val name: String) : Search()
        class Free(val name: String, val gap: GapInfo?) : Search()
        class Registered(val info: NameInfo) : Search()
        class Failed(val error: Throwable) : Search()
    }

    /** null until the manifest is checked; false when it fails (the hub then stays a mockup). */
    var ready by mutableStateOf<Boolean?>(null); private set
    var setupError by mutableStateOf<Throwable?>(null); private set
    /** The manifest is for the previous registry (v1): the hub says "Setting up", calmly (iOS d2e0673). */
    var upgrading by mutableStateOf(false); private set
    var search by mutableStateOf<Search>(Search.Idle); private set
    var listings by mutableStateOf<List<NameInfo>>(emptyList()); private set
    var lapsed by mutableStateOf<List<NameInfo>>(emptyList()); private set
    /** Expired and still in grace: the Expired tab, with a countdown to each release (iOS cb3c27d). */
    var grace by mutableStateOf<List<NameInfo>>(emptyList()); private set
    var mine by mutableStateOf<List<NameInfo>>(emptyList()); private set
    var myOffers by mutableStateOf<List<OfferInfo>>(emptyList()); private set
    var activity by mutableStateOf<List<Event>>(emptyList()); private set
    var loadError by mutableStateOf<Throwable?>(null); private set
    var loaded by mutableStateOf(false); private set

    /** This wallet's x-only key. Read once here: it parses the account list, too slow per row. */
    var myKey by mutableStateOf(if (KachatNamesService.isLaunched) actions.myKey else null); private set
    /** Every key of this wallet - the chatting address's and each revealed spending address's
     *  ([KachatNamesActions.allOwnKeys], iOS d1026de). Worked out off the main thread on start and
     *  every reload; until then just the chatting key. */
    var ownKeys by mutableStateOf<List<ByteArray>>(listOfNotNull(myKey)); private set

    val isLive: Boolean get() = KachatLive.isEnabled && ready == true
    val graceMs: Long get() = registry.graceMs

    init {
        // iOS: onReceive(registry.$revision.dropFirst()) - the registry changed, reload the pages.
        if (KachatNamesService.isLaunched) {
            viewModelScope.launch {
                registry.revision.drop(1).collect { if (isLive) reload() }
            }
            // The connection is back: a screen that couldn't set up or load tries again at once,
            // instead of saying so until it's reopened or the app restarts.
            viewModelScope.launch {
                var seen = com.kachat.app.services.NetworkReturn.returns.value
                com.kachat.app.services.NetworkReturn.returns.collect { n ->
                    if (n == seen) return@collect
                    seen = n
                    if (ready == false || loadError != null) retryFailedLoad()
                }
            }
        }
    }

    /** Failed setups or loads in a row: the next automatic try waits longer ([scheduleRetry]). */
    private var failedLoads = 0
    private var retryJob: kotlinx.coroutines.Job? = null

    /** A failed setup or load is tried again on its own while the screen is open: 15 s after
     *  the first failure, doubling up to five minutes. */
    private fun scheduleRetry() {
        if (retryJob?.isActive == true) return
        failedLoads++
        val wait = (15_000L shl (failedLoads - 1).coerceIn(0, 5)).coerceAtMost(300_000L)
        retryJob = viewModelScope.launch {
            delay(wait)
            retryJob = null
            if (ready == false || loadError != null) retryFailedLoad()
        }
    }

    private suspend fun retryFailedLoad() {
        retryJob?.cancel()
        retryJob = null
        if (ready == true) reload() else start()
    }

    /** A key of this wallet: the chatting address or any revealed spending address (iOS d1026de
     *  `KachatLive.isMine`, IOS-085). */
    fun isMine(key: ByteArray): Boolean =
        myKey?.contentEquals(key) == true || ownKeys.any { it.contentEquals(key) }

    /** The chatting address's own key only: Set as Primary applies only to its names (iOS d1026de). */
    fun isChattingKey(key: ByteArray): Boolean = myKey?.contentEquals(key) == true

    /** Works [ownKeys] out again (cached per account and address count, so cheap after the first). */
    suspend fun loadOwnKeys() {
        val keys = actions.allOwnKeys()
        if (keys.size != ownKeys.size || keys.indices.any { !keys[it].contentEquals(ownKeys[it]) }) ownKeys = keys
    }

    suspend fun start() {
        if (!KachatLive.isEnabled) {
            ready = null
            return
        }
        myKey = actions.myKey
        loadOwnKeys()
        try {
            registry.prepare(forceSourceCheck = true)
            ready = true
            setupError = null
            upgrading = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ready = false
            upgrading = KachatNamesService.isRegistryUpgrading(e)
            setupError = e
            // this account's claims still load from disk; they're driven once the registry can be prepared (iOS 1c54aa68,
            // audit 2026-12-10-5 M3)
            actions.resume(drive = false)
            // a registry being upgraded stays so until an app update; anything else is retried
            if (!upgrading) scheduleRetry()
            return
        }
        actions.resume()
        // Coming back to the screen: the pages are loaded, so only a stale registry is refreshed
        // (the pages reload on its revision). A full refresh and reload ran on every appear.
        if (loaded && loadError == null) {
            registry.refreshIfStale()
            return
        }
        // A refresh that moved `revision` already reloads through the revision observer above;
        // reloading here as well ran the seven requests twice, side by side (iOS 9de981a).
        val before = registry.revision.value
        registry.refresh()
        if (registry.revision.value == before) reload()
    }

    suspend fun refresh() {
        // it couldn't be reached: tried again (iOS 3404f8b7)
        if (!isLive) {
            start()
            return
        }
        registry.refresh()
        reload()
    }

    suspend fun reload() {
        if (!isLive) return
        try {
            // cheapest first everywhere (iOS 47463893, owner 2026-12-16)
            listings = registry.listings().sortedWith(compareBy<NameInfo>({ it.price }, { it.display }))
            lapsed = registry.lapsed()
            grace = try {
                registry.inGrace()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // a failed read keeps what's on screen (iOS 2da5f4b)
                grace
            }
            // the chatting address and every used address of this wallet (iOS d1026de, IOS-085)
            loadOwnKeys()
            if (actions.myKey != null) {
                // An address whose history couldn't be read reads as unused: its names would
                // vanish, so a partial answer only fills an empty screen (audit LOW L11).
                val (names, offers) = try {
                    actions.ownNamesAndOffers(heldOnly = false, requireAllKeys = true)
                } catch (e: com.kachat.app.services.kachatnames.KachatNamesActions.IncompleteKeys) {
                    if (mine.isEmpty() && myOffers.isEmpty()) e.partial else mine to myOffers
                }
                mine = names
                myOffers = offers
                if (myOffers.isNotEmpty()) {
                    actions.refreshVirtualDaa()
                    // Your own expired offers come back to you on their own, and so do the ones
                    // whose name changed hands since you made them (iOS ba07975).
                    actions.returnExpiredOffers(myOffers)
                    actions.withdrawDeclinedOffers(myOffers)
                }
            } else {
                mine = emptyList()
                myOffers = emptyList()
            }
            activity = registry.activity()
            loadError = null
            failedLoads = 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = e
            scheduleRetry()
        }
        loaded = true
    }

    suspend fun lookup(text: String) {
        val typed = KachatNames.Codec.normalize(text)
        if (typed.isEmpty()) { search = Search.Idle; return }
        if (KachatLive.invalidReason(typed) != null) { search = Search.Invalid(typed); return }
        search = Search.Checking
        search = try {
            // an expired name past grace searches as free to claim (iOS eea52b2)
            when (val l = registry.claimLookup(typed)) {
                is Lookup.Registered -> Search.Registered(l.info)
                is Lookup.Free -> Search.Free(l.name, l.gap)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Search.Failed(e)
        }
    }

    /** Runs [block] past the screen's life: a send must not be cancelled by closing its sheet
     *  (iOS's unstructured `Task`). */
    fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    /** "Address #3" (or its name) for one of this wallet's addresses, else null
     *  ([WalletManager.ownAddressLabel], iOS 6e938ff). Off the main thread: it derives on a miss. */
    suspend fun ownAddressLabel(address: String): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        runCatching { walletManager.ownAddressLabel(address) }.getOrNull()
    }
}

// MARK: - Small building blocks

/** The app's glass card (iOS `kachatGlass`): the material surface, rounded, a 0.8 white hairline
 *  at 18% and a soft shadow (black at 10%, radius 8, 4 down). */
internal fun Modifier.kachatGlass(colors: com.kachat.app.ui.theme.AppColors, radius: Int = 16): Modifier =
    this.iosShadow(radius.dp, Color.Black.copy(alpha = 0.10f), 8.dp, 4.dp)
        .clip(RoundedCornerShape(radius.dp))
        .background(colors.surface)
        // the theme's hairline (KPalette.hairline), so the edge shows on a white page too (iOS 1c54aa68, audit 2026-12-10-6 UI)
        .border(0.8.dp, if (colors.isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.10f), RoundedCornerShape(radius.dp))

/** "Testnet", on testnet only: mainnet's names are the real ones and need no label (iOS ef6b21e). */
@Composable
fun KachatTestnetBadge() {
    if (KachatNamesService.networkName == "mainnet") return
    val colors = LocalAppColors.current
    Text(
        stringResource(R.string.testnet),
        color = colors.warning,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(colors.warning.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

@Composable
private fun KachatStatusPill(status: Status) {
    val colors = LocalAppColors.current
    val color = when (status) {
        Status.ACTIVE -> colors.success
        // red, not orange, so an expired name isn't missed (iOS b49a021d)
        Status.GRACE -> colors.danger
        // past grace a name is free to claim (iOS eea52b2)
        Status.LAPSED -> colors.success
    }
    val text = when (status) {
        Status.ACTIVE -> R.string.active
        Status.GRACE -> R.string.kn_status_expired
        Status.LAPSED -> R.string.kn_available
    }
    Text(
        stringResource(text),
        color = color,
        fontWeight = FontWeight.Bold,
        fontSize = 11.sp,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 3.dp)
    )
}

/** The green "Available" capsule of a name that is free to claim (iOS f420343). */
@Composable
private fun KachatAvailablePill() {
    val colors = LocalAppColors.current
    Text(
        stringResource(R.string.kn_available),
        color = colors.success,
        fontWeight = FontWeight.Bold,
        fontSize = 12.sp,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(colors.success.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 4.dp)
    )
}

@Composable
private fun KachatLiveSectionHeader(title: String, detail: String?) {
    val colors = LocalAppColors.current
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        if (detail != null) Text(detail, color = colors.textSecondary, fontSize = 12.sp)
    }
}

/** An empty list's line, or a spinner while loading ([text] null). */
@Composable
internal fun KachatLiveEmpty(text: String?) {
    val colors = LocalAppColors.current
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).kachatGlass(colors).padding(vertical = 18.dp),
        contentAlignment = Alignment.Center
    ) {
        if (text != null) Text(text, color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
        else IosActivityIndicator(color = KaspaTeal)
    }
}

@Composable
private fun KachatGlassList(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).kachatGlass(LocalAppColors.current), content = content)
}

@Composable
private fun KachatRowDivider(start: Int) {
    HorizontalDivider(Modifier.padding(start = start.dp), color = LocalAppColors.current.divider, thickness = 0.5.dp)
}

/** iOS `.bordered` / `.borderedProminent` buttons: a tinted capsule, or the filled accent one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KachatButton(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    prominent: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
    large: Boolean = false,
    /** iOS `.controlSize(.small)`: a capsule exactly 28 tall, 10 either side of the title. */
    small: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalAppColors.current
    val tint = if (destructive) colors.danger else KaspaTeal
    // iOS's small control is 28 tall with 15pt type. Material holds every button to 40 dp
    // (ButtonDefaults.MinHeight) inside a 48 dp touch box; both give way here, for this size only:
    // a set minimum stops the 40 dp default applying, and the touch box isn't enforced.
    CompositionLocalProvider(LocalMinimumInteractiveComponentEnforcement provides !small) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = if (small) modifier.defaultMinSize(minWidth = 1.dp, minHeight = 28.dp) else modifier,
        contentPadding = when {
            large -> PaddingValues(horizontal = 12.dp, vertical = 12.dp)
            small -> PaddingValues(horizontal = 10.dp, vertical = 0.dp)
            else -> PaddingValues(horizontal = 14.dp, vertical = 6.dp)
        },
        colors = if (prominent) {
            ButtonDefaults.buttonColors(containerColor = tint, contentColor = Color.Black)
        } else {
            ButtonDefaults.buttonColors(containerColor = tint.copy(alpha = 0.15f), contentColor = tint)
        }
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            title,
            fontWeight = if (prominent) FontWeight.Bold else FontWeight.SemiBold,
            fontSize = 15.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
    }
}

/** iOS's segmented Picker (the same control the offer mockup draws). */
@Composable
private fun KachatSegmented(titles: List<String>, selected: Int, inset: Boolean = true, onSelect: (Int) -> Unit) {
    com.kachat.app.ui.screens.chess.ChessSegmentedPicker(titles, selected, onSelect, Modifier.fillMaxWidth().padding(if (inset) 8.dp else 0.dp))
}

/** "1 year" / "2 years", or on a short clock (testnet) "10m" / "20m" (iOS 49c0baa `KachatYearsText`). */
@Composable
private fun yearsText(years: Int, params: Params?): String = when {
    !KachatLive.yearlyPeriods(params) -> KachatLive.duration(years * (params?.periodMs ?: KachatNames.YEAR_MS), LocalContext.current)
    years == 1 -> stringResource(R.string.kn_one_year)
    else -> stringResource(R.string.kn_n_years, years)
}

/** "Price per year", or on a short clock "Price per 10m" (iOS 49c0baa `pricePerPeriodTitle`). */
@Composable
private fun pricePerPeriodTitle(params: Params?): String =
    if (KachatLive.yearlyPeriods(params)) stringResource(R.string.kn_price_per_year)
    else stringResource(R.string.kn_price_per_period, yearsText(1, params))

/** A Form section: header, the rounded card, and its footer. */
@Composable
private fun FormSection(
    header: String? = null,
    footer: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.padding(bottom = 16.dp)) {
        SettingsSection(title = header, content = content)
        footer?.invoke()
    }
}

/** iOS section footer, in any colour (red errors, green "Saved"). */
@Composable
private fun FormFooter(text: String, color: Color = LocalAppColors.current.textSecondary) {
    Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = color, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
}

/** A Form row: title left, value right (iOS `LabeledRow`). */
@Composable
private fun LabeledRow(title: String, value: String, bold: Boolean = false) {
    val colors = LocalAppColors.current
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = colors.textPrimary, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
        Spacer(Modifier.width(12.dp))
        Text(
            value,
            color = colors.textPrimary,
            fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}

/** A row with a spinner where the value goes (iOS `HStack { Text; Spacer; ProgressView }`). */
@Composable
private fun LoadingRow(title: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = LocalAppColors.current.textPrimary, modifier = Modifier.weight(1f))
        IosActivityIndicator(color = KaspaTeal, modifier = Modifier.size(18.dp))
    }
}

/** A Form's button row: centered, accent (red when destructive), grey when disabled. */
@Composable
private fun FormButtonRow(title: String, enabled: Boolean, busy: Boolean = false, destructive: Boolean = false, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    Box(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled && !busy, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (busy) {
            IosActivityIndicator(color = KaspaTeal)
        } else {
            Text(
                title,
                color = if (!enabled) colors.textTertiary else if (destructive) colors.danger else KaspaTeal,
                fontWeight = FontWeight.SemiBold,
                fontSize = 17.sp,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp)
            )
        }
    }
}

/** A sheet: a Form with its title, Cancel top left (Done top right once it is finished). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KachatLiveForm(
    title: String,
    onClose: () -> Unit,
    finished: Boolean = false,
    /** Held by the caller when the form steps away and comes back (a review shown in its place)
     *  and has to come back where it was, as under an iOS sheet. */
    scrollState: androidx.compose.foundation.ScrollState = rememberScrollState(),
    /** The bar's top-right button while the form isn't finished (Edit KaChat Profile's Save, iOS 22ddf6e1). */
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onClose)
    IosSheetPage(grouped = true) {
    val colors = LocalAppColors.current
    Scaffold(
        containerColor = colors.background,
        contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0),
        topBar = {
            CenterAlignedTopAppBar(
                windowInsets = androidx.compose.foundation.layout.WindowInsets(0),
                title = { Text(title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                // iOS 26: the bar's buttons on glass capsules, 16 in from the edges.
                navigationIcon = {
                    if (!finished) SheetBarButton(stringResource(R.string.cancel), onClick = onClose, modifier = Modifier.padding(start = 12.dp))
                },
                actions = {
                    if (finished) SheetBarButton(stringResource(R.string.done), onClick = onClose, modifier = Modifier.padding(end = 12.dp))
                    else trailing?.invoke()
                },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(scrollState).padding(16.dp).padding(bottom = 40.dp),
            content = content,
        )
    }
    }
}

// MARK: - Name tiles

/**
 * A square tile for one name in the marketplace grids (For sale, Available; iOS 27a4f39
 * `KachatNameTile`): the full name - it wraps onto more lines, never truncates, and the tile grows
 * to fit - bare, no ".kachat" (iOS 522fd9f4), then the footer: the price asked, and any button. Centered
 * (iOS c488d1d). [name] null
 * draws the tile's shape redacted (the preview pages: no invented name). [onClick] opens the name;
 * a button in [footer] keeps its own tap.
 */
@Composable
fun KachatNameTile(
    name: String?,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    footer: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalAppColors.current
    val redacted = colors.textSecondary.copy(alpha = 0.25f)
    Column(
        modifier.fillMaxWidth().heightIn(min = 140.dp).kachatGlass(colors)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (name != null) {
                // bare, never with the ending (owner, iOS 522fd9f4)
                Text(name, color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 17.sp, textAlign = TextAlign.Center)
            } else {
                Box(Modifier.size(90.dp, 17.dp).clip(RoundedCornerShape(4.dp)).background(redacted))
                Box(Modifier.size(44.dp, 12.dp).clip(RoundedCornerShape(4.dp)).background(redacted))
            }
        }
        footer()
        Spacer(Modifier.weight(1f))
    }
}

/** Two tiles per row (iOS 27a4f39 `KachatNameGrid`). */
@Composable
fun <T> KachatNameGrid(items: List<T>, tile: @Composable (T) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                row.forEach { item -> Box(Modifier.weight(1f)) { tile(item) } }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/**
 * One line that shrinks to fit rather than being cut, down to [minScale] of its size (iOS
 * `.lineLimit(1).minimumScaleFactor`). Past that it is cut by [overflow]: [TextOverflow.Clip] by
 * default, [TextOverflow.Ellipsis] to end with "…" the way iOS does.
 *
 * The size is worked out in the layout pass itself (audit 2026-11-29 U1/U2), not by stepping the
 * font down a little per frame: it measures once at [fontSize] and, only when that overflows,
 * goes straight to the width that fits (see [FitTextScale]). It grows back when given more room,
 * and its intrinsic widths are steady - the max is the full-size width, the min the width at
 * [minScale] - so a parent that reads them (the card name row's quantum tag) doesn't ratchet.
 */
@Composable
internal fun KachatFitText(
    text: String,
    color: Color,
    fontSize: androidx.compose.ui.unit.TextUnit = 15.sp,
    fontWeight: FontWeight = FontWeight.SemiBold,
    fontFamily: FontFamily? = null,
    minScale: Float = 0.7f,
    textAlign: TextAlign? = null,
    modifier: Modifier = Modifier,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    // The same style a Material Text with these arguments would draw with.
    val local = LocalTextStyle.current
    val resolvedColor = if (color != Color.Unspecified) color
        else if (local.color != Color.Unspecified) local.color else LocalContentColor.current
    var style = local.merge(
        androidx.compose.ui.text.TextStyle(color = resolvedColor, fontSize = fontSize, fontWeight = fontWeight, fontFamily = fontFamily),
    )
    if (textAlign != null) style = style.copy(textAlign = textAlign)
    val holder = remember { FitTextHolder() }
    val policy = remember(text, style, minScale, overflow, measurer) {
        FitTextMeasurePolicy(androidx.compose.ui.text.AnnotatedString(text), style, minScale, overflow, measurer, holder)
    }
    androidx.compose.ui.layout.Layout(
        modifier = modifier
            .semantics { this.text = androidx.compose.ui.text.AnnotatedString(text) }
            .drawBehind { holder.result?.let { drawText(it) } },
        measurePolicy = policy,
    )
}

/** The text [KachatFitText] laid out last, drawn by its draw pass (a state, so a new layout redraws). */
private class FitTextHolder {
    var result by mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null)
}

private class FitTextMeasurePolicy(
    private val text: androidx.compose.ui.text.AnnotatedString,
    private val style: androidx.compose.ui.text.TextStyle,
    private val minScale: Float,
    private val overflow: TextOverflow,
    private val measurer: androidx.compose.ui.text.TextMeasurer,
    private val holder: FitTextHolder,
) : androidx.compose.ui.layout.MeasurePolicy {

    private fun at(
        scale: Float,
        cut: TextOverflow,
        constraints: androidx.compose.ui.unit.Constraints,
        density: androidx.compose.ui.unit.Density,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
    ): androidx.compose.ui.text.TextLayoutResult = measurer.measure(
        text = text,
        style = if (scale >= 1f) style else style.copy(fontSize = style.fontSize * scale),
        overflow = cut,
        softWrap = false,
        maxLines = 1,
        constraints = constraints,
        layoutDirection = layoutDirection,
        density = density,
    )

    /** The text at the largest scale (down to [minScale]) that fits [constraints], cut by [overflow] past that. */
    private fun fit(
        constraints: androidx.compose.ui.unit.Constraints,
        density: androidx.compose.ui.unit.Density,
        layoutDirection: androidx.compose.ui.unit.LayoutDirection,
    ): androidx.compose.ui.text.TextLayoutResult {
        val full = at(1f, TextOverflow.Clip, constraints, density, layoutDirection)
        if (!full.hasVisualOverflow) return full
        var scale = 1f
        var result = full
        if (minScale < 1f && style.fontSize.isSp) {
            val natural = full.multiParagraph.intrinsics.maxIntrinsicWidth
            val maxWidth = if (constraints.hasBoundedWidth) constraints.maxWidth else Int.MAX_VALUE
            scale = FitTextScale.first(natural, maxWidth, minScale)
            result = at(scale, TextOverflow.Clip, constraints, density, layoutDirection)
            var tries = 0
            while (result.hasVisualOverflow && scale > minScale && tries++ < FitTextScale.MAX_TRIES) {
                scale = FitTextScale.next(scale, minScale)
                result = at(scale, TextOverflow.Clip, constraints, density, layoutDirection)
            }
            if (result.hasVisualOverflow && scale > minScale) {
                scale = minScale
                result = at(scale, TextOverflow.Clip, constraints, density, layoutDirection)
            }
        }
        return if (!result.hasVisualOverflow || overflow == TextOverflow.Clip) result
            else at(scale, overflow, constraints, density, layoutDirection)
    }

    override fun androidx.compose.ui.layout.MeasureScope.measure(
        measurables: List<androidx.compose.ui.layout.Measurable>,
        constraints: androidx.compose.ui.unit.Constraints,
    ): androidx.compose.ui.layout.MeasureResult {
        val result = fit(constraints, this, layoutDirection)
        holder.result = result
        return layout(
            result.size.width,
            result.size.height,
            mapOf(
                androidx.compose.ui.layout.FirstBaseline to kotlin.math.round(result.firstBaseline).toInt(),
                androidx.compose.ui.layout.LastBaseline to kotlin.math.round(result.lastBaseline).toInt(),
            ),
        ) {}
    }

    private fun widthAt(scale: Float, scope: androidx.compose.ui.layout.IntrinsicMeasureScope): Int =
        kotlin.math.ceil(
            at(scale, TextOverflow.Clip, androidx.compose.ui.unit.Constraints(), scope, scope.layoutDirection)
                .multiParagraph.intrinsics.maxIntrinsicWidth,
        ).toInt()

    /** Its full-size width, steady whatever size it's drawn at. */
    override fun androidx.compose.ui.layout.IntrinsicMeasureScope.maxIntrinsicWidth(
        measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>,
        height: Int,
    ): Int = widthAt(1f, this)

    /** The narrowest it goes before it's cut: its width at [minScale]. */
    override fun androidx.compose.ui.layout.IntrinsicMeasureScope.minIntrinsicWidth(
        measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>,
        height: Int,
    ): Int = if (minScale < 1f && style.fontSize.isSp) widthAt(minScale, this) else widthAt(1f, this)

    override fun androidx.compose.ui.layout.IntrinsicMeasureScope.minIntrinsicHeight(
        measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>,
        width: Int,
    ): Int = fit(androidx.compose.ui.unit.Constraints(maxWidth = width), this, layoutDirection).size.height

    override fun androidx.compose.ui.layout.IntrinsicMeasureScope.maxIntrinsicHeight(
        measurables: List<androidx.compose.ui.layout.IntrinsicMeasurable>,
        width: Int,
    ): Int = fit(androidx.compose.ui.unit.Constraints(maxWidth = width), this, layoutDirection).size.height
}

// MARK: - Hub: search result

/** A free name to claim, and the gap it is in. */
class KachatClaimTarget(val name: String, val gap: GapInfo)

/** The live search result under the hub's search field: Available (no price: iOS 05db583) and
 *  Claim, or Taken; a registered name opens its detail. */
@Composable
fun KachatLiveSearchResult(
    vm: KachatLiveViewModel,
    typed: String,
    onOpen: (NameInfo) -> Unit,
    onClaim: (KachatClaimTarget) -> Unit,
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    LaunchedEffect(typed) {
        delay(350)
        vm.lookup(typed)
    }
    val name = KachatNames.Codec.normalize(typed)

    @Composable
    fun row(subtitle: String) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(com.kachat.app.models.KachatNameLabel.display(name), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = colors.textSecondary, fontSize = 12.sp)
        }
    }

    Box(Modifier.fillMaxWidth().kachatGlass(colors, 12).padding(12.dp)) {
        when (val s = vm.search) {
            is KachatLiveViewModel.Search.Registered -> if (s.info.name == name) {
                val n = s.info
                Row(Modifier.fillMaxWidth().clickable { onOpen(n) }, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(n.display, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        when (n.status(vm.graceMs)) {
                            Status.ACTIVE -> Text(
                                when {
                                    vm.isMine(n.owner) -> stringResource(R.string.kn_yours)
                                    n.isListed -> stringResource(R.string.kn_taken_for_sale, KaspaUnit.groupedAmount(n.price))
                                    else -> stringResource(R.string.kn_taken)
                                },
                                color = colors.textSecondary, fontSize = 12.sp
                            )
                            Status.GRACE -> Text(stringResource(R.string.kn_search_grace), color = colors.warning, fontSize = 12.sp)
                            // never reached: a lapsed name searches as free to claim (`claimLookup`, iOS eea52b2)
                            Status.LAPSED -> Unit
                        }
                    }
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = colors.textTertiary, modifier = Modifier.size(20.dp))
                }
            } else SearchChecking(name)
            is KachatLiveViewModel.Search.Free -> if (s.name == name) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(com.kachat.app.models.KachatNameLabel.display(s.name), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        // no price here: a name's first year and later years cost differently (the
                        // claim's "For how long?" shows each; iOS 05db583)
                        Text(stringResource(R.string.kn_available), color = colors.success, fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    val gap = s.gap
                    KachatButton(stringResource(R.string.km_claim), prominent = true, enabled = gap != null, large = true) {
                        if (gap != null) onClaim(KachatClaimTarget(s.name, gap))
                    }
                }
            } else SearchChecking(name)
            is KachatLiveViewModel.Search.Invalid -> row(stringResource(KachatLive.invalidReason(name) ?: R.string.kn_not_valid_name))
            is KachatLiveViewModel.Search.Failed -> row(context.kachatErrorText(s.error))
            else -> SearchChecking(name)
        }
    }
}

@Composable
private fun SearchChecking(name: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(com.kachat.app.models.KachatNameLabel.display(name), color = LocalAppColors.current.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        IosActivityIndicator(color = KaspaTeal, modifier = Modifier.size(20.dp))
    }
}

// MARK: - A finished transaction

/** A name transaction that went out: what it did and its id, for [KachatTxDoneSheet] (iOS
 *  `KachatTxDone`, 0870fcc). [accepted]: already known to be in a block (a registration the
 *  driver saw land) - no progress to follow (iOS e426432). */
data class KachatTxDone(
    val txId: String,
    @StringRes val title: Int = R.string.kn_done_tx_sent,
    val accepted: Boolean = false,
    /** A line under the headline - a registration says how much stays locked with the name (iOS b3b62f5). */
    val note: String? = null,
)

/**
 * The receipt every name transaction ends on, in the Send receipt's style (iOS e426432
 * `KachatTxDoneSheet`): what it does, its progress followed on a node - sent, in a block, showing
 * in KaChat ([KachatNamesActions.txStages]) - and the transaction id as a link to the block
 * explorer picked in Settings (the testnet-10 one on testnet), opened in the in-app browser over
 * the sheet. Closing it early is fine: the change still lands.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KachatTxDoneSheet(done: KachatTxDone, onDismiss: () -> Unit, vm: KachatLiveViewModel = hiltViewModel()) {
    val explorer by vm.settings.kaspaExplorer.collectAsState(initial = com.kachat.app.models.KaspaExplorer.default)
    val explorerUrl = explorer.txUrl(done.txId)
    val stages by vm.actions.txStages.collectAsState()
    val stage = stages[done.txId] ?: if (done.accepted) KachatNamesActions.TxStage.SHOWN else KachatNamesActions.TxStage.SENT
    var browserUrl by remember { mutableStateOf<String?>(null) }

    // a transaction this sheet wasn't handed by `perform` (a profile save): follow it here
    LaunchedEffect(done.txId) {
        if (vm.actions.txStages.value[done.txId] == null && !done.accepted) vm.actions.follow(done.txId, null)
    }

    com.kachat.app.ui.theme.IosSheetColors {
        val colors = LocalAppColors.current
        // Floats on its fitted height, as iOS 26's does.
        ModalBottomSheet(
            scrimColor = com.kachat.app.ui.theme.IosSheetScrim,
            modifier = Modifier.iosFloatingSheet(),
            shape = IosFloatingSheetShape,
            tonalElevation = com.kachat.app.ui.theme.IosSheetTonalElevation,
            windowInsets = androidx.compose.foundation.layout.WindowInsets.statusBars,
            onDismissRequest = onDismiss,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = colors.background,
            dragHandle = null,
        ) {
            // The sheet runs down behind the navigation bar, as iOS's does behind the home indicator;
            // its content stays above it. As tall as it is, never a fixed height: taller than the
            // screen, the rest scrolls (iOS 1c54aa68 `.fittedSheetDetent(estimate: 520)` with 16 more
            // below, audit 2026-12-10-6 L9), the grabber drawn over the content.
            Column(Modifier.navigationBarsPadding()) {
                Box(Modifier.fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 36.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.padding(top = 28.dp).height(52.dp), contentAlignment = Alignment.Center) {
                            when (stage) {
                                KachatNamesActions.TxStage.SHOWN ->
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, tint = colors.success, modifier = Modifier.size(52.dp))
                                KachatNamesActions.TxStage.DROPPED ->
                                    Icon(Icons.Default.Error, contentDescription = null, tint = colors.warning, modifier = Modifier.size(52.dp))
                                else -> IosActivityIndicator(color = colors.textSecondary, modifier = Modifier.size(36.dp))
                            }
                        }
                        Text(
                            stringResource(done.title), color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp,
                            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp, start = 24.dp, end = 24.dp)
                        )
                        Text(
                            stringResource(
                                when (stage) {
                                    KachatNamesActions.TxStage.SENT, KachatNamesActions.TxStage.IN_MEMPOOL -> R.string.kn_tx_stage_waiting
                                    KachatNamesActions.TxStage.ACCEPTED -> R.string.kn_tx_stage_in_block
                                    KachatNamesActions.TxStage.SHOWN -> R.string.kn_tx_stage_done
                                    KachatNamesActions.TxStage.DROPPED -> R.string.kn_tx_stage_dropped
                                }
                            ),
                            color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 4.dp, start = 28.dp, end = 28.dp)
                        )

                        done.note?.let { note ->
                            Row(
                                Modifier.padding(top = 12.dp, start = 20.dp, end = 20.dp).fillMaxWidth().sendKaspaGlass(14.dp).padding(12.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Icon(Icons.Default.Lock, contentDescription = null, tint = KaspaTeal, modifier = Modifier.padding(top = 1.dp).size(15.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(note, color = KaspaTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Start)
                            }
                        }

                        KachatTxStageSteps(done.txId, accepted = done.accepted, vm = vm, modifier = Modifier.padding(top = 18.dp, start = 20.dp, end = 20.dp))

                        Row(
                            Modifier.padding(top = 12.dp, start = 20.dp, end = 20.dp).fillMaxWidth().sendKaspaGlass(14.dp)
                                .clickable(enabled = explorerUrl != null) {
                                    // K's own Explorer (iOS bfb902b7): its page, not a website. The
                                    // in-app browser takes only http(s): anything else showed a blank
                                    // page there (iOS d88891ea, audit 2026-11-27 M9).
                                    if (com.kachat.app.services.explorer.ExplorerDeepLink.openIfLink(explorerUrl)) onDismiss()
                                    else if (com.kachat.app.services.explorer.ExplorerDeepLink.isWebLink(explorerUrl)) browserUrl = explorerUrl
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            // iOS truncates in the middle: the start and the end of a txid are what people compare.
                            val id = done.txId
                            Text(
                                if (id.length > 36) "${id.take(17)}...${id.takeLast(17)}" else id,
                                color = KaspaTeal, fontSize = 13.sp, fontFamily = FontFamily.Monospace, maxLines = 1,
                                overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                            )
                            Spacer(Modifier.width(6.dp))
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(15.dp))
                        }
                        Text(
                            stringResource(R.string.kn_tap_tx_explorer), color = colors.textSecondary, fontSize = 12.sp,
                            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp, start = 20.dp, end = 20.dp)
                        )

                        Box(
                            Modifier.padding(top = 18.dp, start = 20.dp, end = 20.dp).fillMaxWidth().clip(CircleShape).background(KaspaTeal)
                                .clickable(onClick = onDismiss).padding(vertical = 14.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(stringResource(R.string.done), color = Color.Black, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                        }
                    }
                    IosSheetGrabber(Modifier.align(Alignment.TopCenter))
                }
            }
        }
    }

    browserUrl?.let { url ->
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { browserUrl = null },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)
        ) {
            com.kachat.app.ui.screens.ForceFullScreenDialogWindow()
            InAppBrowserScreen(url = url, title = runCatching { java.net.URI(url).host }.getOrNull() ?: "", onClose = { browserUrl = null })
        }
    }
}

/**
 * A name transaction's progress, followed on a node: sent, in a block, showing in KaPay (iOS
 * 5bab351 `KachatTxStageSteps`). In the receipt half sheet ([KachatTxDoneSheet]) and on the
 * swipe-up screen after a purchase ([KachatTxSheet] with a [KachatSwipeUp]). [accepted]: already
 * known to be in a block.
 */
@Composable
fun KachatTxStageSteps(txId: String, vm: KachatLiveViewModel, modifier: Modifier = Modifier, accepted: Boolean = false) {
    val stages by vm.actions.txStages.collectAsState()
    val stage = stages[txId] ?: if (accepted) KachatNamesActions.TxStage.SHOWN else KachatNamesActions.TxStage.SENT
    val inBlock = stage == KachatNamesActions.TxStage.ACCEPTED || stage == KachatNamesActions.TxStage.SHOWN
    Column(
        modifier.fillMaxWidth().sendKaspaGlass(16.dp).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        KachatTxStep(stringResource(R.string.kn_step_sent), done = true)
        KachatTxStep(stringResource(R.string.kn_step_in_block), done = inBlock, active = !inBlock && stage != KachatNamesActions.TxStage.DROPPED)
        KachatTxStep(stringResource(R.string.kn_step_updated), done = stage == KachatNamesActions.TxStage.SHOWN, active = stage == KachatNamesActions.TxStage.ACCEPTED)
    }
}

/** One step of the receipt: a green check when done, a spinner while it's the one in progress,
 *  else an empty circle (iOS e426432 `step`). */
@Composable
private fun KachatTxStep(title: String, done: Boolean, active: Boolean = false) {
    val colors = LocalAppColors.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(20.dp), contentAlignment = Alignment.Center) {
            when {
                done -> Icon(Icons.Default.CheckCircle, contentDescription = null, tint = colors.success, modifier = Modifier.size(20.dp))
                active -> IosActivityIndicator(color = colors.textSecondary, modifier = Modifier.size(16.dp))
                else -> Icon(Icons.Default.RadioButtonUnchecked, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(title, color = if (done || active) colors.textPrimary else colors.textSecondary, fontSize = 15.sp)
    }
}

// MARK: - Registrations in flight

/**
 * iOS's sheet grabber: the short rounded bar a sheet with more than one detent shows at its top
 * (the medium and large stops here), 5 high and 36 wide, 5 below the sheet's edge.
 */
@Composable
private fun KachatSheetGrabber() {
    Box(Modifier.fillMaxWidth().padding(top = 5.dp, bottom = 5.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(width = 36.dp, height = 5.dp).clip(CircleShape).background(LocalAppColors.current.textSecondary.copy(alpha = 0.5f)))
    }
}

/**
 * A registration's progress (iOS 61fb0fc `KachatRegistrationProgressSheet`'s body): "Claiming
 * name.kachat", the registration card, and - while it still needs the app - the keep-open note.
 * Claiming takes the app being open (the commit has to age about a minute before the name
 * registers). Swiping its half sheet away leaves the claim running: the .kachat screen's claims
 * button ([KachatClaimsButton]) lists it (iOS b219bb0). Shown by the claim sheet itself once Claim
 * went through, and by [KachatRegistrationPresenter] after a relaunch.
 */
@Composable
private fun KachatRegistrationProgressContent(registration: PendingRegistration, vm: KachatLiveViewModel) {
    val colors = LocalAppColors.current
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            stringResource(R.string.kn_claiming_name, com.kachat.app.models.KachatNameLabel.display(registration.name)),
            color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, textAlign = TextAlign.Center,
            // 22 from the sheet's top edge, the grabber's 10 included
            modifier = Modifier.padding(top = 12.dp, start = 24.dp, end = 24.dp)
        )
        KachatRegistrationCard(registration, vm)
        if (registration.needsDriving) {
            Text(
                stringResource(R.string.kn_keep_open_claiming),
                color = colors.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp)
            )
        }
    }
}

/**
 * The app-level progress sheet (iOS `KachatRegistrationPresenter`, on MainTabView): brings a claim
 * still in progress back up once when the app starts (a claim needs the app open to finish;
 * [KachatNamesActions.autoPresentedRegistration]). A half sheet - medium, draggable to large -
 * that swiping away (or Back) closes, leaving the claim running; it closes by itself once the
 * registration is dismissed (Done) or its commit was cancelled (iOS b219bb0). Launched networks
 * only.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KachatRegistrationPresenter() {
    if (!KachatNamesService.isLaunched) return
    val vm: KachatLiveViewModel = hiltViewModel()
    val pending by vm.actions.pending.collectAsState()
    val shownId by vm.actions.autoPresentedRegistration.collectAsState()
    val id = shownId ?: return
    val registration = pending.firstOrNull { it.id == id }
    key(id) {
        val sheetState = rememberModalBottomSheetState()
        fun clear() {
            if (vm.actions.autoPresentedRegistration.value == id) vm.actions.autoPresentedRegistration.value = null
        }
        // closes once the registration is dismissed (Done) or its commit was cancelled
        val over = registration?.isOpen != true
        LaunchedEffect(over) {
            if (over) {
                try {
                    sheetState.hide()
                } finally {
                    clear()
                }
            }
        }
        com.kachat.app.ui.theme.IosSheetColors {
            ModalBottomSheet(
                scrimColor = com.kachat.app.ui.theme.IosSheetScrim,
                shape = com.kachat.app.ui.theme.IosSheetShape,
                tonalElevation = com.kachat.app.ui.theme.IosSheetTonalElevation,
                windowInsets = androidx.compose.foundation.layout.WindowInsets.statusBars,
                onDismissRequest = { clear() },
                sheetState = sheetState,
                containerColor = LocalAppColors.current.background,
                dragHandle = { KachatSheetGrabber() },
            ) {
                // The sheet runs down behind the navigation bar, as iOS's does behind the home indicator;
                // its content stays above it.
                Column(Modifier.navigationBarsPadding()) {
                    if (registration != null) KachatRegistrationProgressContent(registration, vm)
                }
            }
        }
    }
}

/**
 * The claims button on a .kachat page's bar (iOS b219bb0 `KachatClaimsButton`; the screen itself
 * lists them under the search, iOS 5848fb0):
 * the names being claimed right now (and finished ones not yet dismissed), with a count. Hidden
 * when there are none, and where the registry isn't launched.
 */
@Composable
fun KachatClaimsButton(vm: KachatLiveViewModel) {
    if (!KachatNamesService.isLaunched) return
    val pending by vm.actions.pending.collectAsState()
    val open = KachatNamesActions.openRegistrations(pending)
    var showList by remember { mutableStateOf(false) }
    if (open.isNotEmpty()) {
        val label = stringResource(R.string.kn_names_being_claimed)
        // A 44 item on the bar's glass, beside "How it works" (a Material IconButton is 48 and
        // would stretch the shared capsule).
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(44.dp)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .clickable { showList = true }
                .semantics { contentDescription = label },
        ) {
            Box {
                Icon(com.kachat.app.ui.theme.IosSymbols.Hourglass, contentDescription = null, tint = KaspaTeal)
                Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 9.dp, y = (-8).dp)
                        .defaultMinSize(minWidth = 15.dp, minHeight = 15.dp)
                        .clip(RoundedCornerShape(50)).background(KaspaTeal)
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    // black on the accent (iOS 1c54aa68, audit 2026-12-10-6 UI3)
                    Text("${open.size}", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = 10.sp, lineHeight = 15.sp)
                }
            }
        }
    }
    if (showList) KachatClaimsListSheet(vm, onDismiss = { showList = false })
}

/**
 * Every open claim with its progress: the list behind [KachatClaimsButton] (iOS b219bb0
 * `KachatClaimsListSheet`). A half sheet - medium, draggable to large - titled "Claiming" with
 * Done; it closes by itself once the last claim is dismissed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KachatClaimsListSheet(vm: KachatLiveViewModel, onDismiss: () -> Unit) {
    val pending by vm.actions.pending.collectAsState()
    val open = KachatNamesActions.openRegistrations(pending)
    val sheetState = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    val close by rememberUpdatedState(onDismiss)
    fun dismiss() {
        scope.launch { sheetState.hide() }.invokeOnCompletion { close() }
    }
    // the last one dismissed: nothing left to show
    val empty = open.isEmpty()
    LaunchedEffect(empty) {
        if (empty) {
            try {
                sheetState.hide()
            } finally {
                close()
            }
        }
    }
    com.kachat.app.ui.theme.IosSheetColors(grouped = true) {
        val colors = LocalAppColors.current
        ModalBottomSheet(
            scrimColor = com.kachat.app.ui.theme.IosSheetScrim,
            shape = com.kachat.app.ui.theme.IosSheetShape,
            tonalElevation = com.kachat.app.ui.theme.IosSheetTonalElevation,
            windowInsets = androidx.compose.foundation.layout.WindowInsets.statusBars,
            onDismissRequest = { close() },
            sheetState = sheetState,
            containerColor = colors.background,
            dragHandle = { KachatSheetGrabber() },
        ) {
            // The sheet runs down behind the navigation bar, as iOS's does behind the home indicator;
            // its content stays above it.
            Column(Modifier.navigationBarsPadding()) {
                // The inline navigation bar: "Claiming" and Done (right) on glass.
                SheetNavBar(
                    title = stringResource(R.string.kn_claiming_title),
                    trailing = { SheetBarButton(stringResource(R.string.done), onClick = { dismiss() }) },
                )
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    open.forEach { registration ->
                        key(registration.id) { KachatRegistrationCard(registration, vm) }
                    }
                    Text(
                        stringResource(R.string.kn_keep_open_claiming),
                        color = colors.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 24.dp)
                    )
                }
            }
        }
    }
}

/** One registration in flight: its stage, the commit's maturity progress, and what can be done
 *  (Done, Cancel Commit when the name was taken, Try Again). */
@Composable
fun KachatRegistrationCard(registration: PendingRegistration, vm: KachatLiveViewModel) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val virtualDaa by vm.actions.virtualDaa.collectAsState()
    val manifest by vm.service.manifest.collectAsState()
    var confirmCancel by remember(registration.id) { mutableStateOf(false) }
    var working by remember(registration.id) { mutableStateOf(false) }
    var error by remember(registration.id) { mutableStateOf<String?>(null) }
    var done by remember(registration.id) { mutableStateOf<KachatTxDone?>(null) }
    /** A failed claim whose commit never reached the chain, proven unable to land
     *  (`canDismissUnsent`): it can be dropped with Done instead of staying on the hub for good
     *  (iOS f5def5c8). */
    var dismissable by remember(registration.id) { mutableStateOf(false) }
    LaunchedEffect(registration.updatedAt) {
        dismissable = false
        if (registration.stage != PendingRegistration.Stage.FAILED || registration.commitDaa != null) return@LaunchedEffect
        dismissable = vm.actions.canDismissUnsent(registration)
    }
    val tCommit = manifest?.params?.tCommit ?: 600L

    // The receipt's line for a registration: how much stays locked with the name - the bond and
    // the gap value from the registry's params, not a hard-coded 2 KAS (iOS b3b62f5 `KachatLive.lockedNote`).
    val lockedNote: String? = manifest?.params?.let { p ->
        stringResource(R.string.kn_locked_receipt_note, KaspaUnit.groupedAmount(p.bond + p.gapValue))
    }

    // The finished registration (or cancelled commit) as the half sheet shows it (iOS 0870fcc).
    val finished: KachatTxDone? = when (registration.stage) {
        PendingRegistration.Stage.REGISTERED -> registration.registerTxId?.let { KachatTxDone(it, R.string.kn_done_registered, accepted = true, note = lockedNote) }
        PendingRegistration.Stage.CANCELLED -> registration.cancelTxId?.let { KachatTxDone(it, R.string.kn_done_commit_cancelled, accepted = true) }
        else -> null
    }
    // Pops up the moment the registration lands (or the commit is cancelled) - on a change of
    // stage, as iOS's onChange, not every time the card appears.
    var seenStage by remember(registration.id) { mutableStateOf(registration.stage) }
    LaunchedEffect(registration.stage) {
        if (registration.stage != seenStage) {
            seenStage = registration.stage
            finished?.let { done = it }
        }
    }

    fun authorizeCancel() {
        context.kachatAuthorize {
            working = true
            error = null
            vm.launch {
                try {
                    vm.actions.cancel(registration)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = context.kachatErrorText(e)
                }
                working = false
            }
        }
    }

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp).kachatGlass(colors).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(com.kachat.app.models.KachatNameLabel.display(registration.name), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, modifier = Modifier.weight(1f))
            when {
                registration.needsDriving -> IosActivityIndicator(color = KaspaTeal, modifier = Modifier.size(20.dp))
                registration.stage == PendingRegistration.Stage.REGISTERED -> Icon(Icons.Default.Verified, null, tint = colors.success)
                else -> Icon(Icons.Default.Error, null, tint = colors.warning)
            }
        }
        val stageText = when (registration.stage) {
            PendingRegistration.Stage.COMMITTING -> stringResource(R.string.kn_stage_committing)
            PendingRegistration.Stage.WAITING ->
                if (registration.commitDaa == null) stringResource(R.string.kn_stage_waiting_confirm) else stringResource(R.string.kn_stage_waiting)
            PendingRegistration.Stage.REGISTERING -> stringResource(R.string.kn_stage_registering)
            PendingRegistration.Stage.REGISTERED -> stringResource(R.string.kn_stage_registered)
            PendingRegistration.Stage.TAKEN -> KaspaUnit.label(stringResource(R.string.kn_stage_taken))
            PendingRegistration.Stage.FAILED -> stringResource(R.string.kn_stage_failed)
            PendingRegistration.Stage.CANCELLING -> stringResource(R.string.kn_stage_cancelling)
            PendingRegistration.Stage.CANCELLED -> stringResource(R.string.kn_stage_cancelled)
        }
        Text(stageText, color = colors.textSecondary, fontSize = 15.sp)
        val daa = registration.commitDaa
        val now = virtualDaa
        if (registration.stage == PendingRegistration.Stage.WAITING && daa != null && now != null) {
            // matured at commitDaa + tCommit, registered a little past it (the driver's + 20)
            val target = (tCommit + 20).toDouble()
            val done = (if (now > daa) now - daa else 0L).toDouble()
            LinearProgressIndicator(
                progress = { (minOf(done, target) / target).toFloat() },
                color = KaspaTeal,
                trackColor = colors.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )
            val left = maxOf(0, ((target - done) / KachatLive.DAA_PER_SECOND).toInt())
            Text(stringResource(R.string.kn_seconds_to_go, left), color = colors.textSecondary, fontSize = 12.sp)
        }
        val message = error ?: registration.lastError?.takeIf { registration.stage == PendingRegistration.Stage.FAILED }?.let { context.kachatPendingError(it) }
        val note = registration.lastError?.takeIf { registration.needsDriving }
        if (message != null) {
            Text(message, color = colors.danger, fontSize = 12.sp)
        } else if (note != null) {
            // what the driver is doing or waiting on (a busy network, freeing an expired name; iOS b219bb0)
            Text(context.kachatPendingError(note), color = colors.textSecondary, fontSize = 12.sp)
        }
        when (registration.stage) {
            PendingRegistration.Stage.REGISTERED, PendingRegistration.Stage.CANCELLED -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                finished?.let { f -> KachatButton(stringResource(R.string.kn_view_transaction), prominent = true) { done = f } }
                KachatButton(stringResource(R.string.done)) { vm.actions.dismiss(registration) }
            }
            PendingRegistration.Stage.TAKEN ->
                KachatButton(stringResource(R.string.kn_cancel_commit), destructive = true, enabled = !working) { confirmCancel = true }
            PendingRegistration.Stage.FAILED -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // not while Cancel Commit or Done runs (iOS 1c54aa68, audit 2026-12-10-4 L5)
                KachatButton(stringResource(R.string.try_again), prominent = true, enabled = !working) { vm.actions.retry(registration) }
                if (dismissable) {
                    // never on chain and never able to land: nothing to cancel, so it can go (iOS f5def5c8)
                    KachatButton(stringResource(R.string.done), enabled = !working) {
                        working = true
                        vm.launch {
                            if (!vm.actions.dismissUnsent(registration)) dismissable = false
                            working = false
                        }
                    }
                } else {
                    KachatButton(stringResource(R.string.kn_cancel_commit), destructive = true, enabled = !working) { confirmCancel = true }
                }
            }
            else -> Unit
        }
    }

    done?.let { KachatTxDoneSheet(it, onDismiss = { done = null }, vm = vm) }

    // the app's panel, never a system alert (iOS 1c54aa68, audit 2026-12-10-4 L6)
    com.kachat.app.ui.components.PanelQuestion(
        question = if (confirmCancel) PanelMenu.Question(
            stringResource(R.string.kn_cancel_commit_title), KaspaUnit.label(stringResource(R.string.kn_cancel_commit_body)),
        ) else null,
        choices = listOf(
            FloatingActionItem(stringResource(R.string.kn_cancel_commit), com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward, isDestructive = true) { authorizeCancel() },
            FloatingActionItem(stringResource(R.string.kn_keep), Icons.Filled.Close, startsGroup = true),
        ),
        onDone = { confirmCancel = false },
    )
}

// MARK: - Hub: pages

/**
 * Marketplace: names for sale (iOS 0765ce0 `KachatLiveMarketPage`). [vm] is null where the registry
 * isn't launched (mainnet): the same page, empty (iOS 7227d69).
 */
@Composable
fun KachatLiveMarketPage(vm: KachatLiveViewModel?, onOpen: (NameInfo) -> Unit) {
    // Cheapest first to start with, as the row it was opened from (iOS 47463893 `PriceOrder`, owner 2026-12-16).
    var lowToHigh by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
    Column(verticalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.padding(top = 4.dp)) {
        KachatLiveSectionHeader(stringResource(R.string.kn_for_sale), null)
        if (vm != null && vm.listings.size > 1) {
            com.kachat.app.ui.components.CycleCapsuleButton(
                options = listOf(true, false),
                selection = lowToHigh,
                onSelect = { lowToHigh = it },
                title = { low -> stringResource(if (low) R.string.names56_price_low_to_high else R.string.names56_price_high_to_low) },
                hint = stringResource(R.string.names56_changes_the_order),
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        if (vm == null || vm.listings.isEmpty()) {
            KachatLiveEmpty(if (vm?.loaded != false) stringResource(R.string.kn_no_listings) else null)
        } else {
            KachatNameGrid(if (lowToHigh) vm.listings else vm.listings.asReversed()) { n -> KachatListingTile(n, vm, onOpen = { onOpen(n) }) }
        }
    }
}

/**
 * A name for sale: its price and when its paid time runs out (flagged when that's soon). Opens the
 * name. The Marketplace page's grid and the .kachat screen's row (iOS 5848fb0 `KachatListingTile`).
 */
@Composable
fun KachatListingTile(n: NameInfo, vm: KachatLiveViewModel, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    val manifest by vm.service.manifest.collectAsState()
    // 30 days on mainnet's yearly clock, the renewal window on testnet's 24-hour one (iOS ad184c3)
    val soonMs = manifest?.params?.expiresSoonMs ?: (30L * 86_400_000L)
    KachatNameTile(n.name, modifier = modifier, onClick = onOpen) {
        KachatFitText(KaspaUnit.groupedAmount(n.price), color = colors.textPrimary)
        // what a buyer gets: the paid time left, flagged when it's short (iOS ad184c3)
        Text(
            stringResource(R.string.kn_expires_on, KachatLive.day(n.expiresAt)),
            color = colors.textSecondary, fontSize = 11.sp, textAlign = TextAlign.Center
        )
        if (n.expiresAt - soonMs < KachatNames.nowMs()) {
            Text(
                stringResource(R.string.kn_expires_soon),
                color = colors.warning, fontWeight = FontWeight.Bold, fontSize = 11.sp,
                modifier = Modifier.clip(RoundedCornerShape(50)).background(colors.warning.copy(alpha = 0.15f))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}

/**
 * Expired: names that expired and are still in their grace period. Only their owner can renew
 * them, and each counts down to the moment it is released to Available - for anyone waiting to
 * claim a name they want (iOS cb3c27d `KachatLiveExpiredPage`). [vm] null: mainnet, empty.
 */
@Composable
fun KachatLiveExpiredPage(vm: KachatLiveViewModel?, onOpen: (NameInfo) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.padding(top = 4.dp)) {
        KachatLiveSectionHeader(stringResource(R.string.kn_status_expired), null)
        if (vm == null || vm.grace.isEmpty()) {
            KachatLiveEmpty(if (vm?.loaded != false) stringResource(R.string.kn_no_names_in_grace) else null)
        } else {
            KachatNameGrid(vm.grace) { n -> KachatGraceTile(n, vm, onOpen = { onOpen(n) }) }
        }
    }
}

/**
 * A name in its grace period, counting down to its release (then the hub reloads, and it moves to
 * Available). Opens the name. The Expired page's grid and the .kachat screen's row (iOS 5848fb0
 * `KachatGraceTile`).
 */
@Composable
fun KachatGraceTile(n: NameInfo, vm: KachatLiveViewModel, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    val scope = rememberCoroutineScope()
    val manifest by vm.service.manifest.collectAsState()
    val graceMs = manifest?.params?.graceMs ?: 0L
    // One clock for every tile on screen, ticking every second for the countdown (iOS
    // TimelineView(.periodic(by: 1))); a timer per tile made a long grid redraw all of itself
    // every second (performance audit M10).
    val clock = rememberKachatCountdownClock()
    val releaseAt = kachatClampedSum(n.expiresAt, graceMs)
    // the hub reloads once when it's released
    var reloaded by remember(n.name) { mutableStateOf(false) }
    // read through derivedStateOf: the tile itself only redraws when it's released, the
    // countdown line below every second
    val released by remember(releaseAt) { derivedStateOf { releaseAt - clock.value <= 0 } }
    // released: it moves to Available
    LaunchedEffect(released) {
        if (released && !reloaded) {
            reloaded = true
            scope.launch { vm.reload() }
        }
    }
    KachatNameTile(n.name, modifier = modifier, onClick = onOpen) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.kn_released_in), color = colors.textSecondary, fontSize = 11.sp)
            KachatGraceTileCountdown(releaseAt, clock)
        }
        KachatLive.price(vm.registry, n.name)?.let { price ->
            KachatFitText(KaspaUnit.groupedAmount(price), color = colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.Normal)
        }
    }
}

/** A grace tile's countdown: the only part that reads the clock every second. */
@Composable
private fun KachatGraceTileCountdown(releaseAt: Long, clock: State<Long>) {
    val context = LocalContext.current
    val colors = LocalAppColors.current
    Text(
        KachatLive.countdown(releaseAt - clock.value, context),
        color = colors.warning, fontWeight = FontWeight.Bold, fontSize = 15.sp,
        style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
    )
}

/**
 * A countdown's once-a-second clock, which stops while its .kachat section is kept hidden in Kaspa
 * Hub: there it holds the time it was hidden at, and ticks again when the section shows (iOS
 * 961fc05a `KachatCountdownTimeline`; every tile and the name page ticked 1 Hz behind other
 * sections, audit 2026-11-25 B20).
 */
@Composable
internal fun rememberKachatCountdownClock(): State<Long> {
    val hidden = LocalHubSectionHidden.current
    val clock = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(hidden) {
        clock.longValue = System.currentTimeMillis()
        if (hidden) return@LaunchedEffect
        KachatSecondClock.now.collect { clock.longValue = it }
    }
    return clock
}

/** The time now, once a second, shared by every grace tile on screen; it ticks only while one is
 *  shown. */
internal object KachatSecondClock {
    val now: kotlinx.coroutines.flow.StateFlow<Long> = kotlinx.coroutines.flow.flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(1_000)
        }
    }.stateIn(
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate),
        kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(0),
        System.currentTimeMillis(),
    )
}

/** [a] + [b] that stops at Long.MAX_VALUE instead of wrapping negative (iOS 5848fb0
 *  `KachatNames.clampedSum`): an expiry far in the future plus the grace period. */
fun kachatClampedSum(a: Long, b: Long): Long = KachatNames.clampedSum(a, b)

/**
 * Available: names that expired and stayed unrenewed through the grace period, back on the market
 * at the normal price. Claim frees the old record and registers it in one go (the claim sheet,
 * then the progress half sheet; iOS eea52b2 `KachatLiveAvailablePage`). [vm] null: mainnet, empty
 * (iOS 7227d69).
 */
@Composable
fun KachatLiveAvailablePage(vm: KachatLiveViewModel?, onOpen: (NameInfo) -> Unit, onClaim: (KachatClaimTarget) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.padding(top = 4.dp)) {
        KachatLiveSectionHeader(stringResource(R.string.kn_available), null)
        if (vm == null || vm.lapsed.isEmpty()) {
            KachatLiveEmpty(if (vm?.loaded != false) stringResource(R.string.kn_no_expired_names) else null)
        } else {
            KachatNameGrid(vm.lapsed) { n -> KachatLapsedTile(n, vm, onOpen = { onOpen(n) }, onClaim = onClaim) }
        }
    }
}

/**
 * An expired name back on the market: its price and a Claim button. The tile opens the name; the
 * Claim button inside keeps its own tap. The Available page's grid and the .kachat screen's row
 * (iOS 5848fb0 `KachatLapsedTile`).
 */
@Composable
fun KachatLapsedTile(
    n: NameInfo,
    vm: KachatLiveViewModel,
    onOpen: () -> Unit,
    onClaim: (KachatClaimTarget) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    val scope = rememberCoroutineScope()
    vm.service.manifest.collectAsState().value // re-price once the manifest (its price tables) loads
    KachatNameTile(n.name, modifier = modifier, onClick = onOpen) {
        // what claiming it costs: the price for its length (iOS c488d1d)
        KachatLive.price(vm.registry, n.name)?.let { price ->
            KachatFitText(KaspaUnit.groupedAmount(price), color = colors.textPrimary)
        }
        KachatButton(stringResource(R.string.km_claim), small = true, prominent = true) {
            // in the gap its reclaim reopens (iOS eea52b2 `claimGap`)
            scope.launch {
                val gap = try {
                    vm.registry.claimGap(n)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (gap != null) onClaim(KachatClaimTarget(n.name, gap))
            }
        }
    }
}

/**
 * The offers this wallet made, as tiles (iOS 7f50e84) that open their half sheet: Withdraw, and
 * Refund once expired. Shown in Profile > Your Domains > .kachat, under your names - moved there
 * from the marketplace's former My Names tab (iOS 0765ce0 `KachatMyOffersSection`).
 */
@Composable
fun KachatMyOffersSection(offers: List<OfferInfo>, vm: KachatLiveViewModel, onOpen: (OfferInfo) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        KachatLiveSectionHeader(stringResource(R.string.kn_my_offers), stringResource(R.string.kn_my_offers_detail))
        KachatNameGrid(offers) { o ->
            KachatOfferTile(rememberKachatOfferState(o, vm, isBuyer = true, isOwner = false), showsName = true) { onOpen(o) }
        }
    }
}

/** Recent activity across the registry. [vm] null: mainnet, empty (iOS 7227d69). */
@Composable
fun KachatLiveActivityPage(vm: KachatLiveViewModel?) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp)) {
        KachatLiveSectionHeader(stringResource(R.string.km_recent_activity), stringResource(R.string.kn_activity_all_detail))
        if (vm == null || vm.activity.isEmpty()) {
            KachatLiveEmpty(if (vm?.loaded != false) stringResource(R.string.kn_nothing_yet) else null)
        } else {
            val shown = vm.activity.take(100)
            // The page sits in the market screen's scrolling column, so it can't be a lazy list of
            // its own: the rows come in a screenful per frame instead of all 100 (and their icons
            // and lines) in the opening frame (audit 2026-11-27 Smoothness S7).
            val composedRows = rememberRowsInBatches(shown.size)
            KachatGlassList {
                for (index in 0 until minOf(composedRows, shown.size)) {
                    val e = shown[index]
                    androidx.compose.runtime.key(index, e.hashCode()) {
                        KachatEventRow(e, showName = true)
                        if (index < shown.lastIndex) KachatRowDivider(56)
                    }
                }
            }
        }
    }
}

/** How many of [total] rows to compose so far: [RowBatch.FIRST] at once, then [RowBatch.STEP] more
 *  each frame until all are in. */
@Composable
private fun rememberRowsInBatches(total: Int): Int {
    var count by remember { mutableStateOf(RowBatch.first(total)) }
    LaunchedEffect(total) {
        count = maxOf(count, RowBatch.first(total)).coerceAtMost(total)
        while (count < total) {
            androidx.compose.runtime.withFrameNanos { }
            count = RowBatch.next(count, total)
        }
    }
    return count
}

/** The batches [rememberRowsInBatches] adds rows in. */
internal object RowBatch {
    const val FIRST = 16
    const val STEP = 16
    fun first(total: Int): Int = minOf(FIRST, total)
    fun next(count: Int, total: Int): Int = minOf(count + STEP, total)
}

@Composable
internal fun KachatEventRow(event: Event, showName: Boolean = false) {
    val colors = LocalAppColors.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(28.dp), contentAlignment = Alignment.Center) {
            // what a username took from the invite pot (iOS 7e0a520b `isInvite`)
            Icon(if (event.isInvite) Icons.Filled.Email else KachatLive.eventIcon(event.op), contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            val title = stringResource(if (event.isInvite) R.string.inv7e_invites else KachatLive.eventTitle(event.op)) + (event.name?.takeIf { showName }?.let { " " + com.kachat.app.models.KachatNameLabel.display(it) } ?: "")
            Text(title, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val line = listOfNotNull(
                KachatLive.party(event.to)?.takeIf { event.op != "offer" }?.let { "→ $it" },
                event.at?.let { KachatLive.relative(it) }
            ).joinToString(" ")
            if (line.isNotEmpty()) Text(line, color = colors.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        val price = event.price
        val years = event.years
        if (price != null) {
            Text(KaspaUnit.groupedAmount(price), color = colors.textPrimary, fontSize = 15.sp)
        } else if (years != null) {
            Text("+$years", color = colors.textSecondary, fontSize = 15.sp)
        }
    }
}

// MARK: - Offers

/** What the person wants to do with an offer. */
class KachatOfferAction(val kind: Kind, val offer: OfferInfo, val name: NameInfo? = null) {
    enum class Kind { WITHDRAW, REFUND, ACCEPT, DECLINE }
}

/**
 * What an offer is and what this wallet can do with it - shared by its tile and its half sheet
 * (iOS 7f50e84 `KachatOfferState`). Build it with [rememberKachatOfferState], which follows the
 * driver's DAA score and the offers this app is sending back.
 */
class KachatOfferState(
    val offer: OfferInfo,
    val isBuyer: Boolean,
    val isOwner: Boolean,
    val name: NameInfo? = null,
    /** Made before the name changed hands: never acceptable, and on its way back to the buyer. */
    val declined: Boolean = false,
    private val virtualDaa: Long?,
    private val returningOffers: Set<String>,
    private val withdrawingOffers: Set<String>,
    private val graceMs: Long,
) {
    val refundable: Boolean get() = virtualDaa?.let { offer.refundable(it) } ?: false
    val returning: Boolean get() = offer.id in returningOffers
    /** Declined and being pulled back by this app (the buyer's). */
    val withdrawing: Boolean get() = offer.id in withdrawingOffers
    /** The name itself still active - an expired name would reach the buyer only to be reclaimed (iOS 71128c4). */
    val nameActive: Boolean get() = name?.status(graceMs) == Status.ACTIVE
    /** The owner can take it: still inside its time (an expired one is on its way back), and the name still active. */
    val acceptable: Boolean get() = isOwner && !refundable && !declined && nameActive
    val dimmed: Boolean get() = refundable || declined || withdrawing
    /** Anyone may send an expired offer back; this app does it on its own for its own offers. */
    val canRefund: Boolean get() = refundable && !returning
    val buyerAddress: String? get() = KachatNamesRegistry.address(offer.buyer)

    /** "2d 21h": how long until it can be refunded (10 DAA per second), null once it can. */
    fun timeLeft(context: Context): String? {
        val daa = virtualDaa ?: return null
        if (refundable) return null
        return KachatNamesActions.offerTimeLeft(offer.refundAfter, daa, KachatLive.DAA_PER_SECOND)
            ?.let { KachatLive.timeLeft(it, context) }
    }

    /** An expired or declined offer's state, in orange; null for an open one. */
    @get:StringRes
    val statusText: Int?
        get() = when {
            declined || withdrawing ->
                if (isBuyer) R.string.kn_offer_declined_returning_to_you else R.string.kn_offer_declined_earlier_owner
            refundable -> when {
                !(returning || isOwner) -> R.string.kn_offer_expired_refundable
                isBuyer -> R.string.kn_offer_expired_returning_to_you
                else -> R.string.kn_offer_expired_returning_to_buyer
            }
            else -> null
        }
}

/** One offer's [KachatOfferState], kept current as the DAA score moves and offers go back. */
@Composable
fun rememberKachatOfferState(
    offer: OfferInfo,
    vm: KachatLiveViewModel,
    isBuyer: Boolean,
    isOwner: Boolean,
    name: NameInfo? = null,
    declined: Boolean = false,
): KachatOfferState {
    val virtualDaa by vm.actions.virtualDaa.collectAsState()
    val returningOffers by vm.actions.returningOffers.collectAsState()
    val withdrawingOffers by vm.actions.withdrawingOffers.collectAsState()
    return KachatOfferState(
        offer, isBuyer, isOwner, name, declined,
        virtualDaa = virtualDaa, returningOffers = returningOffers, withdrawingOffers = withdrawingOffers, graceMs = vm.graceMs,
    )
}

/**
 * One offer as a square tile (iOS 7f50e84 `KachatOfferTile`): the amount, who made it, and when it
 * expires - or its expired / declined state in orange. [showsName]: the name it is for, on tiles
 * shown away from that name's page (My Offers). Tapping it opens its half sheet
 * ([KachatOfferDetailSheet]) to accept, decline, withdraw or refund it.
 */
@Composable
fun KachatOfferTile(state: KachatOfferState, showsName: Boolean = false, onTap: () -> Unit) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    Column(
        Modifier.fillMaxWidth().heightIn(min = 140.dp).alpha(if (state.dimmed) 0.6f else 1f).kachatGlass(colors)
            .clickable(onClick = onTap)
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Spacer(Modifier.weight(1f))
        Icon(Icons.Filled.PanTool, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
        KachatFitText(
            KaspaUnit.groupedAmount(state.offer.amount), color = colors.textPrimary, fontSize = 17.sp,
            fontWeight = FontWeight.Bold, minScale = 0.6f, textAlign = TextAlign.Center
        )
        val offerName = state.offer.name
        if (showsName && offerName != null) {
            Text(
                com.kachat.app.models.KachatNameLabel.display(offerName), color = KaspaTeal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center
            )
        }
        val who = if (state.isBuyer) stringResource(R.string.kl_your_offer)
        else state.buyerAddress?.let { KachatNamesRegistry.shortAddress(it) }
        if (who != null) {
            MiddleEllipsisText(who, color = colors.textSecondary, fontSize = 12.sp, textAlign = TextAlign.Center)
        }
        val status = state.statusText
        val left = state.timeLeft(context)
        when {
            status != null -> Text(
                stringResource(status), color = colors.warning, fontSize = 11.sp,
                textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            left != null -> Text(stringResource(R.string.kn_offer_expires_in, left), color = colors.textSecondary, fontSize = 11.sp, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.weight(1f))
    }
}

/**
 * An offer's half sheet (iOS 7f50e84 `KachatOfferDetailSheet`): the amount, who made it and when it
 * expires, and what this wallet can do - Accept or Decline (the name's owner), Withdraw or Refund
 * (the buyer), Refund (anyone, once expired). Each opens its transaction's review inside this
 * sheet (iOS 05db583: swipe up to confirm), Back leading to the offer; once it's sent, Done closes
 * the sheet. Opens at half height and can be pulled to full (iOS's medium / large detents).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KachatOfferDetailSheet(state: KachatOfferState, onClose: () -> Unit, vm: KachatLiveViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val view = LocalView.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val close by rememberUpdatedState(onClose)
    val sheetState = rememberModalBottomSheetState()
    // The action pushed inside the sheet (iOS NavigationLink).
    var action by remember { mutableStateOf<KachatOfferAction.Kind?>(null) }
    var copied by remember { mutableStateOf(false) }

    fun dismiss() {
        scope.launch { sheetState.hide() }.invokeOnCompletion { close() }
    }

    LaunchedEffect(copied) {
        if (!copied) return@LaunchedEffect
        delay(1_500)
        copied = false
    }

    // An action's review pins its swipe-up bar to the bottom: up at full height, so it is on
    // screen (iOS's half-height detent lays the review out in half the height instead).
    LaunchedEffect(action) {
        if (action != null) sheetState.expand()
    }

    com.kachat.app.ui.theme.IosSheetColors(grouped = true) {
        val colors = LocalAppColors.current
        ModalBottomSheet(
            scrimColor = com.kachat.app.ui.theme.IosSheetScrim,
            shape = com.kachat.app.ui.theme.IosSheetShape,
            tonalElevation = com.kachat.app.ui.theme.IosSheetTonalElevation,
            windowInsets = androidx.compose.foundation.layout.WindowInsets.statusBars,
            onDismissRequest = { close() },
            sheetState = sheetState,
            containerColor = colors.background,
            dragHandle = { KachatSheetGrabber() },
            // System Back steps back from an action to the offer (the action's own BackHandler),
            // as its Back button does; with nothing to step back to it closes the sheet (the
            // KachatRenewSheet pattern).
            properties = androidx.compose.material3.ModalBottomSheetProperties(
                securePolicy = androidx.compose.ui.window.SecureFlagPolicy.Inherit,
                isFocusable = true,
                shouldDismissOnBackPress = false,
            ),
        ) {
            val backDispatcher = remember { androidx.activity.OnBackPressedDispatcher() }
            val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
            val backOwner = remember(lifecycleOwner) {
                object : androidx.activity.OnBackPressedDispatcherOwner {
                    override val onBackPressedDispatcher: androidx.activity.OnBackPressedDispatcher = backDispatcher
                    override val lifecycle: androidx.lifecycle.Lifecycle get() = lifecycleOwner.lifecycle
                }
            }
            SheetWindowBack { if (backDispatcher.hasEnabledCallbacks()) backDispatcher.onBackPressed() else dismiss() }
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.activity.compose.LocalOnBackPressedDispatcherOwner provides backOwner,
            ) {
            Column(Modifier.navigationBarsPadding()) {
                val kind = action
                if (kind != null) {
                    KachatOfferActionForm(
                        KachatOfferAction(kind, state.offer, state.name),
                        // sent and Done: the offer is settled, so the sheet closes
                        onClose = { dismiss() },
                        onBack = { action = null },
                        vm = vm,
                    )
                } else {
                    Column(Modifier.fillMaxSize()) {
                        // The inline navigation bar: Close (left, on glass) and "Offer".
                        SheetNavBar(
                            title = stringResource(R.string.kl_offer),
                            leading = { SheetBarButton(stringResource(R.string.close), onClick = { dismiss() }) },
                        )
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Column(
                                Modifier.fillMaxWidth().padding(top = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(Icons.Filled.PanTool, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(26.dp))
                                KachatFitText(
                                    KaspaUnit.groupedAmount(state.offer.amount), color = colors.textPrimary, fontSize = 34.sp,
                                    fontWeight = FontWeight.Bold, minScale = 0.5f, textAlign = TextAlign.Center
                                )
                                (state.offer.name ?: state.name?.name)?.let { n ->
                                    Text(com.kachat.app.models.KachatNameLabel.display(n), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }

                            KachatCard {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.from), color = colors.textPrimary)
                                    Spacer(Modifier.weight(1f))
                                    val buyer = state.buyerAddress
                                    if (state.isBuyer) {
                                        Text(stringResource(R.string.kn_you), color = colors.textPrimary, fontWeight = FontWeight.SemiBold)
                                    } else if (buyer != null) {
                                        Row(
                                            Modifier.clickable {
                                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(buyer))
                                                copied = true
                                                view.successHaptic()
                                            },
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                KachatNamesRegistry.shortAddress(buyer), color = colors.textSecondary, fontSize = 15.sp,
                                                fontFamily = FontFamily.Monospace, maxLines = 1
                                            )
                                            Spacer(Modifier.width(4.dp))
                                            Icon(
                                                if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                                                contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(12.dp)
                                            )
                                        }
                                    }
                                }
                                state.timeLeft(context)?.let { left ->
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(stringResource(R.string.kn_offer_expires_in_label), color = colors.textPrimary)
                                        Spacer(Modifier.weight(1f))
                                        Text(left, color = colors.textSecondary)
                                    }
                                }
                                state.statusText?.let { Text(stringResource(it), color = colors.warning, fontSize = 13.sp) }
                            }

                            KachatOfferActionButtons(state) { action = it }
                        }
                    }
                }
            }
            }
        }
    }
}

/** What this wallet can do with the offer, as full-width capsules (iOS 7f50e84 `actionButtons`). */
@Composable
private fun KachatOfferActionButtons(state: KachatOfferState, onAction: (KachatOfferAction.Kind) -> Unit) {
    val colors = LocalAppColors.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        when {
            state.acceptable -> {
                KachatOfferActionLink(stringResource(R.string.accept), Icons.Outlined.CheckCircle, prominent = true) {
                    onAction(KachatOfferAction.Kind.ACCEPT)
                }
                KachatOfferActionLink(stringResource(R.string.decline), Icons.Outlined.Cancel, prominent = false, destructive = true) {
                    onAction(KachatOfferAction.Kind.DECLINE)
                }
            }
            state.isBuyer -> {
                KachatOfferActionLink(stringResource(R.string.kn_withdraw), com.kachat.app.ui.theme.IosSymbols.ArrowUturnBackward, prominent = !state.canRefund) {
                    onAction(KachatOfferAction.Kind.WITHDRAW)
                }
                if (state.canRefund) {
                    KachatOfferActionLink(stringResource(R.string.kn_refund), Icons.Default.Replay, prominent = true) {
                        onAction(KachatOfferAction.Kind.REFUND)
                    }
                }
            }
            state.canRefund -> KachatOfferActionLink(stringResource(R.string.kn_refund), Icons.Default.Replay, prominent = true) {
                onAction(KachatOfferAction.Kind.REFUND)
            }
            state.isOwner -> Text(stringResource(R.string.kn_offer_cant_accept), color = colors.textSecondary, fontSize = 13.sp)
            else -> Text(stringResource(R.string.kn_offer_only_owner), color = colors.textSecondary, fontSize = 13.sp)
        }
    }
}

@Composable
private fun KachatOfferActionLink(title: String, icon: ImageVector, prominent: Boolean, destructive: Boolean = false, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val tint = when {
        prominent -> Color.Black
        destructive -> colors.danger
        else -> KaspaTeal
    }
    Row(
        Modifier.fillMaxWidth().clip(CircleShape)
            .background(if (prominent) KaspaTeal else KaspaTeal.copy(alpha = 0.15f))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(6.dp))
        Text(title, color = tint, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/**
 * An offer action's transaction screen (iOS 7f50e84, 05db583 `KachatOfferAction.form(embedded:)`):
 * the review with swipe up to confirm. With [onBack] it is a step inside the offer's half sheet
 * ([KachatOfferDetailSheet]), Back to the offer instead of Cancel; [onClose] runs on Cancel and
 * once it's sent and Done.
 */
@Composable
fun KachatOfferActionForm(
    action: KachatOfferAction,
    onClose: () -> Unit,
    onBack: (() -> Unit)? = null,
    vm: KachatLiveViewModel = hiltViewModel(),
) {
    val offer = action.offer
    // pushed inside the offer's sheet: Back is the way out (iOS `embedded`)
    val embedded = onBack != null
    when (action.kind) {
        KachatOfferAction.Kind.WITHDRAW -> KachatTxSheet(
            title = stringResource(R.string.kn_withdraw_offer), confirmTitle = stringResource(R.string.kn_withdraw),
            rows = listOf(KachatTxRow(stringResource(R.string.kl_offer), KaspaUnit.groupedAmount(offer.amount))),
            operation = KachatNamesActions.Operation.Withdraw(offer), operationKey = offer.id, onClose = onClose, vm = vm,
            doneTitle = R.string.kn_ev_offer_withdrawn, embedded = embedded, onBack = onBack, showsCancel = !embedded
        )
        KachatOfferAction.Kind.REFUND -> KachatTxSheet(
            title = stringResource(R.string.kn_refund_offer), confirmTitle = stringResource(R.string.kn_refund),
            rows = listOf(KachatTxRow(stringResource(R.string.kl_offer), KaspaUnit.groupedAmount(offer.amount))),
            operation = KachatNamesActions.Operation.Refund(offer), operationKey = offer.id, onClose = onClose, vm = vm,
            doneTitle = R.string.kn_ev_offer_refunded, embedded = embedded, onBack = onBack, showsCancel = !embedded
        )
        KachatOfferAction.Kind.ACCEPT -> {
            val n = action.name
            if (n == null) {
                LaunchedEffect(Unit) { (onBack ?: onClose)() }
                return
            }
            KachatTxSheet(
                title = stringResource(R.string.kn_accept_offer), confirmTitle = stringResource(R.string.kn_accept_and_transfer),
                warning = stringResource(R.string.kn_accept_warning),
                rows = listOf(
                    KachatTxRow(stringResource(R.string.kl_name), n.display),
                    KachatTxRow(stringResource(R.string.kl_offer), KaspaUnit.groupedAmount(offer.amount)),
                    KachatTxRow(stringResource(R.string.kn_buyer), KachatNamesRegistry.address(offer.buyer)?.let { KachatNamesRegistry.shortAddress(it) } ?: ""),
                ),
                operation = KachatNamesActions.Operation.Accept(offer, n), operationKey = offer.id, onClose = onClose, vm = vm,
                doneTitle = R.string.kn_ev_offer_accepted, embedded = embedded, onBack = onBack, showsCancel = !embedded
            )
        }
        KachatOfferAction.Kind.DECLINE -> KachatTxSheet(
            title = stringResource(R.string.kn_decline_offer), confirmTitle = stringResource(R.string.decline),
            footer = stringResource(R.string.kn_decline_footer),
            rows = listOf(
                KachatTxRow(stringResource(R.string.kl_offer), KaspaUnit.groupedAmount(offer.amount)),
                KachatTxRow(stringResource(R.string.kn_buyer), KachatNamesRegistry.address(offer.buyer)?.let { KachatNamesRegistry.shortAddress(it) } ?: ""),
            ),
            operation = KachatNamesActions.Operation.Decline(offer), operationKey = "decline-${offer.id}", onClose = onClose, vm = vm,
            doneTitle = R.string.kn_ev_offer_declined, embedded = embedded, onBack = onBack, showsCancel = !embedded
        )
    }
}

// MARK: - The transaction sheet

class KachatTxRow(val title: String, val value: String)

/** A glass card in the Send screens' style, for one group of a name transaction's details (iOS
 *  e426432 `KachatCard`). */
@Composable
fun KachatCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().sendKaspaGlass(20.dp).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content
    )
}

/** An input in a name transaction's sheet (price, offer, new owner...): a small caption title, the
 *  field, and an optional note under it - in a Send-style card (iOS e426432 `KachatInputCard`). */
@Composable
fun KachatInputCard(
    title: String? = null,
    footer: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalAppColors.current
    KachatCard {
        if (title != null) Text(title, color = colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        content()
        if (footer != null) Text(footer, color = colors.textSecondary, fontSize = 12.sp)
    }
}

/** A detail row inside a [KachatCard]: title left, value right (iOS `LabeledRow` in a card). */
@Composable
private fun KachatCardRow(title: String, value: String, bold: Boolean = false) {
    val colors = LocalAppColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = colors.textPrimary, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
        Spacer(Modifier.width(12.dp))
        Text(
            value, color = colors.textPrimary, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.End, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
        )
    }
}

/** Shown when the network is busy: Normal may wait, a faster fee gets in sooner (iOS e426432
 *  `KachatBusyNetworkNotice`). */
@Composable
fun KachatBusyNetworkNotice() {
    val colors = LocalAppColors.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.warning.copy(alpha = 0.12f)).padding(14.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(Icons.Default.Warning, contentDescription = null, tint = colors.warning, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(R.string.kn_busy_title), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.kn_busy_body), color = colors.textSecondary, fontSize = 12.sp)
        }
    }
}

/**
 * Every action's sheet, in the Send Kaspa flow's steps (iOS 05db583 `KachatTxSheet`): an entry step
 * when the action takes one ([entryQuestion]: an offer's amount, a price, a new owner - typed on the
 * keypad or the recipient card, [inputs]), then the review - what it does (a card), the network fee
 * with Normal / Fast / Priority or Edit for a fee of your own ([SendFeeEditorScreen]), the cost, the
 * destructive ones' warning in red - and swipe up to confirm ([SwipeUpToSendScreen]; [swipeUp], else
 * "Swipe up to Confirm"), then the device lock, then the transaction, followed into a block on the
 * swipe-up's own screen ([KachatTxStageSteps]), or Failed with Try Again.
 *
 * Full screen by default, in place of the screen it was opened from. [embedded]: a step of a flow
 * inside a sheet (an offer's half sheet, Renew's "How long?" first), which already pads for the
 * system bars. [onBack] is where the review's Back goes when there is no entry step (Renew: back to
 * "How long?"; an offer action: back to the offer); with [showsCancel] false that Back is the only
 * way out (iOS `embedded && onBack == nil`: pushed inside the offer's sheet).
 */
@Composable
fun KachatTxSheet(
    title: String,
    /** The action's own word ("Send Offer", "Transfer"): unused since the swipe up, whose bar says
     *  it (iOS 05db583 keeps it too). */
    confirmTitle: String,
    operation: KachatNamesActions.Operation?,
    operationKey: String,
    onClose: () -> Unit,
    warning: String? = null,
    footer: String? = null,
    rows: List<KachatTxRow> = emptyList(),
    /** The headline of the finished screen (iOS `doneTitle`). */
    @StringRes doneTitle: Int = R.string.kn_done_tx_sent,
    onDone: (String) -> Unit = {},
    vm: KachatLiveViewModel = hiltViewModel(),
    embedded: Boolean = false,
    onBack: (() -> Unit)? = null,
    showsCancel: Boolean = true,
    /** The swipe-up's words and what it is for; null: "Swipe up to Confirm" (iOS 05db583). */
    swipeUp: KachatSwipeUp? = null,
    /** Set: [inputs] are a step of their own before the review, asking this (iOS 05db583). */
    entryQuestion: String? = null,
    /** The entry step's Continue ("Review"). */
    canContinue: Boolean = true,
    /** Run when the entry step's Review is tapped; the review shows only when it says true (a fresh read the operation
     *  needs, iOS 1c54aa68 `beforeReview`, audit 2026-12-10-4 M3). */
    beforeReview: (suspend () -> Boolean)? = null,
    inputs: @Composable ColumnScope.() -> Unit = {},
) {
    val reviewScope = rememberCoroutineScope()
    var checkingBeforeReview by remember { mutableStateOf(false) }
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    var plan by remember { mutableStateOf<Plan?>(null) }
    // The fee rate `plan` was built at: the send uses exactly this (iOS 7e2b6cd, IOS-061).
    var planFeerate by remember { mutableStateOf<Double?>(null) }
    // The plan assumes the small coins combined first (`planWithRate`); the combine is sent only
    // after the swipe and the device lock (iOS 778a8fc, IOS-075).
    var combinesCoins by remember { mutableStateOf(false) }
    var planError by remember { mutableStateOf<String?>(null) }
    var building by remember { mutableStateOf(false) }
    var sending by remember { mutableStateOf(false) }
    var txId by remember { mutableStateOf<String?>(null) }
    var sendError by remember { mutableStateOf<String?>(null) }
    var feeTier by remember { mutableStateOf(FeeTier.NORMAL) }
    var customFee by remember { mutableStateOf<Long?>(null) }
    // The person picked a speed: a busy network no longer moves it for them.
    var feeTouched by remember { mutableStateOf(false) }
    // The step on screen; null until the first move (iOS 05db583 `screen`).
    var screen by remember { mutableStateOf<KachatTxScreen?>(null) }
    // The fee being typed on the fee screen, and the fee it opened with (for its warning).
    var feeDraft by remember { mutableStateOf("") }
    var feeAtEdit by remember { mutableStateOf<Long?>(null) }
    val currentOperation by rememberUpdatedState(operation)
    val chattingBalance by vm.wallet.balance.collectAsState()
    val chattingBalanceKnown by vm.wallet.balanceKnown.collectAsState()
    val feeEstimate by vm.actions.feeEstimate.collectAsState()
    // bumped to build the plan again (the price moved at send time, iOS 4f5d95e `rebuild()`)
    var rebuilds by remember { mutableIntStateOf(0) }
    /** Who pays this transaction ([KachatNamesActions.payer]: its address and x-only key), worked
     *  out once per operation (iOS eb9b027 `payerInfo`). */
    var payerInfo by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    /** The paying address's balance when it isn't the chatting address (iOS `payerBalance`). */
    var payerBalance by remember { mutableStateOf<Long?>(null) }
    /** The paying address's own label ("Address #3", or its name) when it is one of yours. */
    var payerOwnLabel by remember { mutableStateOf<String?>(null) }
    // inside a sheet that already pads for the status and navigation bars
    val insets = if (embedded) WindowInsets(0) else WindowInsets.systemBars

    LaunchedEffect(operationKey) {
        val op = currentOperation
        payerInfo = op?.let { vm.actions.payer(it) }
        val address = payerInfo?.first ?: return@LaunchedEffect
        if (address == vm.actions.myAddress) return@LaunchedEffect
        payerOwnLabel = vm.ownAddressLabel(address)
        val utxos = try {
            vm.service.utxosByAddresses(listOf(address))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // a failed read leaves the balance unknown, not 0 (iOS 2da5f4b)
            return@LaunchedEffect
        }
        payerBalance = utxos.sumOf { it.entry.amount }
    }

    /** "Address #3" (or its name) for one of your addresses, else the short address (iOS 6e938ff). */
    fun payerLabel(address: String): String = payerOwnLabel ?: KachatNamesRegistry.compactAddress(address)

    fun feeChoice(): KachatNamesActions.FeeChoice =
        customFee?.let { KachatNamesActions.FeeChoice.CustomTotal(it) } ?: KachatNamesActions.FeeChoice.Tier(feeTier)

    fun chooseTier(tier: FeeTier) {
        if (tier == feeTier) return
        feeTier = tier
        // a speed replaces a typed fee
        feeTouched = true
        customFee = null
    }

    val currentScreen = screen ?: if (entryQuestion != null) KachatTxScreen.ENTRY else KachatTxScreen.REVIEW

    fun go(next: KachatTxScreen) {
        focusManager.clearFocus()
        screen = next
    }

    fun openFeeEditor() {
        val p = plan ?: return
        feeAtEdit = p.networkFee
        feeDraft = KaspaUnit.plain(p.networkFee)
        go(KachatTxScreen.FEE)
    }

    // A busy network starts on Fast unless the person already chose.
    LaunchedEffect(Unit) {
        val estimate = vm.actions.refreshFeeEstimate()
        if (estimate != null && estimate.isBusy && !feeTouched && customFee == null) chooseTier(FeeTier.FAST)
    }

    LaunchedEffect(operationKey, rebuilds, feeTier, customFee) {
        plan = null
        planError = null
        combinesCoins = false
        val op = currentOperation
        if (op == null) { building = false; return@LaunchedEffect }
        building = true
        delay(300)
        try {
            val built = vm.actions.planWithRate(op, feeChoice())
            // A newer choice replaced this build while it ran: its plan is for the old choice,
            // and the new build owns the sheet now (iOS 5e707f4).
            ensureActive()
            plan = built.first
            planFeerate = built.second
            combinesCoins = built.third
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Cancelled (the choice changed) and failing on the way out (a cancelled call): not
            // an error to show, and the new build owns the sheet (iOS 5e707f4).
            ensureActive()
            planError = context.kachatErrorText(e)
        }
        building = false
    }

    fun send() {
        val op = currentOperation ?: return
        val fee = feeChoice()
        sending = true
        sendError = null
        vm.launch {
            try {
                // never pays more than the price shown, and sends at the fee rate shown (refused if
                // the rebuilt fee is higher; iOS 4f5d95e, e426432, 7e2b6cd)
                val id = vm.actions.perform(
                    op, maxPrice = plan?.priceFee, fee = fee,
                    exactFeerate = planFeerate, maxNetworkFee = plan?.networkFee
                )
                // the swipe-up screen shows it and gives the haptic
                txId = id
                onDone(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sendError = context.kachatErrorText(e)
                // the price or the fee moved: show the new plan so the person can confirm it
                if (e is KachatNamesActions.ActionError.PriceChanged || e is KachatNamesActions.ActionError.FeeChanged) rebuilds++
            }
            sending = false
        }
    }

    /** The swipe-up has already asked the device's lock (iOS 953b255 `startSend`). */
    fun startSend() {
        // busy at once: the swipe-up's screen is already sending
        sending = true
        sendError = null
        send()
    }

    val form: @Composable ColumnScope.() -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val p = plan
            if (rows.isNotEmpty() || (p?.priceFee ?: 0L) > 0L) {
                KachatCard {
                    rows.forEach { KachatCardRow(it.title, it.value) }
                    if (p != null && p.priceFee > 0) {
                        if (rows.isNotEmpty()) HorizontalDivider(color = colors.divider)
                        KachatCardRow(stringResource(R.string.kn_price_to_miners), KaspaUnit.groupedAmount(p.priceFee))
                    }
                }
            }

            // inputs with a step of their own were filled in there
            if (entryQuestion == null) inputs()

            val estimate = feeEstimate
            if (estimate != null && estimate.isBusy && txId == null) KachatBusyNetworkNotice()

            // The only thing that can still change: the fee (a speed, or Edit for your own).
            SendFeeControls(
                feeTier = feeTier,
                onFeeTierChange = { chooseTier(it) },
                isEstimatingFee = building,
                feeText = p?.let { KaspaUnit.groupedAmount(it.networkFee) },
                // KaChat's controls ask for the inline editor's state; the fee is edited on its own
                // screen here ([onEditFee])
                isEditingFee = false, customFeeText = "", onCustomFeeTextChange = {}, onStartEditing = {}, onCommit = {},
                showsCoinControl = false,
                onEditFee = { openFeeEditor() },
                isCustomFee = customFee != null, // iOS f4e704f4
            )

            val payer = payerInfo ?: vm.myKey?.let { me -> vm.actions.myAddress?.let { it to me } }
            if (p != null && payer != null) {
                // Spends from, and pays back to, the address that pays: the chatting address, or the
                // spending address holding the name (iOS eb9b027, 6e938ff).
                val change = KachatLive.balanceChange(p, payer.second)
                val fromChatting = payer.first == vm.actions.myAddress
                val balance = if (fromChatting) chattingBalance.takeIf { chattingBalanceKnown } else payerBalance
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!fromChatting) {
                        SendInfoPill { Text(stringResource(R.string.kn_from_value, payerLabel(payer.first))) }
                    }
                    SendInfoPill {
                        Text(
                            if (balance != null) stringResource(R.string.kn_balance_after_value, KaspaUnit.groupedAmount(maxOf(0L, balance + change)))
                            else stringResource(R.string.kn_balance_change_value, KaspaUnit.signed(change))
                        )
                    }
                }
            }

            if (warning != null) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.danger.copy(alpha = 0.1f)).padding(14.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = colors.danger, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(10.dp))
                    Text(warning, color = colors.danger, fontSize = 15.sp)
                }
            }

            val pe = planError
            if (pe != null) {
                Text(pe, color = colors.danger, fontSize = 13.sp, modifier = Modifier.fillMaxWidth())
            } else if (footer != null) {
                Text(footer, color = colors.textSecondary, fontSize = 13.sp, modifier = Modifier.fillMaxWidth())
            }

            // said before the swipe: the coins are combined only once it's confirmed (iOS 778a8fc, IOS-075)
            if (combinesCoins && plan != null && txId == null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(
                        com.kachat.app.ui.theme.IosSymbols.SquareStack3dUp, contentDescription = null,
                        tint = colors.textSecondary, modifier = Modifier.size(15.dp).padding(top = 1.dp)
                    )
                    Text(stringResource(R.string.kn_combines_coins_on_swipe), color = colors.textSecondary, fontSize = 13.sp)
                }
            }

            sendError?.let { Text(it, color = colors.danger, fontSize = 13.sp, modifier = Modifier.fillMaxWidth()) }
        }
    }

    val swipe = swipeUp ?: KachatSwipeUp(
        bar = tr(R.string.kcn_kp_swipe_up_to_confirm),
        labels = KachatSwipeUpLabels.transaction(done = stringResource(doneTitle)),
        showsAmount = false,
    )
    val explorer by vm.settings.kaspaExplorer.collectAsState(initial = com.kachat.app.models.KaspaExplorer.default)
    // What leaves the wallet: everything the transaction spends from it less what comes back.
    val payer = payerInfo ?: vm.myKey?.let { me -> vm.actions.myAddress?.let { it to me } }
    val spentSompi = plan?.let { p -> payer?.let { maxOf(0L, -KachatLive.balanceChange(p, it.second)) } }

    KachatSteps(currentScreen) { step ->
        when (step) {
            // KaChat's step screen leaves the system bars to its caller
            KachatTxScreen.ENTRY -> Box(Modifier.fillMaxSize().windowInsetsPadding(insets)) {
                SendStepScreen(
                    title = title,
                    onCancel = onClose,
                    canContinue = canContinue && !checkingBeforeReview,
                    onContinue = {
                        val check = beforeReview
                        if (check == null) {
                            go(KachatTxScreen.REVIEW)
                        } else {
                            checkingBeforeReview = true
                            reviewScope.launch {
                                val ready = try {
                                    check()
                                } finally {
                                    checkingBeforeReview = false
                                }
                                if (ready) go(KachatTxScreen.REVIEW)
                            }
                        }
                    },
                    onBack = onBack,
                    continueTitle = tr(R.string.kcn_kp_review_e29a7),
                ) {
                    entryQuestion?.let { SendStepQuestion(it, Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp)) }
                    inputs()
                }
            }
            KachatTxScreen.REVIEW -> KachatSwipeUpToSendScreen(
                screenTitle = title,
                onCancel = onClose,
                // The review's Back: to the entry step, else the flow's own Back.
                onBack = if (entryQuestion != null) ({ go(KachatTxScreen.ENTRY) }) else onBack,
                showsCancel = showsCancel || entryQuestion != null,
                barTitle = swipe.bar,
                isBusy = sending,
                isEnabled = plan != null && !building && txId == null,
                amountSompi = if (swipe.showsAmount) spentSompi else null,
                recipient = swipe.recipient,
                sent = txId?.let { SentTransaction(it, spentSompi, swipe.recipient) },
                failureMessage = sendError,
                labels = swipe.labels,
                authReason = stringResource(R.string.kn_auth_reason),
                outcome = txId?.let { id -> @Composable { KachatTxStageSteps(id, vm) } },
                explorerUrl = { explorer.txUrl(it) },
                onDone = onClose,
                onSwipe = { startSend() },
                insets = insets,
            ) {
                Column(Modifier.padding(16.dp).padding(bottom = 24.dp), content = form)
            }
            KachatTxScreen.FEE -> Box(Modifier.fillMaxSize().windowInsetsPadding(insets)) {
                SendFeeEditorScreen(
                    draft = feeDraft,
                    onDraftChange = { feeDraft = it },
                    onCancel = { go(KachatTxScreen.REVIEW) },
                    onConfirm = { typed ->
                        feeTouched = true
                        customFee = typed
                        go(KachatTxScreen.REVIEW)
                    },
                    referenceSompi = feeAtEdit,
                )
            }
        }
    }
}

/** [KachatTxSheet]'s steps, in order (iOS 05db583 `Screen`). */
private enum class KachatTxScreen { ENTRY, REVIEW, FEE }

/**
 * A flow's steps, one at a time, sliding like iOS's `.move(edge:)` transitions under
 * `.spring(response: 0.4, dampingFraction: 0.9)`: a later step comes in from the trailing edge, an
 * earlier one from the leading edge (iOS 05db583 `go(to:)`).
 */
@Composable
private fun <S : Enum<S>> KachatSteps(step: S, content: @Composable (S) -> Unit) {
    AnimatedContent(
        targetState = step,
        transitionSpec = {
            val forward = targetState.ordinal > initialState.ordinal
            val motion = spring<IntOffset>(dampingRatio = 0.9f, stiffness = 247f)
            (slideInHorizontally(motion) { if (forward) it else -it } togetherWith
                slideOutHorizontally(motion) { if (forward) -it else it })
        },
        label = "kachatSteps",
        modifier = Modifier.fillMaxSize(),
    ) { content(it) }
}

/**
 * How a [KachatTxSheet] confirms with a swipe up (iOS 05db583 `KachatSwipeUp`): the bar's words,
 * what the sending screen says, what it is for ("name.kachat"), and whether it shows what leaves
 * the wallet (a purchase, an offer) or not (a listing, a transfer: only a fee).
 */
data class KachatSwipeUp(
    val bar: String,
    val labels: KachatSwipeUpLabels,
    val recipient: String? = null,
    val showsAmount: Boolean = true,
)

// MARK: - Claim

/**
 * Claim a free name, in a sheet, in steps like a send (iOS 05db583 `KachatClaimSheet`): "For how
 * long?" - a button per length with its price; a tap goes on - then the review: the name and its
 * length; price to miners, the bond and the registry deposit (both back on release), the commit
 * (back at registration), network fees, total and what the chatting address has; the fee with
 * Normal / Fast / Priority or Edit for a fee of your own ([SendFeeEditorScreen]: both transactions'
 * fees together, which becomes a rate in proportion to the quote's that the commit and the
 * register both pay, [PendingRegistration.customFeerate]). Swipe up to claim (iOS 5bab351,
 * [SwipeUpToSendScreen]): the screen goes up into the BlockDAG while the commit goes out, then shows
 * "Claim Started" with the registration's progress ([KachatClaimOutcome]), or Failed with Try Again
 * - from the marketplace and from Your Domains alike. Closing it leaves the claim running: the
 * .kachat screen's claims button lists it (iOS b219bb0).
 *
 * Opens at full height (iOS's large detent) and can be pulled to half (medium). While the swipe's
 * screen is up it can't be swiped away, only closed with Done (iOS `interactiveDismissDisabled`).
 * System Back goes back a step, as the steps' Back does; on "For how long?" it closes the sheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KachatClaimSheet(target: KachatClaimTarget, onClose: () -> Unit, onStarted: () -> Unit = {}, vm: KachatLiveViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = com.kachat.app.util.rememberHaptics()
    val manifest by vm.service.manifest.collectAsState()
    val pending by vm.actions.pending.collectAsState()
    var years by remember { mutableLongStateOf(1L) }
    var quote by remember { mutableStateOf<KachatNamesActions.Quote?>(null) }
    var quoteError by remember { mutableStateOf<String?>(null) }
    // Registry v5 before its migration deadline: why claiming waits, and until when (iOS dd836cb).
    var notOpen by remember { mutableStateOf<String?>(null) }
    var notOpenIsMigration by remember { mutableStateOf(false) }
    var starting by remember { mutableStateOf(false) }
    var startError by remember { mutableStateOf<String?>(null) }
    // The fee speed for the commit and the register (iOS e426432).
    var feeTier by remember { mutableStateOf(FeeTier.NORMAL) }
    var feeTouched by remember { mutableStateOf(false) }
    // A fee of the person's own (the review's Edit), as a rate; a speed replaces it (iOS 05db583).
    var customFeerate by remember { mutableStateOf<Double?>(null) }
    var feeDraft by remember { mutableStateOf("") }
    // How long first, then the review (costs, the fee) and swipe up to claim (iOS 05db583 `Step`).
    var step by remember { mutableStateOf(KachatClaimStep.YEARS) }
    val feeEstimate by vm.actions.feeEstimate.collectAsState()
    // Once the registration started, this sheet shows its progress (iOS `progressId`).
    var progressId by remember { mutableStateOf<String?>(null) }
    val params = manifest?.params
    val maxYears = params?.maxYears ?: 2L
    val registration = progressId?.let { id -> pending.firstOrNull { it.id == id } }
    val close by rememberUpdatedState(onClose)
    // The swipe-up screen is up (sending, or showing how it went): not swiped away meanwhile.
    var swipeSending by remember { mutableStateOf(false) }
    val sheetState = rememberModalBottomSheetState(confirmValueChange = { it != SheetValue.Hidden || !swipeSending })

    fun dismiss() {
        scope.launch { sheetState.hide() }.invokeOnCompletion { close() }
    }

    // Opens at the large detent, as iOS's claim sheet does: the sheet first heads for its half
    // stop, so it carries on to the top.
    LaunchedEffect(sheetState) {
        val first = snapshotFlow { sheetState.targetValue }.first { it != SheetValue.Hidden }
        if (first == SheetValue.PartiallyExpanded && progressId == null) sheetState.expand()
    }

    // Closes once the registration is dismissed (Done) or its commit was cancelled.
    val over = progressId != null && registration?.isOpen != true
    LaunchedEffect(over) {
        if (over) {
            try {
                sheetState.hide()
            } finally {
                close()
            }
        }
    }

    // A busy network starts on Fast unless the person already chose.
    LaunchedEffect(Unit) {
        val estimate = vm.actions.refreshFeeEstimate()
        if (estimate != null && estimate.isBusy && !feeTouched) feeTier = FeeTier.FAST
    }

    LaunchedEffect(years, feeTier, customFeerate) {
        quote = null
        quoteError = null
        notOpen = null
        try {
            val built = vm.actions.quote(target.name, years, target.gap, feeTier, customFeerate)
            // a newer choice of years replaced this build: it owns the sheet (iOS 5e707f4)
            ensureActive()
            quote = built
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // cancelled on the way out: not an error to show (iOS 5e707f4)
            ensureActive()
            // before registry v5's migration deadline: a notice, not an error (iOS dd836cb)
            if (e is KachatNamesActions.ActionError && e.isNotOpenYet) {
                notOpen = context.kachatErrorText(e)
                notOpenIsMigration = e is KachatNamesActions.ActionError.RegistrationNotOpen
            } else {
                quoteError = context.kachatErrorText(e)
            }
        }
    }

    fun chooseTier(tier: FeeTier) {
        if (tier == feeTier) return
        feeTier = tier
        feeTouched = true
        // a speed replaces a typed fee
        customFeerate = null
    }

    /** The registration price for [y] years from the manifest (the first period at the register
     *  price, any further one at the renewal price). */
    fun price(y: Long): Long? = params?.registerCost(target.name.toByteArray(Charsets.UTF_8).size, y)

    /** Both fees at the network's floor rate. */
    fun minimumFee(): Long? {
        val q = quote ?: return null
        if (q.feerate <= 0) return null
        return kotlin.math.ceil(q.networkFee.toDouble() * KachatNames.MIN_FEERATE / q.feerate).toLong()
    }

    fun openFeeEditor() {
        val q = quote ?: return
        feeDraft = KaspaUnit.plain(q.networkFee)
        step = KachatClaimStep.FEE
    }

    fun start() {
        // the price shown is the most the registration will ever pay (iOS 4f5d95e)
        val q = quote
        if (q == null || q.years != years) {
            // the swipe's screen is waiting on it: say why nothing went out (iOS 5bab351)
            startError = context.getString(R.string.kn_price_changed_swipe_again)
            starting = false
            return
        }
        starting = true
        startError = null
        vm.launch {
            try {
                vm.actions.startRegistration(
                    target.name, years, maxPrice = q.price, feeTier = feeTier, customFeerate = customFeerate,
                    quotedFeerate = q.feerate,
                )
                // the swipe-up screen gives the haptic and shows the progress (iOS 5bab351)
                onStarted()
                progressId = vm.actions.pending.value.lastOrNull { it.name == target.name && it.isOpen }?.id
                // no registration to follow (it finished at once): nothing left to show
                if (progressId == null) dismiss()
            } catch (e: CancellationException) {
                throw e
            } catch (e: KachatNamesActions.ActionError.AlreadyClaiming) {
                // this name's claim is already running: its progress, never a second claim (iOS 1c54aa68, audit
                // 2026-12-10-5 M1)
                if (vm.actions.pending.value.any { it.id == e.id }) {
                    progressId = e.id
                } else {
                    startError = context.kachatErrorText(e)
                }
            } catch (e: Exception) {
                startError = context.kachatErrorText(e)
            }
            starting = false
        }
    }

    /** The swipe-up has already asked the device's lock (iOS 953b255 `startClaim`): busy at once,
     *  then the commit. */
    fun startClaim() {
        starting = true
        startError = null
        start()
    }

    // the sheet already sits clear of the status and navigation bars
    val noInsets = WindowInsets(0)

    com.kachat.app.ui.theme.IosSheetColors(grouped = true) {
        val colors = LocalAppColors.current
        ModalBottomSheet(
            scrimColor = com.kachat.app.ui.theme.IosSheetScrim,
            shape = com.kachat.app.ui.theme.IosSheetShape,
            tonalElevation = com.kachat.app.ui.theme.IosSheetTonalElevation,
            windowInsets = androidx.compose.foundation.layout.WindowInsets.statusBars,
            // A swipe or a tap outside closes the form; once the swipe's screen is up, its Done
            // does (the claim keeps running; iOS b219bb0, 5bab351).
            onDismissRequest = { if (!swipeSending) close() },
            sheetState = sheetState,
            containerColor = colors.background,
            dragHandle = { KachatSheetGrabber() },
            // System Back steps back through the steps (each step's own BackHandler), as their
            // Back does; with nothing to step back to it closes the sheet. A BackHandler inside
            // the sheet's window never hears Back on its own, so the window's Back is routed
            // through a dispatcher of the sheet's (the KachatRenewSheet pattern).
            properties = androidx.compose.material3.ModalBottomSheetProperties(
                securePolicy = androidx.compose.ui.window.SecureFlagPolicy.Inherit,
                isFocusable = true,
                shouldDismissOnBackPress = false,
            ),
        ) {
            val backDispatcher = remember { androidx.activity.OnBackPressedDispatcher() }
            val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
            val backOwner = remember(lifecycleOwner) {
                object : androidx.activity.OnBackPressedDispatcherOwner {
                    override val onBackPressedDispatcher: androidx.activity.OnBackPressedDispatcher = backDispatcher
                    override val lifecycle: androidx.lifecycle.Lifecycle get() = lifecycleOwner.lifecycle
                }
            }
            SheetWindowBack { if (backDispatcher.hasEnabledCallbacks()) backDispatcher.onBackPressed() else dismiss() }
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.activity.compose.LocalOnBackPressedDispatcherOwner provides backOwner,
            ) {
            // The sheet runs down behind the navigation bar, as iOS's does behind the home indicator;
            // its content stays above it.
            Column(Modifier.navigationBarsPadding()) {
                KachatSteps(step) { shown ->
                    when (shown) {
                        // MARK: How long
                        // "For how long?": one button per length, each with its price; a tap goes to the review.
                        KachatClaimStep.YEARS -> Column(Modifier.fillMaxSize().background(colors.background)) {
                            SendStepHeader(title = stringResource(R.string.kn_claim_name_title))
                            Column(
                                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                SendStepQuestion(tr(R.string.kcn_kp_for_how_long))
                                Text(com.kachat.app.models.KachatNameLabel.display(target.name), color = KaspaTeal, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                for (y in 1..maxOf(1, maxYears.toInt())) {
                                    KachatClaimLengthButton(yearsText(y, params), price(y.toLong())?.let { KaspaUnit.groupedAmount(it) }) {
                                        haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                        years = y.toLong()
                                        step = KachatClaimStep.REVIEW
                                    }
                                }
                                Text(
                                    tr(R.string.kcn_kp_the_price_goes_to_the_miners_c0415),
                                    color = colors.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                            KachatCancelCapsule(onClick = { dismiss() })
                        }

                        // MARK: Review
                        KachatClaimStep.REVIEW -> KachatSwipeUpToSendScreen(
                            screenTitle = stringResource(R.string.kn_claim_name_title),
                            onCancel = { dismiss() },
                            onBack = { step = KachatClaimStep.YEARS },
                            barTitle = stringResource(R.string.kcn_swipe_up_to_claim),
                            isBusy = starting,
                            isEnabled = quote?.affordable == true,
                            amountSompi = quote?.total,
                            recipient = com.kachat.app.models.KachatNameLabel.display(target.name),
                            sent = null,
                            failureMessage = startError,
                            labels = KachatSwipeUpLabels.Claim,
                            authReason = stringResource(R.string.kn_auth_reason),
                            succeeded = progressId != null,
                            outcome = progressId?.let { id -> @Composable { KachatClaimOutcome(id, vm) } },
                            onDone = { dismiss() },
                            onSwipe = { startClaim() },
                            insets = noInsets,
                            onSendingChange = { swipeSending = it },
                        ) {
                            Column(
                                Modifier.padding(16.dp).padding(bottom = 24.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp)
                            ) {
                                notOpen?.let { note ->
                                    KachatCard {
                                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                                            Icon(
                                                Icons.Outlined.Schedule, contentDescription = null,
                                                tint = colors.warning, modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            Text(note, color = colors.textPrimary, fontSize = 15.sp)
                                        }
                                        if (notOpenIsMigration) {
                                            Text(stringResource(R.string.kn_registration_not_open_note), color = colors.textSecondary, fontSize = 12.sp)
                                        }
                                    }
                                }

                                KachatCard {
                                    KachatCardRow(stringResource(R.string.kl_name), com.kachat.app.models.KachatNameLabel.display(target.name))
                                    KachatCardRow(tr(R.string.kcn_kp_length_3bade), yearsText(years.toInt(), params))
                                    HorizontalDivider(color = colors.divider)
                                    val q = quote
                                    val qe = quoteError
                                    when {
                                        q != null -> {
                                            // the first period at the registration price, any further one at the renewal price (iOS c8f1086)
                                            KachatCardRow(stringResource(R.string.kn_price_to_miners), KaspaUnit.groupedAmount(q.price))
                                            KachatCardRow(stringResource(R.string.kn_bond_returned), KaspaUnit.groupedAmount(q.bond))
                                            KachatCardRow(stringResource(R.string.kn_deposit_returned), KaspaUnit.groupedAmount(q.gapDeposit))
                                            KachatCardRow(stringResource(R.string.kn_commit_returned), KaspaUnit.groupedAmount(q.commit))
                                            KachatCardRow(stringResource(R.string.kn_network_fees), KaspaUnit.groupedAmount(q.networkFee))
                                            HorizontalDivider(color = colors.divider)
                                            KachatCardRow(stringResource(R.string.kl_total), KaspaUnit.groupedAmount(q.total), bold = true)
                                            // the bond and the deposit stay with the name: said once, as one amount (iOS b3b62f5)
                                            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.Top) {
                                                Icon(Icons.Default.Lock, contentDescription = null, tint = KaspaTeal, modifier = Modifier.padding(top = 1.dp).size(15.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    stringResource(R.string.kn_locked_claim_note, KaspaUnit.groupedAmount(q.bond + q.gapDeposit)),
                                                    color = KaspaTeal, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                        qe != null -> Text(qe, color = colors.danger)
                                        notOpen != null -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(stringResource(R.string.kl_total), color = colors.textPrimary, modifier = Modifier.weight(1f))
                                            Text("-", color = colors.textSecondary)
                                        }
                                        else -> Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(stringResource(R.string.kl_total), color = colors.textPrimary, modifier = Modifier.weight(1f))
                                            IosActivityIndicator(color = KaspaTeal, modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }

                                val estimate = feeEstimate
                                if (estimate != null && estimate.isBusy) KachatBusyNetworkNotice()

                                // The only thing that can still change: the fee (a speed, or Edit for your own).
                                SendFeeControls(
                                    feeTier = feeTier,
                                    onFeeTierChange = { chooseTier(it) },
                                    isEstimatingFee = quote == null && quoteError == null && notOpen == null,
                                    feeText = quote?.let { KaspaUnit.groupedAmount(it.networkFee) },
                                    isEditingFee = false, customFeeText = "", onCustomFeeTextChange = {}, onStartEditing = {}, onCommit = {},
                                    showsCoinControl = false,
                                    onEditFee = { openFeeEditor() },
                                    isCustomFee = customFeerate != null, // iOS f4e704f4
                                )

                                Text(
                                    tr(R.string.kcn_kp_claiming_sends_two_transactions_the_commit_4fe63),
                                    color = colors.textSecondary, fontSize = 12.sp, modifier = Modifier.fillMaxWidth()
                                )

                                quote?.let { q ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        SendInfoPill { Text(stringResource(R.string.kn_available_value, KaspaUnit.groupedAmount(q.spendable))) }
                                    }
                                    // said up front: the KAS is in many small coins (iOS f1c16ec)
                                    if (q.combinesCoins && q.affordable) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Icon(
                                                Icons.AutoMirrored.Filled.CallMerge, contentDescription = null,
                                                tint = colors.textSecondary, modifier = Modifier.size(14.dp).padding(top = 1.dp)
                                            )
                                            Text(stringResource(R.string.kn_combines_coins_note), color = colors.textSecondary, fontSize = 12.sp)
                                        }
                                    }
                                    if (!q.affordable) {
                                        Text(
                                            KaspaUnit.label(com.kachat.app.services.accountString(R.string.kn_not_enough)),
                                            color = colors.danger, fontSize = 13.sp, modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }

                                startError?.let { Text(it, color = colors.danger, fontSize = 13.sp, modifier = Modifier.fillMaxWidth()) }
                            }
                        }

                        // MARK: Fee
                        // Both transactions' fees together, typed on the keypad. Becomes a rate in
                        // proportion to the quote's, never under the relay floor (iOS 05db583).
                        KachatClaimStep.FEE -> SendFeeEditorScreen(
                            draft = feeDraft,
                            onDraftChange = { feeDraft = it },
                            onCancel = { step = KachatClaimStep.REVIEW },
                            onConfirm = { typed ->
                                val q = quote
                                if (q != null && q.networkFee > 0 && q.feerate > 0) {
                                    customFeerate = maxOf(KachatNames.MIN_FEERATE, q.feerate * typed.toDouble() / q.networkFee.toDouble())
                                    feeTouched = true
                                }
                                step = KachatClaimStep.REVIEW
                            },
                            minimumSompi = minimumFee(),
                            referenceSompi = quote?.networkFee,
                        )
                    }
                }
            }
            }
        }
    }
}

/** [KachatClaimSheet]'s steps, in order (iOS 05db583 `Step`). */
private enum class KachatClaimStep { YEARS, REVIEW, FEE }

/** One length on the claim's "For how long?" (iOS 05db583): a 68-high glass row - the length, its
 *  price in grey, an accent chevron - dimming while held (iOS `.buttonStyle(.plain)`). */
@Composable
private fun KachatClaimLengthButton(title: String, price: String?, onClick: () -> Unit) {
    val colors = LocalAppColors.current
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(68.dp)
            .alpha(if (pressed) 0.4f else 1f)
            .sendKaspaGlass(20.dp)
            .clip(RoundedCornerShape(20.dp))
            .clickable(interactionSource = interaction, indication = null, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp)
    ) {
        Text(title, color = colors.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        if (price != null) {
            Text(price, color = colors.textSecondary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(8.dp))
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(22.dp))
    }
}

/** A first step's lone Cancel at the bottom, where a send's Continue would be (iOS 05db583's claim
 *  "For how long?": a 56-high glass capsule with an accent edge on the bar). [SendContinueButton]
 *  always has a Continue beside its Cancel, so this step draws its own. */
@Composable
private fun KachatCancelCapsule(onClick: () -> Unit) {
    val colors = LocalAppColors.current
    Box(
        Modifier.fillMaxWidth().background(colors.background).padding(horizontal = 20.dp, vertical = 8.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .clip(CircleShape)
                .background(colors.surface)
                .border(1.dp, KaspaTeal.copy(alpha = 0.35f), CircleShape)
                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        ) {
            Text(stringResource(R.string.cancel), color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

/**
 * A started claim's progress, under "Claim Started" on the swipe-up screen (iOS 5bab351
 * `KachatClaimOutcome`): the registration's own card, and why the app should stay open until the
 * name registers.
 */
@Composable
private fun KachatClaimOutcome(registrationId: String, vm: KachatLiveViewModel) {
    val pending by vm.actions.pending.collectAsState()
    val registration = pending.firstOrNull { it.id == registrationId } ?: return
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        KachatRegistrationCard(registration, vm)
        if (registration.needsDriving) {
            Text(
                stringResource(R.string.kn_keep_open_claiming),
                color = LocalAppColors.current.textSecondary, fontSize = 13.sp, textAlign = TextAlign.Center
            )
        }
    }
}

// MARK: - Name detail

private enum class KachatDetailSheet { BUY, OFFER, EXTEND, RENEW, LIST, DELIST, TRANSFER, RELEASE }

/**
 * The Manage Name sheet's actions for an owner (iOS f61b978 `manageItems`), in order. A lapsed
 * name never gets here: it shows as free to claim, and its old owner claims it like anyone else
 * (iOS eea52b2 dropped Reclaim to Own).
 */
object KachatManageMenu {
    enum class Action { EXTEND, RENEW, CHANGE_PRICE, DELIST, LIST, TRANSFER, PRIMARY, RELEASE }

    fun actions(info: NameInfo, status: Status, params: Params?, mine: Boolean): List<Action> {
        return buildList {
            if (params != null) {
                if (info.extendableYears(params) > 0) add(Action.EXTEND)
                if (info.renewOpen(params)) add(Action.RENEW)
            }
            if (info.isListed) {
                add(Action.CHANGE_PRICE)
                add(Action.DELIST)
            } else {
                add(Action.LIST)
            }
            add(Action.TRANSFER)
            // The primary name is the chatting address's identity; a name on a spending address can't be it.
            if (mine) add(Action.PRIMARY)
            add(Action.RELEASE)
        }
    }
}

/**
 * A registered name, live: who owns it, its status and expiry, its price, and what the person can
 * do with it - buy, offer or message the owner; or, for their own names, extend or renew (registry
 * v2, iOS bd2c54a), list, transfer, release and make it their primary name. Offers and history
 * below (iOS `KachatLiveNameDetail`).
 *
 * It knows which of your addresses holds the name ([KachatNamesActions.ownAddress], iOS 881ada6):
 * the chatting address gets every owner action, Set as Primary included; a spending address gets
 * list / delist / transfer / release / accept, signed and paid for by that address's key; a
 * KasSigner address is read-only (the Owner card says which one holds it). Your own names are
 * never offered Buy / Make an Offer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KachatLiveNameDetailScreen(
    initial: NameInfo,
    onBack: () -> Unit,
    vm: KachatLiveViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val view = LocalView.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val revision by vm.registry.revision.collectAsState()
    val source by vm.registry.source.collectAsState()
    var info by remember(initial.name) { mutableStateOf(initial) }
    var ownerCopied by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf<KachatDetailSheet?>(null) }
    /** The offer whose half sheet is open ([KachatOfferDetailSheet], iOS 7f50e84). */
    var openOffer by remember { mutableStateOf<OfferInfo?>(null) }
    var ownerLabel by remember { mutableStateOf<String?>(null) }
    var offers by remember { mutableStateOf<List<OfferInfo>>(emptyList()) }
    var history by remember { mutableStateOf<List<Event>>(emptyList()) }
    var gone by remember { mutableStateOf(false) }
    // The free gap the name sits in once it's gone (released or reclaimed), or the one claiming a
    // lapsed name reopens: Claim uses it (iOS f420343, eea52b2).
    var freeGap by remember { mutableStateOf<GapInfo?>(null) }
    var confirmPrimary by remember { mutableStateOf(false) }
    var claimTarget by remember { mutableStateOf<KachatClaimTarget?>(null) }
    // Manage Name's panel, growing out of the button (iOS 4b37172c; a half sheet of tiles before).
    val manageMenu = remember { PanelMenu() }
    val manageFrame = remember { arrayOf(Rect.Zero) }
    val manageHaptic = com.kachat.app.util.rememberHaptics()
    val manifest by vm.service.manifest.collectAsState()
    // Which of this wallet's addresses holds the name (chatting, a spending address, a KasSigner
    // address), or null for someone else's. Resolved on load: it derives addresses (iOS 881ada6).
    var heldBy by remember(initial.name) { mutableStateOf<KachatNamesActions.OwnAddress?>(null) }

    // Held by the chatting address: the identity, so "Set as Primary" applies (only there, iOS
    // d1026de).
    val mine = heldBy == KachatNamesActions.OwnAddress.Chatting || (heldBy == null && vm.isChattingKey(info.owner))
    // Held by an address this app can sign for: every owner action is available.
    val canActAsOwner = when (heldBy) {
        KachatNamesActions.OwnAddress.Chatting, is KachatNamesActions.OwnAddress.Spending -> true
        else -> mine
    }
    // Held by any of this wallet's addresses - never offered Buy / Make an Offer.
    val ownedByWallet = heldBy != null || mine
    val status = info.status(vm.graceMs)
    // Listed and still active: the only state in which the asking price means anything (iOS ba1a734).
    val forSale = info.isListed && status == Status.ACTIVE
    // Free to claim: released or reclaimed, or expired past grace (claiming frees it first; iOS eea52b2).
    val isFree = gone || status == Status.LAPSED
    val ownerAddress = KachatNamesRegistry.address(info.owner)

    LaunchedEffect(revision, initial.name) {
        try {
            when (val l = vm.registry.lookup(info.name)) {
                is Lookup.Registered -> {
                    info = l.info
                    gone = false
                    // lapsed: free to claim, in the gap claiming it reopens (iOS eea52b2)
                    freeGap = if (l.info.status(vm.graceMs) == Status.LAPSED) {
                        try {
                            vm.registry.claimGap(l.info)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            null
                        }
                    } else {
                        null
                    }
                }
                is Lookup.Free -> { gone = true; freeGap = l.gap }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        val owner = KachatNamesRegistry.address(info.owner)
        // this wallet's keys, for "yours" below (iOS d1026de `KachatLive.isMine`)
        vm.loadOwnKeys()
        val held = runCatching { vm.actions.ownAddress(info.owner) }.getOrNull()
        heldBy = held
        if (held == null && !vm.isMine(info.owner) && owner != null) {
            // the owner's username only once the registry confirms they hold it: an indexer's
            // label is only a claim (iOS f5def5c8)
            ownerLabel = vm.registry.verifiedUsername(owner)
        }
        // a failed read keeps what's on screen: it isn't "no history" or "no offers" (iOS 2da5f4b)
        history = runCatching { vm.registry.history(info.name) }.getOrNull() ?: history
        runCatching { vm.registry.offers(info.name) }.getOrNull()?.let { open ->
            offers = KachatLive.currentOffers(open, info.owner, history)
        }
        if (offers.isNotEmpty()) {
            vm.actions.refreshVirtualDaa()
            // Expired offers don't stay on your name: the owner's app (and the buyer's) send them
            // back (iOS ba07975). Owner here = an address this app signs for, as canActAsOwner.
            val ownerHere = held == KachatNamesActions.OwnAddress.Chatting || held is KachatNamesActions.OwnAddress.Spending ||
                (held == null && vm.isMine(info.owner))
            if (ownerHere) {
                vm.actions.returnExpiredOffers(offers)
            } else {
                vm.actions.returnExpiredOffers(offers.filter { vm.isMine(it.buyer) })
            }
            // Your offers made to an earlier owner of this name: pulled back.
            vm.actions.withdrawDeclinedOffers(offers)
        }
    }

    // what keeping them ran into, and the owner's invites looked at (iOS 7e0a520b `InviteKeeping`)
    com.kachat.app.ui.screens.covenants.InviteKeeping(isOwner = canActAsOwner)
    // The claim sheet is a real sheet over the detail (iOS .sheet); the others are full-screen
    // swaps, Cancel top left.
    claimTarget?.let { target ->
        KachatClaimSheet(target, onClose = { claimTarget = null }, vm = vm)
    }
    // One offer on this name, as this wallet sees it.
    @Composable
    fun offerState(o: OfferInfo) = rememberKachatOfferState(
        o, vm, isBuyer = vm.isMine(o.buyer), isOwner = canActAsOwner && source?.isIndexer == true, name = info,
        // made to an earlier owner (registry v3: the offer's seller, iOS 49c0baa)
        declined = o.isDeclined(info.owner)
    )
    // The offer's half sheet, over the detail (iOS .sheet).
    openOffer?.let { o -> KachatOfferDetailSheet(offerState(o), onClose = { openOffer = null }, vm = vm) }
    // Renew is a sheet over the detail (iOS 26bd5dc, 05db583), not a full-screen swap.
    if (sheet == KachatDetailSheet.RENEW) KachatRenewSheet(info, onClose = { sheet = null }, vm = vm)
    sheet?.takeIf { it != KachatDetailSheet.RENEW }?.let { s ->
        val close = { sheet = null }
        when (s) {
            KachatDetailSheet.BUY -> KachatLiveBuySheet(info, close)
            KachatDetailSheet.OFFER -> KachatLiveOfferSheet(info, close)
            KachatDetailSheet.EXTEND -> KachatExtendSheet(info, close)
            KachatDetailSheet.RENEW -> Unit
            KachatDetailSheet.LIST -> KachatListSheet(info, close)
            KachatDetailSheet.DELIST -> KachatTxSheet(
                title = stringResource(R.string.kn_delist), confirmTitle = stringResource(R.string.kn_delist),
                rows = listOf(KachatTxRow(stringResource(R.string.kl_name), info.display), KachatTxRow(stringResource(R.string.kl_listed_at), KaspaUnit.groupedAmount(info.price))),
                operation = KachatNamesActions.Operation.List(info, 0),
                operationKey = "delist-${info.outpoint.index}-${KachatNames.hex(info.outpoint.txid)}",
                onClose = close, vm = vm, doneTitle = R.string.kn_ev_delisted
            )
            KachatDetailSheet.TRANSFER -> KachatTransferSheet(info, close)
            KachatDetailSheet.RELEASE -> KachatTxSheet(
                title = stringResource(R.string.kn_release_name), confirmTitle = stringResource(R.string.kn_release),
                warning = stringResource(R.string.kn_release_warning),
                rows = listOf(KachatTxRow(stringResource(R.string.kl_name), info.display)),
                operation = KachatNamesActions.Operation.Release(info),
                operationKey = "release-${KachatNames.hex(info.outpoint.txid)}",
                onClose = close, vm = vm, doneTitle = R.string.kn_done_released
            )
        }
        return
    }

    // Set as Primary: the profile save review (iOS 7e238e5) - your current profile with this name
    // as the primary one, since setting it rewrites the whole record.
    if (confirmPrimary) {
        val couldntReach = stringResource(R.string.vault56_couldnt_reach)
        KachatProfileSaveSheet(
            title = stringResource(R.string.set_as_primary), confirmTitle = stringResource(R.string.set_as_primary),
            doneTitle = R.string.kn_done_primary_set,
            makeProfile = {
                // one that can't be read stops here: saved as if there were none, it wiped the picture and bio (iOS 5.7,
                // audit 2026-12-31-2 L)
                var profile = Profile()
                val address = vm.actions.myAddress
                if (address != null) {
                    // the newest, wherever it was saved
                    if (!vm.registry.syncOwnProfile(address)) throw IllegalStateException(couldntReach)
                    profile = vm.registry.ownProfile(address)?.profile ?: try {
                        vm.registry.identity(address).profile
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        throw IllegalStateException(couldntReach)
                    } ?: profile
                }
                profile.copy(primaryName = info.name)
            },
            onClose = { confirmPrimary = false }, vm = vm
        )
        return
    }

    BackHandler(onBack = onBack)
    val pullState = rememberPullToRefreshState()
    LaunchedEffect(pullState.isRefreshing) {
        if (pullState.isRefreshing) {
            vm.registry.refresh()
            pullState.endRefresh()
        }
    }

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = colors.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(info.display, color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { SheetBarBackButton(onBack, Modifier.padding(start = 12.dp)) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).nestedScroll(pullState.nestedScrollConnection)) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 16.dp).padding(bottom = 100.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // The name card
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).kachatGlass(colors, 18).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(18.dp)).background(KaspaTeal), contentAlignment = Alignment.Center) {
                        Text(info.display, color = Color.Black, fontWeight = FontWeight.Black, fontSize = 22.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 16.dp))
                    }
                    if (isFree) {
                        // Released, reclaimed or lapsed: the old record (its expiry, period,
                        // listing) is history (iOS eea52b2).
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.kn_free_to_claim), color = colors.textSecondary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            KachatAvailablePill()
                        }
                    } else {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                // A listing only stands while the name is active: an expired or lapsed
                                // name's old asking price is never shown (iOS ba1a734).
                                Text(stringResource(if (forSale) R.string.kl_price else R.string.kn_not_for_sale), color = colors.textSecondary, fontSize = 12.sp)
                                if (forSale) Text(KaspaUnit.groupedAmount(info.price), color = colors.textPrimary, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                            }
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                KachatStatusPill(status)
                                Text(stringResource(R.string.kn_expires_on, KachatLive.date(info.expiresAt)), color = colors.textSecondary, fontSize = 12.sp)
                            }
                        }
                        info.periodStart?.let { start ->
                            // registry v2: the paid period, from its start to the expiry (at most 2 years)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Outlined.CalendarMonth, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(14.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    stringResource(R.string.kn_paid_from_to, KachatLive.day(start), KachatLive.day(info.expiresAt)),
                                    color = colors.textSecondary, fontSize = 12.sp
                                )
                            }
                        }
                        if (status == Status.GRACE) {
                            // When the grace period ends: then anyone can claim it (Available), with
                            // a live countdown (iOS fde757f).
                            val ends = kachatClampedSum(info.expiresAt, vm.graceMs)
                            Row(verticalAlignment = Alignment.Top) {
                                Icon(com.kachat.app.ui.theme.IosSymbols.Hourglass, contentDescription = null, tint = colors.warning, modifier = Modifier.size(14.dp).padding(top = 1.dp))
                                Spacer(Modifier.width(6.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(stringResource(R.string.kn_grace_period_ends, KachatLive.day(ends)), color = colors.warning, fontSize = 12.sp)
                                    KachatGraceCountdownText(ends, colors.warning)
                                }
                            }
                        }
                        when {
                            status == Status.GRACE && ownedByWallet -> Text(stringResource(R.string.kn_detail_grace_mine_resolves), color = colors.warning, fontSize = 13.sp)
                            status == Status.GRACE -> Text(stringResource(R.string.kn_detail_grace_resolves), color = colors.warning, fontSize = 13.sp)
                        }
                    }
                }

                if (isFree) {
                    val gap = freeGap
                    if (gap != null && KachatLive.isEnabled) {
                        KachatButton(stringResource(R.string.km_claim), Modifier.fillMaxWidth().padding(horizontal = 16.dp), KachatSymbols.AtBadgePlus, prominent = true, large = true) {
                            claimTarget = KachatClaimTarget(info.name, gap)
                        }
                    }
                    Text(
                        stringResource(if (gone) R.string.kn_name_gone else R.string.kn_name_expired_free),
                        color = colors.textSecondary, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 20.dp)
                    )
                } else {
                    // its invites first: renewing, listing or moving it starts their count over (iOS 7e0a520b)
                    if (canActAsOwner) com.kachat.app.ui.screens.covenants.InviteKeepNote(info.name)
                    // Actions
                    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        val big = Modifier.fillMaxWidth()
                        if (canActAsOwner) {
                            // Expired (in grace) and renewable: the one thing that matters now
                            // stays on the page instead of inside the menu (iOS f61b978). (A lapsed
                            // name shows as free to claim, iOS eea52b2.)
                            val p = manifest?.params
                            if (status != Status.ACTIVE && p != null && info.renewOpen(p)) {
                                KachatButton(stringResource(R.string.kn_renew), big, Icons.Default.Refresh, prominent = true, large = true) {
                                    sheet = KachatDetailSheet.RENEW
                                }
                            }
                            // Every owner action lives in one panel, growing out of this button; when
                            // renewal opens is asked over them while it hasn't (iOS 4b37172c
                            // `KachatManageNameButton`). A tap opens it.
                            val manageItems = kachatManageMenuItems(
                                info, status, p, mine,
                                onOpen = { sheet = it },
                                onPrimary = { confirmPrimary = true },
                            )
                            val renewalNote = p?.takeIf { !info.renewOpen(it) }
                                ?.let { stringResource(R.string.kn_renewal_opens_on, KachatLive.date(info.renewOpens(it))) }
                            KachatButton(
                                stringResource(R.string.kn_manage_name),
                                big.onGloballyPositioned {
                                    val at = it.positionInWindow()
                                    manageFrame[0] = Rect(at.x, at.y, at.x + it.size.width, at.y + it.size.height)
                                    manageMenu.follow(manageFrame[0])
                                },
                                com.kachat.app.ui.theme.IosSymbols.SliderHorizontal3, prominent = status == Status.ACTIVE, large = true,
                            ) {
                                if (!manageMenu.isOpen) {
                                    manageHaptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                    manageMenu.open(
                                        manageItems, null, manageFrame[0], PanelMenu.Placement.CARD,
                                        renewalNote?.let { PanelMenu.Question(info.display, it) },
                                    )
                                }
                            }
                        } else if (heldBy is KachatNamesActions.OwnAddress.KasSigner) {
                            // Read-only: the app shows that a KasSigner address holds the name (the
                            // Owner card says which); acting on it is the device's job (iOS 881ada6).
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (info.isListed && status == Status.ACTIVE) {
                                    KachatButton(stringResource(R.string.kl_buy_now), Modifier.weight(1f), Icons.Outlined.ShoppingCart, prominent = true, large = true) { sheet = KachatDetailSheet.BUY }
                                }
                                // an expired name is free to claim soon: no offers on it (iOS 71128c4, eea52b2)
                                if (status == Status.ACTIVE) {
                                    KachatButton(stringResource(R.string.kl_make_offer), Modifier.weight(1f), Icons.Outlined.PanTool, large = true) { sheet = KachatDetailSheet.OFFER }
                                }
                            }
                        }
                    }

                    // Owner
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        KachatLiveSectionHeader(stringResource(R.string.kn_owner), null)
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp).kachatGlass(colors).padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.AccountCircle, contentDescription = null, tint = KaspaTeal.copy(alpha = 0.6f), modifier = Modifier.size(34.dp))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                val held = heldBy
                                when {
                                    mine -> Text(stringResource(R.string.kn_you), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                                    held is KachatNamesActions.OwnAddress.Spending -> Text(
                                        // numbered as Manage Addresses numbers it (#1 for index 0), not the raw index
                                        stringResource(R.string.kn_your_spending_address, WalletManager.addressNumber(held.index)),
                                        color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp
                                    )
                                    held is KachatNamesActions.OwnAddress.KasSigner -> Text(
                                        stringResource(R.string.kn_your_kassigner_address, held.account, held.index),
                                        color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp
                                    )
                                    else -> ownerLabel?.let { Text(com.kachat.app.models.KachatNameLabel.display(it), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp) }
                                }
                                ownerAddress?.let { address ->
                                    // The whole address doesn't fit on two lines: show its network
                                    // prefix and both ends on one line, and copy the full address
                                    // on tap, a checkmark for 1.5 s (iOS 71448d8).
                                    val copyHint = stringResource(R.string.kn_copies_the_address)
                                    Row(
                                        Modifier
                                            .clickable {
                                                clipboard.setText(androidx.compose.ui.text.AnnotatedString(address))
                                                view.successHaptic()
                                                ownerCopied = true
                                            }
                                            .semantics(mergeDescendants = true) { contentDescription = "$address. $copyHint" },
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            KachatNamesRegistry.compactAddress(address),
                                            color = colors.textSecondary, fontSize = 12.sp, fontFamily = FontFamily.Monospace,
                                            maxLines = 1, softWrap = false
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Icon(
                                            if (ownerCopied) Icons.Default.Check else Icons.Default.ContentCopy,
                                            contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(12.dp)
                                        )
                                    }
                                    LaunchedEffect(ownerCopied) {
                                        if (!ownerCopied) return@LaunchedEffect
                                        delay(1_500)
                                        ownerCopied = false
                                    }
                                }
                            }
                            // No Message button: the wallet has no chats (iOS wallet 301ebfb).
                        }
                    }

                    // Offers
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        KachatLiveSectionHeader(stringResource(R.string.kl_offers), if (canActAsOwner) stringResource(R.string.kn_offers_tap_to_accept_decline) else null)
                        if (offers.isEmpty()) {
                            Box(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp).kachatGlass(colors).padding(vertical = 14.dp),
                                contentAlignment = Alignment.Center
                            ) { Text(stringResource(R.string.kn_no_open_offers), color = colors.textSecondary, fontSize = 15.sp) }
                        } else {
                            // square tiles, two per row, each opening its half sheet (iOS 7f50e84)
                            KachatNameGrid(offers) { o ->
                                KachatOfferTile(offerState(o)) { openOffer = o }
                            }
                        }
                        if (source == KachatNamesRegistry.Source.Chain) {
                            Text(stringResource(R.string.kn_offers_need_indexer), color = colors.textSecondary, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 20.dp))
                        }
                    }
                }

                // History
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    KachatLiveSectionHeader(stringResource(R.string.kl_history), null)
                    if (history.isEmpty()) {
                        Box(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp).kachatGlass(colors).padding(vertical = 14.dp),
                            contentAlignment = Alignment.Center
                        ) { Text(stringResource(R.string.kn_no_history), color = colors.textSecondary, fontSize = 15.sp) }
                    } else {
                        val shown = history.take(50)
                        KachatGlassList {
                            shown.forEachIndexed { index, e ->
                                KachatEventRow(e)
                                if (index < shown.lastIndex) KachatRowDivider(56)
                            }
                        }
                    }
                }
            }
            PullToRefreshContainer(state = pullState, modifier = Modifier.align(Alignment.TopCenter))
        }
    }

    PanelMenuOverlay(manageMenu)
    }
}

/** One choice of the Manage Name panel (iOS f61b978 `ManageItem`). */
private class KachatManageItem(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val run: () -> Unit,
)

/**
 * The Manage Name panel's rows (iOS 4b37172c `manageMenuItems`, f61b978 `manageItems`). Registry v2
 * periods: "Extend" while the paid period holds less than 2 years ("Extend to 2 years" when that
 * fills it), "Renew" once the renewal window is open (10 days before the expiry, and on through
 * grace and lapse). Set as Primary only when the chatting address holds the name ([mine], iOS
 * 881ada6). The ones that can't be used now (a name that isn't active can't be listed or set as
 * primary) are dimmed rather than left out (audit 2026-12-05-2 L20).
 */
@Composable
private fun kachatManageMenuItems(
    info: NameInfo,
    status: Status,
    params: Params?,
    mine: Boolean,
    onOpen: (KachatDetailSheet) -> Unit,
    onPrimary: () -> Unit,
): List<FloatingActionItem> {
    val open: (KachatDetailSheet) -> () -> Unit = { s -> { onOpen(s) } }
    val active = status == Status.ACTIVE
    val items = KachatManageMenu.actions(info, status, params, mine).map { action ->
        when (action) {
            KachatManageMenu.Action.EXTEND -> {
                val p = params!!
                val extendable = info.extendableYears(p)
                val yearly = KachatLive.yearlyPeriods(p)
                val title = when {
                    !KachatLive.fillsPeriod(info, extendable, p) -> stringResource(R.string.kn_extend)
                    yearly -> stringResource(R.string.kn_extend_to_years, p.maxYears.toInt())
                    else -> stringResource(R.string.kn_extend_to_period, yearsText(p.maxYears.toInt(), p))
                }
                val subtitle = if (yearly) stringResource(R.string.kn_manage_extend_hint)
                else stringResource(R.string.kn_manage_extend_hint_time, yearsText(p.maxYears.toInt(), p))
                KachatManageItem(title, subtitle, KachatSymbols.CalendarBadgePlus, run = open(KachatDetailSheet.EXTEND))
            }
            KachatManageMenu.Action.RENEW ->
                KachatManageItem(stringResource(R.string.kn_renew), stringResource(R.string.kn_manage_renew_hint), Icons.Default.Refresh, run = open(KachatDetailSheet.RENEW))
            KachatManageMenu.Action.CHANGE_PRICE ->
                KachatManageItem(stringResource(R.string.kn_change_price), stringResource(R.string.kn_manage_change_price_hint), Icons.Outlined.Sell, enabled = active, run = open(KachatDetailSheet.LIST))
            KachatManageMenu.Action.DELIST ->
                KachatManageItem(stringResource(R.string.kn_delist), stringResource(R.string.kn_manage_delist_hint), KachatSymbols.TagSlash, run = open(KachatDetailSheet.DELIST))
            KachatManageMenu.Action.LIST ->
                KachatManageItem(stringResource(R.string.kn_list_for_sale), stringResource(R.string.kn_manage_list_hint), Icons.Outlined.Sell, enabled = active, run = open(KachatDetailSheet.LIST))
            KachatManageMenu.Action.TRANSFER ->
                KachatManageItem(stringResource(R.string.kcn_portfolio_type_transfer), stringResource(R.string.kn_manage_transfer_hint), Icons.Default.SwapHoriz, run = open(KachatDetailSheet.TRANSFER))
            KachatManageMenu.Action.PRIMARY ->
                KachatManageItem(stringResource(R.string.set_as_primary), stringResource(R.string.kn_manage_primary_hint), KachatSymbols.PersonCircleBadgeCheckmark, enabled = active, run = onPrimary)
            KachatManageMenu.Action.RELEASE ->
                KachatManageItem(stringResource(R.string.kn_release_name), stringResource(R.string.kn_manage_release_hint), Icons.Outlined.Delete, destructive = true, run = open(KachatDetailSheet.RELEASE))
        }
    }
    return items.map {
        FloatingActionItem(it.title, it.icon, hint = it.subtitle, isDestructive = it.destructive, isDisabled = !it.enabled, action = it.run)
    }
}

// MARK: - Sheets with inputs

@Composable
fun KachatLiveBuySheet(info: NameInfo, onClose: () -> Unit, vm: KachatLiveViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val manifest by vm.service.manifest.collectAsState()
    // 30 days on mainnet's yearly clock, the renewal window on testnet's 24-hour one (iOS 24d673a)
    val soonMs = manifest?.params?.expiresSoonMs ?: (30L * 86_400_000L)
    val soon = info.expiresAt - soonMs < KachatNames.nowMs()
    KachatTxSheet(
        title = stringResource(R.string.kl_buy_name), confirmTitle = stringResource(R.string.kl_confirm_purchase),
        doneTitle = R.string.kn_done_bought,
        footer = if (soon) stringResource(R.string.kn_buy_soon_left, KachatLive.duration(soonMs, context)) else stringResource(R.string.kn_buy_footer),
        rows = listOf(
            KachatTxRow(stringResource(R.string.kl_name), info.display),
            KachatTxRow(stringResource(R.string.kn_price_to_seller), KaspaUnit.groupedAmount(info.price)),
            KachatTxRow(stringResource(R.string.kn_expires), KachatLive.day(info.expiresAt)),
        ),
        operation = KachatNamesActions.Operation.Buy(info), operationKey = "buy-${KachatNames.hex(info.outpoint.txid)}",
        onClose = onClose, vm = vm,
        // the review, then swipe up to buy: the BlockDAG, then "Name Bought" with the
        // transaction's progress, or Failed with Try Again (iOS 5bab351, 05db583)
        swipeUp = KachatSwipeUp(bar = stringResource(R.string.kcn_swipe_up_to_buy), labels = KachatSwipeUpLabels.Buy, recipient = info.display),
    )
}

/**
 * An offer on [info], the name as registered: it is made to its current owner, the only one who
 * can accept or decline it, and runs for at most 7 days (registry v3, iOS 49c0baa). Two steps
 * (iOS 05db583): "How much do you offer?" - when it becomes refundable, the amount on the keypad -
 * then the review with swipe up.
 */
@Composable
fun KachatLiveOfferSheet(
    info: NameInfo,
    onClose: () -> Unit,
    vm: KachatLiveViewModel = hiltViewModel(),
    kasPriceViewModel: com.kachat.app.viewmodels.KasPriceViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val fiatPriceInCurrency by kasPriceViewModel.currentPriceUsd.collectAsState()
    val fiatCurrencyCode by kasPriceViewModel.currency.collectAsState()
    var amountText by remember { mutableStateOf("") }
    val fiatAmountState = com.kachat.app.util.rememberKaspaFiatAmountState(onKasTextChange = { amountText = it })
    var days by remember { mutableIntStateOf(3) }
    var virtualDaa by remember { mutableStateOf<Long?>(null) }
    // The last read of the DAA score failed: Review says why, and tapping it reads again (iOS 1c54aa68, audit 2026-12-10-4 M3)
    var daaReadFailed by remember { mutableStateOf(false) }
    /** Reads the DAA score; a failed read clears it, so no offer is built from an old one. */
    suspend fun readVirtualDaa(): Boolean {
        val score = try {
            vm.service.currentVirtualDaaScore()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        virtualDaa = score
        daaReadFailed = score == null
        return score != null
    }
    LaunchedEffect(Unit) { readVirtualDaa() }
    /** Less than the 10-minute margin left before the name expires: no offer can be made. */
    val expiresTooSoon = info.expiresAt - KachatNames.nowMs() - 600_000L <= 0

    val amount = KaspaUnit.sompiFromUserText(amountText)?.takeIf { it > 0 }
    // `days` from now, but never past the name's expiry (MAINNET.md C1, iOS 0312a3f): with yearly
    // names that rarely matters, near the end of a period it does.
    val wantedRefundAfter = virtualDaa?.let { it + days.toLong() * 86_400L * KachatLive.DAA_PER_SECOND }
    val refundAfter = virtualDaa?.let { daa ->
        val msLeft = info.expiresAt - KachatNames.nowMs() - 600_000L // 10 minutes of margin
        if (msLeft <= 0) return@let null
        val atExpiry = daa + msLeft * KachatLive.DAA_PER_SECOND / 1000L
        minOf(daa + days.toLong() * 86_400L * KachatLive.DAA_PER_SECOND, atExpiry)
    }
    val cappedByExpiry = refundAfter != null && wantedRefundAfter != null && refundAfter < wantedRefundAfter
    val operation = if (amount != null && refundAfter != null) KachatNamesActions.Operation.Offer(info, amount, refundAfter) else null
    val belowListing = info.isListed && amount != null && info.price < amount

    val rows = buildList {
        add(KachatTxRow(stringResource(R.string.kl_name), com.kachat.app.models.KachatNameLabel.display(info.name)))
        if (info.isListed) add(KachatTxRow(stringResource(R.string.kl_listed_at), KaspaUnit.groupedAmount(info.price)))
        add(KachatTxRow(stringResource(R.string.kn_expires), KachatLive.day(info.expiresAt)))
        if (amount != null) add(KachatTxRow(stringResource(R.string.kl_offer), KaspaUnit.groupedAmount(amount)))
        if (refundAfter != null) {
            add(
                KachatTxRow(
                    stringResource(R.string.kn_refundable_after),
                    if (cappedByExpiry) KachatLive.day(info.expiresAt - 600_000L) else if (days == 1) tr(R.string.kcn_kp_d_day_e40b4, 1) else tr(R.string.kcn_kp_d_days_0e3de, days)
                )
            )
        }
    }
    // up to 7 days, the app's cap (KachatNamesActions.MAX_OFFER_DAYS)
    val choices = listOf(1 to R.string.kl_1d, 3 to R.string.kl_3d, 7 to R.string.kl_7d)
    KachatTxSheet(
        title = stringResource(R.string.kl_make_offer), confirmTitle = stringResource(R.string.kl_send_offer),
        doneTitle = R.string.kn_done_offer_sent,
        footer = if (belowListing) stringResource(R.string.kn_offer_below_listing_buy)
        else KaspaUnit.label(stringResource(R.string.kn_offer_locked_decline)),
        rows = rows,
        operation = operation, operationKey = "${amount ?: 0}-$days-${virtualDaa ?: 0}",
        onClose = onClose, vm = vm,
        swipeUp = KachatSwipeUp(
            bar = tr(R.string.kcn_kp_swipe_up_to_offer),
            labels = KachatSwipeUpLabels.transaction(done = stringResource(R.string.kn_done_offer_sent)),
            recipient = com.kachat.app.models.KachatNameLabel.display(info.name),
        ),
        entryQuestion = tr(R.string.kcn_kp_how_much_do_you_offer),
        // Review reads the score again, so an offer is never built from an old one, and a failed read can be tried
        // again (iOS 1c54aa68, audit 2026-12-10-4 M3)
        canContinue = amount != null && !expiresTooSoon,
        beforeReview = { readVirtualDaa() },
    ) {
        if (daaReadFailed) {
            Text(
                stringResource(R.string.a7dchat2_no_node_answered), color = colors.warning, fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
            )
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.kn_refundable_after), color = colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            // the cycle button: time frames are never a row of pills (iOS 7d3fc478, owner 2026-12-08; audit 2026-12-08-4 L29)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                com.kachat.app.ui.components.CycleCapsuleButton(
                    options = choices.map { it.first },
                    selection = days,
                    onSelect = { days = it },
                    title = { option -> stringResource(choices.firstOrNull { it.first == option }?.second ?: R.string.kl_1d) },
                    hint = stringResource(R.string.ex_switches_period),
                )
            }
            if (cappedByExpiry) {
                Text(
                    stringResource(R.string.kn_offer_refundable_from_expiry, KachatLive.day(info.expiresAt - 600_000L)),
                    color = colors.textSecondary, fontSize = 12.sp
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        KaspaKeypadAmountEntry(
            fiatAmountState = fiatAmountState,
            priceInCurrency = fiatPriceInCurrency,
            currencyCode = fiatCurrencyCode,
            onMax = {},
            showsMax = false,
            footnote = if (info.isListed) "${stringResource(R.string.kl_listed_at)} ${KaspaUnit.groupedAmount(info.price)}" else null,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * `extend` (iOS bd2c54a / 49c0baa `KachatExtendSheet`): periods added to the current paid period
 * (periodStart kept), up to `maxYears` periods past its start - in practice a 1-period name extended
 * to 2. Anyone may extend any name. Each period costs the renewal price (registry v4, iOS c8f1086).
 * The review with swipe up (iOS 05db583).
 */
@Composable
fun KachatExtendSheet(info: NameInfo, onClose: () -> Unit, vm: KachatLiveViewModel = hiltViewModel()) {
    val manifest by vm.service.manifest.collectAsState()
    val params = manifest?.params
    var years by remember { mutableLongStateOf(1L) }
    val maxYears = params?.maxYears ?: 2L
    /** The years that still fit in the period (in practice 1). */
    val available = maxOf(1L, params?.let { info.extendableYears(it) } ?: 1L)
    val perYear = KachatLive.renewPrice(vm.registry, info.name) ?: 0L
    val periodMs = params?.periodMs ?: KachatNames.YEAR_MS
    val yearly = KachatLive.yearlyPeriods(params)
    val title = when {
        params == null || !KachatLive.fillsPeriod(info, years, params) -> stringResource(R.string.kn_extend)
        yearly -> stringResource(R.string.kn_extend_to_years, maxYears.toInt())
        else -> stringResource(R.string.kn_extend_to_period, yearsText(maxYears.toInt(), params))
    }
    KachatTxSheet(
        title = title, confirmTitle = stringResource(R.string.kn_extend),
        doneTitle = R.string.kn_ev_extended,
        footer = if (yearly) stringResource(R.string.kn_extend_footer)
        else stringResource(R.string.kn_extend_footer_time, yearsText(maxYears.toInt(), params)),
        rows = listOf(
            KachatTxRow(stringResource(R.string.kl_name), info.display),
            KachatTxRow(pricePerPeriodTitle(params), KaspaUnit.groupedAmount(perYear)),
            KachatTxRow(stringResource(R.string.kn_expires), KachatLive.day(info.expiresAt)),
            KachatTxRow(stringResource(R.string.kn_new_expiry), KachatLive.day(info.expiresAt + years * periodMs)),
        ),
        operation = KachatNamesActions.Operation.Extend(info, minOf(years, available)), operationKey = "extend-$years",
        onClose = onClose, vm = vm,
        swipeUp = KachatSwipeUp(
            bar = tr(R.string.kcn_kp_swipe_up_to_extend),
            labels = KachatSwipeUpLabels.transaction(done = stringResource(R.string.kn_ev_extended)),
            recipient = info.display,
        ),
    ) {
        if (available > 1) {
            // the cycle button: time frames are never a segmented row (iOS 1c54aa68, audit 2026-12-10-6 L13)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                com.kachat.app.ui.components.CycleCapsuleButton(
                    options = (1..available.toInt()).map { it.toLong() },
                    selection = years,
                    onSelect = { years = it },
                    title = { yearsText(it.toInt(), params) },
                    hint = stringResource(R.string.ex_switches_period),
                )
            }
        }
    }
}

/**
 * `renew`: the next period, from the current expiry, for 1 or 2 periods - only once the renewal
 * window is open (`renewWindowMs` before the expiry; the detail screen says when; iOS bd2c54a,
 * 49c0baa). Each period costs the renewal price (registry v4, iOS c8f1086).
 *
 * Two steps, like a send (iOS 05db583), in a sheet at full height (iOS's large detent): how long
 * (10m / 20m on testnet's clock, 1 / 2 years on mainnet's) as full-width choices with what each
 * costs, Review at the bottom; then the review with the fee and swipe up.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KachatRenewSheet(info: NameInfo, onClose: () -> Unit, vm: KachatLiveViewModel = hiltViewModel()) {
    val manifest by vm.service.manifest.collectAsState()
    val params = manifest?.params
    // Nothing is chosen until the person taps one.
    var years by remember { mutableStateOf<Int?>(null) }
    var step by remember { mutableStateOf(KachatRenewStep.CHOOSE) }
    val maxYears = (params?.maxYears ?: 2L).toInt()
    val perYear = KachatLive.renewPrice(vm.registry, info.name) ?: 0L
    val haptic = com.kachat.app.util.rememberHaptics()
    val scope = rememberCoroutineScope()
    val close by rememberUpdatedState(onClose)
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    fun dismiss() {
        scope.launch { sheetState.hide() }.invokeOnCompletion { close() }
    }

    com.kachat.app.ui.theme.IosSheetColors(grouped = true) {
        val colors = LocalAppColors.current
        ModalBottomSheet(
            scrimColor = com.kachat.app.ui.theme.IosSheetScrim,
            shape = com.kachat.app.ui.theme.IosSheetShape,
            tonalElevation = com.kachat.app.ui.theme.IosSheetTonalElevation,
            windowInsets = androidx.compose.foundation.layout.WindowInsets.statusBars,
            onDismissRequest = { close() },
            sheetState = sheetState,
            containerColor = colors.background,
            dragHandle = { KachatSheetGrabber() },
            // System Back steps back from the review to "How long?" (the review's own BackHandler),
            // as its Back button does; on "How long?" it is Cancel. A BackHandler inside the
            // sheet's window never hears Back on its own, so the window's Back is routed through a
            // dispatcher of the sheet's (the IosFullSheet pattern).
            properties = androidx.compose.material3.ModalBottomSheetProperties(
                securePolicy = androidx.compose.ui.window.SecureFlagPolicy.Inherit,
                isFocusable = true,
                shouldDismissOnBackPress = false,
            ),
        ) {
            val backDispatcher = remember { androidx.activity.OnBackPressedDispatcher() }
            val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
            val backOwner = remember(lifecycleOwner) {
                object : androidx.activity.OnBackPressedDispatcherOwner {
                    override val onBackPressedDispatcher: androidx.activity.OnBackPressedDispatcher = backDispatcher
                    override val lifecycle: androidx.lifecycle.Lifecycle get() = lifecycleOwner.lifecycle
                }
            }
            SheetWindowBack { if (backDispatcher.hasEnabledCallbacks()) backDispatcher.onBackPressed() else dismiss() }
            androidx.compose.runtime.CompositionLocalProvider(
                androidx.activity.compose.LocalOnBackPressedDispatcherOwner provides backOwner,
            ) {
            Column(Modifier.navigationBarsPadding()) {
                KachatSteps(step) { shown ->
                    val chosen = years
                    if (shown == KachatRenewStep.REVIEW && chosen != null) {
                        KachatRenewReview(info, chosen.toLong(), onBack = { step = KachatRenewStep.CHOOSE }, onClose = { dismiss() }, vm = vm)
                    } else {
                        SendStepScreen(
                            title = stringResource(R.string.kn_renew),
                            onCancel = { dismiss() },
                            canContinue = years != null,
                            onContinue = { step = KachatRenewStep.REVIEW },
                            continueTitle = tr(R.string.kcn_kp_review_e29a7),
                        ) {
                            Column(
                                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                                    .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                SendStepQuestion(stringResource(R.string.kn_how_long))
                                Text(stringResource(R.string.kn_renew_starts_at_expiry), color = colors.textSecondary, fontSize = 15.sp)
                                for (y in 1..maxOf(1, maxYears)) {
                                    KachatPeriodChoice(
                                        title = yearsText(y, params),
                                        amount = KaspaUnit.groupedAmount(perYear * y),
                                        chosen = years == y,
                                    ) {
                                        haptic(com.kachat.app.util.IosHaptic.IMPACT_LIGHT)
                                        years = y
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }
}

/** [KachatRenewSheet]'s steps, in order. */
private enum class KachatRenewStep { CHOOSE, REVIEW }

/** One period choice of Renew's "How long?": full width, filled with the accent (black text) when
 *  chosen, outlined otherwise; the period on the left, what it costs on the right (iOS 26bd5dc,
 *  05db583). */
@Composable
private fun KachatPeriodChoice(title: String, amount: String, chosen: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    val tint = if (chosen) Color.Black else KaspaTeal
    // dims while held instead of rippling (iOS `.buttonStyle(.plain)`)
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (pressed) 0.4f else 1f)
            .clip(shape)
            .background(if (chosen) KaspaTeal else Color.Transparent)
            .border(1.5.dp, KaspaTeal, shape)
            .selectable(
                selected = chosen,
                interactionSource = interaction,
                indication = null,
                role = androidx.compose.ui.semantics.Role.RadioButton,
                onClick = onClick,
            )
            .padding(16.dp)
    ) {
        Icon(
            if (chosen) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
            contentDescription = null, tint = tint, modifier = Modifier.size(20.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(title, color = tint, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Spacer(Modifier.weight(1f))
        Text(amount, color = tint, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
    }
}

/** Renew, step 2: what the chosen period costs, the fee, and swipe up to renew (iOS 26bd5dc,
 *  05db583 `KachatRenewReview`). */
@Composable
private fun KachatRenewReview(info: NameInfo, years: Long, onBack: () -> Unit, onClose: () -> Unit, vm: KachatLiveViewModel) {
    val manifest by vm.service.manifest.collectAsState()
    val params = manifest?.params
    val perYear = KachatLive.renewPrice(vm.registry, info.name) ?: 0L
    val periodMs = params?.periodMs ?: KachatNames.YEAR_MS
    KachatTxSheet(
        title = stringResource(R.string.kn_renew), confirmTitle = stringResource(R.string.kn_renew),
        doneTitle = R.string.kn_ev_renewed,
        footer = stringResource(R.string.kn_renew_from_expiry_footer),
        rows = listOf(
            KachatTxRow(stringResource(R.string.kl_name), info.display),
            KachatTxRow(pricePerPeriodTitle(params), KaspaUnit.groupedAmount(perYear)),
            KachatTxRow(
                stringResource(R.string.kn_new_period),
                "${KachatLive.day(info.expiresAt)} – ${KachatLive.day(info.expiresAt + years * periodMs)}"
            ),
        ),
        operation = KachatNamesActions.Operation.Renew(info, years), operationKey = "renew-$years",
        onClose = onClose, vm = vm,
        embedded = true, onBack = onBack,
        swipeUp = KachatSwipeUp(
            bar = tr(R.string.kcn_kp_swipe_up_to_renew),
            labels = KachatSwipeUpLabels.transaction(done = stringResource(R.string.kn_ev_renewed)),
            recipient = info.display,
        ),
    )
}

/** List for sale, or change the price (iOS 05db583): "What's your price?" on the keypad, then the
 *  review with swipe up. */
@Composable
fun KachatListSheet(
    info: NameInfo,
    onClose: () -> Unit,
    kasPriceViewModel: com.kachat.app.viewmodels.KasPriceViewModel = hiltViewModel(),
) {
    val fiatPriceInCurrency by kasPriceViewModel.currentPriceUsd.collectAsState()
    val fiatCurrencyCode by kasPriceViewModel.currency.collectAsState()
    var priceText by remember { mutableStateOf("") }
    val fiatAmountState = com.kachat.app.util.rememberKaspaFiatAmountState(onKasTextChange = { priceText = it })
    val price = KaspaUnit.sompiFromUserText(priceText)?.takeIf { it > 0 }
    val rows = buildList {
        add(KachatTxRow(stringResource(R.string.kl_name), info.display))
        if (info.isListed) add(KachatTxRow(stringResource(R.string.kl_listed_at), KaspaUnit.groupedAmount(info.price)))
        if (price != null) add(KachatTxRow(if (info.isListed) tr(R.string.kcn_kp_new_price) else stringResource(R.string.kl_price), KaspaUnit.groupedAmount(price)))
    }
    val doneTitle = if (info.isListed) R.string.kn_done_price_changed else R.string.kn_done_listed
    KachatTxSheet(
        title = stringResource(if (info.isListed) R.string.kn_change_price else R.string.kn_list_for_sale),
        confirmTitle = stringResource(if (info.isListed) R.string.kn_change_price else R.string.km_list),
        doneTitle = doneTitle,
        footer = stringResource(R.string.kn_list_footer),
        rows = rows,
        operation = price?.let { KachatNamesActions.Operation.List(info, it) }, operationKey = "list-${price ?: 0}",
        onClose = onClose,
        swipeUp = KachatSwipeUp(
            bar = if (info.isListed) tr(R.string.kcn_kp_swipe_up_to_change_price) else tr(R.string.kcn_kp_swipe_up_to_list),
            labels = KachatSwipeUpLabels.transaction(done = stringResource(doneTitle)),
            recipient = info.display,
            showsAmount = false,
        ),
        entryQuestion = if (info.isListed) tr(R.string.kcn_kp_whats_the_new_price) else tr(R.string.kcn_kp_whats_your_price),
        canContinue = price != null,
    ) {
        KaspaKeypadAmountEntry(
            fiatAmountState = fiatAmountState,
            priceInCurrency = fiatPriceInCurrency,
            currencyCode = fiatCurrencyCode,
            onMax = {},
            showsMax = false,
            footnote = if (info.isListed) "${stringResource(R.string.kl_listed_at)} ${KaspaUnit.groupedAmount(info.price)}" else null,
            modifier = Modifier.weight(1f),
        )
    }
}

/** Transfer a name (iOS 05db583): "Who gets the name?" on the Send screens' recipient card
 *  ([SendRecipientCard]: Paste, Scan QR and Contacts under it), then the review with swipe up. */
@Composable
fun KachatTransferSheet(info: NameInfo, onClose: () -> Unit, vm: KachatLiveViewModel = hiltViewModel()) {
    val colors = LocalAppColors.current
    var input by remember { mutableStateOf("") }
    var resolved by remember { mutableStateOf<Pair<String, ByteArray>?>(null) }
    var resolveError by remember { mutableStateOf<Int?>(null) }
    // The shared not-found message for a typed name, shown in place of [resolveError] (iOS 5a5122d).
    var resolveErrorText by remember { mutableStateOf<String?>(null) }
    val resolveContext = androidx.compose.ui.platform.LocalContext.current
    var resolving by remember { mutableStateOf(false) }
    var showScanner by remember { mutableStateOf(false) }

    // A typed name: what it resolved as (.kachat first) and every service's answer (iOS 6ac48a7).
    var resolvedName by remember { mutableStateOf<String?>(null) }
    var nameResolutions by remember { mutableStateOf<List<com.kachat.app.services.NameResolution>>(emptyList()) }
    var selectedTld by remember { mutableStateOf<com.kachat.app.services.NameServiceTLD?>(null) }
    val resolver: AddressResolutionViewModel = hiltViewModel()
    // Takes one service's answer as the new owner: its address must be a Schnorr key, the only
    // kind a name can be locked to. False when it isn't.
    val use: (com.kachat.app.services.NameResolution) -> Boolean = use@{ resolution ->
        val address = resolution.address?.lowercase() ?: return@use false
        val key = KachatNamesRegistry.keyOf(address) ?: return@use false
        if (runCatching { KachatNamesActions.validateKey(key, "") }.isFailure) return@use false
        resolved = address to key
        resolvedName = resolution.display
        selectedTld = resolution.tld
        resolveError = null
        resolveErrorText = null
        true
    }

    LaunchedEffect(input) {
        delay(400)
        resolved = null
        resolveError = null
        resolveErrorText = null
        resolvedName = null
        nameResolutions = emptyList()
        selectedTld = null
        val t = input.trim().lowercase()
        if (t.isEmpty()) return@LaunchedEffect
        if (t.startsWith("kaspatest:") || t.startsWith("kaspa:")) {
            val key = KachatNamesRegistry.keyOf(t)
            if (key == null) { resolveError = R.string.kn_err_not_network_address; return@LaunchedEffect }
            if (runCatching { KachatNamesActions.validateKey(key, "") }.isFailure) { resolveError = R.string.kn_err_address_key; return@LaunchedEffect }
            resolved = t to key
            return@LaunchedEffect
        }
        // a name on any service, .kachat first (the ending typed, else .kachat only - the others wait under Other domains)
        if (!com.kachat.app.services.NameServicesClient.looksLikeName(t)) { resolveError = R.string.kn_err_enter_address_or_domain; return@LaunchedEffect }
        resolving = true
        val results = try {
            resolver.resolveEverywhere(t)
        } finally {
            resolving = false
        }
        nameResolutions = results
        val primary = com.kachat.app.services.NameServicesClient.primary(results, t)
        if (primary != null) {
            if (!use(primary)) resolveError = R.string.kn_err_name_address_cant_own
        } else {
            resolveErrorText = com.kachat.app.services.NameServicesClient.notFoundMessage(resolveContext, t, results)
        }
    }

    val target = resolved
    KachatTxSheet(
        title = stringResource(R.string.kcn_portfolio_type_transfer), confirmTitle = stringResource(R.string.kcn_portfolio_type_transfer),
        doneTitle = R.string.kn_done_transferred,
        warning = stringResource(R.string.kn_transfer_warning),
        rows = listOf(KachatTxRow(stringResource(R.string.kl_name), info.display)) +
            (target?.let { r ->
                listOf(KachatTxRow(stringResource(R.string.to), resolvedName?.let { "$it · ${KachatNamesRegistry.compactAddress(r.first)}" } ?: r.first))
            } ?: emptyList()),
        operation = target?.let { KachatNamesActions.Operation.Transfer(info, it.second) }, operationKey = target?.first ?: "-",
        onClose = onClose, vm = vm,
        swipeUp = KachatSwipeUp(
            bar = tr(R.string.kcn_kp_swipe_up_to_transfer),
            labels = KachatSwipeUpLabels.transaction(done = stringResource(R.string.kn_done_transferred)),
            recipient = info.display,
            showsAmount = false,
        ),
        entryQuestion = tr(R.string.kcn_kp_who_gets_the_name),
        canContinue = target != null && !resolving,
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            SendRecipientCard(
                input = input,
                onInputChange = { input = it },
                isResolving = resolving,
                resolvedAddress = if (resolvedName != null) target?.first else null,
                resolvedName = resolvedName,
                lookupError = resolveErrorText ?: resolveError?.let { stringResource(it) },
                isValidAddress = target != null,
                onScan = { showScanner = true },
                nameResolutions = nameResolutions,
                selectedTld = selectedTld,
                onSelectResolution = { use(it) },
                focusOnAppear = true,
            )
            Text(stringResource(R.string.kn_transfer_footer_domain), color = colors.textSecondary, fontSize = 12.sp)
        }
    }

    if (showScanner) {
        // a payment link's ?query is dropped
        QrScannerSheet(onScanned = { input = KaspaAddress.fromScanned(it) }, onDismiss = { showScanner = false })
    }
}

// MARK: - Your Domains > .kachat

/**
 * The card badge for a name: Listed, or Expired (in grace) - shared by Your Domains and the
 * per-address lists ([KachatAddressLiveNamesList], iOS 881ada6 `KachatLiveDomainsTab.badge`);
 * neither lists lapsed names ([KachatNamesRegistry.heldNames], iOS eea52b2).
 */
@Composable
fun kachatNameBadge(n: NameInfo, graceMs: Long): String? = when (n.status(graceMs)) {
    Status.ACTIVE -> if (n.isListed) stringResource(R.string.kn_ev_listed) else null
    // red, so it isn't missed (iOS b49a021d, owner 2026-11-27): it says what to do, not only
    // what happened
    Status.GRACE -> stringResource(R.string.expn_badge_renew_before_grace)
    Status.LAPSED -> stringResource(R.string.kn_available)
}

/** Your Domains > .kachat card's bottom-right corner: when the name expires - or, once it has,
 *  when its grace period ends (renew before then to keep it) (iOS 72b7dc7 `expiryLine`). */
@Composable
fun kachatNameExpiryLine(n: NameInfo, graceMs: Long): String? = when (n.status(graceMs)) {
    Status.ACTIVE -> stringResource(R.string.kn_expires_on, KachatLive.day(n.expiresAt))
    Status.GRACE -> stringResource(R.string.kn_grace_ends, KachatLive.day(kachatClampedSum(n.expiresAt, graceMs)))
    Status.LAPSED -> null
}

/**
 * Your Domains > .kachat: the wallet's names (iOS `KachatLiveDomainsTab`). On every network since
 * iOS 7227d69 - where the registry isn't launched (mainnet) [vm] is null and the tab is its empty
 * state with the Inscribe button, without ever building the registry.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KachatLiveDomainsTab(
    walletAddress: String,
    onOpen: (NameInfo) -> Unit,
    /** Claim a Name: switches to the .kachat tab (iOS 3d126db). */
    onInscribe: () -> Unit = {},
    /** Set when the marketplace was just closed: the list refreshes so a new name shows at once. */
    refreshRequested: Boolean = false,
    onRefreshHandled: () -> Unit = {},
    vm: KachatLiveViewModel? = if (KachatNamesService.isLaunched) hiltViewModel() else null,
) {
    val colors = LocalAppColors.current
    // `vm` is null for the screen's whole life on mainnet, so these calls are never conditional in practice.
    val revision = vm?.registry?.revision?.collectAsState()?.value
    val upgrading = vm?.service?.registryUpgrading?.collectAsState()?.value == true
    var names by remember { mutableStateOf<List<NameInfo>>(emptyList()) }
    // the offers this wallet made (moved here from the marketplace's former My Names tab, iOS 0765ce0)
    var myOffers by remember { mutableStateOf<List<OfferInfo>>(emptyList()) }
    // The offer whose half sheet is open (iOS 7f50e84): held here, not in My Offers, so its
    // receipt stays up when the last offer leaves the list.
    var openOffer by remember { mutableStateOf<OfferInfo?>(null) }
    var loaded by remember { mutableStateOf(vm == null) }
    val cacheContext = LocalContext.current
    /** The last read failed and nothing saved was shown: not "no usernames" (iOS 1c54aa68, audit 2026-12-10-3 L13). */
    var readFailed by remember { mutableStateOf(false) }
    var shownFromCache by remember { mutableStateOf(false) }
    /** Retry reads again. */
    var reads by remember { mutableIntStateOf(0) }

    LaunchedEffect(revision, walletAddress, reads) {
        val key = KachatNamesRegistry.keyOf(walletAddress)
        if (vm == null || key == null) { loaded = true; return@LaunchedEffect }
        // The names this wallet had last time, straight away - they rarely change. The read below
        // checks the registry and replaces them when it answers (KachatOwnedNamesCache, iOS
        // wallet f4f5c0f).
        if (!loaded) {
            com.kachat.app.services.kachatnames.KachatOwnedNamesCache.load(cacheContext, walletAddress)?.let { cached ->
                val grace = vm.registry.graceMs
                names = cached.names.filter { it.status(grace) != Status.LAPSED }
                myOffers = cached.offers
                shownFromCache = true
                loaded = true
            }
        }
        if (vm.registry.refreshedAt.value == null) vm.registry.refresh()
        // A lapsed name is no longer yours: it moves to the marketplace's Available tab (and the
        // bell says so, KachatNamesNotifier). Expired names in grace stay, to be renewed (iOS e26562e).
        // Your own list (the chatting address's) holds the names and offers on every address of
        // this wallet - one claimed with Buy From too, on any device restored from the seed (iOS
        // d1026de, IOS-085).
        val own = if (walletAddress.lowercase() == vm.actions.myAddress) {
            try {
                vm.actions.ownNamesAndOffers(heldOnly = true, requireAllKeys = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: com.kachat.app.services.kachatnames.KachatNamesActions.IncompleteKeys) {
                // an address's history couldn't be read: its names would vanish from the screen
                // and the saved copy, so only an empty screen takes the partial answer, unsaved
                // (audit LOW L11)
                if (names.isEmpty() && myOffers.isEmpty()) {
                    names = e.partial.first
                    myOffers = e.partial.second
                }
                null
            } catch (_: Exception) {
                null
            }
        } else {
            null
        }
        // Only an answer replaces what is shown (and the saved copy); a failed read keeps it.
        val held = if (own != null || walletAddress.lowercase() == vm.actions.myAddress) {
            null
        } else {
            try {
                vm.registry.heldNames(key)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        if (own != null) {
            names = own.first
            myOffers = own.second
            com.kachat.app.services.kachatnames.KachatOwnedNamesCache.save(cacheContext, names, myOffers, walletAddress)
        } else if (held != null) {
            names = held
            myOffers = try {
                vm.registry.myOffers(key)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                myOffers
            }
            com.kachat.app.services.kachatnames.KachatOwnedNamesCache.save(cacheContext, names, myOffers, walletAddress)
        }
        if (myOffers.isNotEmpty()) {
            // expired offers, and ones made to an earlier owner, come back on their own (iOS ba07975)
            vm.actions.refreshVirtualDaa()
            vm.actions.returnExpiredOffers(myOffers)
            vm.actions.withdrawDeclinedOffers(myOffers)
        }
        readFailed = own == null && held == null && !shownFromCache
        loaded = true
        // a name that lapses while this is open leaves right then (iOS aa36d2a)
        vm.registry.dropLapsed(names) { names = it }
    }

    LaunchedEffect(refreshRequested) {
        if (refreshRequested) {
            onRefreshHandled()
            vm?.registry?.refresh()
        }
    }

    val pullState = rememberPullToRefreshState()
    LaunchedEffect(pullState.isRefreshing) {
        if (pullState.isRefreshing) {
            vm?.registry?.refresh()
            pullState.endRefresh()
        }
    }
    // Your Domains runs on under the dock: the Inscribe button is pinned above it, and without
    // the button the list clears it itself.
    val dockInset = LocalDockInset.current
    val showsInscribe = loaded && !readFailed && !upgrading
    Column(Modifier.fillMaxSize()) {
    Box(Modifier.weight(1f).fillMaxWidth().nestedScroll(pullState.nestedScrollConnection)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)
                .padding(bottom = if (showsInscribe) 0.dp else dockInset),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            when {
                !loaded -> Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) { IosActivityIndicator(color = KaspaTeal) }
                // the bundled manifest is for the previous registry: calm, no error (iOS d2e0673)
                upgrading -> Column(
                    Modifier.fillMaxWidth().padding(vertical = 40.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(Icons.Default.Hardware, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(40.dp))
                    Text(stringResource(R.string.kn_setting_up), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    Text(stringResource(R.string.kn_registry_being_upgraded), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
                }
                else -> {
                    if (names.isEmpty() && readFailed) {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 40.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(stringResource(R.string.kcn_kp_couldn_t_load_this_address_s_3b10c), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
                            Text(
                                stringResource(R.string.retry), color = KaspaTeal, fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                                modifier = Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) { reads += 1 },
                            )
                        }
                    } else if (names.isEmpty()) {
                        Column(
                            Modifier.fillMaxWidth().padding(vertical = 40.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(KachatSymbols.AtCircle, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(44.dp))
                            Text(stringResource(R.string.names54_no_usernames_yet), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                        }
                    } else {
                        names.forEach { n ->
                            DomainNameCard(
                                title = n.display,
                                badge = kachatNameBadge(n, vm?.graceMs ?: 0L),
                                modifier = Modifier.clickable { onOpen(n) },
                                footnote = kachatNameExpiryLine(n, vm?.graceMs ?: 0L),
                                // an expired name in grace: the badge in red (iOS b49a021d)
                                badgeIsWarning = n.status(vm?.graceMs ?: 0L) == Status.GRACE,
                            )
                        }
                    }
                    if (vm != null && myOffers.isNotEmpty()) {
                        // the section's own 16 dp gutters, flush with the list's
                        Box(Modifier.padding(top = 8.dp).layout { measurable, constraints ->
                            val wide = constraints.copy(maxWidth = constraints.maxWidth + 32.dp.roundToPx(), minWidth = constraints.minWidth + 32.dp.roundToPx())
                            val placeable = measurable.measure(wide)
                            layout(constraints.maxWidth, placeable.height) { placeable.place(-16.dp.roundToPx(), 0) }
                        }) {
                            KachatMyOffersSection(myOffers, vm) { openOffer = it }
                        }
                    }
                }
            }
        }
        PullToRefreshContainer(state = pullState, modifier = Modifier.align(Alignment.TopCenter))
    }
    // Pinned under the list like the other name services' "Get a domain" button - the same
    // outlined capsule - whenever the registry is live (iOS e4da63d).
    if (showsInscribe) {
        // It switches to the .kachat dock tab, where names are claimed (iOS 3d126db, owner's call
        // 2026-11-19), rather than opening the marketplace as a screen of its own.
        val hint = tr(R.string.kcn_kp_opens_the_kachat_tab)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = dockInset)
                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(colors.surface)
                .border(androidx.compose.foundation.BorderStroke(1.5.dp, KaspaTeal), RoundedCornerShape(28.dp))
                .clickable(onClickLabel = hint) { onInscribe() }
                .padding(vertical = 16.dp),
            contentAlignment = Alignment.Center
        ) {
            // "Claim a Name", which opens the .kachat screen (iOS 5848fb0; was "Inscribe")
            Text(stringResource(R.string.names54_claim_a_username), color = KaspaTeal, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
    }
    }
    if (vm != null) {
        openOffer?.let { o ->
            KachatOfferDetailSheet(rememberKachatOfferState(o, vm, isBuyer = true, isOwner = false), onClose = { openOffer = null }, vm = vm)
        }
    }
}

// MARK: - A name opened from a notification

/** The bare page a notification's name opens on while it is looked up (spinner, [onRetry] null)
 *  or when the lookup failed: the name, "Couldn't look that name up." and Try Again (iOS b799091). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KachatNameLookupScreen(name: String, onBack: () -> Unit, onRetry: (() -> Unit)?) {
    KachatRoutePage(onBack) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (onRetry == null) {
                IosActivityIndicator(color = KaspaTeal)
            } else {
                val colors = LocalAppColors.current
                Column(Modifier.padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(com.kachat.app.models.KachatNameLabel.display(name), color = colors.textPrimary, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, textAlign = TextAlign.Center)
                    Text(stringResource(R.string.kn_err_lookup), color = colors.textSecondary, fontSize = 15.sp, textAlign = TextAlign.Center)
                    KachatButton(stringResource(R.string.try_again), onClick = onRetry)
                }
            }
        }
    }
}

/**
 * A name released or reclaimed since its notification: free to claim, with Claim on the gap it
 * sits in (disabled while the source has no gap for it; iOS b799091 `freeName`).
 */
@Composable
fun KachatFreeNameScreen(name: String, gap: GapInfo?, onBack: () -> Unit, onClaim: (KachatClaimTarget) -> Unit, vm: KachatLiveViewModel) {
    val colors = LocalAppColors.current
    KachatRoutePage(onBack) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Column(Modifier.fillMaxWidth().kachatGlass(colors).padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(18.dp)).background(KaspaTeal), contentAlignment = Alignment.Center) {
                    KachatFitText(
                        com.kachat.app.models.KachatNameLabel.display(name), color = Color.Black, fontSize = 22.sp, fontWeight = FontWeight.Black, minScale = 0.5f,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.kn_free_to_claim), color = colors.textSecondary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    KachatAvailablePill()
                }
                // no price a year: the claim's "For how long?" shows each length's (iOS 05db583)
            }
            KachatButton(stringResource(R.string.km_claim), Modifier.fillMaxWidth(), Icons.Default.AlternateEmail, prominent = true, enabled = gap != null, large = true) {
                if (gap != null) onClaim(KachatClaimTarget(name, gap))
            }
        }
    }
}

/** A pushed page with only its back button (iOS's inline navigation bar with no title). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KachatRoutePage(onBack: () -> Unit, content: @Composable () -> Unit) {
    val colors = LocalAppColors.current
    BackHandler(onBack = onBack)
    Scaffold(
        containerColor = colors.background,
        topBar = {
            CenterAlignedTopAppBar(
                title = {},
                navigationIcon = { SheetBarBackButton(onBack, Modifier.padding(start = 12.dp)) },
                colors = TopAppBarDefaults.centerAlignedTopAppBarColors(containerColor = colors.background)
            )
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) { content() }
    }
}

// MARK: - Edit KaChat Profile

/**
 * Where a source's lookup stands (iOS `KachatSocialLookup`, 169f6a0 / c124cb3). A field whose
 * lookup hasn't found what it shows no longer blocks saving (iOS 5cac6af, [KachatProfileSaveRule]).
 */
enum class KachatSocialLookup { NONE, LOOKING, FOUND, EMPTY, UNREACHABLE }

/**
 * When Edit KaChat Profile can save (iOS `KachatLiveProfileEditor.blocked` /
 * `hasUncheckedLinks`, 5cac6af). Only a malformed handle or Linktree username stops a save. A
 * filled-in field whose lookup hasn't found what it shows (still looking, unreachable, or nothing
 * there) doesn't: a social site being slow or unreachable from this phone must never stop a
 * profile (or a primary name) from saving. The link is saved as entered, every viewer's app looks
 * it up itself, and the editor just says so.
 */
object KachatProfileSaveRule {
    data class Field(val input: KachatSourceInput, val kind: SocialSource.Kind, val lookup: KachatSocialLookup)

    private fun notReviewed(f: Field) = !f.input.isEmpty && f.lookup != KachatSocialLookup.FOUND

    fun blocked(fields: List<Field>, badLinktree: Boolean): Boolean =
        badLinktree || fields.any { it.input.isBad(it.kind) }

    fun hasUncheckedLinks(fields: List<Field>): Boolean = fields.any(::notReviewed)
}

/**
 * One profile field's source as the editor holds it: the platform picked and the handle typed
 * after its prefix (iOS `KachatSourceInput`, c124cb3).
 */
data class KachatSourceInput(val platform: SocialSource.Platform = SocialSource.Platform.X, val handle: String = "") {
    val isEmpty: Boolean get() = handle.isBlank()

    fun source(kind: SocialSource.Kind): SocialSource? = SocialSource.from(platform, handle, kind)

    fun isBad(kind: SocialSource.Kind): Boolean = !isEmpty && source(kind) == null

    /** The source when the handle field holds a whole pasted link (rather than a handle). */
    fun pastedSource(kind: SocialSource.Kind): SocialSource? = if (SocialSource.looksLikeLink(handle)) source(kind) else null

    companion object {
        /** From a stored profile link. */
        fun stored(link: String?, kind: SocialSource.Kind): KachatSourceInput =
            SocialSource.from(link ?: "", kind)?.let { KachatSourceInput(it.platform, it.displayHandle) } ?: KachatSourceInput()
    }
}

/**
 * Review before a profile record goes out - what will be saved, the network fee, the chatting
 * address's balance before and after - the same confirmation every other name action shows; then
 * the device lock, the save, and the finished-transaction half sheet. Used by Set as Primary
 * (iOS `KachatProfileSaveSheet`, 7e238e5; a profile itself is edited in KaChat or KaPost). A full-screen swap with
 * Cancel top left, as every sheet in this port.
 */
@Composable
fun KachatProfileSaveSheet(
    title: String,
    confirmTitle: String,
    @StringRes doneTitle: Int,
    /** Builds the record to save when the sheet opens (Set as Primary reads your current profile). */
    makeProfile: suspend () -> Profile,
    onClose: () -> Unit,
    onSaved: () -> Unit = {},
    vm: KachatLiveViewModel = hiltViewModel(),
) {
    val colors = LocalAppColors.current
    val context = LocalContext.current
    val view = LocalView.current
    val prefs = remember { context.getSharedPreferences("kachat_prefs", Context.MODE_PRIVATE) }
    var privacySeen by remember { mutableStateOf(prefs.getBoolean(PRIVACY_SEEN_KEY, false)) }
    var profile by remember { mutableStateOf<Profile?>(null) }
    var fee by remember { mutableStateOf<Long?>(null) }
    var quoteError by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var sendError by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf<KachatTxDone?>(null) }
    val chattingBalance by vm.wallet.balance.collectAsState()
    val chattingBalanceKnown by vm.wallet.balanceKnown.collectAsState()
    val currentMakeProfile by rememberUpdatedState(makeProfile)
    val none = stringResource(R.string.kn_none)
    /** The "not enough funds" popup: the chatting address's QR to fund it (iOS 2b45d6e). It opens
     *  by itself once per sheet; after that the Fund button under the message opens it (iOS
     *  43d4bc0, IOS-084). */
    var showFunding by remember { mutableStateOf(false) }
    var fundingShownOnce by remember { mutableStateOf(false) }
    /** The last quote or save failed for lack of funds: the Fund button shows. */
    var shortOfFunds by remember { mutableStateOf(false) }
    /** Bumped to work the fee out again (iOS `Task { await quote() }`). */
    var quoteTick by remember { mutableIntStateOf(0) }
    val notEnoughFundsMessage = KaspaUnit.label(com.kachat.app.services.accountString(R.string.kn_not_enough_funds_send_1_kas))

    /** The save can't be paid: the chatting address has no spendable coin, or too little for the
     *  fee - read from the error alone, an unreachable node is not "no funds" (iOS
     *  `isShortOfFunds`, 43d4bc0). */
    fun isShortOfFunds(e: Throwable): Boolean =
        e.message?.contains("insufficient", ignoreCase = true) == true

    /** Short of funds: the popup the first time, the Fund button after that (iOS 43d4bc0). */
    fun noteShortOfFunds() {
        shortOfFunds = true
        if (!fundingShownOnce) {
            fundingShownOnce = true
            showFunding = true
        }
    }

    LaunchedEffect(quoteTick) {
        try {
            val p = currentMakeProfile()
            profile = p
            fee = vm.actions.profileFee(p)
            shortOfFunds = false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isShortOfFunds(e)) {
                quoteError = notEnoughFundsMessage
                noteShortOfFunds()
            } else {
                quoteError = context.kachatErrorText(e)
            }
        }
    }

    fun source(link: String?, kind: SocialSource.Kind): String =
        SocialSource.from(link ?: "", kind)?.let { "${it.platform.displayName} · ${it.platform.prefix}${it.displayHandle}" } ?: none

    fun authorize() {
        val p = profile ?: return
        context.kachatAuthorize {
            sending = true
            sendError = null
            vm.launch {
                try {
                    val tx = vm.actions.saveProfile(p)
                    privacySeen = true
                    prefs.edit().putBoolean(PRIVACY_SEEN_KEY, true).apply()
                    done = KachatTxDone(tx, doneTitle)
                    view.successHaptic()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (isShortOfFunds(e)) {
                        sendError = notEnoughFundsMessage
                        noteShortOfFunds()
                    } else {
                        sendError = context.kachatErrorText(e)
                    }
                }
                sending = false
            }
        }
    }

    KachatLiveForm(title = title, onClose = onClose) {
        profile?.let { p ->
            FormSection(header = stringResource(R.string.kn_your_profile)) {
                LabeledRow(stringResource(R.string.avatar), source(p.avatar, SocialSource.Kind.AVATAR)); SettingsDivider()
                LabeledRow(stringResource(R.string.banner), source(p.banner, SocialSource.Kind.BANNER)); SettingsDivider()
                LabeledRow(stringResource(R.string.bio), source(p.bio, SocialSource.Kind.BIO)); SettingsDivider()
                LabeledRow(stringResource(R.string.kn_linktree), p.linktree?.replace("https://", "") ?: none); SettingsDivider()
                LabeledRow(stringResource(R.string.kn_primary_name), p.primaryName?.let(com.kachat.app.models.KachatNameLabel::display) ?: none)
            }
        }
        val f = fee
        val qe = quoteError
        if (f != null || qe == null) {
            FormSection(footer = {
                when {
                    qe != null -> FundingErrorFooter(qe, shortOfFunds) { showFunding = true }
                    privacySeen -> FormFooter(com.kachat.app.services.accountString(R.string.kn_saved_on_chain_note))
                    else -> FormFooter(stringResource(R.string.kn_profiles_public_note))
                }
            }) {
                if (f != null) {
                    LabeledRow(stringResource(R.string.kl_network_fee), KaspaUnit.groupedAmount(f))
                    if (chattingBalanceKnown) {
                        SettingsDivider()
                        LabeledRow(com.kachat.app.services.accountString(R.string.kn_chatting_balance), KaspaUnit.groupedAmount(chattingBalance))
                        SettingsDivider()
                        LabeledRow(stringResource(R.string.kn_balance_after), KaspaUnit.groupedAmount(maxOf(0L, chattingBalance - f)), bold = true)
                    }
                } else {
                    LoadingRow(stringResource(R.string.kl_network_fee))
                }
            }
        } else {
            // iOS: an empty section whose footer carries the quote's error.
            FundingErrorFooter(qe, shortOfFunds) { showFunding = true }
        }
        FormSection(footer = { sendError?.let { FundingErrorFooter(it, shortOfFunds) { showFunding = true } } }) {
            FormButtonRow(confirmTitle, enabled = f != null && profile != null && !sending && done == null, busy = sending) { authorize() }
        }
    }

    // Closing the finished-transaction sheet closes this sheet, and then the caller's (iOS
    // onDismiss: dismiss(); onSaved()).
    done?.let { KachatTxDoneSheet(it, onDismiss = { done = null; onClose(); onSaved() }, vm = vm) }

    // Closes by itself once any KAS has arrived; either way the fee is worked out again (iOS
    // 43d4bc0: ZeroBalanceFundingSheetView with its default dismissAtSompi, 1 sompi).
    if (showFunding) {
        val reQuote: () -> Unit = {
            showFunding = false
            quoteError = null
            sendError = null
            fee = null
            quoteTick++
        }
        // As rememberZeroBalanceFundingGate: fetch now, then on the chatting address's first
        // funds and on the shared beat, only while the screen is in front (audit 2026-11-25 R2).
        LaunchedEffect(Unit) { vm.wallet.refreshBalance() }
        ZeroBalanceFundingRefresh(rememberScreenRunning(), vm.addressActivity.utxoActivityEvents) {
            vm.wallet.refreshBalance()
        }
        // iOS onChange: a change of the balance, not the one it opens with. Never under its own
        // Buy Kaspa flow (that would close the flow's last screens); once the flow is done instead
        // (iOS 824a30bb).
        LaunchedEffect(Unit) {
            vm.wallet.balance.drop(1).collect { balance ->
                if (vm.wallet.balanceKnown.value && balance >= FUNDED_SOMPI &&
                    !com.kachat.app.ui.screens.tokens.BuyKaspaFlowPresence.isOpen
                ) reQuote()
            }
        }
        LaunchedEffect(Unit) {
            androidx.compose.runtime.snapshotFlow { com.kachat.app.ui.screens.tokens.BuyKaspaFlowPresence.isOpen }
                .drop(1)
                .collect { open ->
                    if (!open && vm.wallet.balanceKnown.value && vm.wallet.balance.value >= FUNDED_SOMPI) reQuote()
                }
        }
        ZeroBalanceFundingDialog(
            walletAddress = vm.actions.myAddress,
            onDismiss = reQuote,
            title = notEnoughFundsMessage,
        )
    }
}

/** The balance at which the profile save's "not enough funds" popup closes itself: any KAS
 *  (iOS 43d4bc0). */
private const val FUNDED_SOMPI = 1L

/**
 * A profile save's error in red under its section and, while the last quote or save failed for
 * lack of funds, a Fund button that opens the funding popup again (iOS 43d4bc0 / a4d3402,
 * IOS-084: a `VStack` of the message and `Label("Fund", systemImage: "qrcode")`).
 */
@Composable
private fun FundingErrorFooter(text: String, showsFund: Boolean, onFund: () -> Unit) {
    val colors = LocalAppColors.current
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = colors.danger)
        if (showsFund) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.clickable(onClick = onFund),
            ) {
                Icon(Icons.Default.QrCode, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(16.dp))
                Text(stringResource(R.string.kn_fund), color = KaspaTeal, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** iOS `@AppStorage("kachat_profile_privacy_seen")`: the first save says profiles are public. */
private const val PRIVACY_SEEN_KEY = "kachat_profile_privacy_seen"

// MARK: - Expired names banner (Wallet)

/**
 * Compose bridge to the app-wide [com.kachat.app.services.kachatnames.KachatExpiredNamesModel]
 * (iOS b49a021d `KachatExpiredNamesModel.shared`): the Wallet tab's banner, the dock's Wallet dot
 * and Your Usernames' "1 Expired" all read the one model. The shell's dock badge sync loads it.
 */
@HiltViewModel
class KachatExpiredNamesViewModel @Inject constructor(
    val model: com.kachat.app.services.kachatnames.KachatExpiredNamesModel,
) : ViewModel()

/** The Wallet tab's banner while one of this wallet's .kachat names is in its grace period (iOS
 *  428a797b: attached at the top of Wallet). Tapping it opens the name (renew is there); the X
 *  hides it (iOS 6ac48a7 `KachatExpiredNamesBanner`). */
@Composable
fun KachatExpiredNamesBanner(walletAddress: String?, vm: KachatExpiredNamesViewModel = hiltViewModel()) {
    // loaded by the shell's dock badge sync (iOS b49a021d: not by the Wallet tab any more)
    val model = vm.model
    val expired by model.expired.collectAsState()
    val dismissed by model.dismissed.collectAsState()
    val visible = remember(expired, dismissed, walletAddress) { model.visible(expired, dismissed) }
    val n = visible.firstOrNull() ?: return
    val colors = LocalAppColors.current
    val orange = Color(0xFFFF9500)
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(orange.copy(alpha = 0.14f))
            .border(1.dp, orange.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
            .padding(12.dp),
    ) {
        Icon(Icons.Default.Warning, contentDescription = null, tint = orange, modifier = Modifier.padding(top = 2.dp).size(18.dp))
        Column(
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier
                .weight(1f)
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                ) { KachatDeepLink.pendingName.value = n.name },
        ) {
            Text(
                if (visible.size == 1) stringResource(R.string.kachat_expired_one_title)
                else stringResource(R.string.kachat_expired_many_title, visible.size),
                color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
            )
            Text(
                if (visible.size == 1) stringResource(R.string.kachat_expired_one_body, com.kachat.app.models.KachatNameLabel.display(n.name), KachatLive.day(kachatClampedSum(n.expiresAt, model.graceMs)))
                else stringResource(R.string.kachat_expired_many_body),
                color = colors.textSecondary, fontSize = 12.sp,
            )
        }
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(28.dp)
                .clickable(role = androidx.compose.ui.semantics.Role.Button) { model.dismissAll() }
                .semantics { contentDescription = tr(R.string.kcn_kp_dismiss_70afe) },
        ) {
            Icon(Icons.Default.Close, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(14.dp))
        }
    }
}

/** Your Usernames' red warning while names of yours are in grace (iOS a512e744 `expiredBadge`):
 *  "1 Expired" / "2 Expired", white on red, on Wallet's square. */
@Composable
fun KachatExpiredCountPill(count: Int) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(LocalAppColors.current.danger)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        KachatFitText(
            if (count == 1) stringResource(R.string.expn_one_expired) else stringResource(R.string.expn_count_expired, count),
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

// MARK: - Edit KaChat Profile (KaChat's own; KaPay never had it)
//
// The address profile editor and its social-link preview, kept from KaChat's earlier .kachat screens
// when KaPay's full .kachat code came back in (iOS 148a5331 `KachatProfileEditorView.swift`).

/**
 * Just the social lookups (avatar, banner, bio from a linked account), for the profile editor where
 * the registry isn't launched (mainnet, iOS 7227d69): it shows the live editor there, and its
 * previews look the accounts up, but nothing builds the registry stack.
 */
@HiltViewModel
class KachatSocialViewModel @Inject constructor(
    val social: KachatSocialImageResolver,
) : ViewModel()

/** A filled field's trailing clear button (iOS `xmark.circle.fill`, secondary). The 20dp icon
 *  sits 16 in from the edge as before; the tap target around it is 44dp, iOS's minimum. */
@Composable
private fun FormClearButton(onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .padding(end = 4.dp)
            .size(44.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Default.Cancel,
            contentDescription = stringResource(R.string.clear),
            tint = LocalAppColors.current.textSecondary,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * One profile field's source (avatar, banner or bio) looked up on this device, showing exactly the
 * piece other people will see (iOS `KachatSocialPreview`, 169f6a0 / c124cb3 / 0f44a07). The
 * caller composes it only while the handle names an account.
 *
 * It can't restart itself (iOS 0f44a07): the lookup runs in one LaunchedEffect at the top of this
 * composable, keyed only by the link and the Retry count - never by [lookup] or the result - so
 * swapping the spinner for the result doesn't cancel and relaunch it. Leaving the composition or a
 * new key cancels the old lookup, so only the latest one ever writes its state. Coming back into the
 * composition, it shows the resolver's stored answer at once and re-checks quietly (iOS d17d208).
 */
@Composable
private fun KachatSocialPreview(
    link: String,
    kind: SocialSource.Kind,
    lookup: KachatSocialLookup,
    onLookup: (KachatSocialLookup) -> Unit,
    resolver: KachatSocialImageResolver,
) {
    val colors = LocalAppColors.current
    val source = remember(link, kind) { SocialSource.from(link, kind) }
    var resolved by remember { mutableStateOf<SocialProfile?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val setLookup by rememberUpdatedState(onLookup)

    fun piece(p: SocialProfile?): String? = when (kind) {
        SocialSource.Kind.AVATAR -> p?.avatar
        SocialSource.Kind.BANNER -> p?.banner
        SocialSource.Kind.BIO -> p?.bio
    }

    // Debounced: one lookup once typing pauses; `attempt` reruns it for Retry. Whatever happens -
    // cancelled, restarted, failed - the state always lands somewhere final.
    LaunchedEffect(source?.link, attempt) {
        if (source == null) { resolved = null; setLookup(KachatSocialLookup.NONE); return@LaunchedEffect }
        // The preview came back into the composition (the Save / Clear review left the form and
        // closed again): the answer this screen already got shows at once - no debounce, no
        // "Looking up" flash, no refetch (iOS d17d208). Retry (attempt > 0) still runs the full
        // lookup.
        val cached = if (attempt == 0) resolver.cachedProfile(source) else null
        if (cached != null) {
            resolved = cached
            setLookup(if (piece(cached) == null) KachatSocialLookup.EMPTY else KachatSocialLookup.FOUND)
            // Still re-checked quietly (the resolver's own 5-minute freshness): a profile changed
            // on the platform lands here without the flash.
            val result = resolver.resolve(source)
            ensureActive()
            if (result !is KachatSocialImageResolver.Lookup.Answered || result.profile == cached) return@LaunchedEffect
            resolved = result.profile
            setLookup(if (piece(result.profile) == null) KachatSocialLookup.EMPTY else KachatSocialLookup.FOUND)
            return@LaunchedEffect
        }
        setLookup(KachatSocialLookup.LOOKING)
        delay(500)
        val result = resolver.resolve(source)
        ensureActive()
        resolved = result.profile
        setLookup(
            when (result) {
                is KachatSocialImageResolver.Lookup.Answered -> if (piece(result.profile) == null) KachatSocialLookup.EMPTY else KachatSocialLookup.FOUND
                is KachatSocialImageResolver.Lookup.Unreachable -> if (piece(result.profile) == null) KachatSocialLookup.UNREACHABLE else KachatSocialLookup.FOUND
            }
        )
    }

    if (source == null) return
    val name = source.platform.displayName
    SettingsDivider()
    Column(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.Center) {
        when (lookup) {
            KachatSocialLookup.NONE, KachatSocialLookup.LOOKING -> Row(verticalAlignment = Alignment.CenterVertically) {
                IosActivityIndicator(modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.kn_social_looking), color = colors.textSecondary, fontSize = 13.sp)
            }
            KachatSocialLookup.FOUND -> Column(Modifier.padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (kind) {
                    SocialSource.Kind.AVATAR -> ContactAvatar(imageUrl = resolved?.avatar, fallbackText = "", size = 64.dp)
                    SocialSource.Kind.BANNER -> {
                        val gradient = androidx.compose.ui.graphics.Brush.linearGradient(listOf(KaspaTeal.copy(alpha = 0.55f), KaspaTeal.copy(alpha = 0.15f)))
                        // Whole, at its own proportions (iOS c66bfc7).
                        WholeBanner(model = resolved?.banner, placeholderHeight = 90.dp, shape = RoundedCornerShape(8.dp)) {
                            Box(Modifier.fillMaxSize().background(gradient))
                        }
                    }
                    SocialSource.Kind.BIO -> Text(resolved?.bio ?: "", color = colors.textPrimary, fontSize = 15.sp)
                }
                Text(stringResource(R.string.kn_social_from, name), color = colors.textSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            KachatSocialLookup.EMPTY -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(KachatSymbols.PersonCircleBadgeExclamation, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                val missing = when (kind) {
                    SocialSource.Kind.AVATAR -> R.string.kn_social_no_avatar
                    SocialSource.Kind.BANNER -> R.string.kn_social_no_banner
                    SocialSource.Kind.BIO -> R.string.kn_social_no_bio
                }
                // Discord is read from a server invite: a username isn't one (iOS 518fdc8c)
                val text = if (source.platform == SocialSource.Platform.DISCORD && resolved?.notFound == true) {
                    stringResource(R.string.names54_discord_invite_not_found, source.handle)
                } else stringResource(missing, name)
                Text(text, color = colors.textSecondary, fontSize = 13.sp)
            }
            KachatSocialLookup.UNREACHABLE -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.SignalWifiStatusbarConnectedNoInternet4, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(10.dp))
                Text(stringResource(R.string.kn_couldnt_reach, name), color = colors.textSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(
                    stringResource(R.string.retry),
                    color = KaspaTeal,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { attempt++ }.padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        }
    }
}

/**
 * Platform picker, the handle after the platform's prefix, and the preview of what it shows (iOS
 * `sourceField`, c124cb3 / 0f44a07). A whole pasted link switches the picker to its platform.
 */
@Composable
private fun KachatSourceField(
    input: KachatSourceInput,
    onInput: (KachatSourceInput) -> Unit,
    kind: SocialSource.Kind,
    lookup: KachatSocialLookup,
    onLookup: (KachatSocialLookup) -> Unit,
    resolver: KachatSocialImageResolver,
) {
    val colors = LocalAppColors.current
    var picking by remember { mutableStateOf(false) }
    // iOS's menu Picker: the label, the choice on the right, the choices in a menu.
    Box {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { picking = true }.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.kn_account_on), color = colors.textPrimary, modifier = Modifier.weight(1f))
            Text(input.platform.displayName, color = KaspaTeal)
            Icon(Icons.Default.UnfoldMore, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
        }
        DropdownMenu(expanded = picking, onDismissRequest = { picking = false }) {
            SocialSource.Platform.choices(kind).forEach { p ->
                DropdownMenuItem(text = { Text(p.displayName) }, onClick = { onInput(input.copy(platform = p)); picking = false })
            }
        }
    }
    SettingsDivider()
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(input.platform.prefix, color = colors.textSecondary)
        com.kachat.app.ui.theme.IosPlainTextField(
            input.handle,
            { h ->
                val typed = input.copy(handle = h)
                val pasted = typed.pastedSource(kind)
                onInput(if (pasted != null) KachatSourceInput(pasted.platform, pasted.displayHandle) else typed)
            },
            stringResource(if (input.platform == SocialSource.Platform.DISCORD) R.string.kn_invite else R.string.kn_handle),
            Modifier.weight(1f),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrect = false, keyboardType = KeyboardType.Uri),
        )
        // One tap empties the field; saving then writes the profile without it (iOS 9638498).
        if (input.handle.isNotEmpty()) {
            FormClearButton {
                onInput(KachatSourceInput())
                onLookup(KachatSocialLookup.NONE)
            }
        }
    }
    // Only while the handle names an account: no empty row, and the lookup starts when it appears.
    input.source(kind)?.link?.let { link ->
        KachatSocialPreview(link, kind, lookup, onLookup, resolver)
    }
}

/**
 * The address profile (KACHAT_NAMES.md section 7): where the avatar, banner and bio come from (a
 * social profile link each - they can be different accounts), a Linktree link, and which of your
 * names labels you - written as a `kchat:1:profile:` self-transfer. No free text and no uploads:
 * what shows comes from a platform that moderates it (iOS `KachatLiveProfileEditor`, 5df42b4 /
 * 1322216 / 169f6a0 / c124cb3 / 0f44a07).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KachatLiveProfileEditorScreen(
    onBack: () -> Unit,
    /** On every network since iOS d36fc42: a profile is a self-send, with no registry behind it,
     *  so mainnet reads and saves it too. Only the primary name waits for mainnet's registry. */
    vm: KachatLiveViewModel? = if (KachatNamesService.profilesEnabled) hiltViewModel() else null,
    social: KachatSocialImageResolver = vm?.social ?: hiltViewModel<KachatSocialViewModel>().social,
) {
    val colors = LocalAppColors.current
    // Each piece's source: a platform from the picker plus the handle typed after its prefix.
    var avatarIn by remember { mutableStateOf(KachatSourceInput()) }
    var bannerIn by remember { mutableStateOf(KachatSourceInput()) }
    var bioIn by remember { mutableStateOf(KachatSourceInput()) }
    var avatarLookup by remember { mutableStateOf(KachatSocialLookup.NONE) }
    var bannerLookup by remember { mutableStateOf(KachatSocialLookup.NONE) }
    var bioLookup by remember { mutableStateOf(KachatSocialLookup.NONE) }
    var linktree by remember { mutableStateOf("") }
    var primary by remember { mutableStateOf("") }
    var activeNames by remember { mutableStateOf<List<String>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    // Save Profile opens the review sheet (iOS 7e238e5), which saves and then closes the editor.
    var showSave by remember { mutableStateOf(false) }
    // Clear Profile opens the same review sheet with the empty record (iOS 9638498).
    var showClear by remember { mutableStateOf(false) }
    var pickPrimary by remember { mutableStateOf(false) }
    // The editor's scroll position outlives the Save / Clear review drawn in its place, so Cancel
    // there returns to the field you were at - iOS shows the review as a sheet over the editor.
    val formScroll = rememberScrollState()

    // The read of the saved profile failed: nothing is known, so nothing may be saved over it; Save stays off until it's
    // read (iOS 1c54aa68, audit 2026-12-10-3 M5: saving empty fields would replace the real profile).
    var readFailed by remember { mutableStateOf(false) }
    /** The saved profile already shows something. */
    var hadProfile by remember { mutableStateOf(false) }
    var loadAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(loadAttempt) {
        val address = vm?.actions?.myAddress
        if (vm == null || address == null) { loaded = true; return@LaunchedEffect }
        readFailed = false
        runCatching { vm.registry.refreshIfStale() }
        // start from the newest profile, wherever it was saved (another device included; iOS
        // 5d4ce87) - never from an older copy that a save would write over it
        val isRead = vm.registry.syncOwnProfile(address)
        val own = vm.registry.ownProfile(address)?.profile
        if (own == null && !isRead) {
            readFailed = true
            return@LaunchedEffect
        }
        val p = own ?: try {
            // an answer with no profile is a fresh start; a failed read is not
            vm.registry.identity(address).profile
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            readFailed = true
            return@LaunchedEffect
        }
        if (p != null) {
            hadProfile = p.avatar != null || p.banner != null || p.bio != null
            avatarIn = KachatSourceInput.stored(p.avatar, SocialSource.Kind.AVATAR)
            bannerIn = KachatSourceInput.stored(p.banner, SocialSource.Kind.BANNER)
            bioIn = KachatSourceInput.stored(p.bio, SocialSource.Kind.BIO)
            linktree = Profile.linktreeUsername(p.linktree)
        }
        val held = KachatNamesRegistry.keyOf(address)?.let { key ->
            runCatching { vm.registry.names(key, includeInactive = false) }.getOrNull()
        }
        if (held != null) {
            activeNames = held.map { it.name }
        } else {
            // the names can't be read right now: saving must not drop the primary name (iOS 4f8e14bb)
            p?.primaryName?.let { activeNames = listOf(it) }
        }
        p?.primaryName?.let { if (it in activeNames) primary = it }
        loaded = true
    }

    // Once one field's account is found, the empty fields take the same account where its platform
    // can fill them - one handle sets up the whole profile, and each stays editable. Each effect
    // runs only when its own lookup changes (iOS onChange), and only fills empty fields, so it
    // can't feed itself.
    fun fillEmpty(input: KachatSourceInput) {
        // a saved profile: what was left out was left out on purpose (iOS 38e3570e, audit 2026-12-28: it came back as this
        // opened, and Save wrote it)
        if (hadProfile) return
        fun fits(kind: SocialSource.Kind) = input.platform in SocialSource.Platform.choices(kind)
        if (avatarIn.isEmpty && fits(SocialSource.Kind.AVATAR)) avatarIn = input
        if (bannerIn.isEmpty && fits(SocialSource.Kind.BANNER)) bannerIn = input
        if (bioIn.isEmpty && fits(SocialSource.Kind.BIO)) bioIn = input
    }
    LaunchedEffect(avatarLookup) { if (avatarLookup == KachatSocialLookup.FOUND) fillEmpty(avatarIn) }
    LaunchedEffect(bannerLookup) { if (bannerLookup == KachatSocialLookup.FOUND) fillEmpty(bannerIn) }
    LaunchedEffect(bioLookup) { if (bioLookup == KachatSocialLookup.FOUND) fillEmpty(bioIn) }

    // The Linktree field holds just the username (`linktr.ee/` is shown in front of it).
    val badLinktree = linktree.trim().let { it.isNotEmpty() && Profile.linktreeLinkFromUsername(it) == null }
    // Only a malformed handle or Linktree username stops a save; links that couldn't be checked
    // are saved as entered, with a note saying so (iOS 5cac6af).
    val saveFields = listOf(
        KachatProfileSaveRule.Field(avatarIn, SocialSource.Kind.AVATAR, avatarLookup),
        KachatProfileSaveRule.Field(bannerIn, SocialSource.Kind.BANNER, bannerLookup),
        KachatProfileSaveRule.Field(bioIn, SocialSource.Kind.BIO, bioLookup),
    )
    val blocked = KachatProfileSaveRule.blocked(saveFields, badLinktree)
    val hasUncheckedLinks = KachatProfileSaveRule.hasUncheckedLinks(saveFields)

    fun profile(): Profile = Profile(
        avatar = avatarIn.source(SocialSource.Kind.AVATAR)?.link,
        banner = bannerIn.source(SocialSource.Kind.BANNER)?.link,
        bio = bioIn.source(SocialSource.Kind.BIO)?.link,
        linktree = Profile.linktreeLinkFromUsername(linktree),
        primaryName = primary.ifEmpty { null }
    ).sanitized()

    if (showSave && vm != null) {
        KachatProfileSaveSheet(
            title = stringResource(R.string.kn_save_profile), confirmTitle = stringResource(R.string.kn_save_profile),
            doneTitle = R.string.kn_done_profile_saved, makeProfile = { profile() },
            onClose = { showSave = false }, onSaved = onBack, vm = vm
        )
        return
    }
    // The newest record is the whole profile, so the empty record IS "this address has nothing":
    // the indexer and every app show nothing for it from then on (iOS 9638498).
    if (showClear && vm != null) {
        KachatProfileSaveSheet(
            title = stringResource(R.string.kn_clear_profile), confirmTitle = stringResource(R.string.kn_clear_profile),
            doneTitle = R.string.kn_done_profile_cleared, makeProfile = { Profile() },
            onClose = { showClear = false }, onSaved = onBack, vm = vm
        )
        return
    }

    @Composable
    fun invalidHandleNote() = FormFooter(stringResource(R.string.kn_handle_bad), colors.danger)

    KachatLiveForm(
        title = stringResource(R.string.edit_kachat_profile), onClose = onBack, scrollState = formScroll,
        // Save sits top right (owner 2026-12-09, iOS 22ddf6e1); it was a row under Links.
        // Saves on every network: a profile is a self-send, with no registry behind it (iOS d36fc42).
        trailing = {
            SheetBarButton(
                stringResource(R.string.save), onClick = { showSave = true }, modifier = Modifier.padding(end = 12.dp),
                enabled = loaded && !blocked && KachatNamesService.profilesEnabled, emphasized = true,
            )
        },
    ) {
        if (readFailed) {
            FormSection {
                Text(
                    stringResource(R.string.a1c54_cov_couldnt_reach_network), color = colors.textSecondary,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                )
                FormButtonRow(stringResource(R.string.retry), enabled = true) { loadAttempt += 1 }
            }
        }
        // First, and called Username (owner's call, iOS 518fdc8c, 2026-11-23).
        FormSection(header = stringResource(R.string.nc_username)) {
            // The primary name needs the registry: until it launches on this network (mainnet)
            // there's no name to pick, so the profile saves without one (iOS d36fc42).
            if (!KachatNamesService.isLaunched) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.kn_primary_name), color = colors.textPrimary, modifier = Modifier.weight(1f))
                    Text(stringResource(R.string.coming_soon), color = colors.textSecondary)
                }
            } else
            // iOS's menu Picker: the label, the choice on the right, the choices in a menu.
            Box {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { pickPrimary = true }.padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.kn_primary_name), color = colors.textPrimary, modifier = Modifier.weight(1f))
                    Text(if (primary.isEmpty()) stringResource(R.string.kn_none) else com.kachat.app.models.KachatNameLabel.display(primary), color = KaspaTeal)
                    Icon(Icons.Default.UnfoldMore, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(expanded = pickPrimary, onDismissRequest = { pickPrimary = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.kn_none)) }, onClick = { primary = ""; pickPrimary = false })
                    activeNames.forEach { n ->
                        DropdownMenuItem(text = { Text(com.kachat.app.models.KachatNameLabel.display(n)) }, onClick = { primary = n; pickPrimary = false })
                    }
                }
            }
            // Get a username: names are claimed right here in KaChat now, so this closes and the
            // Usernames tab opens, wherever it lives (dock or Kaspa Hub; iOS 148a5331, 518fdc8c).
            // (The shell takes [KachatDeepLink.pendingTab] once this screen has closed.)
            SettingsDivider()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
                    onBack()
                    KachatDeepLink.pendingTab.value = true
                }.padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Default.AlternateEmail, contentDescription = null, tint = KaspaTeal, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.names54_get_a_username), color = KaspaTeal)
            }
        }
        FormSection(header = stringResource(R.string.avatar), footer = if (avatarIn.isBad(SocialSource.Kind.AVATAR)) ({ invalidHandleNote() }) else null) {
            KachatSourceField(avatarIn, { avatarIn = it }, SocialSource.Kind.AVATAR, avatarLookup, { avatarLookup = it }, social)
        }
        FormSection(header = stringResource(R.string.banner), footer = if (bannerIn.isBad(SocialSource.Kind.BANNER)) ({ invalidHandleNote() }) else null) {
            KachatSourceField(bannerIn, { bannerIn = it }, SocialSource.Kind.BANNER, bannerLookup, { bannerLookup = it }, social)
        }
        FormSection(header = stringResource(R.string.bio), footer = if (bioIn.isBad(SocialSource.Kind.BIO)) ({ invalidHandleNote() }) else null) {
            KachatSourceField(bioIn, { bioIn = it }, SocialSource.Kind.BIO, bioLookup, { bioLookup = it }, social)
        }
        FormSection(
            header = stringResource(R.string.kn_links),
            footer = if (badLinktree || hasUncheckedLinks) ({
                Column {
                    if (badLinktree) FormFooter(stringResource(R.string.kn_linktree_username_bad), colors.danger)
                    if (hasUncheckedLinks) FormFooter(stringResource(R.string.kn_save_unchecked_links))
                }
            }) else null
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("linktr.ee/", color = colors.textSecondary)
                com.kachat.app.ui.theme.IosPlainTextField(linktree, { linktree = it }, stringResource(R.string.kn_username), Modifier.weight(1f), keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrect = false, keyboardType = KeyboardType.Uri))
                if (linktree.isNotEmpty()) FormClearButton { linktree = "" }
            }
        }
        FormSection {
            // Same gate as saving: a clear IS a save, of the empty record.
            FormButtonRow(stringResource(R.string.kn_clear_profile), enabled = loaded && KachatNamesService.profilesEnabled, destructive = true) { showClear = true }
        }
    }
}

/** "Released in" with the live countdown to [ends]: its own composable, so the 1 s tick redraws
 *  only this line, not the whole name detail screen. */
@Composable
private fun KachatGraceCountdownText(ends: Long, color: androidx.compose.ui.graphics.Color) {
    // still while the .kachat section is kept hidden in Kaspa Hub (audit 2026-11-25 B20)
    val now by rememberKachatCountdownClock()
    val releasedIn = stringResource(R.string.kn_released_in)
    val left = KachatLive.countdown(ends - now, androidx.compose.ui.platform.LocalContext.current)
    Text(
        androidx.compose.ui.text.buildAnnotatedString {
            append(releasedIn)
            append(" ")
            pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"))
            append(left)
            pop()
        },
        color = color, fontSize = 12.sp,
    )
}
