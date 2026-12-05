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
Restart, rollback/keyblob restoration, trusted attestation verification, BLE, wallet and issuer are not implemented.
No INTERNET permission; the system's attestation provisioning may independently require connectivity.
