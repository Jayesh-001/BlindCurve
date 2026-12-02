# Decisions

| ID | Adopted decision | Reason and consequence |
| --- | --- | --- |
| D01 | Use native Codex specialists with the main thread as Elephant. Start with three open child threads. | Retain project history in one place and bound parallel work. Independent Goldfish reviewers share the same budget. |
| D02 | Store EGM artifacts under `docs/designs/`. | Keep briefs and review evidence alongside the decisions they inform. |
| D03 | Keep independently collected geometry and prediction on the Android side of the offline boundary. | Weak connectivity and unavailable visualization must not prevent analysis of usable local inputs. |
| D04 | Treat MQTT 5.0 over TLS with Mosquitto and Spring Boot as the planned connected path. Keep P2P experimental. | A common evidence policy is needed when identical observations arrive over different transports. |

## Open decisions

| Question | Owner of the proposal | Evidence needed |
| --- | --- | --- |
| Which geometry, matching and uncertainty thresholds support a bend advisory? | Geospatial and simulation | Labeled positive and negative scenarios |
| Which age bounds, clock assumptions and peer identities are acceptable? | Network and backend | Delay, replay and clock-disagreement cases |
| How should the device indicate degraded capability and limit repeated audio? | Android and QA | Observable state transitions and usability evaluation |
| What should be retained from participant telemetry and for how long? | Backend and network | Data inventory and security review |
