"""Export the existing analytic hairpin for Android's debug-only warning demo."""
import hashlib
import json
from pathlib import Path

from simulation.geometry import synthetic_hairpin


def export() -> None:
    road = synthetic_hairpin()
    payload = {
        "schema": 1,
        "source": "SYNTHETIC_DEMO",
        "provenance": "simulation.geometry.synthetic_hairpin; analytic restricted-sight fixture",
        "source_digest": road.digest,
        "roads": [{
            "id": road.route_id,
            "version": road.version,
            "origin": [0.0, 0.0],
            "map_error_m": road.map_error_m,
            "vertices_en_station_m": [
                [east, north, station]
                for (east, north), station in zip(road.coordinates, road.stations_m)
            ],
        }],
        "turns": [{
            "road_id": road.route_id,
            "road_version": road.version,
            "zone_id": road.blind_zone.zone_id,
            "entry_m": road.blind_zone.entry_m,
            "exit_m": road.blind_zone.exit_m,
            "directions": list(road.directions),
        }],
    }
    root = Path(__file__).resolve().parents[1]
    target = root / "android/app/src/debug/assets/blindcurve/synthetic-hairpin.json"
    target.parent.mkdir(parents=True, exist_ok=True)
    encoded = (json.dumps(payload, separators=(",", ":"), allow_nan=False) + "\n").encode()
    target.write_bytes(encoded)
    target.with_suffix(".sha256").write_bytes((hashlib.sha256(encoded).hexdigest() + "\n").encode())


if __name__ == "__main__":
    export()
