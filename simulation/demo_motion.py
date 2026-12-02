"""Render the two-vehicle scenario as a looping GIF."""

import argparse
from pathlib import Path

from simulation.geometry import synthetic_hairpin
from simulation.motion import MotionSimulation, load_scenario


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--scenario", type=Path,
                        default=Path(__file__).parent / "scenarios" / "two_vehicles.json")
    parser.add_argument("--output", type=Path, default=Path("simulation/output/motion.gif"))
    args = parser.parse_args()

    import matplotlib

    matplotlib.use("Agg")
    from matplotlib import pyplot as plt
    from matplotlib.animation import FuncAnimation, PillowWriter

    simulation = MotionSimulation(synthetic_hairpin(), load_scenario(args.scenario))
    road = simulation.road
    frames = list(simulation.observations())
    figure, axes = plt.subplots(figsize=(8, 4), layout="constrained")
    axes.plot(*zip(*road.coordinates), color="#546675", linewidth=3)
    zone_points = [point for station, point in zip(road.stations_m, road.coordinates)
                   if road.blind_zone.contains(station)]
    axes.plot(*zip(*zone_points), color="#c44724", linewidth=4, label="Synthetic blind zone")
    markers = [axes.plot([], [], "o", color=color, markersize=9, label=plan.vehicle_id)[0]
               for plan, color in zip(simulation.scenario.vehicles, ("#007ca3", "#155b31"))]
    axes.set(xlabel="East (m)", ylabel="North (m)", aspect="equal")
    axes.legend(loc="center left", frameon=False)
    title = axes.set_title("")

    def update(pair):
        for marker, observation in zip(markers, pair):
            east, north = observation.position_m
            marker.set_data([east], [north])
        title.set_text(f"BlindCurve  |  t = {pair[0].time_s:.2f} s")

    animation = FuncAnimation(figure, update, frames=frames, cache_frame_data=False)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    animation.save(args.output, writer=PillowWriter(fps=1 / simulation.scenario.clock.step_s),
                   dpi=100)
    plt.close(figure)
    print(f"Saved {args.output} ({len(frames)} frames)")


if __name__ == "__main__":
    main()
