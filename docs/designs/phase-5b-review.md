# Phase 5B focused review

One independent fresh-context Goldfish completed the static review. It read the installed design-critic persona and feature-spec standard, the full operator guide at lines 1–35, and all supporting files. The guide now spans lines 1–44. No Blocker was reported.

| Severity | Finding | Disposition |
| --- | --- | --- |
| Major | The guide did not explain the trade-offs behind the split client and server design. | Added goals, alternatives and the separate navigation approval gate. |
| Major | The Activity could be resumed while a Compose navigation entry was exiting, allowing a late result to mutate the wrong screen. | Gate search and route work by the current screen and resume state. Check exact navigation entry identity before applying a selection or route. The focused Kotlin test covers canceled and outdated responses. The delayed navigation transition remains a device check. |
| Major | Route cooldown could reset on leaving Home. Fixed wall-minute windows allowed boundary bursts and did not cover database-backed authentication. | Move the client cooldown to app navigation state and enforce an atomic monotonic rolling limit after authentication. Added a time-controlled regression for account and global limits. Require ingress and shared admission separately before remote deployment. |
| Major | Route disclosure named only the provider even though the backend receives both coordinates. | Home identifies both recipients before the calculate action. The operator guide records the proxy and observability checks required before remote use. |

The backend compile and 17 unit tests passed. Four standalone Kotlin/JUnit tests passed. The review supplies no pooled backend integration, Android build, Google billing or stationary keyed rendering evidence.
