-- Preserve existing audit rows, and keep a single informational pin history for each approved report.
ALTER TABLE blindcurve.informational_pin_revisions
    ADD COLUMN report_id uuid,
    ADD COLUMN report_revision integer,
    ADD CONSTRAINT informational_report_pair CHECK ((report_id IS NULL) = (report_revision IS NULL)),
    ADD CONSTRAINT informational_report_review FOREIGN KEY (report_id, report_revision)
        REFERENCES blindcurve.report_review_events(report_id, revision);

CREATE UNIQUE INDEX informational_report_one_pin
    ON blindcurve.informational_pin_revisions(report_id) WHERE revision = 1 AND report_id IS NOT NULL;

CREATE OR REPLACE FUNCTION blindcurve.decide_report(report uuid, expected integer, actor uuid, next_status text, feedback text)
RETURNS boolean LANGUAGE plpgsql SECURITY DEFINER SET search_path = pg_catalog AS $$
DECLARE
    prior text;
BEGIN
    PERFORM 1 FROM blindcurve.hazard_dataset FOR UPDATE;
    PERFORM a.id FROM blindcurve.accounts a
        WHERE a.id = actor AND a.role = 'ADMIN' AND a.status = 'ACTIVE' FOR SHARE;
    IF NOT FOUND THEN
        RETURN false;
    END IF;
    SELECT r.verification_status INTO prior FROM blindcurve.community_hazard_reports r
        WHERE r.id = report AND r.reporter_id IS NOT NULL AND r.reporter_id <> actor
          AND r.review_revision = expected FOR UPDATE;
    IF NOT FOUND OR NOT (
        (prior = 'PENDING' AND next_status IN ('UNDER_REVIEW','REVIEWED','REJECTED')) OR
        (prior = 'UNDER_REVIEW' AND next_status IN ('NEEDS_EVIDENCE','REVIEWED','REJECTED')) OR
        (prior = 'NEEDS_EVIDENCE' AND next_status IN ('UNDER_REVIEW','REVIEWED','REJECTED')) OR
        (prior = 'REVIEWED' AND next_status = 'WITHDRAWN' AND NOT EXISTS (
            SELECT FROM blindcurve.hazard_publications h WHERE h.report_id = report AND h.retired_version IS NULL
        ) AND NOT EXISTS (
            SELECT FROM (
                SELECT DISTINCT ON (pin.id) pin.state, pin.valid_until
                FROM blindcurve.informational_pin_revisions pin WHERE pin.report_id = report
                ORDER BY pin.id, pin.revision DESC
            ) latest WHERE latest.state = 'PUBLISHED' AND latest.valid_until > statement_timestamp()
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
