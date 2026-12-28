package com.kachat.app.services

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationManagerCompat
import com.kachat.app.ui.components.ReceivedBanner

/**
 * Kaspa received, in full words, for K's own banner (iOS f4e704f4 `ReceivedBanner.Item`). The system notification may be
 * shortened by Show in Notifications: that hides what a locked phone shows, and this is only ever drawn inside K.
 */
data class ReceivedNotice(
    val title: String?,
    val text: String,
    /** Whose picture it shows; null is the Kaspa logo. */
    val person: String? = null,
)

/** What K's own banner says (iOS f4e704f4, 03fbc59c `ReceivedBanner.item(from:)`). The texts come in, so it stays pure. */
object ReceivedWording {
    /**
     * A Received push's: "Received 50 KAS on kaspa:qq…". A send's own leftover ([isOwnChange]) says what moved under
     * [leftoverTitle], never "Received"; a push with no amount says "Received Kaspa".
     */
    fun addressPush(
        amountKas: String?,
        unit: String,
        address: String?,
        isOwnChange: Boolean,
        leftoverTitle: String,
        received: (what: String) -> String,
        receivedOn: (amount: String, place: String) -> String,
    ): ReceivedNotice {
        val amount = amountKas?.trim()?.takeIf { it.isNotEmpty() }?.let { "$it $unit" }
        val place = address?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            isOwnChange -> if (amount != null) ReceivedNotice(leftoverTitle, amount) else ReceivedNotice(null, leftoverTitle)
            amount == null -> ReceivedNotice(null, received(KASPA))
            place == null -> ReceivedNotice(null, received(amount))
            else -> ReceivedNotice(null, receivedOn(amount, ReceivedPushWording.shortAddress(place)))
        }
    }

    /** A tip: "Received tip" over "0.2 KAS", or over "Posts" with no amount known. Never the tipper's name or picture. */
    fun tip(kas: String?, unit: String, title: String, posts: String): ReceivedNotice =
        ReceivedNotice(title, kas?.takeIf { it.isNotBlank() }?.let { "$it $unit" } ?: posts)

    /**
     * A chat payment: "Received 1.5 KAS" under who sent it, with their picture. [isNamed] false leaves both out: a push from a
     * push server of one's own only claims who sent it (audit 2026-12-26).
     */
    fun chatPayment(kas: String?, unit: String, name: String, person: String, isNamed: Boolean, received: (what: String) -> String): ReceivedNotice =
        ReceivedNotice(
            title = name.takeIf { isNamed && it.isNotBlank() },
            text = received(kas?.takeIf { it.isNotBlank() }?.let { "$it $unit" } ?: KASPA),
            person = person.takeIf { isNamed },
        )

    private const val KASPA = "Kaspa"
}

/**
 * Kaspa received while K is open goes to K's own banner ([ReceivedBanner]) instead of the system's notification (iOS f4e704f4,
 * owner 2026-12-25). Every notice's own rules (notifications off, a muted or open chat, already shown) have been asked by
 * then. Its sound and vibration stay, as the notification's channel has them.
 */
object ReceivedNotices {
    /** True when K showed it itself. [intent] is what the notification's tap would have opened; [channelId] its channel. */
    fun takesOver(context: Context, notice: ReceivedNotice, intent: Intent, channelId: String): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        // K's notifications off in Android's settings: nothing, as iOS shows nothing without its permission
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val channel = manager.getNotificationChannel(channelId)
        if (channel?.importance == NotificationManager.IMPORTANCE_NONE) return false
        val shown = ReceivedBanner.show(
            ReceivedNotice(
                title = notice.title?.let { NotificationHelper.withoutBidiControls(it) },
                text = NotificationHelper.withoutBidiControls(notice.text),
                person = notice.person,
            ),
            intent,
        )
        if (!shown) return false
        runCatching { ring(context, manager, channel) }
        return true
    }

    /** The ringtone playing: kept, or it's cleaned up mid-sound. */
    @Volatile private var ringtone: Ringtone? = null

    private fun ring(context: Context, manager: NotificationManager, channel: android.app.NotificationChannel?) {
        val alert = alert(
            sounds = channel?.sound != null,
            vibrates = channel?.shouldVibrate() == true,
            isLoud = (channel?.importance ?: 0) >= NotificationManager.IMPORTANCE_DEFAULT,
            ringerMode = context.getSystemService(AudioManager::class.java)?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL,
            interruptionFilter = manager.currentInterruptionFilter,
        )
        if (alert.sounds) {
            ringtone?.stop()
            ringtone = RingtoneManager.getRingtone(context, channel?.sound)?.apply {
                channel?.audioAttributes?.let { audioAttributes = it }
                play()
            }
        }
        if (alert.vibrates) {
            val pattern = channel?.vibrationPattern?.takeIf { it.isNotEmpty() } ?: longArrayOf(0, 250, 250, 250)
            context.getSystemService(Vibrator::class.java)?.vibrate(VibrationEffect.createWaveform(pattern, -1))
        }
    }

    internal data class Alert(val sounds: Boolean, val vibrates: Boolean)

    /** What a notification on such a channel would do now: nothing in Do Not Disturb or with the phone on silent, only its
     *  vibration with the phone on vibrate. */
    internal fun alert(sounds: Boolean, vibrates: Boolean, isLoud: Boolean, ringerMode: Int, interruptionFilter: Int): Alert {
        val isLetThrough = isLoud &&
            (interruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL || interruptionFilter == NotificationManager.INTERRUPTION_FILTER_UNKNOWN)
        return Alert(
            sounds = sounds && isLetThrough && ringerMode == AudioManager.RINGER_MODE_NORMAL,
            vibrates = vibrates && isLetThrough && ringerMode != AudioManager.RINGER_MODE_SILENT,
        )
    }
}
