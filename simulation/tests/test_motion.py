from dataclasses import replace
from pathlib import Path

import pytest

from simulation.geometry import synthetic_hairpin
from simulation.motion import (
    AccelerationChange, MotionSimulation, Scenario, SimulationClock, VehiclePlan, load_scenario,
)


@pytest.fixture
def road():
    return synthetic_hairpin()


def run(road, first, second=None, step=0.4):
    second = second or VehiclePlan("B", 200, 0, -1)
    return MotionSimulation(road, Scenario(SimulationClock(5, step), (first, second)))


def test_constant_speed_and_off_tick_truth(road):
    simulation = run(road, VehiclePlan("A", 20, 8, 1))
    state, _ = simulation.truth_at(1.25)
    assert (state.time_s, state.station_m, state.speed_mps, state.acceleration_mps2) == (
        1.25, 30, 8, 0,
    )


def test_independent_opposite_directions(road):
    simulation = run(road, VehiclePlan("A", 30, 7, 1), VehiclePlan("B", 260, 10, -1))
    first, second = simulation.truth_at(2)
    assert (first.station_m, first.direction) == (44, 1)
    assert (second.station_m, second.speed_mps, second.direction) == (240, 10, -1)


def test_acceleration_from_rest(road):
    state, _ = run(road, VehiclePlan("A", 20, 0, 1, 2)).truth_at(3)
    assert (state.station_m, state.speed_mps, state.acceleration_mps2) == (29, 6, 2)


def test_deceleration_in_reverse_station_direction(road):
    state, _ = run(road, VehiclePlan("A", 100, 10, -1, -2)).truth_at(2)
    assert (state.station_m, state.speed_mps, state.acceleration_mps2) == (84, 6, -2)


def test_braking_clamps_at_analytic_stop_without_reversal(road):
    simulation = run(road, VehiclePlan("A", 20, 6, 1, -3))
    for time in (2, 2.5, 5):
        state, _ = simulation.truth_at(time)
        assert (state.station_m, state.speed_mps, state.acceleration_mps2) == (26, 0, 0)


def test_stationary_vehicle_inside_bend(road):
    _, state = run(road, VehiclePlan("A", 20, 8, 1)).truth_at(5)
    assert (state.station_m, state.speed_mps, state.acceleration_mps2) == (200, 0, 0)


@pytest.mark.parametrize("direction", [1, -1])
def test_route_endpoint_stops_vehicle_even_after_later_command(road, direction):
    endpoint = road.length_m if direction == 1 else 0
    plan = VehiclePlan("A", endpoint - direction * 6, 6, direction,
                       changes=(AccelerationChange(2, 3),))
    simulation = run(road, plan)
    approaching, _ = simulation.truth_at(0.5)
    assert approaching.station_m == pytest.approx(endpoint - direction * 3)
    for time in (1, 1.5, 5):
        state, _ = simulation.truth_at(time)
        assert (state.station_m, state.speed_mps, state.acceleration_mps2) == (endpoint, 0, 0)


def test_schedule_is_continuous_and_independent_of_sampling_interval(road):
    plan = VehiclePlan("A", 20, 4, 1, -4, (AccelerationChange(1.25, 2),))
    coarse = run(road, plan, step=1)
    fine = run(road, plan, step=0.1)
    at_change, _ = coarse.truth_at(1.25)
    assert (at_change.station_m, at_change.speed_mps, at_change.acceleration_mps2) == (22, 0, 2)
    later, _ = coarse.truth_at(2.75)
    assert (later.station_m, later.speed_mps) == (24.25, 3)
    assert coarse.truth_at(2.75) == fine.truth_at(2.75)


def test_metric_units_and_cartesian_sample(road):
    # 36 km/h = 10 m/s, so a quarter second advances 2.5 m on the first arm.
    simulation = run(road, VehiclePlan("A", 20, 36 * 1000 / 3600, 1), step=0.25)
    pair = list(simulation.observations())[1]
    first = pair[0]
    assert (first.time_s, first.station_m, first.speed_mps, first.position_m) == (
        0.25, 22.5, 10, (-97.5, 0),
    )


def test_clock_includes_the_end_exactly_once():
    assert list(SimulationClock(0.3, 0.1).timestamps()) == [0, 0.1, 0.2, 0.3]
    assert list(SimulationClock(0.35, 0.1).timestamps()) == [0, 0.1, 0.2, 0.3, 0.35]
    assert list(SimulationClock(0, 0.1).timestamps()) == [0]


def test_json_scenario_replays_deterministically(road):
    path = Path(__file__).parents[1] / "scenarios" / "two_vehicles.json"
    simulation = MotionSimulation(road, load_scenario(path))
    replay = MotionSimulation(synthetic_hairpin(), load_scenario(path))
    samples = list(simulation.observations())
    assert samples == list(replay.observations())
    assert len(samples) == 81
    assert [(state.station_m, state.speed_mps) for state in simulation.truth_at(16)] == [
        (217.5, 12), (pytest.approx(305 - 121 - 121 / 6), 0),
    ]


def test_invalid_scenario_inputs(road, tmp_path):
    plan = VehiclePlan("A", 20, 2, 1)
    with pytest.raises(ValueError, match="distinct"):
        Scenario(SimulationClock(1, 1), (plan, plan))
    with pytest.raises(ValueError, match="permitted route"):
        run(road, replace(plan, station_m=road.length_m + 1))
    with pytest.raises(ValueError, match="positive"):
        SimulationClock(1, 0)
    with pytest.raises(ValueError, match="increasing"):
        replace(plan, changes=(AccelerationChange(2, 1), AccelerationChange(1, 0)))
    path = tmp_path / "invalid.json"
    path.write_text('{"duration_s": 1, "step_s": 1, "vehicles": []}', encoding="utf-8")
    with pytest.raises(ValueError, match="Invalid scenario"):
        load_scenario(path)
