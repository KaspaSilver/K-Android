package com.kachat.app.ui.screens

import com.google.gson.JsonParser
import com.kachat.app.services.KaPostsScheduledStore
import com.kachat.app.util.SavedJsonList
import com.kachat.app.util.VoiceMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** iOS 1c54aa68, second round: the misc gaps closed on Android. */
class Misc1c54bTest {

    // Nextcloud videos: the container a cleaned copy is written as

    // Nextcloud thumbnails: keyed by server, user, file and change time

    // Voice bubbles: iOS's AudioBubble clock

    @Test
    fun `a voice bubble in a chat shows two-digit minutes, a room's one`() {
        assertEquals("00:14", VoiceMessage.formatBubbleDuration(14_900))
        assertEquals("01:03", VoiceMessage.formatBubbleDuration(63_000))
        assertEquals("00:00", VoiceMessage.formatBubbleDuration(-5))
        assertEquals("0:14", VoiceMessage.formatDuration(14_000))
    }

    // Posts drafts and scheduled posts: unreadable entries kept, never written over

    @Test
    fun `a draft this build can't read is kept and written back after the others`() {
        val raw = """[{"id":"a","text":"hi","threadSegments":[],"savedAt":5},{"text":"no id"},{"id":"b","threadSegments":[{"x":1}]}]"""
        val read = KaPostDraftStore.parse(raw)
        assertFalse(read.notAList)
        assertEquals(listOf("a"), read.items.map { it.id })
        assertEquals(2, read.unreadable.size)
        val written = SavedJsonList.keeping("""[{"id":"c"}]""", read.unreadable)
        val array = JsonParser.parseString(written).asJsonArray
        assertEquals(3, array.size())
        assertEquals("no id", array[1].asJsonObject["text"].asString)
    }

    @Test
    fun `saved drafts that aren't a list read as empty and are marked to be set aside`() {
        val read = KaPostDraftStore.parse("""{"id":"a"}""")
        assertTrue(read.notAList)
        assertTrue(read.items.isEmpty())
    }

    @Test
    fun `a scheduled post missing what every entry has is unreadable, the rest read`() {
        val good = """{"txId":"t1","text":"x","notBeforeMs":2,"createdAtMs":1,"spentOutpoints":["a:0"],"transaction":{},"status":"scheduled"}"""
        val missing = """{"txId":"t2","text":"y","notBeforeMs":3,"createdAtMs":1,"spentOutpoints":["b:1"],"status":"scheduled"}"""
        val read = KaPostsScheduledStore.parseEntries("[$good,$missing]")
        assertEquals(listOf("t1"), read.items.map { it.txId })
        assertEquals(1, read.unreadable.size)
    }

    @Test
    fun `coins of an unreadable scheduled post stay reserved while it reads as scheduled`() {
        val entries = listOf(
            JsonParser.parseString("""{"status":"scheduled","spentOutpoints":["a:0","a:1"]}"""),
            JsonParser.parseString("""{"spentOutpoints":["b:0"]}"""),
            JsonParser.parseString("""{"status":"submitted","spentOutpoints":["c:0"]}"""),
            JsonParser.parseString("""{"status":"scheduled","spentOutpoints":"d:0"}"""),
        )
        assertEquals(setOf("a:0", "a:1", "b:0"), KaPostsScheduledStore.reservedOutpoints(entries))
    }

    // Posts' offline row: in the list, under the top anchor

    @Test
    fun `back to top counts the offline row above the first post`() {
        assertFalse(feedAwayFromTop(2, offlineRow = true))
        assertTrue(feedAwayFromTop(3, offlineRow = true))
        assertTrue(feedAwayFromTop(2, offlineRow = false))
    }
}
