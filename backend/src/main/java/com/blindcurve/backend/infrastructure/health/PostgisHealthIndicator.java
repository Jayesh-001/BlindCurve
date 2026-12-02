package com.blindcurve.backend.infrastructure.health;

import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
public class PostgisHealthIndicator implements HealthIndicator {
    private final JdbcTemplate jdbc;

    public PostgisHealthIndicator(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Health health() {
        try {
            jdbc.queryForObject("SELECT public.postgis_lib_version()", String.class);
            return Health.up().build();
        } catch (DataAccessException exception) {
            return Health.down().build();
        }
    }
}
