package com.blindcurve.app.domain

import kotlinx.coroutines.flow.Flow

data class GeoPoint(val latitude: Double, val longitude: Double)

data class Destination(val id: String, val label: String)
data class RoutePreview(
    val id: String,
    val distanceMeters: Long,
    val durationSeconds: Long,
    val displayPath: List<GeoPoint>,
)

interface MapService {
    suspend fun search(query: String): List<Destination>
    suspend fun previewRoutes(origin: GeoPoint, destination: Destination): List<RoutePreview>
}

data class LocationFix(
    val position: GeoPoint,
    val horizontalAccuracyMeters: Float,
    val acquiredElapsedRealtimeNanos: Long,
)

interface LocationTracker {
    fun fixes(): Flow<LocationFix>
}

enum class ReportStatus { PENDING, VERIFIED, REJECTED }

data class HazardReport(
    val id: String,
    val observedPosition: GeoPoint,
    val gpsAccuracyMeters: Float?,
    val category: String,
    val description: String,
    val source: String,
    val observedAtEpochMillis: Long,
    val status: ReportStatus,
)

data class VerifiedHazard(
    val id: String,
    val roadSegmentId: String,
    val geometryVersion: String,
    val geometryDigest: String,
    val geometrySource: String,
    val geometryLicense: String,
    val blindZone: List<GeoPoint>,
    val forwardApproach: List<GeoPoint>,
    val reverseApproach: List<GeoPoint>,
)

interface HazardStore {
    fun reports(): Flow<List<HazardReport>>
    fun verifiedHazards(): Flow<List<VerifiedHazard>>
}

data class BendAdvisory(val hazardId: String)

interface WarningGenerator {
    fun bendAdvisory(fix: LocationFix, hazards: List<VerifiedHazard>): BendAdvisory?
}
