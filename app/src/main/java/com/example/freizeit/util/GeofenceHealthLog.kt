package com.example.freizeit.util

import android.app.usage.UsageStatsManager
import android.os.Build
import com.example.freizeit.FreizeitApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import java.time.Duration
import java.time.Instant

/**
 * A once-a-day health line in [GeofenceEventLog] (#86), appended by the widget's daily refresh so
 * it costs no extra wake-up. A near-empty stretch of the log is otherwise ambiguous: healthy and
 * nothing happened, or geofences gone, a permission revoked, location off, a restrictive standby
 * bucket. Gathering never throws: a failure is logged instead and must not fail the refresh.
 */
object GeofenceHealthLog {

    suspend fun append(app: FreizeitApplication) {
        val line = try {
            val container = app.container
            val geofenceState = container.geofenceStateRepository
            healthLine(
                enabled = container.settingsRepository.notificationTargets.first().any,
                registeredCount = geofenceState.getRegisteredFavoriteIds().size,
                missing = AutoCheckInPermissions.missing(app),
                standbyBucket = standbyBucket(app),
                lastTransition = geofenceState.getLastTransitionAt()?.let(Instant::ofEpochMilli),
                now = Instant.now()
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            "health failed: ${e.javaClass.simpleName}: ${e.message}"
        }
        GeofenceEventLog.append(app, line)
    }

    private fun standbyBucket(app: FreizeitApplication): Int? =
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) null
        else app.getSystemService(UsageStatsManager::class.java)?.appStandbyBucket
}

/**
 * `health enabled=true registered=17 missing=[] bucket=5 lastTransition=2026-12-04T16:41:26Z (2h13m ago)`.
 * [standbyBucket] is null below API 28 ("unknown"); [lastTransition] null means none received yet.
 */
fun healthLine(
    enabled: Boolean,
    registeredCount: Int,
    missing: List<CheckInPermission>,
    standbyBucket: Int?,
    lastTransition: Instant?,
    now: Instant
): String {
    val last = lastTransition?.let { "$it (${agoText(Duration.between(it, now))})" } ?: "never"
    return "health enabled=$enabled registered=$registeredCount missing=$missing " +
        "bucket=${standbyBucket ?: "unknown"} lastTransition=$last"
}

/** "13m ago", "2h13m ago", "50h0m ago"; a timestamp in the future (clock change) reads "0m ago". */
internal fun agoText(elapsed: Duration): String {
    val minutes = elapsed.toMinutes().coerceAtLeast(0)
    val hours = minutes / 60
    return if (hours == 0L) "${minutes}m ago" else "${hours}h${minutes % 60}m ago"
}
