from simulation.impairments import Impairment
from simulation.resilience_bench import run


def test_over_age_and_revocation_never_restore_peer_eligibility():
    stale = run(Impairment(1100, 0, 0, 0, 0, (0, 0)), 41, 1, 0)
    assert stale["peer_accepted"] == stale["eligible_watchdog_ticks"] == 0
    revoked = run(Impairment(0, 0, 0, 0, 0, (0, 0)), 41, 1, 0, peer_reset_ms=0)
    assert revoked["peer_accepted"] == revoked["eligible_watchdog_ticks"] == 0
    assert revoked["peer_rejected"] > 0


def test_missing_and_low_accuracy_fail_closed_without_clearance():
    lost = run(Impairment(), 41, 1, 1)
    assert lost["eligible_watchdog_ticks"] == 0
    noisy = run(Impairment(), 41, 8, 0)
    assert noisy["peer_accepted"] > 0
    assert noisy["eligible_watchdog_ticks"] == 0
