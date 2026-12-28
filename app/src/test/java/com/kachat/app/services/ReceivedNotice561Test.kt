package com.kachat.app.services

import android.app.NotificationManager
import android.media.AudioManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What K's own banner says for Kaspa received while K is open, and what rings with it (iOS f4e704f4, 03fbc59c). */
class ReceivedNotice561Test {
    private val address = "kaspa:qram07v34rnfwthwc7vssvgapxtdy9mheg8mz0v0yudqtm8z94sv5upwasd8q"

    private fun push(amount: String?, to: String? = address, isOwnChange: Boolean = false) = ReceivedWording.addressPush(
        amount, "KAS", to, isOwnChange, "Leftover Kaspa Moved", { "Received $it" }, { kas, place -> "Received $kas on $place" },
    )

    @Test
    fun `a received push names the amount and the address`() {
        assertEquals(ReceivedNotice(null, "Received 50 KAS on kaspa:qram07v3...wasd8q"), push("50"))
        assertEquals(ReceivedNotice(null, "Received 50 KAS"), push("50", to = null))
        assertEquals(ReceivedNotice(null, "Received Kaspa"), push(null))
        assertEquals(ReceivedNotice(null, "Received Kaspa"), push(" "))
    }

    @Test
    fun `a send's own leftover is never received`() {
        assertEquals(ReceivedNotice("Leftover Kaspa Moved", "50 KAS"), push("50", isOwnChange = true))
        assertEquals(ReceivedNotice(null, "Leftover Kaspa Moved"), push(null, isOwnChange = true))
    }

    @Test
    fun `a tip says how much, else Posts`() {
        assertEquals(ReceivedNotice("Received tip", "0.2 KAS"), ReceivedWording.tip("0.2", "KAS", "Received tip", "Posts"))
        assertEquals(ReceivedNotice("Received tip", "Posts"), ReceivedWording.tip(null, "KAS", "Received tip", "Posts"))
    }

    @Test
    fun `a chat payment names its sender only when K's own push server says so`() {
        fun payment(kas: String?, isNamed: Boolean) = ReceivedWording.chatPayment(kas, "TKAS", "alice", address, isNamed) { "Received $it" }
        assertEquals(ReceivedNotice("alice", "Received 1.5 TKAS", address), payment("1.5", isNamed = true))
        assertEquals(ReceivedNotice(null, "Received 1.5 TKAS", null), payment("1.5", isNamed = false))
        assertEquals("Received Kaspa", payment(null, isNamed = true).text)
    }

    @Test
    fun `the banner rings as a notification would`() {
        val all = NotificationManager.INTERRUPTION_FILTER_ALL
        fun alert(ringer: Int, filter: Int = all, isLoud: Boolean = true) = ReceivedNotices.alert(true, true, isLoud, ringer, filter)
        assertEquals(ReceivedNotices.Alert(sounds = true, vibrates = true), alert(AudioManager.RINGER_MODE_NORMAL))
        assertEquals(ReceivedNotices.Alert(sounds = false, vibrates = true), alert(AudioManager.RINGER_MODE_VIBRATE))
        val nothing = ReceivedNotices.Alert(sounds = false, vibrates = false)
        assertEquals(nothing, alert(AudioManager.RINGER_MODE_SILENT))
        assertEquals(nothing, alert(AudioManager.RINGER_MODE_NORMAL, filter = NotificationManager.INTERRUPTION_FILTER_PRIORITY))
        assertEquals(nothing, alert(AudioManager.RINGER_MODE_NORMAL, isLoud = false))
        // the sound switch off: no sound, whatever the phone
        assertEquals(nothing, ReceivedNotices.alert(false, false, true, AudioManager.RINGER_MODE_NORMAL, all))
    }

    @Test
    fun `Posts notices are known by their group or their title, old and new`() {
        fun isPosts(group: String?, title: String?, isTagged: Boolean) = KaPostsNotifier.isPostsNotice(group, title, isTagged, posts = "Beiträge")
        assertTrue(isPosts("kaposts", null, isTagged = false))
        for (title in listOf("KaPosts", "KaPost", "Posts", "Beiträge")) assertTrue(title, isPosts(null, title, isTagged = true))
        // a chat with someone you named Posts: K's own notification, which has no tag
        assertFalse(isPosts(null, "Posts", isTagged = false))
        assertFalse(isPosts(null, "alice", isTagged = true))
    }
}
