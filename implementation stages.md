# Implementation stages

**Project:** UnplugPay / Cherry Juice

**Updated:** 2026-12-06  
**Specification:** [mechanism.md v0.2](mechanism.md), §21.1 and §22.

The tracker describes code present in this revision, including the current PR. **Implemented** means code exists, not that tests or hardware qualification have passed. **To implement** includes missing integration and verification. Status: Partial / Not started / Verified (all applicable acceptance checks demonstrated).

## Android implementation order

| Stage | Status | Implemented | To implement | Reference |
|---|---|---|---|---|
| A0. Debug project | Partial | Kotlin Android project; hardware feature probe, sequential/concurrent signing diagnostics | Reproducible build, Gradle wrapper, confirmed device checks | `android/` |
| A1. Crypto and attestation | Partial | Single-use StrongBox/TEE keys, wallet keys, CryptoObject, ECDSA, pinned attestation and model/revocation checks; explicit hardware/software 405 evidence | Physical qualification, real certificate-chain tests, redeem/refresh and trust integration tests | [PR #4](https://github.com/cherry-juice-hacathon/BHL2026/pull/4) |
| A2. CBOR and protocol | Partial | Deterministic CBOR, uint64, strict schemas including strict selective signed 405 model rules only, IDs, typed payment/mint models, initial shared vectors | Complete vectors, Kotlin/TS interoperability, protocol agreement and test execution | [PR #5](https://github.com/cherry-juice-hacathon/BHL2026/pull/5) |
| A3. ProofVerifier | Partial | Signed history, ownership, policy and graph checks; PREPARE/FINAL; current acceptance checks with exact hardware/software 405 mode and profile | Additional graph/conflict fixtures, authenticated trust/session integration tests and execution tests | [PR #6](https://github.com/cherry-juice-hacathon/BHL2026/pull/6) |
| A4. Wallet and storage | Partial | SQLite UTXO and proof storage; mint import; balance and deterministic selection; immutable intents and per-input signature journal; reservations, prepared READY, inbox/outbox, local conflict/quarantine, recovery, online journal, full verified conflict-bundle persistence and ACK verification | Run tests; conflict evidence interoperability, encryption, storage optimization and integration validation | [PR #7](https://github.com/cherry-juice-hacathon/BHL2026/pull/7) |
| A5. Nearby Connections | Partial | Foreground point-to-point discovery/advertising, explicit token confirmation, bounded bytes/stream transfer, runtime permission list and lifecycle close | Two-device tests and radio lifecycle checks; permission UI and authentication wired | [PR #8](https://github.com/cherry-juice-hacathon/BHL2026/pull/8) |
| A6. Payment engine | Partial | Versioned frames, HELLO/SESSION_AUTH, trust exchange, proof assembly, offer, PREPARE/READY, per-input CoinSigner, FINAL/ACK, RESUME/REPLAY and partial signing continuation | Build and physical E2E tests, interruption/fault tests, error/status UX refinement, backend wire agreement | [PR #10](https://github.com/cherry-juice-hacathon/BHL2026/pull/10) |
| A7. Issuer and settlement client | Partial | Pinned trust package and policy verification, monotonic SQLite trust, wallet identity persistence, registration with challenge-bound attestation and exact model/profile/405 policy before activation and structured policy rejection (issue #33; tests added, CI/device verification pending), exact mint-request retry with bounded HTTP 410 recovery for expired unissued requests (issue #30; updated issuer required; tests added, execution pending), signed report/chunk upload, online-spend journal, signed-result checks and refresh import | Backend routes, interoperable signed settlement results and conflict graph verification, tests and qualified config | [PR #9](https://github.com/cherry-juice-hacathon/BHL2026/pull/9), [PR #11](https://github.com/cherry-juice-hacathon/BHL2026/pull/11), integration branch |
| A8. Wallet UI | Partial | Native UnplugPay onboarding with pinned RP connection and foreground trust/report sync with automatic hardware-405-first attestation-only compatibility with amber software fallback, API compatibility verdict at hardware onboarding (no tag report); concise issuer registration failure and strict issuer-validated selection; no manual profile or diagnostic UI, actual runtime actions, dedicated amount/confirmation/token sheets, explicit per-transfer recovery, connectivity-aware online controls, transaction history with filters and v5 timestamp migration, security and PLN presentation (test-only wire denomination unchanged); green Penpot palette and gradient, dedicated first-run landing with two-device vector art and activation CTA, rounded floating tabs, original SVG brand assets, adaptive launcher, vector icons and Penpot-style secondary tabs/amount/confirmation screens, recent actual activity and light payment sheets; JVM and migration test source | New CI result; repeat Samsung SM-S911B hardware preflight, physical UX/E2E, large-font/screen-reader checks, physical visual comparison with latest green Penpot mockups | [PR #19](https://github.com/cherry-juice-hacathon/BHL2026/pull/19) |

**Next Android stage:** integration and verification. Build all stacked branches, agree the provisional issuer contract with backend, integrate redeem/refresh and settlement-result workflows with the backend, run two-device payment and hardware qualification. No stage is marked Verified without evidence.

## Backend implementation order

| Stage | Status | Implemented | To implement |
|---|---|---|---|
| B0. NestJS | Partial | Health endpoint; multi-stage Dockerfile, non-root runtime and GHCR build/publish workflow (`ci/backend-docker`) | Verify container CI, registry publication and configured deployment |
| B1. Protocol | Partial | Restricted CBOR, uint64, strict records, domain hashes, low-S P-256, shared vector tests | Shared vector tests passed in CI; complete cross-platform interoperability |
| B2. Issuer | Partial | SQLite serial ledger, pinned DER attestation enforcing independent model/profile/405 variant permissions; selective admin CRUD, archiving/revocation and atomic deletion of unused panel-managed variants with durable registration/coin reference checks, strict exact variant configuration and schema; grouped database startup rejected without automatic reset; wallet registration gated by shared fresh attestation policy before insert (issue #33; tests added, CI pending), signed trust/policy and idempotent ISSUE endpoints | Synthetic issuance passed in CI; physical fixtures, deployment, interoperability |
| B3. Settlement | Partial | Historical graph verification, durable bounded chunk upload, atomic spend/conflict registration, descendant quarantine, redeem/refresh and signed results | HTTP/DAG/refresh and conflict tests passed; dispute response, physical attestation and historical configuration migration |
| B4. Dashboard API and demo | Partial | Bearer admin audit/revocation endpoints, password-protected web console, session/CSRF checks, persistent device CRUD (archive instead of deleting historical qualification), wallet caps, notes, quarantine, registration cleanup and durable events, separated MOCK fixture and conflict tests, backend CI | Web dashboard CI/physical browser UX, distributed Android MOCK flow, deployment and verification |

**Next backend stage:** integrate tested backend with Android and run physical device demo.

## Specification tasks (all project components)

| ID | Priority | Scope | Status | Implemented | To implement |
|---|---|---|---|---|---|
| Z1 | P0 | Documentation | Partial | Specification v0.2 and tracker | Complete README and hardware placeholders |
| Z2 | P0 | Hardware qualification | Partial | Engineering probe and opt-in SM-S911B authenticated exhaustion regression; local result separate from issuer qualification | Full per-model/profile qualification and physical tests |
| Z3 | P0 | Single-use keys and attestation | Partial | A1 crypto and strict attestation verifier; usage-limit parser distinguishing hardware/software/missing/invalid, signed exact variant enforcement and preference regressions; new CI/device tests pending | Build, tests, real device acceptance |
| Z4 | P0 | Deterministic CBOR | Partial | Android and TypeScript codecs, schemas and shared vectors | Complete vectors, test execution and interoperability |
| Z5 | P0 | Wallets, issuance and offers | Partial | Models, verification, local mint import, offer persistence, issuer registration/mint endpoints | Wallet integration and end-to-end issuance |
| Z6 | P0 | DAG, limits and bindings | Partial | ProofVerifier, local acceptance and conflict persistence | Full fixture coverage, authenticated trust, end-to-end tests, exportable evidence |
| Z7 | P0 | Multi-input payment and change without ACK | Partial | Models, selection, per-input durable signatures, atomic outbox/change path | Actual CoinSigner orchestration, proof builder, end-to-end payment |
| Z8 | P0 | Nearby transport | Not started | — | Local transport and authenticated session |
| Z9 | P0 | Durable state, retransmission, failures | Partial | SQLite journal, input states, reservations, inbox/outbox, restart recovery, short resume lookup | Full replay from missing preparation, fault-injection tests, signed recovery/export |
| Z10 | P0 | User authentication | Partial | CoinSigner CryptoObject and durable SIGNING state | Connect signer to journal; physical auth/cancellation tests |
| Z11 | P1 | Settlement/conflict detection | Partial | Local conflict records; issuer graph validation, durable reports, spend/conflict ledger and descendant quarantine | Tests, dispute response and historical evidence qualification archive |
| Z12 | P1 | Trust package/TRUST_SYNC | Partial | Wire schemas, signed issuer trust/policy publication | Android interoperability, propagation and administrative revocation |
| Z13 | P1 | Redeem and refresh | Partial | Wire schemas and identifiers, issuer idempotent redeem/REFRESH ledger and signed results | Android interoperability, test execution and dispute handling |
| Z14 | P1 | Issuer dashboard | Partial | Admin web console, summary, wallet/coin/conflict/report/event APIs, revocation, managed model lifecycle, wallet caps, notes, quarantine, expired challenge cleanup and issuance controls | CI, browser UX, deployment and verification |
| Z15 | P1 | Separate MOCK network | Partial | Derived distinct MOCK network, separate issuer/database/root fixtures and signed conflict test | Distributed Android MOCK demo and test execution |
| Z16 | P1 | Wallet interface | Partial | Pinned RP connection, automatic activation and foreground reconnect synchronization; challenge-bound API compatibility onboarding with binary result (no diagnostic/profile controls), signed transfer and recovery UI, amount keypad, real transaction history, online status, PLN display denomination (test-only protocol unchanged) and UnplugPay branding and accessibility labels | Recheck build/tests and physical-device UX; no full hardware qualification claim |

Backend: NestJS, health, protocol and crypto foundation; issuer registration, issuance and settlement code present; admin API and isolated backend MOCK test source added; web dashboard and verification pending. P2 items remain in §21.1; track them here when work begins.

## Verification and blockers

- Branch `feature/android-issuer-registration-errors`: concise stage-specific HTTP/network/trust failures and per-profile policy rejection reasons replace the Android declaration dump on the registration retry screen. Added JVM error mapping regressions; CI and physical UX verification pending.

- Branch `allow-program-enforced-405-tag`: Android preflight/registration, pinned verification, issuer/settlement and documentation updated for hardware-first software-limit fallback. New parser, selection, issuer/settlement, and updated opt-in device tests are source only until CI runs; physical qualification and offline double-spend resistance are not established for software enforcement. Existing wallet profile remains fixed.

- Container CI in PR #20 initially failed because the slim build image lacked the OpenSSL CLI required by six settlement tests (run 47579490135); the Dockerfile now installs it in the build stage only. Repeat container build and GHCR publication verification pending; no deployment performed. Backend currently lacks a committed npm lockfile, so dependency resolution is not fully reproducible.

- Backend build and all 9 tests pass locally. Android build, JVM tests and 3 device instrumentation tests pass on Samsung SM-S911B / Android 16 after pinning Nearby 19.3.0 for the Kotlin 2.0.21 toolchain.
- No model has completed full hardware qualification according to §6.2. Test authentication, single-use, concurrent signing, restart, keyblob rollback and offline provisioning on actual devices.
- Agree WalletCert signing domain/body, issuer ID, challenge role/slot and hardware profile wire encoding with backend. Cross-platform CBOR/ECDSA vectors remain open.
- No complete offline payment flow or settlement demonstration is verified yet. Keep the demo experimental and OTC-TEST only.
- SQLite is private local app storage, not a hardware anti-rollback or encrypted database guarantee. Authenticated trust writes must share the wallet transaction boundary. Full-envelope sizing depends on transport codec.

## Update procedure

Every implementation PR must update **Implemented** and **To implement** separately for all affected stages and tasks, record PR/commit and verification evidence, update blockers and name the next step. Only set **Verified** after the applicable specification acceptance criteria have been demonstrated; code or merge alone is not evidence. Keep §21.1/§22 aligned.


- Admin web console branch: password must be provisioned separately as a secret file; no default. In-memory sessions require a single backend instance; no deployment performed. CI, browser and end-to-end verification pending. Historical qualification configuration stays pinned.


- Admin device CRUD branch: additive managed registry, historical rules retained, audited controls and signed trust publication. Backend HTTP regressions added; CI and live browser verification pending. No unsafe deletion of financial or signed records.


- PoC reset: opt-in destructive admin action with typed confirmation, reauthentication, session/CSRF checks and transactional wipe; monotonic fresh trust and immutable deployment identity retained. CI/browser verification pending. No live reset executed.

- PR #28 wallet home visual refinement against exported 01-portfel: compact profile header, inline balance/currency, two real activity rows, outlined funds action, integrated white navigation footer, operational detail shortcuts, Polish PLN amount labels. Android CI and physical visual parity pending.

- Registration audit (PR #36): authenticated newest-first admin tab, bounded issuer-side challenge and register outcomes, signed/deduplicated Android local profile failure diagnostics, attested versus client-reported identity labels, tests added; CI and physical-device verification pending.
- Secondary Android screen refinement: Penpot 02–12 references; gradient headers, white rounded sheets, activity filters and expandable history details, action tiles, real discovery status, keypad and confirmation states. Existing wallet operations and security checks retained. Android CI and physical visual parity pending.
- PR #34 branding: original ui-design SVG path geometry converted to native VectorDrawable with even-odd fill; adaptive launcher with original foreground and white background; dark-surface wordmark/mark variant (ink changed to white only). Previous CI failed at dependency resolution (Maven Central HTTP 429), not at compile/test; repeat required. Original branding CI 47599937009 passed; integration with current main requires a fresh run. Physical icon/screen appearance pending.

- Device compatibility API and Android UI (PR #38): disposable challenge, exact model/profile/405 issuer policy, single-use challenge, no wallet insertion; Kompatybilne/Niekompatybilne only after explicit API verdict; retry for unavailable API/lock. Centered icon/label groups and navigation. CI, backend deployment and physical device checks pending.

- PR #38 payment UX follow-up: remove nav elevation, lifecycle-aware discovery pulse and explicit cancellation, typed result screens for delivered/received/pending/cancelled/error, protect pending transfer state and pause sync while result shown. Fixed missing CBOR imports from earlier Android CI. Backend CI previously passed; repeat Android CI and physical two-device/animation checks pending.

- PR #38 CI follow-up: use explicit CborCodec/CBOR byte string and identifier formatting rather than relying on wallet-only helpers. Android CI rerun pending.

- PayU Sandbox top-ups: signed create/status requests, hosted checkout, raw notification signature plus authenticated provider status verification, atomic single-use paid ISSUE, durable Android pending order and mint retry, admin order list; additive SQLite schema. Test-only, CI and physical Sandbox checkout verification pending.

- Button icon alignment (PR #39): native measured icon/label content, fixed spacing, centered inline/stacked/icon-only variants, start-aligned action tiles; geometry and device rendering tests added. Fixed CharSequence fallback compilation error and merged PayU changes; CI rerun and device verification pending.

- PayU live Sandbox diagnostic: OAuth and order creation succeeded (HTTP 200/302), hosted checkout returned merch-prod.snd.payu.com; fix exact allowlist on backend and Android, normalize provider NEW to PENDING, regressions added; full physical checkout pending.

- Android CI publishing: main push/manual workflow builds and runs JVM tests, packages APK with commit-specific monotonic versionCode, signs with persistent GitHub Actions secret, verifies APK and publishes immutable-by-convention per-commit prerelease with SHA-256 and signing certificate. PR build uploads temporary debug APK for clean-install testing. Distribution key configuration and first signed release remain pending.

- Root README documentation refresh against main `9411f234`: architecture, Android and backend setup, Nearby payment flow, PayU Sandbox, API, UI references, CI and security boundaries. Documentation only; no implementation status or acceptance criteria changed, and no new test execution or deployment verification claimed. Next step: retain the existing physical-device and integration verification blockers.
