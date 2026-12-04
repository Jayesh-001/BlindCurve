# Dehradun–Mussoorie regional bend pilot

4 December 2026 · Software verified · Regional geometry acceptance open

Four OpenStreetMap map API extracts captured on 3 December UTC were merged. Duplicate nodes and ways had to agree. The preparation step stripped contributor attributes and preserved native references, coordinates and relevant way tags. The study rectangle is west 78.035, south 30.347, east 78.115, north 30.465. An additional 0.017-degree halo retains competing roads. The named endpoints are Rajpur and Library Chowk. The output is a rectangle-wide inventory with no selected itinerary.

| Measure | Observed value |
|---|---:|
| Native edges / chains in retained source and halo | 8,915 / 8,897 |
| Native chords in retained source and halo | 75,730 |
| Native gap median / 95th percentile / max | 8.147 m / 47.612 m / 366.486 m |
| In-study native length | 603.336 km |
| Assessed | 25.770 km, 4.27% of in-study length |
| Withheld | 577.566 km |
| Outside-study length kept for context | 469.684 km |
| Geometric bend candidates | 397, including 63 hairpin-like intervals |
| Preparation | 2.229 s from local XML |
| Build / identical rebuild | 6.300 s / 6.016 s on the Windows runner |

Withheld length by first recorded reason was 331.647 km sparse native vertices, 130.290 km long native chord, 78.909 km chain boundary, 29.126 km on ineligible road classes or directions, 7.570 km ambiguous branches and 0.025 km study boundary support. Categories are mutually exclusive. A span can have other defects beyond its recorded reason. Road counts include retained competing ways and cannot establish complete competing-road coverage.

For sensitivity, keep both way endpoints and all referenced junction nodes, then keep every even-indexed native node and remove the other non-shared ones. Run the same detector and region settings against the modified topology. This temporary experiment retained 41,547 chords and increased the p95 gap to 72.630 m. It assessed 1.390 km and returned 19 candidates in 3.185 s. The canonical edition uses the full-resolution source. Sensitivity to removing native points indicates that interpolation cannot substitute for better evidence.

Package ID `92075f283839de009a5cccff2422eb23540a2f70e9146533d19aa463217c0aa7`. Prepared topology SHA-256 `b516d99cbcd743cfc90110fa95982513754e7bd77a9259edc4b41367a42a0d63`. See the [operator runbook](../regional_bends/README.md) for source bounds, offline rebuild and QGIS inspection. The zip in `regional-output/` includes the prepared topology and the complete published revision. OSM attribution and ODbL are retained. No raw API XML or private reviews are included.

The dataset has no independent truth labels. Neither positional accuracy, true visibility, route-specific coverage nor recall can be estimated from these runs. The highest priority ahead of the itinerary explorer is to select one directed study path, inspect its accepted and withheld sections and compare available independent reference evidence. Continue to display unassessed sections. D18 remains open and no live advisory eligibility follows from this pilot.
