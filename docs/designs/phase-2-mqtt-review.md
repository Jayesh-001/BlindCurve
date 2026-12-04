# Phase 2 synthetic MQTT implementation review target

The foreground trip owns the MQTT job. Settings requires explicit bench consent and two signed-in accounts. Backend enrollment binds ephemeral device keys and returns exact counterpart topics and short leases. A bounded backend timing sample maps synthetic timestamps to elapsed time. Android sends re-signed templates from the existing bundled fixture and checks exact topic, origin, scope, signature, geometry, increasing sequence/capture and conservative age before cache admission. Cache eligibility is cleared on link loss, expiry, trip end, consent withdrawal and account changes. The live trip GPS, verified geometry, predictor and audio have no dependency on the bench observations. Phase 4 owns LAN exposure and physical installation.


## Independent findings and disposition

- Replaced wall-based capture mapping with a shared backend process-monotonic clock. The existing broker lease stays separately anchored to server authorization expiry. Device wall clocks can adjust independently and are unsuitable as a shared capture axis.
- Added the wire contract's one-second MQTT expiry property. Signed age validation still governs admission.
- Added best-effort abandonment of an unidentified pending create by matching authenticated family and ephemeral public key. A reconnect never gains authority to abandon another key or an active scope. During an outage or if the create wins after cleanup, server expiry bounds pending authority. Keeping invitations recoverable at rest would retain additional secrets.
- The lifecycle watchdog independently clears elapsed peer freshness while the transport is sending. The UI count is refreshed at 100 ms resolution and is informational.
