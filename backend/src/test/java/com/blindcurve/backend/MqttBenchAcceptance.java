package com.blindcurve.backend;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

import static org.assertj.core.api.Assertions.assertThat;

/** Selected explicitly by the Phase 4A runner, which owns the disposable broker. */
class MqttBenchAcceptance {
    @Test
    void runsSyntheticClientsAgainstDisposableBackendAndBroker() throws Exception {
        String python = env("BC_TEST_MQTT_PYTHON");
        String root = env("BC_TEST_MQTT_ROOT");
        String port = env("BC_TEST_MQTT_PORT");
        String ca = env("BC_TEST_MQTT_CA");
        String leases = env("BC_TEST_MQTT_LEASES");
        String broker = env("BC_TEST_MQTT_BROKER");
        String applicationPassword = "synthetic-mqtt-test-app-password";
        String migrationPassword = "synthetic-mqtt-test-migration-password";
        try (var database = new GenericContainer<>(DockerImageName.parse(
                "postgis/postgis@sha256:ddf0b93cca990ee0ed3e600fb1cd96855871455676ab7eebbc902352e31e4a8d"))
                .withExposedPorts(5432)
                .withCreateContainerCmdModifier(cmd -> cmd.getHostConfig().withPortBindings(
                        new PortBinding(Ports.Binding.bindIp("127.0.0.1"), ExposedPort.tcp(5432))))
                .withEnv("POSTGRES_DB", "blindcurve")
                .withEnv("POSTGRES_USER", "blindcurve_bootstrap")
                .withEnv("POSTGRES_PASSWORD", "synthetic-mqtt-test-bootstrap-password")
                .withEnv("BC_DB_APP_PASSWORD", applicationPassword)
                .withEnv("BC_DB_MIGRATION_PASSWORD", migrationPassword)
                .withCopyFileToContainer(MountableFile.forHostPath("docker/db/20-blindcurve-roles.sh", 0644),
                        "/docker-entrypoint-initdb.d/20-blindcurve-roles.sh")
                .waitingFor(Wait.forLogMessage(".*database system is ready to accept connections.*\\s", 2)
                        .withStartupTimeout(Duration.ofMinutes(2)))) {
            database.start();
            String jdbc = "jdbc:postgresql://%s:%d/blindcurve".formatted(database.getHost(), database.getMappedPort(5432));
            try (var backend = (ServletWebServerApplicationContext) new SpringApplicationBuilder(BlindCurveBackendApplication.class)
                    .profiles("test")
                    .run("--BC_DB_URL=" + jdbc, "--BC_DB_APP_PASSWORD=" + applicationPassword,
                            "--BC_DB_MIGRATION_PASSWORD=" + migrationPassword, "--BC_MQTT_LEASE_DIR=" + leases,
                            "--server.address=127.0.0.1", "--server.port=0")) {
                String backendPort = Integer.toString(backend.getWebServer().getPort());
                Path demoLog = Path.of(env("BC_TEST_MQTT_CLIENT_LOG"));
                var demo = new ProcessBuilder(python, "-u", "-m", "simulation.demo_mqtt", "--backend-port", backendPort,
                        "--broker-port", port, "--ca", ca, "--disposable-broker", broker, "--lease-directory", leases)
                        .directory(new java.io.File(root)).redirectErrorStream(true)
                        .redirectOutput(demoLog.toFile()).start();
                try {
                    assertThat(demo.waitFor(75, TimeUnit.SECONDS)).as("bounded MQTT bench execution").isTrue();
                    assertThat(demo.exitValue()).as("synthetic MQTT bench exit code").isZero();
                } finally {
                    if (demo.isAlive()) {
                        demo.destroyForcibly();
                        demo.waitFor(5, TimeUnit.SECONDS);
                    }
                    try (var lines = Files.lines(demoLog, java.nio.charset.Charset.defaultCharset())) {
                        lines.forEach(System.out::println);
                    }
                }
            }
        }
    }

    private static String env(String name) throws IOException {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IOException("Phase 4A test runner did not provide " + name);
        }
        return value;
    }
}
