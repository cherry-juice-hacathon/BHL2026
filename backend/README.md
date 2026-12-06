# UnplugPay Backend
Experimental NestJS backend for issuer, settlement, audit, and conflict-detection flows. No real funds are handled.

Experimental demo only; no real funds. Node's built-in SQLite uses WAL, synchronous FULL and BEGIN IMMEDIATE for all ledger mutations. Use one DB per network on a local persistent volume. Provision the private issuer P-256 PEM and pinned Android attestation roots separately; never commit them. Expose behind HTTPS reverse proxy with request rate limits and admin access restrictions.

## Configuration
- OTC_NETWORK_ID: 32-byte hex network identifier.
- OTC_ISSUER_KEY_FILE: private P-256 PEM path, protected file permissions.
- OTC_ROOT_FILES: JSON array of pinned root certificate file paths.
- OTC_MODELS: JSON array of {brand,model,profile:1|2,usageLimit:'hardware'|'software',newKeys:boolean,qualified:boolean}. An empty array is allowed; then admit individual variants in the admin panel. Each entry is exact; missing usageLimit and duplicate variants are rejected. Retain historical roots/variants within this schema; withdraw via admin API rather than deleting archive.

**Breaking pre-release device-policy change:** grouped device rules, old trust records and the old database schema are unsupported. Configure exact `OTC_MODELS` entries and provision a new test database or explicitly migrate verified individual permissions and ledger metadata outside this application. The backend refuses to start on the old grouped schema rather than silently granting access or deleting records. Android must use the current build and current trust package. No automatic data reset.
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


## Web issuer administration

Open `/admin` on the same HTTPS API host. Configure `OTC_ADMIN_PASSWORD_FILE` with a mounted separate secret (16–256 characters, distinct from OTC_ADMIN_TOKEN); without it login is disabled. No default password. The existing bearer API remains available for automation. Secure HttpOnly SameSite=Strict cookie, 30-minute idle / 8-hour maximum session, CSRF token on writes, global login failure limit (10 per 5 minutes per process), no external assets, no browser token persistence. Use one backend instance and HTTPS, additionally restrict admin access/rate limit at the reverse proxy. Restart invalidates sessions.

The console provides ledger metrics, paginated wallets, coins, conflicts, reports, settlement results, events, model profiles and revoked certificates. It supports irreversible revocation, pausing new issuance, lowering the per-wallet cumulative issuance budget within the configured maximum, enabling/disabling new keys for preconfigured eligible non-revoked models, and publishing signed trust. Changes are persisted and audited; existing signed mint retries are unaffected by the pause. It never directly edits balances, creates keys, forces payouts, reverses revocations or changes historical qualification/root configuration. Models absent from configuration or not qualified when experimental mode is disabled cannot be enabled through the panel. No real funds; ledger counters are incomplete until offline histories arrive.


## Managed issuer records

The web console supports persistent model/profile creation and editing, archival (disable new keys, retain historical validation), restoration and irreversible revocation. The original configured models and qualification fingerprint stay pinned; managed records are a separate additive SQLite registry. Exact case-sensitive attested identifiers are required. Setting qualified is an explicit administrator admission decision, not an automatic hardware qualification test. Historical qualification cannot be downgraded or erased; retire or revoke instead. All changes to the model registry publish trust atomically. No container rebuild or environment change is required to add models. Keep single instance and protect the admin account.

Wallets support an optional per-wallet issuance cap (0 stops new issuance; remove to inherit the system cap), plus operator notes. Coins can be placed in irreversible manual quarantine with known descendants. Expired registration challenges can be removed. Notes can be created, updated and deleted on wallets, coins, conflicts, reports, settlement results, revoked certificates and events; signed records and audit history remain immutable. No direct editing/creation/deletion of signed coins, reports, certificates, balances or settlements. Wallet registration remains cryptographic; revocation is irreversible. No new roots, keys or historical policy changes via UI.


### Destructive PoC reset

Set `OTC_ALLOW_DEMO_RESET=1` explicitly to expose the danger zone at the bottom of the admin web console. Default disabled. The reset requires an authenticated session, CSRF, exact phrase RESETUJ SYSTEM, and current admin password (rate limited). It atomically deletes all demo ledger/runtime tables including managed models, overrides, revocations and old audit/trust records. Pinned configuration, network ID, issuer key, admin password and database identity remain; fresh policy, trust (strictly increasing version) and its publication event are recreated. SQLite secure_delete and best-effort WAL truncation are used; backups, snapshots and device copies are not erased. Old mint roots no longer exist in the issuer ledger and cannot settle; clear app data on every demo device before reuse. Never enable on a real-money network. Do not execute reset as part of deployment.

### Removing an incorrectly added device variant
The admin panel's `Usuń profil` action deletes only an exact panel-managed brand/model/profile/405 variant that has no recorded successful registrations or coin history. Accepted registrations are tracked durably, including re-registration, independently of expiring registration challenges. Configured and permanently revoked variants cannot be deleted; disable or archive them instead (or use an explicit deployment configuration change for configured variants). The check and deletion run in one ledger transaction with a fresh signed trust publication and admin audit event. The issuer cannot see unsynchronized offline activity, so use deletion only for a mistaken, unused entry; archive variants when there is any uncertainty.

### Registration attempt audit
The authenticated, read-only `Próby rejestracji` tab shows the newest 10,000 retained issuer-side events (100 per page): challenge issuance, registration success or rejection, and signed local Android profile diagnostics. The latter use a wallet-key signature, live challenge and at most one report per requested profile per challenge; they never grant admission or create wallets. When evidence passes certificate, challenge and hardware checks up to device identity extraction, the actual attested brand/model/profile/405 is displayed; otherwise local identifiers are marked client-reported. A local error code is a client report even when its hardware identity is attested. No raw chains, signatures or request bodies are stored in the audit. Offline/network failures and failures before obtaining a challenge may never reach the issuer. The audit is operational, not a financial ledger; deleting an unused device variant does not erase its unsuccessful attempt logs.


### Sandbox funding (PayU)

All transactions are test-only, including the displayed PLN balance. The gateway is hard-coded to https://secure.snd.payu.com; hosted checkout accepts only HTTPS https://secure.snd.payu.com and https://merch-prod.snd.payu.com (the latter was observed in live Sandbox). Provider NEW is normalized to PENDING; no production URL or production payment mode is supported. TEST issuance fails closed when PayU is not configured. Existing committed exact mint retries still work; free issuance is available only in the isolated MOCK fixture mode without PayU.

Configure:
- PAYU_SANDBOX_POS_ID — test POS ID (for public PLN demo use the current value in the official sandbox docs).
- PAYU_SANDBOX_CLIENT_ID — defaults to POS ID.
- PAYU_SANDBOX_CLIENT_SECRET_FILE — mounted secret file, OAuth client secret.
- PAYU_SANDBOX_SECOND_KEY_FILE — mounted secret file, notification second key.
- PAYU_PUBLIC_BASE_URL — public HTTPS origin of the issuer, e.g. https://unplugpay.p4tkry.pl.

Use a separate Sandbox shop/POS for reliable isolated demonstrations. PayU provides a shared public PLN POS for test integration; its published credentials are NOT private, and other test users may affect shared orders. Configure automatic receipt in the sandbox POS to reach COMPLETED; WAITING_FOR_CONFIRMATION does not fund mint. Never use real card details; use the test data or simulated payment methods from https://developers.payu.com/europe/pl/docs/testing/sandbox/.

Create orders with OAuth client_credentials, unique extOrderId, PLN and amount in grosz; disable server-side redirects. Callback POST /v1/topup/payu/notify verifies OpenPayu-Signature over the raw JSON and the second key, then independently retrieves the provider order via OAuth. Only matching COMPLETED orders authorize ISSUE. HTTPS browser return GET /v1/topup/payu/return is informational. Android also checks order status directly with the issuer, so delivery of a notification is not required once provider order ID is known. See https://developers.payu.com/europe/pl/docs/payment-flows/auth-and-order/ and https://developers.payu.com/europe/pl/docs/payment-flows/lifecycle/.

SQLite adds payu_topups and payu_mint_claims without deleting existing data. The authenticated admin tab "Doładowania PayU" is read-only. Replaying a callback, reusing an order or creating a second mint challenge cannot cause additional issuance. A payment remains unconsumed if attestation, wallet limit or mint fails; retry with the same pending order. Existing per-wallet limits still apply (one output, max 200 PLN; cumulative issuer cap and wallet cap). Ambiguous provider create failures keep the same external ID and may need reconciliation in the PayU Sandbox panel if neither a response nor a notification arrives. One outstanding order per wallet. No automatic refunds, no live payments, no production reconciliation or payout integration. Reset demo deletes test orders in the local ledger; do not reset during checkout. PayU credentials stay on backend, not APK or git.

Test end-to-end on a physical Android: configure backend, build current APK, choose a test amount, open hosted checkout, complete a simulated test payment, return and check status. Verify admin state changes to COMPLETED then CONSUMED, and that balance increases only after the attested coin is imported. Check canceled and repeated operations, loss of network and app restart. CI mocks the provider; live sandbox verification remains separate.
