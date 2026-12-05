# Implementation stages

**Project:** BHL2026 / Cherry Juice — OneTimeCash  
**Updated:** 2026-12-05  
**Specification:** [mechanism.md v0.2](mechanism.md), §21.1 and §22.

The tracker describes code present in this revision, including the current PR. **Implemented** means code exists, not that tests or hardware qualification have passed. **To implement** includes missing integration and verification. Status: Partial / Not started / Verified (all applicable acceptance checks demonstrated).

## Android implementation order

| Stage | Status | Implemented | To implement | Reference |
|---|---|---|---|---|
| A0. Debug project | Partial | Kotlin Android project; hardware feature probe, sequential/concurrent signing diagnostics | Reproducible build, Gradle wrapper, confirmed device checks | `android/` |
| A1. Crypto and attestation | Partial | Single-use StrongBox/TEE keys, wallet keys, CryptoObject, ECDSA, pinned attestation and model/revocation checks | Physical qualification, real certificate-chain tests, redeem/refresh and trust integration tests | [PR #4](https://github.com/cherry-juice-hacathon/BHL2026/pull/4) |
| A2. CBOR and protocol | Partial | Deterministic CBOR, uint64, strict schemas, IDs, typed payment/mint models, initial shared vectors | Complete vectors, Kotlin/TS interoperability, protocol agreement and test execution | [PR #5](https://github.com/cherry-juice-hacathon/BHL2026/pull/5) |
| A3. ProofVerifier | Partial | Signed history, ownership, policy and graph checks; PREPARE/FINAL; current acceptance checks | Additional graph/conflict fixtures, authenticated trust/session integration tests and execution tests | [PR #6](https://github.com/cherry-juice-hacathon/BHL2026/pull/6) |
| A4. Wallet and storage | Partial | SQLite UTXO and proof storage; mint import; balance and deterministic selection; immutable intents and per-input signature journal; reservations, prepared READY, inbox/outbox, local conflict/quarantine, recovery, online journal, full verified conflict-bundle persistence and ACK verification | Run tests; conflict evidence interoperability, encryption, storage optimization and integration validation | [PR #7](https://github.com/cherry-juice-hacathon/BHL2026/pull/7) |
| A5. Nearby Connections | Partial | Foreground point-to-point discovery/advertising, explicit token confirmation, bounded bytes/stream transfer, runtime permission list and lifecycle close | Two-device tests and radio lifecycle checks; permission UI and authentication wired | [PR #8](https://github.com/cherry-juice-hacathon/BHL2026/pull/8) |
| A6. Payment engine | Partial | Versioned frames, HELLO/SESSION_AUTH, trust exchange, proof assembly, offer, PREPARE/READY, per-input CoinSigner, FINAL/ACK, RESUME/REPLAY and partial signing continuation | Build and physical E2E tests, interruption/fault tests, error/status UX refinement, backend wire agreement | [PR #10](https://github.com/cherry-juice-hacathon/BHL2026/pull/10) |
| A7. Issuer and settlement client | Partial | Pinned trust package and policy verification, monotonic SQLite trust, wallet identity persistence, registration, exact mint-request retry, signed report/chunk upload, online-spend journal, signed-result checks and refresh import | Backend routes, interoperable signed settlement results and conflict graph verification, tests and qualified config | [PR #9](https://github.com/cherry-juice-hacathon/BHL2026/pull/9), [PR #11](https://github.com/cherry-juice-hacathon/BHL2026/pull/11), integration branch |
| A8. Wallet UI | Partial | Functional launcher: setup, balance/offline status, pay/receive/retry, mint, history, report upload, redeem/refresh and resume signing; permissions/token dialogs; diagnostics retained | Final UX/design-system, lifecycle testing and E2E usability | [PR #11](https://github.com/cherry-juice-hacathon/BHL2026/pull/11), integration branch |

**Next Android stage:** integration and verification. Build all stacked branches, agree the provisional issuer contract with backend, integrate redeem/refresh and settlement-result workflows with the backend, run two-device payment and hardware qualification. No stage is marked Verified without evidence.

## Specification tasks (all project components)

| ID | Priority | Scope | Status | Implemented | To implement |
|---|---|---|---|---|---|
| Z1 | P0 | Documentation | Partial | Specification v0.2 and tracker | Complete README and hardware placeholders |
| Z2 | P0 | Hardware qualification | Partial | Diagnostic app and experimental observations in §6.2 | Full per-model/profile qualification and physical tests |
| Z3 | P0 | Single-use keys and attestation | Partial | A1 crypto and attestation code | Build, tests, real device acceptance |
| Z4 | P0 | Deterministic CBOR | Partial | Android codec, schema, starter vectors | TypeScript codec, complete common vectors and interoperability |
| Z5 | P0 | Wallets, issuance and offers | Partial | Models, verification, mint/offer persistence, registration and mint client | Issuer endpoints and end-to-end issuance |
| Z6 | P0 | DAG, limits and bindings | Partial | ProofVerifier, local acceptance and conflict persistence | Full fixture coverage, current-vs-historical policy checks on actual devices, conflict evidence integration |
| Z7 | P0 | Multi-input payment and change without ACK | Partial | Models, selection, per-input durable signatures, atomic outbox/change path | End-to-end device and partial signing recovery tests |
| Z8 | P0 | Nearby transport | Partial | Nearby adapter and bounded payload transport | Two-device testing and transport lifecycle fault tests |
| Z9 | P0 | Durable state, retransmission, failures | Partial | SQLite journal, input states, reservations, inbox/outbox, restart recovery, authenticated replay, online intents and same-intent signing continuation | Fault-injection tests and signed recovery/export |
| Z10 | P0 | User authentication | Partial | CoinSigner CryptoObject and durable SIGNING state | Physical auth/cancellation and interruption tests |
| Z11 | P1 | Settlement/conflict detection | Partial | Local conflict/quarantine with stored proof bundles, signed report/chunk upload and signed result processing | Server settlement, conflict graph verification and dispute handling |
| Z12 | P1 | Trust package/TRUST_SYNC | Partial | Wire schemas, pinned signature checks, monotonic SQLite persistence with shared write lock, authenticated peer trust synchronization | TRUST_SYNC interoperability and tests |
| Z13 | P1 | Redeem and refresh | Partial | Dedicated authenticated signing, durable online queue, exact signed report retry, signed-result checks and atomic refresh import | Backend ledger/result integration, device tests, disputed refresh result handling |
| Z14 | P1 | Issuer dashboard | Not started | — | Issuer audit view and conflict workflow |
| Z15 | P1 | Separate MOCK network | Not started | — | Isolated test network with demonstrable conflicting spends; synthetic test keys do not count |
| Z16 | P1 | Wallet interface | Partial | Functional setup, pay, receive, history, retry, mint, settlement upload, redeem/refresh and offline status | Final design, disputed settlement UX, usability and device tests |

Backend baseline: NestJS and `GET /health`; issuer, settlement server and dashboard not identified in this revision. P2 items remain in §21.1; track them here when work begins.

## Verification and blockers

- Android build, JVM and SQLite instrumentation test execution not confirmed for this PR; CI workflow added for compile/JVM tests. First run 47565543188 failed before compilation because sdkmanager was absent; Second run 47565611045 failed in setup-android while installing legacy tools; pinned Ubuntu 24.04 and use preinstalled SDK path directly. Run `gradle :app:testDebugUnitTest :app:assembleDebug` and `gradle :app:connectedDebugAndroidTest` with JDK 17, SDK 35 and Gradle 8.9.
- No model has completed full hardware qualification according to §6.2. Test authentication, single-use, concurrent signing, restart, keyblob rollback and offline provisioning on actual devices.
- Agree WalletCert signing domain/body, issuer ID, challenge role/slot and hardware profile wire encoding with backend. Cross-platform CBOR/ECDSA vectors remain open.
- No complete offline payment flow or settlement demonstration is verified yet. Keep the demo experimental and OTC-TEST only.
- SQLite is private local app storage, not a hardware anti-rollback or encrypted database guarantee. Authenticated trust writes must share the wallet transaction boundary. Full-envelope sizing depends on transport codec.

## Update procedure

Every implementation PR must update **Implemented** and **To implement** separately for all affected stages and tasks, record PR/commit and verification evidence, update blockers and name the next step. Only set **Verified** after the applicable specification acceptance criteria have been demonstrated; code or merge alone is not evidence. Keep §21.1/§22 aligned.
