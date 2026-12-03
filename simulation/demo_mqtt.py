"""Exercise a disposable BlindCurve backend and TLS broker using two synthetic clients."""

import argparse
from contextlib import ExitStack
from dataclasses import replace
from hashlib import sha256
import json
from pathlib import Path
import secrets
import socket
import ssl
import subprocess
import time
import urllib.error
import urllib.request

from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey, Ed25519PublicKey
import paho.mqtt.client as mqtt
from paho.mqtt.packettypes import PacketTypes
from paho.mqtt.properties import Properties

from simulation.geometry import synthetic_hairpin
from simulation.motion import MotionSimulation, load_scenario
from simulation.mqtt_telemetry import ClockMapping, Observation, PeerEvidence, observation_topic, signed_observation

HOST = "127.0.0.1"
SCOPES = "/mqtt/bench/scopes"
SCENARIO = Path(__file__).parent / "scenarios" / "two_vehicles.json"


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


class Backend:
    def __init__(self, port):
        self.base = f"http://{HOST}:{port}/api/v1"
        self.http = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())

    def request(self, path, method="GET", body=None, token=None, status=200):
        expected = (status,) if isinstance(status, int) else status
        headers = {"Content-Type": "application/json"}
        if token:
            headers["Authorization"] = "Bearer " + token
        request = urllib.request.Request(self.base + path, headers=headers, method=method,
                                         data=json.dumps(body).encode() if body is not None else None)
        try:
            with self.http.open(request, timeout=5) as response:
                data = response.read(8193)
                if response.status not in expected or len(data) > 8192:
                    raise RuntimeError(f"Unexpected backend HTTP response ({response.status})")
                return json.loads(data) if data else None
        except urllib.error.HTTPError as error:
            if error.code not in expected:
                raise RuntimeError(f"Expected backend HTTP {expected}, received {error.code}") from None
            return None

    def account(self):
        password = secrets.token_urlsafe(24)
        email = f"bench-{secrets.token_hex(10)}@example.test"
        self.request("/auth/register", "POST", {"email": email, "displayName": "Synthetic bench",
                                                   "password": password}, status=201)
        return self.request("/auth/login", "POST", {"email": email, "password": password})


def now_ms():
    return time.monotonic_ns() // 1_000_000


def lease_deadline(expires_at):
    # Sample monotonic first, then UTC. The sampling offset can only shorten the local lease.
    local = now_ms()
    return local + expires_at - time.time_ns() // 1_000_000 - 10


class Wire:
    def __init__(self, port, context, credentials=None, evidence=None, *, username=None,
                 password=None, client_id=None):
        if credentials:
            username = credentials["username"]
            if password is None:
                password = credentials["password"]
        self.port = port
        self.client = mqtt.Client(mqtt.CallbackAPIVersion.VERSION2, client_id=client_id or username or "bench-probe",
                                  protocol=mqtt.MQTTv5, reconnect_on_failure=False)
        self.client.connect_timeout = 2.0
        self.client.max_queued_messages_set(1)
        self.client.tls_set_context(context)
        if username:
            self.client.username_pw_set(username, password)
        self.evidence = evidence
        self.connack = None
        self.disconnected = False
        self.suback = None
        self.received = 0
        self.accepted = 0
        self.client.on_connect = self.on_connect
        self.client.on_disconnect = self.on_disconnect
        self.client.on_subscribe = self.on_subscribe
        self.client.on_message = self.on_message

    def connect(self):
        props = Properties(PacketTypes.CONNECT)
        props.SessionExpiryInterval = 0
        try:
            self.client.connect(HOST, self.port, keepalive=10, clean_start=True, properties=props)
        except OSError as error:
            error.add_note(f"MQTT TCP/TLS connection to {HOST}:{self.port}; CONNACK not reached")
            raise
        pump(lambda: self.connack is not None, self)
        return not self.connack.is_failure

    def on_connect(self, client, userdata, flags, reason, properties):
        self.connack = reason

    def on_disconnect(self, client, userdata, flags, reason, properties):
        self.disconnected = True
        if self.evidence:
            self.evidence.disconnected()

    def on_subscribe(self, client, userdata, mid, reasons, properties):
        self.suback = len(reasons) == 1 and reasons[0].value == 0

    def on_message(self, client, userdata, message):
        self.received += 1
        if (self.evidence and message.qos == 0 and not message.retain
                and self.evidence.accept(message.topic, message.payload, now_ms())):
            self.accepted += 1

    def subscribe(self, topic):
        self.suback = None
        rc, _ = self.client.subscribe(topic, qos=0)
        assert rc == mqtt.MQTT_ERR_SUCCESS
        pump(lambda: self.suback is not None, self)
        return self.suback

    def publish(self, topic, payload, *, retain=False):
        props = Properties(PacketTypes.PUBLISH)
        props.MessageExpiryInterval = 1
        result = self.client.publish(topic, payload, qos=0, retain=retain, properties=props)
        assert result.rc == mqtt.MQTT_ERR_SUCCESS
        pump(result.is_published, self)

    def close(self):
        self.client.disconnect()
        self.client.loop_write()
        if self.evidence:
            self.evidence.disconnected()


def pump(condition, *wires, seconds=4, required=True):
    deadline = time.monotonic() + seconds
    while not condition() and time.monotonic() < deadline:
        for wire in wires:
            if not wire.disconnected:
                wire.client.loop(timeout=0.01)
        time.sleep(0.001)
    if required and not condition():
        raise RuntimeError("Timed out waiting for the synthetic MQTT check")


def wait(seconds, *wires):
    pump(lambda: False, *wires, seconds=seconds, required=False)


def expect_tls_rejection(port, context, server_name):
    try:
        with socket.create_connection((HOST, port), timeout=2) as raw:
            with context.wrap_socket(raw, server_hostname=server_name):
                pass
    except ssl.SSLCertVerificationError:
        return
    raise RuntimeError("TLS unexpectedly accepted an untrusted peer")


def broker_command(*args):
    return subprocess.run(["docker", *args], check=True, timeout=10, text=True,
                          stdout=subprocess.PIPE).stdout.strip()


def restarted_broker_port(container, context):
    # Docker health is container-local. The host-side TLS probe also checks port forwarding.
    template = "{{.State.Status}} {{.State.Health.Status}}"
    deadline = time.monotonic() + 8
    status = endpoint = "unknown"
    last_error = None
    while time.monotonic() < deadline:
        status = broker_command("inspect", "--format", template, container)
        if status in ("exited unhealthy", "running unhealthy") or status.startswith(("exited ", "dead ")):
            break
        if status == "running healthy":
            endpoint = broker_command("port", container, "8883/tcp")
            host, sep, port_text = endpoint.partition(":")
            if host != HOST or sep != ":" or not port_text.isdecimal() or not 0 < int(port_text) <= 65535:
                raise RuntimeError(f"Unexpected restarted broker port mapping: {endpoint!r}")
            port = int(port_text)
            try:
                with socket.create_connection((HOST, port), timeout=1) as raw:
                    with context.wrap_socket(raw, server_hostname=HOST):
                        print(f"Broker restart ready: {status}, TLS verified at {endpoint}", flush=True)
                        return port
            except ssl.SSLError:
                raise
            except OSError as error:
                last_error = error
        time.sleep(0.25)
    raise RuntimeError(f"Broker restart readiness failed: status={status}, endpoint={endpoint}, "
                       f"host probe={last_error!r}") from last_error


def main():
    if not __debug__:
        raise RuntimeError("Run the bench with Python assertions enabled")
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--backend-port", type=int, required=True)
    parser.add_argument("--broker-port", type=int, required=True)
    parser.add_argument("--ca", required=True)
    parser.add_argument("--disposable-broker", help="Acceptance runner's disposable Docker container ID")
    parser.add_argument("--lease-directory", type=Path, help="Disposable runner's grant directory")
    args = parser.parse_args()
    if args.lease_directory and not args.disposable_broker:
        parser.error("A lease fixture requires a disposable broker")

    tls = ssl.create_default_context(cafile=args.ca)
    tls.minimum_version = ssl.TLSVersion.TLSv1_2
    expect_tls_rejection(args.broker_port, ssl.create_default_context(), HOST)
    expect_tls_rejection(args.broker_port, tls, "wrong.invalid")
    print("PASS TLS trust and hostname verification", flush=True)

    api = Backend(args.backend_port)
    first, second, outsider = (api.account() for _ in range(3))
    keys = [Ed25519PrivateKey.generate() for _ in range(2)]
    public = [key.public_key().public_bytes_raw().hex() for key in keys]
    a_token, b_token, outside_token = [account["accessToken"] for account in (first, second, outsider)]
    pending = api.request(SCOPES, "POST", {"publicKey": public[0]}, a_token, status=201)
    scope_path = f"{SCOPES}/{pending['scope']}"
    with ExitStack() as cleanup:
        cleanup.callback(api.request, scope_path, "DELETE", token=a_token, status=(204, 404))
        join_body = {"invitation": pending["invitation"], "publicKey": public[1]}
        b = api.request(scope_path + "/join", "POST", join_body, b_token)
        a = api.request(scope_path + "/credentials", token=a_token)
        # Each participant has an independent private key. A shared host monotonic clock is used only here.
        ends = min(lease_deadline(a["expiresAt"]), lease_deadline(b["expiresAt"]))
        mapping = ClockMapping(1, 0, 0, ends)
        evidence = [PeerEvidence(account["scope"], account["origin"], account["peerOrigin"],
                                 Ed25519PublicKey.from_public_bytes(bytes.fromhex(account["peerPublicKey"])),
                                 mapping, ends) for account in (a, b)]

        def wire(*args, **kwargs):
            client = Wire(broker_port, tls, *args, **kwargs)
            cleanup.callback(client.close)
            return client

        broker_port = args.broker_port
        invalid = [wire(), wire(a, password="0" * 64), wire(a, client_id=b["username"])]
        for probe in invalid:
            assert not probe.connect()
        if args.lease_directory:
            test_scope, test_a, test_b = (secrets.token_hex(16) for _ in range(3))
            test_password = secrets.token_hex(32)
            credential_hash = sha256(test_password.encode("ascii")).hexdigest()
            other_hash = sha256(secrets.token_hex(32).encode("ascii")).hexdigest()
            lease_path = args.lease_directory / (test_scope + ".lease")
            try:
                lease_path.write_text(f"{int(time.time()) + 4} {test_a} {credential_hash} "
                                      f"{test_b} {other_hash}\n", encoding="ascii")
                options = {"username": f"{test_scope}.{test_a}", "password": test_password}
                timed = wire(**options)
                assert timed.connect()
                assert timed.subscribe(observation_topic(test_scope, test_b))
                pump(lambda: timed.disconnected, timed, seconds=7)
                assert not wire(**options).connect()
            finally:
                lease_path.unlink(missing_ok=True)
            print("PASS idle lease expiry evicted an authenticated client and denied reconnect", flush=True)

        def connect(account, peer):
            client = wire(account, peer)
            assert client.connect(), f"Enrolled MQTT connection rejected: {client.connack}"
            assert client.subscribe(peer.topic), "Exact counterpart subscription rejected"
            return client

        link_a, link_b = connect(a, evidence[0]), connect(b, evidence[1])
        a_topic, b_topic = (observation_topic(c["scope"], c["origin"]) for c in (a, b))
        outside_scope = api.request(SCOPES, "POST", {"publicKey": public[0]}, outside_token, status=201)
        outside_path = f"{SCOPES}/{outside_scope['scope']}"
        cleanup.callback(api.request, outside_path, "DELETE", token=outside_token, status=204)
        api.request(scope_path + "/credentials", token=outside_token, status=404)
        for denied in (f"bc/v1/{a['scope']}/#", a_topic, f"$share/bench/{b_topic}",
                       observation_topic(outside_scope["scope"], b["origin"]), f"bc/v2/{b['scope']}/{b['origin']}"):
            assert not link_a.subscribe(denied), "Broker accepted a prohibited subscription"
        print("PASS enrolled MQTT 5 clients and exact subscription isolation", flush=True)

        motion = MotionSimulation(synthetic_hairpin(), load_scenario(SCENARIO))

        def observation(index, sequence, captured):
            auth = (a, b)[index]
            sample = motion.truth_at(sequence * 0.2)[index]
            station = round(sample.station_m * 1000)
            return Observation(1, auth["scope"], auth["origin"], sequence, captured, captured + 1500, 1,
                               station - 500, station + 500, 500, sample.direction, round(sample.speed_mps * 1000))

        def fresh(index, sequence):
            tick = now_ms()
            sample = observation(index, sequence, tick)
            auth = (a, b)[index]
            assert sample.valid(auth["scope"], auth["origin"]) and mapping.current(sample, now_ms(), ends)
            return signed_observation(sample, keys[index])

        link_b.publish(b_topic, fresh(1, 1))
        pump(lambda: link_a.accepted == 1, link_a, link_b)
        link_a.publish(b_topic, fresh(0, 1))
        wait(0.23, link_a, link_b)
        assert link_a.received == 1, "Broker forwarded an unauthorized publish"

        first_payload = fresh(0, 1)
        link_a.publish(a_topic, first_payload)
        pump(lambda: link_b.accepted == 1, link_a, link_b)
        assert evidence[1].current(now_ms()) is not None
        wait(0.22, link_a, link_b)
        link_a.publish(a_topic, first_payload)
        pump(lambda: link_b.received == 2, link_a, link_b)
        assert link_b.accepted == 1
        stale_sample = observation(0, 2, now_ms())
        stale = signed_observation(stale_sample, keys[0])
        pump(lambda: evidence[1].current(now_ms()) is None, link_a, link_b, seconds=1.2)
        assert not link_b.disconnected
        # Strictly newer than sequence 1 on both watermarks, but old before it is sent.
        pump(lambda: now_ms() - stale_sample.capture_ms >= 1050, link_a, link_b, seconds=1.2)
        assert now_ms() < stale_sample.expires_ms
        link_a.publish(a_topic, stale)
        pump(lambda: link_b.received == 3, link_a, link_b)
        assert link_b.accepted == 1
        wait(0.22, link_a, link_b)
        forged = signed_observation(replace(observation(0, 2, now_ms()), origin=b["origin"]), keys[0])
        link_a.publish(a_topic, forged)
        pump(lambda: link_b.received == 4, link_a, link_b)
        assert link_b.accepted == 1
        wait(0.22, link_a, link_b)
        link_a.publish(a_topic, b"x" * 2049)
        wait(0.22, link_a, link_b)
        assert link_b.received == 4, "Broker forwarded an oversized publication"
        print("PASS signed two-way delivery, duplicate, impersonation, stale age and peer expiry", flush=True)

        # A retained packet may be refused by MQTT with a disconnect. Either way it must never be delivered.
        if link_a.disconnected:
            link_a = connect(a, evidence[0])
        link_a.publish(a_topic, fresh(0, 2), retain=True)
        wait(0.23, link_a, link_b)
        assert link_b.received == 4
        link_a.close()
        link_b.close()
        link_a = connect(a, evidence[0])
        link_a.publish(a_topic, fresh(0, 2))
        link_b = connect(b, evidence[1])
        wait(0.22, link_a, link_b)
        assert link_b.received == 0, "Broker delivered a retained or queued observation after reconnect"
        before_outage = observation(0, 3, now_ms())
        link_a.publish(a_topic, signed_observation(before_outage, keys[0]))
        pump(lambda: link_b.accepted == 1, link_a, link_b)
        assert evidence[1].current(now_ms()) == before_outage
        restart_started = None
        if args.disposable_broker:
            print(f"Stopping disposable broker on {HOST}:{broker_port}", flush=True)
            broker_command("stop", "--time", "2", args.disposable_broker)
            pump(lambda: link_a.disconnected and link_b.disconnected, link_a, link_b, seconds=6)
            try:
                wire(a).connect()
            except OSError:
                pass
            else:
                raise RuntimeError("MQTT unexpectedly connected during a disposable broker outage")
            restart_started = time.perf_counter_ns()
            broker_command("start", args.disposable_broker)
            broker_port = restarted_broker_port(args.disposable_broker, tls)
        else:
            link_a.close()
            link_b.close()
        assert evidence[1].current(now_ms()) is None
        link_b = connect(b, evidence[1])
        link_a = connect(a, evidence[0])
        from simulation.resilience_bench import summary
        if restart_started is not None:
            recovery = (time.perf_counter_ns() - restart_started) / 1_000_000
            print(f"Local Docker restart-to-two-subscriptions ms: {summary([recovery])}", flush=True)
        wait(0.22, link_a, link_b)
        assert link_b.received == 0, "Broker delivered a retained or queued observation"
        link_a.publish(a_topic, fresh(0, 3))
        pump(lambda: link_b.received == 1, link_a, link_b)
        assert link_b.accepted == 0, "Reconnect reset the sequence watermark"
        wait(0.22, link_a, link_b)
        link_a.publish(a_topic, fresh(0, 4))
        pump(lambda: link_b.accepted == 1, link_a, link_b)
        print("PASS reconnect, fresh-only delivery and no retained replay", flush=True)

        deliveries_ms = []
        for sequence in range(5, 13):
            wait(0.22, link_a, link_b)
            payload = fresh(0, sequence)
            target = link_b.accepted + 1
            sent = time.perf_counter_ns()
            link_a.publish(a_topic, payload)
            pump(lambda: link_b.accepted == target, link_a, link_b)
            deliveries_ms.append((time.perf_counter_ns() - sent) / 1_000_000)
        print(f"Local MQTT publish-to-admission observation ms: {summary(deliveries_ms)}", flush=True)

        assert evidence[1].current(now_ms()) is not None
        api.request("/auth/logout", "POST", {"refreshToken": second["refreshToken"]}, status=204)
        pump(lambda: link_a.disconnected and link_b.disconnected, link_a, link_b, seconds=6)
        assert evidence[1].current(now_ms()) is None
        assert not wire(b).connect(), "Revoked credentials reconnected"
        print("PASS logout evicted both connected clients and denied reauthentication", flush=True)


if __name__ == "__main__":
    main()
