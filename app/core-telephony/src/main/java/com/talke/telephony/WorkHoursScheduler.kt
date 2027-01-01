package com.talke.telephony

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.util.Calendar
import java.util.concurrent.TimeUnit

/**
 * "send calls to voicemail outside my working hours", without a server.
 *
 * a periodic worker wakes up every 30 minutes, works out whether the local clock
 * is inside the window, and only sends the ussd when the state actually needs to
 * change. workmanager is not exact, so this is a nudge rather than a scheduler:
 * a call in the first few minutes of the window may still ring.
 */
object WorkHoursScheduler {

    private const val UNIQUE_NAME = "talke-work-hours"
    const val KEY_SUB_ID = "subId"
    const val KEY_START_HOUR = "startHour"
    const val KEY_END_HOUR = "endHour"
    const val KEY_VOICEMAIL = "voicemail"
    const val KEY_CURRENTLY_FORWARDED = "currentlyForwarded"

    fun schedule(context: Context, subId: Int, startHour: Int, endHour: Int, voicemailNumber: String) {
        val request = PeriodicWorkRequestBuilder<WorkHoursWorker>(30, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInputData(
                workDataOf(
                    KEY_SUB_ID to subId,
                    KEY_START_HOUR to startHour,
                    KEY_END_HOUR to endHour,
                    KEY_VOICEMAIL to voicemailNumber,
                    KEY_CURRENTLY_FORWARDED to false,
                ),
            )
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            UNIQUE_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_NAME)
    }

    fun isScheduled(context: Context): Boolean =
        WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork(UNIQUE_NAME)
            .get()
            .any { !it.state.isFinished }

    /** is the clock inside the working window? handles a window that wraps midnight. */
    fun insideWorkHours(hour: Int, startHour: Int, endHour: Int): Boolean {
        if (startHour == endHour) return false
        return if (startHour < endHour) {
            hour in startHour until endHour
        } else {
            hour >= startHour || hour < endHour
        }
    }

    fun currentHour(): Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
}

class WorkHoursWorker(appContext: Context, params: WorkerParameters) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val subId = inputData.getInt(WorkHoursScheduler.KEY_SUB_ID, -1)
        val startHour = inputData.getInt(WorkHoursScheduler.KEY_START_HOUR, 9)
        val endHour = inputData.getInt(WorkHoursScheduler.KEY_END_HOUR, 18)
        val voicemail = inputData.getString(WorkHoursScheduler.KEY_VOICEMAIL).orEmpty()
        val alreadyForwarded = inputData.getBoolean(WorkHoursScheduler.KEY_CURRENTLY_FORWARDED, false)

        if (subId < 0 || voicemail.isBlank()) return Result.success()

        val shouldForward = !WorkHoursScheduler.insideWorkHours(WorkHoursScheduler.currentHour(), startHour, endHour)
        if (shouldForward == alreadyForwarded) return Result.success()

        val controller = CallForwardingController(applicationContext)
        val result = if (shouldForward) {
            controller.enable(subId, ForwardService.UNCONDITIONAL, voicemail)
        } else {
            controller.disable(subId, ForwardService.UNCONDITIONAL)
        }

        return when (result) {
            is UssdResult.Responded -> Result.success()
            is UssdResult.Failed -> Result.retry()
        }
    }
}
