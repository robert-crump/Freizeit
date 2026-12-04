package com.example.freizeit.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Duration
import java.time.Instant

class GeofenceHealthLogTest {

    private val now = Instant.parse("2026-12-04T18:54:26Z")

    @Test
    fun `healthy line with a recent transition`() {
        assertEquals(
            "health enabled=true registered=17 missing=[] bucket=5 lastTransition=2026-12-04T16:41:26Z (2h13m ago)",
            healthLine(
                enabled = true,
                registeredCount = 17,
                missing = emptyList(),
                standbyBucket = 5,
                lastTransition = Instant.parse("2026-12-04T16:41:26Z"),
                now = now
            )
        )
    }

    @Test
    fun `no transition yet reads never`() {
        assertEquals(
            "health enabled=false registered=0 missing=[] bucket=10 lastTransition=never",
            healthLine(false, 0, emptyList(), 10, lastTransition = null, now = now)
        )
    }

    @Test
    fun `missing permissions are listed in asking order`() {
        assertEquals(
            "health enabled=true registered=0 missing=[BACKGROUND_LOCATION, BATTERY_UNRESTRICTED] bucket=40 lastTransition=never",
            healthLine(
                true,
                0,
                listOf(CheckInPermission.BACKGROUND_LOCATION, CheckInPermission.BATTERY_UNRESTRICTED),
                40,
                null,
                now
            )
        )
    }

    @Test
    fun `unknown standby bucket below API 28`() {
        assertEquals(
            "health enabled=true registered=3 missing=[] bucket=unknown lastTransition=never",
            healthLine(true, 3, emptyList(), standbyBucket = null, lastTransition = null, now = now)
        )
    }

    @Test
    fun `elapsed time formatting`() {
        assertEquals("0m ago", agoText(Duration.ofSeconds(59)))
        assertEquals("13m ago", agoText(Duration.ofMinutes(13)))
        assertEquals("1h0m ago", agoText(Duration.ofMinutes(60)))
        assertEquals("50h3m ago", agoText(Duration.ofMinutes(50 * 60 + 3)))
        assertEquals("0m ago", agoText(Duration.ofMinutes(-5)))
    }
}
