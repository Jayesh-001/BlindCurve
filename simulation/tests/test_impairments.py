from simulation.geometry import synthetic_hairpin
from simulation.impairments import CausalStation, Impairment, deliveries, usable_station


def test_deterministic_loss_duplicates_reorder_and_outage_never_spool():
    frames = list(range(200, 4600, 200))
    config = Impairment(200, 120, .2, .5, .5, (1400, 2300))
    rows = deliveries(frames, config, 19)
    assert rows == deliveries(frames, config, 19)
    assert any(a[1] > b[1] for a, b in zip(rows, rows[1:]))
    assert len({seq for _, seq, _ in rows}) < len(rows)
    assert all(not (capture < 2300 and arrival >= 1400) for arrival, _, capture in rows)
    assert not deliveries(frames, Impairment(loss=1), 19)


def test_zero_width_outage_keeps_deliveries_and_high_latency_is_visible():
    assert deliveries([100, 200], Impairment(1100, 0, 0, 0, 0, (200, 200)), 1) == [
        (1200, 1, 100), (1300, 2, 200)]


def test_gps_accuracy_and_geometry_candidate_continuity():
    road = synthetic_hairpin()
    fix = road.position_at(80)
    assert usable_station((road,), fix, 4.49) is not None
    assert usable_station((road,), fix, 4.51) is None
    assert usable_station((road, road), fix, 1) is None
    tracker = CausalStation((road,))
    assert tracker.match(fix, 1, 1000) is not None
    assert tracker.match(road.position_at(280), 1, 1200) is None
    assert tracker.match(road.position_at(281), 1, 1400) is not None
    assert tracker.match(road.position_at(282), 1, 3500) is None
    assert tracker.match(road.position_at(283), 1, 3400) is None
