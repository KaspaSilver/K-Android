package com.kachat.app.services.kachatnames

import com.google.gson.JsonParser
import com.kachat.app.ui.screens.feeKasText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

/** Usernames > the stats button: fees paid over 7 days, 30 days and all time (iOS 30eefd5b, 5d9bb760). */
class KachatNamesFeeStatsTest {
    private val params = Params(
        bond = 1, gapValue = 1, tCommit = 600, maxYears = 3, periodMs = KachatNames.YEAR_MS, graceMs = 1, renewWindowMs = 1,
        // by length 1, 2, 3, 4, 5+ bytes
        registerPrices = listOf(5000, 4000, 3000, 2000, 1000), renewPrices = listOf(500, 400, 300, 200, 100), offerMaxFee = 1
    )

    private fun ev(tx: String, op: String, name: String?, at: Long?, years: Long? = null) =
        Event(tx, op, name, at, years = years)

    @Test
    fun pricesPaidCountsRegistrationsRenewalsAndExtensions() {
        val events = listOf(
            ev("a", "register", "alice", 100),               // 1000
            ev("b", "register", "bo", 200, years = 3),       // 4000 + 2 * 400
            ev("c", "renew", "abc", 300, years = 2),         // 2 * 300
            ev("d", "extend", "x", 400),                     // 500
            ev("e", "sale", "alice", 500),                   // network fee only
            ev("f", "import", "zed", 600),                   // paid nothing here
            ev("a", "register", "alice", 100),               // the same event twice: once
            ev("g", "register", null, 700),                  // no name
            ev("h", "register", "late", null),               // no time
        )
        assertEquals(1000L + 4800 + 600 + 500, RegistryState.pricesPaid(events, Long.MIN_VALUE, params))
        // only after `since`
        assertEquals(600L + 500, RegistryState.pricesPaid(events, 200, params))
    }

    @Test
    fun pricesPaidKeepsYearsToWhatANameCanHold() {
        // a server's 1000 years counts as maxYears (3); 0 as 1
        val big = listOf(ev("a", "renew", "alice", 1, years = 1000))
        assertEquals(300L, RegistryState.pricesPaid(big, 0, params))
        val zero = listOf(ev("a", "register", "alice", 1, years = 0))
        assertEquals(1000L, RegistryState.pricesPaid(zero, 0, params))
        // a multi-byte name prices by its UTF-8 length: "é" is 2 bytes
        assertEquals(4000L, RegistryState.pricesPaid(listOf(ev("u", "register", "é", 1)), 0, params))
    }

    @Test
    fun dayTotalsAreByUtcDayAndEachEventOnce() {
        val day = RegistryState.DAY_MS
        val events = listOf(
            ev("a", "register", "alice", 10),                // day 0: 1000
            ev("b", "renew", "abc", day - 1),                // day 0: 300
            ev("c", "register", "bo", day + 5),              // day 1: 4000
            ev("c", "register", "bo", day + 5),              // the same event twice: once
            ev("d", "sale", "alice", day + 6),               // network fee only
        )
        assertEquals(mapOf(0 to 1300L, 1 to 4000L), RegistryState.dayTotals(events, params))
        assertNull(RegistryState.pricePaid(ev("d", "sale", "alice", 1), params))
        assertEquals(1000L, RegistryState.pricePaid(ev("a", "register", "alice", 1), params))
    }

    private fun state(events: List<Event>, feeDays: Map<Int, Long>?) = RegistryState(
        network = "testnet-10", registryCovenantId = "00", gaps = emptyList(), names = emptyList(), offers = emptyList(),
        applied = emptyList(), events = events, feeDays = feeDays
    )

    @Test
    fun aCopyAnswersFromItsEventsThenItsDayTotalsElseUnknown() {
        val day = RegistryState.DAY_MS
        // never trimmed: exact from the events
        val few = listOf(ev("a", "register", "alice", 3 * day + 10), ev("b", "register", "bo", 9 * day))
        assertEquals(5000L, state(few, null).pricesPaid(Long.MIN_VALUE, params))
        assertEquals(4000L, state(few, null).pricesPaid(5 * day, params))
        // trimmed (a full list): the events still reach back past `since`, so exact from them
        val full = List(RegistryState.EVENTS_KEEP) { ev("t$it", "list", "x", 2 * day + it) } + ev("z", "register", "bo", 9 * day)
        val days = mapOf(0 to 7000L, 9 to 4000L)
        assertEquals(4000L, state(full.takeLast(RegistryState.EVENTS_KEEP), days).pricesPaid(2 * day + 5, params))
        // past the oldest kept event: the day totals (whole UTC days), or unknown without them
        assertEquals(11_000L, state(full.takeLast(RegistryState.EVENTS_KEEP), days).pricesPaid(Long.MIN_VALUE, params))
        assertEquals(4000L, state(full.takeLast(RegistryState.EVENTS_KEEP), days).pricesPaid(day, params))
        assertNull(state(full.takeLast(RegistryState.EVENTS_KEEP), null).pricesPaid(Long.MIN_VALUE, params))
    }

    @Test
    fun parsesTheIndexerFeesAndActivityCursor() {
        val stats = JsonParser.parseString("""{"fees":{"total":"3722200000000","last24h":"500000000","last7d":"12300000000"},"names":5}""")
        val fees = IndexerApi.NamesStatsJson.parseFees(stats)!!
        assertEquals("3722200000000", fees.total)
        assertEquals("500000000", fees.last24h)
        assertEquals("12300000000", fees.last7d)
        assertNull(fees.last30d)
        assertNull(IndexerApi.NamesStatsJson.parseFees(JsonParser.parseString("""{"names":5}""")))

        val page = JsonParser.parseString("""{"events":[{"txId":"t1","op":"register","name":"alice","at":5,"years":2}],"next":"abc"}""")
        val (events, next) = IndexerApi.EventJson.parseEventsPage(page)
        assertEquals(listOf(Event("t1", "register", "alice", 5, years = 2)), events)
        assertEquals("abc", next)
        assertNull(IndexerApi.EventJson.parseEventsPage(JsonParser.parseString("""{"events":[]}""")).second)
    }

    @Test
    fun kasTextIsWholeAndGroupedFrom100Kas() {
        val sym = com.kachat.app.util.KaspaUnit.symbol
        assertEquals("37,222 $sym", feeKasText(3_722_200_000_000, Locale.US))
        assertEquals("12.5 $sym", feeKasText(1_250_000_000, Locale.US))
        assertEquals("0.01 $sym", feeKasText(1_000_000, Locale.US))
        assertEquals("100 $sym", feeKasText(10_000_000_000, Locale.US))
    }
}
