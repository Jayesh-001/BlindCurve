package com.blindcurve.app.domain

enum class LocationAccess {
    NONE, APPROXIMATE, PRECISE;

    companion object {
        fun fromGrants(fine: Boolean, coarse: Boolean): LocationAccess = when {
            fine -> PRECISE
            coarse -> APPROXIMATE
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
