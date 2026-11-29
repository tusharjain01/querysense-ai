\set ON_ERROR_STOP on
\i /opt/querysense/bootstrap.sql

\connect querysense_app
BEGIN;
SET LOCAL ROLE querysense_app_owner;
\i /opt/querysense/schema/app/V1__application_tables.sql
\i /opt/querysense/schema/app/V2__login_rate_limits.sql
\i /opt/querysense/schema/app/V3__conversation_idempotency.sql
\i /opt/querysense/schema/app/V4__audit_retention_and_history_indexes.sql
COMMIT;

\connect querysense_analytics
BEGIN;
SET LOCAL ROLE querysense_analytics_owner;
\i /opt/querysense/schema/analytics/V1__analytics_tables_and_views.sql
\i /opt/querysense/analytics-fixture.sql
COMMIT;
