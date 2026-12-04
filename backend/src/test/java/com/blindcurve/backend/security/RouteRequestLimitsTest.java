package com.blindcurve.backend.security;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RouteRequestLimitsTest {
    @Test void rollingLimitsBoundAccountsAndTotalAcrossWallMinuteBoundaries() {
        var clock = new AtomicLong();
        var limiter = new RequestLimits(2, 3, clock::get);
        assertTrue(limiter.allowRoute("one"));
        assertTrue(limiter.allowRoute("one"));
        assertFalse(limiter.allowRoute("one"));
        assertTrue(limiter.allowRoute("two"));
        clock.set(Duration.ofSeconds(59).toNanos());
        assertFalse(limiter.allowRoute("three"));
        clock.incrementAndGet();
        assertFalse(limiter.allowRoute("one"));
        clock.set(Duration.ofSeconds(60).toNanos());
        assertTrue(limiter.allowRoute("one"));
    }
}
