#!/bin/sh
set -eu

: "${DATABASE_URL:?Export the direct Neon connection string from .env}"
: "${APP_MIGRATION_PASSWORD:?Export APP_MIGRATION_PASSWORD}"
: "${APP_DB_PASSWORD:?Export APP_DB_PASSWORD}"
: "${ANALYTICS_MIGRATION_PASSWORD:?Export ANALYTICS_MIGRATION_PASSWORD}"
: "${ANALYTICS_DB_PASSWORD:?Export ANALYTICS_DB_PASSWORD}"

exec python3 - <<'PY'
import os
from urllib.parse import unquote, urlsplit

try:
    url = urlsplit(os.environ["DATABASE_URL"])
    if (url.scheme not in {"postgres", "postgresql"} or not url.hostname
            or not url.hostname.endswith(".neon.tech") or "-pooler." in url.hostname
            or url.port not in {None, 5432} or not url.username or not url.password):
        raise ValueError
except ValueError:
    raise SystemExit("DATABASE_URL must be a direct Neon connection string with login credentials.")

env = dict(os.environ)
env.update(PGHOST=url.hostname, PGPORT="5432", PGUSER=unquote(url.username),
           PGPASSWORD=unquote(url.password), PGDATABASE=unquote(url.path.lstrip("/")) or "neondb",
           PGSSLMODE="require", PGCHANNELBINDING="require", PGCONNECT_TIMEOUT="15")
os.execvpe("psql", ["psql", "-X", "-w", "-v", "ON_ERROR_STOP=1", "-v", "neon=1",
                   "-v", "install_pgvector=1", "-f", "infra/postgres/bootstrap.sql"], env)
PY
