package com.kachat.app.services.covenants

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.CoroutineWorker
import androidx.work.workDataOf
import com.kachat.app.services.NotificationHelper
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * Inheritance Vaults' reminders (iOS `InheritanceManager.remind`, local notifications in thread `inheritance`): a month,
 * a week and a day before a vault ends, the day it does, and the moment one left to someone here may be claimed. One
 * WorkManager job each, tagged with the account's prefix, so they stay through Log Out and a switch, as the iPhone's do.
 */
internal object InheritanceReminders {
    private const val TAG = "Inheritance"
    private const val KEY_ID = "id"
    private const val KEY_TITLE = "title"
    private const val KEY_BODY = "body"
    private const val KEY_ACCOUNT_NAME = "account_name"
    private const val ID_TAG = "inheritance-id:"

    class Reminder(val id: String, val at: Long, val title: String, val body: String, val accountName: String?)

    /**
     * Every reminder under [prefix] becomes [reminders]: the others go, except those whose id starts with one of [kept]
     * (a vault not read yet keeps what it had).
     */
    suspend fun replace(context: Context, prefix: String, kept: List<String>, reminders: List<Reminder>) = withContext(Dispatchers.IO) {
        try {
            val work = WorkManager.getInstance(context)
            val wanted = reminders.map { it.id }.toSet()
            for (info in work.getWorkInfosByTag(prefix).get()) {
                val id = info.tags.firstOrNull { it.startsWith(ID_TAG) }?.removePrefix(ID_TAG) ?: continue
                if (id in wanted || kept.any { id.startsWith(it) }) continue
                work.cancelUniqueWork(id)
            }
            val now = System.currentTimeMillis()
            for (reminder in reminders) {
                val request = OneTimeWorkRequestBuilder<InheritanceReminderWorker>()
                    .setInitialDelay(maxOf(60_000L, reminder.at - now), TimeUnit.MILLISECONDS)
                    .addTag(prefix)
                    .addTag(ID_TAG + reminder.id)
                    .setInputData(workDataOf(KEY_ID to reminder.id, KEY_TITLE to reminder.title, KEY_BODY to reminder.body, KEY_ACCOUNT_NAME to reminder.accountName))
                    .build()
                work.enqueueUniqueWork(reminder.id, ExistingWorkPolicy.REPLACE, request)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Reminders weren't set", e)
        }
    }

    fun cancel(context: Context, id: String) {
        try {
            WorkManager.getInstance(context).cancelUniqueWork(id)
        } catch (e: Exception) {
            Log.w(TAG, "A reminder wasn't removed", e)
        }
    }

    internal fun data(worker: CoroutineWorker): Reminder? {
        val input = worker.inputData
        val id = input.getString(KEY_ID) ?: return null
        return Reminder(id, 0L, input.getString(KEY_TITLE).orEmpty(), input.getString(KEY_BODY).orEmpty(), input.getString(KEY_ACCOUNT_NAME))
    }
}

/** Its moment has come: the reminder is shown, as the iPhone's local notification is. */
@HiltWorker
class InheritanceReminderWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val notificationHelper: dagger.Lazy<NotificationHelper>,
) : CoroutineWorker(appContext, workerParams) {
    override suspend fun doWork(): Result {
        val reminder = InheritanceReminders.data(this) ?: return Result.success()
        // opens Inheritance Vaults, as the iPhone's thread `inheritance` does (`InheritanceRoute.open()`)
        notificationHelper.get().showMoneyRules(reminder.id, reminder.title, reminder.body, reminder.accountName, opensInheritance = true)
        return Result.success()
    }
}
