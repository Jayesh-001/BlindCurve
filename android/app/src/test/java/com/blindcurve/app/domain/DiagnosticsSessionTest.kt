package com.blindcurve.app.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class DiagnosticsSessionTest {
    @Test fun fakeProviderStartsOnceDeliversFixAndUnsubscribesOnStop() = runBlocking {
        val worker = Job(coroutineContext[Job])
        val tracker = FakeTracker()
        var now = 1_000_000_000L
        val session = DiagnosticsSession(CoroutineScope(coroutineContext + worker), tracker, { now })
        try {
            withTimeout(3_000) {
                session.start(LocationAccess.PRECISE)
                session.start(LocationAccess.PRECISE)
                assertEquals(LocationAccess.PRECISE to 1_000L, tracker.started.receive())
                now += 1_000_000_000
                val fix = LocationFix(GeoPoint(12.0, 77.0), 8f, now)
                tracker.events.send(LocationObservation.Fix(fix, now))
                assertEquals(fix, session.diagnostics.first { it.status == GpsStatus.AVAILABLE }.fix)
                session.stop()
                assertEquals(GpsStatus.STOPPED, session.diagnostics.value.status)
                assertNull(session.diagnostics.value.fix)
                tracker.stopped.receive()
                assertFalse(tracker.started.tryReceive().isSuccess)

                session.start(LocationAccess.APPROXIMATE)
                assertEquals(LocationAccess.APPROXIMATE to 1_000L, tracker.started.receive())
                assertNull(session.diagnostics.value.fix)
                session.stop()
                tracker.stopped.receive()
            }
        } finally {
            worker.cancelAndJoin()
        }
    }

    @Test fun permissionChangeClearsDataAndUnsubscribes() = runBlocking {
        val worker = Job(coroutineContext[Job])
        val tracker = FakeTracker()
        val session = DiagnosticsSession(CoroutineScope(coroutineContext + worker), tracker, { 1_000_000_000L })
        try {
            withTimeout(3_000) {
                session.start(LocationAccess.BLOCKED)
                assertFalse(session.diagnostics.value.active)
                session.start(LocationAccess.PRECISE)
                tracker.started.receive()
                tracker.events.send(LocationObservation.Status(ProviderStatus.PERMISSION_CHANGED))
                val revoked = session.diagnostics.first { it.status == GpsStatus.PERMISSION_CHANGED }
                assertFalse(revoked.active)
                assertNull(revoked.fix)
                tracker.stopped.receive()
            }
        } finally {
            worker.cancelAndJoin()
        }
    }

    private class FakeTracker : LocationTracker {
        val started = Channel<Pair<LocationAccess, Long>>(Channel.UNLIMITED)
        val stopped = Channel<Unit>(Channel.UNLIMITED)
        val events = Channel<LocationObservation>(Channel.UNLIMITED)

        override fun observations(access: LocationAccess, intervalMillis: Long) = flow {
            started.send(access to intervalMillis)
            try {
                for (event in events) emit(event)
            } finally {
                stopped.trySend(Unit)
            }
        }
    }
}
