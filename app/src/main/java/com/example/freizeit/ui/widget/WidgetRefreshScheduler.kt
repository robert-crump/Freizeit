package com.example.freizeit.ui.widget

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import com.example.freizeit.util.millisUntilNextWidgetRefresh
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * Schedules [WidgetRefreshWorker] via WorkManager (issue #55) — the app's first periodic
 * background job, so there's no existing scheduling infrastructure to extend. WorkManager
 * persists enqueued work to its own store and (per the boot receiver its own library manifest
 * merges in, gated on `RECEIVE_BOOT_COMPLETED`) re-arms it after a reboot with no extra code
 * here.
 *
 * Debug and release builds use the same real schedule (issue #84; a 30 s debug loop used to
 * unfreeze the process nonstop on the daily-use debug build). To run a refresh by hand while
 * developing, force the pending job:
 * ```
 * adb shell dumpsys jobscheduler com.example.freizeit   # find the SystemJobService job id
 * adb shell cmd jobscheduler run -f com.example.freizeit <jobId>
 * ```
 * The forced run reschedules the next real occurrence as usual. A debug install still holding a
 * job from the old 30 s loop fires it once more, then moves to the real schedule.
 */
object WidgetRefreshScheduler {
    private const val UNIQUE_WORK_NAME = "widget_refresh_schedule"

    /**
     * Call once at app start. [ExistingWorkPolicy.KEEP] so this only ever arms the very first
     * occurrence (fresh install, or upgrading from a build that predates this schedule) — a
     * pending or already-rescheduled occurrence from [WidgetRefreshWorker] itself is left alone,
     * so relaunching the app doesn't keep pushing the schedule back.
     */
    fun scheduleIfNeeded(context: Context) = enqueue(context, ExistingWorkPolicy.KEEP)

    /** Called by [WidgetRefreshWorker] right after it fires, to arm the next occurrence. */
    fun scheduleNext(context: Context) = enqueue(context, ExistingWorkPolicy.REPLACE)

    private fun enqueue(context: Context, policy: ExistingWorkPolicy) {
        val delayMillis = millisUntilNextWidgetRefresh(ZonedDateTime.now())
        val request = OneTimeWorkRequestBuilder<WidgetRefreshWorker>()
            .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_WORK_NAME, policy, request)
    }
}
