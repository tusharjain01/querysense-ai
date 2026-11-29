#!/bin/sh
# Builds isolated Compose services with generated secrets, then optionally tests the combined image.
set -eu
cd "$(dirname "$0")/.."
umask 077
frontend_port=${SMOKE_FRONTEND_PORT:-5190}
combined_port=${SMOKE_COMBINED_PORT:-5191}
for port in "$frontend_port" "$combined_port"; do
    case "$port" in
        ''|*[!0-9]*) printf '%s\n' 'Smoke ports must be numeric.' >&2; exit 2 ;;
    esac
done
scratch=$(mktemp -d)
project="querysense-smoke-$$"
env_file="$scratch/env"

compose() (
    set -a
    . "$env_file"
    set +a
    LLM_PROVIDER=mock LLM_FALLBACK=none GEMINI_API_KEY= OPENROUTER_API_KEY= LLM_MODEL= OPENROUTER_MODEL= \
        SPRING_PROFILES_ACTIVE=dev AUTH_SECURE_COOKIES=false \
        docker compose -p "$project" --env-file "$env_file" -f compose.yaml -f compose.local.yaml "$@"
)

cleanup() {
    docker rm -f "$project-combined" >/dev/null 2>&1 || true
    if [ -s "$env_file" ]; then
        compose --profile app down --volumes >/dev/null 2>&1 || true
    fi
    rm -f "$scratch/env"
    rmdir "$scratch"
}

trap cleanup EXIT
for key in POSTGRES_PASSWORD APP_MIGRATION_PASSWORD APP_DB_PASSWORD ANALYTICS_MIGRATION_PASSWORD ANALYTICS_DB_PASSWORD; do
    value=$(openssl rand -hex 24)
    printf '%s=%s\n' "$key" "$value"
done > "$env_file"
jwt_secret=$(openssl rand -base64 32)
printf 'AUTH_JWT_SECRET=%s\nFRONTEND_PORT=%s\nLLM_PROVIDER=mock\nLLM_FALLBACK=none\n' \
    "$jwt_secret" "$frontend_port" >> "$env_file"

http() {
    curl --max-time 10 "$@"
}

if ! compose --profile app up -d --build --wait --wait-timeout 120; then
    compose logs --tail=35 postgres backend frontend
    exit 1
fi
base="http://127.0.0.1:$frontend_port"
http -fsS "$base/actuator/health/readiness" | grep -q '"status":"UP"'
http -fsS "$base/workspace" | grep -q 'id="root"'
http -fsS "$base/api/v1/auth/csrf" | grep -q '"token"'
test "$(http -sS -o /dev/null -w '%{http_code}' "$base/api/v1/conversations")" = 401
test "$(http -sS -o /dev/null -w '%{http_code}' "$base/assets/missing.js")" = 404
if [ "${RUN_API_SEQUENCE:-0}" = 1 ]; then
    python3 scripts/api-sequence.py --base-url "$base"
fi
for service in backend redis postgres; do
    container=$(compose --profile app ps -q "$service")
    bindings=$(docker inspect --format '{{len .HostConfig.PortBindings}}' "$container")
    if [ "$bindings" -ne 0 ]; then
        printf 'Unexpected published port for %s\n' "$service" >&2
        exit 1
    fi
done

if [ "$#" -gt 0 ]; then
    (
        set -a
        . "$env_file"
        set +a
        docker run -d --name "$project-combined" --network "${project}_default" --memory 512m \
            -p "127.0.0.1:$combined_port:10000" \
            -e PORT=10000 -e JAVA_TOOL_OPTIONS='-XX:MaxRAMPercentage=55' \
            -e APP_DB_URL=jdbc:postgresql://postgres:5432/querysense_app -e APP_DB_PASSWORD \
            -e ANALYTICS_DB_URL=jdbc:postgresql://postgres:5432/querysense_analytics -e ANALYTICS_DB_PASSWORD \
            -e APP_DB_POOL_SIZE=2 -e ANALYTICS_DB_POOL_SIZE=2 -e AUTH_JWT_SECRET \
            -e REDIS_HOST=redis -e LLM_PROVIDER=mock "$1" >/dev/null
    )
    base="http://127.0.0.1:$combined_port"
    curl -fsS --retry 24 --retry-all-errors --retry-delay 2 --max-time 5 \
        "$base/actuator/health/readiness" | grep -q '"status":"UP"'
    http -fsS "$base/workspace" | grep -q 'id="root"'
    http -fsS "$base/api/v1/auth/csrf" | grep -q '"token"'
    http -fsS -D - -o /dev/null "$base/api/v1/auth/csrf" | grep -qi '^set-cookie: querysense_csrf=.*; secure'
    status=$(http -sS -o /dev/null -w '%{http_code}' "$base/api/v1/conversations")
    test "$status" = 401
fi

printf '%s\n' 'Compose and requested deployment images passed HTTP smoke checks.'
