package com.example.freizeit.util

/** The geofence transitions the receiver gets, free of Play Services types so they can be tested. */
enum class GeofenceTransitionType { ENTER, DWELL, EXIT }

/**
 * The dwelling set after a transition, or null when the transition doesn't touch it. ENTER is
 * only logged (#85): passing by never changes dwelling state or shows a prompt.
 */
fun dwellingAfterTransition(
    type: GeofenceTransitionType,
    dwellingPlaceIds: Set<String>,
    triggeringPlaceIds: Set<String>
): Set<String>? = when (type) {
    GeofenceTransitionType.ENTER -> null
    GeofenceTransitionType.DWELL -> dwellingPlaceIds + triggeringPlaceIds
    GeofenceTransitionType.EXIT -> dwellingPlaceIds - triggeringPlaceIds
}

/**
 * The [GeofenceEventLog] line for a transition. ENTER has no dwelling set to report, so its line
 * stops after `triggered=` (#85); DWELL/EXIT keep their format.
 */
fun transitionLogLine(
    type: GeofenceTransitionType,
    triggeringPlaceIds: Set<String>,
    dwellingPlaceIds: Set<String>?
): String = buildString {
    append("transition=${type.name} triggered=$triggeringPlaceIds")
    if (dwellingPlaceIds != null) append(" dwelling=$dwellingPlaceIds")
}
