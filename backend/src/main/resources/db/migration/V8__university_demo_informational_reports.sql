-- A system publication has its own audit identity and never creates a private approval.
ALTER TABLE blindcurve.informational_pin_revisions
    ADD COLUMN demo_report_id uuid REFERENCES blindcurve.community_hazard_reports(id),
    ALTER COLUMN actor_id DROP NOT NULL,
    ADD COLUMN audit_action text GENERATED ALWAYS AS
        (CASE WHEN actor_id IS NULL THEN 'SYSTEM_DEMO_PUBLISH' ELSE action END) STORED,
    ADD CONSTRAINT informational_audit_identity CHECK (
        actor_id IS NOT NULL OR (action = 'PUBLISH' AND revision = 1 AND demo_report_id IS NOT NULL)),
    ADD CONSTRAINT informational_source_exclusive CHECK (report_id IS NULL OR demo_report_id IS NULL);

CREATE UNIQUE INDEX informational_demo_one_pin
    ON blindcurve.informational_pin_revisions(demo_report_id) WHERE revision = 1 AND demo_report_id IS NOT NULL;

CREATE OR REPLACE FUNCTION blindcurve.require_informational_pin_admin() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
BEGIN
    IF NEW.actor_id IS NULL THEN
        PERFORM 1 FROM blindcurve.community_hazard_reports r
        WHERE r.id = NEW.demo_report_id AND r.reporter_id IS NOT NULL
          AND r.hazard_type = 'BLIND_TURN' AND r.hazard_type = NEW.category
          AND r.verification_status = 'PENDING' AND r.accuracy_m > 0 AND r.accuracy_m <= 50
          AND public.ST_Y(r.reported_point) = NEW.latitude AND public.ST_X(r.reported_point) = NEW.longitude;
        IF FOUND THEN RETURN NEW; END IF;
        RAISE EXCEPTION 'Invalid system publication' USING ERRCODE = '42501';
    END IF;
    PERFORM id FROM blindcurve.accounts
      WHERE id = NEW.actor_id AND role = 'ADMIN' AND status = 'ACTIVE' FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'An active administrator audit identity is required' USING ERRCODE = '42501';
    END IF;
    RETURN NEW;
END;
$$;

CREATE FUNCTION blindcurve.exclude_demo_reports_from_verified_publication() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
BEGIN
    IF EXISTS (SELECT FROM blindcurve.informational_pin_revisions WHERE demo_report_id = NEW.report_id) THEN
        RAISE EXCEPTION 'Demo reports cannot supply verified publication evidence' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION blindcurve.exclude_demo_reports_from_verified_publication() FROM PUBLIC;
CREATE TRIGGER exclude_demo_reports BEFORE INSERT ON blindcurve.hazard_publications
    FOR EACH ROW EXECUTE FUNCTION blindcurve.exclude_demo_reports_from_verified_publication();
