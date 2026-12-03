package com.blindcurve.app.domain

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.*
import org.junit.Test

class TripSessionTest {
    private var clock = 1_000_000_000L
    private var wall = 1_800_000_000_000L
    private fun session(config: DiagnosticsConfig = DiagnosticsConfig()) =
        TripSession({ clock }, { wall }, config)

    @Test fun syntheticTripReservesOwnershipWithoutSubscribingToGps() = runBlocking {
        val session = session()
        val id = checkNotNull(session.requestStart(synthetic = true))
        assertNull(session.requestStart())
        assertTrue(session.promoted(id))
        assertFalse(session.state.value.gps.active)
        session.track(id, LocationAccess.PRECISE, object : LocationTracker {
            override fun observations(access: LocationAccess, intervalMillis: Long) =
                error("Synthetic trip accessed GPS")
        })
        session.requestStop(id)
        session.finish(id, TripEndReason.SERVICE_STOPPED)
        assertNotNull(session.requestStart())
        assertFalse(session.state.value.synthetic)
    }

    @Test fun reservesOneStartAndDoesNotClaimTrackingBeforePromotion() {
        val session = session()
        val id = checkNotNull(session.requestStart())
        assertEquals(TripStatus.STARTING, session.state.value.status)
        assertFalse(session.state.value.tracking)
        assertNull(session.requestStart())
        assertFalse(session.promoted("wrong"))
        assertTrue(session.promoted(id))
        assertEquals(TripStatus.DEGRADED, session.state.value.status)
        assertEquals(wall, session.state.value.startedAtEpochMillis)
    }

    @Test fun rapidStopBeforePromotionAndDuplicateStopEndOnce() {
        val session = session()
        val id = checkNotNull(session.requestStart())
        session.requestStop(id)
        session.requestStop(id, TripEndReason.TRACKING_FAILED)
        assertFalse(session.promoted(id))
        session.finish(id, TripEndReason.SERVICE_STOPPED)
        session.finish(id, TripEndReason.SERVICE_STOPPED)
        assertEquals(TripStatus.ENDED, session.state.value.status)
        assertEquals(TripEndReason.USER, session.state.value.endReason)
        val next = checkNotNull(session.requestStart())
        assertNotEquals(id, next)
        session.requestStop(id)
        assertEquals(TripStatus.STARTING, session.state.value.status)
    }

    @Test fun startFailureAndUnexpectedServiceExitNeverLeaveAnActiveState() {
        val session = session()
        val first = checkNotNull(session.requestStart())
        session.finish(first, TripEndReason.START_FAILED)
        assertEquals(TripStatus.FAILED, session.state.value.status)
        assertEquals(TripEndReason.START_FAILED, session.state.value.endReason)
        val second = checkNotNull(session.requestStart())
        session.promoted(second)
        session.finish(second, TripEndReason.SERVICE_STOPPED)
        assertFalse(session.state.value.ownsLocation)
        assertEquals(TripEndReason.SERVICE_STOPPED, session.state.value.endReason)
    }

    @Test fun elapsedTimeIsMonotonicAndFrozenAtEnd() {
        val session = session()
        val id = checkNotNull(session.requestStart())
        session.promoted(id)
        wall -= 60_000
        clock += 4_500_000_000L
        session.requestStop(id)
        assertEquals(4_500L, session.state.value.elapsedMillis)
        clock += 500_000_000L
        session.finish(id, TripEndReason.SERVICE_STOPPED)
        assertEquals(4_500L, session.state.value.elapsedMillis)
    }

    @Test fun unconfirmedCleanupDoesNotReportANormalEnd() {
        val session = session()
        val id = checkNotNull(session.requestStart())
        session.promoted(id)
        session.requestStop(id)
        session.markCleanupUnconfirmed(id)
        session.finish(id, TripEndReason.SERVICE_STOPPED)
        assertEquals(TripStatus.FAILED, session.state.value.status)
        assertEquals(TripEndReason.CLEANUP_UNCONFIRMED, session.state.value.endReason)
        assertNull(session.state.value.gps.fix)
    }

    @Test fun missingAndStaleFixesDegradeAndRevocationClearsTheFix() = runBlocking {
        withTimeout(3_000) {
            val session = session(DiagnosticsConfig(refreshMillis = 5))
            val tracker = FakeTracker()
            val id = checkNotNull(session.requestStart())
            session.promoted(id)
            val job = launch { session.track(id, LocationAccess.PRECISE, tracker) }
            tracker.started.receive()
            clock += 11_000_000_000L
            session.state.first { it.gps.status == GpsStatus.MISSING }
            val fix = LocationFix(GeoPoint(10.0, 20.0), 8f, clock)
            tracker.send(LocationObservation.Fix(fix, clock))
            assertEquals(fix, session.state.first { it.status == TripStatus.ACTIVE }.gps.fix)
            clock += 1_000_000_000L
            tracker.send(LocationObservation.Status(ProviderStatus.UNAVAILABLE))
            session.state.first { it.gps.status == GpsStatus.PROVIDER_UNAVAILABLE }
            tracker.send(LocationObservation.Status(ProviderStatus.READY))
            val waiting = session.state.first { it.gps.status == GpsStatus.WAITING }
            assertNull(waiting.gps.fix)
            val recovered = fix.copy(acquiredElapsedRealtimeNanos = clock)
            tracker.send(LocationObservation.Fix(recovered, clock))
            session.state.first { it.status == TripStatus.ACTIVE }
            clock += 6_000_000_000L
            assertNull(session.state.first { it.gps.status == GpsStatus.STALE }.gps.fix)
            val newFix = fix.copy(acquiredElapsedRealtimeNanos = clock)
            tracker.send(LocationObservation.Fix(newFix, clock))
            session.state.first { it.status == TripStatus.ACTIVE }

            tracker.send(LocationObservation.Status(ProviderStatus.PERMISSION_CHANGED))
            job.join()
            assertEquals(TripStatus.STOPPING, session.state.value.status)
            assertNull(session.state.value.gps.fix)
            session.finish(id, TripEndReason.SERVICE_STOPPED)
            assertEquals(TripEndReason.PERMISSION_REVOKED, session.state.value.endReason)
            assertFalse(session.state.value.ownsLocation)
        }
    }

    @Test fun anotherOwnerWaitsForCancellationCleanupToFinish() = runBlocking {
        withTimeout(3_000) {
            val started = Channel<LocationAccess>(Channel.UNLIMITED)
            val cleaning = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val tracker = object : LocationTracker {
                override fun observations(access: LocationAccess, intervalMillis: Long) = flow<LocationObservation> {
                    started.send(access)
                    try {
                        awaitCancellation()
                    } finally {
                        if (access == LocationAccess.APPROXIMATE) {
                            withContext(NonCancellable) {
                                cleaning.complete(Unit)
                                release.await()
                            }
                        }
                    }
                }
            }
            val shared = ExclusiveLocationTracker(tracker)
            val diagnostics = launch { shared.observations(LocationAccess.APPROXIMATE, 1_000).collect {} }
            assertEquals(LocationAccess.APPROXIMATE, started.receive())
            diagnostics.cancel()
            cleaning.await()
            val trip = launch { shared.observations(LocationAccess.PRECISE, 1_000).collect {} }
            try {
                yield()
                assertFalse(started.tryReceive().isSuccess)
            } finally {
                release.complete(Unit)
            }
            assertEquals(LocationAccess.PRECISE, started.receive())
            trip.cancelAndJoin()
        }
    }

    @Test fun exclusiveTrackerWaitsForDiagnosticsToReleaseItsSubscription() = runBlocking {
        withTimeout(3_000) {
            val fake = FakeTracker()
            val shared = ExclusiveLocationTracker(fake)
            val diagnostic = launch { shared.observations(LocationAccess.APPROXIMATE, 1_000).collect {} }
            assertEquals(LocationAccess.APPROXIMATE, fake.started.receive())
            val trip = launch { shared.observations(LocationAccess.PRECISE, 1_000).collect {} }
            yield()
            assertFalse(fake.started.tryReceive().isSuccess)
            diagnostic.cancelAndJoin()
            assertEquals(LocationAccess.PRECISE, fake.started.receive())
            assertEquals(1, fake.maxSubscriptions)
            trip.cancelAndJoin()
            assertEquals(0, fake.subscriptions)
        }
    }

    private class FakeTracker : LocationTracker {
        val started = Channel<LocationAccess>(Channel.UNLIMITED)
        private val events = Channel<LocationObservation>(Channel.UNLIMITED)
        var subscriptions = 0
        var maxSubscriptions = 0

        override fun observations(access: LocationAccess, intervalMillis: Long) = flow {
            subscriptions++
            maxSubscriptions = maxOf(maxSubscriptions, subscriptions)
            try {
                started.send(access)
                for (event in events) emit(event)
            } finally {
                subscriptions--
            }
        }

        suspend fun send(observation: LocationObservation) = events.send(observation)
    }
}
