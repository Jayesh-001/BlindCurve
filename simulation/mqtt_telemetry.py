"""Signed Phase 4A synthetic bench observations and a single-peer admission gate."""

import base64
from dataclasses import asdict, dataclass
import json
import re

from cryptography.exceptions import InvalidSignature
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey, Ed25519PublicKey

from simulation.geometry import synthetic_hairpin

MAX_PAYLOAD = 2048
MAX_AGE_MS = 1000
MAX_SOURCE_TTL_MS = 2000
MAX_CLOCK_ERROR_MS = 100
_MAX_TICK = 2**53 - 1
_ID = re.compile(r"[0-9a-f]{32}")
_BASE64URL = re.compile(r"[A-Za-z0-9_-]+")
_SIGNING_DOMAIN = b"BlindCurve synthetic bench MQTT v1\0"
_ROAD = synthetic_hairpin()
_GEOMETRY_DIGEST = _ROAD.digest


def _encode64(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode("ascii")


def _decode64(value: str) -> bytes:
    if type(value) is not str or not _BASE64URL.fullmatch(value):
        raise ValueError("Invalid base64url")
    decoded = base64.urlsafe_b64decode(value + "=" * (-len(value) % 4))
    if _encode64(decoded) != value:
        raise ValueError("Noncanonical base64url")
    return decoded


def _unique_object(pairs: list[tuple]) -> dict:
    result = {}
    for field, value in pairs:
        if field in result:
            raise ValueError("Duplicate JSON field")
        result[field] = value
    return result


def _invalid_number(_: str) -> None:
    raise ValueError("Only bounded integer JSON numbers are supported")


def _decode(raw: bytes) -> dict:
    value = json.loads(raw.decode("utf-8"), object_pairs_hook=_unique_object,
                       parse_float=_invalid_number, parse_constant=_invalid_number)
    if type(value) is not dict:
        raise ValueError("Expected a JSON object")
    return value


def _integer(value: int, lo: int, hi: int) -> bool:
    return type(value) is int and lo <= value <= hi


def observation_topic(scope: str, origin: str) -> str:
    if not _ID.fullmatch(scope) or not _ID.fullmatch(origin):
        raise ValueError("Invalid bench identity")
    return f"bc/v1/{scope}/{origin}"


@dataclass(frozen=True)
class Observation:
    version: int
    scope: str
    origin: str
    sequence: int
    capture_ms: int
    expires_ms: int
    mapping: int
    station_lo_mm: int
    station_hi_mm: int
    horizontal_uncertainty_mm: int
    direction: int | None
    speed_milli_mps: int | None
    route: str = _ROAD.route_id
    geometry_version: str = _ROAD.version
    geometry_digest: str = _GEOMETRY_DIGEST

    def valid(self, scope: str, origin: str) -> bool:
        return (
            _integer(self.version, 1, 1) and self.scope == scope and self.origin == origin
            and _integer(self.sequence, 1, _MAX_TICK)
            and _integer(self.capture_ms, 0, _MAX_TICK)
            and _integer(self.expires_ms, self.capture_ms + 1, min(_MAX_TICK, self.capture_ms + MAX_SOURCE_TTL_MS))
            and _integer(self.mapping, 1, _MAX_TICK)
            and self.route == _ROAD.route_id and self.geometry_version == _ROAD.version
            and self.geometry_digest == _GEOMETRY_DIGEST
            and _integer(self.station_lo_mm, 0, int(_ROAD.length_m * 1000))
            and _integer(self.station_hi_mm, self.station_lo_mm, int(_ROAD.length_m * 1000))
            and _integer(self.horizontal_uncertainty_mm, 1, 100_000)
            and (self.direction is None or (_integer(self.direction, -1, 1) and self.direction != 0))
            and (self.speed_milli_mps is None or _integer(self.speed_milli_mps, 0, 70_000))
        )


@dataclass(frozen=True)
class ClockMapping:
    """Trusted synthetic interval already provisioned for this sender and scope."""

    version: int
    offset_lo_ms: int
    offset_hi_ms: int
    expires_local_ms: int

    def current(self, sample: Observation, now_ms: int, authority_end_ms: int) -> bool:
        if (sample.mapping != self.version or not _integer(now_ms, 0, _MAX_TICK)
                or self.offset_hi_ms < self.offset_lo_ms
                or self.offset_hi_ms - self.offset_lo_ms > 2 * MAX_CLOCK_ERROR_MS):
            return False
        earliest_capture = sample.capture_ms + self.offset_lo_ms
        return (earliest_capture <= now_ms
                and now_ms - earliest_capture <= MAX_AGE_MS
                and now_ms < min(authority_end_ms, self.expires_local_ms,
                                 sample.expires_ms + self.offset_lo_ms))


def signed_observation(sample: Observation, key: Ed25519PrivateKey) -> bytes:
    body = json.dumps(asdict(sample), separators=(",", ":"), sort_keys=True).encode("ascii")
    signature = key.sign(_SIGNING_DOMAIN + body)
    return json.dumps({"body": _encode64(body), "signature": _encode64(signature)},
                      separators=(",", ":")).encode("ascii")


class PeerEvidence:
    """One run-loop owns this gate. Reconnect preserves both high-water marks."""

    def __init__(self, scope: str, local_origin: str, peer_origin: str, peer_key: Ed25519PublicKey,
                 mapping: ClockMapping, authority_end_ms: int):
        if local_origin == peer_origin:
            raise ValueError("Self is not an authorized peer")
        observation_topic(scope, local_origin)
        self.topic = observation_topic(scope, peer_origin)
        self._scope = scope
        self._peer = peer_origin
        self._key = peer_key
        self._mapping = mapping
        self._authority_end_ms = authority_end_ms
        self._sample = None
        self._sequence = 0
        self._capture_ms = -1
        self._last_now_ms = -1
        self._retired = False

    def _current(self, now_ms: int) -> bool:
        if not _integer(now_ms, 0, _MAX_TICK) or now_ms < self._last_now_ms:
            self.retire()
        if self._retired:
            return False
        self._last_now_ms = now_ms
        if now_ms >= min(self._authority_end_ms, self._mapping.expires_local_ms):
            self.retire()
        return not self._retired

    def accept(self, topic: str, payload: bytes, now_ms: int) -> bool:
        if not self._current(now_ms) or topic != self.topic or not 0 < len(payload) <= MAX_PAYLOAD:
            return False
        try:
            envelope = _decode(payload)
            if envelope.keys() != {"body", "signature"}:
                return False
            body = _decode64(envelope["body"])
            self._key.verify(_decode64(envelope["signature"]), _SIGNING_DOMAIN + body)
            values = _decode(body)
            if values.keys() != Observation.__dataclass_fields__.keys():
                return False
            sample = Observation(**values)
        except (ValueError, TypeError, RecursionError, InvalidSignature):
            return False
        if (not sample.valid(self._scope, self._peer)
                or not self._mapping.current(sample, now_ms, self._authority_end_ms)
                or sample.sequence <= self._sequence or sample.capture_ms <= self._capture_ms):
            return False
        self._sequence = sample.sequence
        self._capture_ms = sample.capture_ms
        self._sample = sample
        return True

    def current(self, now_ms: int) -> Observation | None:
        if (self._current(now_ms) and self._sample is not None
                and self._mapping.current(self._sample, now_ms, self._authority_end_ms)):
            return self._sample
        self._sample = None
        return None

    def current_window(self, now_ms: int):
        """Return the admitted sample with its trusted receiver-local time bounds."""
        sample = self.current(now_ms)
        if sample is None:
            return None
        return (sample, sample.capture_ms + self._mapping.offset_lo_ms,
                sample.capture_ms + self._mapping.offset_hi_ms,
                min(self._authority_end_ms, self._mapping.expires_local_ms,
                    sample.expires_ms + self._mapping.offset_lo_ms))

    def disconnected(self) -> None:
        self._sample = None

    def retire(self) -> None:
        self._retired = True
        self.disconnected()
