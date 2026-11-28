CREATE SCHEMA app;
REVOKE EXECUTE ON ALL FUNCTIONS IN SCHEMA app FROM PUBLIC;
ALTER DEFAULT PRIVILEGES REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;

CREATE TABLE app.users (
    id uuid PRIMARY KEY,
    email varchar(254) NOT NULL UNIQUE CHECK (email <> '' AND email = lower(btrim(email))),
    password_hash text NOT NULL CHECK (password_hash <> ''),
    enabled boolean NOT NULL DEFAULT true,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE app.refresh_tokens (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES app.users (id),
    token_hash text NOT NULL UNIQUE CHECK (token_hash <> ''),
    family_id uuid NOT NULL,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    expires_at timestamptz NOT NULL CHECK (expires_at > created_at),
    revoked_at timestamptz CHECK (revoked_at >= created_at),
    replaced_by uuid UNIQUE CHECK (replaced_by <> id),
    UNIQUE (id, user_id, family_id),
    FOREIGN KEY (replaced_by, user_id, family_id)
        REFERENCES app.refresh_tokens (id, user_id, family_id)
);
CREATE INDEX refresh_tokens_user_family_idx ON app.refresh_tokens (user_id, family_id);
CREATE INDEX refresh_tokens_expiration_idx ON app.refresh_tokens (expires_at);

CREATE TABLE app.conversations (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES app.users (id),
    title varchar(200) NOT NULL CHECK (btrim(title) <> ''),
    version bigint NOT NULL DEFAULT 0 CHECK (version >= 0),
    status varchar(32) NOT NULL DEFAULT 'CREATED'
        CHECK (status IN ('CREATED', 'ANALYZING', 'AWAITING_CLARIFICATION',
                          'GENERATING_SQL', 'VALIDATING', 'EXECUTING', 'COMPLETED', 'FAILED')),
    active_turn_id uuid,
    lease_until timestamptz,
    deleted_at timestamptz,
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK ((active_turn_id IS NULL) = (lease_until IS NULL))
);
CREATE INDEX conversations_owner_updated_idx
    ON app.conversations (user_id, updated_at DESC, id DESC);
CREATE INDEX conversations_active_lease_idx ON app.conversations (lease_until)
    WHERE lease_until IS NOT NULL;

CREATE TABLE app.messages (
    id uuid PRIMARY KEY,
    conversation_id uuid NOT NULL REFERENCES app.conversations (id),
    turn_id uuid NOT NULL,
    role varchar(16) NOT NULL CHECK (role IN ('USER', 'ASSISTANT')),
    content text NOT NULL CHECK (btrim(content) <> ''),
    response_type varchar(32) CHECK (response_type IN
        ('NEEDS_CLARIFICATION', 'COMPLETED', 'UNSUPPORTED_QUERY', 'FAILED')),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (role <> 'USER' OR response_type IS NULL)
);
CREATE INDEX messages_conversation_created_idx ON app.messages (conversation_id, created_at, id);

CREATE TABLE app.query_history (
    id uuid PRIMARY KEY,
    conversation_id uuid NOT NULL REFERENCES app.conversations (id),
    client_message_id uuid NOT NULL,
    request_hash text NOT NULL CHECK (request_hash <> ''),
    status varchar(32) NOT NULL CHECK (status IN
        ('PROCESSING', 'NEEDS_CLARIFICATION', 'COMPLETED', 'UNSUPPORTED_QUERY', 'FAILED')),
    intent jsonb CHECK (jsonb_typeof(intent) = 'object'),
    sql_template text,
    parameters jsonb CHECK (jsonb_typeof(parameters) = 'object'),
    bounded_result jsonb CHECK (jsonb_typeof(bounded_result) = 'object'),
    assumptions jsonb CHECK (jsonb_typeof(assumptions) = 'array'),
    metrics jsonb CHECK (jsonb_typeof(metrics) = 'object'),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
    UNIQUE (conversation_id, client_message_id)
);
CREATE INDEX query_history_conversation_created_idx
    ON app.query_history (conversation_id, created_at DESC, id DESC);

CREATE TABLE app.audit_events (
    id uuid PRIMARY KEY,
    user_id uuid REFERENCES app.users (id) ON DELETE SET NULL,
    action varchar(64) NOT NULL CHECK (btrim(action) <> ''),
    resource_id uuid,
    outcome varchar(16) NOT NULL CHECK (outcome IN ('SUCCESS', 'DENIED', 'FAILURE')),
    trace_id varchar(64) NOT NULL CHECK (btrim(trace_id) <> ''),
    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX audit_events_user_created_idx ON app.audit_events (user_id, created_at DESC);
CREATE INDEX audit_events_trace_idx ON app.audit_events (trace_id);

GRANT USAGE ON SCHEMA app TO querysense_app_runtime;
GRANT SELECT, INSERT, UPDATE, DELETE ON app.users, app.refresh_tokens, app.conversations,
    app.messages, app.query_history TO querysense_app_runtime;
GRANT SELECT, INSERT ON app.audit_events TO querysense_app_runtime;
