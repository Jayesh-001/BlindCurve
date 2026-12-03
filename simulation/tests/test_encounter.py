import csv
from pathlib import Path

import pytest

from simulation.encounter import Track, predict


with (Path(__file__).parents[1] / "scenarios" / "encounter-parity.csv").open() as fixture:
    CASES = list(csv.DictReader(fixture))


@pytest.mark.parametrize("row", CASES, ids=[row["case"] for row in CASES])
def test_encounter_parity(row):
    now = int(row["now"])
    ego = Track("fixture-v1", "main", float(row["ego_lo"]), float(row["ego_hi"]),
                10, 10, int(row["ego_direction"]), now, now, 3000)
    stopped = row["peer_quality"] == "STOPPED"
    speed = 0 if stopped else 10
    peer = Track("fixture-v1", row["peer_branch"], float(row["peer_lo"]), float(row["peer_hi"]),
                 speed, speed, int(row["peer_direction"]), int(row["peer_capture_lo"]),
                 int(row["peer_capture_hi"]), int(row["peer_expiry"]), row["peer_quality"].lower())
    result = predict(ego, peer, "fixture-v1", "main", 350, (120, 200), now)
    assert result.kind.upper() == row["expected"]
    if row["case"] == "opposing":
        # Independent solution to 100 + 10t + t² = 160 - 10t - t².
        assert result.time == pytest.approx((-10 + 220**0.5) / 2, abs=1e-8)
        assert result.station == pytest.approx(130)
        assert result.closing_speed == 20
        assert result.expires == 2001
    if row["case"] == "closed_exit":
        assert result.time == pytest.approx(1)
        assert result.station == pytest.approx(200)
    if row["case"] == "closed_horizon":
        assert result.time == pytest.approx(6)
        assert result.station == pytest.approx(146)
