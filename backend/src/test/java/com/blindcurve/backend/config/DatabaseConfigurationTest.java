package com.blindcurve.backend.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

import static org.assertj.core.api.Assertions.assertThat;

class DatabaseConfigurationTest {
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withPropertyValues("spring.profiles.active=config-binding-unit-test")
            .withUserConfiguration(BindingConfiguration.class);

    @Test
    void rejectsMissingRuntimePassword() {
        runner.run(context -> assertThat(context).hasFailed());
    }

    @Test
    void acceptsSuppliedRuntimePassword() {
        runner.withPropertyValues("spring.datasource.password=synthetic-binding-test-only")
                .run(context -> assertThat(context).hasSingleBean(DatabaseConfiguration.class));
    }

    @Configuration(proxyBeanMethods = false)
    @Profile("config-binding-unit-test")
    @EnableConfigurationProperties(DatabaseConfiguration.class)
    static class BindingConfiguration {}
}
