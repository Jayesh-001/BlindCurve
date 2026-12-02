package com.blindcurve.backend.hazard.persistence;

import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class RoadGeometryCandidates {
    private final JdbcTemplate jdbc;

    public RoadGeometryCandidates(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Returns spatial candidates for review. Road identity requires separate evidence. */
    public List<UUID> nearby(double longitude, double latitude, double radiusMetres) {
        if (!Double.isFinite(longitude) || longitude < -180 || longitude > 180
                || !Double.isFinite(latitude) || latitude < -90 || latitude > 90
                || !Double.isFinite(radiusMetres) || radiusMetres <= 0) {
            throw new IllegalArgumentException("Invalid coordinates or radius.");
        }
        return jdbc.queryForList("""
                SELECT id
                FROM blindcurve.road_geometry_versions
                WHERE public.ST_DWithin(
                    centerline::public.geography,
                    public.ST_SetSRID(public.ST_MakePoint(?, ?), 4326)::public.geography,
                    ?
                )
                ORDER BY id
                """, UUID.class, longitude, latitude, radiusMetres);
    }
}
