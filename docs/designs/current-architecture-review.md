# Current architecture documentation review

**5 December 2026.** The source baseline was `f568ee09c12b7eee4c81e5121b0aed443896ed52` on `master`, with a clean index and working tree at intake. Three read-only Goldfish reviews ran in independent fresh-context threads. Each reviewer confirmed reading the complete target, its installed persona and standard, and its assigned source list. No reviewer launched the app, deployed services or ran runtime tests.

| Target | Reviewer and standard | Result |
| --- | --- | --- |
| [System architecture](../01-SYSTEM-ARCHITECTURE.md) | `zoom_out`, `zoom-out-standard` | Completed. Two major findings and three nits. Draft lines 1–71. Final lines 1–73. |
| [Application internals](../02-APPLICATION-INTERNALS.md) | `codebase_details`, `re-implementation-standard` | Completed. Four major findings and four nits grouped by affected behavior. Draft lines 1–80. Final lines 1–82. |
| [Network and communication](../03-NETWORK-AND-COMMUNICATION.md) | `design_critic`, `feature-spec-standard` | Completed. Four major findings and one nit. Draft lines 1–90. Final lines 1–106. |

## Findings and disposition

| Target and draft lines | Severity | Resolution and source evidence |
| --- | --- | --- |
| System 11–18, 29–31 | Major | Explained that the normal GPS trip and the local replay can run without the map, broker or peer. Listed the local replay's location and debug gates and the paired bench's REST and peer dependencies. `TripTrackingService.kt:66–78,111–135,174–205`, `TripRuntime.kt:47–60`, `MqttBenchSettings.kt:87–107`. |
| System 21 | Major | Specified that the hotspot launcher waits for both containers even though the base Compose broker service uses an optional profile. `phase4-lan.ps1:137,151–161`, `compose.yml:29–36`. |
| System 17, 30, 67 | Nit | Labeled the lease directory edge as grant writes, stated default marking sources and duplicate behavior, and narrowed the D18 deferral to advisory eligibility. `MqttBenchLeases.java:92–137,186–195`, `MarkBlindCurve.kt:80–105,195–214`, `BlindCurveMarks.java:19–26,51–75`, `DECISIONS.md:22`. |
| Application 41, 56–59 | Major | Documented authenticated local/test mark endpoints, the required nonempty offline snapshot, cache invalidation on 403/404 and bounded fallback after other failures. `BlindCurveMarks.java:15–18`, `SecurityConfiguration.java:123–125,140–141`, `HomeMap.kt:99–110`, `BlindCurveOverlay.kt:31–59`. |
| Application 43 | Major | Added route request cancellation, preview reset triggers, origin freshness and the difference between route and direct GPS-save eligibility. `BlindCurveApp.kt:123–128,295–327`, `HomeMapState.kt:53–71`, `LocationDiagnostics.kt:43–48`, `CurveCoordinates.kt:65–75`. |
| Application 49, 63–65 | Major | Explained guest and offline ordinary trips, debug adapter and consent gates, fixture-only publication and the unknown state. `MainActivity.kt:186–203`, `TripTrackingService.kt:111–128`, `MqttBenchRuntime.kt:40–42,68–73,159–172`, `MqttBenchSettings.kt:31–43,62–69`. |
| Application 7, 55, 65, 75 | Nit | Put account and MQTT state collection in `BlindCurveApp`, distinguished plain clipboard output from legacy suffix parsing, explained transient replay state and scoped retirement to Android paths while Spring routes still register. |
| Network 43–60 | Major | Added the JOIN response, parallel timed credential and connection flows, grant checks during CONNECT and topic ACL checks before subscription acknowledgment. `MqttBenchController.java:34–43`, `MqttBenchLeases.java:127–150`, `MqttBenchRuntime.kt:111–125`, `MqttBenchPlatform.kt:150–155`, `bench-auth.c:168–200,232–259`. |
| Network 55–60, 67–69 | Major | Required two qualifying peer captures and the local fixture track, distinguished the general predictor's stopped outcome, and identified the fixture as the synthetic source and the signature as enrolled-key evidence. `SignedBenchPeer.kt:62–102,130–157`, `SyntheticMqttFixture.kt:12–16,35–57`, `EncounterPrediction.kt:10–15,45–54`. |
| Network 70 | Major | Distinguished broker enforcement from the handset recognizing rejection and documented the original expiry cutoff on generic interruption. `bench-auth.c:232–244,282–296`, `MqttBenchPlatform.kt:105–112,162–171`, `MqttBenchTransport.kt:108–141`, `MqttEncounterBench.kt:36–54`. |
| Network 7, 25 | Major | Added the explicit firewall flag, profile and rule checks, and qualified broker cleanup as an attempt with failure reporting. `phase4-lan.ps1:89–125,164–171`. |
| Network 13, 34 | Nit | Qualified the JDBC loopback default and the lease issuer's local/test profile gate with production excluded. `application-local.yml:1–6`, `MqttBenchLeases.java:58–72`. |

No blockers were reported. The documentation findings were resolved against the executable source and the final target bounds were rechecked. Current handset UI and save verification, the two-phone bench and current-bench audible onset retain their existing acceptance gates. The review produced no new runtime evidence.
