# UnplugPay

## Android APK

- [GitHub Releases — podpisane wydania testowe](https://github.com/cherry-juice-hacathon/BHL2026/releases)
- [Android APK — CI](https://github.com/cherry-juice-hacathon/BHL2026/actions/workflows/android-apk.yml)

Po każdym udanym buildzie `main` CI publikuje wydanie testowe z APK, sumą SHA-256 i odciskiem certyfikatu podpisu (po skonfigurowaniu stałego klucza podpisującego). Android 12+. Wyłącznie środki testowe. Podglądowe artefakty PR nie służą do aktualizacji istniejącego portfela. Konfiguracja podpisu: [android/README.md](android/README.md#ci-i-publikacja-apk).
