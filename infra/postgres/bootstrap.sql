\set ON_ERROR_STOP on
\getenv app_owner_password APP_MIGRATION_PASSWORD
\getenv app_runtime_password APP_DB_PASSWORD
\getenv analytics_owner_password ANALYTICS_MIGRATION_PASSWORD
\getenv analytics_reader_password ANALYTICS_DB_PASSWORD

\if :{?neon}
SELECT set_config('querysense.neon_bootstrap', 'on', false);
\endif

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
        WHERE (datname = 'querysense_app' AND pg_catalog.pg_get_userbyid(datdba) <> CASE
                WHEN current_setting('querysense.neon_bootstrap', true) = 'on' THEN current_user::text
                ELSE 'querysense_app_owner' END)
           OR (datname = 'querysense_analytics' AND pg_catalog.pg_get_userbyid(datdba) <> CASE
                WHEN current_setting('querysense.neon_bootstrap', true) = 'on' THEN current_user::text
                ELSE 'querysense_analytics_owner' END)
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

\if :{?neon}
SELECT format('CREATE DATABASE %I', name)
FROM (VALUES ('querysense_app'), ('querysense_analytics')) AS desired(name)
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = desired.name)
\gexec
\else
SELECT format('CREATE DATABASE %I OWNER %I', name, owner)
FROM (VALUES
    ('querysense_app', 'querysense_app_owner'),
    ('querysense_analytics', 'querysense_analytics_owner')
) AS desired(name, owner)
WHERE NOT EXISTS (SELECT FROM pg_database WHERE datname = desired.name)
\gexec
\endif

REVOKE ALL ON DATABASE querysense_app, querysense_analytics FROM PUBLIC;
GRANT CONNECT ON DATABASE querysense_app TO querysense_app_runtime;
GRANT CONNECT ON DATABASE querysense_analytics TO querysense_analytics_reader;
\if :{?neon}
GRANT CONNECT, CREATE ON DATABASE querysense_app TO querysense_app_owner;
GRANT CONNECT, CREATE ON DATABASE querysense_analytics TO querysense_analytics_owner;
\else
SELECT format('REVOKE CONNECT, TEMPORARY ON DATABASE %I FROM PUBLIC', datname)
FROM pg_database
WHERE datallowconn AND datname NOT IN ('querysense_app', 'querysense_analytics')
\gexec
\endif

ALTER ROLE querysense_app_runtime IN DATABASE querysense_app SET search_path = app, pg_catalog;
ALTER ROLE querysense_analytics_reader IN DATABASE querysense_analytics SET search_path = pg_catalog, analytics;
ALTER ROLE querysense_analytics_reader IN DATABASE querysense_analytics SET default_transaction_read_only = on;
ALTER ROLE querysense_analytics_reader IN DATABASE querysense_analytics SET statement_timeout = '5s';
ALTER ROLE querysense_analytics_reader IN DATABASE querysense_analytics SET lock_timeout = '1s';

\connect querysense_app
REVOKE ALL ON SCHEMA public FROM PUBLIC;
\if :{?install_pgvector}
BEGIN;
CREATE SCHEMA IF NOT EXISTS vector_store;
REVOKE ALL ON SCHEMA vector_store FROM PUBLIC;
DO $$
BEGIN
    IF EXISTS (
        SELECT FROM pg_namespace WHERE nspname = 'vector_store'
        AND (pg_get_userbyid(nspowner) <> current_user OR EXISTS (
            SELECT FROM aclexplode(nspacl) WHERE privilege_type = 'CREATE' AND grantee <> nspowner
        ))
    ) THEN
        RAISE EXCEPTION 'The vector_store schema must be managed exclusively by the bootstrap admin';
    END IF;
    IF EXISTS (
        SELECT FROM pg_extension WHERE extname = 'vector' AND extnamespace <> 'vector_store'::regnamespace
    ) THEN
        RAISE EXCEPTION 'The existing vector extension must be moved to vector_store by the administrator';
    END IF;
END
$$;
CREATE EXTENSION IF NOT EXISTS vector WITH SCHEMA vector_store;
GRANT USAGE ON SCHEMA vector_store TO querysense_app_owner, querysense_app_runtime;
COMMIT;
\endif
\connect querysense_analytics
REVOKE ALL ON SCHEMA public FROM PUBLIC;
-- Neon administrators cannot modify grants on built-in pg_catalog functions.
\if :{?neon}
\else
-- Large objects have their own creation functions and do not require schema CREATE.
REVOKE EXECUTE ON FUNCTION pg_catalog.lo_creat(integer),
    pg_catalog.lo_create(oid), pg_catalog.lo_from_bytea(oid, bytea) FROM PUBLIC;
\endif
