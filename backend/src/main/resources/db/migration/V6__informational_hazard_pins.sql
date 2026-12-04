-- Standalone presentation feed. Its coordinates and revisions cannot feed directional hazard publication.
CREATE TABLE blindcurve.informational_pin_revisions (
    id uuid NOT NULL,
    revision integer NOT NULL CHECK (revision > 0),
    action text NOT NULL CHECK (action IN ('CREATE','EDIT','PUBLISH','WITHDRAW')),
    state text NOT NULL CHECK (state IN ('DRAFT','PUBLISHED','WITHDRAWN')),
    category text NOT NULL CHECK (category IN ('SHARP_BEND','HAIRPIN','BLIND_TURN','LANDSLIDE',
        'FALLEN_ROCK','POTHOLE','ROAD_DAMAGE','OBSTRUCTION','POOR_VISIBILITY')),
    latitude double precision NOT NULL CHECK (latitude BETWEEN -90 AND 90),
    longitude double precision NOT NULL CHECK (longitude BETWEEN -180 AND 180),
    description text NOT NULL CHECK (length(description) BETWEEN 1 AND 500),
    source text NOT NULL CHECK (length(source) BETWEEN 1 AND 250),
    evidence text NOT NULL CHECK (length(evidence) BETWEEN 1 AND 1000),
    valid_until timestamptz,
    actor_id uuid NOT NULL REFERENCES blindcurve.accounts(id),
    changed_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (id, revision),
    CHECK ((action IN ('CREATE','EDIT') AND state = 'DRAFT') OR
           (action = 'PUBLISH' AND state = 'PUBLISHED' AND valid_until > changed_at AND valid_until IS NOT NULL) OR
           (action = 'WITHDRAW' AND state = 'WITHDRAWN'))
);
GRANT SELECT, INSERT ON blindcurve.informational_pin_revisions TO blindcurve_app;

CREATE FUNCTION blindcurve.require_informational_pin_admin() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
BEGIN
    PERFORM id FROM blindcurve.accounts
      WHERE id = NEW.actor_id AND role = 'ADMIN' AND status = 'ACTIVE' FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'An active administrator audit identity is required' USING ERRCODE = '42501';
    END IF;
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION blindcurve.require_informational_pin_admin() FROM PUBLIC;
CREATE TRIGGER informational_pin_admin BEFORE INSERT ON blindcurve.informational_pin_revisions
    FOR EACH ROW EXECUTE FUNCTION blindcurve.require_informational_pin_admin();
