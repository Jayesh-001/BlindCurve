# Phadi Maps

Phadi Maps is an experimental native Android navigation and road hazard advisory app for mountain roads. The planned local predictor uses independent geometry. Fresh, authorized telemetry can add evidence about a participating vehicle. Other traffic remains unknown. The development repository is `D:\BlindCurve`.

See the [Android setup guide](android/README.md) for the Phase 2 prototype and the [backend guide](backend/README.md) for the Phase 3A Spring Boot and PostGIS foundation. The independent [Python simulator](simulation/README.md) provides deterministic engineering fixtures.

## Activating the project configuration

The [project configuration](.codex/config.toml) and [six specialist profiles](.codex/agents/) are installed in this repository.

Open a fresh Codex session in the trusted BlindCurve repository with the Elephant-Goldfish Model plugin available. The main thread takes the Elephant role from [AGENTS.md](AGENTS.md). Project configuration enables native subagents and sets `agents.max_concurrent_threads_per_session` to 3. Model selection and permissions inherit from the host. [Codex subagents](https://developers.openai.com/codex/subagents) · [Configuration reference](https://developers.openai.com/codex/config-reference) · [Project trust](https://developers.openai.com/codex/config-basic)

## Invoking a specialist

Ask the Elephant in natural language. For example, **“Spawn geospatial_engineer to read docs/REQUIREMENTS.md and identify which fixtures would distinguish adjacent switchbacks. Return findings only.”** Substitute any of the names below. A task name on a general-purpose agent alone does not confirm that Codex loaded the custom profile.

| Agent name | Example setup or planning assignment |
| --- | --- |
| `geospatial_engineer` | Identify the observations needed to distinguish an opposing vehicle from one on an adjacent road. |
| `network_engineer` | Review the freshness assumptions when an MQTT client reconnects and a P2P observation arrives. |
| `simulation_engineer` | Outline paired trajectories and negative controls for a seeded GPS-noise replay. |
| `android_engineer` | Trace how loss of location permission would affect local prediction and audio advisories. |
| `backend_engineer` | Identify routing and concurrency cases for a Mosquitto and Spring Boot integration test. |
| `qa_engineer` | Map planned unit, integration, regression and performance checks to the requirements. |

For an activation check, ask **“Spawn qa_engineer using its custom profile. Report your assigned responsibilities and return without editing files.”** Ask the Elephant to report whether it selected that profile. Hosts that expose only generic native dispatch can supply the role file as a reading assignment. Label such a run as a fallback.

## Invoking a Goldfish

Select the EGM plugin and ask **“Run egm-review-loop on docs/ARCHITECTURE.md, full file, with reviewer zoom_out and standard zoom-out-standard. Use docs/REQUIREMENTS.md as the reading list. Review the offline boundary.”** The plugin presents the review plan and its checkpoints. The [project instructions](AGENTS.md#goldfish-reviews) give the corresponding safety, security and specification assignments. [EGM Codex integration](https://github.com/google/elephant-goldfish-model/blob/main/docs/codex.md)

## Project records

| Record | Contents |
| --- | --- |
| [Requirements](docs/REQUIREMENTS.md) | Observable product intent and proposed checks |
| [Architecture](docs/ARCHITECTURE.md) | Planned components, data ownership and failure boundaries |
| [Roadmap](docs/ROADMAP.md) | Phases and evidence needed to progress |
| [Progress](docs/PROGRESS.md) | Current phase and verification status |
| [Decisions](docs/DECISIONS.md) | Adopted constraints and unresolved choices |
| [Safety analysis](docs/SAFETY_ANALYSIS.md) | Initial hazards, proposed controls and validation gaps |
| [Performance results](docs/PERFORMANCE_RESULTS.md) | Measurement definitions and evidence status |
| [Designs and reviews](docs/designs/) | EGM briefs, designs and review reports |
