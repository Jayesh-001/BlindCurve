"""Save a static plot of the synthetic road with the blind zone highlighted."""

import argparse
from pathlib import Path

from simulation.geometry import synthetic_hairpin


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=Path("simulation/output/road.png"))
    args = parser.parse_args()
    import matplotlib

    matplotlib.use("Agg")
    from matplotlib import pyplot as plt

    road = synthetic_hairpin()
    zone = road.blind_zone
    figure, axes = plt.subplots(figsize=(8, 4), layout="constrained")
    axes.plot(*zip(*road.coordinates), color="#35536a", linewidth=3, label="Road centerline")
    zone_points = [
        point for station, point in zip(road.stations_m, road.coordinates)
        if zone.contains(station)
    ]
    axes.plot(*zip(*zone_points), color="#c44724", linewidth=4, label="Synthetic blind zone")
    for label, station in (("Entry", zone.entry_m), ("Exit", zone.exit_m)):
        east, north = road.position_at(station)
        axes.scatter(east, north, color="#c44724", zorder=3)
        axes.annotate(f"{label} · {station:.1f} m", (east, north), xytext=(-12, 0),
                      textcoords="offset points", ha="right", va="center",
                      bbox={"facecolor": "white", "edgecolor": "none", "alpha": 0.9})
    axes.set(title="BlindCurve synthetic hairpin", xlabel="East (m)", ylabel="North (m)",
             aspect="equal")
    axes.legend(loc="center left", frameon=False)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    figure.savefig(args.output, dpi=150)
    plt.close(figure)
    print(f"Saved {args.output}")


if __name__ == "__main__":
    main()
