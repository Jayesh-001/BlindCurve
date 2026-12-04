import json
from math import cos, radians, sin
import subprocess
import sys

import pyproj
import pytest

from regional_bends.build import build, canonical, digest, identity, study_coverage
from regional_bends.detector import Chain, Profile, cells, segment
from regional_bends.evaluation import score
from regional_bends.quality import ambiguity
from regional_bends.prepare_osm import from_xml
from regional_bends.source import chains, osm_document, topology


def arc(radius=20, count=180):
    return [(radius*cos(radians(i*180/count)), radius*sin(radians(i*180/count))) for i in range(count+1)]


@pytest.mark.parametrize("reverse", [False, True])
def test_sampled_arc(reverse):
    points = arc()
    chain = Chain(points[::-1] if reverse else points)
    sign = -1 if reverse else 1
    for h in (10, 20):
        value, reason = chain.curvature(30, h, set())
        assert reason is None
        assert value == pytest.approx(sign*.05, abs=.002)
    assert chain.deflection(0, chain.length) == pytest.approx(sign*179, abs=.1)


@pytest.mark.parametrize(("sign", "centres", "expected"), [(1, {25,30,35}, (22.5,37.5)), (-1, {65,70,75}, (62.5,77.5))])
def test_segmentation_golden(sign, centres, expected):
    rows = [(s-2.5, s+2.5, (sign*.025,)*2 if s in centres else (0,0), None) for s in range(15, 90, 5)]
    assert segment(rows, Profile(), lambda lo, hi: 40*sign)[0] == [(*expected, sign, 40*sign)]
    rows = [(*r[:3], "withheld") if r[0] == min(centres)+2.5 else r for r in rows]
    runs, spans = segment(rows, Profile(), lambda lo, hi: 40*sign)
    assert not runs and any(reason == "withheld" for _, _, reason in spans)


def test_entry_exit_sign_and_equality():
    profile = Profile()
    for entry, expected in [(1/50-1e-8, False), (1/50, True), (1/50+1e-8, True)]:
        rows = [(0,5,(entry,entry),None), (5,10,(1/70,1/70),None),
                (10,15,(1/70,1/70),None), (15,20,(-1/50,1/50),None)]
        assert bool(segment(rows, profile, lambda a,b: 35)[0]) is expected
    rows[2] = (10,15,(1/70-1e-8,1/70),None)
    assert not segment(rows, profile, lambda a,b: 35)[0]


@pytest.mark.parametrize("style", ["straight", "jitter", "irregular"])
def test_straight_controls(style):
    chain = Chain([(i, .03*((i%3)-1) if style == "jitter" else 0)
                   for i in range(150) if style != "irregular" or i % 7 != 0])
    runs, spans = segment(cells(chain, Profile(), set()), Profile(), chain.deflection)
    assert not runs and any(reason is None for _, _, reason in spans)


def test_sparse_arc_and_duplicate():
    chain = Chain(arc(count=4))
    assert chain.curvature(30, 10, set())[1] in {"long_native_chord", "sparse_native_vertices"}
    with pytest.raises(ValueError):
        Chain([(0,0),(0,0)])


def test_s_curve_splits_direction():
    first = arc(count=180)
    last = first[-1]
    second = [(last[0]-20+20*cos(radians(i)), last[1]-20*sin(radians(i))) for i in range(1,181)]
    # Both halves have upward then downward signed tangent changes.
    chain = Chain(first + second)
    assert chain.deflection(0, chain.stations[179]) > 170
    assert chain.deflection(chain.stations[181], chain.length) < -170


def test_competing_chords_and_grade():
    row = (0, 0, 0, 20, ("0","no","no"), (0,0), (20,0))
    other = (1, 0, 0, 20, ("0","no","no"), (1,3), (18,3))
    assert ambiguity([row, other], 8, 40) == {0:{0}, 1:{0}}
    assert not ambiguity([row, (*other[:4], ("1","yes","no"), *other[5:])], 8, 40)


def test_native_junction_direction_and_coincident_nodes():
    doc = {"nodes": {"a":[0,0], "b":[1,0], "c":[2,0], "d":[1,1], "e":[1,0]},
           "ways": [{"id": str(i), "nodes": refs, "tags": {"highway":"primary", "name":"Main", "oneway":"yes"}}
                    for i, refs in enumerate([["a","b"],["b","c"],["b","d"],["e","c"]])]}
    _, edges, _ = topology(doc, [-1,-1,3,3])
    assert not any(len(chain)>1 for chain in chains(edges))
    doc["ways"] = doc["ways"][:2]
    _, edges, _ = topology(doc, [-1,-1,3,3])
    assert list(chains(edges)) == [[(0,1),(1,1)]]
    doc["ways"][1]["nodes"] = ["e","c"]
    _, edges, _ = topology(doc, [-1,-1,3,3])
    assert len(list(chains(edges))) == 2
    doc["ways"][1]["nodes"] = ["missing","c"]
    with pytest.raises(ValueError, match="Missing"):
        topology(doc, [-1,-1,3,3])


def test_osm_parsing_strips_private_metadata():
    doc = osm_document(b'<osm><node id="1" lon="78" lat="30" user="private"/><way id="2"><nd ref="1"/><tag k="highway" v="primary"/></way></osm>')
    assert doc == {"nodes":{"1":[78,30]}, "ways":[{"id":"2","nodes":["1"],"tags":{"highway":"primary"}}]}


def test_xml_extract_merge_checks_conflicts(tmp_path):
    xml = b'<osm><node id="1" lon="78" lat="30" user="private"/><node id="2" lon="78.01" lat="30"/><way id="3"><nd ref="1"/><nd ref="2"/><tag k="highway" v="primary"/><tag k="note" v="private"/></way></osm>'
    a, b = tmp_path/"a.osm", tmp_path/"b.osm"
    a.write_bytes(xml)
    b.write_bytes(xml)
    nodes, ways = from_xml([a,b], [77,29,79,31])
    assert len(nodes) == 2 and len(ways) == 1 and ways[0]["tags"] == {"highway":"primary"}
    b.write_bytes(xml.replace(b'78.01', b'78.02'))
    with pytest.raises(ValueError, match="shared node"):
        from_xml([a,b], [77,29,79,31])


def test_iou_assignment_split_merge_and_withheld():
    a, b, whole = ("A","road",1,0,10), ("B","road",1,10,20), ("W","road",1,0,20)
    assert score([whole],[b,a]) == {"matches":[("W","A")],"tp":1,"fp":1,"fn":0,"precision":.5,"recall":1,"withheld_mm":0}
    assert score([b,a],[whole])["matches"] == [("A","W")]
    assert score([whole],[])["fn"] == 1
    assert score([],[])["precision"] is None
    report = score([whole], [("outside","other",1,0,20)], labelled_scope=[("road",1,0,20)], withheld_mm=20)
    assert (report["fp"], report["fn"], report["withheld_mm"]) == (0,1,20)
    overlapping = [(f"{i:02d}","road",1,0,20) for i in range(17)]
    assert score([whole], overlapping)["matches"] == [("W","00")]


def test_boundary_partition_and_canonical_unicode():
    spans = [(0,20,None),(20,80,"study_boundary_support"),(80,100,None)]
    assert study_coverage(spans, [(10,90)]) == [
        (0,10,"outside_study"),(10,20,"assessed"),(20,80,"study_boundary_support"),
        (80,90,"assessed"),(90,100,"outside_study")]
    assert canonical({"e\u0301":1,"f":2}) == '{"f":2,"é":1}'.encode()
    with pytest.raises(ValueError, match="Colliding"):
        canonical({"e\u0301":1,"é":2})


@pytest.fixture
def source(tmp_path):
    inverse = pyproj.Transformer.from_crs(32644, 4326, always_xy=True)
    # A synthetic 30 m-radius semicircle near a UTM test origin, not a mapped road.
    points = [inverse.transform(500000+x, 3300000+y) for x,y in arc(30)]
    document = {"nodes": {str(i): point for i, point in enumerate(points)},
                "ways": [{"id":"arc","nodes":[str(i) for i in range(len(points))],
                          "tags":{"highway":"primary","name":"Analytic arc", "private":"SENTINEL"}}]}
    raw = canonical(document)
    (tmp_path/"roads.json").write_bytes(raw)
    region = {"schema":1,"id":"analytic-test","data_class":"synthetic_fixture",
              "bbox":[80.99,29.82,81.01,29.84],"halo_degrees":.003,"endpoints":["A","B"],
              "crs":"EPSG:32644","validity":{"kind":"dated_study_edition"},
              "source":{"namespace":"synthetic","version":"1","format":"topology_json","path":"roads.json",
                        "sha256":digest(raw),"license":"CC0-1.0","license_url":"https://creativecommons.org/publicdomain/zero/1.0/",
                        "locator":"analytic-circle","attribution":"Phadi Maps synthetic fixture"}}
    path = tmp_path/"region.json"
    path.write_bytes(canonical(region))
    return path, region


def read_json(path):
    return json.loads(path.read_bytes())


def test_golden_package_and_private_review(source, tmp_path):
    region, config = source
    output = tmp_path/"output"
    key, summary, stale = build(region, output)
    assert not stale
    manifest = read_json(output/key/"manifest.json")
    assert manifest.pop("package_id") == identity(manifest) == key
    for name, checksum in manifest["files"].items():
        raw = (output/key/name).read_bytes()
        assert digest(raw) == checksum and raw == canonical(json.loads(raw))
        assert b"SENTINEL" not in raw
    candidates = read_json(output/key/"candidates.geojson")["features"]
    assert len(candidates) == summary["candidates"] == 1
    props = candidates[0]["properties"]
    assert (props["start_mm"], props["end_mm"], props["sign"], props["kind"], props["data_class"]) == (
        17500,72500,1,"geometric_bend","synthetic_fixture")
    profile = read_json(output/key/"profile.json")
    if (profile["python"], profile["proj"]) == ("3.14.3", "9.5.1"):
        assert key == "5bced8f8ce789c4cae39cc8fe8b70dbbb8dac6f4502d39aa6c7ca8c147010bbb"
    assert build(region, output)[0] == key
    private = tmp_path/"private.json"
    private.write_bytes(canonical({props["id"]:{"action":"correct","operator":"SENTINEL","reason":"SENTINEL",
                                                 "start_mm":22500,"end_mm":67500}}))
    corrected, _, _ = build(region, output, private)
    new = read_json(output/corrected/"candidates.geojson")["features"][0]["properties"]
    assert (new["start_mm"], new["end_mm"]) == (22500,67500)
    assert new["id"] != props["id"]
    private.write_bytes(canonical({props["id"]:{"action":"exclude","operator":"SENTINEL","reason":"SENTINEL"}}))
    excluded, metrics, _ = build(region, output, private)
    assert excluded != key and metrics["candidates"] == 0
    assert build(region, output, private)[0] == excluded
    assert all(b"SENTINEL" not in p.read_bytes() for p in (output/excluded).iterdir())
    config["detector"] = {"entry_radius":55}
    region.write_bytes(canonical(config))
    assert build(region, output, private)[2] == [props["id"]]


def test_sparse_valid_output_and_unmanifested_files(source, tmp_path):
    region, config = source
    config["detector"] = {"windows":[2, 4], "step":5}
    road = tmp_path/"roads.json"
    document = read_json(road)
    document["ways"][0]["nodes"] = ["0","30","60","90","120","150","180"]
    raw = canonical(document)
    road.write_bytes(raw)
    config["source"]["sha256"] = digest(raw)
    region.write_bytes(canonical(config))
    key, quality, _ = build(region,tmp_path/"out")
    assert quality["assessed_mm"] == quality["candidates"] == 0
    assert quality["withheld_mm"] > 0
    (tmp_path/"out"/key/"private.json").write_text("private")
    with pytest.raises(ValueError, match="immutable"):
        build(region,tmp_path/"out")


def test_cli_failure_preserves_pointer(source, tmp_path):
    region, config = source
    output = tmp_path/"output"
    args = [sys.executable,"-m","regional_bends","build","--region",str(region),"--output",str(output)]
    assert subprocess.run(args, capture_output=True).returncode == 0
    pointer = (output/"current.json").read_bytes()
    config["source"]["sha256"] = "0"*64
    region.write_bytes(canonical(config))
    result = subprocess.run(args, capture_output=True)
    assert result.returncode == 1 and b"SHA-256" in result.stderr
    assert (output/"current.json").read_bytes() == pointer
