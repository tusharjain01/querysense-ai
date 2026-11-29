#!/usr/bin/env python3
"""Run the Swagger security/cache sequence with disposable synthetic accounts."""
import argparse
import http.cookiejar
import json
import secrets
import sys
import uuid
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import HTTPCookieProcessor, HTTPRedirectHandler, Request, build_opener

PRODUCTION = "https://querysense-ai.onrender.com"
AUTH = "/api/v1/auth"
CONVERSATIONS = "/api/v1/conversations"
CACHE_METRIC = "/actuator/metrics/querysense.cache.access?tag=result%3Ahit"


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def check(condition, message):
    if not condition:
        raise RuntimeError(message)


class Session:
    def __init__(self, base):
        self.base = base
        self.cookies = http.cookiejar.CookieJar()
        self.http = build_opener(NoRedirect(), HTTPCookieProcessor(self.cookies))
        self.csrf = self.token = None

    def request(self, method, path, status=200, body=None, *, csrf=False, key=None, code=None):
        headers = {"Accept": "application/json"}
        if self.token:
            headers["Authorization"] = "Bearer " + self.token
        if csrf:
            headers["X-XSRF-TOKEN"] = self.csrf
        if key:
            headers["Idempotency-Key"] = key
        data = None
        if body is not None:
            headers["Content-Type"] = "application/json"
            data = json.dumps(body).encode()
        try:
            response = self.http.open(Request(self.base + path, data, headers, method=method), timeout=120)
        except HTTPError as error:
            response = error
        with response:
            actual = response.status
            data = response.read()
            mime = response.headers.get_content_type()
            payload = json.loads(data) if data and mime == "application/json" else None
            label = f"{method} {urlsplit(path).path}"
            expected = (status,) if isinstance(status, int) else status
            check(actual in expected, f"{label}: expected {expected}, got {actual}"
                  + (f" ({payload.get('code', 'no API error code')})" if isinstance(payload, dict) else ""))
            if code:
                check(isinstance(payload, dict) and payload.get("code") == code, f"{label}: expected {code}")
            print(f"{actual} {label}", flush=True)
            return payload, response.headers

    def new_csrf(self):
        self.csrf = self.request("GET", AUTH + "/csrf")[0]["token"]

    def sign_up(self):
        self.new_csrf()
        credentials = {"email": f"api-smoke-{uuid.uuid4().hex}@example.invalid",
                       "password": secrets.token_urlsafe(24)}
        self.request("POST", AUTH + "/register", 201, credentials, csrf=True)
        self.token = self.request("POST", AUTH + "/login", body=credentials, csrf=True)[0]["accessToken"]

    def cookie(self, name):
        return next((cookie.value for cookie in self.cookies if cookie.name == name), None)

    def cache_hits(self):
        data, _ = self.request("GET", CACHE_METRIC, (200, 404))
        if not data or "measurements" not in data:
            return None
        return next((item["value"] for item in data["measurements"] if item["statistic"] == "COUNT"), None)


def turn(session, path, conversation, content):
    data = {"content": content, "expectedVersion": conversation["version"]}
    key = str(uuid.uuid4())
    outcome, _ = session.request("POST", path, 201, data, key=key)
    replay, _ = session.request("POST", path, 201, data, key=key)
    check(outcome["userMessage"]["id"] == replay["userMessage"]["id"]
          and outcome.get("queryId") == replay.get("queryId"), "Idempotent replay returned a different turn")
    return outcome


def run(base, question, answers):
    guest, owner, outsider = (Session(base) for _ in range(3))
    conversation = None
    try:
        for endpoint in ("liveness", "readiness", ""):
            suffix = "/" + endpoint if endpoint else ""
            health, _ = guest.request("GET", "/actuator/health" + suffix)
            check(health.get("status") == "UP", "Health status was not UP")
        guest.request("GET", CONVERSATIONS, 401, code="UNAUTHENTICATED")
        guest.request("POST", AUTH + "/refresh", 403, code="CSRF_INVALID")
        owner.sign_up()
        outsider.sign_up()
        owner.request("GET", AUTH + "/me")
        owner.request("GET", "/api/v1/schema")
        owner.request("GET", "/api/v1/schema/glossary")

        conversation, _ = owner.request("POST", CONVERSATIONS, 201, {"title": "Synthetic API smoke"})
        path = CONVERSATIONS + "/" + conversation["id"]
        owner.request("GET", CONVERSATIONS)
        outsider.request("GET", path, 404)
        before = owner.cache_hits()
        for _ in range(2):
            current, _ = owner.request("GET", path)
            check(current["version"] == conversation["version"], "Repeated reads returned a stale version")
        after = owner.cache_hits()
        check(after is not None and after >= (before or 0) + 2,
              "Cache hit counter did not increase by two; check Redis and metric routing")
        print("PASS Redis cache-hit counter increased", flush=True)

        updated, _ = owner.request("PATCH", path, body={"title": "Synthetic API smoke renamed",
                                                       "expectedVersion": conversation["version"]})
        owner.request("PATCH", path, 409, {"title": "Stale write", "expectedVersion": conversation["version"]},
                      code="SESSION_VERSION_CONFLICT")
        reread, _ = owner.request("GET", path)
        check(reread["version"] == updated["version"] and reread["title"] == updated["title"],
              "Read after rename returned stale data")
        outcome = turn(owner, path + "/messages", updated, question)
        for answer in answers:
            if not outcome.get("clarification"):
                break
            outcome = turn(owner, path + "/messages", outcome["conversation"], answer)
        check(outcome.get("queryId") and outcome.get("result") is not None,
              "Scenario did not produce a query result; supply a supported --question and --answer values")
        owner.request("GET", path + "/messages")
        owner.request("GET", "/api/v1/queries")
        query = "/api/v1/queries/" + outcome["queryId"]
        owner.request("GET", query)
        outsider.request("GET", query, 404)
        _, headers = owner.request("GET", query + "/export")
        check(headers.get_content_type() == "text/csv" and "no-store" in headers.get("Cache-Control", ""),
              "CSV response must be text/csv with no-store")
        owner.request("DELETE", path, 204)
        owner.request("GET", path, 404)
        conversation = None

        owner.token = None
        owner.new_csrf()
        previous = owner.cookie("querysense_refresh")
        owner.token = owner.request("POST", AUTH + "/refresh", csrf=True)[0]["accessToken"]
        rotated = owner.cookie("querysense_refresh")
        check(previous and rotated and previous != rotated, "Refresh cookie did not rotate")
        owner.request("GET", AUTH + "/me")
        owner.token = None
        owner.new_csrf()
        owner.request("POST", AUTH + "/logout", 204, csrf=True)
        owner.request("POST", AUTH + "/refresh", 401, csrf=True)
    finally:
        try:
            if conversation and owner.token:
                owner.request("DELETE", CONVERSATIONS + "/" + conversation["id"], (204, 404))
        except (RuntimeError, URLError, TimeoutError, ValueError):
            print("Cleanup: disposable conversation could not be deleted.", file=sys.stderr)
        for session in (owner, outsider):
            if session.cookie("querysense_refresh"):
                try:
                    session.token = None
                    session.new_csrf()
                    session.request("POST", AUTH + "/logout", 204, csrf=True)
                except (RuntimeError, URLError, TimeoutError, ValueError):
                    print("Cleanup: disposable session could not be signed out.", file=sys.stderr)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://127.0.0.1:5173")
    parser.add_argument("--allow-production-writes", action="store_true")
    parser.add_argument("--question", default="Show analytics")
    parser.add_argument("--answer", action="append")
    args = parser.parse_args()
    base = args.base_url.rstrip("/")
    url = urlsplit(base)
    if base == PRODUCTION:
        if not args.allow_production_writes:
            parser.error("production creates two synthetic accounts; pass --allow-production-writes")
    elif (url.scheme not in {"http", "https"} or url.hostname not in {"127.0.0.1", "localhost"}
          or url.path or url.query or url.fragment or url.username or url.password):
        parser.error("base URL must be a loopback origin or the QuerySense production URL")
    try:
        run(base, args.question, args.answer or ["operation:LIST", "entity:orders"])
    except (RuntimeError, URLError, TimeoutError, ValueError, KeyError) as error:
        print(f"FAIL: {error}", file=sys.stderr)
        return 1
    print("PASS API security and caching sequence")
    return 0


if __name__ == "__main__":
    sys.exit(main())
