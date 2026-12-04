"""Deterministic pilot holdout scoring for independently labelled station spans."""

from collections import defaultdict
from fractions import Fraction


def iou(left, right):
    overlap = max(0, min(left[1], right[1]) - max(left[0], right[0]))
    return Fraction(overlap, max(left[1], right[1]) - min(left[0], right[0]))


def score(labels, candidates, *, labelled_scope=None, withheld_mm=0):
    """Rows are (id, branch, direction, start_mm, end_mm).

    When scope is supplied, candidates must lie fully within one labelled span.
    Callers must clip crossing intervals to labelled sections before scoring.
    """
    if labelled_scope is not None:
        def in_scope(row):
            return any((row[1], row[2]) == (branch, sign) and lo <= row[3] < row[4] <= hi
                       for branch, sign, lo, hi in labelled_scope)
        if not all(map(in_scope, labels)):
            raise ValueError("A label falls outside holdout scope")
        candidates = [row for row in candidates if in_scope(row)]
    for rows in (labels, candidates):
        if len({row[0] for row in rows}) != len(rows) or any(row[3] >= row[4] for row in rows):
            raise ValueError("Holdout intervals must be nonempty with unique IDs")
    options = defaultdict(list)
    inverse = defaultdict(list)
    for lid, branch, direction, lo, hi in sorted(labels):
        for cid, other, sign, start, end in sorted(candidates):
            if (branch, direction) != (other, sign):
                continue
            weight = iou((lo, hi), (start, end))
            if weight >= Fraction(1, 2):
                options[lid].append((cid, weight))
                inverse[cid].append(lid)
    matches, seen = [], set()
    for first in sorted(options):
        if first in seen:
            continue
        group, queue, choices = set(), [first], set()
        while queue:
            lid = queue.pop()
            if lid in group:
                continue
            group.add(lid)
            for cid, _ in options[lid]:
                choices.add(cid)
                queue.extend(other for other in inverse[cid] if other not in group)
        seen.update(group)
        matches.extend(assign(sorted(group), sorted(choices), options))
    tp, fp, fn = len(matches), len(candidates)-len(matches), len(labels)-len(matches)
    return {"matches": sorted(matches), "tp": tp, "fp": fp, "fn": fn,
            "precision": tp / len(candidates) if candidates else None,
            "recall": tp / len(labels) if labels else None, "withheld_mm": withheld_mm}


def assign(labels, candidates, options):
    # Successive shortest augmenting paths. Exact fractional costs avoid rounded IoU
    # ties. A secondary binary weight prefers the earliest differing pair.
    start, end = (0, ""), (3, "")
    costs = {}
    zero = (Fraction(0), 0)
    pairs = [(lid, cid, weight) for lid in labels for cid, weight in sorted(options[lid])]
    for index, (lid, cid, weight) in enumerate(pairs):
        costs[(1, lid), (2, cid)] = (-weight, -(1 << (len(pairs)-index-1)))
    costs.update({(start, (1, lid)): zero for lid in labels})
    costs.update({((2, cid), end): zero for cid in candidates})
    vertex_count = 2 + len(labels) + len(candidates)
    while True:
        distances, parent = {start: zero}, {}
        for _ in range(vertex_count-1):
            changed = False
            for (a, b), cost in costs.items():
                if a not in distances:
                    continue
                trial = tuple(x+y for x,y in zip(distances[a], cost))
                if b not in distances or trial < distances[b]:
                    distances[b], parent[b] = trial, a
                    changed = True
            if not changed:
                break
        if end not in distances or distances[end] >= zero:
            break
        b = end
        while b != start:
            a = parent[b]
            weight, preference = costs.pop((a, b))
            costs[b, a] = (-weight, -preference)
            b = a
    return [(lid, cid) for lid, cid, _ in pairs if ((2, cid), (1, lid)) in costs]
