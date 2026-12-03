"""Bounded deterministic application-level impairments for synthetic wire replay."""
from dataclasses import dataclass
from math import hypot, isfinite, sqrt
from random import Random


@dataclass(frozen=True)
class Impairment:
    latency_ms: int = 100
    jitter_ms: int = 50
    loss: float = .1
    duplicate: float = .1
    reorder: float = .1
    outage: tuple[int, int] = (2800, 3700)

    def __post_init__(self):
        if not all(0 <= p <= 1 for p in (self.loss, self.duplicate, self.reorder)):
            raise ValueError("Probability outside [0, 1]")
        if not (0 <= self.latency_ms <= 5000 and 0 <= self.jitter_ms <= 5000
                and 0 <= self.outage[0] <= self.outage[1]):
            raise ValueError("Invalid impairment bounds")


def deliveries(captures, config, seed):
    """Return bounded (arrival, sequence, acquisition) rows; discard any old connection epoch."""
    rng = Random(seed)
    down, up = config.outage
    rows = []
    last = -1
    for sequence, acquired in enumerate(captures, start=1):
        if sequence > 2048 or acquired <= last or acquired < 0:
            raise ValueError("Capture stream exceeds replay bounds or chronology")
        last = acquired
        lost = rng.random() < config.loss
        delay = max(0, config.latency_ms + rng.randint(-config.jitter_ms, config.jitter_ms))
        if rng.random() < config.reorder:
            delay += 2 * config.jitter_ms + 200
        copies = 2 if rng.random() < config.duplicate else 1
        if down <= acquired < up or lost:
            continue
        for copy in range(copies):
            arrival = acquired + delay + copy
            if acquired < down < up and arrival >= down:
                continue
            rows.append((arrival, sequence, acquired))
    return sorted(rows)


def station_candidates(roads, fix, accuracy):
    """Exact segment/disk intersection with Phase 0 GPS, map and lateral allowances."""
    matches = []
    for road in roads:
        radius = 2 * accuracy + road.map_error_m + 2
        parts = []
        for index, (a, b) in enumerate(zip(road.coordinates, road.coordinates[1:])):
            dx, dy = b[0] - a[0], b[1] - a[1]
            length = hypot(dx, dy)
            ux, uy = dx / length, dy / length
            fx, fy = fix[0] - a[0], fix[1] - a[1]
            perpendicular = fx * uy - fy * ux
            if abs(perpendicular) > radius:
                continue
            along = fx * ux + fy * uy
            half = sqrt(max(0, radius**2 - perpendicular**2))
            lo, hi = max(0, along - half), min(length, along + half)
            if lo <= hi:
                station = road.stations_m[index]
                span = road.stations_m[index+1] - station
                lo, hi = station + lo / length * span, station + hi / length * span
                if parts and lo <= parts[-1][1] + 1e-9:
                    parts[-1] = (parts[-1][0], max(parts[-1][1], hi))
                else:
                    parts.append((lo, hi))
        matches.extend((road.digest, lo, hi) for lo, hi in parts)
    return matches


def usable_station(roads, fix, accuracy):
    if accuracy < 0 or not all(isfinite(v) for v in (*fix, accuracy)):
        return None
    candidates = station_candidates(roads, fix, accuracy)
    if len(candidates) != 1 or candidates[0][2] - candidates[0][1] > 24 + 1e-9:
        return None
    return candidates[0]


class CausalStation:
    """Phase 0 reachable-set propagation. An empty intersection forces reacquisition."""

    def __init__(self, roads):
        self.roads = roads
        self.previous = []
        self.last = None

    def match(self, fix, accuracy, now):
        if accuracy < 0 or not all(isfinite(v) for v in (*fix, accuracy)):
            self.previous, self.last = [], None
            return None
        raw = station_candidates(self.roads, fix, accuracy)
        last = self.last
        self.last = now
        if last is not None and not 0 < now - last <= 2000:
            self.previous = raw
            return None
        if self.previous:
            distance = 25 * (now - last) / 1000
            reachable = []
            for geometry, lo, hi in raw:
                for key, old_lo, old_hi in self.previous:
                    if key == geometry:
                        low, high = max(lo, old_lo-distance), min(hi, old_hi+distance)
                        if low <= high:
                            reachable.append((geometry, low, high))
            if not reachable:
                self.previous = raw
                return None
            raw = []
            for key, lo, hi in sorted(reachable):
                if raw and raw[-1][0] == key and lo <= raw[-1][2] + 1e-9:
                    raw[-1] = key, raw[-1][1], max(hi, raw[-1][2])
                else:
                    raw.append((key, lo, hi))
        self.previous = raw
        return raw[0] if len(raw) == 1 and raw[0][2] - raw[0][1] <= 24 + 1e-9 else None


def noisy_fix(road, station, accuracy, rng, bias):
    x, y = road.position_at(station)
    sigma = accuracy / 1.51
    bias = tuple(.96 * v + rng.gauss(0, sigma / 8) for v in bias)
    return (x + bias[0] + rng.gauss(0, sigma), y + bias[1] + rng.gauss(0, sigma)), bias
