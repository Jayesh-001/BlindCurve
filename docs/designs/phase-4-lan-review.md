# Phase 4 LAN security and handset review

Build an opt-in debug variant with the laptop's HTTPS address and a public development CA. Use a private Wi-Fi IPv4 address as the certificate SAN for distinct Spring and Mosquitto certificates. Preserve exact hostname verification, broker authentication, loopback PostGIS and the emulator defaults. Preparing or building an APK opens no listener. Startup requires operator-approved firewall scope. Signed fixture exchange stays synthetic.


## Recovered findings

The independent reviewer reported reading all assigned inputs and returned two Major findings before its thread ended at a usage limit. A final reviewer report and re-review were unavailable.

- A Spring shutdown or startup failure could leave the MQTT listener published. Startup now rejects an existing running broker. The launcher stops the MQTT service it starts in its cleanup path and leaves PostGIS intact.
- Shared trust would allow a broker leaf to authenticate as REST on the same IP. REST and MQTT now use separate roots, and negative OpenSSL checks rejected both cross-protocol certificate chains.
