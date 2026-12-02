-- Independently authored test-only coordinates near the equator and prime meridian.
-- These points do not represent road observations. The digest is a synthetic placeholder.
INSERT INTO blindcurve.community_hazard_reports (id, hazard_type, reported_point, location_source)
VALUES ('00000000-0000-4000-8000-000000000001', 'BLIND_TURN',
        public.ST_GeomFromText('POINT(0.01 0)', 4326), 'SYNTHETIC_TEST');

INSERT INTO blindcurve.road_geometry_versions (
    id, route_key, segment_key, version_number, source_kind,
    source_reference, license_reference, geometry_sha256, centerline
) VALUES
    ('00000000-0000-4000-8000-000000000002', 'synthetic-fixture', 'near', 1, 'SYNTHETIC_TEST',
     'synthetic-fixture', 'test-only', repeat('a', 64),
     public.ST_GeomFromText('LINESTRING(0.01 -0.002,0.01 0.002)', 4326)),
    ('00000000-0000-4000-8000-000000000003', 'synthetic-fixture', 'far', 1, 'SYNTHETIC_TEST',
     'synthetic-fixture', 'test-only', repeat('b', 64),
     public.ST_GeomFromText('LINESTRING(0.03 -0.002,0.03 0.002)', 4326));
