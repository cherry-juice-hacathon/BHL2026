# UnplugPay
Experimental Android wallet and issuer API for offline test payments.

## Demo
- [Signed Android test APKs](https://github.com/cherry-juice-hacathon/BHL2026/releases)
- [Android APK workflow](https://github.com/cherry-juice-hacathon/BHL2026/actions/workflows/android-apk.yml)

Android 12+ is required. Test funds only. Each successful `main` build publishes a signed prerelease with the APK, SHA-256 checksum and signing certificate. PR preview artifacts are intended for clean test installations; use releases with a matching certificate to update an existing wallet.

## Features
Added:
- [x] Android wallet with offline payment and issuer integration.
- [x] JVM tests and automatic signed APK prereleases from `main`.
- [x] Published APK checksum and signing certificate.

Planned:
- [ ] Complete physical-device qualification and end-to-end verification.

## Tech stack
- Kotlin, Android SDK 35, JDK 17 and Gradle 8.9.
- TypeScript, NestJS and SQLite.
- GitHub Actions and GitHub Releases.

## How to run
Open `android/` in Android Studio with JDK 17, Android SDK 35 and Gradle 8.9, or run:

```sh
cd android
gradle :app:testDebugUnitTest :app:assembleDebug
```

See the [Android instructions](android/README.md) for device requirements and [signing setup](android/README.md#ci-and-apk-publication). See [backend instructions](backend/README.md) for local API setup.

## API
The HTTPS issuer API uses deterministic CBOR. See the [issuer contract](android/issuer-contract.md) and [backend documentation](backend/README.md).

## Project structure
- `android/`: native wallet, protocol implementation and Android tests.
- `backend/`: issuer API, ledger and settlement handling.
- `tests/`: shared protocol fixtures.
- `ui-design/`: interface references.
- `.github/workflows/`: continuous integration and APK publication.

## Author
P4tkry (https://github.com/P4tkry/)

## Licence
Copyright (c) 2026 Patryk Rusak

Permission is granted to use, copy, modify, and distribute this software
for non-commercial purposes only.

Commercial use is strictly prohibited without permission.
