# Phadi Maps simulation

Phase 1A provides one synthetic hairpin on a local east/north plane, measured in metres. Use Python 3.13 from the repository root. The geometry module uses the standard library. Matplotlib renders the static PNG and pytest runs the geometry suite.

```powershell
py -3.13 -m venv simulation/.venv313
.\simulation\.venv313\Scripts\python.exe -m pip install -r simulation/requirements.txt
.\simulation\.venv313\Scripts\python.exe -m pytest -q
.\simulation\.venv313\Scripts\python.exe -m simulation.plot_road
```

If the Windows launcher cannot locate Python 3.13, run the first command with the full path to its executable. The PNG defaults to `simulation/output/road.png`. Pass `--output path/to/road.png` to write it elsewhere.

## Geometry conventions

The 120 m approach arms meet a 30 m radius semicircle. Total reference length is 240 + 30π m and the inclusive blind zone is [120, 120 + 30π] m. Both route directions share the same station origin. The geometry version and SHA-256 digest identify the generated vertices, reference stations, zone and metadata.

`cumulative_distances` adds straight-line segment lengths between vertices. The fixture assigns analytic arc-length stations on the semicircle, so changing the density of sampled vertices leaves the bend entry, exit and path length fixed. `position_at` finds the two surrounding stations by binary search and interpolates linearly between their coordinates. On the arc, those coordinates lie on a chord. The accumulated chord length is slightly shorter than the analytic length.

The blind zone is a synthetic label and models neither real visibility nor terrain. The fixture is planar and has one centerline without lanes or elevation.

## Two-vehicle motion

From the repository root, generate a GIF with both vehicles on the existing road.

```powershell
.\simulation\.venv313\Scripts\python.exe -m simulation.demo_motion
```

Open `simulation/output/motion.gif`. Pass `--scenario path/to/scenario.json` or `--output path/to/motion.gif` to override the defaults. No additional packages are required.

The [example JSON](scenarios/two_vehicles.json) has a duration and sample step in seconds and exactly two distinct vehicle IDs. Each vehicle has an initial station in metres, nonnegative speed in m/s, direction (+1 for increasing station, −1 for decreasing), and optional initial acceleration in m/s². An optional ordered list of changes sets that vehicle's acceleration at absolute scenario times. Acceleration changes speed along the configured direction. A negative value brakes and clamps at zero speed, and a later positive value can restart travel. Reaching the outward route boundary stops the vehicle for the rest of the scenario.

`MotionSimulation.truth_at(t)` evaluates the continuous trajectory directly at any scenario time. On each constant-acceleration segment, speed follows `v = v0 + a*t` and displacement follows `d = v0*t + 0.5*a*t²`. Braking integrates only to the stopping instant. The direction sign converts displacement to station change. The sampled observations come from a separate clock and add east/north coordinates using Phase 1A interpolation. Changing the clock step changes the observations while the continuous trajectory stays the same. The clock includes the exact end time, even if the final sampling interval is shorter.

## Phase 4C resilience replay

With the signed bench requirements installed, run `python -m simulation.resilience_bench --seed 41`. Use `--latency-ms`, `--jitter-ms`, `--loss`, `--duplicate`, `--reorder`, `--outage START END`, `--accuracy`, `--missing` and `--peer-reset-ms` to vary impairments. These are application-level synthetic events. Nothing changes host networking. See [performance results](../docs/PERFORMANCE_RESULTS.md) for metrics and limitations.
