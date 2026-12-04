-- Community pins are presentation data and have no relationship to directional hazard evidence.
CREATE TABLE blindcurve.manual_blind_curve_marks (
    id uuid PRIMARY KEY,
    marker_id uuid NOT NULL REFERENCES blindcurve.accounts(id),
    latitude double precision NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    longitude double precision NOT NULL CHECK (longitude >= -180 AND longitude < 180),
    reported_point public.geometry(Point, 4326) GENERATED ALWAYS AS
        (public.ST_SetSRID(public.ST_MakePoint(longitude, latitude), 4326)) STORED,
    source_reference text NOT NULL CHECK (length(btrim(source_reference)) BETWEEN 1 AND 250),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (latitude, longitude)
);

CREATE INDEX manual_blind_curve_marks_recent_idx
    ON blindcurve.manual_blind_curve_marks (created_at DESC, id DESC);

GRANT SELECT, INSERT ON blindcurve.manual_blind_curve_marks TO blindcurve_app;
