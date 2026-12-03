from dataclasses import replace

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from simulation.encounter import Track, predict
from simulation.encounter_bench import SignedBenchPeer
from simulation.geometry import synthetic_hairpin
from simulation.mqtt_telemetry import ClockMapping, Observation, PeerEvidence, signed_observation


def test_only_fresh_signed_chronology_qualifies_synthetic_peer():
    key = Ed25519PrivateKey.generate()
    evidence = PeerEvidence("a" * 32, "b" * 32, "c" * 32, key.public_key(),
                            ClockMapping(1, 0, 0, 5000), 5000)
    adapter = SignedBenchPeer(evidence)
    first = Observation(1, "a" * 32, "c" * 32, 1, 1000, 2500, 1,
                        169000, 171000, 1000, -1, 10000)
    second = replace(first, sequence=2, capture_ms=1900, expires_ms=3400,
                     station_lo_mm=160000, station_hi_mm=162000)
    assert adapter.accept(evidence.topic, signed_observation(first, key), 1000)
    assert adapter.track(1000) is None
    assert not adapter.accept(evidence.topic, signed_observation(second, Ed25519PrivateKey.generate()), 1900)
    assert adapter.accept(evidence.topic, signed_observation(second, key), 1900)
    peer = adapter.track(1900)
    road = synthetic_hairpin()
    ego = Track(road.digest, road.route_id, 100, 100, 10, 10, 1, 1900, 1900, 2901)
    assert predict(ego, peer, road.digest, road.route_id, road.length_m,
                   (road.blind_zone.entry_m, road.blind_zone.exit_m), 1900).kind == "oncoming"
    assert not adapter.accept(evidence.topic, signed_observation(second, key), 2000)
    assert adapter.track(2901) is None
    adapter.disconnected()
    assert adapter.track(2902) is None
    assert not adapter.accept(evidence.topic, signed_observation(second, key), 2902)

def test_shared_android_wire_fixture_matches_python_admission():
    from pathlib import Path

    fixture = (Path(__file__).parents[1] / "scenarios" / "signed-encounter" / "phase4b-wire.txt")
    lines = fixture.read_text(encoding="ascii").splitlines()
    key = Ed25519PrivateKey.from_private_bytes(bytes(range(32))).public_key()
    assert key.public_bytes_raw().hex() == lines[0]
    evidence = PeerEvidence("a"*32, "b"*32, "c"*32, key, ClockMapping(1, 0, 0, 5000), 5000)
    adapter = SignedBenchPeer(evidence)
    assert adapter.accept(evidence.topic, lines[7].encode(), 1000)
    assert adapter.accept(evidence.topic, lines[8].encode(), 1900)
    assert adapter.track(1900) is not None
    assert adapter.accept(evidence.topic, lines[9].encode(), 2100)
    assert adapter.track(2100) is None

def test_braking_to_stop_or_direction_reversal_withdraws_current_moving_evidence():
    from pathlib import Path

    path = Path(__file__).parents[1] / "scenarios" / "signed-encounter" / "phase4b-wire.txt"
    lines = path.read_bytes().splitlines()
    key = Ed25519PrivateKey.from_private_bytes(bytes(range(32))).public_key()
    for changed in lines[10:12]:
        gate = PeerEvidence("a"*32, "b"*32, "c"*32, key, ClockMapping(1, 0, 0, 5000), 5000)
        peer = SignedBenchPeer(gate)
        assert peer.accept(gate.topic, lines[7], 1000)
        assert peer.accept(gate.topic, lines[8], 1900)
        assert peer.track(1900) is not None
        assert peer.accept(gate.topic, changed, 2100)
        assert peer.track(2100) is None
