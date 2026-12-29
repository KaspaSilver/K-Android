package com.kachat.app.services

import com.kachat.app.services.UnreadReactions.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 5455cd09 `UnreadReactions`. */
class UnreadReactionsTest {
    private val saved = HashMap<String, String?>()
    private val me = "kaspa:me"
    private val chat = Place.chat("kaspa:Alice")
    private fun make() = UnreadReactions({ saved[it] }, { k, v -> saved[k] = v }, { 1_000L })

    private fun UnreadReactions.add(tx: String, at: Long, target: String = "m1", who: String = "kaspa:alice", place: Place = chat, on: Boolean = false) =
        note(me, place, target, who, tx, at, isAdded = true, isOnScreen = on)

    @Test fun onePerPersonAndMessage() {
        val r = make().apply { count(me, chat) }
        assertEquals(1, r.add("a", 2_000))
        assertEquals("another emoji on the same message", 0, r.add("b", 3_000))
        assertEquals(1, r.add("c", 3_000, target = "m2"))
        assertEquals("the same one read again", 0, r.add("c", 3_000, target = "m2"))
        assertEquals(2, r.count(me, chat))
    }

    @Test fun takenBackItGoesAndAnOlderOneNeverBringsItBack() {
        val r = make().apply { count(me, chat) }
        r.add("a", 2_000)
        assertEquals(-1, r.note(me, chat, "m1", "kaspa:alice", "b", 3_000, isAdded = false, isOnScreen = false))
        assertEquals("older than the taking back", 0, r.add("c", 2_500))
        assertEquals(0, r.count(me, chat))
    }

    @Test fun nothingFromBeforeTheListOrOnScreen() {
        val r = make().apply { count(me, chat) }
        assertFalse(r.isNew(me, "old", 1_000))
        assertEquals(0, r.add("old", 900))
        assertEquals(0, r.add("seen", 2_000, on = true))
        assertFalse(r.isNew(me, "seen", 2_000))
        assertEquals(0, r.count(me, chat))
    }

    @Test fun readingLeavesWhatCameSince() {
        val r = make().apply { count(me, chat) }
        r.add("a", 2_000)
        val seen = r.txIds(me, chat)
        r.add("b", 3_000, target = "m2")
        r.read(me, chat, only = seen)
        assertEquals(setOf("b"), r.txIds(me, chat))
        r.read(me, chat)
        assertEquals(0, r.count(me, chat))
    }

    @Test fun hiddenMembersAreLeftOutAndPlacesAreApart() {
        val group = Place.group("AB")
        val r = make().apply { count(me, group) }
        r.add("a", 2_000, place = group)
        r.add("b", 2_000, who = "kaspa:bob", place = group)
        assertEquals(1, r.count(me, group, leavingOut = setOf("kaspa:Bob")))
        assertEquals(0, r.count(me, Place.room("ab")))
    }

    @Test fun keptAcrossARestartPerAccount() {
        make().apply { count(me, chat); add("a", 2_000); add("b", 2_000, place = Place.room("my room")) }
        val again = make()
        assertEquals(1, again.count(me, chat))
        assertEquals(1, again.count(me, Place.room("My Room")))
        assertEquals(0, again.count("kaspa:other", chat))
        again.readChats(me)
        assertEquals(0, make().count(me, chat))
        assertEquals(1, make().count(me, Place.room("my room")))
        again.removeAll(me)
        assertEquals(null, saved[UnreadReactions.key(me)])
    }

    @Test fun theOldestAreForgottenAndNeverNewAgain() {
        val r = make().apply { count(me, chat) }
        for (i in 0..UnreadReactions.SEEN_LIMIT) r.add("t$i", 2_000L + i, target = "m$i")
        assertFalse(r.isNew(me, "t0", 2_000))
        assertTrue(r.isNew(me, "x", 2_001))
    }
}
