# A valid TLS handshake followed by the expected MQTT 5 anonymous rejection
# establishes listener readiness without adding a standing broker credential.
probe=$(timeout 3 mosquitto_pub -V mqttv5 -d -h 127.0.0.1 -p 8883 \
    --cafile /run/blindcurve/tls/ca.crt -i blindcurve-readiness -t health -n 2>&1)
status=$?
if [ "$status" -ne 0 ] && printf '%s\n' "$probe" | grep -q 'received CONNACK (135)'; then
    exit 0
fi
if [ "$status" -eq 0 ]; then
    echo 'MQTT readiness failed: anonymous publish unexpectedly succeeded.' >&2
elif [ "$status" -eq 124 ]; then
    echo 'MQTT readiness failed: loopback TLS probe timed out.' >&2
elif printf '%s\n' "$probe" | grep -Eiq 'hostname|certificate|TLS error|SSL error'; then
    echo 'MQTT readiness failed: loopback TLS validation failed. Check the CA and 127.0.0.1 certificate SAN.' >&2
else
    echo "MQTT readiness failed: expected anonymous CONNACK 135 after loopback TLS (probe exit $status)." >&2
fi
exit 1
