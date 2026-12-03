"""Phase 0 common-time encounter reference for qualified synthetic station tracks."""
from dataclasses import dataclass
from math import copysign, isfinite, sqrt

HORIZON = 6.0
EPS = 1e-9


@dataclass(frozen=True)
class Track:
    geometry: str
    branch: str
    lo: float
    hi: float
    speed_lo: float
    speed_hi: float
    direction: int
    capture_lo: int
    capture_hi: int
    expires: int
    quality: str = "moving"


@dataclass(frozen=True)
class Encounter:
    kind: str
    time: float = 0.0
    station: float = 0.0
    distance: float = 0.0
    closing_speed: float = 0.0
    expires: int = 0


def _bounds(track, now):
    age_lo = max(0, now - track.capture_hi) / 1000
    age_hi = (now - track.capture_lo) / 1000
    if track.quality == "stopped":
        return [(track.lo, 0., 0., 0., 0.), (track.hi, 0., 0., 0., 0.)]
    slow = (track.lo if track.direction == 1 else track.hi, track.direction, track.speed_lo, -5., age_lo)
    fast = (track.hi if track.direction == 1 else track.lo, track.direction, track.speed_hi, 2., age_hi)
    return [slow, fast] if track.direction == 1 else [fast, slow]


def _curve(bound, anchor):
    origin, sign, speed, acceleration, age = bound
    if not acceleration:
        return origin, 0., 0.
    limit = 0 if acceleration < 0 else 25
    cap = (limit - speed) / acceleration
    elapsed = anchor + age
    active = min(elapsed, cap)
    distance = speed * active + acceleration * active**2 / 2 + limit * (elapsed - active)
    return (origin + sign * distance,
            sign * (speed + acceleration * active),
            sign * acceleration / 2 if elapsed < cap else 0.)


def _roots(c, b, a):
    if a == 0:
        return [] if b == 0 else [-c / b]
    discriminant = b*b - 4*a*c
    if discriminant < 0:
        return []
    q = -(b + copysign(sqrt(discriminant), b)) / 2
    return [0.] if q == 0 else [q / a, c / q]


def predict(ego, peer, geometry, branch, length, zone, now):
    unknown = Encounter("unknown")
    if type(now) is not int or now < 0 or not isfinite(length) or not 0 <= zone[0] <= zone[1] <= length:
        return unknown
    for track in (ego, peer):
        if (track is None or track.geometry != geometry or track.branch != branch
                or any(type(tick) is not int for tick in (track.capture_lo, track.capture_hi, track.expires))
                or not 0 <= track.capture_lo <= track.capture_hi
                or track.capture_hi - track.capture_lo > 200
                or not 0 <= now - track.capture_lo <= 1000 or now >= track.expires
                or not 0 <= track.lo <= track.hi <= length or track.hi - track.lo > 24
                or not 0 <= track.speed_lo <= track.speed_hi <= 25
                or not (track.quality == "moving" and track.direction in (-1, 1) and track.speed_hi > .5
                        or track.quality == "stopped" and track.speed_hi <= .5)):
            return unknown
    lower_a, upper_a = _bounds(ego, now)
    lower_b, upper_b = _bounds(peer, now)
    stopped = peer.quality == "stopped"
    if ego.quality == "stopped":
        return Encounter("no_witness")
    if stopped:
        if not zone[0] <= peer.lo <= peer.hi <= zone[1]:
            return Encounter("no_witness")
    else:
        if ego.direction == peer.direction:
            return Encounter("no_witness")
        plus, minus = ((lower_a, upper_a), (lower_b, upper_b)) if ego.direction == 1 else (
            (lower_b, upper_b), (lower_a, upper_a))
        if _curve(plus[1], 0)[0] >= _curve(minus[0], 0)[0]:
            return Encounter("no_witness") if _curve(plus[0], 0)[0] > _curve(minus[1], 0)[0] + EPS else unknown
    lowers = [lower_a, lower_b, (zone[0], 0., 0., 0., 0.)]
    uppers = [upper_a, upper_b, (zone[1], 0., 0., 0., 0.)]
    cuts = {0., HORIZON}
    for _, _, speed, acc, age in lowers + uppers:
        if acc:
            cut = ((0 if acc < 0 else 25) - speed) / acc - age
            if 0 < cut < HORIZON:
                cuts.add(cut)
    cuts = sorted(cuts)
    deadline = min(ego.expires, peer.expires, ego.capture_lo + 1001, peer.capture_lo + 1001)
    indeterminate = False
    for left, right in zip(cuts, cuts[1:]):
        mid = (left + right) / 2
        probes = {left, right}
        for lo in lowers:
            for hi in uppers:
                diff = [l-r for l, r in zip(_curve(lo, mid), _curve(hi, mid))]
                probes.update(mid + x for x in _roots(*diff) if left < mid + x < right)
        probes = sorted(probes)
        probes = sorted(probes + [(a+b)/2 for a,b in zip(probes, probes[1:])])
        for t in probes:
            lo = max(_curve(bound, t)[0] for bound in lowers)
            hi = min(_curve(bound, t)[0] for bound in uppers)
            if lo <= hi:
                centers = [(float(_curve(l, 0)[0]) + _curve(h, 0)[0]) / 2
                           for l, h in ((lower_a, upper_a), (lower_b, upper_b))]
                closing = (ego.speed_lo + ego.speed_hi + (0 if stopped else peer.speed_lo + peer.speed_hi)) / 2
                return Encounter("stopped" if stopped else "oncoming", t, min(zone[1], max(zone[0], (lo+hi)/2)),
                                 abs(centers[0] - centers[1]), closing, deadline)
            if lo - hi <= EPS:
                indeterminate = True
    return unknown if indeterminate else Encounter("no_witness")
