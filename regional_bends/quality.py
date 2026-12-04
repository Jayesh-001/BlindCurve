"""Conservative native chord ambiguity screening with a metric spatial grid."""

from collections import defaultdict
from itertools import product
from math import floor, hypot

from .detector import vector


def point_distance(p, a, b):
    dx, dy = vector(a, b)
    x, y = vector(a, p)
    t = min(1, max(0, (x*dx + y*dy) / (dx*dx + dy*dy)))
    return hypot(x-t*dx, y-t*dy)


def separation(a, b, c, d):
    def cross(p, q, x):
        u, v = vector(p, q)
        j, k = vector(p, x)
        return u*k - v*j

    if cross(a, b, c) * cross(a, b, d) < 0 and cross(c, d, a) * cross(c, d, b) < 0:
        return 0
    return min(point_distance(a, c, d), point_distance(b, c, d),
               point_distance(c, a, b), point_distance(d, a, b))


def ambiguity(chords, radius, self_separation):
    buckets, blocked = defaultdict(list), defaultdict(set)
    tile = max(64, radius)
    for index, (chain, offset, station, end, level, a, b) in enumerate(chords):
        x, y = zip(a, b)
        cells = tuple(product(*(range(floor((min(coord)-radius)/tile),
                                       floor((max(coord)+radius)/tile)+1) for coord in (x, y))))
        checked = set()
        for cell in cells:
            for old in buckets[cell]:
                if old in checked:
                    continue
                checked.add(old)
                prior, prior_offset, _, prior_end, other_level, c, d = chords[old]
                if prior == chain and station - prior_end < self_separation:
                    continue
                if level != other_level:
                    # Only explicit different layers or bridge/tunnel evidence distinguish levels.
                    explicit_layers = all(item not in {"unknown", "unspecified"} for item in (level[0], other_level[0]))
                    if (explicit_layers and level[0] != other_level[0]) or any(
                        {left, right} == {"yes", "no"}
                        for left, right in zip(level[1:], other_level[1:])
                    ):
                        continue
                if separation(a, b, c, d) <= radius:
                    blocked[chain].add(offset)
                    blocked[prior].add(prior_offset)
            buckets[cell].append(index)
    return blocked
