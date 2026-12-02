-- PostGIS is provisioned in public before Flyway runs under blindcurve_migrator.
CREATE TABLE blindcurve.community_hazard_reports (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    hazard_type text NOT NULL CHECK (length(btrim(hazard_type)) > 0),
    reported_point public.geometry(Point, 4326) NOT NULL,
    location_source text NOT NULL CHECK (location_source IN (
        'DEVICE_GNSS', 'INDEPENDENT_OBSERVATION', 'SYNTHETIC_TEST'
    )),
    verification_status text NOT NULL DEFAULT 'PENDING'
        CHECK (verification_status IN ('PENDING', 'VERIFIED', 'REJECTED')),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (updated_at >= created_at),
    CHECK (
        NOT public.ST_IsEmpty(reported_point)
        AND public.ST_X(reported_point) BETWEEN -180 AND 180
        AND public.ST_Y(reported_point) BETWEEN -90 AND 90
    )
);

CREATE TABLE blindcurve.road_geometry_versions (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    route_key text NOT NULL CHECK (length(btrim(route_key)) > 0),
    segment_key text NOT NULL CHECK (length(btrim(segment_key)) > 0),
    version_number integer NOT NULL CHECK (version_number > 0),
    source_kind text NOT NULL CHECK (source_kind IN ('INDEPENDENT', 'SYNTHETIC_TEST')),
    source_reference text NOT NULL CHECK (length(btrim(source_reference)) > 0),
    license_reference text NOT NULL CHECK (length(btrim(license_reference)) > 0),
    geometry_sha256 text NOT NULL CHECK (geometry_sha256 ~ '^[0-9a-f]{64}$'),
    centerline public.geometry(LineString, 4326) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (route_key, segment_key, version_number),
    UNIQUE (id, source_kind),
    CHECK (updated_at >= created_at),
    CHECK (
        NOT public.ST_IsEmpty(centerline) AND public.ST_IsValid(centerline)
        AND public.ST_XMin(public.Box3D(centerline)) >= -180
        AND public.ST_XMax(public.Box3D(centerline)) <= 180
        AND public.ST_YMin(public.Box3D(centerline)) >= -90
        AND public.ST_YMax(public.Box3D(centerline)) <= 90
    )
);

CREATE TABLE blindcurve.verified_hazard_zones (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    road_geometry_version_id uuid NOT NULL,
    geometry_source_kind text NOT NULL,
    zone public.geometry(Polygon, 4326) NOT NULL,
    verification_status text NOT NULL DEFAULT 'DRAFT'
        CHECK (verification_status IN ('DRAFT', 'VERIFIED', 'WITHDRAWN')),
    verification_reference text,
    verified_at timestamptz,
    zone_start_m double precision NOT NULL,
    zone_end_m double precision NOT NULL,
    increasing_approach_start_m double precision NOT NULL,
    decreasing_approach_start_m double precision NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    FOREIGN KEY (road_geometry_version_id, geometry_source_kind)
        REFERENCES blindcurve.road_geometry_versions (id, source_kind),
    CHECK (updated_at >= created_at),
    CHECK (
        verification_status = 'DRAFT' OR (
            geometry_source_kind = 'INDEPENDENT'
            AND verification_reference IS NOT NULL AND length(btrim(verification_reference)) > 0
            AND verified_at IS NOT NULL
        )
    ),
    CHECK (
        0 <= increasing_approach_start_m
        AND increasing_approach_start_m < zone_start_m
        AND zone_start_m < zone_end_m
        AND zone_end_m < decreasing_approach_start_m
        AND decreasing_approach_start_m < 'Infinity'::double precision
    ),
    CHECK (
        NOT public.ST_IsEmpty(zone) AND public.ST_IsValid(zone)
        AND public.ST_XMin(public.Box3D(zone)) >= -180
        AND public.ST_XMax(public.Box3D(zone)) <= 180
        AND public.ST_YMin(public.Box3D(zone)) >= -90
        AND public.ST_YMax(public.Box3D(zone)) <= 90
    )
);

CREATE INDEX community_hazard_reports_point_gix
    ON blindcurve.community_hazard_reports USING gist ((reported_point::public.geography));
CREATE INDEX road_geometry_versions_centerline_gix
    ON blindcurve.road_geometry_versions USING gist ((centerline::public.geography));
CREATE INDEX verified_hazard_zones_zone_gix
    ON blindcurve.verified_hazard_zones USING gist ((zone::public.geography));

CREATE FUNCTION blindcurve.touch_updated_at() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    NEW.created_at := OLD.created_at;
    NEW.updated_at := GREATEST(OLD.updated_at, statement_timestamp());
    RETURN NEW;
END;
$$;

CREATE TRIGGER touch_updated_at BEFORE UPDATE ON blindcurve.community_hazard_reports
    FOR EACH ROW EXECUTE FUNCTION blindcurve.touch_updated_at();
CREATE TRIGGER touch_updated_at BEFORE UPDATE ON blindcurve.road_geometry_versions
    FOR EACH ROW EXECUTE FUNCTION blindcurve.touch_updated_at();
CREATE TRIGGER touch_updated_at BEFORE UPDATE ON blindcurve.verified_hazard_zones
    FOR EACH ROW EXECUTE FUNCTION blindcurve.touch_updated_at();
