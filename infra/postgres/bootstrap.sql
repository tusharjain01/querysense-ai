\set ON_ERROR_STOP on
\getenv app_owner_password APP_MIGRATION_PASSWORD
\getenv app_runtime_password APP_DB_PASSWORD
\getenv analytics_owner_password ANALYTICS_MIGRATION_PASSWORD
\getenv analytics_reader_password ANALYTICS_DB_PASSWORD

DO $$
BEGIN
    IF EXISTS (
        SELECT FROM pg_catalog.pg_roles AS role
        WHERE role.rolname IN ('querysense_app_owner', 'querysense_app_runtime',
                               'querysense_analytics_owner', 'querysense_analytics_reader')
          AND (NOT role.rolcanlogin OR role.rolinherit OR role.rolsuper OR role.rolcreatedb
               OR role.rolcreaterole OR role.rolreplication OR role.rolbypassrls
               OR EXISTS (SELECT FROM pg_catalog.pg_auth_members WHERE member = role.oid))
    ) THEN
        RAISE EXCEPTION 'Existing QuerySense login has unexpected role attributes or memberships';
    END IF;

    IF EXISTS (
        SELECT FROM pg_catalog.pg_database
        WHERE (datname = 'querysense_app' AND pg_catalog.pg_get_userbyid(datdba) <> 'querysense_app_owner')
           OR (datname = 'querysense_analytics' AND pg_catalog.pg_get_userbyid(datdba) <> 'querysense_analytics_owner')
    ) THEN
        RAISE EXCEPTION 'Existing QuerySense database has an unexpected owner';
    END IF;
END
$$;

SELECT format('CREATE ROLE %I LOGIN NOINHERIT PASSWORD %L', name, password)
FROM (VALUES
    ('querysense_app_owner', :'app_owner_password'),
    ('querysense_app_runtime', :'app_runtime_password'),
    ('querysense_analytics_owner', :'analytics_owner_password'),
    ('querysense_analytics_reader', :'analytics_reader_password')
) AS desired(name, password)
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = desired.name)
\gexec

SELECT format('CREATE DATABASE %I OWNER %I', name, owner)
FROM (VALUES
    ('querysense_app', 'querysense_app_owner'),
    ('querysense_analytics', 'querysense_analytics_owner')
) AS desired(name, owner)
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = desired.name)
\gexec

REVOKE ALL ON DATABASE querysense_app, querysense_analytics FROM PUBLIC;
GRANT CONNECT ON DATABASE querysense_app TO querysense_app_runtime;
GRANT CONNECT ON DATABASE querysense_analytics TO querysense_analytics_reader;
SELECT format('REVOKE CONNECT, TEMPORARY ON DATABASE %I FROM PUBLIC', datname)
FROM pg_database
WHERE datallowconn AND datname NOT IN ('querysense_app', 'querysense_analytics')
\gexec

ALTER ROLE querysense_app_runtime IN DATABASE querysense_app SET search_path = app, pg_catalog;
ALTER ROLE querysense_analytics_reader IN DATABASE querysense_analytics SET search_path = pg_catalog, analytics;
ALTER ROLE querysense_analytics_reader IN DATABASE querysense_analytics SET default_transaction_read_only = on;
ALTER ROLE querysense_analytics_reader IN DATABASE querysense_analytics SET statement_timeout = '5s';
ALTER ROLE querysense_analytics_reader IN DATABASE querysense_analytics SET lock_timeout = '1s';

\connect querysense_app
REVOKE ALL ON SCHEMA public FROM PUBLIC;
\connect querysense_analytics
REVOKE ALL ON SCHEMA public FROM PUBLIC;
-- Large objects have their own creation functions and do not require schema CREATE.
REVOKE EXECUTE ON FUNCTION pg_catalog.lo_creat(integer),
    pg_catalog.lo_create(oid), pg_catalog.lo_from_bytea(oid, bytea) FROM PUBLIC;
