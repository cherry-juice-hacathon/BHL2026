# OneTimeCash Android hardware debug PoC

Diagnostic app only; no actual funds, payment protocol or secure-mode qualification.
Open the android directory in Android Studio with JDK 17, Android SDK 35 and Gradle 8.9.
The project currently requires a locally installed Gradle 8.9 (wrapper not committed).
Run gradle :app:assembleDebug from this directory or build/install using Android Studio.
APK: app/build/outputs/apk/debug/app-debug.apk.

## Test on real Android 12+ hardware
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
The diagnostic activity is unchanged. The separate crypto core now provides trusted attestation verification; restart/rollback/keyblob restoration, transport, wallet and issuer integration remain unimplemented.
No INTERNET permission; the system's attestation provisioning may independently require connectivity.


## Crypto core (experimental)

The separate packages `pl.cherryjuice.otc.crypto` and `pl.cherryjuice.otc.attestation` implement the foundation of Z3/Z10 in mechanism.md v0.2. The debug activity still tests disposable unauthenticated keys, not wallet keys.

- `KeystoreManager.generateCoinKey(challenge, profile)`: explicit StrongBox or TEE; single use, per-use biometric/device credential, attestation including device properties. Verification against a locally provided policy is mandatory before returning the key. No software fallback.
- `generateWalletKey()` and `signWalletMessage()`: separate persistent identity key; caller persists the returned alias exactly once during registration.
- `CoinSigner.signSpend(activity, alias, txId, coinId, amountAndRecipient, callback)`: constructs the exact domain-separated CBOR spend message and invokes the system BiometricPrompt with CryptoObject. Caller must durably persist immutable intent and SIGNING before calling; persist the signature/outbox before sending. UNCERTAIN must never restore funds. LOST requires wallet handling. Redeem and refresh signing are not yet exposed.
- `Ecdsa`: SHA-256, strict P-256 SPKI and DER ECDSA, low-S normalization/verification.
- `AttestationVerifier`: pinned leaf-to-root chain, challenge, hardware usage limit, model/patch/verified boot, revocations and new/historical checks. New keys use PKIX with bounded clock skew; historical mode is a deliberately restricted date-free signature/path check, not general PKIX. Chains with unsupported constraints or signature algorithms are rejected. Only full chains including the pinned root are currently accepted.

### Integration boundary

Construct AttestationPolicy only after authenticating the issuer trust package; do not use roots/allowlists supplied by the payment peer. Trust-package signature/CBOR decoding, monotonic persistence, wallet certification, KeyBinding and DAG verification are separate work. There is no bundled production trust policy. Experimental devices must be explicitly permitted and remain labelled experimental. Patch floors and qualification status are local inputs pending agreement on the signed trust-policy schema. The caller chooses TEE explicitly only if policy permits; no implicit downgrade. The receiver checks the remote proof against the independently derived challenge, never the challenge from the proof alone.

### Tests

From android/ with JDK 17, SDK 35 and Gradle 8.9:
```sh
gradle :app:testDebugUnitTest :app:assembleDebug
```
JVM tests use synthetic roots and certificates for parser and policy tests, and generated software keys only for signature verification. They are not proof of hardware enforcement.

Before accepting a real device profile, test §6.1 on physical hardware with a separately verified pinned root and explicit experimental allowlist: at least 50 offline key generations, system PIN/biometric and cancellation, two distinct signing attempts, concurrent attempts, reboot after spend, authorized app-state/keyblob restore, and record results per model/profile. Never run diagnostic signing with a real coin key. No real funds; do not label a profile qualified until these tests pass.


## Protocol core (§4–5)

`protocol/` adds a narrow RFC 8949 deterministic CBOR codec (no custom wire format or added codec dependency), full uint64, strict parser budgets, unsigned integer and bytes32 map keys, canonical re-encoding, structural schemas for §5, typed payment/mint models and §4.2 domain helpers. Existing SpendMessage now delegates to the shared codec.

Use ProtocolSchema.decode(type, bytes, limits, cborLimits) at input boundaries; decoding generic CBOR alone does not enforce record shape. Use decodeTrust for trust packages (64 KiB default). For proof bundles, pass conservative structural ceilings covering historical signed policies; check each node's actual limits against its authenticated historical policy in the future ProofVerifier, not the current policy alone. Default limits reflect the initial MVP. For settlement upload pass explicit server limits; this module does not implement chunking.

No proof authenticity, certificate or signature checks, amount conservation across inputs, policy verification, DAG traversal, or transport is performed here. The next layer must derive IDs and compare dictionary keys, resolve references, enforce authenticated policy/ownership and verify signatures. The profile-number mapping currently uses 1=TEE and 2=StrongBox, aligned with Android attestation SecurityLevel; agree wire mapping with backend. WalletCert issuer signature domain/body, key-challenge role wire representation and profile numbering need explicit cross-platform agreement where the spec does not define them. Do not send funds using this module alone.

Shared starter vectors are in repository-root tests/protocol-vectors.json. Kotlin tests cover primitives, schema failures, overflow, transaction/witness structure and reference hashes. Full per-structure vectors, shared fixture consumption on both platforms and Kotlin/TypeScript signature interoperability remain part of Z4 acceptance. Backend must use exact uint64 (BigInt), not JS Number for values above 2^53-1.
