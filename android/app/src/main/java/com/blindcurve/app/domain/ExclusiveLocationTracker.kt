package com.blindcurve.app.domain

import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class ExclusiveLocationTracker(private val delegate: LocationTracker) : LocationTracker {
    private val subscription = Mutex()

    override fun observations(access: LocationAccess, intervalMillis: Long) = flow {
        subscription.withLock {
            delegate.observations(access, intervalMillis).collect { emit(it) }
        }
    }
}
