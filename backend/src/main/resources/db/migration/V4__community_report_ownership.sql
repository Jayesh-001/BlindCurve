ALTER TABLE blindcurve.community_hazard_reports
    ADD COLUMN reporter_id uuid REFERENCES blindcurve.accounts(id),
    ADD COLUMN client_report_id uuid,
    ADD COLUMN accuracy_m double precision,
    ADD COLUMN description text CHECK (length(description) <= 500),
    ADD COLUMN observed_at timestamptz,
    ADD COLUMN review_feedback text CHECK (length(review_feedback) <= 500),
    ADD COLUMN review_revision integer NOT NULL DEFAULT 0 CHECK (review_revision >= 0),
    ADD CONSTRAINT report_accuracy CHECK (accuracy_m > 0 AND accuracy_m <= 500),
    ADD CONSTRAINT report_submission_identity CHECK (
        (reporter_id IS NULL AND client_report_id IS NULL AND observed_at IS NULL) OR
        (reporter_id IS NOT NULL AND client_report_id IS NOT NULL AND observed_at IS NOT NULL
         AND hazard_type = 'BLIND_TURN' AND location_source = 'CLIENT_REPORTED' AND verification_status <> 'VERIFIED')
    ),
    ADD CONSTRAINT report_idempotency UNIQUE (reporter_id, client_report_id);
ALTER TABLE blindcurve.community_hazard_reports
    DROP CONSTRAINT community_hazard_reports_verification_status_check,
    DROP CONSTRAINT community_hazard_reports_location_source_check,
    ADD CONSTRAINT community_hazard_reports_location_source_check CHECK (
        location_source IN ('DEVICE_GNSS','INDEPENDENT_OBSERVATION','SYNTHETIC_TEST','CLIENT_REPORTED')
    ),
    ADD CONSTRAINT community_hazard_reports_verification_status_check CHECK (
        verification_status IN ('PENDING','UNDER_REVIEW','NEEDS_EVIDENCE','REVIEWED','REJECTED','VERIFIED','WITHDRAWN')
    );
CREATE INDEX community_reports_owner_page
    ON blindcurve.community_hazard_reports(reporter_id, created_at DESC, id DESC);
CREATE INDEX community_reports_review_queue
    ON blindcurve.community_hazard_reports(verification_status, created_at DESC, id DESC);

CREATE VIEW blindcurve.submitted_reports AS
    SELECT * FROM blindcurve.community_hazard_reports WHERE reporter_id IS NOT NULL
    WITH LOCAL CHECK OPTION;
GRANT SELECT ON blindcurve.submitted_reports TO blindcurve_app;
GRANT INSERT (reporter_id, client_report_id, hazard_type, reported_point, location_source,
              accuracy_m, description, observed_at) ON blindcurve.submitted_reports TO blindcurve_app;
