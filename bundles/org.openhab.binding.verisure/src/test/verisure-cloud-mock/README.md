# Verisure Cloud API Mock Server

A zero-dependency Python 3 mock server implementing the Verisure `mypages` (`mypages-api01/02` + `mypages.verisure.com`) GraphQL and MFA authentication endpoints for local development and testing of `org.openhab.binding.verisure` without hitting Verisure production servers.

## Start the Mock Server

```shell
python3 src/test/verisure-cloud-mock/mock_server.py --port 8081 --port2 8082 --mfa-required --mfa-code 123456
```

## Point openHAB at the Local Mock

URL overrides are restricted strictly to loopback hosts (`127.0.0.1`, `localhost`, `::1`).

### Option A: Karaf Console (no restart needed)

```text
system:property verisure.server01Url http://127.0.0.1:8081
system:property verisure.server02Url http://127.0.0.1:8082
system:property verisure.mypagesUrl http://127.0.0.1:8081
bundle:restart org.openhab.binding.verisure
```

To revert back to the real Verisure cloud:

```text
system:property verisure.server01Url ""
system:property verisure.server02Url ""
system:property verisure.mypagesUrl ""
bundle:restart org.openhab.binding.verisure
```

### Option B: Startup JVM Args

Pass via `EXTRA_JAVA_OPTS` or `runtime/bin/setenv`:

```shell
-Dverisure.server01Url=http://127.0.0.1:8081 \
-Dverisure.server02Url=http://127.0.0.1:8082 \
-Dverisure.mypagesUrl=http://127.0.0.1:8081
```

Then add a `verisure:bridge` Thing using `mock@example.com` / `secret` (PIN `1234`).
If `--mfa-required` is enabled, enter `123456` in the bridge `mfaCode` parameter (or via `/verisure` / `openhab:verisure mfa` if installed).

## Fault Injection Options

- `--mfa-required` - Requires completing the `/auth/mfa` -> `/auth/mfa/validate` -> `/auth/trust` flow on first login.
- `--mfa-code <code>` - Expected 6-digit OTP code (default `123456`).
- `--fail-server01` - Forces `server01` to return HTTP 503 with `SYS_00004` to test automatic failover to `server02`.
- `--rate-limit-after <N>` - Returns HTTP 429 (`AUT_00021`) after `N` requests to test rate-limit handling.

## Runtime Admin Endpoints

You can also trigger faults and events while the mock server is running:

```shell
# Expire access tokens (tests POST /auth/token refresh)
curl -X POST http://127.0.0.1:8081/_mock/expire-access

# Revoke refresh tokens (tests trusted re-login via vs-trust)
curl -X POST http://127.0.0.1:8081/_mock/revoke-refresh

# Revoke all tokens including vs-trust (forces full MFA re-verification)
curl -X POST http://127.0.0.1:8081/_mock/revoke-trust

# Toggle server01 maintenance (SYS_00004 / 503 failover to server02)
curl -X POST http://127.0.0.1:8081/_mock/maintenance/on
curl -X POST http://127.0.0.1:8081/_mock/maintenance/off

# Toggle HTTP 429 rate-limit responses
curl -X POST http://127.0.0.1:8081/_mock/rate-limit/on
curl -X POST http://127.0.0.1:8081/_mock/rate-limit/off

# Inject a new EventLog entry (tests trigger channels)
curl -X POST http://127.0.0.1:8081/_mock/event -d '{"deviceLabel":"LOCK 1234","eventType":"UA","eventCategory":"UNLOCK"}'
```
