package com.blindcurve.backend.config;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties("spring.datasource")
public class DatabaseConfiguration {
    @NotBlank
    private final String password;

    public DatabaseConfiguration(String password) {
        this.password = password;
    }
}
