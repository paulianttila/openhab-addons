#
# Copyright (c) 2010-2026 Contributors to the openHAB project
#
# See the NOTICE file(s) distributed with this work for additional
# information.
#
# This program and the accompanying materials are made available under the
# terms of the Eclipse Public License 2.0 which is available at
# http://www.eclipse.org/legal/epl-2.0
#
# SPDX-License-Identifier: EPL-2.0
#
"""Zero-dependency local mock server for the Verisure MyPages GraphQL & MFA API."""

from __future__ import annotations

import argparse
import base64
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import secrets
import threading
from urllib.parse import urlparse

from installation_state import InstallationState


class MockConfig:
    def __init__(
        self,
        username: str,
        password: str,
        pin: str,
        mfa_required: bool,
        mfa_code: str,
        fail_maintenance: bool,
        rate_limit_after: int,
    ) -> None:
        self.username = username
        self.password = password
        self.mfa_required = mfa_required
        self.mfa_code = mfa_code
        self.fail_maintenance = fail_maintenance
        self.rate_limit_after = rate_limit_after
        self.force_rate_limit = False
        self.state = InstallationState(pin=pin)
        self.lock = threading.Lock()
        self.request_count = 0
        self.valid_stepup_tokens: set[str] = set()
        self.valid_access_tokens: set[str] = set()
        self.valid_refresh_tokens: set[str] = set()
        self.valid_trust_tokens: set[str] = set()
        self.auth_flags: dict[str, bool] = {"require_known_trust": False}


def parse_cookies(cookie_header: str | None) -> dict[str, str]:
    cookies: dict[str, str] = {}
    if not cookie_header:
        return cookies
    for part in cookie_header.split(";"):
        if "=" in part:
            k, v = part.split("=", 1)
            cookies[k.strip()] = v.strip()
    return cookies


def make_handler(config: MockConfig, server_name: str):
    class VerisureMockHandler(BaseHTTPRequestHandler):
        def log_message(self, format: str, *args) -> None:
            print(f"[{server_name}] {self.address_string()} - {format % args}", flush=True)

        def _log_request(self, method: str, path: str, raw_body: str = "") -> None:
            cookie_hdr = self.headers.get("Cookie", "")
            app_id = self.headers.get("APPLICATION_ID", "")
            auth = self.headers.get("Authorization", "")
            auth_info = ""
            if auth.startswith("Basic "):
                try:
                    decoded = base64.b64decode(auth[6:]).decode("utf-8")
                    user, _, _ = decoded.partition(":")
                    auth_info = f" auth=Basic({user}:***)"
                except Exception:
                    auth_info = " auth=Basic(invalid)"
            elif auth.startswith("Bearer "):
                auth_info = " auth=Bearer(***)"
            print(
                f"[{server_name}] --> {method} {path} APPLICATION_ID={app_id}{auth_info}"
                + (f" Cookie=[{cookie_hdr}]" if cookie_hdr else ""),
                flush=True,
            )
            if raw_body:
                try:
                    parsed_body = json.loads(raw_body)
                    if isinstance(parsed_body, list):
                        ops = [
                            f"{op.get('operationName')}({op.get('variables')})"
                            for op in parsed_body
                            if isinstance(op, dict)
                        ]
                        print(f"[{server_name}]     batch ops: {', '.join(ops)}", flush=True)
                    elif isinstance(parsed_body, dict) and "operationName" in parsed_body:
                        print(
                            f"[{server_name}]     op: {parsed_body.get('operationName')} vars={parsed_body.get('variables')}",
                            flush=True,
                        )
                    else:
                        print(f"[{server_name}]     body: {raw_body}", flush=True)
                except Exception:
                    print(f"[{server_name}]     body: {raw_body}", flush=True)

        def _send_json(
            self,
            status: int,
            body: object,
            cookies: list[str] | None = None,
            extra_headers: dict[str, str] | None = None,
        ) -> None:
            payload_str = json.dumps(body)
            payload = payload_str.encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(payload)))
            self.send_header("Connection", "close")
            if status == 401:
                self.send_header("WWW-Authenticate", 'Basic realm="Verisure"')
            if cookies:
                for cookie in cookies:
                    self.send_header("Set-Cookie", cookie)
            if extra_headers:
                for k, v in extra_headers.items():
                    self.send_header(k, v)
            self.end_headers()
            self.wfile.write(payload)
            preview = payload_str if len(payload_str) <= 400 else payload_str[:400] + "...(truncated)"
            cookie_info = f" Set-Cookie={cookies}" if cookies else ""
            print(f"[{server_name}] <-- HTTP {status}{cookie_info} body={preview}", flush=True)

        def _send_html(self, status: int, html: str, cookies: list[str] | None = None) -> None:
            payload = html.encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(payload)))
            self.send_header("Connection", "close")
            if cookies:
                for cookie in cookies:
                    self.send_header("Set-Cookie", cookie)
            self.end_headers()
            self.wfile.write(payload)

        def _check_faults(self) -> bool:
            with config.lock:
                config.request_count += 1
                count = config.request_count
            if config.fail_maintenance:
                self._send_json(503, {"errorCode": "SYS_00004", "message": "Service under maintenance"})
                return True
            if config.force_rate_limit or (config.rate_limit_after > 0 and count > config.rate_limit_after):
                self._send_json(
                    429,
                    {"errorCode": "AUT_00021", "message": "Rate limit exceeded"},
                    extra_headers={"Retry-After": "15"},
                )
                return True
            return False

        def _issue_session_tokens(self) -> tuple[str, str, list[str]]:
            vid = f"vid-{secrets.token_hex(8)}"
            access = f"access-{secrets.token_hex(8)}"
            refresh = f"refresh-{secrets.token_hex(8)}"
            with config.lock:
                config.valid_access_tokens.add(access)
                config.valid_refresh_tokens.add(refresh)
            cookies = [
                f"vid={vid}; Path=/",
                f"vs-access={access}; Path=/",
                f"vs-refresh={refresh}; Path=/",
            ]
            return access, refresh, cookies

        def _extract_access_token(self, cookies: dict[str, str]) -> str:
            auth = self.headers.get("Authorization", "")
            if auth.startswith("Bearer "):
                return auth[7:].strip()
            return cookies.get("vs-access", "")

        def do_GET(self) -> None:
            self._log_request("GET", self.path)
            if self._check_faults():
                return
            parsed = urlparse(self.path)
            if parsed.path == "/login.html":
                self._send_html(
                    200,
                    '<html><body><form><input type="hidden" name="_csrf" value="mock-csrf-token"/></form></body></html>',
                    cookies=["JSESSIONID=mock-jsessionid; Path=/"],
                )
                return
            if parsed.path == "/setinstallation":
                self._send_html(200, "OK")
                return
            if parsed.path == "/se/status":
                self._send_html(200, "OK")
                return
            self._send_json(404, {"message": "Not found"})

        def do_POST(self) -> None:
            parsed = urlparse(self.path)
            length = int(self.headers.get("Content-Length", "0"))
            raw_body = self.rfile.read(length).decode("utf-8") if length > 0 else ""
            self._log_request("POST", self.path, raw_body)

            if parsed.path.startswith("/_mock/"):
                self._handle_mock_admin(parsed.path, raw_body)
                return

            if self._check_faults():
                return
            cookies = parse_cookies(self.headers.get("Cookie"))

            if parsed.path == "/j_spring_security_check":
                # Verisure removed this legacy endpoint; VerisureSession treats 404 as non-fatal
                self._send_json(404, {"message": "Not found"})
                return

            if parsed.path == "/auth/login":
                auth = self.headers.get("Authorization", "")
                if not auth.startswith("Basic "):
                    self._send_json(401, {"errorCode": "AUT_00001", "message": "Missing Basic auth"})
                    return
                decoded = base64.b64decode(auth[6:]).decode("utf-8")
                user, _, pwd = decoded.partition(":")
                if user != config.username or pwd != config.password:
                    self._send_json(401, {"errorCode": "AUT_00001", "message": "Invalid credentials"})
                    return
                trusted = any(
                    k.startswith("vs-trust")
                    and (
                        v in config.valid_trust_tokens
                        or (not config.auth_flags["require_known_trust"] and v.startswith("trust-"))
                    )
                    for k, v in cookies.items()
                )
                if config.mfa_required and not trusted:
                    step_up = f"stepup-{secrets.token_hex(8)}"
                    with config.lock:
                        config.valid_stepup_tokens.add(step_up)
                    self._send_json(
                        200,
                        {"stepUpToken": step_up},
                        cookies=[f"vs-stepup={step_up}; Path=/"],
                    )
                    return
                _, _, session_cookies = self._issue_session_tokens()
                self._send_json(200, {"status": "OK"}, cookies=session_cookies)
                return

            if parsed.path == "/auth/token":
                refresh = cookies.get("vs-refresh", "")
                if refresh in config.valid_refresh_tokens:
                    _, _, session_cookies = self._issue_session_tokens()
                    self._send_json(200, {"status": "REFRESHED"}, cookies=session_cookies)
                    return
                self._send_json(401, {"errorCode": "AUT_00001", "message": "Invalid refresh token"})
                return

            if parsed.path == "/auth/mfa":
                step_up = cookies.get("vs-stepup", "")
                if step_up not in config.valid_stepup_tokens:
                    self._send_json(401, {"errorCode": "AUT_00002", "message": "Invalid step-up token"})
                    return
                print(f"[{server_name}] MFA code requested: enter code '{config.mfa_code}'", flush=True)
                self._send_json(
                    200,
                    {
                        "type": "phone",
                        "maxRemainingMfaTokens": 4,
                        "mfaTokenValiditySeconds": 300,
                        "scrambledPhone": "+46*******12",
                    },
                )
                return

            if parsed.path == "/auth/mfa/validate":
                step_up = cookies.get("vs-stepup", "")
                if step_up not in config.valid_stepup_tokens:
                    self._send_json(401, {"errorCode": "AUT_00002", "message": "Invalid step-up token"})
                    return
                payload = json.loads(raw_body) if raw_body else {}
                if payload.get("token") != config.mfa_code:
                    self._send_json(401, {"errorCode": "AUT_00003", "message": "Invalid verification code"})
                    return
                with config.lock:
                    config.valid_stepup_tokens.discard(step_up)
                access, refresh, session_cookies = self._issue_session_tokens()
                self._send_json(
                    200,
                    {"accessToken": access, "refreshToken": refresh},
                    cookies=session_cookies,
                )
                return

            if parsed.path == "/auth/trust":
                access = self._extract_access_token(cookies)
                if access not in config.valid_access_tokens:
                    self._send_json(401, {"errorCode": "AUT_00001", "message": "Unauthorized"})
                    return
                trust = f"trust-{secrets.token_hex(8)}"
                with config.lock:
                    config.valid_trust_tokens.add(trust)
                self._send_json(
                    200,
                    {"trustTokenName": "vs-trust", "trustTokenValue": trust},
                    cookies=[f"vs-trust={trust}; Path=/"],
                )
                return

            if parsed.path in ("/graphql", "/graphql/mypages"):
                access = self._extract_access_token(cookies)
                if access not in config.valid_access_tokens:
                    self._send_json(401, {"errorCode": "AUT_00001", "message": "Unauthorized"})
                    return
                if parsed.path == "/graphql/mypages" and config.auth_flags.get("fail_mypages"):
                    self._send_json(503, {"errorCode": "SYS_00099", "message": "MyPages temporarily unavailable"})
                    return
                payload = json.loads(raw_body) if raw_body else {}
                if isinstance(payload, list):
                    results = [
                        config.state.handle_graphql(
                            op.get("operationName", ""), op.get("variables") or {}, op.get("query", "")
                        )
                        for op in payload
                    ]
                    # Verisure's /graphql endpoint returns a JSON object for a single-operation batch
                    if parsed.path == "/graphql" and len(results) == 1:
                        self._send_json(200, results[0])
                    else:
                        self._send_json(200, results)
                else:
                    result = config.state.handle_graphql(
                        payload.get("operationName", ""), payload.get("variables") or {}, payload.get("query", "")
                    )
                    self._send_json(200, result)
                return

            self._send_json(404, {"message": "Not found"})

        def _handle_mock_admin(self, path: str, raw_body: str) -> None:
            if path == "/_mock/expire-access":
                with config.lock:
                    config.valid_access_tokens.clear()
                self._send_json(200, {"status": "ACCESS_EXPIRED"})
            elif path == "/_mock/revoke-refresh":
                with config.lock:
                    config.valid_access_tokens.clear()
                    config.valid_refresh_tokens.clear()
                self._send_json(200, {"status": "REFRESH_REVOKED"})
            elif path == "/_mock/revoke-trust":
                with config.lock:
                    config.valid_access_tokens.clear()
                    config.valid_refresh_tokens.clear()
                    config.valid_trust_tokens.clear()
                    config.auth_flags["require_known_trust"] = True
                self._send_json(200, {"status": "TRUST_REVOKED"})
            elif path == "/_mock/maintenance/on":
                config.fail_maintenance = True
                self._send_json(200, {"maintenance": True})
            elif path == "/_mock/maintenance/off":
                config.fail_maintenance = False
                self._send_json(200, {"maintenance": False})
            elif path == "/_mock/rate-limit/on":
                config.force_rate_limit = True
                self._send_json(200, {"rateLimit": True})
            elif path == "/_mock/rate-limit/off":
                config.force_rate_limit = False
                self._send_json(200, {"rateLimit": False})
            elif path == "/_mock/mypages/fail":
                config.auth_flags["fail_mypages"] = True
                self._send_json(200, {"failMypages": True})
            elif path == "/_mock/mypages/ok":
                config.auth_flags["fail_mypages"] = False
                self._send_json(200, {"failMypages": False})
            elif path == "/_mock/event":
                data = json.loads(raw_body) if raw_body else {}
                event_entry = {
                    "device": {
                        "deviceLabel": data.get("deviceLabel", "LOCK 1234"),
                        "area": data.get("area", "Front Door"),
                        "gui": {"label": "YALE", "__typename": "DeviceGui"},
                        "__typename": "Device",
                    },
                    "gatewayArea": "Hallway",
                    "eventType": data.get("eventType", "UA"),
                    "eventCategory": data.get("eventCategory", "UNLOCK"),
                    "eventSource": "APP",
                    "eventId": str(int(secrets.randbelow(900000) + 100000)),
                    "eventTime": data.get("eventTime", config.state.arm_date),
                    "userName": data.get("userName", "Mock User"),
                    "armState": config.state.arm_status,
                    "userType": "OWNER",
                    "climateValue": None,
                    "sensorType": None,
                    "eventCount": 1,
                    "__typename": "EventLogEntry",
                }
                with config.state._lock:
                    config.state.events.insert(0, event_entry)
                self._send_json(200, {"status": "EVENT_ADDED", "eventId": event_entry["eventId"]})
            else:
                self._send_json(404, {"message": f"Unknown mock admin endpoint: {path}"})

    return VerisureMockHandler


def main() -> None:
    parser = argparse.ArgumentParser(description="Local Verisure MyPages Cloud API mock server")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8081)
    parser.add_argument("--port2", type=int, default=0, help="Optional secondary failover server port")
    parser.add_argument("--username", default="mock@example.com")
    parser.add_argument("--password", default="secret")
    parser.add_argument("--pin", default="1234")
    parser.add_argument("--mfa-required", action="store_true")
    parser.add_argument("--mfa-code", default="123456")
    parser.add_argument("--fail-server01", action="store_true")
    parser.add_argument("--rate-limit-after", type=int, default=0)
    args = parser.parse_args()

    cfg1 = MockConfig(
        args.username,
        args.password,
        args.pin,
        args.mfa_required,
        args.mfa_code,
        args.fail_server01,
        args.rate_limit_after,
    )
    server1 = ThreadingHTTPServer((args.host, args.port), make_handler(cfg1, "server01"))
    print(f"Verisure mock server01 listening on http://{args.host}:{args.port}", flush=True)

    servers = [server1]
    if args.port2 > 0:
        cfg2 = MockConfig(
            args.username,
            args.password,
            args.pin,
            args.mfa_required,
            args.mfa_code,
            False,
            0,
        )
        cfg2.state = cfg1.state
        cfg2.valid_access_tokens = cfg1.valid_access_tokens
        cfg2.valid_refresh_tokens = cfg1.valid_refresh_tokens
        cfg2.valid_stepup_tokens = cfg1.valid_stepup_tokens
        cfg2.valid_trust_tokens = cfg1.valid_trust_tokens
        cfg2.auth_flags = cfg1.auth_flags
        server2 = ThreadingHTTPServer((args.host, args.port2), make_handler(cfg2, "server02"))
        threading.Thread(target=server2.serve_forever, daemon=True).start()
        servers.append(server2)
        print(f"Verisure mock server02 listening on http://{args.host}:{args.port2}", flush=True)

    try:
        server1.serve_forever()
    except KeyboardInterrupt:
        for srv in servers:
            srv.shutdown()


if __name__ == "__main__":
    main()
