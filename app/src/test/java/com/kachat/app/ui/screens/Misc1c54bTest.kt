package com.kachat.app.ui.screens

import com.google.gson.JsonParser
import com.kachat.app.services.NextcloudService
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

    @Test
    fun `an mp4 stays mp4 and every other video goes as QuickTime, as iPhone names it`() {
        val names = com.kachat.app.util.NextcloudMediaNames
        assertEquals(com.kachat.app.util.NextcloudMediaNames.Kind("mp4", "video/mp4"), names.videoTypesFor(names.videoSourceExt("clip.MP4", "video/mp4")).first())
        assertEquals(com.kachat.app.util.NextcloudMediaNames.Kind("mov", "video/quicktime"), names.videoTypesFor(names.videoSourceExt("IMG_1.MOV", "video/quicktime")).first())
        assertEquals(com.kachat.app.util.NextcloudMediaNames.Kind("mov", "video/quicktime"), names.videoTypesFor(names.videoSourceExt(null, "video/3gpp")).first())
        assertEquals(com.kachat.app.util.NextcloudMediaNames.Kind("mov", "video/quicktime"), names.videoTypesFor(names.videoSourceExt(null, null)).first())
    }

    // Nextcloud thumbnails: keyed by server, user, file and change time

    @Test
    fun `a thumbnail key changes with the file's change time and its account`() {
        val key = NextcloudService.thumbnailKey("https://cloud.example", "ann", "Photos/a.jpg", 1_700_000_000_000)
        assertTrue(key.startsWith(NextcloudService.THUMBNAIL_KEY_PREFIX))
        assertEquals(key, NextcloudService.thumbnailKey("https://cloud.example", "ann", "Photos/a.jpg", 1_700_000_000_400))
        assertNotEquals(key, NextcloudService.thumbnailKey("https://cloud.example", "ann", "Photos/a.jpg", 1_700_000_001_000))
        assertNotEquals(key, NextcloudService.thumbnailKey("https://cloud.example", "bob", "Photos/a.jpg", 1_700_000_000_000))
        assertNotEquals(key, NextcloudService.thumbnailKey("https://cloud.example", "ann", "Photos/a.jpg", null))
    }

    @Test
    fun `only a preview the server can't make is never asked for again`() {
        for (code in listOf(404, 415, 500, 501)) assertTrue(NextcloudService.refusesPreview(code))
        // sign-in, busy and no answer are asked again
        for (code in listOf(401, 403, 429, 503, 200)) assertFalse(NextcloudService.refusesPreview(code))
        assertFalse(NextcloudService.refusesPreview(null))
    }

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
