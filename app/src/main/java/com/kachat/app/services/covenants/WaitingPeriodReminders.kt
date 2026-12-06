package com.kachat.app.services.covenants

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.kachat.app.R
import com.kachat.app.repository.AppSettingsRepository
import com.kachat.app.services.NotificationHelper
import com.kachat.app.util.SecureStores
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/**
 * One job for each send on hold, for when its wait is over (iOS bbb15042: the local notification `waiting-period-<txId>`
 * and `BackgroundTaskManager`'s wake-up, which Android does in one, with no exact-alarm permission). Log Out and a switch
 * keep it: the send still leaves only once K asks the network to let it (iOS audit 2026-12-04 M2).
 */
internal class WaitingPeriodReminders(private val context: Context) {
    /** A second call for the same send replaces the first. */
    fun schedule(owner: String, hold: WaitingPeriodHold, title: String, accountName: String?, now: Long) {
        try {
            val request = OneTimeWorkRequestBuilder<WaitingPeriodWorker>()
                .setInitialDelay(delayMs(hold, now), TimeUnit.MILLISECONDS)
                .setBackoffCriteria(BackoffPolicy.LINEAR, 1, TimeUnit.MINUTES)
                .setInputData(
                    workDataOf(
                        KEY_OWNER to owner, KEY_TX_ID to hold.txId, KEY_TITLE to title, KEY_ACCOUNT_NAME to accountName,
                        // one whose reminder is behind it only wakes K
                        KEY_REMINDS to remindsStill(hold, now),
                    ),
                )
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(id(hold.txId), ExistingWorkPolicy.REPLACE, request)
        } catch (e: Exception) {
            Log.w(TAG, "A send's reminder wasn't set", e)
        }
    }

    fun cancel(txId: String) {
        try {
            WorkManager.getInstance(context).cancelUniqueWork(id(txId))
        } catch (e: Exception) {
            Log.w(TAG, "A send's reminder wasn't removed", e)
        }
    }

    companion object {
        private const val TAG = "WaitingPeriods"
        const val KEY_OWNER = "owner"
        const val KEY_TX_ID = "tx_id"
        const val KEY_TITLE = "title"
        const val KEY_ACCOUNT_NAME = "account_name"
        const val KEY_REMINDS = "reminds"

        /** iOS `reminderId`. */
        fun id(txId: String) = "waiting-period-$txId"

        /** Seventy-five seconds past the clock's end of it, as the network's own count may run a little behind; never less
         *  than a minute from now. */
        fun delayMs(hold: WaitingPeriodHold, now: Long): Long = maxOf(60_000L, hold.leavesAt + 75_000L - now)

        fun remindsStill(hold: WaitingPeriodHold, now: Long): Boolean = hold.leavesAt + 60_000L > now
    }
}

/**
 * A send's wait is over: K asks the network to let it through, and when that didn't do (no connection, another account
 * signed in, the network's count a little behind) says to open K, then tries again by itself for a few hours.
 */
@HiltWorker
class WaitingPeriodWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    // lazy: it needs the wallet store, so it's built only once the stores are known to open
    private val manager: dagger.Lazy<WaitingPeriodManager>,
    private val notificationHelper: dagger.Lazy<NotificationHelper>,
    private val settings: dagger.Lazy<AppSettingsRepository>,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        if (!SecureStores.accountStoresOpen(applicationContext)) return Result.success()
        val owner = inputData.getString(WaitingPeriodReminders.KEY_OWNER) ?: return Result.success()
        val txId = inputData.getString(WaitingPeriodReminders.KEY_TX_ID) ?: return Result.success()
        val hold = try {
            // a job has ten minutes
            withTimeoutOrNull(8 * 60_000L) { manager.get().wakeUp(owner, txId, hasNetwork()) } ?: manager.get().saved(owner, txId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "A send's wake-up failed", e)
            manager.get().saved(owner, txId)
        }
        // let through, cancelled, or gone with its account
        if (hold == null || hold.outcome != null) return Result.success()
        if (runAttemptCount == 0 && !hold.isUnsure && inputData.getBoolean(WaitingPeriodReminders.KEY_REMINDS, true) && settings.get().notificationsEnabled.first()) {
            val amount = WaitingPeriodManager.amount(hold.sompi)
            val who = inputData.getString(WaitingPeriodReminders.KEY_TITLE) ?: WaitingPeriodManager.title(hold, emptyMap())
            notificationHelper.get().showMoneyRules(
                id = WaitingPeriodReminders.id(txId),
                title = covenantText(R.string.covcorebb_your_send_can_leave, "Your send can leave now"),
                text = covenantText(R.string.covcorebb_open_k_for_a_moment, "Open K for a moment and $amount goes to $who.", amount, who),
                // it may come while another account is signed in
                accountName = inputData.getString(WaitingPeriodReminders.KEY_ACCOUNT_NAME),
            )
        }
        return if (manager.get().isSignedIn(owner) && runAttemptCount < LAST_ATTEMPT) Result.retry() else Result.success()
    }

    private fun hasNetwork(): Boolean = try {
        val connectivity = applicationContext.getSystemService(ConnectivityManager::class.java)
        connectivity?.getNetworkCapabilities(connectivity.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    } catch (_: Exception) {
        false
    }

    private companion object {
        const val TAG = "WaitingPeriods"

        /** One, two, three... minutes apart: about four hours in all. */
        const val LAST_ATTEMPT = 20
    }
}
