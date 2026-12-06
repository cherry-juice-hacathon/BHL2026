# Provisional Android issuer HTTP contract

The NestJS backend implements the wallet, mint, trust and settlement routes below. This document describes the client contract; physical-device integration remains to be verified. All request/response bodies use the restricted deterministic CBOR profile. Record keys are numbered starting at 0 in the order shown. Base URL is HTTPS and issuer SPKI/network are provisioned independently.

- POST v1/wallet/challenge: [network_id, wallet_spki, pseudonym] record -> [challenge] record (32 bytes).
- POST v1/wallet/register: [network_id, wallet_spki, pseudonym, challenge, reg_signature] -> [WalletCert, canonical TrustPackage bytes]. Verify reg_msg; idempotently register the same wallet key.
- WalletCert issuer signature: ECDSA over C(["OTC/WALLET-CERT/v1", record(version, network_id, wallet_spki, role, display_name)]). Role 1 for personal wallet.
- POST v1/mint/challenge: [body, wallet_signature, WalletCert] with body [network_id, wallet_id, request_id, amount]. Signature over C(["OTC/MINT-CHALLENGE/v1", body]). Response [request_id, challenge].
- POST v1/mint: [body, wallet_signature] with body [network_id, wallet_id, request_id, amount, challenge, Output, canonical ProofBundle bytes, WalletCert]. Signature over C(["OTC/MINT-REQUEST/v1", body]). Issuer validates the challenge, attestation, binding, test limits, and must atomically deduplicate request_id per wallet. Response [coin_id, canonical complete issuance ProofBundle bytes]. Retry exact request returns exact stored result, never new value.
- POST v1/trust: canonical empty CBOR record request; response is a canonical CBOR byte string containing the signed TrustPackage. Verify the pinned issuer and monotonic version before storing.
- POST v1/settlement/chunk: [report_sha256, index, count, bytes] -> [report_sha256, index]. Report bytes are a canonical SettlementReport. Chunk ACK is transport acknowledgement only, not a financial result. Signed final result, authentication, durable server upload and conflict/redeem/refresh rules must be agreed.

Common implementation conventions: issuer_id = SHA-256(SPKI), TEE=1, StrongBox=2; trust lists sorted by bytewise canonical encoding, certificate serials unsigned minimal big-endian. The local min OS patch floor and explicit experimental flag are deployment configuration, not signed wire policy in v0.2. No production trust root or issuer private key in Android. Actual hardware qualification and backend integration are mandatory before demo claims.

## Proposed online-spend and settlement-result extension

REFRESH target challenge: H(C(["OTC/REFRESH-KEY/v1", network_id, coin_id, nonce])); the receiver target proof and binding are in RefreshBody, certificate DER is in the report bundle. Redeem/Refresh use existing §4.2 signatures. Client persists exact report bytes with queued signed requests.

POST v1/settlement/result: [query, wallet_signature, WalletCert]; query = record(version=1, network_id, wallet_id, report_sha256). Signature over C(["OTC/SETTLEMENT-QUERY/v1", query]). Server must authenticate, authorize ownership, and respond only after committed idempotent ledger processing. Response [result_body, issuer_signature]; result_body = record(version=1, network_id, wallet_id, report_sha256, entries, trust_package_bytes). Each entry = record(request_id, kind (1 redeem/2 refresh), coin_id, status (1 succeeded/2 blocked), mint_bundle_bytes (empty for redeem/blocked)). Entries must correspond exactly to signed requests in the report. Signature over C(["OTC/SETTLEMENT-RESULT/v1", result_body]). Trust package may be empty; signed newer trust otherwise required. Dispute state and full conflict evidence transport are unresolved; do not claim that result upload alone implements the ledger.


Tag [405] policy: accept exactly one explicit integer usageCountLimit = 1 in hardwareEnforced or softwareEnforced, while retaining the hardware key profile and all other attestation requirements. Android prefers hardware-enforced limits during initial profile selection; software enforcement is experimental and provides no hardware anti-rollback guarantee. No wire field or profile number changes.
