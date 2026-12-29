package com.kachat.app.services

import android.content.Context
import android.telephony.TelephonyManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

/**
 * Which exchange features K offers, by country (iOS 5d764661 / 62f2b6ae `ExchangeAvailability`, owner 2026-12-15; App
 * Review 3.1.5(iii): exchange services only where the provider can legally operate). Remembered, so screens draw at once.
 *
 * - ChangeNOW (Other Cryptos, Buy Kaspa with Crypto's coins): not in the US, UK, India or Russia (its terms, section 11,
 *   2026-09-18), nor Belarus.
 * - Debit card buy (Stripe's onramp, through Trestly's page): US and EU only (Stripe's onramp availability).
 * - The kUSDT pool (Swap's kUSDT) and Trestly's site: not in the UK, Russia or Belarus (Trestly's terms, section 5).
 *
 * The UK has none (FCA crypto promotion rules). No answer offers nothing. Hidden, never greyed out.
 *
 * **Since App Review's second 3.1.5(iii) round (iOS 62f2b6ae, owner 2026-12-17) K offers no exchange of its own**:
 * ChangeNOW is off everywhere, and so are the native kUSDT pool swap and the debit card buy ([NATIVE_EXCHANGES]). What's
 * left is Trestly's own website, a Kaspa Hub section, with one address connected ([Feature.TRESTLY_SITE]). History always
 * shows.
 *
 * The country: iPhone reads the Apple ID's App Store country (StoreKit `Storefront`). Android has no free equivalent
 * without Play Billing, so this reads the SIM's country, then the mobile network's ([readCountry]); this is the one place
 * to switch to Play's country later. ISO 3166-1 alpha-3, as StoreKit gives it ("USA", "GBR").
 */
object ExchangeAvailability {
    enum class Feature {
        CHANGE_NOW,
        CARD_BUY,
        /** The native kUSDT ⇄ KAS swap and the screens that open Trestly from inside K's own flows. */
        KUSDT_POOL,
        /** Trestly's website in Kaspa Hub. */
        TRESTLY_SITE,
    }

    /** ChangeNOW, the native kUSDT swap and card buying (iOS 62f2b6ae `nativeExchanges`, owner 2026-12-17): off for
     *  every country. */
    const val NATIVE_EXCHANGES = false

    private const val PREFS = "kachat_exchange_availability"
    private const val SAVED_KEY = "kachat_storefront_country_v1"

    private val _country = MutableStateFlow<String?>(null)
    /** ISO 3166-1 alpha-3; null until known (nothing is offered then). */
    val country: StateFlow<String?> = _country.asStateFlow()

    private val CHANGE_NOW_BLOCKED = setOf("USA", "GBR", "IND", "RUS", "BLR")
    private val KUSDT_POOL_BLOCKED = setOf("GBR", "RUS", "BLR")
    private val CARD_BUY_ALLOWED = setOf(
        "USA",
        // the EU's 27
        "AUT", "BEL", "BGR", "HRV", "CYP", "CZE", "DNK", "EST", "FIN", "FRA", "DEU", "GRC", "HUN", "IRL",
        "ITA", "LVA", "LTU", "LUX", "MLT", "NLD", "POL", "PRT", "ROU", "SVK", "SVN", "ESP", "SWE",
    )

    @Volatile private var appContext: Context? = null

    /** The saved country, then the phone's own now (the app's start calls it; iOS's first use, `MainTabView`). */
    fun init(context: Context) {
        val app = context.applicationContext
        if (appContext == null) {
            appContext = app
            if (_country.value == null) {
                _country.value = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(SAVED_KEY, null)
            }
        }
        refresh()
        // the dock may have been worked out before the country was read
        com.kachat.app.ui.DockLayout.offeredHereChanged()
    }

    /** Reads the country again (iOS follows `Storefront.updates` while K runs): on each start of the main screens. */
    fun refresh() {
        val app = appContext ?: return
        readCountry(app)?.let { set(app, it) }
        // a debug build with no SIM or network (an emulator) acts as the US, where review usually tests (iOS's DEBUG)
        if (_country.value == null && com.kachat.app.BuildConfig.DEBUG) {
            _country.value = "USA"
            com.kachat.app.ui.DockLayout.offeredHereChanged()
        }
    }

    fun allows(feature: Feature): Boolean = allows(feature, _country.value)

    /** Pure, for tests. */
    internal fun allows(feature: Feature, country: String?): Boolean {
        country ?: return false
        return when (feature) {
            Feature.CHANGE_NOW -> NATIVE_EXCHANGES && country !in CHANGE_NOW_BLOCKED
            Feature.CARD_BUY -> NATIVE_EXCHANGES && country in CARD_BUY_ALLOWED
            Feature.KUSDT_POOL -> NATIVE_EXCHANGES && country !in KUSDT_POOL_BLOCKED
            Feature.TRESTLY_SITE -> country !in KUSDT_POOL_BLOCKED
        }
    }

    private fun set(context: Context, code: String) {
        val upper = code.uppercase(Locale.ROOT)
        if (upper.isEmpty() || upper == _country.value) return
        _country.value = upper
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(SAVED_KEY, upper).apply()
        com.kachat.app.ui.DockLayout.offeredHereChanged()
    }

    /** The SIM's country, else the mobile network's, as alpha-3; null with neither (no SIM, Wi-Fi only, airplane mode). */
    private fun readCountry(context: Context): String? {
        val telephony = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return null
        val alpha2 = listOf(
            runCatching { telephony.simCountryIso }.getOrNull(),
            runCatching { telephony.networkCountryIso }.getOrNull(),
        ).firstOrNull { !it.isNullOrBlank() && it.trim().length == 2 } ?: return null
        return alpha3(alpha2)
    }

    /** "us" → "USA". Pure, for tests. */
    internal fun alpha3(alpha2: String): String? =
        runCatching { Locale("", alpha2.trim().uppercase(Locale.ROOT)).isO3Country }.getOrNull()?.takeIf { it.length == 3 }
}
