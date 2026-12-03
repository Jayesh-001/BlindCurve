# A valid TLS handshake followed by the expected MQTT 5 anonymous rejection
# establishes listener readiness without adding a standing broker credential.
probe=$(timeout 3 mosquitto_pub -V mqttv5 -d -h 127.0.0.1 -p 8883 \
    --cafile /run/blindcurve/tls/ca.crt -i blindcurve-readiness -t health -n 2>&1)
status=$?
[ "$status" -ne 0 ] &&
    printf '%s\n' "$probe" | grep -q 'received CONNACK (135)'
