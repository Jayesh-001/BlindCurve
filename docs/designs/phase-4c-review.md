# Phase 4C focused review

One independent fresh-context reviewer inspected the synthetic impairment harness, the Phase 0 gates, Android reconnect and synthetic/live isolation. No Android reconnect blocker was found.

| Finding | Correction |
| --- | --- |
| Cold-only projection let a distant unique match immediately replace motion evidence. | Added the 25 m/s reachable-set intersection. A disjoint jump or timestamp gap returns unknown and requires reacquisition. The GPS regression includes a jump, excessive accuracy radius and ambiguous geometry. |
| Upper station quantization narrowed the interval. | Round both bounds outward and withdraw the synthetic track if the resulting interval cannot fit wire or width bounds. |
| A zero-width outage cleared history. | No disconnect event when the interval is empty, and RNG draws stay aligned across outage changes. |
| Rejected deliveries or ongoing episodes could enter the eligibility metric. | Count admitted peer-arrival rising edges only. Log recovery to first admission and usable track independently. |
| The replay did not exercise distinct sender clocks or reset. | Added independent, bounded offset/error streams and a reset event that retires the peer epoch. Regression asserts stale delivery and retired authority cannot establish eligibility. |

The focused review was static. Corrected Python and Kotlin paths passed targeted local tests. The actual image, broker timings and emulator diagnostics remain operator gates.
