#!/bin/sh

# The image initializes PostGIS before this file and runs init files only for a fresh volume.
if [ -z "${BC_DB_APP_PASSWORD:-}" ] || [ -z "${BC_DB_MIGRATION_PASSWORD:-}" ] ||
   [ "$BC_DB_APP_PASSWORD" = "$BC_DB_MIGRATION_PASSWORD" ] ||
   [ "$BC_DB_APP_PASSWORD" = "$POSTGRES_PASSWORD" ] ||
   [ "$BC_DB_MIGRATION_PASSWORD" = "$POSTGRES_PASSWORD" ]; then
    printf '%s\n' 'Set three distinct database passwords before initializing BlindCurve.' >&2
    exit 1
fi

psql -X --set=ON_ERROR_STOP=1 --username="$POSTGRES_USER" --dbname="$POSTGRES_DB" <<'SQL'
\getenv migration_password BC_DB_MIGRATION_PASSWORD
\getenv app_password BC_DB_APP_PASSWORD
BEGIN;
SET LOCAL log_min_error_statement = 'panic';
SET LOCAL log_statement = 'none';
SELECT public.postgis_lib_version();
CREATE ROLE blindcurve_migrator LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD :'migration_password';
CREATE ROLE blindcurve_app LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD :'app_password';

REVOKE ALL ON DATABASE blindcurve FROM PUBLIC;
GRANT CONNECT ON DATABASE blindcurve TO blindcurve_migrator, blindcurve_app;
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE ON SCHEMA public TO blindcurve_migrator, blindcurve_app;
CREATE SCHEMA blindcurve AUTHORIZATION blindcurve_migrator;
COMMIT;
SQL
