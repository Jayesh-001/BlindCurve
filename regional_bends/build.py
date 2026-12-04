"""Build an immutable, content-addressed informational regional package."""

from collections import Counter
from dataclasses import asdict
import hashlib
from importlib.metadata import version
from itertools import pairwise
import json
import math
from pathlib import Path
import platform
import re
import tempfile
import unicodedata
from urllib.parse import urlsplit

import pyproj

from . import __version__
from .detector import Chain, Profile, cells, segment
from .quality import ambiguity
from .source import chains, clip_fraction, gap_summary, inside, osm_document, topology

LIMIT = 32 * 1024 * 1024
LICENSES = {"ODbL-1.0", "CC0-1.0", "CC-BY-4.0"}
HEX = re.compile(r"[a-f0-9]{64}")


def public_url(value):
    url = urlsplit(value)
    return url.scheme == "https" and bool(url.hostname) and not (
        url.username or url.password or url.query or url.fragment
    )


def normalized(value):
    if isinstance(value, str):
        return unicodedata.normalize("NFC", value)
    if isinstance(value, (list, tuple)):
        return [normalized(item) for item in value]
    if isinstance(value, dict):
        result = {normalized(key): normalized(item) for key, item in value.items()}
        if len(result) != len(value):
            raise ValueError("Colliding normalized JSON keys")
        return result
    return value


def canonical(value):
    return json.dumps(normalized(value), sort_keys=True, ensure_ascii=False,
                      separators=(",", ":"), allow_nan=False).encode("utf-8")


def digest(raw):
    return hashlib.sha256(raw).hexdigest()


def identity(value):
    return digest(canonical(value))


def read(path):
    with path.open("rb") as stream:
        data = stream.read(LIMIT + 1)
    if len(data) > LIMIT:
        raise ValueError("Input exceeds 32 MiB; prepare a smaller region")
    return data


def mm(metres):
    return round(metres * 1000)


def nd(point):
    return tuple(round(ordinate * 1_000_000_000) for ordinate in point)


def region_manifest(path):
    region = json.loads(read(path))
    source = region["source"]
    if (region["schema"] != 1 or not re.fullmatch(r"[a-z0-9][a-z0-9-]{0,63}", region["id"]) or
            region["data_class"] not in {"synthetic_fixture", "independent_geometric_candidate"}):
        raise ValueError("Unsupported region schema or data class")
    if (not HEX.fullmatch(source["sha256"]) or source["license"] not in LICENSES or
            not all(isinstance(source[key], str) and source[key].strip()
                    for key in ("namespace", "version", "attribution", "license_url", "locator"))):
        raise ValueError("Pin source bytes, revision and supported redistribution licence")
    if source["format"] not in {"osm_xml", "topology_json"}:
        raise ValueError("Unsupported source format")
    is_osm = source["format"] == "osm_xml" or source["namespace"] == "openstreetmap"
    if is_osm and (source["license"] != "ODbL-1.0" or region["data_class"] != "independent_geometric_candidate"):
        raise ValueError("OSM data requires ODbL and independent candidate classification")
    if region["data_class"] == "synthetic_fixture" and source["namespace"] != "synthetic":
        raise ValueError("Synthetic fixtures require their own source namespace")
    if source["namespace"] == "synthetic" and region["data_class"] != "synthetic_fixture":
        raise ValueError("Synthetic coordinates cannot be exported as independent candidates")
    if region["validity"] != {"kind": "dated_study_edition"}:
        raise ValueError("The pilot accepts dated study edition validity only")
    if not public_url(source["license_url"]) or not (
        public_url(source["locator"]) or source["namespace"] == "synthetic" and source["locator"] == "analytic-circle"
    ):
        raise ValueError("Source and licence locators must be public HTTPS references")
    west, south, east, north = region["bbox"]
    if not (-180 <= west < east <= 180 and -90 <= south < north <= 90 and
            0 < east-west <= 1 and 0 < north-south <= 1 and
            0 <= region["halo_degrees"] <= .1):
        raise ValueError("Invalid or oversized study boundary")
    if len(region["endpoints"]) != 2 or any(not isinstance(x, str) or not x.strip() for x in region["endpoints"]):
        raise ValueError("Provide two named independent endpoints")
    crs = pyproj.CRS.from_user_input(region["crs"])
    if not crs.is_projected or any(axis.unit_conversion_factor != 1 for axis in crs.axis_info):
        raise ValueError("Use a projected metre CRS")
    area = crs.area_of_use
    if area is None or not all(inside(p, area.bounds) for p in [(west, south), (east, north)]):
        raise ValueError("Study extent lies outside the declared CRS area of use")
    overrides = region.get("detector", {}).copy()
    if "windows" in overrides:
        overrides["windows"] = tuple(overrides["windows"])
    profile = Profile(**overrides)
    values = asdict(profile)
    windows = values.pop("windows")
    if (len(windows) != 2 or not 1 <= windows[0] < windows[1] <= 200 or
            not all(type(x) in (int, float) and math.isfinite(x) and x > 0 for x in values.values()) or
            profile.step < 1 or profile.exit_radius < profile.entry_radius or
            profile.hairpin_deflection < profile.min_deflection or profile.ambiguity_distance < 1):
        raise ValueError("Invalid detector profile")
    return region, crs, profile


def feature(coords, properties):
    return {"type": "Feature", "geometry": {"type": "LineString", "coordinates": coords}, "properties": properties}


def collection(features):
    return {"type": "FeatureCollection", "features": features}


def edge_spans(parts, lo, hi):
    spans = []
    for edge, sign, start, end in parts:
        a, b = max(lo, start), min(hi, end)
        if a < b:
            local = (a-start, b-start) if sign == 1 else (end-b, end-a)
            spans.append([edge, sign, *map(mm, local)])
    return spans


def study_coverage(spans, limits):
    """Split status intervals at the study boundary, keeping halo length distinct."""
    index = 0
    result = []
    for lo, hi, reason in spans:
        cuts = []
        while index < len(limits) and limits[index][0] < hi:
            start, end = limits[index]
            if lo < start:
                cuts.append((lo, start, "outside_study"))
            if end > lo:
                cuts.append((max(lo, start), min(hi, end), reason or "assessed"))
                lo = min(hi, end)
            if end > hi:
                break
            index += 1
        if lo < hi:
            cuts.append((lo, hi, "outside_study"))
        for start, end, status in cuts:
            if result and result[-1][2] == status and result[-1][1] == start:
                result[-1] = result[-1][0], end, status
            else:
                result.append((start, end, status))
    return result


def reviews(path):
    if path is None:
        return {}
    data = json.loads(read(path))
    for key, item in data.items():
        if not HEX.fullmatch(key) or item["action"] not in {"keep", "exclude", "correct"}:
            raise ValueError("Unknown private review key or action")
        if not all(isinstance(item[k], str) and item[k].strip() for k in ("operator", "reason")):
            raise ValueError("Private decisions require an operator and reason")
    return data


def inventory(region, crs, profile, profile_hash, document, decisions, source_hash):
    forward = pyproj.Transformer.from_crs(4326, crs, always_xy=True)
    inverse = pyproj.Transformer.from_crs(crs, 4326, always_xy=True)
    bbox = region["bbox"]
    pad = region["halo_degrees"]
    halo = [bbox[0]-pad, bbox[1]-pad, bbox[2]+pad, bbox[3]+pad]
    nodes, edges, duplicates = topology(document, halo)
    if not edges:
        raise ValueError("Region contains no source edges")
    projected = {key: forward.transform(*value, errcheck=True) for key, value in nodes.items()}
    source = region["source"]
    edge_ids = [identity([source["namespace"], source["version"], e.key, e.nodes[0], e.nodes[-1],
                          identity([nd(nodes[n]) for n in e.nodes])]) for e in edges]
    road_layer = [feature([tuple(x / 1_000_000_000 for x in nd(nodes[key])) for key in edge.nodes], {
        "edge_id": edge_ids[i], "direction": edge.direction, "level": edge.level,
        "road_class": edge.road[0], "candidate_eligible": edge.eligible,
    }) for i, edge in enumerate(edges)]
    aligned = list(chains(edges))
    used = {i for road in aligned for i, _ in road}
    aligned.extend([(i, 1)] for i in range(len(edges)) if i not in used)
    built, chords, gaps = [], [], []
    for road_id, road in enumerate(aligned):
        points, sections, outside, native_bounds = [], [], set(), []
        for i, sign in road:
            edge = edges[i]
            refs = edge.nodes if sign == 1 else edge.nodes[::-1]
            start = max(0, len(points)-1)
            for a, b in pairwise(refs):
                p, q = projected[a], projected[b]
                if p == q:
                    continue
                if not points:
                    points.append(p)
                if p != points[-1]:
                    raise ValueError("Discontinuous source chain")
                if not (inside(nodes[a], bbox) and inside(nodes[b], bbox)):
                    outside.add(len(points)-1)
                native_bounds.append(clip_fraction(nodes[a], nodes[b], bbox))
                points.append(q)
            end = len(points)-1
            if end > start:
                sections.append((i, sign, start, end))
        if len(points) < 2:
            continue
        chain = Chain(points)
        parts = []
        for i, sign, start, end in sections:
            parts.append((edge_ids[i], sign, chain.stations[start], chain.stations[end]))
            for j in range(start, end):
                lo, hi = chain.stations[j:j+2]
                if hi-lo > 5000:
                    raise ValueError("Native chord exceeds 5 km")
                gaps.append(hi-lo)
                chords.append((road_id, j, lo, hi, edges[i].level, points[j], points[j+1]))
        limits = []
        for j, fraction in enumerate(native_bounds):
            if fraction:
                start, end = chain.stations[j:j+2]
                a, b = fraction
                interval = (start if a == 0 else start + a*(end-start),
                            end if b == 1 else start + b*(end-start))
                if limits and limits[-1][1] == interval[0]:
                    limits[-1] = limits[-1][0], interval[1]
                else:
                    limits.append(interval)
        built.append((road_id, chain, parts, outside, limits, road[0][0] in used))

    blocked = ambiguity(chords, profile.ambiguity_distance, profile.self_separation)
    candidates, coverage = [], []
    totals = Counter()
    consumed = set()

    def line(chain, lo, hi):
        return [tuple(x / 1_000_000_000 for x in nd(inverse.transform(*p, errcheck=True))) for p in chain.vertices(lo, hi)]

    for index, chain, parts, outside, limits, eligible in built:
        chain_id = identity([[part[0], part[1]] for part in parts])
        if not eligible:
            spans = [(0, chain.length, "road_not_eligible")]
            runs = []
        else:
            runs, spans = segment(cells(chain, profile, blocked[index], outside), profile, chain.deflection)
        for lo, hi, reason in study_coverage(spans, limits):
            totals[reason] += mm(hi)-mm(lo)
            coverage.append(feature(line(chain, lo, hi), {
                "chain_id": chain_id, "start_mm": mm(lo), "end_mm": mm(hi), "status": reason,
            }))
        for lo, hi, sign, turn in runs:
            key = identity([source_hash, profile_hash, edge_spans(parts, lo, hi), mm(lo), mm(hi), sign])
            item = decisions.get(key)
            if item:
                consumed.add(key)
                if item["action"] == "exclude":
                    continue
                if item["action"] == "correct":
                    a, b = item["start_mm"], item["end_mm"]
                    if (type(a) is not int or type(b) is not int or a < mm(lo) or b > mm(hi) or b-a < mm(profile.min_length)):
                        raise ValueError("Correction must trim an assessed candidate without crossing withheld geometry")
                    lo, hi = max(lo, a/1000), min(hi, b/1000)
                    turn = chain.deflection(lo, hi)
                    if abs(turn) < profile.min_deflection:
                        raise ValueError("Corrected interval fails signed deflection threshold")
                    key = identity([source_hash, profile_hash, edge_spans(parts, lo, hi), mm(lo), mm(hi), sign])
            candidates.append(feature(line(chain, lo, hi), {
                "id": key, "chain_id": chain_id, "start_mm": mm(lo), "end_mm": mm(hi), "sign": sign,
                "deflection_mdeg": round(turn*1000), "edge_spans": edge_spans(parts, lo, hi),
                "kind": "hairpin_like" if abs(turn) >= profile.hairpin_deflection else "geometric_bend",
                "data_class": region["data_class"],
            }))
    summary = {"candidates": len(candidates), "native_chords": gap_summary(gaps),
               "duplicate_adjacent_vertices": duplicates, "edges": len(edges), "chains": len(built),
               "coverage_mm": dict(totals), "assessed_mm": totals["assessed"],
               "outside_study_mm": totals["outside_study"],
               "withheld_mm": sum(totals.values())-totals["assessed"]-totals["outside_study"]}
    return {"candidates.geojson": collection(candidates), "coverage.geojson": collection(coverage),
            "roads.geojson": collection(road_layer), "quality.json": summary}, sorted(decisions.keys()-consumed)


def build(region_path, output, review_path=None):
    region, crs, profile = region_manifest(region_path)
    source = region["source"]
    raw = read(region_path.parent / source["path"])
    raw_hash = digest(raw)
    if raw_hash != source["sha256"]:
        raise ValueError("Prepared source SHA-256 does not match manifest")
    document = osm_document(raw) if source["format"] == "osm_xml" else json.loads(raw)
    profile_data = {"algorithm": __version__, "parameters": asdict(profile), "crs": crs.to_string(),
                    "python": platform.python_version(), "pyproj": version("pyproj"),
                    "certifi": version("certifi"), "proj": pyproj.proj_version_str}
    payloads, stale = inventory(region, crs, profile, identity(profile_data), document, reviews(review_path), raw_hash)
    payloads["profile.json"] = profile_data
    encoded = {name: canonical(data) for name, data in payloads.items()}
    manifest = {k: region[k] for k in ("schema", "id", "endpoints", "bbox", "halo_degrees", "data_class", "validity")}
    manifest["source"] = {k: source[k] for k in ("namespace", "version", "attribution", "license", "license_url", "sha256", "locator")}
    manifest["quality"] = payloads["quality.json"]
    manifest["files"] = {name: digest(raw) for name, raw in encoded.items()}
    package = identity(manifest)
    encoded["manifest.json"] = canonical({**manifest, "package_id": package})
    output.mkdir(parents=True, exist_ok=True)
    target = output / package
    with tempfile.TemporaryDirectory(dir=output) as stage:
        staging = Path(stage) / "package"
        staging.mkdir()
        for name, data in encoded.items():
            (staging / name).write_bytes(data)
        try:
            staging.rename(target)
        except OSError:
            if not target.is_dir():
                raise
        if ({p.name for p in target.iterdir()} != encoded.keys() or
                any((target / name).read_bytes() != data for name, data in encoded.items())):
            raise ValueError("Existing immutable package contents differ")
        pointer = Path(stage) / "current.json"
        pointer.write_bytes(canonical({"package_id": package}))
        pointer.replace(output / "current.json")
    return package, payloads["quality.json"], stale
