package com.example.freizeit.util

import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GeofenceNotificationSelectionTest {

    private val zone = ZoneId.of("Europe/Berlin")

    private fun millisAt(iso: String): Long =
        ZonedDateTime.parse(iso).withZoneSameInstant(zone).toInstant().toEpochMilli()

    @Test
    fun `never visited is not cooling down`() {
        assertEquals(false, isCoolingDown(null, millisAt("2026-07-25T12:00:00+02:00"), zone))
    }

    @Test
    fun `visit earlier the same calendar day is cooling down`() {
        val lastVisit = millisAt("2026-07-25T08:00:00+02:00")
        val now = millisAt("2026-07-25T23:00:00+02:00")
        assertEquals(true, isCoolingDown(lastVisit, now, zone))
    }

    @Test
    fun `visit on the previous calendar day is not cooling down`() {
        val lastVisit = millisAt("2026-07-24T23:59:00+02:00")
        val now = millisAt("2026-07-25T00:01:00+02:00")
        assertEquals(false, isCoolingDown(lastVisit, now, zone))
    }

    @Test
    fun `closest eligible favorite picks the nearest non-cooling-down candidate`() {
        val near = GeofenceCandidate("near", lat = 50.9005, lon = 6.9)
        val far = GeofenceCandidate("far", lat = 50.95, lon = 6.9)

        val result = closestEligibleFavorite(
            candidates = listOf(far, near),
            coolingDownPlaceIds = emptySet(),
            triggerLat = 50.9,
            triggerLon = 6.9
        )

        assertEquals("near", result?.placeId)
    }

    @Test
    fun `a cooling-down closest candidate is skipped in favor of the next nearest`() {
        val near = GeofenceCandidate("near", lat = 50.9005, lon = 6.9)
        val far = GeofenceCandidate("far", lat = 50.95, lon = 6.9)

        val result = closestEligibleFavorite(
            candidates = listOf(near, far),
            coolingDownPlaceIds = setOf("near"),
            triggerLat = 50.9,
            triggerLon = 6.9
        )

        assertEquals("far", result?.placeId)
    }

    @Test
    fun `every candidate cooling down yields no notification target`() {
        val near = GeofenceCandidate("near", lat = 50.9005, lon = 6.9)

        val result = closestEligibleFavorite(
            candidates = listOf(near),
            coolingDownPlaceIds = setOf("near"),
            triggerLat = 50.9,
            triggerLon = 6.9
        )

        assertNull(result)
    }

    @Test
    fun `no candidates yields no notification target`() {
        assertNull(closestEligibleFavorite(emptyList(), emptySet(), 50.9, 6.9))
    }

    // Fixes ~150 m / ~161 m / ~26 m due north of place_X (1e-5 deg of latitude is ~1.11 m),
    // mirroring the #82 phone log: two prompts from a spot near place_X, one real visit.

    @Test
    fun `a precise fix 150 m away is inside the geofence but not confirmed`() {
        assertEquals(false, isWithinConfirmRadius(50.901349, 6.9, poiLat = 50.9, poiLon = 6.9))
    }

    @Test
    fun `a poor fix 161 m away is not confirmed - accuracy no longer pads the radius`() {
        assertEquals(false, isWithinConfirmRadius(50.901448, 6.9, poiLat = 50.9, poiLon = 6.9))
    }

    @Test
    fun `a fix 26 m away is confirmed`() {
        assertEquals(true, isWithinConfirmRadius(50.900234, 6.9, poiLat = 50.9, poiLon = 6.9))
    }

    @Test
    fun `the confirm radius is well inside the geofence radius`() {
        assertEquals(true, CHECKIN_CONFIRM_RADIUS_METERS <= GEOFENCE_RADIUS_METERS / 2)
    }

    @Test
    fun `a fix 290 m from a favorite is not confirmed`() {
        // With the geofence riding on the 500 m "Favorites nearby" radius this passed and prompted.
        assertEquals(false, isWithinConfirmRadius(50.9026, 6.9, poiLat = 50.9, poiLon = 6.9))
    }

    @Test
    fun `fix accuracy of exactly 150 m is precise enough`() {
        assertEquals(true, isPreciseEnoughForConfirm(150.0f))
    }

    @Test
    fun `fix accuracy of 150_1 m is too coarse`() {
        assertEquals(false, isPreciseEnoughForConfirm(150.1f))
    }

    @Test
    fun `unknown fix accuracy is too coarse`() {
        assertEquals(false, isPreciseEnoughForConfirm(null))
    }

    @Test
    fun `a 300 m accurate fix 82 m from the pin is coarse, not confirmed`() {
        // The #88 walk-by: passed the 100 m check before accuracy was looked at.
        val fix = LatLon(50.900739, 6.9, accuracyMeters = 300f)
        assertEquals(DwellConfirmation.Coarse(300f), confirmDwell(fix, poiLat = 50.9, poiLon = 6.9))
    }

    @Test
    fun `a fix without accuracy is coarse`() {
        val fix = LatLon(50.900234, 6.9, accuracyMeters = null)
        assertEquals(DwellConfirmation.Coarse(null), confirmDwell(fix, poiLat = 50.9, poiLon = 6.9))
    }

    @Test
    fun `no fix is NoFix`() {
        assertEquals(DwellConfirmation.NoFix, confirmDwell(null, poiLat = 50.9, poiLon = 6.9))
    }

    @Test
    fun `a 100 m accurate fix 26 m away is confirmed`() {
        val result = confirmDwell(LatLon(50.900234, 6.9, accuracyMeters = 100f), poiLat = 50.9, poiLon = 6.9)
        assertEquals(true, (result as DwellConfirmation.Measured).confirmed)
    }

    @Test
    fun `a precise fix 150 m away is measured but not confirmed`() {
        val result = confirmDwell(LatLon(50.901349, 6.9, accuracyMeters = 18f), poiLat = 50.9, poiLon = 6.9)
        assertEquals(false, (result as DwellConfirmation.Measured).confirmed)
    }

    @Test
    fun `a coarse-fix suppression leaves a later good DWELL the same day free to prompt`() {
        // Prompt recording only follows a confirmed Measured result, so the coarse DWELL in the
        // morning records nothing and the afternoon DWELL isn't filtered as notified today.
        val morning = confirmDwell(LatLon(50.900739, 6.9, accuracyMeters = 300f), poiLat = 50.9, poiLon = 6.9)
        val lastNotifiedAt = if ((morning as? DwellConfirmation.Measured)?.confirmed == true) {
            recordNotified(emptyMap(), "place_A", millisAt("2026-12-03T09:00:00+01:00"), zone)
        } else {
            emptyMap()
        }
        val afternoonNow = millisAt("2026-12-03T15:00:00+01:00")
        assertEquals(emptySet<String>(), notifiedTodayPlaceIds(lastNotifiedAt = lastNotifiedAt, nowMillis = afternoonNow, zone = zone))
        val afternoon = confirmDwell(LatLon(50.900234, 6.9, accuracyMeters = 12f), poiLat = 50.9, poiLon = 6.9)
        assertEquals(true, (afternoon as DwellConfirmation.Measured).confirmed)
    }

    @Test
    fun `arrival is the dwell fix time minus the loitering delay`() {
        val dwell = millisAt("2026-11-10T08:28:00+01:00")
        assertEquals(millisAt("2026-11-10T08:13:00+01:00"), arrivalTime(dwellFixTimeMillis = dwell, nowMillis = dwell + 60_000L))
    }

    @Test
    fun `arrival falls back to now when the dwell fix has no time`() {
        val now = millisAt("2026-11-10T08:30:00+01:00")
        assertEquals(millisAt("2026-11-10T08:15:00+01:00"), arrivalTime(dwellFixTimeMillis = 0L, nowMillis = now))
    }

    @Test
    fun `a place notified earlier today is held back even though it was only dismissed`() {
        val result = notifiedTodayPlaceIds(
            lastNotifiedAt = mapOf("cafe" to millisAt("2026-07-25T16:10:00+02:00")),
            nowMillis = millisAt("2026-07-25T18:10:00+02:00"),
            zone = zone
        )
        assertEquals(setOf("cafe"), result)
    }

    @Test
    fun `a place notified yesterday may notify again`() {
        val result = notifiedTodayPlaceIds(
            lastNotifiedAt = mapOf("cafe" to millisAt("2026-07-24T23:59:00+02:00")),
            nowMillis = millisAt("2026-07-25T00:01:00+02:00"),
            zone = zone
        )
        assertEquals(emptySet<String>(), result)
    }

    @Test
    fun `a prompt still on screen counts as notified today, so it is never re-posted`() {
        val today = millisAt("2026-07-25T16:10:00+02:00")
        val result = notifiedTodayPlaceIds(
            lastNotifiedAt = mapOf("cafe" to today, "park" to today),
            nowMillis = millisAt("2026-07-25T16:30:00+02:00"),
            zone = zone
        )
        assertEquals(setOf("cafe", "park"), result)
    }

    @Test
    fun `a nearby favorite takes over once the closest one already notified today`() {
        val cafe = GeofenceCandidate("cafe", lat = 50.9005, lon = 6.9)
        val park = GeofenceCandidate("park", lat = 50.902, lon = 6.9)
        val notifiedToday = notifiedTodayPlaceIds(
            lastNotifiedAt = mapOf("cafe" to millisAt("2026-07-25T16:10:00+02:00")),
            nowMillis = millisAt("2026-07-25T18:10:00+02:00"),
            zone = zone
        )

        val result = closestEligibleFavorite(listOf(cafe, park), notifiedToday, triggerLat = 50.9, triggerLon = 6.9)

        assertEquals("park", result?.placeId)
    }

    @Test
    fun `recording a notification stamps the place and drops earlier days`() {
        val now = millisAt("2026-07-25T18:10:00+02:00")
        val earlierToday = millisAt("2026-07-25T09:00:00+02:00")
        val result = recordNotified(
            lastNotifiedAt = mapOf("old" to millisAt("2026-07-24T12:00:00+02:00"), "park" to earlierToday),
            placeId = "cafe",
            nowMillis = now,
            zone = zone
        )
        assertEquals(mapOf("park" to earlierToday, "cafe" to now), result)
    }

    @Test
    fun `a prompt posted in the evening expires at the next local midnight`() {
        val result = millisUntilMidnight(millisAt("2026-07-25T22:30:00+02:00"), zone)
        assertEquals(90 * 60 * 1000L, result)
    }

    @Test
    fun `midnight expiry follows the local day across a DST switch`() {
        // 2026-10-25 is 25 hours long in Berlin (clocks go back at 03:00).
        val result = millisUntilMidnight(millisAt("2026-10-25T00:00:00+02:00"), zone)
        assertEquals(25 * 60 * 60 * 1000L, result)
    }

    @Test
    fun `prompts for places that are no longer targets are cancelled`() {
        val result = promptsToCancel(setOf("cafe", "park"), targetPlaceIds = setOf("park", "lake"), enabled = true)
        assertEquals(setOf("cafe"), result)
    }

    @Test
    fun `un-favoriting the last favorite cancels its prompt`() {
        val result = promptsToCancel(setOf("cafe"), targetPlaceIds = emptySet(), enabled = true)
        assertEquals(setOf("cafe"), result)
    }

    @Test
    fun `pausing check-ins keeps every prompt already on screen`() {
        val result = promptsToCancel(setOf("cafe", "park"), targetPlaceIds = emptySet(), enabled = false)
        assertEquals(emptySet<String>(), result)
    }

    // --- #87: long-stay re-check ---

    private val recheckFix169m = LatLon(50.901520, 6.9, accuracyMeters = 19f)

    @Test
    fun `the re-check is due 45 min after arrival`() {
        val arrived = millisAt("2026-12-02T09:00:00+01:00")
        val dwellReceived = millisAt("2026-12-02T09:15:30+01:00")
        assertEquals(29 * 60_000L + 30_000L, longStayRecheckDelayMillis(arrived, dwellReceived))
    }

    @Test
    fun `a DWELL delivered after the re-check time re-checks immediately`() {
        val arrived = millisAt("2026-12-02T09:00:00+01:00")
        assertEquals(0L, longStayRecheckDelayMillis(arrived, millisAt("2026-12-02T10:00:00+01:00")))
    }

    @Test
    fun `only a confirmed measurement counts as confirmed`() {
        assertEquals(false, DwellConfirmation.NoFix.isConfirmed)
        assertEquals(false, DwellConfirmation.Coarse(300f).isConfirmed)
        assertEquals(false, DwellConfirmation.Measured(150.0, confirmed = false).isConfirmed)
        assertEquals(true, DwellConfirmation.Measured(20.0, confirmed = true).isConfirmed)
    }

    @Test
    fun `the 2026-12-02 miss - 169 m away with 19 m accuracy - prompts on the re-check`() {
        val dwell = confirmDwell(recheckFix169m, poiLat = 50.9, poiLon = 6.9)
        assertEquals(false, dwell.isConfirmed)
        val recheck = confirmDwell(recheckFix169m, poiLat = 50.9, poiLon = 6.9, radiusMeters = GEOFENCE_RADIUS_METERS)
        assertEquals(
            LongStayRecheckOutcome.PROMPT,
            longStayRecheck(stillDwelling = true, notifiedToday = false, coolingDown = false, confirmation = recheck)
        )
    }

    @Test
    fun `a re-check after an EXIT does nothing`() {
        val recheck = confirmDwell(recheckFix169m, poiLat = 50.9, poiLon = 6.9, radiusMeters = GEOFENCE_RADIUS_METERS)
        assertEquals(
            LongStayRecheckOutcome.NOT_DWELLING,
            longStayRecheck(stillDwelling = false, notifiedToday = false, coolingDown = false, confirmation = recheck)
        )
    }

    @Test
    fun `a re-check for a place notified or visited today does nothing`() {
        val recheck = DwellConfirmation.Measured(20.0, confirmed = true)
        assertEquals(
            LongStayRecheckOutcome.ALREADY_NOTIFIED_OR_VISITED,
            longStayRecheck(stillDwelling = true, notifiedToday = true, coolingDown = false, confirmation = recheck)
        )
        assertEquals(
            LongStayRecheckOutcome.ALREADY_NOTIFIED_OR_VISITED,
            longStayRecheck(stillDwelling = true, notifiedToday = false, coolingDown = true, confirmation = recheck)
        )
    }

    @Test
    fun `a re-check fix outside the geofence radius does not prompt`() {
        val recheck = confirmDwell(LatLon(50.9019, 6.9, accuracyMeters = 10f), poiLat = 50.9, poiLon = 6.9, radiusMeters = GEOFENCE_RADIUS_METERS)
        assertEquals(
            LongStayRecheckOutcome.NOT_CONFIRMED,
            longStayRecheck(stillDwelling = true, notifiedToday = false, coolingDown = false, confirmation = recheck)
        )
    }

    @Test
    fun `a re-check without a usable fix does not prompt`() {
        for (confirmation in listOf(DwellConfirmation.NoFix, DwellConfirmation.Coarse(300f))) {
            assertEquals(
                LongStayRecheckOutcome.NOT_CONFIRMED,
                longStayRecheck(stillDwelling = true, notifiedToday = false, coolingDown = false, confirmation = confirmation)
            )
        }
    }
}
