package com.blindcurve.app.domain

enum class LocationAccess {
    NONE, BLOCKED, APPROXIMATE, PRECISE;

    val canTrack: Boolean get() = this == PRECISE || this == APPROXIMATE

    companion object {
        fun fromGrants(
            fine: Boolean,
            coarse: Boolean,
            previouslyDenied: Boolean = false,
            canShowRationale: Boolean = false,
        ): LocationAccess = when {
            fine -> PRECISE
            coarse -> APPROXIMATE
            previouslyDenied && !canShowRationale -> BLOCKED
            else -> NONE
        }
    }
}

enum class InternetStatus { CHECKING, ONLINE, NO_VALIDATED_INTERNET, UNAVAILABLE }

enum class TripPreview {
    IDLE, ACTIVE;

    fun start(): TripPreview = ACTIVE

    fun end(): TripPreview = IDLE
}
