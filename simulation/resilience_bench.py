"""Run a seeded synthetic wire and GPS impairment experiment, with local CPU timings."""
import argparse
from base64 import urlsafe_b64decode
from collections import defaultdict, deque
from dataclasses import asdict
from dataclasses import replace
import json
from math import ceil, floor
from pathlib import Path
from random import Random
from statistics import median
from time import perf_counter_ns

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey

from simulation.encounter import predict
from simulation.encounter_bench import SignedBenchPeer
from simulation.geometry import synthetic_hairpin
from simulation.impairments import CausalStation, Impairment, deliveries, noisy_fix
from simulation.motion import MotionSimulation, load_scenario
from simulation.mqtt_telemetry import ClockMapping, Observation, PeerEvidence, signed_observation


def summary(values):
    if not values:
        return {"n": 0}
    sorted_values = sorted(values)
    def percentile(percent):
        return sorted_values[(len(sorted_values) * percent + 99) // 100 - 1]
    return dict(n=len(values), median=median(values), p95=percentile(95), p99=percentile(99), max=max(values))


def run(config, seed, accuracy, missing, peer_reset_ms=None):
    if not 0 <= missing <= 1 or not 0 <= accuracy <= 100:
        raise ValueError("Invalid synthetic GPS parameters")
    metrics = defaultdict(list)
    road = synthetic_hairpin()
    geometry_digest = road.digest
    motion = MotionSimulation(road, load_scenario(Path(__file__).parent / "scenarios/two_vehicles.json"))
    key = Ed25519PrivateKey.from_private_bytes(bytes(range(32)))
    scope, a, b = "a"*32, "b"*32, "c"*32
    offsets = (71, -93)

    def adapter(origin, peer, offset):
        return SignedBenchPeer(PeerEvidence(scope, origin, peer, key.public_key(),
                                           ClockMapping(1, -offset-8, -offset+8, 15000), 15000))

    feeds = [adapter(b, a, offsets[0]), adapter(a, b, offsets[1])]
    samples = [{}, {}]
    rows = []
    gps = [Random(seed + 1), Random(seed + 2)]
    clocks = [Random(seed + 3), Random(seed + 4)]
    next_times = [200, 250]
    for index, rng in enumerate(gps):
        history, bias = deque(maxlen=16), (0., 0.)
        matcher = CausalStation((road,))
        now = next_times[index]
        while now < 11500:
            x = motion.truth_at(now / 1000)[index]
            fix, bias = noisy_fix(road, x.station_m, accuracy, rng, bias)
            if rng.random() >= missing:
                match = matcher.match(fix, accuracy, now)
                if match is not None:
                    _, lo, hi = match
                    old = next((prior for prior in history if 800 <= now-prior[0] <= 2000), None)
                    direction = None if old is None else (1 if lo-old[2] > .5 else -1 if hi-old[1] < -.5 else None)
                    history.append((now, lo, hi))
                else:
                    history.clear()
                    lo = hi = 0
                    direction = None
                source_tick = now + offsets[index] - clocks[index].randint(0, 8)
                lo_mm, hi_mm = floor(lo*1000), ceil(hi*1000)
                if hi_mm > floor(road.length_m*1000) or hi_mm-lo_mm > 24000:
                    lo_mm = hi_mm = 0
                    direction = None
                sample = Observation(1, scope, (a,b)[index], len(samples[index])+1, source_tick, source_tick+1500, 1,
                                     lo_mm, hi_mm, max(1, round(accuracy*1000)), direction, None)
                before = perf_counter_ns()
                json.dumps(asdict(sample), separators=(",", ":"), sort_keys=True)
                metrics["body_serialize_us"].append((perf_counter_ns()-before)/1000)
                before = perf_counter_ns()
                wire = signed_observation(sample, key)
                metrics["serialize_and_sign_us"].append((perf_counter_ns()-before)/1000)
                before = perf_counter_ns()
                envelope = json.loads(wire)
                body = urlsafe_b64decode(envelope["body"] + "=" * (-len(envelope["body"]) % 4))
                signature = urlsafe_b64decode(envelope["signature"] + "==")
                json.loads(body)
                metrics["decode_body_us"].append((perf_counter_ns()-before)/1000)
                public_key = key.public_key()
                before = perf_counter_ns()
                public_key.verify(signature, b"BlindCurve synthetic bench MQTT v1\0" + body)
                metrics["signature_verify_us"].append((perf_counter_ns()-before)/1000)
                samples[index][now] = wire
            now += rng.randint(190, 300)
    rows.extend((t, 1, t) for t in samples[0])
    rows.extend((arrival, 2, capture) for arrival, _, capture in deliveries(samples[1], config, seed))
    down, up = config.outage
    if down < up:
        rows.append((down, 0, 0))
    if peer_reset_ms is not None:
        rows.append((peer_reset_ms, -1, 0))
    rows.extend((t, 3, 0) for t in range(0, 13001, 50))
    accepted = rejected = unknown = eligible = 0
    resumed = False
    recovered_track = False
    was_eligible = False
    expiry_deadline = None
    for now, event, capture in sorted(rows):
        if event == -1:
            feeds[1].retire()
        if event == 0:
            feeds[1].disconnected()
        if event in (1, 2):
            index = event-1
            before = perf_counter_ns()
            valid = feeds[index].accept(f"bc/v1/{scope}/{(a,b)[index]}", samples[index][capture], now)
            metrics["decode_verify_admit_us"].append((perf_counter_ns()-before)/1000)
            if event == 2:
                metrics["simulated_delivery_ms"].append(now-capture)
                accepted += int(valid)
                rejected += int(not valid)
                if valid and not resumed and capture >= up > down:
                    metrics["simulated_recovery_to_admission_ms"].append(now-up)
                    resumed = True
        before = perf_counter_ns()
        ego, peer = (feed.track(now) for feed in feeds)
        result = predict(ego, peer, geometry_digest, road.route_id, road.length_m,
                         (road.blind_zone.entry_m, road.blind_zone.exit_m), now)
        metrics["track_and_predict_us"].append((perf_counter_ns()-before)/1000)
        if peer is not None and not recovered_track and now >= up > down:
            metrics["simulated_recovery_to_track_ms"].append(now-up)
            recovered_track = True
        if event == 3:
            eligible += result.kind in ("oncoming", "stopped")
            unknown += result.kind == "unknown"
            if peer is not None:
                expiry_deadline = min(peer.expires, peer.capture_lo + 1001)
            elif expiry_deadline is not None:
                if now >= expiry_deadline:
                    metrics["simulated_expiry_observation_lag_ms"].append(now-expiry_deadline)
                expiry_deadline = None
        if event == 2 and valid and result.kind == "oncoming" and not was_eligible:
            metrics["simulated_capture_to_eligibility_ms"].append(now-capture)
        was_eligible = result.kind == "oncoming"
    return {"seed": seed, "peer_accepted": accepted, "peer_rejected": rejected,
            "unknown_watchdog_ticks": unknown, "eligible_watchdog_ticks": eligible,
            "metrics": {name: summary(v) for name, v in metrics.items()}}


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--seed", type=int, default=41)
    p.add_argument("--latency-ms", type=int, default=100)
    p.add_argument("--jitter-ms", type=int, default=50)
    p.add_argument("--loss", type=float, default=.1)
    p.add_argument("--duplicate", type=float, default=.1)
    p.add_argument("--reorder", type=float, default=.1)
    p.add_argument("--outage", nargs=2, type=int, default=(2800,3700))
    p.add_argument("--accuracy", type=float, default=1)
    p.add_argument("--missing", type=float, default=.1)
    p.add_argument("--peer-reset-ms", type=int)
    args = p.parse_args()
    config = Impairment(args.latency_ms, args.jitter_ms, args.loss, args.duplicate, args.reorder, tuple(args.outage))
    print(json.dumps(run(config, args.seed, args.accuracy, args.missing, args.peer_reset_ms), indent=2))


if __name__ == "__main__":
    main()
