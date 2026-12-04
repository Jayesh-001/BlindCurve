-- Preserve V8 history and require explicit consent for new system publications.
ALTER TABLE blindcurve.community_hazard_reports
    ADD COLUMN allow_demo_publication boolean NOT NULL DEFAULT false;
CREATE OR REPLACE VIEW blindcurve.submitted_reports AS
    SELECT * FROM blindcurve.community_hazard_reports WHERE reporter_id IS NOT NULL
    WITH LOCAL CHECK OPTION;
GRANT INSERT (allow_demo_publication) ON blindcurve.submitted_reports TO blindcurve_app;

CREATE OR REPLACE FUNCTION blindcurve.require_informational_pin_admin() RETURNS trigger
LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
BEGIN
    IF NEW.actor_id IS NULL THEN
        PERFORM 1 FROM blindcurve.community_hazard_reports r
        WHERE r.id = NEW.demo_report_id AND r.reporter_id IS NOT NULL
          AND r.hazard_type = 'BLIND_TURN' AND r.hazard_type = NEW.category
          AND r.allow_demo_publication AND r.verification_status = 'PENDING' AND r.accuracy_m > 0 AND r.accuracy_m <= 50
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
