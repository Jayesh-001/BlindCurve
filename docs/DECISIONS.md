# Decisions

| ID | Adopted decision | Reason and consequence |
| --- | --- | --- |
| D01 | Use native Codex specialists with the main thread as Elephant. Start with three open child threads. | Retain project history in one place and bound parallel work. Independent Goldfish reviewers share the same budget. |
| D02 | Store EGM artifacts under `docs/designs/`. | Keep briefs and review evidence alongside the decisions they inform. |
| D03 | Keep independently collected geometry and prediction on the Android side of the offline boundary. | Weak connectivity and unavailable visualization must not prevent analysis of usable local inputs. |
| D04 | Treat MQTT 5.0 over TLS with Mosquitto and Spring Boot as the planned connected path. Keep P2P experimental. | A common evidence policy is needed when identical observations arrive over different transports. |

## Open decisions

The operator provisionally accepted D03-D04, synthetic geometry, road-relative encounters and the experimental targets on 2 December 2026. The final [specification](designs/phase-0/SPEC.md) keeps prediction local, uses simultaneous station overlap within the restricted zone and retains quiet/unknown states for missing evidence. The broker forwards telemetry for two enrolled clients; Spring Boot provisions scope off the warning path. These choices keep one causal predictor testable offline. Reconsider thresholds, matching complexity or a second transport only against paired coverage, false-alert, lead and energy evidence. The [review ledger](designs/phase-0/goldfish_review_report.md) records the safety and security trade-offs.

| Question | Owner of the proposal | Evidence needed |
| --- | --- | --- |
| Which geometry, matching and uncertainty thresholds support a bend advisory? | Geospatial and simulation | Labeled positive and negative scenarios |
| Which age bounds, clock assumptions and peer identities are acceptable? | Network and backend | Delay, replay and clock-disagreement cases |
| How should the device indicate degraded capability and limit repeated audio? | Android and QA | Observable state transitions and usability evaluation |
| What should be retained from participant telemetry and for how long? | Backend and network | Data inventory and security review |
