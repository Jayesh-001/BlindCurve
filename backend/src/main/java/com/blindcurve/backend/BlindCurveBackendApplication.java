package com.blindcurve.backend;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class BlindCurveBackendApplication {
    public static void main(String[] args) {
        // pgJDBC sends the JVM default timezone in the PostgreSQL startup packet.
        System.setProperty("user.timezone", "UTC");
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        SpringApplication.run(BlindCurveBackendApplication.class, args);
    }
}
