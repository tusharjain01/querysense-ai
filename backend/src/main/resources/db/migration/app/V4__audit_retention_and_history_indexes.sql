GRANT DELETE ON app.audit_events TO querysense_app_runtime;

CREATE INDEX IF NOT EXISTS query_history_status_created_idx
    ON app.query_history (status, created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS audit_events_created_idx
    ON app.audit_events (created_at);
