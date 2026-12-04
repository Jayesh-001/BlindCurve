"""Convert licensed OSM PBF or XML extracts to a pinned local topology source."""

import argparse
import copy
import json
from pathlib import Path
import re
import sys
import tempfile

from .build import canonical, digest, read, region_manifest
from .source import osm_document, overlaps

TAGS = {"highway", "ref", "name", "bridge", "tunnel", "layer", "oneway", "junction", "access"}


def from_xml(files, bounds):
    nodes, ways = {}, {}
    for file in files:
        doc = osm_document(read(file))
        for key, point in doc["nodes"].items():
            if key in nodes and nodes[key] != point:
                raise ValueError("XML extracts disagree on a shared node. Use one dated snapshot.")
            nodes[key] = point
        for way in doc["ways"]:
            way["tags"] = {key: value for key, value in way["tags"].items() if key in TAGS}
            key = way["id"]
            if key in ways and ways[key] != way:
                raise ValueError("XML extracts disagree on a shared way. Use one dated snapshot.")
            ways[key] = way
    retained = {}
    for way in ways.values():
        keys = way["nodes"]
        if overlaps([nodes[key] for key in keys if key in nodes], bounds):
            if not all(key in nodes for key in keys):
                raise ValueError("Overlapping XML road lacks full native topology")
            retained[way["id"]] = way
    return {key: nodes[key] for way in retained.values() for key in way["nodes"]}, list(retained.values())


def from_pbf(pbf, bounds):
    import osmium

    nodes, ways = {}, []
    reader = osmium.FileProcessor(pbf).with_locations("flex_mem").with_filter(
        osmium.filter.KeyFilter("highway").enable_for(osmium.osm.WAY)
    ).with_filter(osmium.filter.EntityFilter(osmium.osm.WAY))
    for obj in reader:
        if not obj.is_way() or "highway" not in obj.tags:
            continue
        points = [(node.location.lon, node.location.lat) if node.location.valid() else None for node in obj.nodes]
        valid = [p for p in points if p is not None]
        if not overlaps(valid, bounds):
            continue
        if len(points) != len(valid):
            raise ValueError(f"Way {obj.id} near the corridor has missing native nodes. Use a complete extract.")
        refs = [str(node.ref) for node in obj.nodes]
        nodes.update(zip(refs, points))
        ways.append({"id": str(obj.id), "nodes": refs,
                     "tags": {tag.k: tag.v for tag in obj.tags if tag.k in TAGS}})
    return nodes, ways


def prepare(pbf, files, template, output, source_version, source_url):
    region = json.loads(read(template))
    if not re.fullmatch(r"[a-z0-9][a-z0-9-]{0,63}", region["id"]):
        raise ValueError("Invalid region ID")
    w, s, e, n = region["bbox"]
    h = region["halo_degrees"]
    bounds = w-h, s-h, e+h, n+h
    nodes, ways = from_pbf(pbf, bounds) if pbf else from_xml(files, bounds)
    if not ways:
        raise ValueError("No road ways in study boundary and halo")
    output.parent.mkdir(parents=True, exist_ok=True)
    data = canonical({"nodes": nodes, "ways": sorted(ways, key=lambda way: way["id"])})
    prepared = output / "roads.topology.json"
    manifest = output / (region["id"] + ".json")
    pins = copy.copy(region["source"])
    pins.update({"path": prepared.name, "sha256": digest(data), "version": source_version})
    if source_url:
        pins["locator"] = source_url
    if files:
        pins["attribution"] = "© OpenStreetMap contributors"
    region["source"] = pins
    # Exclusive creation prevents accidentally replacing a previous source revision.
    if prepared.exists() or manifest.exists():
        raise ValueError("Use a new preparation directory for a different source revision")
    with tempfile.TemporaryDirectory(dir=output.parent) as directory:
        staged = Path(directory) / "source"
        staged.mkdir()
        (staged / prepared.name).write_bytes(data)
        pinned = staged / manifest.name
        pinned.write_bytes(canonical(region))
        region_manifest(pinned)
        staged.rename(output)
    return manifest


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    inputs = parser.add_mutually_exclusive_group(required=True)
    inputs.add_argument("--pbf", type=Path)
    inputs.add_argument("--osm", nargs="+", type=Path)
    for name in ("template", "output"):
        parser.add_argument("--" + name, type=Path, required=True)
    parser.add_argument("--source-version", required=True)
    parser.add_argument("--source-url")
    args = parser.parse_args()
    try:
        print(prepare(args.pbf, args.osm, args.template, args.output, args.source_version, args.source_url))
    except (ValueError, OSError, RuntimeError, KeyError, ImportError, SyntaxError) as exc:
        print(f"Preparation failed: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
