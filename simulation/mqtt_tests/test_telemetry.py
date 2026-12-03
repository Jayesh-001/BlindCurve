from dataclasses import replace

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
import pytest

from simulation.mqtt_telemetry import ClockMapping, Observation, PeerEvidence, signed_observation

SCOPE, OWN, PEER = "a" * 32, "b" * 32, "c" * 32
KEY = Ed25519PrivateKey.from_private_bytes(bytes(range(32)))
SAMPLE = Observation(1, SCOPE, PEER, 1, 500, 2000, 1, 1000, 2000, 1000, -1, 9000)


def gate(mapping=ClockMapping(1, -10, 10, 4000), authority_end=3000):
    return PeerEvidence(SCOPE, OWN, PEER, KEY.public_key(), mapping, authority_end)


@pytest.mark.parametrize("changes", [
    {"version": 2}, {"version": True}, {"origin": OWN}, {"scope": "d" * 32},
    {"sequence": 2**53}, {"capture_ms": -1}, {"expires_ms": 500}, {"mapping": 2},
    {"station_hi_mm": 999}, {"station_lo_mm": 1.5}, {"horizontal_uncertainty_mm": 0},
    {"speed_milli_mps": float("nan")}, {"direction": 0}, {"geometry_digest": "f" * 64},
    {"geometry_version": "other"}, {"route": "live"},
])
def test_invalid_fields_do_not_advance_replay_state(changes):
    evidence = gate()
    assert not evidence.accept(evidence.topic, signed_observation(replace(SAMPLE, **changes), KEY), 550)
    assert evidence.accept(evidence.topic, signed_observation(SAMPLE, KEY), 551)


@pytest.mark.parametrize("payload", [b"{", b"\xff", b"x" * 2049,
    b'{"body":"bad","body":"bad","signature":"bad"}', b'{"body":null,"signature":42}'])
def test_invalid_envelopes_are_rejected(payload):
    evidence = gate()
    assert not evidence.accept(evidence.topic, payload, 550)


def test_counterpart_topic_and_signature_are_both_required():
    evidence = gate()
    assert not evidence.accept(f"bc/v1/{SCOPE}/{OWN}", signed_observation(SAMPLE, KEY), 550)
    assert not evidence.accept(evidence.topic, signed_observation(SAMPLE, Ed25519PrivateKey.generate()), 550)
    assert evidence.accept(evidence.topic, signed_observation(SAMPLE, KEY), 550)


def test_reconnect_drops_current_evidence_and_preserves_both_high_water_marks():
    evidence = gate()
    first = signed_observation(SAMPLE, KEY)
    assert evidence.accept(evidence.topic, first, 550)
    evidence.disconnected()
    assert evidence.current(551) is None
    assert not evidence.accept(evidence.topic, first, 552)
    assert not evidence.accept(evidence.topic, signed_observation(replace(SAMPLE, sequence=2), KEY), 553)
    assert not evidence.accept(evidence.topic, signed_observation(replace(SAMPLE, capture_ms=540), KEY), 554)
    fresh = replace(SAMPLE, sequence=2, capture_ms=541)
    assert evidence.accept(evidence.topic, signed_observation(fresh, KEY), 555)
    assert evidence.current(555) == fresh


def test_age_is_recomputed_from_original_interval_at_every_use():
    evidence = gate()
    assert evidence.accept(evidence.topic, signed_observation(SAMPLE, KEY), 550)
    assert evidence.current(1490) == SAMPLE
    assert evidence.current(1491) is None
    assert not evidence.accept(evidence.topic, signed_observation(replace(SAMPLE, sequence=2), KEY), 1491)


@pytest.mark.parametrize("mapping, now", [(ClockMapping(1, -101, 100, 4000), 550),
    (ClockMapping(1, 50, 40, 4000), 550), (ClockMapping(1, -10, 10, 540), 540),
    (ClockMapping(1, 20, 30, 4000), 510)])
def test_unusable_clock_bound_or_future_fix(mapping, now):
    evidence = gate(mapping)
    assert not evidence.accept(evidence.topic, signed_observation(SAMPLE, KEY), now)


def test_earliest_deadline_and_clock_reset_retire_evidence():
    evidence = gate(authority_end=650)
    assert evidence.accept(evidence.topic, signed_observation(SAMPLE, KEY), 550)
    assert evidence.current(649) == SAMPLE
    assert evidence.current(650) is None
    assert evidence.current(549) is None
    evidence = gate()
    assert evidence.accept(evidence.topic, signed_observation(SAMPLE, KEY), 550)
    assert evidence.current(549) is None
    assert not evidence.accept(evidence.topic, signed_observation(replace(SAMPLE, sequence=2, capture_ms=501), KEY), 551)


def test_signed_source_expiry_and_explicit_revocation_clear_evidence():
    evidence = gate()
    sample = replace(SAMPLE, expires_ms=650, direction=None, speed_milli_mps=None)
    assert evidence.accept(evidence.topic, signed_observation(sample, KEY), 550)
    assert evidence.current(639) == sample
    assert evidence.current(640) is None
    evidence.retire()
    assert not evidence.accept(evidence.topic, signed_observation(replace(SAMPLE, sequence=2, capture_ms=551), KEY), 650)
