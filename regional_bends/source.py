"""Read native topology from OSM XML or a licensed, explicit topology JSON."""

from collections import Counter, defaultdict
from dataclasses import dataclass
from io import BytesIO
from itertools import pairwise
import math
import xml.etree.ElementTree as ET

DRIVABLE = frozenset("motorway trunk primary secondary tertiary unclassified residential living_street service road".split())
CLASSES = DRIVABLE | {kind + "_link" for kind in DRIVABLE}


@dataclass(frozen=True)
class Edge:
    key: str
    nodes: tuple
    level: tuple
    road: tuple
    direction: int
    eligible: bool


def osm_document(raw):
    if b"<!DOCTYPE" in raw.upper() or b"<!ENTITY" in raw.upper():
        raise ValueError("OSM XML must not contain declarations for entities")
    root = ET.parse(BytesIO(raw)).getroot()
    if root.tag != "osm":
        raise ValueError("Expected an OSM XML snapshot")
    nodes, ways = {}, []
    for entry in root:
        if entry.tag == "node":
            identity = entry.attrib["id"]
            if identity in nodes:
                raise ValueError("Duplicate OSM node")
            nodes[identity] = [float(entry.attrib["lon"]), float(entry.attrib["lat"])]
        if entry.tag == "way":
            tags = {tag.attrib["k"]: tag.attrib["v"] for tag in entry.findall("tag")}
            if "highway" in tags:
                ways.append({"id": entry.attrib["id"], "nodes": [node.attrib["ref"] for node in entry.findall("nd")], "tags": tags})
    return {"nodes": nodes, "ways": ways}


def inside(point, bbox):
    x, y = point
    west, south, east, north = bbox
    return west <= x <= east and south <= y <= north


def overlaps(points, bbox):
    if not points:
        return False
    x, y = zip(*points)
    west, south, east, north = bbox
    return min(x) <= east and max(x) >= west and min(y) <= north and max(y) >= south


def clip_fraction(a, b, bbox):
    """Interval of a native geographic chord inside the study rectangle."""
    lo, hi = 0.0, 1.0
    for start, end, lower, upper in zip(a, b, bbox[:2], bbox[2:]):
        if start == end:
            if not lower <= start <= upper:
                return None
            continue
        p, q = sorted(((lower-start)/(end-start), (upper-start)/(end-start)))
        lo, hi = max(lo, p), min(hi, q)
        if lo >= hi:
            return None
    return lo, hi


def topology(document, bbox):
    nodes = {}
    for key, point in document["nodes"].items():
        x, y = point
        if not (-180 <= x <= 180 and -90 <= y <= 90):
            raise ValueError("Invalid geographic coordinate")
        nodes[key] = (x, y)
    ways = sorted(document["ways"], key=lambda way: way["id"])
    if len({way["id"] for way in ways}) != len(ways):
        raise ValueError("Duplicate source way")
    counts = Counter()
    clean = []
    duplicates = 0
    for way in ways:
        refs, tags = [], way["tags"]
        for key in way["nodes"]:
            if key not in nodes:
                raise ValueError("Missing native node " + key)
            if refs and nodes[refs[-1]] == nodes[key]:
                duplicates += 1
            if not refs or refs[-1] != key:
                refs.append(key)
        if len(refs) < 2:
            raise ValueError("Source way needs two distinct native references")
        if len({nodes[ref] for ref in refs}) < 2:
            raise ValueError("Source way has no nonzero native chord")
        counts.update(refs)
        clean.append((way["id"], refs, tags))
    edges = []
    for key, refs, tags in clean:
        level = (tags.get("layer", "unspecified"), tags.get("bridge", "no"), tags.get("tunnel", "no"))
        if level[0] not in ("unspecified", *(str(i) for i in range(-10, 11))):
            level = ("unknown", *level[1:])
        level = (level[0], *("no" if tag == "no" else "yes" if tag in (
            "yes", "viaduct", "aqueduct", "movable", "covered", "building_passage", "culvert"
        ) else "unknown" for tag in level[1:]))
        kind = tags.get("highway", "")
        oneway = tags.get("oneway", "yes" if tags.get("junction") == "roundabout" or kind == "motorway" else "no")
        direction = {"yes": 1, "1": 1, "true": 1, "-1": -1, "no": 0, "0": 0, "false": 0}.get(oneway)
        road = (kind if kind in CLASSES else "other", tags.get("ref", ""), tags.get("name", ""))
        joins = [0, *(i for i in range(1, len(refs)-1) if counts[refs[i]] > 1), len(refs)-1]
        for lo, hi in pairwise(joins):
            section = tuple(refs[lo:hi+1])
            if not overlaps([nodes[node] for node in section], bbox):
                continue
            if not any(nodes[a] != nodes[b] for a, b in pairwise(section)):
                continue
            eligible = kind in CLASSES and direction is not None and "unknown" not in level and tags.get("access") not in {"no", "private"}
            edges.append(Edge(f"{key}:{lo}:{hi}", section, level, road, direction or 0, eligible))
    return nodes, edges, duplicates


def chains(edges):
    endpoints = defaultdict(list)
    for index, edge in enumerate(edges):
        for end in (0, -1):
            endpoints[edge.nodes[end]].append((index, end))

    def neighbour(index, end, orientation):
        edge = edges[index]
        options = endpoints[edge.nodes[end]]
        if len(options) != 2:
            return None
        nxt, nxt_end = next((item for item in options if item != (index, end)), (index, end))
        other = edges[nxt]
        sign = 1 if nxt_end == 0 else -1
        if (nxt == index or edge.level != other.level or edge.road != other.road
                or not any(edge.road[1:]) or not other.eligible
                or orientation * edge.direction != sign * other.direction):
            return None
        return nxt, sign

    seen = set()
    for index, edge in enumerate(edges):
        if index in seen or not edge.eligible:
            continue
        seen.add(index)
        sides = []
        for orientation in (-1, 1):
            section, current, sign = [], index, orientation
            while match := neighbour(current, -1 if sign == 1 else 0, sign):
                current, sign = match
                if current in seen:
                    break
                seen.add(current)
                section.append((current, sign))
            sides.append(section)
        before, after = sides
        chain = [(i, -sign) for i, sign in reversed(before)] + [(index, 1)] + after
        reverse = [(i, -sign) for i, sign in reversed(chain)]
        yield min(chain, reverse, key=lambda road: [(i, -sign) for i, sign in road])


def gap_summary(gaps):
    if not gaps:
        return {"count": 0}
    ordered = sorted(gaps)
    return {"count": len(gaps), **{
        name: round(ordered[max(0, math.ceil(len(ordered) * q)-1)] * 1000)
        for name, q in [("p50_mm", .5), ("p95_mm", .95), ("max_mm", 1)]
    }}
