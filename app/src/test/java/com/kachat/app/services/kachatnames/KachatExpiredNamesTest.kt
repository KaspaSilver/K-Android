package com.kachat.app.services.kachatnames

import com.kachat.app.services.kachatnames.KachatNames.Codec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Expired usernames (iOS b49a021d, owner 2026-11-27: "make sure no one misses it"): the local
 * reminders before grace ends for every name, the count on Your Usernames, the expired names the
 * dock's Wallet dot counts, and the bell's once-per-wallet catch-up.
 */
class KachatExpiredNamesTest {
    private val day = 86_400_000L
    private val now = 2_000_000_000_000L
    private val chatting = ByteArray(32) { 7 }
    private val other = ByteArray(32) { 9 }

    private fun params(periodMs: Long, graceMs: Long, renewWindowMs: Long) = Params(
        bond = 0, gapValue = 0, tCommit = 600, maxYears = 2, periodMs = periodMs, graceMs = graceMs,
        renewWindowMs = renewWindowMs, registerPrices = List(5) { 0L }, renewPrices = List(5) { 0L }, offerMaxFee = 0
    )

    /** Mainnet: a year, 30 days of grace, a 30-day renewal window. */
    private val mainnet = params(KachatNames.YEAR_MS, 30 * day, 30 * day)

    /** A short testnet clock: 2-hour grace and renewal window. */
    private val testnet = params(day, 7_200_000L, 7_200_000L)

    private fun name(n: String, exp: Long, owner: ByteArray = chatting) =
        NameInfo(n, Codec.key(n), owner, 0, exp, Outpoint(KachatNames.ZERO32, 0))

    private fun plan(names: List<NameInfo>, p: Params = mainnet, push: Boolean = false) =
        KachatNameReminders.plan(names, p, now, chattingKey = chatting, pushCoversChatting = push)
            .associate { it.kind to it.date }

    @Test
    fun withPushOffEveryNameGetsEveryReminder() {
        val exp = now + 60 * day
        val graceEnds = exp + 30 * day
        assertEquals(
            mapOf(
                KachatNameReminders.KIND_RENEW to exp - 30 * day,
                // 3 days and 1 day before expiry (iOS 5d9bb760, audit 2026-12-01 M9)
                KachatNameReminders.KIND_3DAYS to exp - 3 * day,
                KachatNameReminders.KIND_1DAY to exp - day,
                KachatNameReminders.KIND_GRACE to exp,
                KachatNameReminders.KIND_GRACE_WEEK to graceEnds - 7 * day,
                KachatNameReminders.KIND_LAST_CALL to graceEnds - day,
            ),
            plan(listOf(name("alice", exp)))
        )
    }

    @Test
    fun pushCoversOnlyTheChattingAddressesRenewalAndExpiry() {
        val exp = now + 60 * day
        val graceEnds = exp + 30 * day
        // the chatting address's name: push sends renewal-open and expired; the grace-ending ones are local
        assertEquals(
            mapOf(
                KachatNameReminders.KIND_GRACE_WEEK to graceEnds - 7 * day,
                KachatNameReminders.KIND_LAST_CALL to graceEnds - day,
            ),
            plan(listOf(name("alice", exp)), push = true)
        )
        // a name on another address of the wallet: push never reaches it, so all six
        assertEquals(6, plan(listOf(name("bob", exp, other)), push = true).size)
    }

    @Test
    fun theDaysBeforeExpiryNeverComeBeforeRenewalOpens() {
        // testnet's 2-hour renewal window: both land on renewal opening, where the renew one rings
        val exp = now + 5 * 3_600_000L
        val out = plan(listOf(name("alice", exp)), testnet)
        assertEquals(exp - 7_200_000L, out[KachatNameReminders.KIND_RENEW])
        assertFalse(out.containsKey(KachatNameReminders.KIND_3DAYS))
        assertFalse(out.containsKey(KachatNameReminders.KIND_1DAY))
        // a 2-day window: the 3-day one lands on renewal opening (skipped), the 1-day one rings
        val two = params(KachatNames.YEAR_MS, 30 * day, 2 * day)
        val exp2 = now + 10 * day
        val out2 = plan(listOf(name("alice", exp2)), two)
        assertFalse(out2.containsKey(KachatNameReminders.KIND_3DAYS))
        assertEquals(exp2 - day, out2[KachatNameReminders.KIND_1DAY])
        // already past: only what's still ahead
        val soon = plan(listOf(name("alice", now + 2 * day)))
        assertFalse(soon.containsKey(KachatNameReminders.KIND_3DAYS))
        assertEquals(now + day, soon[KachatNameReminders.KIND_1DAY])
    }

    @Test
    fun onlyTheSoonestRemindersAreScheduled() {
        val wanted = (0 until 60).associate { "r$it" to now + (60 - it) * day }
        // no other account's reminders: the soonest 48
        val all = KachatNameReminders.budgetAcrossAccounts(wanted, emptyMap()).planned
        assertEquals(KachatNameReminders.MAXIMUM_PENDING, all.size)
        assertEquals("r59", all.first())
        assertTrue("r0" !in all && "r11" !in all && "r12" in all)
        // same time: by name
        assertEquals(listOf("a", "b"), KachatNameReminders.budgetAcrossAccounts(mapOf("b" to now, "a" to now), emptyMap()).planned)
    }

    // iOS 46bde0ad, audit 2026-12-01-2 L24: the budget is planned across the phone's accounts
    @Test
    fun anotherAccountsPlanIsTrimmedToAFairShare() {
        val other = "kachat-reminder-testnet-10-abcdefghijkl-"
        val mine = "kachat-reminder-testnet-10-mnopqrstuvwx-"
        assertEquals("testnet-10-abcdefghijkl", KachatNameReminders.walletGroup(other + "alice-1-lastcall"))
        // another account left 48 waiting: it keeps half, its last calls and expiries first
        val others = (0 until 40).associate { "${other}n$it-1-renew" to now + it * day } +
            (0 until 8).associate { "${other}l$it-1-lastcall" to now + (100 + it) * day }
        val wanted = (0 until 30).associate { "${mine}m$it-1-renew" to now + it * day } +
            mapOf("${mine}x-1-grace" to now + 200 * day, "${mine}x-1-lastcall" to now + 300 * day)
        val budget = KachatNameReminders.budgetAcrossAccounts(wanted, others)
        assertEquals(24, budget.trimmed.size)
        assertTrue(budget.trimmed.none { it.endsWith("-lastcall") })
        assertTrue("${other}n0-1-renew" !in budget.trimmed && "${other}n39-1-renew" in budget.trimmed)
        // this account gets what's left: 48 less the other's 24
        assertEquals(24, budget.planned.size)
        assertEquals(listOf("${mine}x-1-lastcall", "${mine}x-1-grace"), budget.planned.take(2))
        assertEquals(0, KachatNameReminders.rank("x-lastcall"))
        assertEquals(1, KachatNameReminders.rank("x-grace"))
        assertEquals(2, KachatNameReminders.rank("x-graceweek"))
    }

    @Test
    fun aNameInGraceStillGetsTheWeekBeforeAndTheLastCall() {
        // expired two days ago: 28 days of grace left
        val exp = now - 2 * day
        val graceEnds = exp + 30 * day
        assertEquals(
            mapOf(
                KachatNameReminders.KIND_GRACE_WEEK to graceEnds - 7 * day,
                KachatNameReminders.KIND_LAST_CALL to graceEnds - day,
            ),
            plan(listOf(name("alice", exp)))
        )
        // under a week left: the last call only
        assertEquals(
            mapOf(KachatNameReminders.KIND_LAST_CALL to now - 25 * day + 30 * day - day),
            plan(listOf(name("alice", now - 25 * day)))
        )
        // past the last call: nothing more
        assertEquals(emptyMap<String, Long>(), plan(listOf(name("alice", now - 29 * day - 1))))
    }

    @Test
    fun aShortGraceHasNoWeekBeforeAndItsLastCallIsHalfway() {
        val exp = now + 3_600_000L
        val p = testnet
        val out = plan(listOf(name("alice", exp)), p)
        assertFalse(out.containsKey(KachatNameReminders.KIND_GRACE_WEEK))
        // halfway through a 2-hour grace, not a day before
        assertEquals(exp + 3_600_000L, out[KachatNameReminders.KIND_LAST_CALL])
    }

    @Test
    fun theWeekBeforeNeedsAGraceLongerThanTwoWeeks() {
        val exp = now + 60 * day
        assertFalse(plan(listOf(name("alice", exp)), params(KachatNames.YEAR_MS, 14 * day, 30 * day)).containsKey(KachatNameReminders.KIND_GRACE_WEEK))
        assertTrue(plan(listOf(name("alice", exp)), params(KachatNames.YEAR_MS, 15 * day, 30 * day)).containsKey(KachatNameReminders.KIND_GRACE_WEEK))
    }

    @Test
    fun aJunkExpiryCannotWrapADate() {
        val out = KachatNameReminders.plan(listOf(name("alice", Long.MAX_VALUE - 1)), mainnet, now, chatting, false)
        assertTrue(out.all { it.date > now })
    }

    @Test
    fun yourUsernamesCountsAtLeastTheExpiredOnes() {
        assertEquals(3, KachatExpiredNamesModel.usernamesCount(3, 1))
        assertEquals(2, KachatExpiredNamesModel.usernamesCount(0, 2))
        assertEquals(0, KachatExpiredNamesModel.usernamesCount(0, 0))
    }

    @Test
    fun theWalletDotCountsTheNamesInGraceOnly() {
        val grace = mainnet.graceMs
        val names = listOf(
            name("active", now + day),
            name("grace2", now - 2 * day),
            name("grace1", now - 1),
            name("lapsed", now - grace - 1),
        )
        assertEquals(listOf("grace2", "grace1"), KachatNamesRegistry.inGracePeriod(names, grace, now).map { it.name })
    }

    @Test
    fun theBellCatchUpNotesRenewalAndExpiryAgainButNotLapses() {
        val old = KachatNamesNotifier.Snapshot(
            names = mapOf("alice" to KachatNamesNotifier.NameNote(5, renewNoted = true, graceNoted = true, lapsedNoted = true)),
            offersOnMine = setOf("o1"),
        )
        val again = KachatNamesNotifier.renotedForBell(old)
        assertEquals(KachatNamesNotifier.NameNote(5, renewNoted = false, graceNoted = false, lapsedNoted = true), again.names["alice"])
        assertEquals(setOf("o1"), again.offersOnMine)
    }

    @Test
    fun expiredNamesLoadOncePerMinuteUnlessTheRegistryMoves() {
        // audit 2026-11-27 L19: launch and every come-back ran two or three loads at once
        val last = 1_000_000L to 7
        assertEquals(false, KachatExpiredNamesModel.skipLoad(null, 7, 1_000_001L, force = false))
        assertEquals(true, KachatExpiredNamesModel.skipLoad(last, 7, 1_059_999L, force = false))
        assertEquals(false, KachatExpiredNamesModel.skipLoad(last, 7, 1_060_000L, force = false))
        assertEquals(false, KachatExpiredNamesModel.skipLoad(last, 8, 1_000_010L, force = false))
        assertEquals(false, KachatExpiredNamesModel.skipLoad(last, 7, 1_000_010L, force = true))
        // a clock that went back doesn't hold loads off
        assertEquals(false, KachatExpiredNamesModel.skipLoad(last, 7, 999_000L, force = false))
    }
}
