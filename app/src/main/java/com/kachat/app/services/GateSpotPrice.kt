package com.kachat.app.services

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

/**
 * Gate.io's spot ticker, the KAS price when CoinGecko doesn't answer (its keyless tier 429s bursts), so a throttled
 * CoinGecko doesn't leave an old price up (iOS 1c54aa68 `CoinGeckoService.getGateSpotPrice`, audit 2026-12-10-5 M8).
 * Gate quotes KAS in dollars (KAS_USDT) and, over BTC/USDT's last trade, in bitcoin; any other currency gets null.
 */
object GateSpotPrice {
    data class Ticker(val last: Double, val change: Double?)

    /** A price and its 24 h change in percent (null when not known). */
    data class Price(val price: Double, val change24h: Double?)

    private const val TICKERS_URL = "https://api.gateio.ws/api/v4/spot/tickers"

    /** The first row of Gate's `/spot/tickers` answer: its last trade (finite, above 0) and 24 h change. */
    internal fun parseTicker(body: String): Ticker? = try {
        val rows = com.google.gson.JsonParser.parseString(body)
        val row = rows.takeIf { it.isJsonArray }?.asJsonArray?.firstOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
        val last = row?.get("last")?.takeIf { it.isJsonPrimitive }?.asString?.toDoubleOrNull()
        if (row == null || last == null || !last.isFinite() || last <= 0) null
        else Ticker(last, row.get("change_percentage")?.takeIf { it.isJsonPrimitive }?.asString?.toDoubleOrNull()?.takeIf { it.isFinite() })
    } catch (e: Exception) {
        null
    }

    /** The price in [currency] ("usd", "btc"; lowercase ISO) from the KAS/USDT and BTC/USDT tickers: dollars with
     *  their change, bitcoin as KAS over BTC with no change; null for any other currency or a missing ticker. */
    internal fun priceIn(currency: String, kas: Ticker?, bitcoin: Ticker?): Price? = when (currency.lowercase()) {
        "usd" -> kas?.let { Price(it.last, it.change) }
        "btc" -> {
            if (kas == null || bitcoin == null || bitcoin.last <= 0) null
            else (kas.last / bitcoin.last).takeIf { it.isFinite() && it > 0 }?.let { Price(it, null) }
        }
        else -> null
    }

    /** The price now from Gate, or null (another currency, offline, no answer). */
    suspend fun currentPrice(currency: String): Price? {
        val code = currency.lowercase()
        if (code != "usd" && code != "btc") return null
        return coroutineScope {
            val bitcoin = if (code == "btc") async { fetchTicker("BTC_USDT") } else null
            val kas = fetchTicker("KAS_USDT")
            priceIn(code, kas, bitcoin?.await())
        }
    }

    private suspend fun fetchTicker(pair: String): Ticker? = withContext(Dispatchers.IO) {
        try {
            val connection = java.net.URL("$TICKERS_URL?currency_pair=$pair").openConnection() as java.net.HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.useCaches = false
            try {
                if (connection.responseCode != 200) null
                else parseTicker(connection.inputStream.bufferedReader().use { it.readText() })
            } finally {
                connection.disconnect()
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
}
