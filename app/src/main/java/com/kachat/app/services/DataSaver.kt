package com.kachat.app.services

import android.content.Context
import android.net.ConnectivityManager
import android.os.SystemClock

/**
 * Android's Data Saver is holding K back on a metered network: the closest thing to iPhone's Low Data Mode
 * (`NetworkEpochMonitor.isConstrained`). Link previews then load on a tap (iOS 03fbc59c, audit 2026-12-26). K allowed
 * unrestricted data in the phone's settings, or an unmetered network, loads them by itself as ever.
 */
object DataSaver {
    /** Every link card asks as it comes on screen: the system is asked again only this often. */
    private const val ASK_AGAIN_MS = 5_000L

    @Volatile private var last: Pair<Long, Boolean>? = null

    fun isOn(context: Context): Boolean {
        val now = SystemClock.elapsedRealtime()
        last?.let { (at, on) -> if (now - at < ASK_AGAIN_MS) return on }
        val manager = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val on = runCatching { holdsBack(manager.isActiveNetworkMetered, manager.restrictBackgroundStatus) }.getOrDefault(false)
        last = now to on
        return on
    }

    /** Pure, for tests. */
    internal fun holdsBack(metered: Boolean, restrictBackgroundStatus: Int): Boolean =
        metered && restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
}
