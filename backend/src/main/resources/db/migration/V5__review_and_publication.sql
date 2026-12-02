CREATE TABLE blindcurve.report_review_events (
    report_id uuid NOT NULL REFERENCES blindcurve.community_hazard_reports(id),
    revision integer NOT NULL CHECK (revision > 0),
    reviewer_id uuid NOT NULL REFERENCES blindcurve.accounts(id),
    previous_status text NOT NULL,
    decision text NOT NULL CHECK (decision IN ('UNDER_REVIEW','NEEDS_EVIDENCE','REVIEWED','REJECTED','WITHDRAWN')),
    reason text NOT NULL CHECK (length(btrim(reason)) BETWEEN 1 AND 500),
    decided_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (report_id, revision)
);

CREATE VIEW blindcurve.road_imports AS SELECT * FROM blindcurve.road_geometry_versions;
GRANT SELECT (id) ON blindcurve.road_imports TO blindcurve_app;
GRANT INSERT (route_key, segment_key, version_number, source_kind, source_reference,
    license_reference, geometry_sha256, centerline) ON blindcurve.road_imports TO blindcurve_app;
CREATE TABLE blindcurve.road_evidence (
    geometry_id uuid PRIMARY KEY,
    source_kind text NOT NULL,
    imported_by uuid NOT NULL REFERENCES blindcurve.accounts(id),
    evidence_reference text NOT NULL CHECK (length(btrim(evidence_reference)) BETWEEN 1 AND 500),
    map_error_m double precision NOT NULL CHECK (map_error_m BETWEEN 0 AND 25),
    length_m double precision NOT NULL CHECK (length_m > 0 AND length_m < 'Infinity'::double precision),
    approved_at timestamptz,
    valid_until timestamptz,
    revoked_at timestamptz,
    FOREIGN KEY (geometry_id, source_kind) REFERENCES blindcurve.road_geometry_versions(id, source_kind),
    CHECK ((approved_at IS NULL AND valid_until IS NULL) OR
           (source_kind = 'INDEPENDENT' AND approved_at IS NOT NULL AND valid_until IS NOT NULL AND valid_until > approved_at)),
    CHECK (revoked_at IS NULL OR (approved_at IS NOT NULL AND revoked_at >= approved_at))
);
GRANT SELECT ON blindcurve.road_evidence TO blindcurve_app;
GRANT INSERT (geometry_id, source_kind, imported_by, evidence_reference, map_error_m, length_m)
    ON blindcurve.road_evidence TO blindcurve_app;

-- Administrative evidence is entered by the operator after independent review.
-- The runtime role can read only the structured approval, not its private reference.
CREATE TABLE blindcurve.approved_hazard_evidence (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    geometry_id uuid NOT NULL REFERENCES blindcurve.road_evidence(geometry_id),
    geometry_sha256 text NOT NULL CHECK (geometry_sha256 ~ '^[0-9a-f]{64}$'),
    entry_m double precision NOT NULL CHECK (entry_m >= 0),
    exit_m double precision NOT NULL CHECK (exit_m > entry_m AND exit_m < 'Infinity'::double precision),
    directions integer[] NOT NULL CHECK (directions IN (ARRAY[-1], ARRAY[1], ARRAY[-1,1])),
    private_reference text NOT NULL CHECK (length(btrim(private_reference)) BETWEEN 1 AND 500),
    approved_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    valid_until timestamptz NOT NULL CHECK (valid_until > approved_at)
);
GRANT SELECT (id, geometry_id, geometry_sha256, entry_m, exit_m, directions, approved_at, valid_until)
    ON blindcurve.approved_hazard_evidence TO blindcurve_app;

CREATE TABLE blindcurve.hazard_dataset (
    singleton boolean PRIMARY KEY CHECK (singleton),
    version bigint NOT NULL CHECK (version >= 0),
    changed_at timestamptz NOT NULL
);
INSERT INTO blindcurve.hazard_dataset VALUES (true, 0, CURRENT_TIMESTAMP);
GRANT SELECT, UPDATE (version, changed_at) ON blindcurve.hazard_dataset TO blindcurve_app;

CREATE TABLE blindcurve.hazard_publications (
    version bigint PRIMARY KEY CHECK (version > 0),
    hazard_id uuid NOT NULL,
    geometry_id uuid NOT NULL REFERENCES blindcurve.road_evidence(geometry_id),
    report_id uuid REFERENCES blindcurve.community_hazard_reports(id),
    publisher_id uuid NOT NULL REFERENCES blindcurve.accounts(id),
    evidence_id uuid NOT NULL REFERENCES blindcurve.approved_hazard_evidence(id),
    entry_m double precision NOT NULL,
    exit_m double precision NOT NULL,
    directions integer[] NOT NULL CHECK (directions IN (ARRAY[-1], ARRAY[1], ARRAY[-1,1])),
    published_at timestamptz NOT NULL,
    valid_until timestamptz NOT NULL,
    approach_footprint public.geometry(LineString,4326) NOT NULL,
    retired_version bigint CHECK (retired_version > version),
    retired_by uuid REFERENCES blindcurve.accounts(id),
    retired_reason text CHECK (length(btrim(retired_reason)) BETWEEN 1 AND 500),
    CHECK ((retired_version IS NULL AND retired_by IS NULL AND retired_reason IS NULL)
        OR (retired_version IS NOT NULL AND retired_by IS NOT NULL AND retired_reason IS NOT NULL)),
    CHECK (entry_m >= 0 AND exit_m > entry_m AND exit_m < 'Infinity'::double precision),
    CHECK (valid_until > published_at)
);
CREATE UNIQUE INDEX one_unretired_hazard ON blindcurve.hazard_publications(hazard_id) WHERE retired_version IS NULL;
CREATE INDEX hazard_publication_geometry ON blindcurve.hazard_publications(geometry_id) WHERE retired_version IS NULL;
CREATE INDEX hazard_publication_retirements ON blindcurve.hazard_publications(retired_version, hazard_id)
    WHERE retired_version IS NOT NULL;
CREATE INDEX hazard_publication_footprint ON blindcurve.hazard_publications USING gist
    ((approach_footprint::public.geography)) WHERE retired_version IS NULL;
GRANT SELECT ON blindcurve.hazard_publications TO blindcurve_app;
GRANT INSERT (version, hazard_id, geometry_id, report_id, publisher_id, evidence_id,
    entry_m, exit_m, directions, published_at, valid_until, approach_footprint),
    UPDATE (retired_version, retired_by, retired_reason) ON blindcurve.hazard_publications TO blindcurve_app;

CREATE VIEW blindcurve.approved_road_versions AS
    SELECT g.id, g.route_key, g.segment_key, g.version_number, g.source_kind, g.source_reference,
           g.license_reference, g.geometry_sha256, g.centerline, e.evidence_reference,
           e.map_error_m, e.length_m, e.valid_until
    FROM blindcurve.road_geometry_versions g JOIN blindcurve.road_evidence e ON e.geometry_id = g.id
    WHERE e.source_kind = 'INDEPENDENT' AND e.approved_at <= CURRENT_TIMESTAMP AND e.revoked_at IS NULL
      AND NOT EXISTS (
          SELECT FROM blindcurve.road_geometry_versions newer
          JOIN blindcurve.road_evidence approved ON approved.geometry_id = newer.id
          WHERE newer.route_key = g.route_key AND newer.segment_key = g.segment_key
            AND newer.version_number > g.version_number AND approved.approved_at <= CURRENT_TIMESTAMP
      );
GRANT SELECT ON blindcurve.approved_road_versions TO blindcurve_app;

CREATE FUNCTION blindcurve.check_hazard_publication() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    IF NEW.version <> (SELECT version FROM blindcurve.hazard_dataset)
       OR NOT EXISTS (SELECT FROM blindcurve.accounts a
            WHERE a.id = NEW.publisher_id AND a.role = 'ADMIN' AND a.status = 'ACTIVE')
       OR NOT EXISTS (
        SELECT 1 FROM blindcurve.approved_road_versions road
        JOIN blindcurve.approved_hazard_evidence evidence ON evidence.geometry_id = road.id
        WHERE road.id = NEW.geometry_id AND road.valid_until >= NEW.valid_until
          AND road.length_m >= NEW.exit_m
          AND evidence.id = NEW.evidence_id AND evidence.geometry_sha256 = road.geometry_sha256
          AND evidence.entry_m = NEW.entry_m AND evidence.exit_m = NEW.exit_m
          AND evidence.directions = NEW.directions AND evidence.approved_at <= NEW.published_at
          AND evidence.valid_until >= NEW.valid_until
          AND (NOT (1 = ANY(NEW.directions)) OR NEW.entry_m >= 80)
          AND (NOT (-1 = ANY(NEW.directions)) OR NEW.exit_m + 80 <= road.length_m)
    ) OR (NEW.report_id IS NOT NULL AND NOT EXISTS (
        SELECT 1 FROM blindcurve.submitted_reports r
        WHERE r.id = NEW.report_id AND r.verification_status = 'REVIEWED'
    )) THEN
        RAISE EXCEPTION 'Publication evidence or geometry is ineligible' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER check_hazard_publication BEFORE INSERT ON blindcurve.hazard_publications
    FOR EACH ROW EXECUTE FUNCTION blindcurve.check_hazard_publication();

-- An approval and a publication acquire the same dataset lock. Retire existing hazards
-- first so supersession can never bypass the normal withdrawal/revision record.
CREATE FUNCTION blindcurve.check_road_approval() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    IF OLD.approved_at IS NOT NULL THEN
        IF OLD.revoked_at IS NOT NULL OR NEW.revoked_at IS NULL OR
           (to_jsonb(OLD) - 'revoked_at') IS DISTINCT FROM (to_jsonb(NEW) - 'revoked_at') THEN
            RAISE EXCEPTION 'Approved geometry evidence is immutable except for revocation' USING ERRCODE = '23514';
        END IF;
        RETURN NEW;
    END IF;
    IF NEW.approved_at IS NOT NULL THEN
        PERFORM 1 FROM blindcurve.hazard_dataset FOR UPDATE;
        IF EXISTS (
            SELECT FROM blindcurve.road_geometry_versions target
            JOIN blindcurve.road_geometry_versions older
              ON older.route_key = target.route_key AND older.segment_key = target.segment_key
            JOIN blindcurve.hazard_publications h ON h.geometry_id = older.id
            WHERE target.id = NEW.geometry_id AND older.id <> target.id
              AND h.retired_version IS NULL
        ) THEN
            RAISE EXCEPTION 'Withdraw active hazards before approving another geometry version'
                USING ERRCODE = '23514';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER check_road_approval BEFORE UPDATE ON blindcurve.road_evidence
    FOR EACH ROW EXECUTE FUNCTION blindcurve.check_road_approval();

CREATE FUNCTION blindcurve.check_dataset_revision() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    IF NEW.version <> OLD.version + 1 THEN
        RAISE EXCEPTION 'Dataset versions must advance by one' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER check_dataset_revision BEFORE UPDATE ON blindcurve.hazard_dataset
    FOR EACH ROW EXECUTE FUNCTION blindcurve.check_dataset_revision();

CREATE FUNCTION blindcurve.check_retirement() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    IF OLD.retired_version IS NOT NULL OR NEW.retired_version IS NULL
       OR NOT EXISTS (SELECT FROM blindcurve.accounts a
            WHERE a.id = NEW.retired_by AND a.role = 'ADMIN' AND a.status = 'ACTIVE')
       OR NEW.retired_version <> (SELECT version FROM blindcurve.hazard_dataset) THEN
        RAISE EXCEPTION 'Retirement is permanent and must use the current dataset revision' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
CREATE TRIGGER check_retirement BEFORE UPDATE ON blindcurve.hazard_publications
    FOR EACH ROW EXECUTE FUNCTION blindcurve.check_retirement();

CREATE FUNCTION blindcurve.decide_report(report uuid, expected integer, actor uuid, next_status text, feedback text)
RETURNS boolean LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
DECLARE
    prior text;
BEGIN
    IF NOT EXISTS (
        SELECT FROM blindcurve.accounts a WHERE a.id = actor AND a.role IN ('MODERATOR','ADMIN') AND a.status = 'ACTIVE'
    ) THEN
        RETURN false;
    END IF;
    PERFORM 1 FROM blindcurve.hazard_dataset FOR UPDATE;
    SELECT r.verification_status INTO prior FROM blindcurve.community_hazard_reports r
        WHERE r.id = report AND r.reporter_id IS NOT NULL AND r.reporter_id <> actor
          AND r.review_revision = expected FOR UPDATE;
    IF NOT FOUND OR NOT (
        (prior = 'PENDING' AND next_status IN ('UNDER_REVIEW','REJECTED')) OR
        (prior = 'UNDER_REVIEW' AND next_status IN ('NEEDS_EVIDENCE','REVIEWED','REJECTED')) OR
        (prior = 'NEEDS_EVIDENCE' AND next_status IN ('UNDER_REVIEW','REJECTED')) OR
        (prior = 'REVIEWED' AND next_status = 'WITHDRAWN' AND NOT EXISTS (
            SELECT FROM blindcurve.hazard_publications h WHERE h.report_id = report AND h.retired_version IS NULL
        ))
    ) THEN
        RETURN false;
    END IF;
    UPDATE blindcurve.community_hazard_reports
        SET verification_status = next_status, review_feedback = feedback, review_revision = expected + 1
        WHERE id = report;
    INSERT INTO blindcurve.report_review_events(report_id, revision, reviewer_id, previous_status, decision, reason)
        VALUES (report, expected + 1, actor, prior, next_status, feedback);
    RETURN true;
END;
$$;
REVOKE ALL ON FUNCTION blindcurve.decide_report(uuid, integer, uuid, text, text) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION blindcurve.decide_report(uuid, integer, uuid, text, text) TO blindcurve_app;

CREATE TABLE blindcurve.road_revocations (
    geometry_id uuid PRIMARY KEY REFERENCES blindcurve.road_evidence(geometry_id),
    operator_account uuid NOT NULL REFERENCES blindcurve.accounts(id),
    version bigint NOT NULL UNIQUE,
    reason text NOT NULL CHECK (length(btrim(reason)) BETWEEN 1 AND 500),
    revoked_at timestamptz NOT NULL
);
CREATE FUNCTION blindcurve.revoke_road(road_id uuid, operator_id uuid, explanation text) RETURNS bigint
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
DECLARE
    next_version bigint;
    event_time timestamptz := clock_timestamp();
BEGIN
    IF NOT EXISTS (SELECT FROM blindcurve.accounts a
        WHERE a.id = operator_id AND a.role = 'ADMIN' AND a.status = 'ACTIVE') THEN
        RAISE EXCEPTION 'An active administrator audit identity is required' USING ERRCODE = '23514';
    END IF;
    UPDATE blindcurve.hazard_dataset SET version = version + 1, changed_at = event_time
        WHERE singleton RETURNING version INTO next_version;
    UPDATE blindcurve.road_evidence SET revoked_at = event_time
        WHERE geometry_id = road_id AND approved_at IS NOT NULL AND revoked_at IS NULL;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'An approved, unrevoked road version is required' USING ERRCODE = '23514';
    END IF;
    INSERT INTO blindcurve.road_revocations VALUES (road_id, operator_id, next_version, explanation, event_time);
    UPDATE blindcurve.hazard_publications SET retired_version = next_version, retired_by = operator_id,
        retired_reason = 'Road evidence revoked' WHERE geometry_id = road_id AND retired_version IS NULL;
    RETURN next_version;
END;
$$;
REVOKE ALL ON FUNCTION blindcurve.revoke_road(uuid, uuid, text) FROM PUBLIC;
