package com.example.freizeit.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GeofenceTransitionLogTest {

    @Test
    fun `ENTER never touches dwelling state`() {
        assertNull(dwellingAfterTransition(GeofenceTransitionType.ENTER, setOf("place_B"), setOf("place_A")))
        assertNull(dwellingAfterTransition(GeofenceTransitionType.ENTER, emptySet(), setOf("place_A")))
    }

    @Test
    fun `DWELL adds the triggering places`() {
        assertEquals(
            setOf("place_A", "place_B"),
            dwellingAfterTransition(GeofenceTransitionType.DWELL, setOf("place_B"), setOf("place_A"))
        )
    }

    @Test
    fun `EXIT removes the triggering places`() {
        assertEquals(
            setOf("place_B"),
            dwellingAfterTransition(GeofenceTransitionType.EXIT, setOf("place_A", "place_B"), setOf("place_A"))
        )
    }

    @Test
    fun `ENTER line has no dwelling set`() {
        assertEquals(
            "transition=ENTER triggered=[place_A]",
            transitionLogLine(GeofenceTransitionType.ENTER, setOf("place_A"), null)
        )
    }

    @Test
    fun `DWELL and EXIT lines keep their format`() {
        assertEquals(
            "transition=DWELL triggered=[place_A] dwelling=[place_B, place_A]",
            transitionLogLine(GeofenceTransitionType.DWELL, setOf("place_A"), linkedSetOf("place_B", "place_A"))
        )
        assertEquals(
            "transition=EXIT triggered=[place_A] dwelling=[]",
            transitionLogLine(GeofenceTransitionType.EXIT, setOf("place_A"), emptySet())
        )
    }
}
