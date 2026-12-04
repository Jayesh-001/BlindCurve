# Local regional bend candidate builder

Run from the repository root in normal PowerShell. The tested interpreter is CPython 3.14.3. Build and review are local. A prepared topology file and a pinned manifest are sufficient for offline rebuilds.

```powershell
python -m venv regional-output/venv
$pilotPython = '.\regional-output\venv\Scripts\python.exe'
& $pilotPython -m pip install -r regional_bends/requirements.txt
& $pilotPython -m pip install osmium==4.3.1 pytest==9.0.2
& $pilotPython -m pytest -q --basetemp regional-output/pytest-local
```

Use an unused local pytest output directory or the dedicated directory in the example. The short workspace path avoids the Windows path-length limit for package hashes nested inside pytest temporary directories. The core builder requires pyproj and certifi from requirements.txt. Osmium is needed only to prepare PBFs. The separate simulation suites may require their existing optional dependencies. See [simulation setup](../simulation/README.md).

## Acquire and prepare Dehradun–Mussoorie

The measured package uses four small OSM API boxes captured on 3 December 2026 UTC. The Northern Zone Geofabrik extract yielded no roads in this study area. Live OSM API downloads reflect the current map. Use the bundled prepared topology for byte-identical replay of the measured release. Keep raw OSM API XML local because it contains contributor metadata.

```powershell
New-Item -ItemType Directory -Force regional-output | Out-Null
$pilotBoxes = @('78.018,30.330,78.075,30.406', '78.075,30.330,78.132,30.406', '78.018,30.406,78.075,30.482', '78.075,30.406,78.132,30.482')
$pilotTiles = for ($i = 0; $i -lt $pilotBoxes.Count; $i++) {
    $pilotTile = "regional-output/osm-tile-$i.osm"
    Invoke-WebRequest -Uri "https://api.openstreetmap.org/api/0.6/map?bbox=$($pilotBoxes[$i])" -OutFile $pilotTile -ErrorAction Stop
    $pilotTile
}
$pilotDay = (Get-Date).ToUniversalTime().ToString('yyyy-MM-dd')
$pilotInput = "regional-output/input-osm-$pilotDay"
& $pilotPython -m regional_bends.prepare_osm --osm @pilotTiles --template manifests/dehradun-mussoorie.json --output $pilotInput --source-version "$pilotDay-api-tiles" --source-url https://api.openstreetmap.org/api/0.6/map
& $pilotPython -m regional_bends build --region "$pilotInput/dehradun-mussoorie.json" --output regional-output/dehradun-mussoorie
```

Preparation preserves original way references and vertices. It retains complete overlapping ways and topology across the halo, including alternative roads. For a dated PBF that covers the chosen area, run `python -m regional_bends.prepare_osm --pbf <dated-file.pbf> --template manifests/dehradun-mussoorie.json --output regional-output/input-pbf --source-version <snapshot-date> --source-url <public-extract-url>`. Preparation binds the source hash and writes the offline build manifest. For a second region supply its own region ID, rectangular area, halo, named endpoints, metric CRS, source revision and redistribution rights. Alternative licensed datasets can use topology JSON with a node-key to longitude/latitude mapping and a list of ways with source IDs, ordered node references and compatible road tags. Use explicit source topology for joins. Coordinate equality alone cannot establish connectivity. Document the adapter and licence before using another source.

## Inspect and review

```powershell
$packRoot = 'regional-output/dehradun-mussoorie'
$edition = (Get-Content "$packRoot/current.json" -Raw | ConvertFrom-Json).package_id
$pack = Join-Path $packRoot $edition
Get-Content "$pack/quality.json"
Get-Content "$pack/manifest.json"
```

In QGIS, use **Layer → Add Layer → Add Vector Layer** to open `roads.geojson`, `coverage.geojson` and `candidates.geojson` from that edition. Zoom to `coverage.geojson` and style by `status`. Color `assessed` and `outside_study` separately, and show remaining reasons as withheld. Style `candidates.geojson` by `kind`. Inspect near coincident roads, junctions and region edges with the road layer visible. The bounds describe a **regional inventory** around the named endpoints. Counts include roads in that region, and association to an ordered itinerary requires the next milestone.

For private review save a JSON object in a directory separate from the published package. Key each item by the original candidate `id`. Include action `keep`, `exclude` or `correct`, private `operator` and `reason`. A correction supplies integer `start_mm` and `end_mm` within the original assessed interval and must still pass minimum deflection and length. The corrected candidate gets a new public ID. Use the original detector ID for the review decision. Add `--review path/to/private.json` on rebuild. Unmatched keys print as stale to the operator. Keep the decision file with the local operating inputs so an identical reviewed rebuild retains exclusions.

Each successful build records a new immutable revision or reuses an exact existing one. Retain the source and the private decisions independently from generated files. Requirements for distribution include ODbL attribution and applicable share-alike terms for the derived data. Keep private decisions and independent survey evidence out of exported layers. The output publishes geometric candidates and assessed map-data coverage only. A missing branch may be absent from the source entirely. Source quality, screening and curvature estimates do not establish visibility, road safety or ground-truth accuracy.
