"""Metric centerline geometry and the versioned synthetic hairpin fixture."""

from bisect import bisect_right
from dataclasses import dataclass
from hashlib import sha256
import json
import math

Point = tuple[float, float]


def cumulative_distances(coordinates: tuple[Point, ...]) -> tuple[float, ...]:
    """Return cumulative Euclidean length at each vertex, starting at zero."""
    if len(coordinates) < 2:
        raise ValueError("A centerline needs at least two vertices")
    for point in coordinates:
        if len(point) != 2 or not all(math.isfinite(value) for value in point):
            raise ValueError("Each vertex needs finite east and north coordinates")

    distances = [0.0]
    for start, end in zip(coordinates, coordinates[1:]):
        next_distance = distances[-1] + math.dist(start, end)
        if not math.isfinite(next_distance) or next_distance <= distances[-1]:
            raise ValueError("Each edge must add a finite, positive distance")
        distances.append(next_distance)
    return tuple(distances)


@dataclass(frozen=True)
class BlindZone:
    zone_id: str
    entry_m: float
    exit_m: float

    def contains(self, station_m: float) -> bool:
        """Include both endpoints in the designated zone."""
        return self.entry_m <= station_m <= self.exit_m


@dataclass(frozen=True)
class RoadGeometry:
    coordinates: tuple[Point, ...]
    stations_m: tuple[float, ...]
    blind_zone: BlindZone
    route_id: str
    version: str
    map_error_m: float
    directions: tuple[int, ...] = (1, -1)
    units: str = "m"
    frame: str = "local_east_north"

    def __post_init__(self) -> None:
        cumulative_distances(self.coordinates)
        stations = self.stations_m
        if (
            len(stations) != len(self.coordinates)
            or stations[0] != 0
            or not all(math.isfinite(station) for station in stations)
            or any(end <= start for start, end in zip(stations, stations[1:]))
        ):
            raise ValueError("Stations must start at zero and increase at each vertex")
        zone = self.blind_zone
        if not 0 <= zone.entry_m < zone.exit_m <= self.length_m:
            raise ValueError("The blind zone must have positive length within the road")
        if not math.isfinite(self.map_error_m) or self.map_error_m < 0:
            raise ValueError("Map error allowance must be finite and nonnegative")

    @property
    def length_m(self) -> float:
        return self.stations_m[-1]

    def position_at(self, station_m: float) -> Point:
        """Interpolate on the polyline at a reference station in metres."""
        if not 0 <= station_m <= self.length_m:
            raise ValueError("Station must be within the road")
        if station_m == self.length_m:
            return self.coordinates[-1]
        index = bisect_right(self.stations_m, station_m) - 1
        start_m, end_m = self.stations_m[index:index + 2]
        start, end = self.coordinates[index:index + 2]
        fraction = (station_m - start_m) / (end_m - start_m)
        return (
            start[0] + fraction * (end[0] - start[0]),
            start[1] + fraction * (end[1] - start[1]),
        )

    @property
    def digest(self) -> str:
        """Identify geometry, reference stations and metadata for replay."""
        payload = {
            "coordinates": self.coordinates,
            "stations_m": self.stations_m,
            "zone": (self.blind_zone.zone_id, self.blind_zone.entry_m, self.blind_zone.exit_m),
            "route_id": self.route_id,
            "version": self.version,
            "map_error_m": self.map_error_m,
            "directions": self.directions,
            "units": self.units,
            "frame": self.frame,
        }
        encoded = json.dumps(payload, sort_keys=True, separators=(",", ":"), allow_nan=False)
        return sha256(encoded.encode("utf-8")).hexdigest()


def synthetic_hairpin() -> RoadGeometry:
    """Build the reviewed 30 m radius semicircle and its two 120 m arms."""
    radius_m = 30.0
    approach_m = 120
    arc_length_m = radius_m * math.pi
    # An even subdivision includes the apex and keeps reference spacing below 1 m.
    arc_edges = 2 * math.ceil(arc_length_m / 2)
    zone_exit_m = approach_m + arc_length_m
    coordinates = [(float(step - approach_m), 0.0) for step in range(approach_m + 1)]
    stations = [float(step) for step in range(approach_m + 1)]

    for step in range(1, arc_edges):
        fraction = step / arc_edges
        angle = math.pi * fraction
        coordinates.append((radius_m * math.sin(angle), radius_m * (1 - math.cos(angle))))
        stations.append(approach_m + arc_length_m * fraction)

    for step in range(approach_m + 1):
        coordinates.append((-float(step) if step else 0.0, 2 * radius_m))
        stations.append(zone_exit_m + step)

    return RoadGeometry(
        coordinates=tuple(coordinates),
        stations_m=tuple(stations),
        blind_zone=BlindZone("hairpin-blind-zone", float(approach_m), zone_exit_m),
        route_id="synthetic-hairpin",
        version="1",
        map_error_m=1.0,
    )
