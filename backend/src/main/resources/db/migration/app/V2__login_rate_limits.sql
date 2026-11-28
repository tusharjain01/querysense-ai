CREATE TABLE app.login_rate_limits (
    client_address inet PRIMARY KEY,
    attempts integer NOT NULL CHECK (attempts > 0),
    window_until timestamptz NOT NULL
);
CREATE INDEX login_rate_limits_expiry_idx ON app.login_rate_limits (window_until);
GRANT SELECT, INSERT, UPDATE, DELETE ON app.login_rate_limits TO querysense_app_runtime;
