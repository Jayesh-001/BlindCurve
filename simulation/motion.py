"""Deterministic, piecewise constant-acceleration truth on one road."""

from dataclasses import dataclass
from decimal import Decimal
import json
import math
from collections.abc import Iterator
from pathlib import Path

from simulation.geometry import Point, RoadGeometry


def _finite(value: float) -> bool:
    return type(value) in (int, float) and math.isfinite(value)


@dataclass(frozen=True)
class AccelerationChange:
    time_s: float
    acceleration_mps2: float

    def __post_init__(self) -> None:
        if not _finite(self.time_s) or self.time_s <= 0:
            raise ValueError("Acceleration change times must be finite and positive")
        if not _finite(self.acceleration_mps2):
            raise ValueError("Acceleration must be finite")


@dataclass(frozen=True)
class VehiclePlan:
    vehicle_id: str
    station_m: float
    speed_mps: float
    direction: int
    acceleration_mps2: float = 0.0
    changes: tuple[AccelerationChange, ...] = ()

    def __post_init__(self) -> None:
        if not isinstance(self.vehicle_id, str) or not self.vehicle_id.strip():
            raise ValueError("Vehicle ID must be a nonempty string")
        if type(self.direction) is not int or self.direction not in (-1, 1):
            raise ValueError("Direction must be +1 or -1")
        if not _finite(self.station_m) or self.station_m < 0:
            raise ValueError("Initial station must be finite and nonnegative")
        if not _finite(self.speed_mps) or self.speed_mps < 0:
            raise ValueError("Initial speed must be finite and nonnegative")
        if not _finite(self.acceleration_mps2):
            raise ValueError("Acceleration must be finite")
        times = (0.0, *(change.time_s for change in self.changes))
        if any(next_time <= time for time, next_time in zip(times, times[1:])):
            raise ValueError("Acceleration changes must be in increasing time order")


@dataclass(frozen=True)
class SimulationClock:
    duration_s: float
    step_s: float

    def __post_init__(self) -> None:
        if not _finite(self.duration_s) or self.duration_s < 0:
            raise ValueError("Duration must be finite and nonnegative")
        if not _finite(self.step_s) or self.step_s <= 0:
            raise ValueError("Time step must be finite and positive")

    def timestamps(self) -> Iterator[float]:
        """Use indexed decimal steps and include the exact scenario end once."""
        duration = Decimal(str(self.duration_s))
        step = Decimal(str(self.step_s))
        for tick in range(math.ceil(duration / step)):
            yield float(tick * step)
        yield float(duration)


@dataclass(frozen=True)
class Scenario:
    clock: SimulationClock
    vehicles: tuple[VehiclePlan, VehiclePlan]

    def __post_init__(self) -> None:
        if len(self.vehicles) != 2 or self.vehicles[0].vehicle_id == self.vehicles[1].vehicle_id:
            raise ValueError("A scenario requires two distinct vehicle IDs")
        if any(change.time_s > self.clock.duration_s
               for plan in self.vehicles for change in plan.changes):
            raise ValueError("Acceleration changes must fall within the simulation")


def load_scenario(path: Path) -> Scenario:
    """Read a scenario with seconds, metres, m/s and m/s² as base units."""
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        clock = SimulationClock(data["duration_s"], data["step_s"])
        plans = []
        for vehicle in data["vehicles"]:
            fields = dict(vehicle)
            changes = tuple(AccelerationChange(**item) for item in fields.pop("changes", []))
            plans.append(VehiclePlan(**fields, changes=changes))
        return Scenario(clock, tuple(plans))
    except (KeyError, TypeError, ValueError) as error:
        raise ValueError(f"Invalid scenario in {path}: {error}") from error


@dataclass(frozen=True)
class VehicleState:
    vehicle_id: str
    time_s: float
    station_m: float
    speed_mps: float
    direction: int
    acceleration_mps2: float


@dataclass(frozen=True)
class Observation:
    """An exact, timestamped sample of truth in Phase 1B."""

    vehicle_id: str
    time_s: float
    station_m: float
    speed_mps: float
    direction: int
    position_m: Point


def _advance(speed: float, acceleration: float, elapsed: float) -> tuple[float, float]:
    # Integrate only until zero speed. Subsequent braking cannot reverse travel.
    if acceleration < 0 and elapsed >= speed / -acceleration:
        return 0.5 * speed * (speed / -acceleration), 0.0
    final_speed = max(0.0, speed + acceleration * elapsed)
    return (0.5 * speed + 0.5 * final_speed) * elapsed, final_speed


@dataclass(frozen=True)
class MotionSimulation:
    road: RoadGeometry
    scenario: Scenario

    def __post_init__(self) -> None:
        for plan in self.scenario.vehicles:
            if plan.station_m > self.road.length_m or plan.direction not in self.road.directions:
                raise ValueError(f"Initial state is outside the permitted route for {plan.vehicle_id}")

    def truth_at(self, time_s: float) -> tuple[VehicleState, VehicleState]:
        """Evaluate continuous truth without reference to the sample clock."""
        if not _finite(time_s) or not 0 <= time_s <= self.scenario.clock.duration_s:
            raise ValueError("Truth time is outside the simulation")
        first, second = self.scenario.vehicles
        return self._vehicle_at(first, time_s), self._vehicle_at(second, time_s)

    def _vehicle_at(self, plan: VehiclePlan, time_s: float) -> VehicleState:
        station, speed = plan.station_m, plan.speed_mps
        acceleration, start_time = plan.acceleration_mps2, 0.0
        endpoint = self.road.length_m if plan.direction == 1 else 0.0
        for change in plan.changes:
            if change.time_s > time_s:
                break
            distance, speed = _advance(speed, acceleration, change.time_s - start_time)
            station += plan.direction * distance
            if plan.direction * (endpoint - station) <= 0:
                return VehicleState(plan.vehicle_id, time_s, endpoint, 0.0, plan.direction, 0.0)
            start_time, acceleration = change.time_s, change.acceleration_mps2

        distance, speed = _advance(speed, acceleration, time_s - start_time)
        station += plan.direction * distance
        # All travel is monotone for a fixed direction, so reaching the outward
        # endpoint is absorbing even when a later command requests acceleration.
        if plan.direction * (endpoint - station) <= 0:
            station, speed, acceleration = endpoint, 0.0, 0.0
        elif speed == 0 and acceleration < 0:
            acceleration = 0.0
        return VehicleState(plan.vehicle_id, time_s, station, speed, plan.direction, acceleration)

    def observations(self) -> Iterator[tuple[Observation, Observation]]:
        """Sample truth on clock ticks and project each sample onto the road."""
        for timestamp in self.scenario.clock.timestamps():
            first, second = self.truth_at(timestamp)
            yield self._observation(first), self._observation(second)

    def _observation(self, state: VehicleState) -> Observation:
        return Observation(state.vehicle_id, state.time_s, state.station_m, state.speed_mps,
                           state.direction, self.road.position_at(state.station_m))
