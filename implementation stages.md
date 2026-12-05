# Implementation stages

**Project:** BHL2026 / Cherry Juice — OneTimeCash  
**Updated:** 2026-12-05  
**Specification:** [mechanism.md v0.2](mechanism.md), §21.1 and §22.

This file tracks implementation across the repository, including changes in the PR containing this revision. It is not a substitute for the specification or a security audit. Code present does not imply successful build, tests or hardware qualification.

## Status legend

- **Partial:** some code or documentation exists; acceptance criteria remain open.
- **Not started:** no implementation identified in the repository revision.
- **Verified:** implementation and the applicable acceptance checks have passed, with evidence recorded.

## Android implementation order

| Stage | Status | Code / reference | Remaining work |
|---|---|---|---|
| A0. Android debug project | Partial | `android/`, `HardwareProbe.kt`, `MainActivity.kt` | Reproducible build and device checks; Gradle wrapper not committed. |
| A1. Crypto and attestation | Partial | `crypto/`, `attestation/`, [PR #4](https://github.com/cherry-juice-hacathon/BHL2026/pull/4) | Build, tests, real certificate chains, hardware single-use qualification and authenticated trust integration. |
| A2. CBOR and protocol models | Partial | `protocol/`, `tests/protocol-vectors.json`, [PR #5](https://github.com/cherry-juice-hacathon/BHL2026/pull/5) | Run tests, review parser, complete common vectors and interoperability with TypeScript. |
| A3. ProofVerifier | Partial | `proof/`, [PR #6](https://github.com/cherry-juice-hacathon/BHL2026/pull/6) | Run tests; additional graph/conflict fixtures, authenticated trust, durable acceptance, integration with session/transport. |
| A4. Wallet engine and local database | Not started | Z5, Z7, Z9 | Persistent UTXO, balance, deterministic coin selection, immutable intents, reservations, inbox/outbox, atomic writes and conflict persistence. |
| A5. Nearby Connections | Not started | Z8 | Permissions, peer discovery, token comparison, session authentication, bounded payload transport. |
| A6. Payment engine | Not started | Z7–Z10 | End-to-end PREPARE/READY/sign/FINAL/ACK, change, multi-input, retry/resume, crash handling. |
| A7. Issuer and settlement client | Not started | Z5, Z11–Z13 | Registration, mint import, trust package verification and persistence, settlement, redeem and refresh. |
| A8. Android UI | Not started | Z16 | Home, Pay, Receive, Settle, history and clear offline/error states. Current diagnostic UI is not the wallet UI. |

**Next Android stage:** A4 — Wallet engine and durable local storage. Coordinate the issuer API and transport interfaces in parallel. Do not credit funds based on PREPARE or restore spent inputs after uncertain signing.

## Specification tasks (all project components)

| ID | Priority | Scope | Status | Evidence / remaining work |
|---|---|---|---|---|
| Z1 | P0 | Documentation | Partial | Specification v0.2 exists; complete README and hardware placeholders. |
| Z2 | P0 | Hardware qualification | Partial | Diagnostic app and experimental observations in §6.2; full per-model qualification pending. |
| Z3 | P0 | Single-use keys and attestation | Partial | A1; build and hardware acceptance pending. |
| Z4 | P0 | Deterministic CBOR | Partial | A2; Android codec and starter vectors; TypeScript implementation and cross-platform tests pending. |
| Z5 | P0 | Wallets, issuance and offers | Partial | Protocol models, signature primitives and verification; issuer registration/mint endpoints, wallet persistence and end-to-end flow pending. |
| Z6 | P0 | DAG, limits and wallet bindings | Partial | A3; verifier code and synthetic tests; durable state, integration and test execution pending. |
| Z7 | P0 | Multi-input payment and change independent of ACK | Partial | Transaction models and verification support multi-input; actual signing, coin selection, change and end-to-end flow pending. |
| Z8 | P0 | Nearby Connections | Not started | Implement local transport and authenticated session. |
| Z9 | P0 | Durable state, retransmission and failures | Not started | A4/A6; atomic journal, inbox/outbox, replay, crash recovery. |
| Z10 | P0 | User authentication for signing | Partial | CoinSigner and CryptoObject; actual device tests, cancellation and wallet state handling pending. |
| Z11 | P1 | Settlement and conflict detection | Not started | Backend currently only exposes health check; implement settlement and conflict evidence. |
| Z12 | P1 | Trust package and TRUST_SYNC | Partial | Wire schemas and policy signatures exist; authenticated monotonic storage and propagation pending. |
| Z13 | P1 | Redeem and refresh | Partial | Wire schemas and identifiers; actual signing, issuance, ledger and retry pending. |
| Z14 | P1 | Issuer dashboard | Not started | Implement issuer audit view and conflict workflow. |
| Z15 | P1 | Separate MOCK network | Not started | Isolated test network with demonstrable conflicting spends; synthetic unit-test keys are not a MOCK payment network. |
| Z16 | P1 | Wallet interface | Not started | A8; implement user-facing payment screens. |

P2 items remain in §21.1 of the specification and do not block the prototype. Track their implementation here when work begins.

## Verification and blockers

- Android build and JVM test execution have not been confirmed in the implementation PRs #4–#6. Run `gradle :app:testDebugUnitTest :app:assembleDebug` with JDK 17, SDK 35 and Gradle 8.9; record actual results.
- No model has completed full hardware qualification according to §6.2. Test authentication, single-use, concurrent signing, restart, keyblob rollback and offline provisioning on real devices.
- Agree the WalletCert signing domain/body, issuer ID, challenge role/slot and hardware profile wire encoding with backend. Cross-platform CBOR and ECDSA vectors remain open.
- No complete offline payment flow or settlement demonstration is verified yet. Keep the demo experimental and OTC-TEST only.
- Backend baseline: NestJS and `GET /health`; issuer, settlement and dashboard are not implemented in the inspected revision.

## Update procedure

For each implementation PR, update this file in the same branch with the affected stage, concrete changes, evidence, remaining work and next step. Only set **Verified** after the relevant specification acceptance criteria have been demonstrated; record test commands/results and device models where applicable. Keep this tracker aligned with §21.1/§22 when the specification changes.
