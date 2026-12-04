package com.example.freizeit.data.geofence

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.freizeit.FreizeitApplication
import com.example.freizeit.data.repository.findPoiById
import com.example.freizeit.util.DwellConfirmation
import com.example.freizeit.util.GEOFENCE_RADIUS_METERS
import com.example.freizeit.util.GeofenceEventLog
import com.example.freizeit.util.LocationHelper
import com.example.freizeit.util.LongStayRecheckOutcome
import com.example.freizeit.util.confirmDwell
import com.example.freizeit.util.isCoolingDown
import com.example.freizeit.util.longStayRecheck
import com.example.freizeit.util.longStayRecheckDelayMillis
import com.example.freizeit.util.notifiedTodayPlaceIds
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * The one second chance an unconfirmed DWELL gets once the stay turns out long (#87): scheduled
 * when the confirm check fails, it prompts if the device is still dwelling there, the place is
 * still eligible, and a fresh fix lies inside the geofence radius. It never schedules itself again,
 * and an EXIT in between makes it a no-op through the dwelling check, so nothing cancels it.
 */
class LongStayRecheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as FreizeitApplication
        val placeId = inputData.getString(KEY_PLACE_ID) ?: return Result.success()
        val arrivedAt = inputData.getLong(KEY_ARRIVED_AT, 0L).takeIf { it > 0L } ?: return Result.success()
        val db = app.container.database
        val geofenceState = app.container.geofenceStateRepository
        val poi = findPoiById(db.poiDao(), db.customPoiDao(), db.poiOverrideDao(), placeId)
        if (poi == null) {
            GeofenceEventLog.append(app, "recheck poi=$placeId gone -> skipped")
            return Result.success()
        }
        val now = System.currentTimeMillis()
        val stillDwelling = placeId in geofenceState.getDwellingPlaceIds()
        val notifiedToday = placeId in notifiedTodayPlaceIds(lastNotifiedAt = geofenceState.getLastNotifiedAt(), nowMillis = now)
        val coolingDown = isCoolingDown(db.visitDao().lastVisitedAt(placeId), now)
        // Only spend a GPS fix when the answer can still be yes.
        val confirmation = if (stillDwelling && !notifiedToday && !coolingDown) {
            confirmDwell(LocationHelper.freshLocation(app), poi.lat, poi.lon, radiusMeters = GEOFENCE_RADIUS_METERS)
        } else {
            DwellConfirmation.NoFix
        }
        val outcome = longStayRecheck(stillDwelling, notifiedToday, coolingDown, confirmation)
        GeofenceEventLog.append(
            app,
            "recheck poi=$placeId dwelling=$stillDwelling notifiedToday=$notifiedToday coolingDown=$coolingDown " +
                "${describeConfirmation(confirmation)} -> $outcome"
        )
        if (outcome == LongStayRecheckOutcome.PROMPT) postPromptAndRecord(app, poi, arrivedAt)
        return Result.success()
    }

    companion object {
        private const val KEY_PLACE_ID = "place_id"
        private const val KEY_ARRIVED_AT = "arrived_at"

        private fun uniqueWorkName(placeId: String) = "geofence_long_stay_recheck_$placeId"

        /** One pending re-check per place; [ExistingWorkPolicy.REPLACE] times it from the latest DWELL. */
        fun schedule(context: Context, placeId: String, arrivedAt: Long) {
            val delayMillis = longStayRecheckDelayMillis(arrivedAt, System.currentTimeMillis())
            val request = OneTimeWorkRequestBuilder<LongStayRecheckWorker>()
                .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
                .setInputData(workDataOf(KEY_PLACE_ID to placeId, KEY_ARRIVED_AT to arrivedAt))
                .build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork(uniqueWorkName(placeId), ExistingWorkPolicy.REPLACE, request)
            GeofenceEventLog.append(
                context,
                "recheck scheduled poi=$placeId at=${Instant.ofEpochMilli(System.currentTimeMillis() + delayMillis)}"
            )
        }

        private fun describeConfirmation(confirmation: DwellConfirmation): String = when (confirmation) {
            DwellConfirmation.NoFix -> "distance=none"
            is DwellConfirmation.Coarse ->
                "distance=none accuracy=${confirmation.accuracyMeters?.let { "${it.toInt()}m" } ?: "unknown"} coarse"
            is DwellConfirmation.Measured ->
                "distance=${confirmation.distanceMeters.toInt()}m confirmed=${confirmation.confirmed}"
        }
    }
}
