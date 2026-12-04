"""Signed chord deflection and native tangent segmentation in metres."""

from bisect import bisect_left, bisect_right
from dataclasses import dataclass
from math import atan2, degrees, floor
from itertools import pairwise

from simulation.geometry import cumulative_distances


@dataclass(frozen=True)
class Profile:
    step: float = 5
    windows: tuple = (10, 20)
    entry_radius: float = 50
    exit_radius: float = 70
    min_length: float = 15
    min_deflection: float = 35
    hairpin_deflection: float = 135
    ambiguity_distance: float = 8
    self_separation: float = 40


def vector(a, b):
    return b[0] - a[0], b[1] - a[1]


def angle(a, b):
    return atan2(a[0] * b[1] - a[1] * b[0], a[0] * b[0] + a[1] * b[1])


class Chain:
    def __init__(self, points):
        self.points = tuple(points)
        self.stations = cumulative_distances(self.points)
        self.length = self.stations[-1]
        chords = [vector(a, b) for a, b in pairwise(self.points)]
        self.turns = [0.0, *(degrees(angle(a, b)) for a, b in pairwise(chords)), 0.0]

    def at(self, station):
        i = min(bisect_right(self.stations, station) - 1, len(self.points) - 2)
        fraction = (station - self.stations[i]) / (self.stations[i + 1] - self.stations[i])
        a, b = self.points[i:i+2]
        return tuple(x + fraction * (y - x) for x, y in zip(a, b))

    def vertices(self, lo, hi):
        return (self.at(lo), *self.points[bisect_right(self.stations, lo):bisect_left(self.stations, hi)], self.at(hi))

    def deflection(self, lo, hi):
        return sum(self.turns[bisect_left(self.stations, lo):bisect_left(self.stations, hi)])

    def curvature(self, s, h, blocked, outside=frozenset()):
        lo, hi = s - h, s + h
        if lo < 0 or hi > self.length:
            return None, "chain_boundary"
        stations = self.stations
        left, right = bisect_left(stations, lo), bisect_right(stations, hi)
        if left == bisect_left(stations, s) or right == bisect_right(stations, s):
            return None, "sparse_native_vertices"
        start, end = bisect_right(stations, lo) - 1, bisect_left(stations, hi)
        if any(stations[i+1] - stations[i] > h for i in range(start, end)):
            return None, "long_native_chord"
        if any(i in outside for i in range(start, end)):
            return None, "study_boundary_support"
        if any(i in blocked for i in range(start, end)):
            return None, "ambiguous_branch"
        a, b = vector(self.at(lo), self.at(s)), vector(self.at(s), self.at(hi))
        if a == (0, 0) or b == (0, 0):
            return None, "zero_window_chord"
        return angle(a, b) / h, None


def cells(chain, profile, blocked, outside=frozenset()):
    for i in range(floor(chain.length / profile.step) + 1):
        s = i * profile.step
        results = [chain.curvature(s, h, blocked, outside) for h in profile.windows]
        reason = next((reason for _, reason in results if reason), None)
        lo, hi = max(0, s-profile.step/2), min(chain.length, s+profile.step/2)
        if hi > lo:
            yield lo, hi, tuple(k for k, _ in results), reason
    terminal = (floor(chain.length / profile.step) + 0.5) * profile.step
    if terminal < chain.length:
        yield terminal, chain.length, (), "chain_boundary"


def segment(rows, profile, deflection):
    runs, coverage = [], []
    start = end = sign = None

    def close():
        turn = deflection(start, end)
        if end - start >= profile.min_length and abs(turn) >= profile.min_deflection:
            runs.append((start, end, sign, turn))

    for lo, hi, scales, reason in rows:
        if coverage and coverage[-1][2] == reason and coverage[-1][1] == lo:
            coverage[-1] = coverage[-1][0], hi, reason
        else:
            coverage.append((lo, hi, reason))
        if sign is not None and not (reason is None and all(k * sign >= 1/profile.exit_radius for k in scales)):
            close()
            sign = None
        if sign is None and reason is None:
            if all(k >= 1/profile.entry_radius for k in scales):
                start, sign = lo, 1
            elif all(k <= -1/profile.entry_radius for k in scales):
                start, sign = lo, -1
        if sign is not None:
            end = hi
    if sign is not None:
        close()
    return runs, coverage
