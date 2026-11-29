package com.kachat.app.util

import java.util.Locale

/** Resolves a lowercase ISO 4217 code (e.g. "usd", "eur" - see AppSettingsRepository.currency)
 *  to its display symbol (e.g. "$", "€"), falling back to the uppercased code itself if the
 *  platform doesn't recognize it. */
fun currencySymbolFor(currencyCode: String): String {
    // Not ISO 4217 - Currency.getInstance() below throws for it (caught, falling back to "BTC"),
    // but the Unicode Bitcoin sign reads better as a prefix than the bare code.
    if (currencyCode.equals("btc", ignoreCase = true)) return "₿"
    // Looked up once per currency: Portfolio's rows and chart headers ask on every
    // recomposition, and each lookup built a currency NumberFormat (iOS b45cda1).
    return currencySymbols.getOrPut(currencyCode) {
        try {
            java.text.NumberFormat.getCurrencyInstance(Locale.US).apply {
                currency = java.util.Currency.getInstance(currencyCode.uppercase())
            }.currency?.symbol ?: currencyCode.uppercase()
        } catch (e: Exception) {
            currencyCode.uppercase()
        }
    }
}

private val currencySymbols = java.util.concurrent.ConcurrentHashMap<String, String>()

/**
 * How many decimals [currencyCode]'s amounts are written with: none for the yen, won and rupiah
 * (nothing smaller than one is in use, so "¥1,500.00" only pads), eight for bitcoin (a satoshi),
 * two for the rest (iOS e0ecf6ec `currencyMinorUnits`, audit 2026-11-29).
 */
fun currencyMinorUnits(currencyCode: String): Int = when (currencyCode.lowercase()) {
    "jpy", "krw", "idr" -> 0
    "btc" -> 8
    else -> 2
}

/**
 * [value] rounded to [decimals] places, as it will be written, with no negative zero: the sign of
 * an amount is decided after rounding, so -0.001 reads "$0.00", never "-$0.00" (iOS e0ecf6ec
 * `roundedForDisplay`, audit 2026-11-29). Half away from zero, as Swift's `rounded()`.
 */
fun roundedForDisplay(value: Double, decimals: Int): Double {
    if (!value.isFinite()) return value
    val factor = Math.pow(10.0, maxOf(0, decimals).toDouble())
    val scaled = value * factor
    val rounded = (if (scaled < 0) -Math.floor(-scaled + 0.5) else Math.floor(scaled + 0.5)) / factor
    if (!rounded.isFinite()) return value
    return if (rounded == 0.0) 0.0 else rounded
}

/** Generic fiat total formatter - symbol, then the amount grouped the way the phone writes
 *  numbers ("$1,234.56"), in the currency's own decimals ([currencyMinorUnits]: none for yen,
 *  won and rupiah) unless asked for others, its sign taken after rounding so nothing reads
 *  "-$0.00" (iOS CurrencyFormat.swift `formatFiatAmount`, e0ecf6ec; owner 2026-11-22: a decimal
 *  NumberFormatter with grouping in the current locale). Display only, never parsed back - see
 *  [KaspaFiatAmountState], which keeps its own plain edit buffer. [locale] is for tests. */
fun formatFiatAmount(value: Double, currencyCode: String, decimals: Int? = null, locale: Locale = fiatNumberLocale()): String {
    val digits = decimals ?: currencyMinorUnits(currencyCode)
    val rounded = roundedForDisplay(value, digits)
    val sign = if (rounded < 0) "-" else ""
    val format = fiatDecimalFormats.getOrPut("${locale.toLanguageTag()}|$digits") {
        (java.text.NumberFormat.getNumberInstance(locale) as? java.text.DecimalFormat
            ?: java.text.DecimalFormat("#,##0", java.text.DecimalFormatSymbols.getInstance(locale))).apply {
            isGroupingUsed = true
            minimumFractionDigits = digits
            maximumFractionDigits = digits
        }
    }
    // One formatter per locale and digit count (rows ask on every recomposition); DecimalFormat
    // isn't thread-safe.
    val number = synchronized(format) { format.format(kotlin.math.abs(rounded)) }
    return "$sign${currencySymbolFor(currencyCode)}$number"
}

/** iOS's `Locale.current`: the language chosen in Settings > Language (iOS writes it to
 *  AppleLanguages, so `Locale.current` follows it), else the phone's own. */
internal fun fiatNumberLocale(): Locale = try {
    androidx.appcompat.app.AppCompatDelegate.getApplicationLocales()[0] ?: Locale.getDefault()
} catch (e: Throwable) {
    Locale.getDefault()
}

private val fiatDecimalFormats = java.util.concurrent.ConcurrentHashMap<String, java.text.DecimalFormat>()

/**
 * Trimmed 8-decimal KAS amount (e.g. "12.5" rather than "12.50000000"). Deliberately no thousands
 * separators — this feeds live-editable amount text fields ([KaspaFiatAmountState] and the
 * Portfolio transaction editor's quantity field), where a comma would break `toDoubleOrNull()`
 * parsing. For a display-only comma-grouped variant, see [formatKasAmountGrouped].
 */
fun formatKasAmount(kas: Double): String {
    return String.format(Locale.US, "%.8f", kas).trimEnd('0').trimEnd('.')
}

/** Same as [formatKasAmount] but with thousands separators (e.g. "12,345.5") — for read-only display only, never for a value that gets parsed back (e.g. an editable text field). */
fun formatKasAmountGrouped(kas: Double): String {
    return String.format(Locale.US, "%,.8f", kas).trimEnd('0').trimEnd('.')
}
