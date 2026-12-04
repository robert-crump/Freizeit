package com.example.freizeit.util

import java.time.Instant
import java.time.ZoneId

/**
 * Radius of each auto check-in geofence; the fresh-fix check behind it uses the tighter
 * [CHECKIN_CONFIRM_RADIUS_METERS] (#82). Deliberately
 * its own constant, not the check-in tab's "Favorites nearby" radius: that one grew to 500 m in
 * #78, which silently grew the geofences too and put home inside a nearby favorite's circle, so
 * coming home prompted a check-in there.
 */
const val GEOFENCE_RADIUS_METERS = 200.0

/** A favorite currently inside its geofence, snapshotted just enough to rank by distance. */
data class GeofenceCandidate(val placeId: String, val lat: Double, val lon: Double)

/**
 * True once [lastVisitedAtMillis] (any [com.example.freizeit.data.entity.Visit] source) falls on
 * the same calendar day as [nowMillis] — the shared, per-favorite cooldown from issue #28.
 */
fun isCoolingDown(lastVisitedAtMillis: Long?, nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Boolean {
    if (lastVisitedAtMillis == null) return false
    val lastDate = Instant.ofEpochMilli(lastVisitedAtMillis).atZone(zone).toLocalDate()
    val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
    return lastDate == today
}

/**
 * Of the favorites currently inside their geofence, the nearest one that isn't cooling down —
 * the one favorite a single geofence event may prompt for (issue #28). Null when every
 * candidate is absent, on cooldown or already notified today.
 */
fun closestEligibleFavorite(
    candidates: List<GeofenceCandidate>,
    coolingDownPlaceIds: Set<String>,
    triggerLat: Double,
    triggerLon: Double
): GeofenceCandidate? =
    candidates
        .filterNot { it.placeId in coolingDownPlaceIds }
        .minByOrNull { GeoDistance.metersBetween(triggerLat, triggerLon, it.lat, it.lon) }

/**
 * How close a fresh fix must put the device to a favorite before its DWELL may prompt (#82).
 * Tighter than [GEOFENCE_RADIUS_METERS] on purpose: the fence stays wide so Play Services' coarse
 * detection doesn't miss real visits, and this check weeds out spots that merely sit inside the
 * circle — e.g. a place passed every morning ~150 m from a favorite, with an 18 m accurate fix.
 */
const val CHECKIN_CONFIRM_RADIUS_METERS = 100.0

/**
 * How long the device has to stay continuously inside a geofence before Play Services reports
 * DWELL — the "staying" side of passing-by-vs-staying. The same in debug builds: the debug build
 * is used day to day, and a short debug delay prompted on every walk-by. Its start is the arrival
 * a prompt shows and its Check in logs (#82).
 */
const val GEOFENCE_LOITERING_DELAY_MILLIS = 15 * 60 * 1000L

/**
 * True when a fresh fix ([currentLat]/[currentLon], taken on DWELL receipt) is within
 * [radiusMeters] of the favorite — the gate every prompt has to pass (#82). It also catches DWELL
 * broadcasts Play Services delivered late under Doze batching, once the device has moved on
 * (#42). No accuracy padding: a poor fix makes it stricter, never more lenient. A ±100 m fix 26 m
 * from the place still passes, while padding would have let a ±56 m fix 161 m away through.
 */
fun isWithinConfirmRadius(
    currentLat: Double,
    currentLon: Double,
    poiLat: Double,
    poiLon: Double,
    radiusMeters: Double = CHECKIN_CONFIRM_RADIUS_METERS
): Boolean = GeoDistance.metersBetween(currentLat, currentLon, poiLat, poiLon) <= radiusMeters

/**
 * The worst accuracy a fresh fix may report and still count for the DWELL confirm check (#88).
 * A ±300 m fix 82 m from a pin passed the 100 m check on a walk-by, yet says almost nothing about
 * where the device is. 150 m keeps the ±100 m fixes behind real prompts.
 */
const val CHECKIN_MAX_FIX_ACCURACY_METERS = 150.0

/** True when [accuracyMeters] is known and no worse than [CHECKIN_MAX_FIX_ACCURACY_METERS] (#88). */
fun isPreciseEnoughForConfirm(accuracyMeters: Float?): Boolean =
    accuracyMeters != null && accuracyMeters.toDouble() <= CHECKIN_MAX_FIX_ACCURACY_METERS

/** What the fresh fix taken on DWELL receipt says about a favorite (#82, #88). */
sealed interface DwellConfirmation {
    /** No fresh fix could be obtained. */
    data object NoFix : DwellConfirmation
    /** The fix was too coarse (or of unknown accuracy) to say anything; treated like no fix. */
    data class Coarse(val accuracyMeters: Float?) : DwellConfirmation
    /** A usable fix [distanceMeters] from the pin; [confirmed] when within the confirm radius. */
    data class Measured(val distanceMeters: Double, val confirmed: Boolean) : DwellConfirmation
}

/**
 * Checks [fix] against the favorite at [poiLat]/[poiLon]: only a [DwellConfirmation.Measured] with
 * `confirmed = true` may prompt. Nothing here records anything, so a suppressed DWELL leaves the
 * place free to prompt on a later DWELL the same day.
 */
fun confirmDwell(
    fix: LatLon?,
    poiLat: Double,
    poiLon: Double,
    radiusMeters: Double = CHECKIN_CONFIRM_RADIUS_METERS
): DwellConfirmation = when {
    fix == null -> DwellConfirmation.NoFix
    !isPreciseEnoughForConfirm(fix.accuracyMeters) -> DwellConfirmation.Coarse(fix.accuracyMeters)
    else -> DwellConfirmation.Measured(
        distanceMeters = GeoDistance.metersBetween(fix.lat, fix.lon, poiLat, poiLon),
        confirmed = isWithinConfirmRadius(fix.lat, fix.lon, poiLat, poiLon, radiusMeters)
    )
}

/** True when [confirmation] lets the DWELL prompt right away; anything else schedules a re-check (#87). */
val DwellConfirmation.isConfirmed: Boolean
    get() = this is DwellConfirmation.Measured && confirmed

/**
 * How long after arrival an unconfirmed DWELL gets its one second chance (#87). False positives
 * (a spot ~150 m off a pin) were 10–25 min stays; the misses were 60–100 min stays. Tune with the
 * ENTER (#85) and health (#86) log lines.
 */
const val LONG_STAY_RECHECK_MINUTES = 45L

/** Delay until the re-check for a stay that began at [arrivedAtMillis] is due; never negative (#87). */
fun longStayRecheckDelayMillis(arrivedAtMillis: Long, nowMillis: Long): Long =
    (arrivedAtMillis + LONG_STAY_RECHECK_MINUTES * 60_000L - nowMillis).coerceAtLeast(0L)

/** What the long-stay re-check decided (#87); only [PROMPT] posts a notification. */
enum class LongStayRecheckOutcome { PROMPT, NOT_DWELLING, ALREADY_NOTIFIED_OR_VISITED, NOT_CONFIRMED }

/**
 * The long-stay re-check (#87): prompt only when the place is still in the dwelling set (no EXIT
 * since), hasn't been notified or checked in today, and [confirmation] — a fresh fix checked
 * against [GEOFENCE_RADIUS_METERS], not the tighter confirm radius — is a confirmed measurement.
 */
fun longStayRecheck(
    stillDwelling: Boolean,
    notifiedToday: Boolean,
    coolingDown: Boolean,
    confirmation: DwellConfirmation
): LongStayRecheckOutcome = when {
    !stillDwelling -> LongStayRecheckOutcome.NOT_DWELLING
    notifiedToday || coolingDown -> LongStayRecheckOutcome.ALREADY_NOTIFIED_OR_VISITED
    !confirmation.isConfirmed -> LongStayRecheckOutcome.NOT_CONFIRMED
    else -> LongStayRecheckOutcome.PROMPT
}

/**
 * When the device entered the geofence (#82): the start of the loitering clock that ended with a
 * DWELL decided at [dwellFixTimeMillis] (the triggering location's time, not the possibly late
 * broadcast's). Falls back to [nowMillis] when the fix carries no time.
 */
fun arrivalTime(dwellFixTimeMillis: Long, nowMillis: Long): Long =
    (dwellFixTimeMillis.takeIf { it > 0L } ?: nowMillis) - GEOFENCE_LOITERING_DELAY_MILLIS

/**
 * Favorites whose check-in notification was already posted today (issue #80) and so stay quiet
 * until the next calendar day — whether it's still up, was answered, swiped away or ignored.
 * No exemption for prompts still on screen (#81): those are never re-posted either, so the
 * posting time their Check in action carries never resets. [lastNotifiedAt] maps place id to
 * when its notification was last posted.
 */
fun notifiedTodayPlaceIds(
    lastNotifiedAt: Map<String, Long>,
    nowMillis: Long,
    zone: ZoneId = ZoneId.systemDefault()
): Set<String> =
    lastNotifiedAt.filterValues { isCoolingDown(it, nowMillis, zone) }.keys

/**
 * How long a prompt posted at [nowMillis] stays up at most (#81): until the next local midnight,
 * since "notified today" is the unit it belongs to.
 */
fun millisUntilMidnight(nowMillis: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
    val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
    val midnight = now.toLocalDate().plusDays(1).atStartOfDay(zone)
    return midnight.toInstant().toEpochMilli() - nowMillis
}

/**
 * Which of the on-screen check-in prompts ([promptedPlaceIds]) to cancel after a geofence sync
 * (#81): those whose place is no longer a notification target — un-favorited, removed from
 * want-to-go or deleted. While every switch is off ([enabled] false: paused/turned off), the
 * target list is empty without anything having changed about the places, so nothing goes.
 */
fun promptsToCancel(promptedPlaceIds: Set<String>, targetPlaceIds: Set<String>, enabled: Boolean): Set<String> =
    if (!enabled) emptySet() else promptedPlaceIds - targetPlaceIds

/**
 * [lastNotifiedAt] with [placeId] stamped at [nowMillis] and every entry from an earlier day
 * dropped — only today's entries can ever suppress anything, so the map never outgrows a day.
 */
fun recordNotified(
    lastNotifiedAt: Map<String, Long>,
    placeId: String,
    nowMillis: Long,
    zone: ZoneId = ZoneId.systemDefault()
): Map<String, Long> =
    lastNotifiedAt.filterValues { isCoolingDown(it, nowMillis, zone) } + (placeId to nowMillis)
