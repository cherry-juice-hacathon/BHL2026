# UnplugPay Android
Experimental Android wallet for offline test payments and issuer integration.

## Demo
- [Signed test APK releases](https://github.com/cherry-juice-hacathon/BHL2026/releases)
- [APK build and publication status](https://github.com/cherry-juice-hacathon/BHL2026/actions/workflows/android-apk.yml)

Android 12+ and compatible device security hardware are required. Test funds only; this project is not qualified for production payments.

## Features
Added:
- [x] Wallet storage, attestation verification and offline payment protocol.
- [x] Issuer registration, trust synchronization and settlement integration.
- [x] JVM tests and signed, commit-specific APK prereleases.

Planned:
- [ ] Complete physical-device qualification and end-to-end verification.

## Tech stack
- Kotlin, Android SDK 35, Android Gradle Plugin 8.7.3.
- JDK 17, Gradle 8.9, JUnit 4 and AndroidX instrumentation tests.
- Bouncy Castle, Kotlin coroutines and Google Play services Nearby.
- GitHub Actions, JKS and Android APK signing tools.

## How to run
Open this directory in Android Studio with JDK 17, Android SDK 35 and Gradle 8.9. A Gradle wrapper is not committed; install Gradle 8.9 locally.

```sh
gradle :app:testDebugUnitTest :app:assembleDebug
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. Instrumentation tests require an Android 12+ emulator or device:

```sh
gradle :app:connectedDebugAndroidTest
```

Hardware qualification requires physical devices and explicit authorization for system authentication prompts. See the development notes below for test limits and opt-in probes.

### CI and APK publication
The `.github/workflows/android-apk.yml` workflow runs after every push to `main`, or manually from `main`. With JDK 17, SDK 35 and Gradle 8.9, it runs JVM tests, builds the current debug/test variant and publishes a signed prerelease named `android-<full commit SHA>`. The application ID remains `pl.cherryjuice.otc.debug`. This is a test APK, not a production or Google Play release. The version code is the first-parent commit count; preserve `main` history without force pushes. Local builds without the CI property retain versionCode 1.

#### One-time signing setup
Reuse the keystore that signed existing installations to preserve update compatibility and wallet data. Keep the original unchanged and secure a separate copy outside the checkout. Re-encrypting the same private key or changing its keystore alias preserves the signing certificate. Generate a new key only if no suitable existing key is available; a new key cannot update installations signed by another certificate.

If a new key is required, run this outside the repository in a protected directory; keytool prompts for passwords:

```sh
keytool -genkeypair -v -keystore unplugpay-ci.jks -storetype JKS -alias unplugpay -keyalg RSA -keysize 3072 -validity 10000
```

Configure these repository Actions secrets through GitHub CLI using standard input, or Settings > Secrets and variables > Actions:

| Secret | Value |
|---|---|
| ANDROID_KEYSTORE_B64 | Base64 of the complete keystore, passed directly to the secret input without printing or saving it in the checkout. |
| ANDROID_KEYSTORE_PASSWORD | Keystore password. |
| ANDROID_KEY_ALIAS | Alias of the existing key, for example `unplugpay`. |
| ANDROID_KEY_PASSWORD | Private-key password. |

Keep keys and passwords out of the repository, logs and artifacts. The publication job downloads the completed build, signs it using a restricted temporary keystore, verifies the signature and ZIP alignment, deletes the temporary keystore, generates `SHA256SUMS.txt` and `signing-certificate.txt`, and publishes using `GITHUB_TOKEN`. Only the publication job receives `contents: write`. Missing secrets fail publication instead of distributing a temporary debug signature. Existing releases for the same commit are never overwritten.

Download `UnplugPay.apk` from Releases and verify its SHA-256 checksum and signing certificate. Android requires the previous and updated APK to have matching certificates. **Never uninstall a wallet containing unspent offline coins to change signing keys:** its Android Keystore keys can be permanently lost. The PR `android-preview` and `android-build-candidate` artifacts are for clean test installations, not wallet updates.

## API
The wallet uses the provisioned HTTPS issuer endpoint and pins. See [issuer-contract.md](issuer-contract.md) for the deterministic CBOR API and authentication rules. Signing configuration does not modify the application ID, API configuration or backend.

## Project structure
- `app/src/main/`: wallet UI, crypto, protocol, transport and issuer clients.
- `app/src/test/`: JVM unit tests.
- `app/src/androidTest/`: device and instrumentation tests.
- `app/build.gradle.kts`: application and CI version configuration.
- `issuer-contract.md`: issuer protocol documentation.

### Development notes
The following notes record development stages. Later sections supersede earlier diagnostic-app descriptions and limitations.

Diagnostic app only; no actual funds, payment protocol or secure-mode qualification.
Open the android directory in Android Studio with JDK 17, Android SDK 35 and Gradle 8.9.
The project currently requires a locally installed Gradle 8.9 (wrapper not committed).
Run gradle :app:assembleDebug from this directory or build/install using Android Studio.
APK: app/build/outputs/apk/debug/app-debug.apk.

#### Test on real Android 12+ hardware
1. Install and launch; record model, API and feature flags.
2. Run sequential test and copy report.
3. Run concurrent test repeatedly and copy report.
4. Enable airplane mode, disable Wi-Fi and mobile data, repeat both tests with fresh keys.
5. Compare reports on at least two phones.

Expected: one valid signature, second attempt rejected. Two valid signatures is a critical failure.
Zero valid signatures or generation errors are inconclusive/blocked, not a pass.
Each test uses a disposable, uniquely named key and deletes it afterward; no fallback to software.
The certificate chain and challenge are exported for independent analysis, not validated.
Local KeyInfo and flags are not proof that usageCountLimit is hardware-enforced.
Do not publish diagnostic reports without reviewing device/certificate metadata.
The diagnostic activity is unchanged. The separate crypto core now provides trusted attestation verification; restart/rollback/keyblob restoration, transport and issuer integration remain unimplemented; wallet storage is now available as a separate foundation.
No INTERNET permission; the system's attestation provisioning may independently require connectivity.


#### Crypto core (experimental)

The separate packages `pl.cherryjuice.otc.crypto` and `pl.cherryjuice.otc.attestation` implement the foundation of Z3/Z10 in mechanism.md v0.2. The debug activity still tests disposable unauthenticated keys, not wallet keys.

- `KeystoreManager.generateCoinKey(challenge, profile)`: explicit StrongBox or TEE; single use, per-use biometric/device credential, attestation including device properties. Verification against a locally provided policy is mandatory before returning the key. No software fallback.
- `generateWalletKey()` and `signWalletMessage()`: separate persistent identity key; caller persists the returned alias exactly once during registration.
- `CoinSigner.signSpend(activity, alias, txId, coinId, amountAndRecipient, callback)`: constructs the exact domain-separated CBOR spend message and invokes the system BiometricPrompt with CryptoObject. Caller must durably persist immutable intent and SIGNING before calling; persist the signature/outbox before sending. UNCERTAIN must never restore funds. LOST requires wallet handling. Redeem and refresh signing are not yet exposed.
- `Ecdsa`: SHA-256, strict P-256 SPKI and DER ECDSA, low-S normalization/verification.
- `AttestationVerifier`: pinned leaf-to-root chain, challenge, hardware usage limit, model/patch/verified boot, revocations and new/historical checks. New keys use PKIX with bounded clock skew; historical mode is a deliberately restricted date-free signature/path check, not general PKIX. Chains with unsupported constraints or signature algorithms are rejected. Only full chains including the pinned root are currently accepted.

##### Integration boundary

Construct AttestationPolicy only after authenticating the issuer trust package; do not use roots/allowlists supplied by the payment peer. Trust-package signature/CBOR decoding, monotonic persistence, wallet certification, KeyBinding and DAG verification are separate work. There is no bundled production trust policy. Experimental devices must be explicitly permitted and remain labelled experimental. Patch floors and qualification status are local inputs pending agreement on the signed trust-policy schema. The app tries StrongBox first and chooses TEE only if it independently passes the same security checks and issuer policy; existing activated wallets are not silently downgraded. The receiver checks the remote proof against the independently derived challenge, never the challenge from the proof alone.

##### Tests

From android/ with JDK 17, SDK 35 and Gradle 8.9:
```sh
gradle :app:testDebugUnitTest :app:assembleDebug
```
JVM tests use synthetic roots and certificates for parser and policy tests, and generated software keys only for signature verification. They are not proof of hardware enforcement.

Before accepting a real device profile, test §6.1 on physical hardware with a separately verified pinned root and explicit experimental allowlist: at least 50 offline key generations, system PIN/biometric and cancellation, two distinct signing attempts, concurrent attempts, reboot after spend, authorized app-state/keyblob restore, and record results per model/profile. Never run diagnostic signing with a real coin key. No real funds; do not label a profile qualified until these tests pass.


#### Protocol core (§4–5)

`protocol/` adds a narrow RFC 8949 deterministic CBOR codec (no custom wire format or added codec dependency), full uint64, strict parser budgets, unsigned integer and bytes32 map keys, canonical re-encoding, structural schemas for §5, typed payment/mint models and §4.2 domain helpers. Existing SpendMessage now delegates to the shared codec.

Use ProtocolSchema.decode(type, bytes, limits, cborLimits) at input boundaries; decoding generic CBOR alone does not enforce record shape. Use decodeTrust for trust packages (64 KiB default). For proof bundles, pass conservative structural ceilings covering historical signed policies; check each node's actual limits against its authenticated historical policy in the future ProofVerifier, not the current policy alone. Default limits reflect the initial MVP. For settlement upload pass explicit server limits; this module does not implement chunking.

No proof authenticity, certificate or signature checks, amount conservation across inputs, policy verification, DAG traversal, or transport is performed here. The next layer must derive IDs and compare dictionary keys, resolve references, enforce authenticated policy/ownership and verify signatures. The profile-number mapping currently uses 1=TEE and 2=StrongBox, aligned with Android attestation SecurityLevel; agree wire mapping with backend. WalletCert issuer signature domain/body, key-challenge role wire representation and profile numbering need explicit cross-platform agreement where the spec does not define them. Do not send funds using this module alone.

Shared starter vectors are in repository-root tests/protocol-vectors.json. Kotlin tests cover primitives, schema failures, overflow, transaction/witness structure and reference hashes. Full per-structure vectors, shared fixture consumption on both platforms and Kotlin/TypeScript signature interoperability remain part of Z4 acceptance. Backend must use exact uint64 (BigInt), not JS Number for values above 2^53-1.


#### Proof verification (§9, Z5 foundation)

`proof/ProofVerifier.kt` composes protocol decoding, pinned issuer signatures and Android attestation verification. It verifies all supplied history nodes, resolves deterministic UTXO IDs, checks signed historical policies, wallet certificates/offers/bindings, each input witness, conservation and transition limits, change ownership, duplicate keys and graph conflicts. Payment PREPARE takes an unsigned paid TxBody separately from its ancestor ProofBundle; FINAL takes a signed Transaction and the receiver-signed READY receipt. A paid transaction must not already appear in the ancestor bundle. History is walked without recursion. All supplied node IDs must be reachable for a payment. REFRESH is a trusted issuer checkpoint; old source cannot also be spent in the same bundle.

`checkCurrentAcceptance` is a pure check, not a persistence operation. It checks current trust version, payer/receiver revocation, quarantine, conflicts with previously verified spends, offer/key state, reservation-adjusted balance and full envelope size. Wallet integration must re-run verification with the latest authenticated trust snapshot inside the same DB transaction as acceptance. It must persist signed conflict evidence independently, and handle inbox replay, offer/key ownership and reservation locking atomically. PREPARE never credits funds. FINAL requires an authenticated READY and independently reconstructed original context/challenges.

Integration boundaries: `ProofTrust` must come from the authenticated local trust store (not the received bundle); trust-package verification/persistence is future work. Wallet certificate signature domain is unspecified in v0.2, so the constructor requires a local WalletCertificateMessage encoder agreed with backend; there is no permissive default. Issuer ID currently equals SHA-256 of issuer SPKI (confirm with backend). The session layer supplies independent receiver/change challenges (wire role/slot encoding still to agree), authenticates the peer and validates resume. It must calculate the complete serialized envelope upper bound (including 72-byte signatures and framing) before READY, and pass measured full envelope size to acceptance. Actual DB/transport orchestration, READY creation, ACK replay, verified cache, stale-trust warning, settlement, and durable conflict/quarantine storage are not implemented here.

The attestation verifier uses current authenticated hardware policy during graph verification; READY_VALIDATED skips certificate date rechecking but still requires new_keys eligibility. Full revocation can therefore reject a graph before any conflict evidence is returned; the separate settlement proof-evidence path must handle revoked/conflicting histories. Conflict evidence returned here is only from successfully validated signed spends; no unsigned PREPARE conflict is treated as cryptographic proof. Repeated keys or offers are rejected even if a full conflicting branch cannot be extracted. Synthetic JVM tests exercise a signed issuer, synthetic attestation certificates and full payment preparation/finalization; these do not qualify real hardware. Run `gradle :app:testDebugUnitTest :app:assembleDebug`.


#### Wallet storage (A4 / Z5, Z7, Z9)

`wallet/` uses private SQLiteOpenHelper storage (no Room/KSP dependency), one database per wallet/network. The current diagnostic Activity does not expose a wallet UI. Call repository operations off the UI thread; use one repository instance per wallet and recover interrupted signing once at startup, before starting any signer.

- Import issuer ISSUE after ProofVerifier validation; local key alias/SPKI match, unique coin/key IDs, integer amounts, reservation-adjusted hold cap and idempotent import. REFRESH import is not implemented.
- Available balance and deterministic input selection; locked/uncertain/lost/spent/locally quarantined coins excluded. Current trust quarantine and wallet revocation checked; model/certificate eligibility is rechecked in PREPARE/FINAL, not in every balance query. Selection is greedy, not an optimizer for proof size/transition limits.
- Sender: verified immutable body + ancestor bundle + receiver READY -> atomic input lock -> durable SIGNING ticket -> each verified signature persisted -> complete FINAL + atomic outbox/change/spent-input commit. No ACK required to credit change. Failed signing stays UNCERTAIN or LOST; startup recovery never releases SIGNING inputs. Explicit cancellation before signing or abandonment after a proven LOST input releases only untouched inputs.
- Receiver: register local offer, verify PREPARE and reserve once, store signed READY before returning, revalidate FINAL/current state under a write transaction and atomically insert history/UTXO/inbox. Repeated accepted payment does not credit twice; short RESUME can retrieve an accepted record. Expiring reservations does not unbind offers.
- Store locally observed signed conflicts and quarantine their dependent coins, keep exact signed transaction and READY for retransmission, verify signed ACK with receiver wallet key.

The wire envelope does not exist yet; size arguments MUST be locally calculated, including framing. Storage checks the minimum FINAL component size using max-length witnesses and READY; this is not the final envelope codec. Stored histories retain complete canonical bundles per local coin (denormalized MVP, not yet deduplicated §16 tables); storage ceiling 1 MiB per bundle, policy default 256 KiB. No database encryption beyond the Android app sandbox; no database anti-rollback guarantee.

Integration still required: authenticated trust provider and atomic trust updates sharing the same wallet lock, wallet registration/cert storage, construction/merging/pruning of ancestor bundles, authenticated session/RESUME and PAYMENT_REPLAY after missing prepared record, actual CoinSigner orchestration and ACK generation, policy/hold/change validation in the transaction builder, complete conflict proof bundle export/reporting, settlement/refresh and UI. Current trust failures after hardware signing may prevent commitSigned; witnesses remain persisted but there is no automated recovery/export workflow yet. No funds should be credited by bypassing repository checks. Do not treat stored aliases as proof of unused hardware budget.

Unit tests: `gradle :app:testDebugUnitTest`. SQLite instrumentation tests: `gradle :app:connectedDebugAndroidTest` on an Android 12+ emulator or device. Hardware qualification requires physical devices separately.

#### Nearby transport (A5)

`NearbyTransport` is a foreground-only P2P_POINT_TO_POINT adapter using Google Play services Nearby 19.5.1. Request permissions before start; expose the token to both users and require explicit confirmation. Discover currently chooses the first endpoint; cancel/restart if it is not the intended peer. Logical endpoint UUIDs are app-defined ephemeral names (Nearby does not provide the local endpoint ID) and must be bound into the wallet session handshake. The transport does not authenticate wallet identities. It closes on rejection, disconnect, transfer failure, overflow or timeout. Use sequential sends and close the instance when leaving the payment screen. Test in airplane mode with Bluetooth/Wi-Fi enabled; no hardware test has run yet.

#### Authenticated trust and issuer adapter

`IssuerConfig` pins the network and issuer SPKI out of band and holds local hardware qualification. `TrustVerifier` authenticates packages and policies, rejects foreign keys/networks and unordered/duplicate lists, builds attestation policy and converts clock skew seconds to milliseconds. The trust list ordering is bytewise canonical CBOR, serials are unsigned minimal bytes; agree these conventions with backend. `WalletRuntime` shares a single SQLite helper for trust and wallet operations; migration 1→2 adds the trust table. `WalletCertificates` chooses the domain ["OTC/WALLET-CERT/v1", unsigned body] (requires backend agreement). No root/issuer pin is downloaded from an untrusted connection. No profile is automatically qualified. `IssuerHttpClient` is a proposed HTTPS CBOR adapter; the backend currently lacks these endpoints, so no successful registration/mint/settlement is claimed. No persisted registration workflow yet.

#### Foreground payment engine (A6)

`PaymentEngine` implements session authentication, trust synchronization, signed offers, proof-table assembly, exact max-size replay frame calculation, durable PREPARE/READY, per-input system authentication and signature persistence, atomic change/outbox, ACK and authenticated RESUME/REPLAY. It does not silently unlock inputs on cancellation; caller must close the transport on exit and present pending/uncertain states. `Frames` uses maps {0:1,1:type,2:fields array}; numeric message codes and challenge role/slot (receiver 1/0, change 2/1) are explicit implementation conventions needing backend/cross-platform agreement. START distinguishes a new payment from RESUME. The local store reconstructs missing preparation only with the original locally stored offer and signed READY. Physical tests, timeout/race tests, partial-signature continuation and real issuer integration remain open.

#### Android demo application (A8)

The launcher is now `ui/WalletActivity`. The diagnostic Activity is not registered in the app manifest and is not accessible from any user-facing screen. Engineering probe source is retained for device qualification. This is a functional native Android shell, not the final design-system implementation. It uses actual stored wallet values, explicit issuer pin/network setup and automatic hardware profile selection, foreground permissions and token comparison, confirmation of amount/recipient, pay/receive/resume, test issuance, history and signed report upload. The UI never fabricates a balance or marks an upload as financially settled. Provisioning requires the separately implemented HTTPS issuer API; see [issuer-contract.md](issuer-contract.md). The default patch floor (202601) is a configurable experimental setup choice, not a claim that devices are qualified. No real money.

`LocalSetup` persists the identity alias before registration and reuses it on retry. Mint requests are persisted before submission and retried byte-for-byte; import remains idempotent. Settlement report bytes are persisted with AtomicFile and uploaded in fixed chunks. The report remains pending until an authenticated issuer result protocol exists. Redeem/refresh signing, conflict evidence upload, partial-signature resume, final UX and physical qualification remain incomplete.

#### Online spend journal and results

Redeem and REFRESH now use dedicated domain-separated coin signatures and the SQLite settlement_queue; migration 3 adds the queue without destructive migration. Before signing, the old UTXO is locked, current history and target proof are validated, and a durable SIGNING transition is committed. A signed request is included in the persisted report; uncertain signing never unlocks the input. Refresh reserves its old value while pending and imports exactly one issuer-signed same-value/same-wallet checkpoint on a valid result. The provisional signed result convention is described in issuer-contract.md. Settlement conflicts with revoked histories and dispute recovery still need backend integration. These paths are not validated on hardware or against a running issuer.

Migration 4 preserves full verified conflict bundles for reporting. Same-intent partial signing can continue only untouched PREPARED inputs; original signed READY permits original policy hash without accepting revoked models. UI exposes pending delivery, incomplete signing, explicit unsigned cancellation, and redeem/refresh intent selection. The remaining limitations include physical verification, conflict/dispute processing on the issuer, report size/merging limits, and server wire contract agreement.

#### Verification checklist

Use JDK 17, Android SDK 35 and Gradle 8.9. CI runs assembleDebug and testDebugUnitTest; connectedDebugAndroidTest and the §6.1 device qualification require an emulator/physical devices. Required end-to-end checks: register/issue on a real issuer, airplane mode A→B→C, multi-input and change, mismatched token rejection, lost ACK and same-intent replay, restart during signing, trust update while prepared, redemption/refresh and issuer conflict/quarantine. Do not claim production safety or a verified demo before these checks pass. The local development environment did not contain Gradle/Android SDK and could not reach GitHub directly.

#### UnplugPay onboarding and wallet design (A8 / Z16)

The launcher uses the palette and rounded surfaces from [ui-design](../ui-design/README.md) with native Android views and a system sans-serif fallback (Inter Tight is not bundled). New users see welcome, automatic hardware compatibility result, pseudonym, secure screen-lock setup, pinned issuer configuration and registration; a ready screen appears only after verified registration. Previously registered wallets reopen locally without requiring Internet. Incomplete registration resumes with the existing immutable setup rather than regenerating the identity. No credentials, real funds or fabricated success states are introduced.

Wallet, payment/recovery, UTXO history, funds, settlement and security screens read the existing runtime. The wallet shows trust version/age and pending/uncertain operations; stale trust is an advisory, known revocation blocks new payments. Token comparison uses explicit matching/mismatching choices. Confirmation shows the exact selected change from PaymentEngine, not a balance-derived estimate. Online actions require connectivity, and a settlement response is not a blanket claim that all funds were settled. Feature flags do not gate onboarding. Automatic selection never falls back to software or changes an activated wallet's profile.

Verification: run `gradle :app:testDebugUnitTest :app:assembleDebug` (includes ActivationPreflightTest), then test first-run/rotation, hardware blocked state, lock setup, offline activation rejection, interrupted registration retry, registered offline launch, mismatched token, pending transfer selection and signed retry, full revocation, online-operation errors and screen-reader/large-text usability on supported devices. This revision has not been built or run locally: no Android SDK/Gradle is available in the editing environment. Existing protocol and physical-device qualification blockers remain.

#### Device-review follow-up (PR #19)

Android feature flags for single/limited use are diagnostic only. Before configuring/registering a new wallet, the selected hardware profile is tested with a disposable key using the same single-use and authentication parameters as a coin key, KeyInfo and local attestation challenge/security levels/hardware tag 405. It is always deleted; no signature or value is created. This local probe does not establish a trusted root or qualify a model; real coins still require the issuer-pinned AttestationVerifier. The hardware screen displays only a running check and compatible/incompatible result; no manual profile or diagnostics controls. The app attempts StrongBox, then TEE. At initial activation it repeats the selection with the authenticated issuer policy and persists the strongest passing profile atomically with the wallet certificate. Existing activated wallets retain their immutable issuer/profile.

Amount entry is a full-height keypad sheet with a fixed footer, comma or physical keyboard dot, two decimals and limits from the authenticated policy (further reservation/hold checks remain in the engine). Token comparison and payment confirmation use dedicated sheets; exact selected change and projected remaining balance are distinct. Explicit incoming recovery lists persisted preparations/bound offers; ACK-only recovery is available on accepted history entries. The chosen transaction ID is checked by the engine before replay. Online actions are disabled without validated connectivity; changes refresh the relevant page. History includes actual outgoing transfers, accepted incoming transfers, ISSUE origins and online requests, with search/direction filters, neutral REFRESH, and SQLite v5 migration for local timestamps. Legacy records without dates show unknown; timestamps do not prove transaction time. No balance is inferred by summing history.

Visual convention: system sans-serif (Roboto on typical Android), OTC as the display denomination; the original Penpot PNGs remain reference material. See `ui-design/README.md`. Added amount/contrast JVM tests and instrumentation tests for history migration and incoming-recovery records. Repeat hardware onboarding on SM-S911B, then validate full-screen sheets with larger text, screen reader and compact devices. Source changes are not confirmation of those tests.

#### Automatic hardware compatibility

The onboarding check runs automatically on entry; it displays only a loading state followed by a compatible/incompatible result. If no secure screen lock exists, the user must configure one before retrying. No feature flags, manual profile selector, experimental consent control or diagnostic activity are exposed. A local disposable key check is not full device qualification. Before first activation, registration validates the signed issuer trust package and tests StrongBox then TEE using the full pinned attestation verifier; both failures block activation. The chosen profile is persisted with the verified registration. Previously activated wallets retain their stored profile and reopen offline. The internal OTC-TEST network restrictions and hardware qualification requirements remain unchanged; UI uses OTC. Unit tests cover order, no software fallback, secure-lock prerequisite and cancellation. Device verification still required.

#### Local compatibility versus issuer qualification (SM-S911B regression)

The automatic preflight distinguishes ATTESTED, ATTESTATION_LIMIT_NOT_EXPOSED and INVALID. A missing/unrecognized usageCountLimit tag is not by itself a local rejection. StrongBox is tried first, then TEE only after an unsuccessful test; neither software keys nor explicitly wrong/software-enforced limits pass. Local validation checks the hardware security level, required per-use authentication, certificate chain structure, challenge and locked verified boot. It uses a fresh disposable key, verifies an actual authenticated signature over a non-payment message, and attempts a second signature. Only explicit key invalidation or confirmed alias exhaustion after the first valid signature counts as local exhaustion; cancellation or unrelated failures do not count. The presented root is not trusted for payments. This test is an observation, not proof of hardware enforcement or rollback resistance.

The screen stays simple: “Telefon zgodny” with a note when issuer qualification is still pending. Registration checks the issuer-pinned roots and policy, still strictly requires hardware-enforced tag 405 = 1, and selects only a profile passing both checks. A missing required limit yields “Brak wymaganego pola w atestacji emitenta”; per-profile reasons are recorded locally without exposing diagnostic controls. No activated wallet changes profile.

JVM tests exercise missing/invalid/attested parser states and the real pinned verifier on synthetic certificates. For the physical regression, use a Samsung SM-S911B with secure screen lock and run `gradle :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.otcHardwareProbe=true -Pandroid.testInstrumentationRunnerArguments.class=pl.cherryjuice.otc.ui.HardwareCompatibilityDeviceTest` and approve the system prompt. The device test is intentionally opt-in; unattended CI cannot authorize biometric/PIN. A firmware update may expose the tag; the JVM test covers the exact absent-tag case. Do not treat a local pass as authorization to issue or accept a coin.

#### Display branding

The user-facing Android app is named UnplugPay. Wallet amounts and system authorization labels display OTC, with no test/demo version banners. This is a presentation-only change: the signed protocol currency remains OTC-TEST, the issuer/network configuration and qualification policy are unchanged, and the units are not PLN or real money. Technical documentation continues to distinguish test and production environments.

#### Automatic Resource Portal connection

Fresh wallets use `IssuerDeployment.kt` with the deployment's public HTTPS endpoint, network ID and P-256 SPKI. The SPKI SHA-256 fingerprint is checked before use. The OS patch floor is 202601, matching deployment configuration; the previous local eligibility policy is retained, and signed issuer policy and full attestation still gate activation. No administrator token or private key is in Android. After security consent, activation runs automatically when validated connectivity is available, otherwise waits for reconnection with an explicit retry path. Existing stored wallets retain their original network, endpoint, key and identity; there is no reset or automatic migration. Existing registrations open without a network call.

For the pinned RP deployment, foreground start/reconnection triggers serialized trust refresh and submission/retry of persisted settlement reports or available proof/intent data through the existing authenticated clients. Trust is accepted only via the pinned verifier and monotonic TrustStore; report results must be signed. Failed synchronization leaves local state intact and can be retried on reconnection or manually from settlement. No periodic/background job, no automatic issuance or new spend signatures. Other stored issuers do not receive automatic uploads. The RP service was running but its model allowlist still blocks new keys on SM-S911B. Physical-device activation and CI remain to be verified.

#### Current onboarding: attestation-only compatibility (PR #21)

This supersedes the earlier runtime-exhaustion onboarding flow. The compatibility screen reads Android feature declarations and a disposable key's KeyInfo and X.509 Android attestation; it does not sign a message or invoke biometric/PIN authorization. The key uses the actual coin-generation parameters and is deleted in finally. StrongBox is preferred, then TEE only if it independently meets the required tags. A hardware authorization list with usageCountLimit tag 405 = 1 is mandatory, alongside the other required attested parameters. Missing, software-enforced or invalid tags fail closed. Android feature declarations are informational and do not determine eligibility. If both profiles fail, the screen shows per-profile green successes, red failures, amber informational declarations and gray unchecked items, including actual observed tag IDs. Existing incomplete registrations show the same compatibility report. Full issuer-pinned certificate chain, model policy and revocation verification remain mandatory at activation and coin generation; local path validation alone does not establish issuer trust. Runtime exhaustion tests remain engineering-only, not called from the wallet UI. Unit tests cover missing/wrong/software limits, other checks staying visible, patch floor and StrongBox-first selection. Physical device verification remains pending.


#### Hardware-first tag 405 fallback (current policy; supersedes conflicting earlier onboarding notes)

The key itself must remain StrongBox or TEE backed. A single explicit integer usageCountLimit [405] = 1 in hardwareEnforced is preferred; softwareEnforced is accepted as an experimental fallback. Missing, malformed, duplicate (including across lists), or wrong values fail. All other pinned attestation and model checks remain required. Initial selection ranks StrongBox hardware, TEE hardware, StrongBox software, TEE software. The screen marks software enforcement amber and allows continuation. Existing wallets retain their selected profile, and every actual coin key is revalidated. Software enforcement does not establish hardware rollback protection or offline double-spend prevention. OTC-TEST demonstration only; test execution and device qualification pending.


#### Issuer registration errors

The registration/retry screen displays a concise Polish failure reason for the failed activation stage: identity, challenge, HTTP/network, issuer registration, certificate/trust verification, profile policy or local storage. For profile failures it reports only the StrongBox/TEE rejection reasons, not the initial Android declarations. A generic HTTP rejection is explicitly identified when the server does not provide details. No raw exception messages, response bodies or stacks are displayed for these errors. The hardware compatibility screen retains its original diagnostic list; retry does not bypass any attestation or policy checks.

## Author
P4tkry (https://github.com/P4tkry/)

## Licence
Copyright (c) 2026 Patryk Rusak

Permission is granted to use, copy, modify, and distribute this software
for non-commercial purposes only.

Commercial use is strictly prohibited without permission.
