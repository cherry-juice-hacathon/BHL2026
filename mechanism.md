# UnplugPay — mechanizm płatności P2P offline

**Projekt:** UnplugPay / Cherry Juice
**Wersja:** 0.2 — specyfikacja MVP na hackathon (zastępuje 0.1)
**Status:** niezaudytowany projekt badawczy; wyłącznie pieniądz demonstracyjny (OTC-TEST).

> **Zmiany względem 0.1:** scenariusz płatności podczas awarii infrastruktury, warstwa rozliczenia i wykrywania konfliktów po odzyskaniu sieci, konfigurowalne limity wartości monety i salda portfela, certyfikaty portfeli i podpisane oferty (odpowiedzialność), lista dozwolonych modeli w atestacji, profil TEE obok StrongBox, transport Google Nearby Connections, ścisły profil deterministycznego CBOR, rozsyłanie pakietu zaufania przy okazji płatności, wyniki testu sprzętu, interfejs, technologie i rejestr decyzji projektowych.

## Spis treści

1. [Cel i zakres](#1-cel-i-zakres)
2. [Architektura i granice zaufania](#2-architektura-i-granice-zaufania)
3. [Model zagrożeń](#3-model-zagrożeń)
4. [Prymitywy, kodowanie i identyfikatory](#4-prymitywy-kodowanie-i-identyfikatory)
5. [Dane protokołu](#5-dane-protokołu)
6. [Przygotowanie telefonu i atestacja](#6-przygotowanie-telefonu-i-atestacja)
7. [Rejestracja portfela i emisja](#7-rejestracja-portfela-i-emisja)
8. [Płatność A → B](#8-płatność-a--b)
9. [Walidacja po stronie odbiorcy](#9-walidacja-po-stronie-odbiorcy)
10. [Dlaczego kopia telefonu nie tworzy pieniędzy](#10-dlaczego-kopia-telefonu-nie-tworzy-pieniędzy)
11. [Rozliczenie i wykrywanie konfliktów po odzyskaniu sieci](#11-rozliczenie-i-wykrywanie-konfliktów-po-odzyskaniu-sieci)
12. [Pakiet zaufania i rozsyłanie odwołań offline](#12-pakiet-zaufania-i-rozsyłanie-odwołań-offline)
13. [Limity ryzyka](#13-limity-ryzyka)
14. [Awarie i maszyna stanów](#14-awarie-i-maszyna-stanów)
15. [Komunikaty transportowe](#15-komunikaty-transportowe)
16. [Lokalna baza](#16-lokalna-baza)
17. [Macierz bezpieczeństwa](#17-macierz-bezpieczeństwa)
18. [Interfejs użytkownika i oszczędzanie energii](#18-interfejs-użytkownika-i-oszczędzanie-energii)
19. [Wykorzystane technologie](#19-wykorzystane-technologie)
20. [Rejestr decyzji projektowych](#20-rejestr-decyzji-projektowych)
21. [Plan implementacji i scenariusz demo](#21-plan-implementacji-i-scenariusz-demo)
22. [Kryteria akceptacji](#22-kryteria-akceptacji)
23. [Otwarte problemy, iOS i aspekty prawne](#23-otwarte-problemy-ios-i-aspekty-prawne)
24. [Powiązane rozwiązania](#24-powiązane-rozwiązania)
25. [Źródła techniczne](#25-źródła-techniczne)

---

## 1. Cel i zakres

UnplugPay (OTC) umożliwia przekazywanie cyfrowej wartości pomiędzy smartfonami **bez Internetu**, bez dodatkowego sprzętu, globalnego blockchaina i centralnej autoryzacji każdej płatności. Odbiorca może wydać otrzymane środki dalej offline. Kopiowanie aplikacji, bazy lub systemu nie powinno pozwolić na podwójne wydanie.

**Kluczowa idea:** każde niewydane wyjście transakcji (UTXO) jest związane z nieeksportowalnym, sprzętowym kluczem ECDSA o budżecie **jednego podpisu**. Dane monet są kopiowalne, ale możliwość ich wydania nie — przy spełnieniu założeń sprzętowych.

**Płatność nie zależy od serwera:** przyjęcie i dalsze wydanie poprawnie zweryfikowanej monety offline **nie wymaga** synchronizacji, autoryzacji ani potwierdzenia serwera. Odbiorca decyduje wyłącznie na podstawie lokalnej weryfikacji historii, podpisów i atestacji (§9) oraz posiadanego pakietu zaufania.

**Pierwsza linia obrony — zapobieganie offline:** sprzętowy limit jednego podpisu na każdą monetę, jeśli dostępny. Programowy fallback nie daje tej gwarancji.

**Druga linia obrony — wykrywanie po odzyskaniu łączności:** offline nie da się wykluczyć podwójnego wydania w każdych warunkach. Dlatego każdy portfel, który odzyska sieć, przesyła historię do emitenta. Emitent wykrywa konflikt dopiero wtedy, gdy otrzyma **obie** sprzeczne historie tej samej monety — mogą dotrzeć z różnych portfeli i w różnym czasie, a jeśli posiadacz jednej gałęzi nigdy się nie rozliczy, konflikt pozostanie niewykryty. Dwa różne ważne wydania tej samej monety są kryptograficznym dowodem konfliktu (dla sprzętowego limitu oznaczają naruszenie założenia sprzętowego): emitent rejestruje dowód, oznacza gałęzie jako sporne, blokuje portfel posiadacza spornej monety i rozsyła odwołania; wycofanie zaufania do modelu, profilu lub certyfikatu wymaga decyzji emitenta. **Późniejsze wykrycie nie cofa strat poniesionych już offline** — ogranicza jedynie dalsze szkody.

**Trzecia linia obrony — limity** wartości pojedynczej monety i salda portfela, konfigurowane przez emitenta: ograniczają wartość pojedynczej monety i to, ile przyjmie jeden portfel, ale nie są globalnym limitem strat. Środki nie wygasają i nie mają limitu przeskoków — świadomie przedkładamy ciągłość działania w długotrwałym kryzysie nad ograniczenie czasu trwania ewentualnej szkody (§13). Dalsze wydawanie offline ogranicza jednak rozmiar dowodu monety — nie deklarujemy bezterminowej wydawalności offline.

**MVP:**
- Android API 31+ (testowane na API 36), profil sprzętowy StrongBox lub TEE z atestowanym limitem jednego użycia (sprzętowy preferowany, programowy jako fallback demonstracyjny),
- transport: Google Nearby Connections (Bluetooth / Wi-Fi Direct, bez Internetu; wymaga Google Play services) za wymiennym interfejsem transportu, NFC opcjonalnie do rozpoczęcia sesji,
- płatności z wieloma wejściami (do `max_inputs`) i najwyżej dwoma wyjściami: odbiorca i opcjonalna reszta, waluta OTC-TEST,
- systemowa autoryzacja użytkownika (biometria lub PIN) przed każdym podpisem kluczem monety,
- serwer emitenta i rozliczeń oraz panel emitenta.

**Poza zakresem:** prawdziwe PLN, rozliczenia bankowe, anonimowość, iOS z równoważną gwarancją, odzyskiwanie utraconych środków, rekompensaty i rozstrzyganie roszczeń, bezterminowa praca bez odświeżania zaufania.

### 1.1 Scenariusz: płatności podczas awarii infrastruktury

Podczas rozległej awarii zasilania lub sieci nie działają terminale płatnicze, bankomaty, bankowość mobilna ani Internet. Gotówki jest mało, a zwykłe płatności — za zakupy, usługi czy między znajomymi — przestają być możliwe.

OTC pozwala wtedy płacić telefonem: środki otrzymane od emitenta przed awarią można przekazać innej osobie w bezpośrednim kontakcie, a odbiorca może je od razu wydać dalej. Po powrocie łączności portfele rozliczają się z emitentem, który wykrywa ewentualne podwójne wydania.

```mermaid
sequenceDiagram
    autonumber
    participant E as Emitent
    participant A as Portfel A
    participant B as Portfel B
    participant C as Portfel C
    Note over E,A: Łączność dostępna
    E->>A: Rejestracja portfela i emisja 100,00
    Note over A,C: Awaria infrastruktury, brak Internetu
    A->>B: Płatność 30,00 (Nearby, offline)
    B->>C: Płatność 30,00 otrzymanymi środkami (offline)
    Note over A,C: Pakiet zaufania i odwołania wędrują przy okazji płatności
    Note over E,C: Łączność wraca
    B->>E: Rozliczenie historii
    C->>E: Rozliczenie i wykup 30,00
    E->>E: Wykrywanie konfliktów, aktualizacja panelu
```

---

## 2. Architektura i granice zaufania

```mermaid
flowchart TB
    subgraph G["Emitent — online"]
        E["Serwer emitenta i rozliczeń"]
        P["Panel emitenta"]
        E --- P
    end
    T["Pakiet zaufania: klucze emitenta, korzenie atestacji, polityka, lista modeli, odwołania"]
    E -->|"Rejestracja, emisja, pakiet zaufania"| WA
    E --> T
    T --> WA
    T --> WB
    subgraph A["Telefon A"]
        WA["Wallet engine"]
        DA["SQLite: UTXO, DAG, outbox"]
        HA["KeyMint: StrongBox lub TEE"]
        WA <--> DA
        WA -->|"Jednorazowy podpis"| HA
    end
    subgraph B["Telefon B"]
        WB["Wallet engine"]
        DB["SQLite: UTXO, DAG, inbox"]
        HB["KeyMint: StrongBox lub TEE"]
        WB <--> DB
        WB -->|"Generowanie klucza"| HB
    end
    WA <-->|"Nearby Connections, offline"| WB
    WA -.->|"Po odzyskaniu sieci: rozliczenie"| E
    WB -.->|"Po odzyskaniu sieci: rozliczenie, wykup"| E
```

| Komponent | Odpowiedzialność |
|---|---|
| Wallet UI | Kwota, odbiorca, stan; nie jest źródłem prawdy |
| Wallet engine | Wybór monet, przygotowanie transferu, stany |
| Proof verifier | Walidacja emisji, DAG, podpisów, ofert, powiązań z portfelami, atestacji i limitów |
| Keystore adapter | Generowanie i użycie kluczy, bez eksportu klucza prywatnego |
| Trust store | Pakiet zaufania: klucze emitenta, korzenie atestacji, polityka, odwołania |
| Storage | Dowody, UTXO, dziennik, outbox, inbox, kolejka rozliczeń |
| Transport | Wymienny moduł za interfejsem niezależnym od protokołu monet i weryfikatora (§15); w MVP Nearby Connections: sesja, obowiązkowe porównanie tokenu, przesył paczek |
| Settlement client | Wysyłka historii, wykup i odświeżanie monet, pobranie pakietu zaufania |
| Serwer emitenta (`backend/`, NestJS) | Rejestracja portfeli, emisja, rejestr wydanych monet, wykrywanie konfliktów, odwołania |
| Panel emitenta | Emisja, obieg, wykup, konflikty, wersja pakietu zaufania, historia obiegu monet |

Emitent **nie uczestniczy w zwykłych płatnościach**, a jego dostępność nie jest warunkiem przyjęcia ani dalszego wydania monety. Jest potrzebny do kontroli podaży, rozliczenia i reakcji na naruszenia. Jego uprawnienia można docelowo rozproszyć (np. podpis progowy), lecz nie jest to część MVP.

---

## 3. Model zagrożeń

Atakujący może modyfikować aplikację i zwykły system operacyjny, kopiować bazę i keybloby, przywracać snapshoty, klonować aplikację, manipulować transmisją radiową, generować fałszywe klucze i równolegle wywoływać podpisy.

**Warunki gwarancji (pierwsza linia — zapobieganie offline):**

- Uczciwy odbiorca poprawnie weryfikuje pełną historię.
- Emitent i jego klucze nie są skompromitowane.
- Zaufane korzenie wystawiają poprawne atestacje.
- Sprzęt egzekwuje atomowy, nieodwracalny limit jednego podpisu również przy wyścigach, restarcie i odtworzeniu keybloba.
- Kryptografia zachowuje odporność na fałszowanie i kolizje.

Warunek sprzętowy jest **hipotezą potwierdzaną na konkretnych modelach**, nie gwarancją dla każdego Androida (wyniki: §6.2). Zwykła baza danych nie jest mechanizmem antyrollback.

**Druga linia — wykrywanie i reakcja (§11, §12):** jeśli założenie sprzętowe zawiedzie, podwójne wydanie zostanie wykryte dopiero wtedy, gdy emitent otrzyma obie sprzeczne gałęzie. Konflikt jest dowodem kryptograficznym, wskazuje model i portfel, a odwołanie rozchodzi się także offline, przy okazji kolejnych płatności. Automatycznie: kwarantanna i blokada portfela; odwołanie modelu lub certyfikatu tylko decyzją emitenta (§11). Wykrycie nie cofa strat poniesionych offline przed rozejściem się odwołania.

**Trzecia linia — limity (§13):** ograniczają wartość pojedynczego wyjścia i saldo portfela. Nie ograniczają łącznej straty, czasu jej trwania ani zasięgu: brak wygasania i limitu przeskoków to świadomie zaakceptowane ryzyko.

**Nie zapewniamy** odporności na: kompromitację StrongBox/TEE lub korzeni atestacji przed wykryciem, utratę telefonu, kradzież środków przez złośliwy interfejs, odmowę usługi, utratę podpisu podczas awarii, aktualność odwołań bez kontaktu z siecią lub z innym portfelem. Całkowicie kopiowalne oprogramowanie bez sprzętu lub niezależnego stanu nie może zapobiegać podwójnemu wydaniu przy dwóch izolowanych telefonach.

**Ochrona podaży a ochrona przed nieautoryzowanym wydaniem.** Limit jednego podpisu chroni podaż: nikt, także właściciel, nie wyda monety dwa razy. Systemowa autoryzacja użytkownika przy podpisie (§8.3) chroni właściciela przed wydaniem jego monet przez osobę z dostępem do odblokowanego telefonu. Nie dowodzi jednak, że kwota i odbiorca pokazane na ekranie odpowiadają podpisywanym danym — zmodyfikowany interfejs nadal może wprowadzić użytkownika w błąd.

---

## 4. Prymitywy, kodowanie i identyfikatory

| Element | Profil v1 (MVP) | Docelowo |
|---|---|---|
| Podpis | ECDSA P-256 + SHA-256 | bez zmian |
| Klucz publiczny | DER SubjectPublicKeyInfo | bez zmian |
| Kodowanie | **Deterministyczny CBOR (RFC 8949), ścisły profil z §4.1** | bez zmian |
| Hash | SHA-256 | bez zmian |
| Nonce | 32 bajty CSPRNG | bez zmian |
| Kwoty | Dodatnie liczby całkowite w jednostkach minimalnych (1/100 OTC) | bez zmian |
| Transport | Google Nearby Connections (szyfrowany kanał + porównanie tokenu) | Noise z potwierdzeniem OOB |
| Waluta | OTC-TEST | — |

### 4.1 Deterministyczny CBOR — profil OTC

Wszystkie struktury podpisywane, hashowane i przesyłane są kodowane w deterministycznym CBOR (RFC 8949, „Core Deterministic Encoding”) według jednego ścisłego profilu. Nie projektujemy własnego formatu.

**Koder:**

- struktura z §5 to mapa CBOR z kluczami całkowitymi `0, 1, 2, …` nadawanymi polom w kolejności podanej w §5,
- klucze map posortowane rosnąco według bajtowej postaci ich kodowania (dla małych liczb całkowitych to kolejność numeryczna),
- liczby całkowite i długości w najkrótszej możliwej reprezentacji,
- dozwolone typy: liczby całkowite bez znaku, `bytes`, tekst UTF-8, tablice i mapy; **bez** liczb zmiennoprzecinkowych, tagów i wartości o nieokreślonej długości,
- każda wartość podpisywana lub hashowana to tablica CBOR zaczynająca się od separatora domeny (tekst), np. `["OTC/TX/v1", tx_body]` (§4.2).

**Dekoder odrzuca:** niekanoniczną postać (dłuższe niż konieczne kodowanie liczb lub długości, nieposortowane klucze), duplikaty kluczy, nieznane klucze i wersje, liczby zmiennoprzecinkowe, tagi, nieokreślone długości, niepoprawny UTF-8, nadmiarowe bajty po strukturze, przekroczenie limitów (§13), przepełnienia, wartości zerowe tam, gdzie wymagane są dodatnie, oraz tablice `inputs` nieposortowane lub z duplikatami. Ponieważ biblioteki różnią się ścisłością, weryfikator dodatkowo **koduje zdekodowaną strukturę ponownie i wymaga bajtów identycznych z wejściem**.

**Biblioteki:** kandydaci to `cborg` (TypeScript, serwer) i `com.upokecenter:cbor` (Kotlin, aplikacja). Wybór jest ważny dopiero wtedy, gdy obie implementacje przejdą wspólne wektory testowe.

**Wektory testowe:** wspólne dla Kotlina i TypeScriptu — dla każdej struktury oczekiwane bajty CBOR i identyfikatory z §4.2, gotowe podpisy referencyjne testowym kluczem oraz wektory negatywne (każda reguła odrzucenia powyżej, także niepoprawne podpisy). ECDSA nie jest deterministyczny: Android Keystore może losować nonce, a postać low-S tego nie zmienia. Wymagamy więc identycznych bajtów CBOR i identyfikatorów oraz wzajemnej weryfikacji podpisów — podpis z Kotlina weryfikuje TypeScript i odwrotnie — a nie identycznych bajtów podpisów wygenerowanych niezależnie.

### 4.2 Identyfikatory

`C(x)` oznacza deterministyczny CBOR według profilu z §4.1, `H` — SHA-256. Podpisy nie są częścią identyfikatorów transakcji.

```text
mint_id     = H(C(["OTC/MINT/v1", mint_body]))
tx_id       = H(C(["OTC/TX/v1", tx_body]))
coin_id     = H(C(["OTC/OUT/v1", origin_id, output_index]))
key_id      = H(canonical_spki)
proof_id    = H(C(["OTC/ATTEST/v1", key_proof]))
offer_id    = H(C(["OTC/OFFER/v1", offer_body]))
wallet_id   = H(C(["OTC/WALLET/v1", wallet_spki]))
trust_id    = H(C(["OTC/TRUST/v1", trust_body]))
mint_msg    = C(["OTC/MINT-SIGN/v1", mint_id])
spend_msg   = C(["OTC/SPEND/v1", tx_id, input_coin_id])
offer_msg   = C(["OTC/OFFER-SIGN/v1", offer_id])
redeem_id   = H(C(["OTC/REDEEM-ID/v1", redeem_body]))
refresh_id  = H(C(["OTC/REFRESH-ID/v1", refresh_body]))
redeem_msg  = C(["OTC/REDEEM/v1", redeem_id, coin_id])
refresh_msg = C(["OTC/REFRESH/v1", refresh_id, coin_id])
ack_msg     = C(["OTC/ACK/v1", session_id, tx_id, coin_id])     // podpis kluczem portfela; bieżąca sesja, także przy wznowieniu
session_auth_msg = C(["OTC/SESSION-AUTH/v1", network_id, session_id, wallet_id_A, wallet_id_B, role])
ready_msg   = C(["OTC/READY/v1", ready_body])                 // podpis portfela B, potwierdzenie przygotowania
resume_msg  = C(["OTC/RESUME/v1", network_id, session_id, original_session_id, tx_id, coin_id, wallet_id_A, wallet_id_B])
settlement_msg = C(["OTC/SETTLEMENT/v1", H(C(report_body))]) // podpis portfela nad pełnym raportem
reg_msg     = C(["OTC/REGISTER-ATTESTED/v1", reg_body]) // podpis portfela nad pełnym żądaniem i atestacją
trust_msg   = C(["OTC/TRUST-SIGN/v1", trust_id])                  // podpis emitenta pakietu zaufania
bind_msg    = C(["OTC/BIND/v1", key_binding_body])               // powiązanie klucza monety z portfelem
policy_hash = H(C(["OTC/POLICY/v1", policy]))
policy_msg  = C(["OTC/POLICY-SIGN/v1", policy_hash])              // podpis emitenta polityki
cert_hash   = H(cert_der)                                          // certyfikat atestacji
```

Android `SHA256withECDSA` otrzymuje bezpośrednio odpowiednią wiadomość. Każdy podpis wydania obejmuje pełną transakcję i konkretne wejście. Weryfikator sprawdza krzywą, zakres `r, s` oraz poprawność DER. Keystore nie gwarantuje postaci low-S; ponieważ podpisy nie wpływają na identyfikatory, normalizacja `s → n − s` jest stosowana przy zapisie wyłącznie dla jednoznaczności reprezentacji, a weryfikator przyjmuje postać low-S.

---

## 5. Dane protokołu

Schemat logiczny. Pola każdej struktury mają klucze CBOR `0, 1, 2, …` w podanej kolejności (§4.1):

```text
KeyProof {
  spki: bytes
  chain: array<bytes32>            // cert_hash od liścia do korzenia (DER w ProofBundle.certs); korzeń nie jest ufany z paczki
  challenge: bytes32
}
Output {
  amount: uint
  owner_spki: bytes
  attestation_hash: bytes32        // proof_id dowodu dla owner_spki
  owner_wallet_id: bytes32         // portfel właściciela, potwierdzony przez KeyBinding (§8.1)
}
MintBody {
  version: 1
  network_id: bytes32
  currency: "OTC-TEST"
  issuer_id: bytes32
  serial: bytes32
  kind: uint                       // 1 = ISSUE (emisja), 2 = REFRESH (odświeżenie, §11)
  refreshed_coin_id: bytes32       // REFRESH: odświeżana moneta; ISSUE: same zera
  policy_hash: bytes32             // podpisana polityka obowiązująca przy emisji (§13)
  outputs: array<Output>
}
Mint { body: MintBody, signature: bytes }

WalletCert {                       // wydaje emitent przy rejestracji; ważny do odwołania
  version: 1
  network_id: bytes32
  wallet_spki: bytes               // zwykły klucz Keystore portfela (nie klucz monety)
  role: uint                       // 1 osoba prywatna, 2 punkt przyjmujący płatności
  display_name: string             // pseudonim, np. "Kasa 3"; bez danych osobowych
  issuer_signature: bytes          // poza kodowaniem body
}
OfferBody {
  version: 1
  network_id: bytes32
  session_id: bytes32
  amount: uint
  offer_nonce: bytes32
  owner_spki: bytes                // świeży klucz monety odbiorcy
  owner_proof_id: bytes32
  receiver_wallet_id: bytes32
}
Offer { body: OfferBody, wallet_cert: WalletCert, signature: bytes }   // podpis kluczem portfela

KeyBindingBody {
  version: 1
  network_id: bytes32
  owner_spki: bytes
  proof_id: bytes32
  wallet_id: bytes32
  context: bytes32                 // challenge z KeyProof: sesja, rola i slot albo challenge emisji
}
KeyBinding { body: KeyBindingBody, signature: bytes }   // podpis kluczem portfela wallet_id

TxBody {
  version: 1
  network_id: bytes32
  currency: "OTC-TEST"
  offer_id: bytes32
  nonce: bytes32
  policy_hash: bytes32             // najnowsza polityka znana obu stronom po TRUST_SYNC
  inputs: array<bytes32>           // unikalne, posortowane rosnąco, do max_inputs, jeden portfel
  outputs: array<Output>           // indeks definiuje coin_id; [0] = odbiorca, [1] = reszta
}
Transaction {
  body: TxBody
  witnesses: array<{coin_id: bytes32, signature: bytes}>
}
Coin {
  coin_id: bytes32
  origin_id: bytes32
  output_index: uint
  output: Output
}
ProofBundle {
  mints: map<mint_id, Mint>
  transactions: map<tx_id, Transaction>
  offers: map<offer_id, Offer>
  attestations: map<proof_id, KeyProof>
  certs: map<cert_hash, bytes>     // certyfikaty atestacji bez powtórzeń
  bindings: map<proof_id, KeyBinding>
  wallet_certs: map<wallet_id, WalletCert>
  policies: map<policy_hash, SignedPolicy>
}

TrustBody {
  version: uint                    // rośnie monotonicznie
  network_id: bytes32
  issued_at: uint
  issuer_keys: array<bytes>
  attestation_roots: array<bytes>  // korzenie atestacji Google (przypięte)
  policy: SignedPolicy            // bieżąca polityka
  allowed_models: array<{brand: string, model: string, profiles: array<uint>, new_keys: uint, usage_mode: uint, qualified: uint}>
                                   // dokładnie jeden profil; usage_mode: 1 = hardwareEnforced, 2 = softwareEnforced
                                   // qualified: 1 = dopuszczenie administracyjne; nie dowód odporności na rollback
                                   // new_keys: 1 = także nowe klucze, 0 = wycofany, tylko historia
  revoked_cert_serials: array<bytes>     // certyfikaty pośrednie; pełne odwołanie, decyzja emitenta
  revoked_models: array<{brand: string, model: string, profile: uint, usage_mode: uint}>  // odwołanie dokładnego wariantu; usage_mode obowiązkowy
  revoked_wallets: array<bytes32>
  quarantined_coins: array<bytes32>
}
TrustPackage { body: TrustBody, signature: bytes }

Policy {
  version: uint
  max_output_value: uint          // według polityki węzła (§13)
  max_inputs: uint                // według polityki węzła (§13)
  hold_max: uint
  max_bundle_bytes: uint
  max_nodes: uint
  max_certs_per_proof: uint
  trust_max_age: uint             // po przekroczeniu: ostrzeżenie, bez blokady płatności
  max_trust_bytes: uint           // maksymalny rozmiar pakietu zaufania
  clock_skew: uint                // tolerancja zegara przy ważności certyfikatów nowych kluczy (§6.4)
}
SignedPolicy { policy: Policy, signature: bytes }   // podpis emitenta policy_msg

RedeemBody {
  version: 1
  network_id: bytes32
  coin_id: bytes32
  wallet_id: bytes32
  nonce: bytes32
}
RefreshBody {
  version: 1
  network_id: bytes32
  coin_id: bytes32
  new_owner_spki: bytes
  new_owner_proof: KeyProof
  new_owner_binding: KeyBinding    // nowy klucz powiązany z portfelem
  nonce: bytes32
}
SessionContext {
  nonce_A: bytes32
  nonce_B: bytes32
  auth_token: string
  endpoint_id_A: string
  endpoint_id_B: string
}
ReadyBody {
  version: 1
  network_id: bytes32
  original_session: SessionContext
  tx_id: bytes32
  coin_id: bytes32
  offer_id: bytes32
  payer_wallet_id: bytes32
  receiver_wallet_id: bytes32
}
ReadyReceipt { body: ReadyBody, signature: bytes }  // podpis portfela B nad ready_msg
ResumeBody {
  version: 1
  network_id: bytes32
  session_id: bytes32
  original_session_id: bytes32
  tx_id: bytes32
  coin_id: bytes32
  payer_wallet_id: bytes32
  receiver_wallet_id: bytes32
}
Resume { body: ResumeBody, signature: bytes }        // podpis portfela A nad resume_msg
SettlementBody {                    // przesyłany w częściach, z limitami serwera (§11)
  version: 1
  network_id: bytes32
  wallet_cert: WalletCert
  bundle: ProofBundle
  redeems: array<{body: RedeemBody, signature: bytes}>     // podpis kluczem monety
  refreshes: array<{body: RefreshBody, signature: bytes}>  // podpis kluczem monety
  known_trust_version: uint
}
SettlementReport { body: SettlementBody, signature: bytes } // podpis portfela nad settlement_msg
```

Własność i kwota wynikają z podpisanego dokumentu pochodzenia. Każde wejście wskazuje istniejące wyjście, a nie lokalne saldo. Każde wyjście ma świeży klucz. Odrzucamy ponowne użycie klucza w dostępnym grafie; globalnej świeżości nie można dowieść offline. Jeśli oszust przypisze ten sam klucz do różnych monet, podpis powiązany z konkretnym wejściem nie pozwoli wydać obu tym samym podpisem; może jednak zablokować własne środki. Identyczny `coin_id` wolno zaliczyć tylko raz.

**Rozmiar historii:** każde przekazanie dokłada do dowodu monety kolejną transakcję, ofertę, powiązania i atestacje nowych kluczy, a transakcja wielowejściowa łączy historie wszystkich wejść. Węzły, atestacje i certyfikaty są w paczce przechowywane bez powtórzeń po identyfikatorach. Historia nie jest przycinana offline, więc moneta, której dowód przekroczy `max_nodes` lub `max_bundle_bytes`, nie może być dalej przekazana offline do czasu odświeżenia online (§11, §13).

---

## 6. Przygotowanie telefonu i atestacja

### 6.1 Profile sprzętowe

| Profil | Warunek | Status |
|---|---|---|
| `STRONGBOX` | `attestationSecurityLevel = StrongBox`, `usageCountLimit [405] = 1` w hardwareEnforced | preferowany; dopuszczony po kwalifikacji modelu |
| `TEE` | `attestationSecurityLevel = TrustedEnvironment`, `usageCountLimit [405] = 1` w hardwareEnforced | dopuszczony po kwalifikacji modelu |
| `STRONGBOX` / `TEE` (fallback) | `[405] = 1` wyłącznie w softwareEnforced, pozostałe wymagania sprzętowe bez zmian | dopuszczony eksperymentalnie; brak gwarancji antyrollback |
| `SOFTWARE` | programowy klucz lub brak poprawnego `[405]` | **odrzucony** poza MOCK |
| `MOCK` | oddzielny `network_id` sieci testowej | wyłącznie do demonstracji wykrywania konfliktów (§21) |

Flagi systemowe `android.hardware.keystore.single_use_key` / `limited_use_key` są **wskazówką lokalną, nie dowodem**. Test (§6.2) pokazał, że urządzenia mogą nie deklarować flag, a mimo to atestować limit jako egzekwowany sprzętowo. O przyjęciu klucza decyduje wyłącznie atestacja oraz lista dozwolonych modeli w pakiecie zaufania.

**Kwalifikacja modelu i profilu.** Pełna kwalifikacja modelu dla danego profilu (StrongBox lub TEE) wymaga poniższych testów. Wpis eksperymentalny do demonstracyjnej listy dozwolonych jest możliwy przed pełną kwalifikacją zgodnie z polityką emitenta:

1. wiarygodną atestację `usageCountLimit [405] = 1` w hardwareEnforced,
2. odrzucenie drugiego podpisu po restarcie urządzenia,
3. odrzucenie drugiego podpisu po odtworzeniu stanu aplikacji i keybloba,
4. brak dwóch ważnych podpisów przy równoległych operacjach podpisu,
5. współdziałanie autoryzacji użytkownika przy każdym użyciu (§6.3) z `[405] = 1`, także dla kolejnych kluczy transakcji wielowejściowej, oraz to, czy anulowanie autoryzacji zużywa budżet klucza.

Jeśli model nie obsługuje wymaganej kombinacji w danym profilu, ten profil nie jest kwalifikowany. Aplikacja nie przechodzi wtedy po cichu na słabszy profil ani na podpis bez autoryzacji.

Sama atestacja i odrzucenie drugiego, sekwencyjnego podpisu **nie dowodzą** pełnej odporności na rollback. Do zakończenia kwalifikacji wyniki testów i wpisy na liście dozwolonych są oznaczone jako **eksperymentalne**, a specyfikacja nie deklaruje udowodnionej odporności. W demonstracyjnej sieci OTC-TEST dopuszczamy atestowany limit programowy dla sprzętowego klucza, z oznaczeniem eksperymentalnym. Nie uznajemy go za kwalifikację sprzętowej odporności na rollback.

### 6.2 Wyniki testu sprzętu (hardware spike)

> **Status: eksperymentalny.** Kwalifikacja z §6.1 nie jest zakończona dla żadnego modelu ani profilu.

Metoda: `adb shell getprop` / `pm list features` / `service list` oraz aplikacja testowa generująca klucz z `setMaxUsageCount(1)` i atestacją, parsująca rozszerzenie `1.3.6.1.4.1.11129.2.1.17` i sprawdzająca położenie tagu `[405]` oraz odrzucenie drugiego podpisu.

| Parametr | Telefon 1 | Telefon 2 |
|---|---|---|
| Producent / model | Samsung, model [UZUPEŁNIJ] | model 24129PN74G |
| Android / API | [UZUPEŁNIJ] | 16 / 36 |
| Poprawki bezpieczeństwa | [UZUPEŁNIJ] | 2026-08-01 |
| Verified boot / bootloader | [UZUPEŁNIJ] | `green` / zablokowany |
| KeyMint (TEE) | `hardware_keystore=200` | `hardware_keystore=300` |
| StrongBox | `strongbox_keystore=4` | `strongbox_keystore=300` |
| Flagi `single_use_key` / `limited_use_key` | brak | brak |
| RKP (`IRemotelyProvisionedComponent`) | obecny | [UZUPEŁNIJ] |
| `[405]` w hardwareEnforced | ✅ potwierdzone przez zespół | ✅ potwierdzone przez zespół |
| Drugi, sekwencyjny podpis odrzucony | ✅ | ✅ |
| Kwalifikacja: restart, odtworzenie stanu i keybloba, równoległe podpisy | do wykonania | do wykonania |
| Autoryzacja użytkownika razem z `[405] = 1` | do wykonania | do wykonania |

**Do wykonania w ramach kwalifikacji (§6.1), osobno dla StrongBox i TEE:** restart urządzenia po zużyciu klucza, odtworzenie keybloba i pełnego stanu na urządzeniu z uprawnieniami testowymi, wyścigi równoległych podpisów, autoryzacja użytkownika przy każdym użyciu (także anulowana). **Pomiary:** generowanie atestacji w trybie samolotowym (seria ≥ 50 kluczy, RKP), pojemność bezpiecznej pamięci na niewykorzystane klucze, czasy generowania i podpisu w StrongBox i TEE.

### 6.3 Generowanie klucza monety

```kotlin
fun generateCoinKey(alias: String, challenge: ByteArray, strongBox: Boolean): Array<Certificate> {
    val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
        .setDigests(KeyProperties.DIGEST_SHA256)
        .setIsStrongBoxBacked(strongBox)
        .setMaxUsageCount(1)
        .setUserAuthenticationRequired(true)            // podpis wymaga autoryzacji użytkownika
        .setUserAuthenticationParameters(0,             // 0 = autoryzacja przy każdym użyciu
            KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
        .setInvalidatedByBiometricEnrollment(false)     // nowy odcisk palca nie unieważnia monet
        .setAttestationChallenge(challenge)
        .setDevicePropertiesAttestationIncluded(true)   // marka i model w atestacji (lista dozwolonych)
        .build()
    KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
        .apply { initialize(spec) }
        .generateKeyPair()
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    return store.getCertificateChain(alias)
}
```

Kolejność wyboru przy aktywacji: StrongBox hardware → TEE hardware → StrongBox software → TEE software (położenie tagu 405, nie poziom klucza). Każdy profil musi niezależnie przejść pełną walidację i politykę emitenta. Reguła dopuszczenia jest identyfikowana przez cztery wartości: marka (710), model (717), profil (TEE/StrongBox) i położenie [405] (hardwareEnforced/softwareEnforced). Jedno dopuszczenie nie obejmuje pozostałych kombinacji. Panel administratora przyjmuje dokładnie ten wariant i jeden checkbox dopuszczenia; odznaczenie lub archiwizacja blokuje nowe klucze, zachowując historię. Odwołanie wariantu obejmuje także jego historię. Panel pozwala również trwale usunąć omyłkowo dodany wariant, jeśli nie pochodzi z konfiguracji serwera, nie został odwołany i nie ma w rejestrze emitenta żadnego powiązania z zaakceptowaną rejestracją portfela ani z monetą (również wydaną). Powiązania rejestracji są trwałe, niezależne od wygasających wyzwań. Usunięcie i ponowna publikacja pakietu zaufania są atomowe; dziennik administracyjny zachowuje informację o operacji. Niezsynchronizowana aktywność offline nie jest widoczna u emitenta, dlatego przy niepewności należy wybrać archiwizację. Nie ma dziedziczenia grupowych dopuszczeń ani domyślnego trybu 405. Poprzedni format reguł i odwołań jest odrzucany. Wymagana jest aktualizacja obu stron oraz nowa baza testowa albo jawna, zweryfikowana migracja poza aplikacją. System nie czyści danych automatycznie. Aktywowany portfel zachowuje profil; każdy nowy klucz jest ponownie weryfikowany. Klucz monety służy **wyłącznie** do podpisu wydania, wykupu lub odświeżenia — nigdy do handshake, ACK, testu posiadania ani logowania.

**Klucz portfela** (`wallet_spki`) to zwykły klucz Keystore bez limitu użyć, generowany raz przy rejestracji. Uwierzytelnia oferty, powiązania kluczy monet z portfelem (`KeyBinding`), ACK, wznowienia i raporty rozliczeniowe.

**Autoryzacja użytkownika (§8.3).** Klucze monet są generowane z wymogiem autoryzacji przy każdym użyciu. Podpis przebiega tak: `Signature.initSign(klucz)` → `BiometricPrompt` z `CryptoObject(signature)`, z kwotą i odbiorcą w opisie okna → po autoryzacji `update(spend_msg)` i `sign()`. Autoryzacja chroni przed nieautoryzowanym wydaniem, nie przed podwójnym wydaniem; odbiorca nie traktuje jej jako warunku akceptacji monety.

**Ryzyko trwałej utraty kluczy:** Android nieodwracalnie unieważnia klucze wymagające autoryzacji po wyłączeniu bezpiecznej blokady ekranu lub jej wymuszonym resecie, a klucze uwierzytelniane wyłącznie biometrią — także po dodaniu nowej biometrii, jeśli nie ustawiono `setInvalidatedByBiometricEnrollment(false)`. Unieważniony klucz monety oznacza trwałą utratę jej wartości. Dlatego rejestracja wymaga bezpiecznej blokady ekranu, aplikacja ostrzega przed jej wyłączeniem, a `KeyPermanentlyInvalidatedException` oznacza monetę jako `LOST` (§14). Zachowanie trzeba potwierdzić testami na kwalifikowanych modelach.

### 6.4 Atestacja

```mermaid
flowchart TD
    A["SPKI i łańcuch X.509"] --> B{"Ścieżka do przypiętego korzenia?"}
    B -->|Nie| X["Odrzuć"]
    B -->|Tak| R{"Certyfikat albo model i profil odwołany?"}
    R -->|Tak| X
    R -->|Nie| C{"Atestacja wiąże SPKI?"}
    C -->|Nie| X
    C -->|Tak| D{"Profil StrongBox lub TEE i usageCountLimit = 1 w jednej liście autoryzacji?"}
    D -->|Nie| X
    D -->|Tak| E{"GENERATED, SIGN, P-256, SHA-256, challenge?"}
    E -->|Nie| X
    E -->|Tak| M{"Model, profil i tryb 405 na liście dozwolonych? Dla nowego klucza także new_keys = 1"}
    M -->|Nie| X
    M -->|Tak| F{"Verified boot green, bootloader zablokowany, poziom poprawek?"}
    F -->|Nie| X
    F -->|Tak| G["Akceptuj właściwości klucza"]
```

Weryfikator MUSI:

- Zweryfikować ścieżkę X.509 do lokalnego, przypiętego korzenia z pakietu zaufania; nie ufać korzeniowi z paczki.
- Poprawnie zinterpretować rozszerzenie Android Key Attestation (OID `1.3.6.1.4.1.11129.2.1.17`), stosując regułę pierwszego zaufanego wystąpienia rozszerzenia licząc od korzenia; nie ufać dodatkowym certyfikatom dopisanym przez nadawcę.
- Wymagać profilu z §6.1, `usageCountLimit [405] = 1` w hardwareEnforced (preferowane) albo softwareEnforced (fallback), nigdy w obu listach; `origin = GENERATED`, `purpose = SIGN`, krzywej P-256 i skrótu SHA-256.
- Odczytać `attestationIdBrand` i `attestationIdModel` z hardwareEnforced i porównać z listą dozwolonych modeli.
- Sprawdzić challenge oferty lub emisji; w historii — kryptograficzne powiązanie dowodu z kluczem i podpisanym wyjściem.
- Sprawdzić `rootOfTrust` (verified boot `Verified`, `deviceLocked = true`) i minimalny poziom poprawek z polityki.
- Rozróżniać **kwalifikację nowego klucza** od **walidacji dowodu historycznego**. Nowy klucz to właściciel wyjścia przyjmowanej transakcji (klucz odbiorcy z oferty i klucz reszty), emisji lub odświeżenia — wymaga dokładnej kombinacji modelu, profilu i rodzaju 405 z `new_keys = 1`. Klucze wcześniejszych węzłów historii, łącznie z wydawanym wejściem, wymagają tylko, żeby dokładny wariant był na liście i nie był odwołany. Wycofanie modelu dla nowych kluczy nie unieważnia historycznej emisji.
- Sprawdzić pełne odwołania z pakietu zaufania (`revoked_cert_serials`, `revoked_models` z profilem i trybem 405). Obejmują one także dowody historyczne, dlatego wymagają decyzji emitenta (§11).
- Nie traktować tagu `rollbackResistance [303]` jako dowodu atomowego zużycia; nie zakładać możliwości wymuszenia go publicznym API.
- Nie traktować atestacji przy generowaniu jako dowodu aktualnego stanu urządzenia ani dostępnego budżetu podpisów.

Zegar niezaufanego systemu nie jest niezależnym źródłem prawdy. `WalletCert` nie ma daty ważności — jest ważny do odwołania przez emitenta (`revoked_wallets`), więc jego walidacja nie zależy od czasu.

**Profil ważności certyfikatów atestacji (MVP, eksperymentalny).** Certyfikaty atestacji X.509 mają okresy ważności (`notBefore`, `notAfter`), a certyfikaty z RKP mogą mieć krótki okres ważności. Profil MVP:

| Przypadek | Źródło czasu | Reguła |
|---|---|---|
| Nowy klucz (oferta, reszta) | zegar uczciwego odbiorcy, tolerancja `clock_skew` | pełna walidacja ścieżki, w tym dat ważności każdego certyfikatu |
| Emisja i odświeżenie | zegar serwera emitenta | pełna walidacja ścieżki, w tym dat ważności |
| Dowód historyczny | brak zaufanego czasu transakcji | podpisy łańcucha do przypiętego korzenia, rozszerzenie atestacji, lista modeli i odwołania; daty ważności **nie są sprawdzane** |

Każdy klucz w historii był sprawdzany jako nowy przez odbiorcę, który go przyjął, ale późniejszy weryfikator nie zna czasu tamtej transakcji. Ograniczenia profilu: wyciek klucza z certyfikatu, który już wygasł, pozwalałby sfałszować atestację w dowodzie historycznym — chroni przed tym tylko `revoked_cert_serials`; telefon ze złym zegarem może odrzucać poprawne nowe klucze. Test: nowy klucz z wygasłym certyfikatem jest odrzucany, a dowód historyczny z certyfikatem, który wygasł po utworzeniu wyjścia, przechodzi. Produkcyjna polityka z zaufanym czasem historycznym jest otwartym problemem (§23).

---

## 7. Rejestracja portfela i emisja

Rejestracja i emisja wymagają łączności z emitentem (przed przejściem w tryb offline).

```mermaid
sequenceDiagram
    participant E as Emitent
    participant A as Portfel A
    participant H as KeyMint A
    Note over E,A: Rejestracja (raz)
    A->>H: Generuj klucz portfela
    H-->>A: wallet_spki
    A->>E: wallet_spki + display_name (pseudonim)
    E-->>A: reg_challenge
    A->>E: Pobierz podpisany pakiet zaufania
    E-->>A: Pakiet zaufania
    A->>H: Generuj tymczasowy klucz monety z reg_challenge
    H-->>A: Klucz publiczny i łańcuch atestacji
    A->>H: Podpisz reg_msg kluczem portfela
    H-->>A: Podpis (dowód posiadania klucza)
    A->>E: reg_body + podpis
    E->>E: Weryfikacja podpisu i świeżej atestacji wg polityki emisji
    E->>E: Zapis wallet_id i wallet_spki tylko po akceptacji
    E-->>A: WalletCert + aktualny pakiet zaufania
    Note over E,A: Emisja
    E->>A: Challenge emisji + kwota + network_id
    A->>H: Generuj SK_A z limitem 1
    H-->>A: PK_A + certyfikaty
    A->>H: Podpisz KeyBinding PK_A kluczem portfela
    H-->>A: Podpis powiązania
    A->>E: PK_A + KeyProof + KeyBinding
    E->>E: Walidacja atestacji, powiązania z portfelem, limitów i autoryzacja emisji
    E-->>A: Mint 100,00 + podpis emitenta
    A->>A: Weryfikacja i zapis UTXO M:0
    Note over A,H: SK_A pozostaje w telefonie
```

- Emitent podpisuje całe `mint_body`, w tym sieć, serial, wartość, właściciela (`owner_spki` i `owner_wallet_id`), hash atestacji i hash polityki.
- W MVP emitent rejestruje tylko `wallet_id`, klucz publiczny portfela i pseudonim — **bez obowiązkowej weryfikacji tożsamości osoby**. Powiązanie portfela z tożsamością jest opcjonalną funkcją emitenta, zależną od modelu wdrożenia, i nie jest częścią protokołu.
- Rejestracja wymaga **dowodu posiadania klucza portfela i świeżej atestacji kwalifikowanego profilu**. `reg_body = record(network_id, wallet_spki, display_name, reg_challenge, record(attested_spki, chain_der))`. Portfel podpisuje pełne żądanie kluczem portfela. Emitent stosuje identyczny mechanizm kwalifikacji świeżego klucza jak dla emisji: konfiguracja modelu/profilu, kwalifikacja lub dopuszczony eksperyment, zgoda na nowe klucze, odwołania, łańcuch i challenge. Odrzucenie następuje przed zapisem portfela. Tymczasowy klucz nie jest finansowany ani używany do podpisu; atestacja nie dowodzi fizycznej współlokacji odrębnego klucza tożsamości. Dotychczasowe certyfikaty i monety zachowują ważność według istniejących zasad; nowe klucze zawsze podlegają bieżącej polityce.
- `WalletCert` nie ma daty ważności i jest ważny do odwołania przez emitenta. **Rotacja klucza portfela** (P2) odbywa się online: emitent wystawia nowy certyfikat, portfel odświeża wszystkie swoje UTXO na nowe klucze powiązane z nowym portfelem (zachowanie wartości, §11), a po zakończeniu emitent odwołuje stary certyfikat. Historia pozostaje nienaruszona, a rotacja nie tworzy dodatkowej wartości.
- Dane osobowe **nie** trafiają do certyfikatów, ofert ani historii transakcji. `display_name` jest pseudonimem i nie sugeruje zweryfikowanej tożsamości.
- Każde wyjście ma `owner_wallet_id` potwierdzony podpisanym powiązaniem (§8.1). Stały `wallet_id` jest jawny dla każdego, kto otrzymuje DAG monety, a emitent po rozliczeniu odtwarza pełną historię obiegu i jednoznacznie przypisuje monety do portfeli. **Korelacja transakcji jest zamierzoną cechą audytową**, nie problemem do eliminacji; nadal bez danych osobowych.
- Emisja jest kontrolowana i idempotentna. Ponowny import identycznego Mint nie zwiększa salda.
- Pojedyncze wyjście nie przekracza `max_output_value`; suma emisji dla portfela nie przekracza `hold_max`.
- Klucz emisyjny nie znajduje się w aplikacji klienta.

---

## 8. Płatność A → B

A ma 100,00, płaci B 30,00 i otrzymuje 70,00 reszty.

```mermaid
sequenceDiagram
    autonumber
    participant A as Portfel A (płacący)
    participant HA as KeyMint A
    participant B as Portfel B (odbiorca)
    participant HB as KeyMint B
    B->>B: Wpisz kwotę, rozgłaszaj (Nearby advertising)
    A->>B: Wykrycie i żądanie połączenia (Nearby discovery)
    Note over A,B: Oba ekrany pokazują ten sam token — użytkownicy porównują i akceptują
    A->>B: HELLO: wersja, profil, nonce_A, trust_version, wallet_cert_A
    B-->>A: HELLO: wersja, profil, nonce_B, trust_version, wallet_cert_B
    A->>B: SESSION_AUTH (podpis portfela A)
    B-->>A: SESSION_AUTH (podpis portfela B)
    Note over A,B: Wymiana nowszego pakietu zaufania, jeśli jedna strona ma starszy
    B->>HB: Generuj SK_B, limit 1, challenge sesji
    HB-->>B: PK_B + KeyProof
    B-->>A: RECEIVER_OFFER: oferta i KeyBinding PK_B podpisane kluczem portfela B
    A->>A: Sprawdź WalletCert B, ofertę, powiązanie, atestację, limity
    A->>A: Ekran potwierdzenia: "Zapłać 30,00 dla Kasa 3"
    A->>HA: Generuj świeży SK_A2 dla reszty
    HA-->>A: PK_A2 + KeyProof
    A->>A: KeyBinding PK_A2 kluczem portfela A
    A->>A: Dobór monet, zbuduj tx: 100 → 30 + 70
    A->>B: PAYMENT_PREPARE: niepodpisane tx_body + komplet dowodów
    B->>B: Walidacja, trwały zapis dowodów i rezerwacja limitu salda
    B-->>A: READY: podpisane potwierdzenie przygotowania
    A->>A: Zweryfikuj READY, zapisz receipt i niezmienny intent, zarezerwuj wejścia
    loop Dla każdego wejścia
        A->>HA: Autoryzacja użytkownika i podpis spend_msg
        HA-->>A: SIG_A, budżet SK_A = 0
        A->>A: Trwały zapis podpisu wejścia
    end
    A->>A: Walidacja własnej tx, atomowy zapis tx, podpisu, dowodów, wejścia i outboxu
    Note over A: Reszta 70,00 dostępna od razu, bez czekania na ACK
    A->>B: PAYMENT_PACKAGE: podpisy wejść dla zaakceptowanego tx_id
    B->>B: Weryfikacja podpisów i ponowna kontrola stanu; atomowy zapis UTXO i inbox
    B-->>A: ACK podpisany kluczem portfela B
    A->>A: Oznacz płatność jako dostarczoną
    Note over A,B: Brak Internetu i zewnętrznej autoryzacji
```

### 8.1 Sesja i oferta

- Odbiorca rozgłasza usługę Nearby; płacący ją wykrywa. Strategia `P2P_POINT_TO_POINT`.
- Nearby szyfruje kanał i udostępnia token uwierzytelniający połączenia. **Porównanie tokenu jest obowiązkowe:** oba ekrany wyświetlają token, a aplikacja akceptuje połączenie dopiero po potwierdzeniu zgodności przez użytkownika (odpowiednik SAS); tego kroku nie da się pominąć. Sama bliskość radiowa nie dowodzi tożsamości strony.
- `session_id = H(C(["OTC/SESSION/v1", nonce_A, nonce_B, auth_token, endpoint_id_A, endpoint_id_B]))`.
- Po `HELLO` obie strony weryfikują autentyczność certyfikatu partnera (podpis emitenta, wersja, sieć) i podpis `SESSION_AUTH` nad `session_auth_msg` kluczem z jego certyfikatu. Wiadomość wiąże bieżący `session_id`, oba `wallet_id` i rolę (1 = A, 2 = B); role i kolejność są ustalone według ról płatności, nie kolejności połączenia. Bez dowodu posiadania klucza nie ma sesji protokołu. Sam `WalletCert` ani token Nearby nie uwierzytelniają portfela. Odwołanie portfela blokuje nowe płatności, ale nie odczyt wcześniej zapisanej akceptacji (§9). `TRUST_SYNC` stosujemy przed nową płatnością.
- B generuje świeży klucz po otrzymaniu `nonce_A`. `challenge = H(C(["OTC/KEY/v1", network_id, session_id, role, nonce_A, nonce_B, slot]))`. `role` rozróżnia receiver/change, `slot` — numer generowanego klucza.
- Oferta zawiera `session_id`, `network_id`, kwotę, nonce, `owner_spki`, `KeyProof`, `receiver_wallet_id` i jest podpisana kluczem portfela B wraz z jego `WalletCert`.
- A sprawdza: certyfikat portfela B (wystawiony przez emitenta, nieodwołany), podpis oferty i powiązania klucza, atestację klucza monety, limity. Atestacja nie dowodzi, że klucz nie został już zużyty; złośliwy odbiorca może spalić własne środki.

**Powiązanie każdej monety z portfelem.** Każde wyjście — odbiorcy, reszty, emisji i odświeżenia — ma `owner_wallet_id` i `KeyBinding`: oświadczenie podpisane kluczem portfela, które obejmuje `network_id`, `owner_spki`, `proof_id`, `wallet_id` i kontekst wyjścia (challenge z `KeyProof`). Klucz monety nie jest przy tym używany. Weryfikator sprawdza, że:

- powiązanie jest podpisane kluczem portfela z certyfikatu wystawionego przez emitenta, a `wallet_id` zgadza się z `owner_wallet_id` wyjścia,
- wyjście odbiorcy ma `owner_wallet_id` równy `receiver_wallet_id` z podpisanej oferty,
- wszystkie wejścia należą do jednego portfela płacącego, a reszta wraca do tego samego portfela,
- powiązanie wskazuje dokładnie atestowany klucz wyjścia: `proof_id` i `owner_spki` w powiązaniu, wyjściu i `KeyProof` są równe, `context` jest równy challenge z `KeyProof`, a wersja i `network_id` się zgadzają,
- oferta należy do portfela, który ją podpisał: `receiver_wallet_id` jest równy `wallet_id` certyfikatu oferty, a `owner_proof_id` — `attestation_hash` wyjścia odbiorcy; dla nowej płatności także `network_id`, wersja, `session_id` bieżącej sesji i challenge ról receiver/change z §8.1. W historii sprawdzamy wszystkie równości możliwe bez kontekstu dawnej sesji.

Dzięki temu emitent po rozliczeniu jednoznacznie przypisuje każdą monetę do portfela, także monetę wydaną dwukrotnie (§11).

**Co dowodzi powiązanie:** podpis `KeyBinding` dowodzi zgody danego portfela na przypisanie klucza monety, a nie tego, że oba klucze fizycznie znajdują się na tym samym telefonie. Atestacja nie identyfikuje urządzenia (§11), więc w MVP nie wiążemy klucza portfela z urządzeniem klucza monety.

**Zakres odwołania portfela:** odwołany portfel nie może otrzymać nowego wyjścia ani wydać swoich monet w nowej płatności. Samo uwierzytelnienie sesji i potwierdzenie istniejącego zapisu w inbox pozostają możliwe, ale nie pozwalają zaliczyć nowych środków. Jego wcześniejsze transakcje w historii innych monet pozostają ważne; sporne monety i ich potomków obejmuje kwarantanna (`quarantined_coins`).

### 8.2 Przygotowanie i podział

A automatycznie dobiera monety i tworzy nowy klucz dla reszty. Przed `READY` A przekazuje niepodpisane `tx_body` z kompletem dowodów: historią wszystkich wejść, ofertą, atestacjami i powiązaniami nowych wyjść oraz politykami. B wykonuje pełną walidację z §9 z wyjątkiem brakujących podpisów przyjmowanej transakcji; liczy także górną granicę rozmiaru kompletnej paczki wraz z podpisami i potwierdzeniem READY. B trwale zapisuje przygotowanie i rezerwuje limit salda przed wysłaniem podpisanego `ReadyReceipt`. A weryfikuje podpis B, wszystkie identyfikatory i kontekst, zapisuje receipt wraz z pełnym dowodem i dopiero wtedy zużywa klucze. Po `READY` A podpisuje dokładnie zaakceptowany `tx_id`; zwykły `PAYMENT_PACKAGE` uzupełnia podpisy. `READY` nie stanowi płatności ani bezwarunkowej gwarancji akceptacji — nowe odwołania, konflikty i zmiany stanu mogą ją zablokować (§9).

**Rezerwacja odbiorcy (MVP).** Dla nowego `tx_id` B w jednej trwałej transakcji SQLite sprawdza aktualny stan, zapisuje kanoniczne body, pełny graf, ofertę, kontekst pierwotnej sesji i podpisane potwierdzenie oraz rezerwuje kwotę. Warunek: `heldBalance + reservedOther + amount <= hold_max`. `heldBalance` to wszystkie własne przyjęte niewydane UTXO (także zablokowane do podpisu i o niepewnym stanie; nie liczymy ponownie już trwale wydanych wejść); rezerwacje wpływów nie są saldem i są liczone osobno. Jedna rezerwacja na `tx_id`, oferta i klucz odbioru są na stałe przypisane do jednej przygotowanej transakcji (również po zwolnieniu rezerwacji); powtórzenie nie zwiększa rezerwacji. Nowy transfer wymaga nowej oferty i klucza. Wszystkie operacje wpływające na ten warunek, w tym emisja/import, reszta, kwarantanna i aktualizacja zaufania, używają tej samej serializacji lokalnej (§9, §16).

Rezerwacja może zostać zwolniona po anulowaniu lub po lokalnym czasie oczekiwania (MVP: 5 minut nieaktywności, konfigurowalne ograniczenie zasobów, nie ważność pieniądza). Nie usuwamy przez to przygotowania, receipt, oferty ani klucza odbioru. Przy restarcie odczytujemy trwałe przygotowania; jeśli nie można wiarygodnie odtworzyć timera, zwalniamy rezerwację, nie uznajemy transakcji za anulowaną. Wznowienie może odzyskać rezerwację, jeśli stan na to pozwala. Nadawca nie odzyskuje zużytego klucza ani środków po timeout. Ograniczamy liczbę i rozmiar aktywnych przygotowań na portfel; dane dowodowe można archiwizować, ale nie kasujemy nierozliczonego klucza odbioru. Utrata danych/klucza telefonu poza zwykłym restartem pozostaje poza gwarancją MVP.

```mermaid
flowchart LR
    M["M:0 — 100,00, PK_A"] --> T["T1 — podpis SK_A"]
    T --> B["T1:0 — 30,00, PK_B"]
    T --> A["T1:1 — 70,00, PK_A2 (reszta)"]
    B --> T2["T2 — podpis SK_B"]
    T2 --> C["T2:0 — 30,00, PK_C"]
```

Suma wejść równa się sumie wyjść. Każde wyjście ma deterministyczny `coin_id` i własny klucz.

**Wiele wejść (MVP):** portfel automatycznie dobiera monety — do `max_inputs` unikalnych, posortowanych wejść, wszystkie z tego samego portfela płacącego. Wyjścia są najwyżej dwa: odbiorca i opcjonalna reszta. Każdy jednorazowy klucz wejścia podpisuje to samo niezmienne `tx_id` z własnym `coin_id` (`spend_msg`). Odbiorca wymaga kompletu poprawnych podpisów i zachowania sumy wartości, zanim uzna jakiekolwiek wyjście. Przykład: płatność 80,00 z monet 20,00 + 30,00 + 50,00 daje 80,00 dla odbiorcy i 20,00 reszty. Transakcja wielowejściowa łączy historie wszystkich wejść, więc zwiększa rozmiar dowodu (§13).

### 8.3 Podpisanie i dostarczenie

- Przed podpisem A weryfikuje całą transakcję, trwale zapisuje niezmienny intent i rezerwuje wszystkie wejścia. Keystore podpisuje `spend_msg` kolejno dla każdego wejścia, a każdy uzyskany podpis jest od razu trwale zapisywany. Sprzęt nie kontroluje kwoty ani semantyki transakcji — robi to weryfikator odbiorcy. Jednorazowość egzekwuje sprzęt.
- Po podpisie A wykonuje pełną lokalną walidację własnej transakcji i atomowo zapisuje transakcję, podpis, dowody, stan wydanego wejścia i outbox. Od tej chwili **reszta jest dostępna** — także do dalszego wydania offline — niezależnie od ACK odbiorcy.
- B weryfikuje cały dowód i rezerwuje limit przed `READY` (§8.2), a po otrzymaniu `PAYMENT_PACKAGE` sprawdza podpisy wejść, ponownie sprawdza warunki zależne od stanu i w jednej trwałej transakcji zapisuje dowody, własne UTXO, inbox i zwalnia rezerwację; dopiero potem odsyła ACK. ACK jest podpisany **kluczem portfela B — nigdy kluczem monety**, bo zużyłoby to budżet dalszego wydania.
- ACK potwierdza wyłącznie dostarczenie płatności. Jego brak nie unieważnia transakcji ani nie odblokowuje starego wejścia; A ponawia dostarczenie identycznej paczki. Podpisana, niedostarczona płatność jest wydana — środki nie są odtwarzane po upływie czasu, braku ACK ani braku zgłoszenia przez odbiorcę (§14).
- **Ponowienie:** rozróżniamy potwierdzenie zapisanej akceptacji i dostarczenie jeszcze niezapisanej transakcji. Po obustronnym `SESSION_AUTH` A wysyła podpisany `RESUME` z bieżącym i pierwotnym identyfikatorem sesji, `tx_id`, `coin_id` i oboma portfelami. B weryfikuje podpis oraz kontekst. Jeśli inbox zawiera tę płatność, B zwraca nowy ACK w bieżącej sesji, bez podpisów monet i bez ponownego kredytowania — nawet po zmianie polityki lub odwołaniu. Jeśli inbox nie zawiera płatności, B zwraca `NEED_PACKAGE`, a A przesyła `PAYMENT_REPLAY`: pełny oryginalny dowód, niezmienioną transakcję z kompletem podpisów i oryginalny `ReadyReceipt`. B odtwarza kontekst pierwotnej sesji, sprawdza oryginalną lokalną ofertę i klucz, podpisane READY oraz aktualną kwalifikację (§9); nowa sesja służy wyłącznie do uwierzytelnienia transportu. Nigdy nie tworzymy nowego `offer_id` ani nie podpisujemy ponownie kluczem monety. Brak lokalnej oferty/klucza (np. utrata danych) nie może być zastąpiony oświadczeniem nadawcy. Nadawca weryfikuje ACK kluczem oczekiwanego portfela B nad bieżącą sesją i dokładnymi identyfikatorami, zanim zmieni status outbox.
- **Nieatomowe podpisywanie wielu kluczy:** po awarii w trakcie A ponawia wyłącznie ten sam intent i dopisuje brakujące podpisy. Wejścia o niepewnym stanie nie są automatycznie odblokowywane. Jeśli podpis któregoś wejścia zostanie utracony (`LOST`), transakcji nie da się dokończyć: wejścia już podpisane są trwale stracone, a wejścia, których podpisywania nie rozpoczęto, wracają do dostępnych dopiero po trwałym porzuceniu intentu (§14). To świadomie przyjęte ryzyko utraty części środków.
- **Autoryzacja użytkownika (MVP):** każdy podpis kluczem monety wymaga systemowej autoryzacji — biometrii albo PIN-u, wzoru lub hasła blokady ekranu, zależnie od tego, co obsługuje kwalifikowany profil (§6.3). Przed potwierdzeniem aplikacja pokazuje kwotę i odbiorcę, także w oknie autoryzacji, a po potwierdzeniu intent jest zablokowany. Autoryzacja jest wymagana przy każdym użyciu, więc płatność z kilku wejść wymaga kilku potwierdzeń; okno czasowe ważności autoryzacji ograniczyłoby ich liczbę, ale zaliczałoby też zwykłe odblokowanie telefonu. Autoryzacja **nie dowodzi**, że wyświetlona kwota i odbiorca odpowiadają podpisywanym danym — zmodyfikowany interfejs nadal może wprowadzić użytkownika w błąd.

---

## 9. Walidacja po stronie odbiorcy

```mermaid
flowchart TD
    A["Paczka płatności"] --> B{"Format, sieć, rozmiar poprawne?"}
    B -->|Nie| X["Odrzuć"]
    B -->|Tak| C{"Pełny DAG do emisji, brak cykli, liczba węzłów w limicie?"}
    C -->|Nie| X
    C -->|Tak| D{"Emisje, atestacje, oferty i powiązania z portfelami poprawne, brak odwołań?"}
    D -->|Nie| X
    D -->|Tak| E{"Komplet podpisów wejść jednego portfela, brak konfliktu?"}
    E -->|Nie| X
    E -->|Tak| F{"Suma wejść = suma wyjść, limity według polityki węzła?"}
    F -->|Nie| X
    F -->|Tak| G{"Wyjście odpowiada lokalnej ofercie, limit posiadania OK?"}
    G -->|Nie| X
    G -->|Tak| H["Atomowy zapis lub idempotentny replay"]
    H --> I["ACK podpisany kluczem portfela"]
```

**Dwa poziomy walidacji:** `validateGraph` sprawdza niezmienną kryptografię i strukturę dowodów; `checkCurrentAcceptance` sprawdza stan lokalny i bieżące zaufanie. Nowa płatność musi używać bieżącej polityki. Wznowienie wcześniej przygotowanej i podpisanej płatności może zachować pierwotny `policy_hash` i kontekst sesji tylko na podstawie autentycznego READY wystawionego przez B. READY nie jest znacznikiem zaufanego czasu; poświadczony przez B wynik pierwotnego sprawdzenia nowych kluczy nie wymaga ponownego sprawdzania ich dat ważności, ale bieżące odwołania, kwalifikacja modelu dla nowych wyjść, kwarantanna, limity salda, rozmiaru i grafu obowiązują przy pierwszym zaliczeniu. Odzyskanie zapisanego ACK nie jest nową akceptacją. Odrzucenie po zużyciu klucza jest nadal możliwe; nie odtwarzamy wartości automatycznie.

```text
receivePayment(msg, session):
    boundedDecodeEnvelope(msg)                         // ścisłe dekodowanie i limity transportu także dla retry
    require session authenticated by both SESSION_AUTH signatures
    if msg.type == RESUME:
        require msg.body.version == 1 and matches current session, network, roles and both wallets
        require verifyWalletSignature(session.peer, resume_msg(msg.body), msg.signature)
        if rec = inbox[msg.tx_id]:
            require matches(rec, msg.tx_id, msg.coin_id, msg.original_session_id, session.peer_wallet_id)
            return signAck(session.session_id, rec.tx_id, rec.coin_id)
        remember authenticated resume tuple for this session (original_session_id, tx_id, coin_id, both wallets)
        return NEED_PACKAGE(msg.tx_id, msg.coin_id)
    if msg.type in [PAYMENT_PACKAGE, PAYMENT_REPLAY] and rec = inbox[msg.tx_id]:
        require matches(rec, msg.tx_id, msg.coin_id, session.peer_wallet_id)
        return signAck(session.session_id, rec.tx_id, rec.coin_id)  // brak ponownego zaliczenia
    if msg.type == PAYMENT_PREPARE: return preparePayment(msg, session)
    if msg.type in [PAYMENT_PACKAGE, PAYMENT_REPLAY]: return acceptPackage(msg, session)
    reject unexpected message

preparePayment(prepare, session):
    require tx_id == H(C(["OTC/TX/v1", prepare.tx_body]))
    require valid local offer and session roles, policy_hash == current policy hash
    graph = validateGraph(prepare, originalContext=session.context, peer=session.peer_wallet_id, mode=PREPARE)
    require full signed package upper bound <= current.policy.max_bundle_bytes
    atomically under wallet write lock:
        require graph.policy_hash == hash(latestTrust.policy)
        require offer not bound to any other tx_id (even if its reservation expired)
        if prior = prepared[tx_id]:
            require identical canonical body, offer, peer and original session
        checkCurrentAcceptance(graph, latestTrust, ownReservation=tx_id, newKeys=NEW)
        receipt = signReady(graph, session)             // sign with wallet key, not coin key
        persist prepared graph, receipt, offer, key reference, peer and original context
        reserve once(tx_id, amount, localTimeout)
    return READY(receipt)                              // dopiero po trwałym zatwierdzeniu bazy

validateGraph(package, originalContext, peer, mode):
    boundedCanonicalDecode(package, current transport limits)
    require network, version, currency match on every node
    require tx.offer_id == hashOffer(expectedLocalOffer)
    resolve all referenced nodes from package and verified cache
    topologically sort required ancestors; reject cycles / missing nodes
    recompute every mint_id, tx_id, coin_id, offer_id, proof_id, cert_hash and policy_hash
    spentBy = map<coin_id, tx_id>()

    for node in topological order (each unique ID once):
        pol = authenticPolicy(node.policy_hash)             // podpisana polityka węzła (§13)
        isNew = node is the paid tx
        if Mint:
            require issuer signature with the pinned issuer key (§12)
            require valid serial, currency, kind
            for out in outputs:
                if kind == ISSUE: require 0 < out.amount <= pol.max_output_value
                else:             require 0 < out.amount and len(outputs) == 1
                                  // REFRESH: zachowanie wartości gwarantuje emitent (§11, §13)
                require verifyAttestationEvidence(out, pol, HISTORICAL) // §6.4: emisja to historia; aktualna akceptacja osobno
                require verifyBinding(out, bundle)                 // §8.1
        else:  // Transaction
            require nonempty, unique, sorted, resolved inputs and len(inputs) <= pol.max_inputs
            require 1 <= len(outputs) <= 2
            payer = the single owner_wallet_id shared by all inputs   // różne portfele: odrzuć
            if isNew: require payer == peer      // portfel A uwierzytelniony w bieżącej sesji
            for input in inputs:
                require no different tx in spentBy[input]
                if not isNew or mode != PREPARE:
                    require exactly one witness and ECDSA_verify(owner(input), spend_msg(node.tx_id, input), witness)
                spentBy[input] = node.tx_id
            require checkedSum(inputs) == checkedSum(outputs)
            offer = bundle.offers[node.body.offer_id]
            require verifyWalletCertAuthenticity(offer.wallet_cert) and verifyOfferSignature(offer)
            require offer.body.version == 1 and offer.body.network_id == network
            require offer.body.receiver_wallet_id == wallet_id(offer.wallet_cert)
            require outputs[0].owner_spki == offer.body.owner_spki and amount == offer.body.amount
            require outputs[0].attestation_hash == offer.body.owner_proof_id
            require outputs[0].owner_wallet_id == offer.body.receiver_wallet_id
            if outputs[1] exists: require outputs[1].owner_wallet_id == payer   // reszta
            if isNew:
                require offer.body.session_id == sessionId(originalContext)
                require challenge of outputs[0] key == keyChallenge(originalContext, RECEIVER, slot)
                require challenge of outputs[1] key == keyChallenge(originalContext, CHANGE, slot) if present
            for out in outputs:
                require 0 < out.amount <= max(pol.max_output_value, largest input amount)  // reguła przejściowa
                require verifyAttestationEvidence(out, pol, NEW if isNew and mode == PREPARE else HISTORICAL)
                require verifyBinding(out, bundle)
        require no duplicate IDs or conflicting node definitions

    require requested output matches local offer, amount and key
    return graph

checkCurrentAcceptance(graph, trust, ownReservation, newKeys):
    require bounded graph and full signed package size within trust.policy limits
    require payer and receiver not in trust.revoked_wallets
    require all graph attestations satisfy current full revocations and historical model eligibility
    require new outputs satisfy current model/profile new_keys and patch policy
    require NEW certificate dates for new outputs if newKeys == NEW
    require no quarantined coin in required ancestry (including inputs of all ancestors)
    check conflicts against verified local history; preserve only cryptographically valid signed conflicting spends
    require requested output not already credited or spent
    require local offer and key reference match; no other tx accepted for this offer/key
    require heldBalance + activeReservationsExcept(ownReservation) + amount <= trust.policy.hold_max
    if trust.age > trust.policy.trust_max_age: warnUser(STALE_TRUST)

acceptPackage(msg, session):
    if msg.type == PAYMENT_PACKAGE:
        if no prepared[msg.tx_id] or original session is not current: return NEED_PACKAGE
        require prepared peer matches session
        full = combinePreparedWithExactWitnesses(prepared, msg)
    else:
        require matching authenticated RESUME tuple in current session
        full = boundedCanonicalDecode(msg.full_package)
        require full receipt and payment match that tuple
    require ready receipt signature by local wallet B, version and network
    require receipt matches tx_id, coin_id, offer_id, both authenticated wallets
    require original session ID derived from receipt context equals offer.session_id
    require original local offer and key still exist and match receipt and full package
    require exactly one valid witness per input, no extra witnesses
    graph = validateGraph(full, receipt.original_session, peer=session.peer_wallet_id, mode=FINAL)
    require graph.tx_id, receiver coin_id and offer_id match receipt and envelope
    atomically under wallet write lock:
        if rec = inbox[tx_id]:
            require matches(rec, tx_id, coin_id, original_session_id, session.peer_wallet_id)
            // No second credit; use the existing record and leave transaction normally.
        else:
            checkCurrentAcceptance(graph, latestTrust, ownReservation=tx_id, newKeys=READY_VALIDATED)
            insert proof graph, witnesses, UTXO and inbox with UNIQUE tx_id and coin_id
            release reservation(tx_id); mark offer accepted
    return signAck(session.session_id, tx_id, coin_id)

verifyBinding(out, bundle):
    b = bundle.bindings[out.attestation_hash]
    cert = bundle.wallet_certs[out.owner_wallet_id]
    proof = bundle.attestations[out.attestation_hash]
    require b.body.version == 1 and b.body.network_id == network
    require valid issuer signature on cert, cert.version == 1 and cert.network_id == network
    require wallet_id(cert) == out.owner_wallet_id == b.body.wallet_id
    require proof_id(proof) == out.attestation_hash == b.body.proof_id
    require proof.spki == out.owner_spki == b.body.owner_spki
    require b.body.context == proof.challenge
    require ECDSA_verify(cert.wallet_spki, bind_msg(b.body), b.signature)
```

**Atomowość lokalna.** Wstępna walidacja nie zastępuje walidacji przy zapisie. Stan i wersję zaufania odczytujemy ponownie pod tą samą blokadą zapisu SQLite (np. Room `withTransaction` z jednym procesem zapisu; wszystkie ścieżki zapisujące saldo, rezerwacje, odwołania i historię korzystają z niej). Nie wysyłamy READY ani ACK przed zatwierdzeniem bazy. Konflikt zachowujemy jako dowód, także jeśli akceptacja UTXO nie dochodzi do skutku; niezależny trwały zapis konfliktu nie może zostać wycofany przez odrzucenie płatności. Jeżeli przy pierwszym zaliczeniu warunek chwilowo nie jest spełniony (np. brak miejsca), zwracamy `RETRY_LATER` bez ACK i zachowujemy podpisaną paczkę u A; odwołanie/kwarantanna daje `BLOCKED`, bez kredytowania. Uczciwa aplikacja nie wydaje powtórnego podpisu. Przy odtwarzaniu istniejącej akceptacji używamy wyłącznie ograniczonej wiadomości RESUME, a nie aktualnych limitów finansowych.

**Granice parsera i rozmiaru.** Przed READY liczymy długość kanonicznej kompletnej paczki (włącznie z opakowaniem, receipt i dokładną liczbą witnessów) przy maksymalnej dopuszczalnej długości DER podpisu P-256 (72 bajty na podpis, z narzutem CBOR). Przy odbiorze podpisów sprawdzamy rzeczywisty rozmiar, liczbę i kanoniczność. Duże PREPARE i REPLAY idą jako stream z limitem bajtów przed alokacją i dekodowaniem (§15). Zmiana limitów transportu może uniemożliwić wznowienie niezaakceptowanej płatności; zapisany ACK można zawsze odzyskać krótkim RESUME w granicach limitu sterującego.

Należy weryfikować wszystkie gałęzie historii aż do emisji, nie tylko ostatni transfer. Nie wolno sumować przodka i potomka jako odrębnych pieniędzy ani wielokrotnie liczyć współdzielonych przodków. Konflikt dwóch ważnych transakcji wydających to samo wejście oznacza podwójne wydanie; przy sprzętowym limicie naruszenie założenia sprzętowego lub kryptograficznego — portfel oznacza gałęzie jako sporne (kwarantanna), nie wybiera zwycięzcy i zgłasza dowód przy najbliższym rozliczeniu.

Węzeł brakujący w paczce może pochodzić tylko z lokalnego cache dowodów zweryfikowanych wcześniej w całości. Odwołania i kwarantannę sprawdza się dla niego ponownie według bieżącego pakietu zaufania; brak elementu w cache nie omija walidacji.

---

## 10. Dlaczego kopia telefonu nie tworzy pieniędzy przy sprzętowym limicie

Poniższy argument i diagram obowiązują wyłącznie dla zakwalifikowanego sprzętowego limitu. Dla fallbacku programowego odtworzenie stanu może umożliwić drugi podpis i podwójne wydanie offline; odbiorca nie ma gwarancji wykrycia przed synchronizacją.

```mermaid
flowchart TD
    S["A: 100,00, SK_A z budżetem 1"] --> K["Kopia bazy przed wydaniem"]
    S --> T["Podpis transferu do B"]
    T --> B["B: 30,00 i nowy klucz; A: 70,00 reszty"]
    T --> H["KeyMint A: budżet SK_A = 0"]
    K --> R["Przywrócenie kopii: aplikacja widzi 100,00"]
    R --> P["Próba nowego transferu do C"]
    H --> P
    P --> X["Sprzęt odmawia — brak ważnego podpisu"]
```

Szkic argumentu bezpieczeństwa:

1. Emisja tworzy określoną wartość.
2. Każde wyjście ma jednoznaczne, podpisane pochodzenie.
3. Dwa różne poprawne wydania tego samego wejścia wymagają ważnych podpisów różnych `tx_id` dla tego samego `coin_id` i klucza.
4. To wymaga drugiego podpisu sprzętowego, fałszerstwa, kolizji hasha lub naruszenia innego założenia.
5. Replay identycznej transakcji tworzy identyczne `coin_id`, nie nowe pieniądze.
6. Przy zachowaniu wartości każdej transakcji podaż niewydanych wyjść nie może przekroczyć autoryzowanej emisji.
7. Jeśli założenie z punktu 4 zawiedzie, dwa podpisy są publicznie weryfikowalnym dowodem, który przy rozliczeniu uruchamia reakcję z §11.

Nie jest to formalny dowód; konieczne są audyt parsera, atestacji, KeyMint i modelu awarii.

---

## 11. Rozliczenie i wykrywanie konfliktów po odzyskaniu sieci

Każdy portfel, który odzyska łączność, wysyła `SettlementReport`: wszystkie znane mu węzły DAG (z inboxu i outboxu), wnioski o wykup i odświeżenie oraz wersję swojego pakietu zaufania. Raport jest uwierzytelniony kluczem portfela.

```mermaid
sequenceDiagram
    autonumber
    participant S as Portfel
    participant E as Serwer emitenta
    participant P as Panel emitenta
    S->>E: SettlementReport w częściach: DAG, wykupy, odświeżenia
    E->>E: Walidacja dowodu: kryptografia i historia, bez bieżących odwołań
    E->>E: Rejestr wydań: coin_id → tx_id / redeem_id / refresh_id
    alt Brak konfliktu
        E->>E: Oznacz wykupione monety, wystaw emisje REFRESH dla odświeżeń
        E-->>S: Potwierdzenie wykupu, nowe Mint, pakiet zaufania
    else Konflikt: dwa wydania tej samej monety
        E->>E: Zapisz dowód, kwarantanna obu gałęzi i potomków
        E->>E: Zablokuj portfel właściciela spornej monety
        E-->>S: Status sporny + nowy pakiet zaufania z odwołaniami
        E->>P: Alert: dowód, model i profil, portfel, kwota
        Note over E,P: Odwołanie modelu, profilu lub certyfikatu tylko decyzją emitenta
    end
    E->>P: Aktualizacja: emisja, obieg, wykup
```

**Model wykonania emitenta (MVP):** jeden serializowany zapis rozliczeniowy per sieć, obejmujący rejestr wydań, wynik wykupu/odświeżenia, kwarantannę, emisję i zmianę zaufania. Najprościej użyć jednej transakcji SQL z blokadą wiersza `ledger_lock(network_id)`; wszystkie operacje mutujące te dane (także emisja i administracyjne odwołania) stosują tę samą blokadę. Bounded decode i kosztowne sprawdzenie niezmiennej kryptografii można wykonać wcześniej; aktualną kwalifikację oceniamy w transakcji. Przed wysłaniem odpowiedzi transakcja musi się zatwierdzić. Nie wykonujemy zewnętrznych wypłat w MVP; demonstracyjny wykup to jeden zapis księgowy. Publikacja nowego pakietu i alertów jest zapisana atomowo w trwałym outbox i ponawiana idempotentnie; wersje pakietów nie cofają się.

```text
settle(report):
    boundedCanonicalDecode(report)
    require report.body.version == 1 and report.body.network_id == network
    require verifyWalletCertAuthenticity(report.body.wallet_cert)
    require verifyWalletSignature(report.body.wallet_cert, settlement_msg(report.body), report.signature)
    requester = wallet_id(report.body.wallet_cert)        // odwołany portfel może raportować
    graph = verifyEvidence(report.body.bundle)
        // pełna historyczna kryptografia, w tym wszystkie podpisy;
        // bez bieżącej kwarantanny/odwołań i bez odrzucania sprzecznych gałęzi
    candidates = []
    for req in report.body.redeems + report.body.refreshes:
        // Błędy kryptograficzne pojedynczego wniosku oznaczają REJECTED dla niego, nie utratę innych dowodów.
        strictDecode(req.body); require supported version and correct network
        id = recompute redeem_id or refresh_id from canonical body
        require known, verified coin (in graph or ledger)
        require owner_wallet_id(req.body.coin_id) == requester
        if REDEEM: require req.body.wallet_id == requester
        require ECDSA_verify(owner(req.body.coin_id), spendMessage(id, coin_id), req.signature)
        candidates.append(req with id)
        // Nie sprawdzamy tutaj bieżącej kwalifikacji nowego klucza Refresh.
        // Poprawny podpis wydania starej monety jest dowodem także przy złej atestacji nowego klucza.

    atomically under ledger_lock(network):
        for node in graph (topological order):
            storeIdempotent(node)
            if node is TX:
                recordSpends(node.inputs, node.tx_id, TX, node)
                if inQuarantine(any input of node): quarantine(node.outputs)
        for req in candidates:
            storeRequestEvidence(req)                   // kanoniczne body + podpis, unikalny spend_id
            recordSpends([req.coin_id], req.id, req.kind, req)
        // Wszystkie ważne wydania z raportu zapisane przed jakąkolwiek wypłatą.
        propagateQuarantineThroughKnownDescendantsAndRefreshLinks()
        for req in candidates:
            prior = results[req.kind, req.id]           // odczyt dopiero po autoryzacji i pod blokadą
            if prior exists:
                queueReply(prior, current dispute status); continue
            eligible =
                ledger.wallet(requester) not revoked
                and ledger.spends[req.coin_id].spend_id == req.id
                and no conflict for req.coin_id
                and not inQuarantine(req.coin_id)
                and currentFullRevocationsPermit(req.coin_id, all ancestry incl. refreshLinks)
            if req.kind == REFRESH and eligible:
                eligible = validateRefreshTarget(req, requester, currentTrust)
            if not eligible:
                results[req.kind, req.id] = BLOCKED
            elif req.kind == REDEEM:
                results[REDEEM, req.id] = markRedeemedOnce(req.coin_id, requester)
            else:
                mint = issueRefreshMint(req.coin_id, req.new_owner_spki,
                    req.new_owner_binding, amount(req.coin_id))
                // REFRESH: dokładnie ta sama wartość i ten sam portfel w MVP
                ledger.refreshLinks[req.coin_id] = (req.id, mint.mint_id)
                results[REFRESH, req.id] = mint
            queueReply(results[req.kind, req.id], current dispute status)
        persist trust changes and alert outbox if state changed
    return queued replies only after commit

validateRefreshTarget(req, requester, currentTrust):
    // Zwraca false przy niekwalifikowanym celu, bez wycofywania zapisanego dowodu.
    require new_owner_spki == new_owner_proof.spki
    require cert chain present, authentic and currently qualified as NEW (§6.4)
    require target key fresh in all known outputs and issuer key registry
    require binding proof_id and context match exact new_owner_proof, network and SPKI
    require valid binding signature, wallet certificate and binding.wallet_id == requester
    require target not revoked and issuer holding policy permits operation
    return true

recordSpends(coins, spend_id, kind, evidence):
    for coin in sorted(coins):
        prev = ledger.spends[coin]
        if prev == null:
            insert spends(coin, spend_id, kind, evidence)
        elif prev.spend_id == spend_id:
            no change
        elif insertIfAbsent conflict_spends(coin, spend_id, kind, evidence):
            raiseConflict(coin, prev.spend_id, spend_id)

inQuarantine(coin) = coin or any ancestor (also through refreshLinks) is quarantined

raiseConflict(coin, spendA, spendB):
    store cryptographic evidence of both spends, witnesses, DAG, attestation
    quarantine(coin and outputs/descendants of both spends, including refreshLinks)
    reportRedeemed(descendants(spendA) ∪ descendants(spendB)) // brak cofania wypłaty
    revokeWallet(owner_wallet_id(coin))
    markTrustAndAlertOutboxDirty()                        // nowe zdarzenie, nie powtórzenie
```

W pseudokodzie `require` w `validateRefreshTarget` oznacza odmowę kwalifikacji (`false`), nie wyjątek wycofujący transakcję. Błędne kryptograficznie wnioski (np. fałszywy podpis starej monety) nie są dowodem: odrzucamy pojedynczy wniosek, nie cały poprawnie uwierzytelniony raport z pozostałymi ważnymi dowodami. Poprawne podpisy z niekwalifikowanym celem pozostają dowodem. Weryfikacja historyczna `verifyEvidence` nie stosuje aktualnej listy odwołań ani aktualnego modelu jako warunku zapisu dowodu, ale zachowuje wymagania kryptograficzne, zakres sieci i historyczne polityki; emitent utrzymuje potrzebne archiwalne korzenie/profile. `currentFullRevocationsPermit` sprawdza pełne odwołania modeli i certyfikatów w całej historii monety, także za punktami REFRESH; wycofanie tylko nowych kluczy (`new_keys=0`) nie blokuje wykupu starej monety. Zablokowany portfel nie może wykupić ani odświeżyć; poprawny podpis nadal może ujawnić konflikt.

**Idempotencja i konflikty.** Kluczem wyniku jest rodzaj operacji i identyfikator wyliczony z kanonicznego body. Weryfikacja podpisu i właściciela poprzedza odczyt wyniku. Wszystkie równoległe operacje podlegają tej samej blokadzie; drugi identyczny wniosek zwraca zapisany wynik bez drugiej wypłaty/emisji. Dwa różne podpisane wydania trafiają do rejestru konfliktów niezależnie od kwalifikacji. Jeśli sprzeczne wydania dotrą razem, żadne nie kwalifikuje się do nowej wypłaty. Jeśli konflikt dotrze po wypłacie lub REFRESH, nie cofamy poprzedniego wyniku: zwracamy tę samą emisję/kwit i aktualny status sporu (nie nowe środki); kwarantanna dotyczy również nowej monety. `BLOCKED` jest trwałym wynikiem konkretnego podpisanego żądania, a nie uprawnieniem do ponownego podpisu zużytym kluczem. W MVP nie ma mechanizmu ratowania wartości po ostatecznej odmowie nowej emisji, np. z powodu wygaśnięcia certyfikatu w drodze — klient sprawdza kwalifikację celu przed podpisem, a ryzyko pozostaje jawne. Rotacja do innego portfela to osobna operacja P2, nie zwykły REFRESH.

**Wykup:** mechanizm wyjścia środków z systemu. Posiadacz monety podpisuje `RedeemBody` kluczem monety (zużywając go). Wykup jest wydaniem w tym samym rejestrze, więc wykup monety wcześniej wydanej offline zostaje wykryty jako konflikt. Wykup jest atomowy i idempotentny: identyczne ponowienie zwraca zapisany wynik, bez ponownej wypłaty. **Późniejszy konflikt nie cofa zrealizowanego wykupu** — jeśli druga gałąź ujawni się po wykupie, strata pozostaje i jest raportowana. W MVP wykup jest wyłącznie demonstracyjny, bez rzeczywistych pieniędzy.

**Odświeżenie:** opcjonalny mechanizm skracania historii, **bez obowiązkowych okresowych odświeżeń** — potrzebny dopiero wtedy, gdy dowód monety zbliża się do limitów technicznych (§13). Stara moneta jest wydawana jednorazowo (podpis kluczem monety), a nowa emisja typu `REFRESH` ma **dokładnie tę samą wartość** — także ponad bieżący `max_output_value` (§13) — i nowy klucz, który przechodzi pełną walidację atestacji (§6.4). Odświeżenie jest atomowe i idempotentne: emitent zapisuje wynik pod `refresh_id` w tej samej transakcji co zużycie monety, a ponowienie zwraca tę samą emisję. Serwer trwale przechowuje łańcuch `coin_id → refresh_id → nowy mint_id`, więc konflikt ujawniony później obejmuje kwarantanną także monety powstałe z kolejnych odświeżeń.

**Po stronie portfela:** przed podpisem kluczem monety portfel zapisuje trwały intent wykupu lub odświeżenia (`settlement_queue`, §16), a podpisany wniosek trzyma do otrzymania wyniku. Po utracie odpowiedzi ponawia identyczny wniosek; serwer zwraca zapisany wynik.

**Tryb walidacji przy rozliczeniu** rozdziela trzy rzeczy:

1. **Dowód (a):** uwierzytelnienie raportu i historyczna poprawność kryptograficzna — podpisy, sumy, powiązania, polityka węzłów, atestacje jako dowody historyczne. Bieżąca kwarantanna i odwołania nie odrzucają węzłów, bo ważne kryptograficznie gałęzie i ich potomkowie (także po wykupie lub odświeżeniu) są potrzebni jako dowód. Raport może zawierać obie gałęzie konfliktu (portfel zgłasza dowód zapisany w `conflicts`, §16). Raport od odwołanego portfela też jest przyjmowany jako dowód.
2. **Konflikty (c):** każde wydanie trafia do wspólnego rejestru wydań, a każde kolejne różne wydanie tej samej monety jest zapisywane osobno z dowodem (`conflict_spends`, §16), także po pierwszym odwołaniu. Znany konflikt dokłada tylko dowód, a kwarantanna obejmuje nowych potomków.
3. **Kwalifikacja do wypłaty (b):** wykup i odświeżenie wymagają pełnego zdekodowania wniosku i ponownego wyliczenia identyfikatorów, zgodnej sieci, nieodwołanego portfela, który jest właścicielem monety (`owner_wallet_id`), pierwszego niespornego wydania, braku kwarantanny monety i jej przodków oraz braku pełnego odwołania modelu/certyfikatu w historii (także przez REFRESH). Kwalifikacja celu REFRESH jest odrębna od rejestracji wydania. Potomek spornego wejścia bez własnego konfliktu, ale w kwarantannie, nie jest wypłacany ani odświeżany. Przyjęcie dowodu nie daje zablokowanemu portfelowi prawa do wypłaty.

**Serializacja zapisów:** MVP stosuje jedną blokadę rejestru per sieć w transakcji SQL; wszystkie wejścia transakcji offline, dowody wniosków, konflikty, wyniki i emisje zapisywane są atomowo. Po błędzie transakcji ponawiamy całość; ograniczenia UNIQUE są dodatkową ochroną. Skalowanie do blokad per `coin_id` i współbieżności wymaga osobnego dowodu poprawności, zwłaszcza dla kwarantanny potomków.

**Raport ponad limit paczki P2P:** raport rozliczeniowy nie podlega `max_bundle_bytes` płatności. Jest przesyłany w częściach z własnymi limitami serwera (rozmiar części, łączny rozmiar, liczba węzłów, czas składania), a węzły zweryfikowane wcześniej przez serwer można wskazać samym identyfikatorem. Serwer weryfikuje całość dopiero po komplecie części. Dzięki temu odświeżenie odblokuje monetę, której dowód przekroczył limit P2P.

**Audyt obiegu:** każde wyjście ma `owner_wallet_id` potwierdzony podpisanym powiązaniem, więc z raportów emitent odtwarza pełną historię obiegu i jednoznacznie przypisuje monety do portfeli. Historyczne wyjścia sprawdza według polityki wskazanej przez `policy_hash` węzła; późniejsza publikacja nowych limitów sama w sobie nie jest podstawą odrzucenia transakcji przy rozliczeniu (§13).

**Stopniowana reakcja na konflikt:**

1. **Automatycznie:** zapis dowodu, kwarantanna spornej monety i jej potomków (także przez łańcuchy odświeżeń), blokada portfela posiadacza spornej monety zgodnie z polityką, nowy pakiet zaufania.
2. **Decyzją emitenta, po potwierdzeniu podatności danego profilu:** wycofanie modelu i profilu dla nowych kluczy (`new_keys = 0`). Historyczne dowody pozostają ważne. Uczciwy odbiorca odrzuci reszty i odbiory na kluczach z tego modelu, więc portfel może wydać istniejące monety tylko w całości albo wykupić je online.
3. **Decyzją emitenta, przy potwierdzonej możliwości ponownego podpisu lub wydobycia klucza:** pełne odwołanie modelu i profilu lub certyfikatu pośredniego (`revoked_models`, `revoked_cert_serials`). Obejmuje także dowody historyczne, więc zatrzymuje offline monety uczciwych posiadaczy tego modelu; panel pokazuje przed decyzją skalę (emisje i monety w obiegu na danym modelu i profilu).

Pojedynczy konflikt nigdy nie odwołuje automatycznie całego modelu ani współdzielonego certyfikatu pośredniego. **Urządzenie:** certyfikaty atestacji nie służą do identyfikacji pojedynczego telefonu, a atestacja identyfikatorów urządzenia wymaga uprawnień niedostępnych dla zwykłej aplikacji. W MVP reakcja na poziomie urządzenia oznacza więc blokadę portfela i kwarantannę jego spornych monet.

**Odpowiedzialność finansowa:** poza protokołem i poza MVP. Zasady rekompensat ustala emitent w przyszłym wdrożeniu. W MVP przy konflikcie emitent zapisuje dowody, blokuje portfel i obejmuje sporne monety kwarantanną — bez kasowania zapisów, przywracania salda i obietnicy zwrotu środków. Limity z §13 nie są globalnym ograniczeniem strat. MVP demonstruje wykrywanie, raportowanie i reakcję, a nie rozstrzyganie roszczeń. **Blokada portfela nie oznacza identyfikacji konkretnej osoby** — w MVP emitent zna tylko `wallet_id`, pseudonim i model urządzenia.

**Co wiadomo przy konflikcie:** portfel posiadacza monety (`owner_wallet_id` wyjścia, potwierdzony przez `KeyBinding`) i model urządzenia (z atestacji klucza monety). Bez opcjonalnego powiązania z tożsamością nie wiadomo, kto jest właścicielem portfela.

---

## 12. Pakiet zaufania i rozsyłanie odwołań offline

Pakiet zaufania (§5, `TrustPackage`) jest podpisany przez emitenta i ma monotonicznie rosnącą wersję. Zawiera klucze emitenta, przypięte korzenie atestacji, podpisaną politykę (`SignedPolicy`), listę dozwolonych modeli oraz odwołania (certyfikaty, modele, portfele, monety w kwarantannie).

**Rozsyłanie bez pracy w tle:**

1. W `HELLO` obie strony podają `trust_version`.
2. Strona ze starszą wersją otrzymuje nowszy pakiet (`TRUST_SYNC`) i weryfikuje go według `acceptTrust` poniżej.
3. Przyjęty pakiet jest zapisywany atomowo i stosowany **przed** walidacją i akceptacją płatności w tej samej sesji; nowa płatność jest wiązana z polityką z tego pakietu (§13).
4. Odwołanie wydane po wykryciu konfliktu rozchodzi się więc także offline, wraz z kolejnymi płatnościami — każdy uczciwy telefon staje się nośnikiem.

```text
acceptTrust(pkg, current):
    require size(pkg) <= current.policy.max_trust_bytes
    strictDecode(pkg)                                       // §4.1
    require ECDSA_verify(pinnedIssuerKey, trust_msg, pkg.signature)
                                    // przypięty przy rejestracji, nigdy klucz z nowego pakietu
    require pkg.body.issuer_keys == [pinnedIssuerKey]       // MVP: bez rotacji
    require pkg.body.network_id == current.network_id
    require ECDSA_verify(pinnedIssuerKey, policy_msg, pkg.body.policy.signature)
    require pkg.body.version > storedMaxTrustVersion
    require valid lists: sizes within limits, sorted, no duplicates
    atomically: store pkg, storedMaxTrustVersion = pkg.body.version
```

**Klucz emitenta w MVP:** jeden stały klucz, przypięty w portfelu przy rejestracji, bez rotacji. Podpisuje pakiety zaufania, polityki, emisje i certyfikaty portfeli; `issuer_keys` w MVP zawiera dokładnie ten klucz i pakiet nie może go zmienić. Dzięki temu telefon, który pominął pośrednie wersje pakietu, nadal zweryfikuje najnowszą, a stare emisje, certyfikaty i polityki pozostają ważne. Rotacja (P2) wymaga weryfikowalnego łańcucha przejść albo podpisu stabilnego klucza nadrzędnego — tak, żeby telefon z v1 przyjął v3 bez v2 — oraz oddzielenia archiwalnych kluczy walidacji starych dowodów od uprawnienia do podpisywania nowych pakietów i emisji. Koszt przetwarzania jest ograniczony: rozmiar do `max_trust_bytes`, weryfikacja podpisu pakietu i podpisu polityki oraz liniowe przejście list.

**Rollback pakietu:** telefon utrwala najwyższą przyjętą wersję i odrzuca starsze. Zwykła baza nie chroni jednak przed przywróceniem kopii — po odtworzeniu telefon może wrócić do starszego pakietu i nie znać części odwołań do kolejnego `TRUST_SYNC`. Ochronę można wzmocnić tylko na tyle, na ile pozwala kwalifikowany sprzęt; specyfikacja **nie deklaruje** odporności pakietu na rollback bez testów.

Telefony **nie uruchamiają usług w tle** i nie tworzą stałej sieci mesh. Dane wędrują wyłącznie przy okazji płatności, bez dodatkowego zużycia energii.

Jeśli pakiet jest starszy niż `trust_max_age`, aplikacja wyświetla ostrzeżenie, ale nie blokuje płatności. Brak nowszego pakietu nie blokuje płatności, a odwołania znane z posiadanego pakietu nadal obowiązują. Całkowicie odizolowany telefon — bez sieci i bez płatności z telefonami mającymi nowszy pakiet — nie może poznać nowych odwołań.

---

## 13. Limity ryzyka

Wartości MVP (konfigurowane przez emitenta w `Policy`, zmieniane przez pakiet zaufania):

| Parametr | Wartość MVP | Cel |
|---|---|---|
| `max_output_value` | 200,00 OTC | Maksymalna wartość jednej monety |
| `max_inputs` | 8 | Maksymalna liczba wejść transakcji (do zmierzenia: czas podpisów i weryfikacji, liczba potwierdzeń użytkownika) |
| `hold_max` | 500,00 OTC | Maksymalne posiadanie offline na portfel (egzekwowane przez uczciwego odbiorcę) |
| `max_bundle_bytes` | 256 KiB | Limit techniczny: maksymalny rozmiar paczki płatności |
| `max_nodes` | 128 | Limit techniczny: maksymalna liczba węzłów grafu dowodu |
| `max_certs_per_proof` | 8 | Limit techniczny: maksymalna długość łańcucha certyfikatów atestacji |
| `trust_max_age` | 7 dni | Wiek pakietu zaufania, po którym aplikacja pokazuje ostrzeżenie (bez blokady płatności) |
| `max_trust_bytes` | 64 KiB | Limit techniczny: maksymalny rozmiar pakietu zaufania przyjmowanego w `TRUST_SYNC` |
| `clock_skew` | 24 h | Tolerancja zegara odbiorcy przy sprawdzaniu ważności certyfikatów nowego klucza (§6.4) |

**Wersjonowanie polityki.** Każda emisja i transakcja wiąże `policy_hash` polityki podpisanej przez emitenta (`SignedPolicy`). Telefony przechowują znane polityki, a paczka przenosi polityki wskazywane przez historię (bez powtórzeń).

| Rodzaj limitu | Parametry | Według jakiej polityki |
|---|---|---|
| Finansowe i strukturalne węzła | `max_output_value`, `max_inputs`, `max_certs_per_proof` | historia: polityka wskazana przez `policy_hash` węzła; nowa płatność: najnowsza polityka znana obu stronom po `TRUST_SYNC` |
| Akceptacja przez odbiorcę | `hold_max`, `max_bundle_bytes`, `max_nodes`, `trust_max_age`, `max_trust_bytes`, `clock_skew` | bieżąca polityka odbiorcy |

- Historyczne wyjścia weryfikujemy według przypisanej im autentycznej polityki, więc aktualizacja limitów nie unieważnia wstecz wcześniej poprawnych monet.
- Dwa odizolowane telefony mogą dalej używać ostatniej znanej im polityki bez kontaktu z emitentem. Późniejsza publikacja nowych limitów nie jest sama w sobie podstawą odrzucenia ich transakcji przy rozliczeniu.
- `policy_hash` ani numer wersji nie dowodzą daty wykonania transakcji ani tego, czy nadawca znał nowszą politykę — świadomie akceptujemy to ograniczenie. Znane odwołania bezpieczeństwa nadal stosujemy zgodnie z ich zakresem (§11).

**Reguła przejściowa dla monet ponad nowy limit.** Wyjście transakcji może przekroczyć `max_output_value` swojej polityki tylko wtedy, gdy nie przekracza największego wejścia tej transakcji: `amount ≤ max(max_output_value, największe wejście)`. Monetę większą niż nowy limit można więc zawsze wydać lub podzielić — reszta nie przekracza wartości wejścia, więc dwa wyjścia zawsze wystarczą — a ponad limit wyjście nigdy nie przekracza największego wejścia. Łączenie mniejszych wejść w wyjście do `max_output_value` jest zamierzone. Odświeżenie tworzy emisję typu `REFRESH` o dokładnie tej samej wartości co odświeżana moneta, także ponad bieżący limit; odbiorca sprawdza ją bez starej historii, na podstawie podpisu emitenta i typu emisji (§9), a serwer zachowuje `refreshLinks`. Zwykła emisja (`ISSUE`) podlega bieżącemu limitowi bez wyjątku.

**Brak wygasania i limitu przeskoków.** Środki nie wygasają, a liczba kolejnych przekazań offline nie jest ograniczona regułą protokołu. Świadomie akceptujemy zwiększone ryzyko strat w razie kompromitacji sprzętu na rzecz ciągłości działania w długotrwałym kryzysie. Przy złamanym sprzęcie limity ograniczają wartość pojedynczej monety i saldo portfela, ale nie liczbę kopii, ich zasięg ani czas obiegu; kluczowe jest więc szybkie rozejście się odwołania (§12).

**Wpływ limitów technicznych na dalsze wydawanie.** Każde przekazanie dokłada do dowodu monety transakcję, ofertę i atestacje nowych kluczy (głównie łańcuchy certyfikatów). Po pewnej liczbie przekazań dowód przekroczy `max_nodes` lub `max_bundle_bytes` i uczciwy odbiorca go odrzuci — monetę trzeba wtedy odświeżyć online (§11). Faktyczna liczba możliwych przekazań zależy od rozmiaru atestacji i wymaga pomiaru. Rozrost historii jest otwartym problemem (§23). Pomiar rozmiaru i czasu weryfikacji rzeczywistych paczek, także przy wielu wejściach, poprzedza każdą zmianę limitów.

**Ograniczanie rozmiaru historii:**

- **MVP:** węzły, atestacje i certyfikaty są w paczce przechowywane bez powtórzeń po identyfikatorach kryptograficznych (`ProofBundle`, `cert_hash`).
- **P2:** lokalny cache zweryfikowanych dowodów i przesyłanie tylko brakujących elementów (`PROOF_INVENTORY` i `PROOF_REQUEST` przed `PAYMENT_PREPARE`, §15), z możliwością pobrania od nadawcy pełnego dowodu. Odbiorca musi mieć wszystkie wymagane dowody przed akceptacją; brak elementu w cache nie może omijać walidacji.
- **P2:** opcjonalna kompresja paczki z limitem rozmiaru po dekompresji (`max_bundle_bytes` dotyczy danych po dekompresji) i kosztu przetwarzania.
- Historii nie przycinamy bez kryptograficznie wiarygodnego punktu kontrolnego. W MVP jedynym takim punktem jest odświeżenie u emitenta po odzyskaniu sieci (§11). Nie deklarujemy bezterminowej wydawalności offline, bo dowód może przekroczyć limity techniczne.

---

## 14. Awarie i maszyna stanów

```mermaid
stateDiagram-v2
    [*] --> AVAILABLE
    AVAILABLE --> PREPARED: trwały intent
    PREPARED --> AVAILABLE: anulowanie przed próbą podpisu
    PREPARED --> SIGNING: start operacji sprzętowej
    SIGNING --> PREPARED: autoryzacja anulowana bez zużycia budżetu
    SIGNING --> SIGNED_PENDING: walidacja i atomowy zapis, reszta dostępna
    SIGNING --> UNCERTAIN: crash lub nieznany rezultat
    SIGNED_PENDING --> SIGNED_PENDING: retry identycznej paczki
    SIGNED_PENDING --> DELIVERED: ACK
    SIGNED_PENDING --> SETTLED: rozliczenie z emitentem
    UNCERTAIN --> SIGNED_PENDING: odzyskano dokładnie ten podpis
    UNCERTAIN --> LOST: brak bezpiecznego odzyskania
    DELIVERED --> [*]
    SETTLED --> [*]
    LOST --> [*]
```

Stany dotyczą wydawanego wejścia. Wyjście reszty jest osobnym UTXO i staje się dostępne w chwili przejścia do `SIGNED_PENDING` — także do dalszego wydania offline — niezależnie od ACK. `SIGNED_PENDING` nie wraca do `AVAILABLE`: brak ACK nie unieważnia transakcji ani nie odblokowuje wejścia. `LOST` jest stanem końcowym, bez automatycznego przywracania salda.

W transakcji wielowejściowej stany są prowadzone osobno dla każdego wejścia; transfer przechodzi do `SIGNED_PENDING` dopiero przy komplecie podpisów. Przejście `SIGNING → PREPARED` po anulowanej autoryzacji jest dozwolone tylko wtedy, gdy kwalifikacja potwierdzi, że anulowanie nie zużywa budżetu klucza (§6.1); w przeciwnym razie wejście przechodzi do `UNCERTAIN`.

| Awaria | Działanie |
|---|---|
| Przed SIGNING | Anulowanie przygotowania |
| Podpis zapisany, brak wysyłki | Retry z outbox (ta sama sesja lub nowa, uwierzytelniona kluczem portfela) |
| B odebrał, ale nie zapisał / restart B po READY | Brak ACK; RESUME → NEED_PACKAGE → pełny PAYMENT_REPLAY z oryginalnym READY, ofertą i podpisami; odtworzenie przygotowania bez ponownego podpisu monety |
| Rezerwacja B wygasła lub stan zmienił się po READY | Zwolnij tylko rezerwację; przy pierwszym zaliczeniu ponownie sprawdź stan. RETRY_LATER przy braku miejsca albo BLOCKED przy odwołaniu/kwarantannie; nadawca nie odzyskuje środków |
| B zapisał, ACK zaginął | Wznowienie: zapisana akceptacja, nowy ACK w bieżącej sesji bez ponownego zaliczenia, także po zmianie polityki lub odwołań; reszta A jest już dostępna |
| Sprzęt zużył klucz, podpis nie został zapisany | UNCERTAIN, a bez bezpiecznego odzyskania LOST; trwała utrata wartości całej monety (łącznie z resztą), bez automatycznego przywracania salda |
| Podpis zapisany, odbiorca nigdy nie odebrał | Moneta wydana, reszta dostępna; dozwolone tylko ponowne dostarczenie identycznej paczki. Środki nie są odtwarzane po upływie czasu, braku ACK ani braku zgłoszenia przez odbiorcę — odbiorca może mieć ważną transakcję i pozostawać offline dowolnie długo |
| Część podpisów transakcji wielowejściowej | Nie uznawaj żadnego wyjścia, nie zmieniaj intentu; dopisz brakujące podpisy tego samego intentu. Jeśli któreś wejście jest `LOST`: wejścia podpisane są stracone, niepodpisane wracają do `AVAILABLE` po trwałym porzuceniu intentu |
| Utrata telefonu | Możliwa nieodwracalna utrata środków offline (jak gotówki); portfel można zablokować u emitenta |
| Klucz unieważniony przez system (wyłączona blokada ekranu) | Moneta `LOST`, bez przywracania salda (§6.3) |

Publiczne API Androida nie zapewnia atomowej operacji „zużyj klucz i trwale zapisz podpis”. Dziennik ogranicza ryzyko, ale nie usuwa krytycznego okna. Po rozpoczęciu SIGNING nie wolno automatycznie odblokować wejścia na podstawie timeoutu, braku ACK lub odtworzonej bazy, a emitent nie odtwarza środków nadawcy na podstawie okresu karencji ani braku zgłoszenia przez odbiorcę. Bezpieczne odzyskiwanie środków jest poza MVP (§23). Wznowienie przesyła identyczny podpisany dokument; nigdy nie tworzy nowego transferu do innego odbiorcy.

---

## 15. Komunikaty transportowe

| Typ | Kierunek | Zawartość |
|---|---|---|
| HELLO | A ↔ B | wersja, profil, nonce, `trust_version`, `WalletCert` |
| SESSION_AUTH | A ↔ B | podpis `session_auth_msg`: bieżąca sesja, sieć, oba portfele i rola; dowód posiadania klucza |
| TRUST_SYNC | A ↔ B | nowszy `TrustPackage` (tylko gdy wersje się różnią, do `max_trust_bytes`; przyjęty zapisywany atomowo przed walidacją płatności, §12) |
| RECEIVER_OFFER | B → A | podpisana oferta: `session_id`, kwota, nonce, SPKI, `KeyProof`, `WalletCert`, `KeyBinding` |
| PAYMENT_PREPARE | A → B | niepodpisane `tx_body`, `tx_id`, komplet dowodów: historia wejść, oferta, atestacje, certyfikaty, powiązania, polityki |
| READY | B → A | `ReadyReceipt` podpisany kluczem B po trwałym zapisie przygotowania i rezerwacji |
| PAYMENT_PACKAGE | A → B | `tx_id`, komplet podpisów wejść, `coin_id`, oryginalny READY lub jego lokalne odniesienie (ta sama sesja) |
| PAYMENT_REPLAY | A → B | pełna niezmieniona podpisana transakcja, cały dowód, `coin_id`, oryginalny `ReadyReceipt`; po uwierzytelnionym RESUME |
| PROOF_INVENTORY / PROOF_REQUEST (P2) | A ↔ B | przed `PAYMENT_PREPARE`: identyfikatory węzłów i lista brakujących w cache odbiorcy, z możliwością żądania pełnego dowodu |
| ACK | B → A | `tx_id`, `coin_id`, `ACCEPTED`, podpis kluczem portfela B |
| RESUME | A → B | `Resume` podpisany przez A: bieżąca i pierwotna sesja, `tx_id`, `coin_id`, oba portfele; bez podpisów monet |
| NEED_PACKAGE | B → A | `tx_id`, `coin_id` — brak zapisanej akceptacji, żądanie pełnego PAYMENT_REPLAY |
| ERROR | A ↔ B | kod błędu (np. RETRY_LATER, BLOCKED), identyfikator transferu |

Każdy komunikat jest związany z uwierzytelnioną sesją (§8.1). Wznowienie wymaga zgodności obu portfeli z pierwotnym transferem oraz podpisu RESUME, a pierwsze zaliczenie po wznowieniu wymaga oryginalnego READY i lokalnej oferty. Nie zmieniamy podpisanego `tx_body` ani `offer_id`. ACK zawsze wiąże bieżącą sesję. Krótkie wiadomości sterujące mają własny twardy limit parsera (MVP: 16 KiB), niezależny od zmiennych limitów dowodów.

**Nearby Connections:** komunikaty sterujące jako `Payload.fromBytes` (do limitu rozmiaru pojedynczego payloadu bajtowego Nearby); `PAYMENT_PREPARE`, `PAYMENT_PACKAGE`, `PAYMENT_REPLAY` i `TRUST_SYNC` przy większych rozmiarach jako `Payload.fromStream`, z kontrolą limitu bajtów przed alokacją. Nie projektujemy własnego szyfrowania. Uprawnienia Androida 12+: `BLUETOOTH_SCAN`, `BLUETOOTH_ADVERTISE`, `BLUETOOTH_CONNECT`; Androida 13+: `NEARBY_WIFI_DEVICES`. Nearby jest aktywne tylko na ekranie płatności lub odbioru.

**Interfejs transportu:** protokół monet, weryfikator (§9) i portfel nie zależą od Nearby. Korzystają z interfejsu, który dostarcza uwierzytelnioną sesję (token do obowiązkowego porównania, identyfikatory stron do `session_id`) oraz wysyłanie i odbiór bajtów:

```kotlin
interface PaymentTransport {
    suspend fun advertise(): TransportSession   // odbiorca
    suspend fun discover(): TransportSession    // płacący
}
interface TransportSession {
    val authToken: String                       // wyświetlany na obu ekranach
    val localEndpointId: String
    val peerEndpointId: String
    suspend fun accept(tokenConfirmed: Boolean) // bez potwierdzenia połączenie jest zrywane
    suspend fun send(bytes: ByteArray)
    fun incoming(): Flow<ByteArray>
    suspend fun close()
}
```

Nearby Connections jest pierwszą implementacją. Własny BLE, NFC lub inny kanał można dodać bez zmiany mechanizmu płatności, o ile zapewni równoważne uwierzytelnienie sesji.

**Zależność od Google Play services:** Nearby Connections jest częścią Google Play services. Urządzenia bez tych usług (np. telefony bez certyfikacji Google) **nie są obsługiwane w MVP**; wsparcie dla nich wymaga innej implementacji interfejsu transportu.

**NFC (opcjonalnie):** zbliżenie przekazuje identyfikator usługi i `nonce`, żeby przyspieszyć wykrycie urządzenia; nie przenosi płatności.

---

## 16. Lokalna baza

```text
coins(coin_id PK, origin_id, output_index, amount, owner_key_id, owner_wallet_id, policy_hash, proof_size, status)
keys(key_id PK, alias UNIQUE, spki, attestation_hash, role, profile, auth_required)
wallet(wallet_id PK, alias UNIQUE, wallet_cert)
proof_nodes(node_id PK, kind, canonical_body, witnesses)
attestations(attestation_hash PK, canonical_proof)
certs(cert_hash PK, der)
bindings(proof_id PK, canonical_binding)
policies(policy_hash PK, signed_policy)
offers(offer_id PK, session_id, expected_amount, key_id, body, status)
transfers(tx_id PK, canonical_body, status, peer_wallet_id)
transfer_inputs(tx_id, coin_id, witness, sign_state, UNIQUE(tx_id, coin_id))   // stan podpisu każdego wejścia
outbox(tx_id PK, signed_package, ready_receipt, original_session_id, peer_wallet_id, delivery_status)
prepared(tx_id PK, canonical_body, full_graph, ready_receipt, offer_id UNIQUE, original_session_id, peer_wallet_id, coin_id UNIQUE, amount, status)
reservations(tx_id PK, amount, expires_local, status)     // rezerwacja limitu; nie jest UTXO
inbox(tx_id PK, accepted_coin_id UNIQUE, original_session_id, peer_wallet_id, offer_id UNIQUE, accepted_at)
trust(version PK, canonical_package, received_at)
trust_state(id PK, max_accepted_version)        // aktualizowane w tej samej transakcji co trust
settlement_queue(item_id PK, kind, body, signed_request, status)   // trwały intent wykupu i odświeżenia
conflicts(coin_id PK, tx_a, tx_b, evidence, reported)
```

Saldo dostępne to suma unikalnych własnych, zweryfikowanych UTXO bez blokady, znanego wydania, kwarantanny lub stanu niepewnego; reszta z podpisanej i zapisanej transakcji wlicza się do salda bez czekania na ACK. Obecność aliasu nie dowodzi dostępnego budżetu podpisów. Po odtworzeniu bazy interfejs może pokazać błędne saldo, ale sprzęt odmówi drugiego podpisu. SQLite nie jest mechanizmem antyrollback. Historia ujawnia kwoty i powiązania; ograniczamy logi, szyfrujemy dane w spoczynku i nie eksportujemy kluczy prywatnych.

Rejestr serwera emitenta (§11):

```text
wallets(wallet_id PK, wallet_spki, display_name, status)
coin_owners(coin_id PK, owner_wallet_id, origin_id)    // przypisanie monet do portfeli, audyt obiegu
ledger_lock(network_id PK)                            // jedna transakcja rozliczeniowa na sieć w MVP
spends(coin_id PK, spend_id, kind, evidence_ref)        // pierwsze wydanie: tx_id / redeem_id / refresh_id
spend_requests(spend_id PK, kind, canonical_body, signature, owner_wallet_id)
issuer_key_registry(key_id PK, mint_id)                // unikalność kluczy nowych emisji/REFRESH
ledger_outbox(event_id PK, trust_version, payload, status) // atomowy zapis publikacji/alertów
conflict_spends(coin_id, spend_id, kind, evidence, PK(coin_id, spend_id))   // każde kolejne różne wydanie
redeem_results(redeem_id PK, coin_id, result)
refresh_results(refresh_id PK, coin_id, result)
refresh_links(coin_id PK, refresh_id UNIQUE, new_mint_id UNIQUE)
quarantine(coin_id PK, reason, conflict_coin_id)
settlement_uploads(upload_id PK, wallet_id, parts, total_hash, status)
```

Blokada `ledger_lock` obejmuje także odczyt wyników, aktualną kwalifikację, emisję i odwołania. Unikalność `coin_id` w `spends` rozstrzyga, które wydanie było pierwsze; każde kolejne różne wydanie trafia do `conflict_spends` z dowodem, więc unikalność nigdy nie blokuje zapisu konfliktu. Tabele wyników nie mają unikalnego `coin_id`, żeby wynik `BLOCKED` kolejnego wniosku też dało się zapisać.

---

## 17. Macierz bezpieczeństwa

| Atak | Obrona / ograniczenie |
|---|---|
| Zmiana kwoty lub odbiorcy | Podpis całego `tx_body`; oferta podpisana przez odbiorcę |
| Fałszywa emisja | Przypięty klucz emitenta w pakiecie zaufania |
| Drugi transfer tej samej monety | Sprzętowy budżet jednego podpisu tylko przy sprzętowym limicie; fallback nie zapewnia tej ochrony |
| Kopia systemu lub keybloba | Warunkowa odporność sprzętowa (§6.2); wykrycie przy rozliczeniu (§11) |
| Klon na inne urządzenie | Nieeksportowalny klucz |
| Fałszywy certyfikat lub emulator | Walidacja korzenia, SPKI, challenge, profilu i listy modeli |
| Programowy limit użycia | Akceptacja wyłącznie z poprawnym `[405] = 1` w softwareEnforced i sprzętowym kluczem; brak gwarancji przeciw rollback, wykrywanie konfliktów po synchronizacji |
| Złamanie sprzętu jednego modelu | Po otrzymaniu obu gałęzi: konflikt jako dowód → kwarantanna spornych monet i potomków, blokada portfela; wycofanie lub odwołanie modelu, profilu lub certyfikatu tylko decyzją emitenta. Limity z §13 ograniczają wartość monety i saldo portfela, nie łączną stratę. Nie cofa strat poniesionych offline, brak rekompensat w MVP |
| Przestarzały pakiet zaufania | Rozsyłanie przy płatnościach; ostrzeżenie w interfejsie; znane odwołania nadal obowiązują |
| Podszycie się pod odbiorcę | Certyfikat portfela wystawiony przez emitenta (pseudonim, bez weryfikacji tożsamości w MVP), nazwa na ekranie, porównanie tokenu |
| Przypisanie monety do cudzego portfela | `KeyBinding` podpisany kluczem portfela właściciela; wyjście odbiorcy zgodne z ofertą, reszta z portfelem wejść |
| Skompromitowany klucz portfela | `WalletCert` ważny do odwołania; w izolacji offline klucz działa, dopóki odwołanie nie dotrze przez `TRUST_SYNC` — świadomie przyjęte ryzyko |
| Podstawienie certyfikatu, `proof_id` lub kontekstu w powiązaniu albo ofercie | Równości z §8.1 sprawdzane w `verifyBinding` i przy ofercie (§9) |
| Wyciek klucza z wygasłego certyfikatu atestacji | Dowody historyczne nie sprawdzają dat (§6.4); chroni tylko `revoked_cert_serials` — ograniczenie profilu MVP |
| Niepoprawna płatność wykryta po zużyciu kluczy | Pełne dowody i walidacja przed `READY`; podpisy dopiero po nim (§8.2) |
| Fałszywy pakiet zaufania | Podpis weryfikowany przypiętym kluczem emitenta (MVP bez rotacji), `network_id`, rosnąca wersja, limit rozmiaru |
| Przywrócenie starszego pakietu zaufania z kopii | Brak pełnej ochrony; nowszy pakiet wraca przy kolejnej płatności |
| Jawność `wallet_id` | Zamierzona cecha audytowa: emitent przypisuje monety do portfeli, uczestnicy otrzymujący DAG widzą `wallet_id` i kwoty; bez danych osobowych |
| Przekaźnik radiowy (relay) / MITM | Porównanie tokenu na obu ekranach, oferta związana z sesją |
| Replay | Deterministyczne identyfikatory, deduplikacja |
| Powtórzone wejścia lub przodkowie | Walidacja DAG, `spentBy` |
| Root lub zmodyfikowany interfejs | Nie rozmnaża wartości przy spełnieniu założeń; może spalić lub ukraść środki właściciela |
| Wydanie z cudzego, odblokowanego telefonu | Systemowa autoryzacja przy każdym podpisie kluczem monety; nie dowodzi zgodności ekranu z podpisywanymi danymi |
| Zmiana limitów przez emitenta | Historia według podpisanej polityki węzła, reguła przejściowa; odizolowane telefony mogą używać starszej polityki |
| Skompromitowany emitent lub korzeń atestacji | Brak pełnej ochrony |
| Przerwanie transferu | Outbox, retransmisja identycznej paczki, reszta dostępna bez ACK; ryzyko utraty podpisu bez automatycznego przywracania salda |
| Nadmierna historia, złośliwe kodowanie, bomba dekompresyjna | Techniczne limity rozmiaru paczki (po dekompresji) i grafu, ścisły dekoder, testy z losowymi danymi |

---

## 18. Interfejs użytkownika i oszczędzanie energii

Zasady:

- **Wysoki kontrast i ciemny motyw** (mniejsze zużycie energii na ekranach OLED), duże przyciski (min. 48 dp), tekst min. 18 sp.
- **Maksymalnie trzy interakcje** do zapłaty: „Zapłać” → porównaj kod → „Potwierdź”, plus systemowa autoryzacja (biometria lub PIN) dla każdego wejścia.
- Stan zawsze opisany słowami i kolorem jednocześnie: zielony „Przyjęto”, czerwony „Odrzucono — powód”, żółty „Oczekuje na rozliczenie”.
- Na ekranie głównym: saldo dostępne, kwota w trakcie wysyłki lub niepewna, wiek pakietu zaufania, liczba pozycji do rozliczenia.
- Nazwa odbiorcy z certyfikatu portfela pokazywana dużą czcionką przed potwierdzeniem.
- Przy rejestracji: wymóg bezpiecznej blokady ekranu i ostrzeżenie, że jej wyłączenie trwale unieważnia klucze monet (utrata środków).

Ekrany:

| Ekran | Elementy |
|---|---|
| Start | Saldo, przyciski „Zapłać” / „Odbierz”, status pakietu zaufania, „Rozlicz” (gdy jest sieć) |
| Odbierz | Kwota (klawiatura numeryczna) → oczekiwanie → token do porównania → wynik |
| Zapłać | Wyszukiwanie → token do porównania → nazwa odbiorcy i kwota → „Potwierdź” → autoryzacja systemowa → wynik |
| Rozlicz | Liczba transakcji do wysłania, wykup, wynik |
| Panel emitenta (web) | Emisja, w obiegu, wykupione, konflikty, odwołania, wersja pakietu zaufania i polityki, historia obiegu monet i przypisanie do portfeli |

**Energia:** brak usług w tle, Nearby aktywne tylko na ekranach płatności i odbioru, brak okresowych zapytań sieciowych (rozliczenie uruchamia użytkownik lub zdarzenie powrotu sieci). **Transfer:** typowa paczka płatności to kilka–kilkadziesiąt kB, ograniczona `max_bundle_bytes`.

---

## 19. Wykorzystane technologie

| Obszar | Technologia | Zastosowanie |
|---|---|---|
| Aplikacja mobilna | Android, Kotlin, minSdk 31 (testowane na API 36) | Portfel użytkownika |
| Bezpieczny sprzęt | Android Keystore / KeyMint (StrongBox, TEE) | Klucze nieeksportowalne, `setMaxUsageCount(1)` |
| Atestacja | Android Key Attestation (X.509, rozszerzenie `1.3.6.1.4.1.11129.2.1.17`) | Dowód sprzętowych właściwości klucza i modelu urządzenia |
| Autoryzacja użytkownika | AndroidX Biometric (`BiometricPrompt` z `CryptoObject`) | Biometria lub PIN przed każdym podpisem kluczem monety |
| Kryptografia | ECDSA P-256, SHA-256 (`java.security`) | Podpisy wydania, ofert, emisji, pakietu zaufania |
| Transport offline | Google Play services — Nearby Connections, za wymiennym interfejsem transportu (§15) | Szyfrowana sesja P2P przez Bluetooth / Wi-Fi Direct bez Internetu; wymaga Google Play services |
| NFC (opcjonalnie) | Android NFC | Szybkie rozpoczęcie sesji |
| Przechowywanie | SQLite [UZUPEŁNIJ: Room / SQLDelight] | UTXO, DAG, outbox, inbox, kolejka rozliczeń |
| Kodowanie | Deterministyczny CBOR (RFC 8949), profil z §4.1; kandydaci: `cborg` (TypeScript), `com.upokecenter:cbor` (Kotlin) | Deterministyczne identyfikatory i podpisy |
| Serwer emitenta | NestJS 11 (TypeScript, Node.js) + [UZUPEŁNIJ: SQLite / PostgreSQL] | Rejestracja, emisja, rozliczenie, konflikty, pakiet zaufania |
| Panel emitenta | [UZUPEŁNIJ: framework web] | Emisja, obieg, wykup, konflikty, historia obiegu |
| Narzędzia | Android Studio, ADB, OpenSSL (analiza certyfikatów) | Rozwój i test sprzętu |

---

## 20. Rejestr decyzji projektowych

| ID | Decyzja | Uzasadnienie | Konsekwencja |
|---|---|---|---|
| D1 | Sprzętowy klucz jednorazowy na każdą monetę (UTXO) | Stan sprzętowy przy potwierdzonej kwalifikacji | Gwarancja tylko z `[405]` w hardwareEnforced; fallback D11 jej nie zapewnia |
| D2 | Otrzymane środki można wydać dalej offline | Odbiorca może zapłacić dalej bez sieci | Ryzyko rozejścia fałszywych monet przy złamaniu sprzętu → D3, D4 |
| D3 | Warstwa rozliczenia z wykrywaniem konfliktów i odwołaniami | Druga linia obrony; wymóg obsługi synchronizacji i konfliktów | Serwer emitenta i panel emitenta |
| D4 | Konfigurowalne limity wartości monety i salda portfela; techniczne limity paczki i grafu | Ograniczenie wartości pojedynczej monety, salda portfela i rozmiaru danych (nie globalny limit strat) | Moneta z dowodem przekraczającym limity techniczne wymaga odświeżenia online |
| D5 | Certyfikaty portfeli, podpisane oferty i `owner_wallet_id` z `KeyBinding` w każdym wyjściu; rejestracja bez obowiązkowej weryfikacji tożsamości | Zamknięty krąg zarejestrowanych portfeli, jednoznaczne przypisanie monet do portfeli, audyt obiegu, nazwa odbiorcy na ekranie | `wallet_id` jawny dla uczestników otrzymujących DAG; korelacja to zamierzona cecha audytowa; blokada portfela nie identyfikuje osoby |
| D6 | Lista dozwolonych modeli w atestacji | Flagi systemowe są niewiarygodne; trwałość zużycia trzeba testować per model | Nowe modele wymagają testu i aktualizacji pakietu zaufania |
| D7 | Profil TEE dopuszczony obok StrongBox | Oba profile mogą atestować `[405]`; sprzętowy limit ma pierwszeństwo, StrongBox wygrywa przy równym poziomie | Każdy model i profil wymaga kwalifikacji (§6.1), do tego czasu wyniki są eksperymentalne; polityka może zawęzić do StrongBox |
| D8 | Nearby Connections zamiast własnego BLE GATT + Noise | Szyfrowanie, podział danych i porównanie tokenu bez własnej implementacji | Zależność od Google Play services, brak wsparcia na urządzeniach bez tej usługi; transport za wymiennym interfejsem, więc własny BLE, NFC lub Noise można dodać bez zmiany protokołu |
| D9 | Deterministyczny CBOR (RFC 8949) ze ścisłym profilem już w MVP | Standard z gotowymi bibliotekami; bez projektowania własnego formatu na hackathon | Trzeba potwierdzić, że biblioteki egzekwują profil; dodatkowa kontrola przez ponowne kodowanie |
| D10 | Brak usług w tle; odwołania wędrują przy płatnościach | Oszczędność baterii, ograniczenia Androida | Odwołania docierają z opóźnieniem zależnym od ruchu |
| D11 | Preferencja sprzętowego limitu; dopuszczony programowy fallback | Większa zgodność urządzeń; programowy limit nie chroni przed rollbackiem | Tylko demonstracyjne OTC-TEST; pozostałe wymagania atestacji bez zmian, jawne ryzyko double spending |
| D12 | Tylko Android w MVP | iOS nie udostępnia kluczy z limitem użyć; emulacja karty wymaga uprawnienia Apple | iOS w planach rozwoju (§23) |
| D13 | Brak limitu przeskoków i wygasania środków; ostrzeżenie zamiast blokady przy przestarzałym pakiecie zaufania | Ciągłość działania w długotrwałym kryzysie | Świadomie zwiększone ryzyko strat przy kompromitacji sprzętu |
| D14 | Reszta dostępna po podpisie i atomowym zapisie, bez czekania na ACK; brak automatycznego odtwarzania środków | ACK potwierdza tylko dostarczenie; odtwarzanie po czasie powielałoby wartość | Niedostarczona płatność i utracony podpis to w MVP trwała strata nadawcy |
| D15 | Stopniowana reakcja na konflikt: automatycznie kwarantanna i blokada portfela, wycofanie lub odwołanie modelu, profilu lub certyfikatu tylko decyzją emitenta | Pojedynczy konflikt nie uderza w uczciwe portfele tego samego modelu | Do decyzji emitenta złamany model może dalej wydawać istniejące monety offline |
| D16 | `WalletCert` bez daty ważności, ważny do odwołania | Bez odrzucania portfeli wyłącznie z powodu upływu czasu w długotrwałym kryzysie | Opóźnione odwołanie skompromitowanego klucza w izolacji offline; rotacja online (P2) |
| D17 | Transakcje wielowejściowe w MVP (do `max_inputs`), najwyżej dwa wyjścia | Płatność kwotą większą niż pojedyncza moneta | Nieatomowe podpisywanie wielu kluczy: możliwa utrata części środków po awarii; większe dowody |
| D18 | Systemowa autoryzacja użytkownika przy każdym podpisie kluczem monety | Ochrona przed nieautoryzowanym wydaniem z cudzego telefonu | Wyłączenie blokady ekranu unieważnia klucze (utrata środków); kilka potwierdzeń przy wielu wejściach; wymaga kwalifikacji razem z `[405] = 1` |
| D19 | Emisje i transakcje wiążą `policy_hash` podpisanej polityki; reguła przejściowa dla monet ponad nowy limit | Zmiana limitów bez wstecznego unieważniania wartości; praca odizolowanych telefonów | Paczki przenoszą historyczne polityki; wersja nie dowodzi daty transakcji |
| D20 | Stały, przypięty klucz emitenta bez rotacji w MVP | Telefon, który pominął wersje pakietu, nadal go zweryfikuje; stare emisje pozostają ważne | Kompromitacja klucza emitenta wymaga ponownego przypięcia klucza w portfelach; rotacja w P2 |
| D21 | Eksperymentalny profil ważności atestacji: daty sprawdzane dla nowych kluczy i emisji, nie dla dowodów historycznych | Wygaśnięcie certyfikatu (np. z RKP) nie unieważnia uczciwych monet | Wyciek klucza z wygasłego certyfikatu pozwala fałszować historię do czasu odwołania |
| D22 | Pełne dowody przed `READY`, podpisy po nim | Odbiorca odrzuca niepoprawną płatność, zanim płacący zużyje klucze | Większy `PAYMENT_PREPARE`; optymalizacja przez cache w P2 |
| D23 | Trwały podpisany READY, rezerwacja limitu i atomowa kontrola przy akceptacji | Restart i równoległe wpływy nie powodują podwójnego kredytowania ani przekroczenia limitu | Czasowa rezerwacja zasobów, brak bezwarunkowej gwarancji dostarczenia po zmianie stanu |
| D24 | Obustronny SESSION_AUTH, RESUME i pełny PAYMENT_REPLAY | Odtworzenie oryginalnego transferu bez zużywania kolejnego klucza | Zachowanie oryginalnego dowodu, receipt i klucza odbioru; utrata danych pozostaje ryzykiem |
| D25 | Serializowany rejestr emitenta: dowody przed kwalifikacją, wynik atomowy | Konflikty pozostają widoczne nawet przy odwołanym lub niekwalifikowanym celu; brak podwójnej emisji | Niższa współbieżność MVP; ostatecznie zablokowany wniosek nie przywraca środków |

---

## 21. Plan implementacji i scenariusz demo

```text
app/
  wallet/           # UI i przypadki użycia
  protocol/         # modele, kodowanie CBOR, identyfikatory
  crypto/           # Keystore, ECDSA, hash
  attestation/      # X.509, ASN.1, polityka zaufania
  proof/            # walidacja DAG i limitów
  storage/          # SQLite, outbox/inbox, kolejka rozliczeń
  transport/        # interfejs transportu + implementacja Nearby Connections
  settlement/       # klient rozliczeń i pakietu zaufania
backend/            # serwer emitenta i rozliczeń (NestJS)
dashboard/          # panel emitenta
tools/hw-check/     # aplikacja testu sprzętu
tests/
mechanism.md
```

Kolejność prac wynika z priorytetów zadań (§21.1): najpierw P0, potem P1. P2 nie blokuje ukończenia prototypu.

1. **Test sprzętu i kwalifikacja** (§6.1, §6.2), także autoryzacji użytkownika razem z `[405] = 1`; do zakończenia wyniki są eksperymentalne.
2. **Rdzeń:** kodowanie CBOR (profil z §4.1), identyfikatory, wektory testowe, weryfikator atestacji, powiązań z portfelami, DAG i limitów.
3. **Emitent:** rejestracja portfela, emisja, pakiet zaufania z podpisaną polityką.
4. **Portfel:** import emisji, dobór monet, wiele wejść z resztą, stany i trwały zapis, autoryzacja użytkownika.
5. **Transport:** Nearby — HELLO, TRUST_SYNC, oferta, prepare, podpisy, dostarczenie, ACK, resume.
6. **Rozliczenie (P1):** raport, rejestr wydań, wykup, odświeżenie, konflikty, odwołania, panel z historią obiegu.
7. **Interfejs (P1)** według §18.

**Scenariusz demo (ok. 3 minuty z 5 minut prezentacji).** Kroki 1–7 to priorytet demo; krok 8 pokazujemy, jeśli zdążymy.

1. Emitent rejestruje portfele A, B i C, emituje A 100,00 (panel: „emisja 100”).
2. Tryb samolotowy na wszystkich telefonach.
3. A płaci B 30,00: porównanie kodu, potwierdzenie biometrią lub PIN-em, reszta 70,00.
4. B płaci C 30,00 otrzymanymi środkami — offline.
5. A wydaje resztę: płaci C 50,00 z reszty 70,00 — offline.
6. **Atak:** przywrócenie kopii danych aplikacji A; aplikacja pokazuje 100,00, ale próba płatności kończy się odmową sprzętu (drugi podpis).
7. Powrót sieci: A, B i C rozliczają się; panel pokazuje historię obiegu monet i ich przypisanie do portfeli, a C może wykupić 80,00.
8. **Druga linia obrony:** w sieci `MOCK` (klucze programowe, osobny `network_id`) pokazujemy wymuszone podwójne wydanie — rozliczenie wykrywa konflikt, panel wyświetla alert z dowodem, portfel zostaje zablokowany, a nowy pakiet zaufania z blokadą i kwarantanną trafia offline do kolejnego telefonu przy płatności.

Jeśli kwalifikacja sprzętu się nie powiedzie, demo jest oznaczone jako eksperymentalne albo prowadzone w odrębnej sieci `MOCK` — bez deklaracji pełnego bezpieczeństwa finansowego.

Zapas: nagranie wideo całego scenariusza na wypadek problemów z łącznością radiową na scenie.

### 21.1 Zadania

Zadania mają priorytety: **P0** — fundament, **P1** — kompletny demonstracyjny MVP, **P2** — dalszy rozwój. P0 i P1 to docelowy zakres MVP; P2 nie blokuje ukończenia prototypu. Każde zadanie P0 i P1 ma zakres, odpowiednie sekcje i warunek ukończenia.

#### P0 — fundament

- [ ] **Z1. Dokumentacja: `mechanism.md` v0.2 i nowy `README.md`** (issue #1)
  - Specyfikacja v0.2 i nowy `README.md` w repozytorium, uzupełnione wszystkie `[UZUPEŁNIJ]`.
  - *Gotowe, gdy:* oba pliki są w `main`, diagramy Mermaid renderują się na GitHubie, w dokumentacji nie ma placeholderów.
- [ ] **Z2. Kwalifikacja sprzętu** (§6.1, §6.2)
  - Dla każdego modelu i profilu (StrongBox, TEE): `[405] = 1` w hardwareEnforced, restart po zużyciu klucza, odtworzenie stanu i keybloba, równoległe podpisy, autoryzacja użytkownika przy każdym użyciu razem z `[405] = 1` (także kolejne klucze transakcji wielowejściowej i anulowanie autoryzacji); uzupełnienie danych Samsunga; pomiary: atestacja offline (seria ≥ 50 kluczy), pojemność kluczy, czasy.
  - *Gotowe, gdy:* tabela w §6.2 jest kompletna, a każdy model i profil ma status kwalifikacji (zakwalifikowany, eksperymentalny lub odrzucony).
- [ ] **Z3. Jednorazowe klucze monet i atestacja** (§6.3, §6.4)
  - Generowanie kluczy z `setMaxUsageCount(1)` i autoryzacją użytkownika, `setDevicePropertiesAttestationIncluded(true)`; weryfikator atestacji: przypięty korzeń, `[405]`, marka i model z hardwareEnforced, profile, tryby nowego klucza i dowodu historycznego, `new_keys`, pełne odwołania certyfikatów i modeli z profilem, profil ważności certyfikatów z §6.4.
  - *Gotowe, gdy:* klucz programowy, bez poprawnego pojedynczego `[405] = 1` lub z modelu spoza listy jest odrzucany; sprzętowy klucz z `[405]` w softwareEnforced jest akceptowany jako fallback; model wycofany dla nowych kluczy nie przyjmuje nowych wyjść, ale jego historyczne dowody przechodzą; pełne odwołanie odrzuca także historię; drugi podpis po zużyciu klucza nie powstaje; nowy klucz z wygasłym certyfikatem jest odrzucany, a dowód historyczny z certyfikatem, który wygasł później, przechodzi.
- [ ] **Z4. Kodowanie: deterministyczny CBOR** (§4.1)
  - Profil z §4.1 w Kotlinie (aplikacja) i TypeScripcie (serwer) na wybranych bibliotekach, kontrola przez ponowne kodowanie, separatory domen, wspólne wektory testowe bajtów CBOR i identyfikatorów, podpisy referencyjne, wektory pozytywne i negatywne.
  - *Gotowe, gdy:* bajty CBOR i identyfikatory liczone w aplikacji i na serwerze są identyczne dla wektorów testowych, podpisy z każdej implementacji weryfikują się w drugiej, a oba dekodery odrzucają wszystkie wektory negatywne.
- [ ] **Z5. Portfele, emisja i oferty** (§5, §7, §8.1)
  - Rejestracja z dowodem posiadania klucza portfela i pseudonimem (bez danych osobowych), `WalletCert` bez daty ważności, emisja z `owner_wallet_id`, `KeyBinding` i `policy_hash`, idempotentny import emisji; oferta i `KeyBinding` podpisane kluczem portfela; `ACK` i `RESUME` podpisane kluczem portfela (nigdy kluczem monety).
  - *Gotowe, gdy:* rejestracja bez poprawnego podpisu challenge jest odrzucana; emisja dla klucza bez ważnego powiązania z portfelem jest odrzucana; ponowny import emisji nie zwiększa salda; płacący widzi pseudonim odbiorcy z certyfikatu, a oferta bez ważnego, nieodwołanego certyfikatu jest odrzucana.
- [ ] **Z6. Walidacja DAG, limitów i powiązań z portfelami** (§9, §13)
  - Weryfikator z §9: pełny DAG do emisji, `spentBy`, sumy, `owner_wallet_id` i `KeyBinding` każdego wyjścia, limity finansowe według podpisanej polityki węzła, reguła przejściowa, limity techniczne i `hold_max` według bieżącej polityki, ostrzeżenie po `trust_max_age`.
  - *Gotowe, gdy:* testy odrzucają przypisanie monety do cudzego portfela, resztę na portfel inny niż płacący, przekroczenie limitów wartości, salda i limitów technicznych oraz niepełny lub cykliczny DAG; wyjście historyczne zgodne ze swoją polityką przechodzi po zaostrzeniu limitów; podstawienie certyfikatu, `proof_id` lub kontekstu w powiązaniu albo w ofercie jest odrzucane.
- [ ] **Z7. Płatność wielowejściowa i reszta niezależna od ACK** (§8.2, §8.3)
  - Pełne dowody i rozmiar z rezerwą na podpisy przed `READY`, trwałe przygotowanie, rezerwacja salda i atomowa ponowna kontrola stanu; podpisy dopiero po nim; automatyczny dobór monet, do `max_inputs` unikalnych, posortowanych wejść jednego portfela, najwyżej dwa wyjścia, rezerwacja wszystkich wejść przed podpisem, zapis każdego podpisu, reszta dostępna po atomowym zapisie; pomiar rozmiaru paczki i czasu weryfikacji przy wielu wejściach.
  - *Gotowe, gdy:* płatność 80,00 z monet 20,00 + 30,00 + 50,00 daje 80,00 dla odbiorcy i 20,00 reszty; brak podpisu jednego wejścia lub duplikat wejścia jest odrzucany; po utracie ACK reszta przechodzi kolejny transfer offline; niepoprawne wejście lub za duży dowód jest odrzucany przed `READY`, zanim zużyty zostanie jakikolwiek klucz.
- [ ] **Z8. Transport: Nearby Connections** (§8.1, §15)
  - Moduł za interfejsem transportu niezależnym od protokołu monet i weryfikatora; implementacja Nearby: `P2P_POINT_TO_POINT`, rozgłaszanie przez odbiorcę, obowiązkowe porównanie tokenu na obu ekranach, `session_id` z tokenem, payloady bytes / stream, uprawnienia Androida 12+ i 13+.
  - *Gotowe, gdy:* pełna płatność `HELLO` → `ACK` działa w trybie samolotowym z włączonym Bluetooth i Wi-Fi; połączenia nie da się zaakceptować bez porównania tokenu; protokół i weryfikator nie korzystają bezpośrednio z API Nearby.
- [ ] **Z9. Trwały zapis, retransmisja i stany awarii** (§14, §16)
  - Intent, outbox, inbox, trwałe przygotowania, podpisane READY, SESSION_AUTH, dwa przypadki RESUME i pełny PAYMENT_REPLAY, stany z §14 dla każdego wejścia, retransmisja identycznych podpisanych danych, `UNCERTAIN` i `LOST` bez przywracania salda.
  - *Gotowe, gdy:* awaria w każdym stanie, także po części podpisów transakcji wielowejściowej, daje zachowanie z §14; brak ACK, upływ czasu ani brak zgłoszenia przez odbiorcę nie przywracają salda; retransmisja nie zalicza płatności drugi raz; odbiór przy polityce v1, utrata ACK, `TRUST_SYNC` v2 i wznowienie dają ACK w bieżącej sesji bez dodatkowego kredytu.
- [ ] **Z10. Autoryzacja użytkownika przy podpisie** (§6.3, §8.3)
  - `BiometricPrompt` z `CryptoObject` przed każdym podpisem kluczem monety (biometria lub PIN), kwota i odbiorca w oknie autoryzacji, niezmienny intent po potwierdzeniu, wymóg bezpiecznej blokady ekranu i ostrzeżenie o unieważnieniu kluczy.
  - *Gotowe, gdy:* podpis bez autoryzacji nie powstaje; anulowanie autoryzacji daje stan zgodny z wynikiem kwalifikacji (§14); urządzenie bez wymaganej kombinacji nie przechodzi po cichu na słabszy profil.

#### P1 — kompletny demonstracyjny MVP

- [ ] **Z11. Rozliczenie po odzyskaniu sieci i wykrywanie konfliktów** (§11)
  - Endpoint `SettlementReport` w `backend/`, walidacja grafu, rejestr `coin_id → tx_id`, przypisanie monet do portfeli, idempotencja, kwarantanna, dowód konfliktu, stopniowana reakcja (automatycznie kwarantanna i blokada portfela); rozdzielenie walidacji dowodu, kwalifikacji do wypłaty i zapisu konfliktów, serializacja zapisów wejść, `conflict_spends`, upload raportu w częściach.
  - *Gotowe, gdy:* ponowne wysłanie raportu nie zmienia stanu; dwa wydania tej samej monety tworzą konflikt z dowodem, kwarantanną potomków i blokadą portfela, a model i certyfikat pośredni pozostają nieodwołane do decyzji emitenta; kolejna gałąź po pierwszym odwołaniu, raport z już znanym konfliktem i raport od odwołanego portfela są zapisywane jako dowód, bez wypłaty dla zablokowanego portfela.
- [ ] **Z12. Pakiet zaufania, `TRUST_SYNC` i wersje polityki** (§12, §13)
  - Struktura `TrustPackage` z `SignedPolicy`, podpis weryfikowany przypiętym kluczem emitenta (bez rotacji w MVP), `network_id`, monotoniczna wersja, `max_trust_bytes`, wymiana w `HELLO`, atomowy zapis przed walidacją płatności, cache historycznych polityk.
  - *Gotowe, gdy:* odwołanie wydane przez serwer dociera offline do telefonu C przez płatność z telefonem B; pakiet podpisany innym kluczem niż przypięty, z obcej sieci, starszy lub za duży jest odrzucany; aktualizacja polityki nie unieważnia wcześniejszych wyjść, a dwa odizolowane telefony płacą według ostatniej znanej polityki.
- [ ] **Z13. Wykup i odświeżenie monet** (§11)
  - `RedeemBody`, `RefreshBody` z `KeyBinding`, podpis kluczem monety, dowód wydania niezależny od aktualnej kwalifikacji celu; serializowane atomowe rozliczenie, uwierzytelnione wyniki po `redeem_id` / `refresh_id`, pełne odwołania i kwarantanna przodków, zachowanie wartości i portfela przy REFRESH, `coin_id → refresh_id → mint_id`, trwały intent i ponowienia.
  - *Gotowe, gdy:* wykup monety wydanej wcześniej offline daje konflikt; ponowienie wykupu lub odświeżenia zwraca zapisany wynik bez ponownej wypłaty lub emisji; konflikt ujawniony po odświeżeniu obejmuje kwarantanną nową emisję; równoległe wnioski dla tej samej monety dają jeden wynik; potomek w kwarantannie bez własnego konfliktu nie jest wypłacany ani odświeżany; odświeżenie monety ponad nowy limit daje emisję `REFRESH`, którą odbiorcy przyjmują i można dalej wydać; monetę z dowodem ponad limit P2P odświeża upload w częściach.
- [ ] **Z14. Panel emitenta z audytowalną historią** (§11, §18)
  - Emisja, monety w obiegu, wykupione, konflikty, odwołania, wersja pakietu zaufania i polityki, pełna historia obiegu monety i jej przypisanie do portfeli, decyzja o wycofaniu lub odwołaniu modelu, profilu lub certyfikatu ze skalą (emisje i monety w obiegu na modelu i profilu).
  - *Gotowe, gdy:* panel pokazuje historię obiegu każdej rozliczonej monety; demo pokazuje konflikt z sieci `MOCK` jako alert z dowodem; odwołanie modelu wymaga osobnej decyzji w panelu.
- [ ] **Z15. Sieć `MOCK` do demonstracji konfliktu** (§6.1, §21)
  - Osobny `network_id`, klucze programowe, wymuszone podwójne wydanie.
  - *Gotowe, gdy:* `MOCK` nigdy nie jest akceptowany w sieci produkcyjnej demo, a rozliczenie `MOCK` wykrywa konflikt.
- [ ] **Z16. Interfejs według §18**
  - Ekrany Start, Zapłać, Odbierz, Rozlicz; wysoki kontrast, ciemny motyw, maks. 3 kroki do zapłaty plus autoryzacja systemowa, stan opisany słowem i kolorem.
  - *Gotowe, gdy:* osoba spoza zespołu wykonuje płatność bez instrukcji.

#### P2 — dalszy rozwój (nie blokuje prototypu)

- [ ] Optymalizacja historii: cache zweryfikowanych dowodów, przesyłanie brakujących elementów, kompresja z limitem po dekompresji, punkty kontrolne — po pomiarach z Z7 (§13).
- [ ] Bezpieczne odzyskiwanie środków (§14, §23).
- [ ] Rotacja klucza i certyfikatu portfela online (§7).
- [ ] Produkcyjna polityka ważności certyfikatów atestacji z zaufanym czasem historycznym (§6.4, §23).
- [ ] Rotacja klucza emitenta: łańcuch przejść lub klucz nadrzędny, archiwalne klucze walidacji; test synchronizacji v1 → v3 bez Internetu i walidacji starej emisji po rotacji (§12).
- [ ] Alternatywne transporty: własny BLE, NFC, Noise (§15).
- [ ] iOS (§23).
- [ ] Szersza kwalifikacja urządzeń (§6.1).
- [ ] Formalna weryfikacja (TLA+/PlusCal) i niezależny audyt.

---

## 22. Kryteria akceptacji

MVP jest ukończony, gdy spełnia kryteria P0 i P1.

**P0:**

- [ ] Pełna płatność działa na dwóch zgodnych telefonach w trybie samolotowym z włączonym Bluetooth i Wi-Fi; połączenia nie da się zaakceptować bez porównania tokenu.
- [ ] Podpis kluczem monety wymaga systemowej autoryzacji użytkownika; brak wymaganej kombinacji profilu i autoryzacji nie prowadzi po cichu do słabszego profilu.
- [ ] Certyfikat potwierdza sprzętowe właściwości klucza i model z listy dozwolonych.
- [ ] Drugi różny podpis po wykorzystaniu klucza nie powstaje.
- [ ] Wyścig równoległych operacji nie daje dwóch ważnych podpisów.
- [ ] Restart i przywrócenie bazy nie przywracają zdolności wydania.
- [ ] Odtworzenie keybloba i pełnego stanu przetestowane na urządzeniu testowym; sam backup aplikacji nie wystarcza do deklaracji pełnej ochrony przed rollbackiem.
- [ ] Odrzucane są klucze programowe, sfałszowane łańcuchy, błędny challenge, modele spoza listy, odwołane certyfikaty i portfele; model wycofany dla nowych kluczy jest odrzucany tylko dla nowych wyjść, a historyczne dowody z niego przechodzą.
- [ ] Odrzucane są zmienione kwoty, powtórzone wejścia, przepełnienia, niepełny lub cykliczny DAG, brak podpisu, obca sieć, przekroczony limit wartości monety lub salda portfela, przekroczone limity techniczne paczki i grafu, moneta przypisana do cudzego portfela i reszta na portfel inny niż płacący.
- [ ] Replay nie zwiększa salda; ACK nie zużywa klucza monety; ponowienie po utracie ACK i aktualizacji polityki daje ACK w bieżącej sesji bez ponownego zaliczenia.
- [ ] Niepoprawne wejście lub za duży dowód (w tym maksymalny narzut przyszłych podpisów) jest odrzucany przed `READY`, zanim zużyty zostanie jakikolwiek klucz; duże PREPARE/REPLAY są przesyłane strumieniowo.
- [ ] Dwie równoległe płatności po 80 przy saldzie 400 i limicie 500 nie mogą obie zostać przyjęte; powtórzone PREPARE nie zwiększa rezerwacji. Po zmianie stanu/odwołaniu między READY a zapisem nie dochodzi do niepoprawnego kredytowania; zwolnienie rezerwacji nie odtwarza środków A.
- [ ] Restart B po READY, ale przed inbox: RESUME → NEED_PACKAGE → pełny PAYMENT_REPLAY odtwarza transfer z pierwotną ofertą, nawet w nowej sesji, bez drugiego podpisu monety. Utrata rezerwacji wymaga ponownej kontroli miejsca. Zmiana polityki po READY nie zmienia podpisanego body; bieżące odwołania i limity nadal obowiązują.
- [ ] Podstawienie WalletCert bez podpisu SESSION_AUTH, powtórzenie podpisu ze starej sesji, zły portfel, zmieniony READY/RESUME, oferta lub coin_id są odrzucane. Dwa równoległe dostarczenia tego samego tx_id dają jeden inbox i jedno UTXO.
- [ ] Wektory testowe: identyczne bajty CBOR i identyfikatory w Kotlinie i TypeScripcie, wzajemna weryfikacja podpisów.
- [ ] Nowy klucz z wygasłym certyfikatem atestacji jest odrzucany, a dowód historyczny z certyfikatem, który wygasł po utworzeniu wyjścia, przechodzi.
- [ ] Podział 100 na 30 + 70 i kolejny transfer offline działają; płatność 80,00 z monet 20,00 + 30,00 + 50,00 działa.
- [ ] Reszta jest dostępna po podpisie i atomowym zapisie, bez ACK; po utracie ACK reszta przechodzi kolejny transfer offline, a płatność jest ponawiana identyczną paczką.
- [ ] Brak ACK, upływ czasu ani brak zgłoszenia przez odbiorcę nie przywracają salda nadawcy.
- [ ] Moneta bez limitu przeskoków i bez daty ważności przechodzi kolejne przekazania offline, dopóki jej dowód mieści się w limitach technicznych.
- [ ] Awarie w każdym stanie dają przewidywalne zachowanie; UNCERTAIN jest raportowany; częściowa awaria transakcji wielowejściowej nie odblokowuje wejść o niepewnym stanie.
- [ ] Brak podpisu emitenta uniemożliwia utworzenie ważnej wartości.
- [ ] Nieudana kwalifikacja urządzenia wyłącza tryb bezpieczny; MOCK ma oddzielny `network_id`.
- [ ] Każdy model i profil na liście dozwolonych przeszedł kwalifikację z §6.1 albo jest oznaczony jako eksperymentalny.

**P1:**

- [ ] Rozliczenie po odzyskaniu sieci jest idempotentne; wykup działa; ponowienie wykupu lub odświeżenia nie powoduje ponownej wypłaty ani emisji; konflikt w sieci MOCK jest wykrywany i skutkuje kwarantanną spornych monet z potomkami i blokadą portfela, bez automatycznego odwołania modelu ani certyfikatu pośredniego.
- [ ] Rozliczenie zapisuje jako dowód kolejną gałąź po pierwszym odwołaniu, raport z już znanym konfliktem i raport od odwołanego portfela, bez wypłaty dla zablokowanego portfela; potomek w kwarantannie nie jest wypłacany ani odświeżany.
- [ ] Odświeżenie monety ponad nowy limit daje emisję `REFRESH`, którą odbiorcy przyjmują; monetę z dowodem ponad limit P2P można odświeżyć przez upload w częściach.
- [ ] Poprawny podpis Refresh z wygasłym/odwołanym certyfikatem celu zapisuje wydanie i ewentualny konflikt, ale nie emituje monety; pełne odwołanie certyfikatu/modelu przodka, także przez REFRESH, blokuje wykup/odświeżenie bez utraty dowodu.
- [ ] Równoległe identyczne żądania wykupu/REFRESH po utracie odpowiedzi zwracają jeden utrwalony wynik; obcy portfel nie może odczytać wyniku przez podstawienie ID. Dwa różne podpisane wnioski w jednym raporcie nie powodują wypłaty; konflikt po zrealizowanym REFRESH obejmuje potomków, a retry nie tworzy nowej emisji.
- [ ] Emitent po rozliczeniu przypisuje każdą monetę do portfela i pokazuje pełną historię jej obiegu.
- [ ] Nowszy pakiet zaufania przechodzi offline przy płatności i jest stosowany przed walidacją tej płatności; pakiet podpisany innym kluczem niż przypięty klucz emitenta, z obcej sieci, starszy lub większy niż `max_trust_bytes` jest odrzucany.
- [ ] Przestarzały pakiet zaufania wyświetla ostrzeżenie, ale nie blokuje płatności; odwołania z posiadanego pakietu nadal obowiązują.
- [ ] Aktualizacja polityki nie unieważnia wcześniej poprawnych wyjść; monetę większą niż nowy limit da się wydać i podzielić; dwa odizolowane telefony płacą według ostatniej znanej polityki, a rozliczenie przyjmuje ich transakcje.

---

## 23. Otwarte problemy, iOS i aspekty prawne

| Obszar | Status |
|---|---|
| Trwałość zużycia klucza przy odtworzeniu keybloba | Krytyczne założenie do zweryfikowania per model |
| Wyścigi i restart w trakcie podpisu | Do przetestowania |
| Generowanie atestacji offline (RKP) | Do przetestowania seriami w trybie samolotowym |
| Pojemność bezpiecznej pamięci na niewykorzystane klucze | Do zmierzenia |
| Atomowe zużycie klucza i zapis podpisu | Brak gwarancji publicznego API |
| Bezpieczne odzyskiwanie środków | Poza MVP: utrata podpisu, niedostarczona płatność i utrata telefonu nie przywracają salda; automatyczne odtwarzanie groziłoby powieleniem wartości |
| Odpowiedzialność finansowa i rekompensaty | Poza protokołem i MVP; decyzja emitenta w przyszłym wdrożeniu |
| Ważność certyfikatów atestacji X.509 | MVP: eksperymentalny profil z §6.4 (dowody historyczne bez sprawdzania dat); docelowo zaufany czas historyczny, np. znaczniki czasu lub punkty kontrolne emitenta |
| Rotacja klucza emitenta | MVP: stały przypięty klucz; P2: łańcuch przejść lub klucz nadrzędny, archiwalne klucze walidacji |
| Autoryzacja użytkownika a trwałość kluczy | Wyłączenie blokady ekranu unieważnia klucze monet; zachowanie z `[405] = 1` i przy anulowaniu do potwierdzenia w kwalifikacji |
| Nieatomowe podpisywanie wielu wejść | Brak atomowości między kluczami; możliwa utrata części środków po awarii |
| Rotacja klucza portfela | Plan (P2): online, przez odświeżenie UTXO do nowego portfela |
| Urządzenia bez Google Play services | Nieobsługiwane w MVP (Nearby); wymagają innej implementacji interfejsu transportu (§15) |
| Rozrost historii (DAG) | Brak limitu przeskoków, a transakcje wielowejściowe łączą historie; dalsze wydawanie ograniczają limity techniczne (§13). W MVP deduplikacja po identyfikatorach; P2: cache, przesyłanie brakujących elementów, kompresja, punkty kontrolne; do zmierzenia: rozmiar i czas weryfikacji rzeczywistych paczek |
| Prywatność | Jawny DAG ujawnia kwoty i `wallet_id` (zamierzona audytowalność); anonimowość poza zakresem |
| Emisja i wymienialność | Testowy emitent; prawdziwe środki poza zakresem |
| Formalna weryfikacja | Niezrealizowana; zalecane TLA+/PlusCal i niezależny audyt |

**iOS (plan rozwoju, bez równoważnej gwarancji w MVP):** Secure Enclave zapewnia klucze nieeksportowalne, ale publiczne API nie oferuje kluczy z limitem użyć. Kandydat na zamiennik: licznik w asercjach App Attest — reguła ciągłości licznika w łańcuchu wydań portfela pozwalałaby wykryć rozwidlenie offline. Wymaga potwierdzenia, że licznik jest odporny na przywrócenie stanu. Emulacja karty NFC na iPhonie jest możliwa w EOG od iOS 17.4 po uzyskaniu uprawnienia HCE od Apple.

**Aspekty prawne (nie stanowią porady prawnej):** MVP operuje wyłącznie walutą testową. Docelowe wdrożenie w zamkniętym kręgu zarejestrowanych uczestników wymaga analizy pod kątem ustawy o usługach płatniczych, w tym wyłączenia dla instrumentów o ograniczonym zasięgu, oraz RODO, jeśli emitent opcjonalnie powiąże portfele z osobami; w MVP rejestr zawiera tylko `wallet_id`, klucz publiczny i pseudonim. Wydawanie wymienialnego pieniądza elektronicznego wymagałoby zezwolenia KNF.

---

## 24. Powiązane rozwiązania

| Rozwiązanie | Podobieństwo | Różnica względem OTC |
|---|---|---|
| UPI Lite X (Indie, NPCI) | Płatności NFC telefon–telefon bez Internetu, niskie limity | Portfel związany z bankiem; brak przekazywania dalej offline w modelu UTXO z atestacją |
| Offline e-CNY (Chiny) | Płatności offline NFC, limity kwoty i liczby transakcji | Portfele sprzętowe i infrastruktura banku centralnego |
| Cyfrowe euro offline (EBC, w przygotowaniu) | Płatności offline z wykorzystaniem bezpiecznego sprzętu telefonu | Wymaga dostępu do wbudowanego secure elementu lub eSIM; harmonogram wieloletni |
| Crunchfish Digital Cash | SDK płatności offline, kolejne płatności offline | Rozwiązanie komercyjne, zamknięte |
| G+D Filia Unplugged | Tokeny offline, kolejne płatności, karty i portfele sprzętowe | Oparte na dedykowanym sprzęcie |
| PayOff (ETH Zurich) | Płatności offline z ochroną przed awarią secure elementu i wykrywaniem oszustw | Projekt akademicki CBDC z naciskiem na prywatność |

OTC wyróżnia: wykorzystanie dostępnego dla każdej aplikacji mechanizmu kluczy z limitem użyć zamiast dostępu do secure elementu, atestacja jako dowód dla odbiorcy, przekazywanie wartości dalej offline oraz rozsyłanie odwołań przy okazji płatności.

---

## 25. Źródła techniczne

- [Android KeyGenParameterSpec.Builder](https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec.Builder) — `setMaxUsageCount`, StrongBox, challenge atestacji, właściwości urządzenia.
- [Android Key Attestation](https://developer.android.com/privacy-and-security/security-key-attestation) — walidacja łańcucha, korzenie, odwołania.
- [AOSP Key and ID attestation](https://source.android.com/docs/security/features/keystore/attestation) — schemat `AuthorizationList`.
- [Android Keystore](https://developer.android.com/privacy-and-security/keystore).
- [Nearby Connections](https://developers.google.com/nearby/connections/overview).
- [RFC 8949 — CBOR](https://www.rfc-editor.org/rfc/rfc8949) — deterministyczne kodowanie (§4.1).
- [NIST FIPS 186-5 — Digital Signature Standard](https://csrc.nist.gov/pubs/fips/186-5/final).
- [Noise Protocol Framework](https://noiseprotocol.org/noise.html) (transport docelowy).
- [PayOff: A Regulated CBDC with Private Offline Payments](https://arxiv.org/abs/2408.06956).
- [UPI Lite X — NPCI](https://www.npci.org.in/what-we-do/upi-lite/upi-lite-x/product-overview).
- [EBC — standardy dla offline'owego cyfrowego euro](https://www.ecb.europa.eu/press/intro/news/html/ecb.mipnews260818.en.html).
- [G+D Filia Unplugged](https://www.gi-de.com/en/currency-technology/digital-currency-ecosystem/offline-digital-payment).
- [Apple — HCE w EOG](https://developer.apple.com/support/hce-transactions-in-apps).

**Wniosek:** UnplugPay wykorzystuje sprzętowe ograniczenie jednorazowego podpisu jako lokalne źródło prawdy o możliwości wydania, a rozliczenie z wykrywaniem konfliktów, odwołania rozsyłane offline i limity ryzyka jako drugą i trzecią linię obrony. Nie jest gotowym, udowodnionym bezpiecznym systemem finansowym. W demonstracyjnej sieci OTC-TEST dopuszczamy programowo egzekwowany limit jednego użycia sprzętowego klucza, ale bez gwarancji zapobiegania double spending offline. Konflikty można wykryć dopiero po otrzymaniu obu historii; nie cofa to strat.


### Zasilanie portfela przez PayU Sandbox (PoC)

Operacja ISSUE w sieci TEST jest finansowana wyłącznie potwierdzonym zamówieniem testowym PayU, powiązanym z dokładnym portfelem, identyfikatorem i kwotą w groszach. Klient zapisuje identyfikator przed wysłaniem podpisanego żądania, a dane płatnicze podaje wyłącznie na hostowanej stronie testowej PayU. Przekierowanie przeglądarki nie jest dowodem zapłaty. Emitent weryfikuje powiadomienie na surowym JSON i pobiera zamówienie z API PayU przez OAuth; status COMPLETED, waluta PLN, POS, identyfikatory i kwota muszą być zgodne. Dopiero wtedy wydaje wyzwanie emisji dla tego doładowania. Walidacja klucza jednorazowego, atestacji, limitów i podpisu pozostaje obowiązkowa. W jednej transakcji SQLite zapisuje monetę, wynik emisji i zużycie doładowania. Ponowienie tego samego podpisanego wniosku odzyskuje wynik; nowe wyzwanie po wygaśnięciu starego nie tworzy dodatkowej płatności. Bezpłatna emisja pozostaje tylko w izolowanych testach MOCK bez konfiguracji PayU. Płatności offline nie zmieniają mechanizmu; wszystkie środki pozostają testowe. Brak obsługi prawdziwych wypłat i zwrotów.
