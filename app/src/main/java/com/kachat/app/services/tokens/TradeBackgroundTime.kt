package com.kachat.app.services.tokens

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.kachat.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * While a kUSDT trade runs, K keeps running: Android's form of the background time iPhone holds for the whole
 * `execute` call (iOS 1c54aa68 `KusdtCore.wallet`, `MediaPartsBackgroundTask(name: "kusdt-execute")`, audit
 * 2026-12-10-5 M7). A trade can take up to four minutes, and leaving K (or the screen locking) mid-trade let Android
 * freeze it, ending it as "maybe sent".
 *
 * The hold is a short foreground service ([TradeBackgroundService], `shortService`: Android's own "finish a short,
 * critical task" time, the counterpart of iOS's background task). As on iPhone it ends once, by the call or by the
 * system's expiry (about three minutes on Android 14 and later), whichever comes first. Android shows its required
 * notice ("Sending…" and the trade) while it's held.
 */
object TradeBackgroundTime {
    private const val TAG = "TradeBackgroundTime"
    private val lock = Any()
    /** Trades now holding background time. Guarded by [lock]. */
    private var holds = 0
    /** The system's expiry ended this run of holds: no new service until they're all over (iOS: ended once). */
    private var expired = false
    /** The running service, once started. Main thread. */
    internal var service: TradeBackgroundService? = null
    /** What the notice says is being traded ("10 kUSDT → 52.3 KAS"), set by Swap as its trade starts; cleared once
     *  no trade holds background time. */
    @Volatile var summary: String = ""

    private val _held = MutableStateFlow(false)
    /** Whether a trade holds background time now. */
    val held: StateFlow<Boolean> = _held.asStateFlow()

    /** One trade's hold: [end] gives it back, once. */
    class Hold internal constructor() {
        private val ended = AtomicBoolean(false)
        fun end() {
            if (ended.compareAndSet(false, true)) release()
        }
    }

    /** Holds background time for a trade until [Hold.end]. Never throws: without the service the trade still runs,
     *  only as long as Android lets K. */
    fun begin(context: Context): Hold {
        val app = context.applicationContext
        if (acquire()) {
            try {
                ContextCompat.startForegroundService(app, Intent(app, TradeBackgroundService::class.java))
            } catch (e: Exception) {
                // Android refused it (K was already in the background): the trade runs on as long as it can
                Log.w(TAG, "Couldn't hold background time for the trade: ${e.javaClass.simpleName}")
            }
        }
        return Hold()
    }

    /** One more trade holds background time. Whether the service starts for it: only the first of a run of holds, and
     *  not once the system's expiry ended that run. */
    internal fun acquire(): Boolean = synchronized(lock) {
        holds += 1
        _held.value = true
        holds == 1 && !expired
    }

    /** A trade gave its hold back. Whether it was the last one. */
    internal fun releaseOne(): Boolean = synchronized(lock) {
        holds = maxOf(0, holds - 1)
        if (holds == 0) {
            expired = false
            summary = ""
            _held.value = false
        }
        holds == 0
    }

    private fun release() {
        if (releaseOne()) mainHandler.post { service?.finishIfFree() }
    }

    /** Whether a trade still holds background time. */
    fun isHeld(): Boolean = synchronized(lock) { holds > 0 }

    /** The system's time for it ran out while held: ended, not started again for these trades. */
    internal fun noteExpired() {
        synchronized(lock) { if (holds > 0) expired = true }
    }

    internal val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    internal const val CHANNEL_ID = "kachat_trade"
    internal const val NOTIFICATION_ID = 0x7ade

    internal fun notification(context: Context): Notification {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager?.getNotificationChannel(CHANNEL_ID) == null) {
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.wallet_swap), NotificationManager.IMPORTANCE_LOW)
                    .apply { setShowBadge(false) },
            )
        }
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_kachat_logo)
            .setContentTitle(context.getString(R.string.swap_sending_title))
            .apply { summary.takeIf { it.isNotEmpty() }?.let { setContentText(it) } }
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .build()
    }
}

/** [TradeBackgroundTime]'s short foreground service: started with a trade's `execute`, gone once no trade holds it or
 *  the system's time for it runs out. */
class TradeBackgroundService : Service() {
    private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        try {
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0
            ServiceCompat.startForeground(this, TradeBackgroundTime.NOTIFICATION_ID, TradeBackgroundTime.notification(this), type)
        } catch (e: Exception) {
            Log.w("TradeBackgroundTime", "Couldn't start the trade's background time: ${e.javaClass.simpleName}")
            stopSelf(startId)
            return START_NOT_STICKY
        }
        TradeBackgroundTime.service = this
        // the trade ended before the service came up
        finishIfFree()
        return START_NOT_STICKY
    }

    /** No trade holds it any more: it goes. Main thread. */
    internal fun finishIfFree() {
        if (TradeBackgroundTime.isHeld()) return
        stop(lastStartId)
    }

    private fun stop(startId: Int?) {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        if (startId == null) stopSelf() else stopSelf(startId)
    }

    /** Android 14 and later: a short service's time ran out. It must stop now (iOS: the expiry handler ends it). */
    override fun onTimeout(startId: Int) {
        TradeBackgroundTime.noteExpired()
        stop(null)
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        TradeBackgroundTime.noteExpired()
        stop(null)
    }

    override fun onDestroy() {
        if (TradeBackgroundTime.service === this) TradeBackgroundTime.service = null
        super.onDestroy()
    }
}

/**
 * The screen stays on, app-wide, while a kUSDT trade executes, not only while Swap shows: iPhone turns its idle timer
 * off for as long as `kusdtExecuting` holds, wherever K is (iOS 1c54aa68 `SwapService.holdScreenAwake`, audit
 * 2026-12-10-5 M7: a lock could end the trade as "maybe sent"). K's one window follows [on] (MainActivity), and puts
 * back what it was after.
 */
object TradeScreenAwake {
    private val _on = MutableStateFlow(false)
    val on: StateFlow<Boolean> = _on.asStateFlow()

    fun hold(on: Boolean) {
        _on.value = on
    }
}
