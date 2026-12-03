"""Causal signed-peer adapter for the isolated Phase 4A wire fixture."""

from collections import deque

from simulation.encounter import Track


class SignedBenchPeer:
    def __init__(self, admission):
        self._admission = admission
        self._history = deque(maxlen=32)

    def accept(self, topic, payload, now):
        if not self._admission.accept(topic, payload, now):
            return False
        sample = self._admission.current(now)
        if (sample.direction is None or sample.station_hi_mm - sample.station_lo_mm > 24_000
                or self._history and (sample.direction != self._history[-1].direction
                                      or sample.capture_ms - self._history[-1].capture_ms > 2000)):
            self._history.clear()
        if sample.direction is not None and sample.station_hi_mm - sample.station_lo_mm <= 24_000:
            self._history.append(sample)
        return True

    def track(self, now):
        window = self._admission.current_window(now)
        if window is None:
            self._history.clear()
            return None
        sample, capture_lo, capture_hi, expiry = window
        if not self._history or self._history[-1] is not sample:
            return None
        for earlier in self._history:
            gap = sample.capture_ms - earlier.capture_ms
            if not 800 <= gap <= 2000:
                continue
            displacement = (sample.station_lo_mm - earlier.station_hi_mm,
                            sample.station_hi_mm - earlier.station_lo_mm)
            lo, hi = sorted(sample.direction * bound / 1000 for bound in displacement)
            if lo <= .5:
                return None
            seconds = gap / 1000
            speed_lo = max(0., lo / seconds - 5 * seconds / 2)
            speed_hi = min(25., hi / seconds + 2 * seconds / 2)
            if speed_hi < speed_lo:
                return None
            return Track(sample.geometry_digest, sample.route, sample.station_lo_mm / 1000,
                         sample.station_hi_mm / 1000, speed_lo, speed_hi, sample.direction,
                         capture_lo, capture_hi, expiry)
        return None

    def disconnected(self):
        self._history.clear()
        self._admission.disconnected()
