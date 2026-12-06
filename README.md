# UnplugPay

**Płatności między telefonami bez dostępu do Internetu.**

Projekt zespołu Cherry Juice przygotowany na Best Hacking League 2026, kategoria Software — „Cyfrowa Tarcza: Systemy Odporne na Kryzys”.

> **Status: eksperymentalny proof of concept.** Wszystkie środki są testowe (OTC-TEST), mimo prezentowania kwot w PLN. Projekt nie jest bankiem, produkcyjnym systemem płatniczym ani zaudytowanym rozwiązaniem finansowym.

[APK i wydania](https://github.com/cherry-juice-hacathon/BHL2026/releases) · [Specyfikacja protokołu](mechanism.md) · [Stan implementacji](implementation%20stages.md) · [Backend](backend/README.md) · [Android](android/README.md) · [Projekt UI](ui-design/README.md)

## 1. Problem i rozwiązanie

Blackout, awaria operatora lub uszkodzenie infrastruktury mogą uniemożliwić autoryzację płatności elektronicznych. UnplugPay przenosi weryfikację transferu na urządzenia użytkowników. Po wcześniejszym przygotowaniu portfela, pobraniu zaufanej polityki i zasileniu środkami, dwa kompatybilne telefony mogą wymieniać podpisane dowody wartości lokalnie, bez odpytywania serwera przy każdej płatności.

Emitent pozostaje potrzebny do kontrolowania emisji, publikacji polityki zaufania oraz późniejszego rozliczenia. Nie jest to globalny blockchain. Rozwiązanie nie eliminuje potrzeby zasilania telefonów, lokalnej łączności radiowej ani okresowego dostępu do Internetu.

### Funkcje obecne w kodzie

- Natywny portfel Android: aktywacja, zgodność urządzenia oceniana przez API, saldo, historia, wysyłanie, odbieranie i zarządzanie środkami.
- Lokalna komunikacja P2P przez Google Nearby Connections, odkrywanie urządzeń, potwierdzenie tokenu, podpisane komunikaty, ekrany wyniku i wznowienie transferu.
- Weryfikacja kryptograficzna pochodzenia środków, jednorazowe klucze monet, zapis UTXO i historii w SQLite.
- Emisja zasilana przez PayU Sandbox, trwałe oczekujące zamówienia i ponawianie żądań.
- Synchronizacja zaufania, raportowanie historii, wykrywanie konfliktów, kwarantanna oraz operacje redeem i refresh.
- Panel administratora emitenta z zarządzaniem polityką urządzeń, limitami emisji i przeglądem zdarzeń.
- CI dla Androida i backendu, publikacja obrazów Docker i mechanizm wydawania podpisanych APK.

Obecność kodu nie oznacza przejścia pełnych testów integracyjnych; aktualny zakres weryfikacji opisuje [tracker](implementation%20stages.md).

## 2. Architektura

```mermaid
flowchart TB
    P[PayU Sandbox] <-->|HTTPS, zamówienia i status| E[Emitent NestJS]
    ADM[Panel administratora] --> E
    E <--> DB[(SQLite emitenta)]
    E <-->|Online: rejestracja, emisja, zaufanie, rozliczenie| A
    E <-->|Online: synchronizacja i raporty| B
    subgraph TA[Telefon A]
        A[Portfel Android]
        A <--> DA[(SQLite)]
        A <--> KA[Android Keystore]
    end
    subgraph TB2[Telefon B]
        B[Portfel Android]
        B <--> DB2[(SQLite)]
        B <--> KB[Android Keystore]
    end
    A <-->|Offline: Nearby Connections, podpisane dowody| B
```

| Komponent | Technologia i odpowiedzialność |
|---|---|
| Android | Kotlin, natywne widoki Android, API 31–35; interfejs, portfel i orkiestracja płatności |
| Transport | Google Play Services Nearby 19.3.0, Kotlin Coroutines 1.9.0; lokalne połączenie point-to-point i ograniczone strumienie |
| Kryptografia | Android Keystore/KeyMint, StrongBox lub TEE, ECDSA P-256/SHA-256, Bouncy Castle 1.80, X.509 |
| Protokół | Deterministyczny CBOR, SHA-256, identyfikatory i podpisy z separacją domen, kwoty całkowite |
| Backend | Node.js >=22.13 i <25, TypeScript, NestJS 11, Express, SQLite z WAL |
| Panel | HTML, CSS i JavaScript, serwowane przez backend |
| Zasilanie | PayU Sandbox, OAuth, checkout HTTPS, weryfikowane powiadomienia i status zamówienia |
| Projektowanie | Penpot, eksporty PNG i oryginalne logotypy SVG |
| Testy i CI | JUnit, Android instrumentation, Jest, Supertest, GitHub Actions, GHCR |

## 3. Jak działa płatność offline

Jednostka wartości jest reprezentowana przez niewydane wyjście transakcji (UTXO). Każde wyjście ma identyfikator, kwotę, powiązanie z kluczem właściciela oraz dowód pochodzenia. Portfel nie przesyła prywatnego klucza ani nie ufa saldu zadeklarowanemu przez drugi telefon.

```mermaid
sequenceDiagram
    participant A as Nadawca
    participant B as Odbiorca
    participant K as Keystore nadawcy
    A->>B: Nearby, potwierdzenie tokenu
    A<<->>B: HELLO / SESSION_AUTH, wymiana zaufania
    B->>A: Oferta odbioru z dowodem klucza
    A->>B: PREPARE i historia pochodzenia
    B->>A: Podpisane READY
    A->>A: Trwały intent i rezerwacja wejść
    A->>K: Autoryzacja i podpis wydania
    K-->>A: Podpis jednorazowy
    A->>A: Zapis podpisu i outbox
    A->>B: FINAL z dowodami
    B->>B: Walidacja i atomowy zapis
    B-->>A: ACK
```

Przykład: z wyjścia o wartości 100 jednostek nadawca tworzy wyjście 30 dla odbiorcy i 70 reszty dla siebie. Odbiorca może wykorzystać otrzymane wyjście w kolejnej płatności offline, przy spełnieniu polityki i limitów protokołu. Mechanizm weryfikuje graf pochodzenia (DAG), podpisy emitenta i właścicieli, zachowanie wartości, powiązanie ofert i kluczy oraz znane konflikty.

Podpis wydania nie jest cofany przez brak ACK. Journal, inbox/outbox, deterministyczne identyfikatory i ponowne dostarczenie tych samych danych ograniczają ryzyko powtórnego zaksięgowania i umożliwiają odzyskiwanie po przerwaniu połączenia. Niepewnego podpisania nie wolno traktować jako przywrócenia dostępnych środków.

## 4. Bezpieczeństwo i zgodność sprzętowa

Android generuje nieeksportowalne klucze monet z limitem jednego użycia (`setMaxUsageCount(1)`). Odbiorca sprawdza dowody atestacji względem zaufanej polityki emitenta, zamiast polegać wyłącznie na lokalnych flagach Androida. Tożsamość portfela korzysta z osobnego klucza; klucze monet służą wydawaniu wartości, a nie potwierdzaniu sesji.

| Profil | Znaczenie |
|---|---|
| StrongBox / TEE i hardwareEnforced [405] = 1 | Preferowany limit sprzętowy; ochrona przed ponownym podpisem zależy od faktycznej implementacji i kwalifikacji sprzętu |
| StrongBox / TEE i softwareEnforced [405] = 1 | Eksperymentalna zgodność; limit programowy nie zapewnia ochrony przed odtworzeniem stanu i double spending offline |
| Brak poprawnej atestacji lub brak dopuszczenia wariantu | Odrzucenie przez politykę emitenta |

Profil klucza i miejsce egzekwowania limitu to odrębne właściwości. Warianty są dopuszczane według dokładnego brand/model/profile/405. Aplikacja preferuje limit sprzętowy, a następnie StrongBox względem TEE. API zgodności wykorzystuje tymczasowy challenge i nie rejestruje portfela. Rejestracja powtarza właściwą weryfikację.

Dodatkowe zabezpieczenia: przypięty publiczny klucz emitenta, weryfikacja łańcuchów certyfikatów i challenge, polityka verified boot i patchy, podpisane pakiety zaufania, monotoniczna wersja, odwołania, systemowa autoryzacja podpisania i ograniczenia parserów. Sieć testowa i izolowany MOCK mają odrębne identyfikatory i dane zaufania.

**Granica gwarancji:** dwa izolowane odbiorniki nie mają globalnej wiedzy o wydaniach. W trybie programowym konflikt może zostać wykryty dopiero po otrzymaniu obu historii. Nawet przy limicie sprzętowym pełna odporność na rollback, równoległe podpisy i awarie wymaga kwalifikacji urządzenia. SQLite nie jest mechanizmem sprzętowego anti-rollback.

## 5. Zasilanie i odzyskanie łączności

1. Portfel zapisuje identyfikator zamówienia i kwotę przed wywołaniem API.
2. Emitent tworzy zamówienie PayU Sandbox, a użytkownik otwiera dozwolony checkout HTTPS.
3. Backend weryfikuje podpis powiadomienia i niezależnie odczytuje stan zamówienia u operatora.
4. Wyłącznie zgodne zamówienie COMPLETED upoważnia do emisji. Zużycie zamówienia i zapis wyniku mint są atomowe; dokładny retry nie emituje kolejnych środków.
5. Aplikacja importuje podpisany dowód emisji do portfela.
6. Po odzyskaniu Internetu portfel może pobrać nowszy pakiet zaufania i przesłać podpisane raporty. Emitent sprawdza historię, wykrywa sprzeczne wydania oraz zapisuje konflikty i kwarantannę. Operacje redeem/refresh wykorzystują podpisane wyniki rozliczenia.

Checkout nie jest potrzebny podczas płatności offline. Nie ma produkcyjnego PayU, realnych wypłat, automatycznych zwrotów ani rzeczywistego rozrachunku bankowego. Pełna integracja i zachowanie w awariach wymagają dalszej weryfikacji.

## 6. Uruchomienie demonstracji

### Instalacja APK

Pobierz `UnplugPay.apk` z [GitHub Releases](https://github.com/cherry-juice-hacathon/BHL2026/releases), jeśli podpisane wydanie jest dostępne. Sprawdź dołączone `SHA256SUMS.txt` i certyfikat podpisu.

Wymagania: Android 12+ (API 31), Google Play Services z Nearby, włączona lokalna łączność i wymagane uprawnienia, bezpieczna blokada ekranu oraz zgodność atestacji z polityką emitenta. Sam Android 12 nie gwarantuje zgodności. Emulator nie zastępuje testu sprzętowego.

Domyślny APK korzysta z `https://unplugpay.p4tkry.pl` i niezależnie przypiętego klucza emitenta (patrz `IssuerDeployment.kt`). Jest to adres skonfigurowany w kodzie, nie gwarancja dostępności usługi.

### Budowanie Androida

Wymagane: JDK 17, Android SDK 35, Gradle 8.9 (wrapper nie jest dołączony).

```sh
git clone https://github.com/cherry-juice-hacathon/BHL2026.git
cd BHL2026/android
gradle :app:testDebugUnitTest :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Można również otworzyć katalog `android/` w Android Studio. Testy na podłączonym urządzeniu: `gradle :app:connectedDebugAndroidTest`. Nie odinstalowuj portfela z niewydanymi monetami, aby zmienić podpis APK; utrata kluczy może oznaczać utratę wartości testowej.

### Backend lokalny

Wymagane: Node.js >=22.13.0 <25, npm; OpenSSL CLI dla testów korzystających z certyfikatów.

```sh
cd backend
npm install
npm run build
npm test
# Po skonfigurowaniu zmiennych środowiskowych:
npm run start:prod
```

Konfigurację oraz przygotowanie poświadczeń opisuje [backend/README.md](backend/README.md). Najważniejsze parametry:

| Zmienna | Znaczenie |
|---|---|
| OTC_NETWORK_ID | Identyfikator sieci, 32 bajty hex |
| OTC_ISSUER_KEY_FILE, OTC_ROOT_FILES | Plik prywatnego klucza P-256 i tablica JSON ścieżek zaufanych root CA |
| OTC_MODELS | Dokładne warianty urządzeń i polityka dopuszczenia |
| OTC_DB, OTC_ADMIN_TOKEN | Trwała baza i sekret API administratora (min. 32 znaki) |
| OTC_ADMIN_PASSWORD_FILE | Osobny plik hasła konsoli; bez niego logowanie wyłączone |
| OTC_MIN_OS_PATCH, OTC_ALLOW_EXPERIMENTAL | Polityka bezpieczeństwa urządzeń |
| OTC_MODE, OTC_ISSUE_BUDGET | TEST lub izolowany MOCK, limit emisji |
| PAYU_SANDBOX_POS_ID, PAYU_SANDBOX_CLIENT_ID | Identyfikatory testowej integracji |
| PAYU_SANDBOX_CLIENT_SECRET_FILE, PAYU_SANDBOX_SECOND_KEY_FILE | Sekrety PayU montowane jako pliki |
| PAYU_PUBLIC_BASE_URL | Publiczny adres HTTPS dla powrotu i powiadomień |

Domyślny port: 3000. Własny emitent wymaga zgodnego provisioningu sieci i publicznego klucza w aplikacji; zmiana samego URL nie wystarcza. Nie umieszczaj sekretów w Git ani APK. Starszy grupowy schemat polityki urządzeń wymaga jawnej migracji — aplikacja nie resetuje bazy automatycznie.

### Docker

Z katalogu głównego repozytorium:

```sh
docker build -f backend/Dockerfile -t unplugpay-backend .
docker run --rm -p 3000:3000 \
  --env-file /path/to/backend.env \
  -v unplugpay-data:/data \
  -v /path/to/credentials:/run/credentials:ro \
  unplugpay-backend
```

Ustaw ścieżki do kluczy i bazy zgodnie z montowaniami, zapewnij UID 1000 dostęp do plików i zapis w wolumenie. Wdrożenie powinno korzystać z HTTPS, ograniczenia dostępu do admina, limitów żądań, kopii zapasowych i jednej instancji backendu. Obraz CI: `ghcr.io/cherry-juice-hacathon/bhl2026-backend:latest` (dostępność zależy od publikacji GHCR).

### Scenariusz dla jury

- Przygotuj dwa zgodne telefony online, aktywuj portfele i zasil nadawcę przez testowy checkout PayU.
- Wyłącz Internet w obu telefonach, zachowując możliwość lokalnej komunikacji Nearby.
- Odbiorca rozpoczyna odbiór, nadawca wybiera płatność, uczestnicy potwierdzają połączenie i transfer.
- Sprawdź saldo, wynik oraz historię na obu urządzeniach. Spróbuj przekazać otrzymane środki dalej.
- Przywróć Internet i sprawdź raportowanie oraz stan emitenta. Liczniki serwera przed synchronizacją nie obejmują nieznanych mu transferów.

Scenariusz jest instrukcją demonstracji, nie deklaracją zaliczenia wszystkich kroków.

## 7. API emitenta

Większość operacji protokołu używa HTTPS i `application/cbor`; błędy mogą być JSON. Szczegóły rekordów i podpisów: [issuer-contract.md](android/issuer-contract.md).

| Metoda i ścieżka | Zastosowanie |
|---|---|
| POST /v1/wallet/challenge | Challenge portfela lub tymczasowego sprawdzenia zgodności |
| POST /v1/device/compatibility | Ocena atestowanych wariantów urządzenia |
| POST /v1/wallet/register | Rejestracja i certyfikat portfela |
| POST /v1/wallet/diagnostic | Podpisana diagnostyka rejestracji |
| POST /v1/trust | Podpisany pakiet zaufania |
| POST /v1/topup/create | Utworzenie zamówienia Sandbox |
| POST /v1/topup/status | Status zasilenia |
| POST /v1/topup/payu/notify | Powiadomienie operatora |
| GET /v1/topup/payu/return | Informacyjny powrót z checkout |
| POST /v1/mint/challenge | Challenge emisji |
| POST /v1/mint | Wydanie podpisanych środków |
| POST /v1/settlement/chunk | Przesłanie fragmentu raportu |
| POST /v1/settlement/result | Podpisany wynik rozliczenia |
| GET /admin | Konsola emitenta |

Konsola obsługuje podsumowanie, portfele, monety, konflikty, raporty, zdarzenia, rejestracje, doładowania, zarządzanie wariantami urządzeń i limitami, odwołania oraz kwarantannę. Zapis administracyjny wymaga autoryzacji; konsola nie pozwala dowolnie edytować podpisanych monet lub salda. Opcjonalny destrukcyjny reset PoC jest domyślnie wyłączony i nie jest krokiem standardowego wdrożenia.

## 8. Interfejs

Projekt wykorzystuje zieloną stylistykę UnplugPay, natywną systemową typografię, skalowalne teksty, wektorowe ikony i dedykowane stany wyszukiwania, potwierdzenia, sukcesu, oczekiwania i błędu. Widoki online są uzależnione od dostępności połączenia. Eksporty Penpot stanowią odniesienie projektowe, a nie dowód zgodności pikselowej z aktualnym APK.

| Portfel | Płatność | Odbieranie |
|---|---|---|
| ![Projekt portfela](ui-design/screens/01-portfel.png) | ![Projekt płatności](ui-design/screens/02-zaplac.png) | ![Projekt odbierania](ui-design/screens/03-odbierz.png) |

[Wszystkie projekty ekranów](ui-design/README.md).

## 9. Struktura repozytorium

```text
android/
  app/src/main/java/pl/cherryjuice/otc/
    attestation/  # atestacja i polityka urządzeń
    crypto/       # Keystore, ECDSA, podpisy
    issuer/       # HTTP, trust, PayU, rozliczenie
    payment/      # silnik transferów i sesje
    proof/        # walidacja grafu
    protocol/     # CBOR, schematy, identyfikatory
    transport/    # Nearby i ograniczone strumienie
    ui/           # natywny portfel
    wallet/       # SQLite, UTXO, journal
    debug/        # diagnostyka sprzętu
  app/src/test/   # testy JVM
  app/src/androidTest/
backend/
  src/admin/      # administracja
  src/issuer/     # emisja, PayU, konfiguracja i baza
  src/protocol/   # CBOR i kryptografia
  src/settlement/ # walidacja raportów i konflikty
  src/health/
  admin-web/
tests/            # wspólne wektory protokołu
ui-design/        # mockupy i SVG
.github/workflows/
mechanism.md
implementation stages.md
GUIDELINES.md
```

## 10. Testowanie i CI/CD

| Obszar | Polecenie lub workflow |
|---|---|
| Android JVM i APK | `gradle :app:testDebugUnitTest :app:assembleDebug` w android/ |
| Android fizyczny | `gradle :app:connectedDebugAndroidTest` |
| Backend | `npm run build && npm test` w backend/ |
| Konflikt MOCK | `npm run demo:conflict` w backend/ |
| Android CI | [android-check.yml](.github/workflows/android-check.yml) |
| Publikacja APK | [android-apk.yml](.github/workflows/android-apk.yml) |
| Backend CI | [backend-check.yml](.github/workflows/backend-check.yml) |
| Docker/GHCR | [backend-docker.yml](.github/workflows/backend-docker.yml) |

Workflow APK buduje i testuje konkretny commit, wyznacza versionCode z historii main, a po udanym podpisaniu trwałym kluczem publikuje prerelease z APK, sumą kontrolną i certyfikatem. Publikacja wymaga konfiguracji sekretów GitHub Actions. Artefakt PR nie jest tym samym co podpisane wydanie dystrybucyjne. Workflow Docker publikuje tag latest i tag commitu po pomyślnym wykonaniu właściwego procesu CI.

Testy automatyczne obejmują m.in. kodowanie, podpisy, atestację, polityki, weryfikację dowodów, ramki transportu, dziennik portfela i rozliczenia. Nie zastępują fizycznych prób jednorazowych kluczy ani testów między urządzeniami.

## 11. Ograniczenia i dalszy rozwój

- Brak pełnego audytu kryptograficznego i formalnego dowodu bezpieczeństwa; pełna kwalifikacja modeli wymaga testów sprzętowych, restartów, rollbacku i wyścigów.
- Programowy limit [405] nie gwarantuje zapobiegania double spending offline; rozliczenie wykrywa tylko dostarczone konflikty.
- Awaria pomiędzy zużyciem klucza i trwałym zapisem podpisu może skutkować utratą środków. Utrata urządzenia lub kluczy również może być nieodwracalna.
- Zaufanie i odwołania mogą być nieaktualne podczas długiej izolacji; atestacja offline zależy od urządzenia i dostępnych certyfikatów.
- Rosnąca historia dowodów i ograniczenia rozmiaru raportów wymagają dalszych prac; brak gwarancji anonimowości.
- Brak równoważnej implementacji iOS, produkcyjnej obsługi pieniędzy, automatycznych zwrotów i pełnej infrastruktury regulacyjnej.
- Brak Gradle wrappera i npm lockfile ogranicza odtwarzalność budowania.
- Pełne testy dwóch fizycznych urządzeń, scenariusze awarii, interoperacyjność i pełny checkout Sandbox pozostają obszarami weryfikacji według trackera. Nie należy deklarować ich zaliczenia bez dowodów.

## 12. Dokumentacja i źródła

- [mechanism.md](mechanism.md) — wymagania, model zagrożeń, formaty, algorytmy i kryteria akceptacji.
- [implementation stages.md](implementation%20stages.md) — faktyczny stan kodu, weryfikacji i blokery.
- [Android README](android/README.md) oraz [kontrakt HTTP](android/issuer-contract.md).
- [Backend README](backend/README.md) — konfiguracja, wdrożenie i operacje administracyjne.
- [GUIDELINES.md](GUIDELINES.md) — zasady rozwoju.
- [Android Keystore](https://developer.android.com/privacy-and-security/keystore), [Android Key Attestation](https://developer.android.com/privacy-and-security/security-key-attestation), [Nearby Connections](https://developers.google.com/nearby/connections/overview).
- [RFC 8949 — CBOR](https://www.rfc-editor.org/rfc/rfc8949), [PayU Sandbox](https://developers.payu.com/europe/pl/docs/testing/sandbox/).

## Autorstwo i licencja

Projekt hackathonowy zespołu Cherry Juice. Autor wskazany w dotychczasowym README: [P4tkry](https://github.com/P4tkry/).

Copyright (c) 2026 Patryk Rusak

Permission is granted to use, copy, modify, and distribute this software
for non-commercial purposes only.

Commercial use is strictly prohibited without permission.
