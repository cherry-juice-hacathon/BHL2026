# UnplugPay Backend
Experimental NestJS backend for issuer, settlement, audit, and conflict-detection flows. No real funds are handled.

Experimental demo only; no real funds. Node's built-in SQLite uses WAL, synchronous FULL and BEGIN IMMEDIATE for all ledger mutations. Use one DB per network on a local persistent volume. Provision the private issuer P-256 PEM and pinned Android attestation roots separately; never commit them. Expose behind HTTPS reverse proxy with request rate limits and admin access restrictions.

## Configuration
- OTC_NETWORK_ID: 32-byte hex network identifier.
- OTC_ISSUER_KEY_FILE: private P-256 PEM path, protected file permissions.
- OTC_ROOT_FILES: JSON array of pinned root certificate file paths.
- OTC_MODELS: JSON array of {brand,model,profile:1|2,newKeys:boolean,qualified:boolean}. Retain historical roots/model profiles; withdraw via admin API rather than deleting archive.
- OTC_MIN_OS_PATCH: numeric floor.
- OTC_ALLOW_EXPERIMENTAL=1 only for explicitly experimental devices; default false.
- OTC_DB: path to SQLite DB; OTC_ADMIN_TOKEN: secret of at least 32 characters.
- OTC_ISSUE_BUDGET: cumulative test issuance cap per wallet, default 50000 minor units. No real banking integration. Multiple wallets are not a global budget.
- OTC_MODE: TEST (default) or MOCK. MOCK must use network_id = H(C(["OTC/MOCK-NETWORK/v1", issuer_spki])), separate issuer key, root, database and separate client pin. TEST rejects its own derived MOCK identifier; deployment must never share issuer keys across modes.

`npm install && npm run build && npm test`; `npm run start:prod`. The API implements the provisional Android issuer contract in the stacked Android PR #12 (not yet on main). All protocol POST routes accept application/cbor; the trust response is a CBOR byte string containing a signed package. Health remains JSON. See Android contract for field layout.

## Admin API
Bearer token required for GET /v1/admin/summary, wallets, coins, conflicts, events (bounded pagination with after), POST /v1/admin/revoke (JSON: kind=wallet with wallet; new_keys or model with brand/model/profile; serial with unsigned hex serial). Full revocation is deliberate admin action, not an automatic model-wide response. Dashboard counters reflect known ledger, not unknown offline payments. Events are durable, read via API; no webhook dispatcher. No production identity or payout.

## MOCK demo
`npm run demo:conflict` creates a temporary dedicated issuer, synthetic attestation root, separate network and SQLite file, and runs two signed redeem spends in one report and after an earlier redemption. No permissive verifier bypass; synthetic root is trusted only in test config. This is a backend demonstration, not yet a separate distributed Android MOCK payment demo.

## Remaining
Physical Android X.509 fixtures and PKIX parity audit; Android integration; explicit migration for immutable historical qualification configuration (silent changes rejected at startup); signed dispute response extension (current result remains immutable with newer trust); server-side evidence references, larger/incremental report support beyond 1 MiB, trust-list growth beyond 64 KiB (currently transaction fails closed, needs explicit strategy), rate limits, authenticated upload initiation, global issuance budget, backups and external outbox delivery; full dashboard UI. Verify build/CI before merge.

Initial CI: build and 5 tests passed (run 47568896693). Expanded tests cover HTTP binary response, offline TX conflict, refresh and late conflict; run CI on the latest commit.

## Docker
Build from repository root: `docker build -f backend/Dockerfile -t unplugpay-backend .` (includes backend tests and shared vectors).
CI builds on pull requests; successful main builds publish to `ghcr.io/cherry-juice-hacathon/bhl2026-backend:latest` and a commit SHA tag. Version tags v* publish corresponding tags. Package visibility follows GHCR settings.
Run with `docker run --rm -p 3000:3000 --env-file /path/to/backend.env -v unplugpay-data:/data -v /path/to/credentials:/run/credentials:ro ghcr.io/cherry-juice-hacathon/bhl2026-backend:latest`. Configure issuer and root file paths inside /run/credentials; ensure UID 1000 can read credentials and write the data volume. Never bake secrets into the image. PORT defaults to 3000.


## Attested single-use limit fallback

For the demonstration network, the issuer and historical settlement verifier accept one explicit integer tag [405] = 1 in either hardwareEnforced (preferred by Android) or softwareEnforced. A software-enforced limit is classified as experimental; the key and attestation levels must still be StrongBox or TEE, and the same model, certificate and policy requirements apply. Missing, duplicate, malformed and incorrect limits are rejected. This does not prevent double spending offline when software state can be rolled back; settlement detects conflicting histories only when both arrive. No wire schema change.
