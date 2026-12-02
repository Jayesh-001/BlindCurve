CREATE TABLE blindcurve.accounts (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    email text NOT NULL UNIQUE CHECK (email = lower(btrim(email)) AND length(email) BETWEEN 3 AND 254),
    display_name text NOT NULL CHECK (length(btrim(display_name)) BETWEEN 1 AND 80),
    password_hash text NOT NULL,
    role text NOT NULL DEFAULT 'USER' CHECK (role IN ('USER','MODERATOR','ADMIN')),
    status text NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE','DISABLED')),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE TRIGGER touch_updated_at BEFORE UPDATE ON blindcurve.accounts
    FOR EACH ROW EXECUTE FUNCTION blindcurve.touch_updated_at();
CREATE TABLE blindcurve.refresh_families (
    id uuid PRIMARY KEY,
    account_id uuid NOT NULL REFERENCES blindcurve.accounts(id),
    expires_at timestamptz NOT NULL,
    revoked_at timestamptz
);
CREATE INDEX refresh_families_expiry ON blindcurve.refresh_families(expires_at);
CREATE TABLE blindcurve.refresh_tokens (
    token_hash text PRIMARY KEY CHECK (token_hash ~ '^[0-9a-f]{64}$'),
    family_id uuid NOT NULL REFERENCES blindcurve.refresh_families(id) ON DELETE CASCADE,
    rotated_at timestamptz
);
CREATE INDEX refresh_tokens_family ON blindcurve.refresh_tokens(family_id);
CREATE INDEX refresh_families_account ON blindcurve.refresh_families(account_id);
CREATE FUNCTION blindcurve.revoke_changed_account_sessions() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog AS $$
BEGIN
    UPDATE blindcurve.refresh_families SET revoked_at = CURRENT_TIMESTAMP
        WHERE account_id = NEW.id AND revoked_at IS NULL;
    RETURN NEW;
END;
$$;
CREATE TRIGGER revoke_changed_account_sessions AFTER UPDATE OF role, status ON blindcurve.accounts
    FOR EACH ROW WHEN (OLD.role IS DISTINCT FROM NEW.role OR OLD.status IS DISTINCT FROM NEW.status)
    EXECUTE FUNCTION blindcurve.revoke_changed_account_sessions();
GRANT SELECT ON blindcurve.accounts TO blindcurve_app;
GRANT INSERT (email, display_name, password_hash) ON blindcurve.accounts TO blindcurve_app;
GRANT SELECT ON blindcurve.refresh_families, blindcurve.refresh_tokens TO blindcurve_app;
GRANT INSERT (id, account_id, expires_at), UPDATE (revoked_at) ON blindcurve.refresh_families TO blindcurve_app;
GRANT INSERT (token_hash, family_id), UPDATE (rotated_at) ON blindcurve.refresh_tokens TO blindcurve_app;
