# OneTimeCash — mechanizm płatności P2P offline

**Projekt:** BHL2026 / Cherry Juice  
**Wersja:** 0.1 — specyfikacja koncepcyjna, proof of concept  
**Status:** niezaudytowany projekt badawczy; wyłącznie pieniądz demonstracyjny.

## 1. Cel i zakres

OneTimeCash (OTC) umożliwia projektowo przekazywanie cyfrowej wartości pomiędzy dwoma smartfonami bez Internetu, dodatkowego sprzętu, globalnego blockchaina i centralnej autoryzacji każdej płatności. Odbiorca może następnie wydać środki innej osobie offline. Kopiowanie aplikacji, bazy lub systemu nie powinno pozwolić na podwójne wydanie.

Kluczowa idea: każde niewydane wyjście transakcji (UTXO) jest związane z nieeksportowalnym sprzętowym kluczem ECDSA o budżecie jednego podpisu. Dane monet są kopiowalne, ale możliwość wydania nie jest kopiowalna przy spełnieniu założeń sprzętowych.

MVP: Android API 31+, BLE, opcjonalne NFC do rozpoczęcia sesji, jeden input, maksymalnie dwa outputy, waluta OTC-TEST. Kwoty w PLN w przykładach są ilustracyjne. Poza zakresem: prawdziwe PLN, bankowe rozliczenia, anonimowość, iOS z równoważną gwarancją, niezawodne odzyskiwanie utraconych środków oraz bezterminowa praca bez odświeżania zaufania.

## 2. Architektura i granice zaufania

```mermaid
flowchart TB
    E["Emitent testowy"] -->|"Jednorazowa emisja"| WA
    T["Pakiet zaufania: issuer keys, CA, polityka, revocations"] --> WA
    T --> WB
    subgraph A["Telefon A"]
        WA["Wallet engine"]
        DA["SQLite: UTXO, DAG, outbox"]
        HA["StrongBox / KeyMint"]
        WA <--> DA
        WA -->|"Jednorazowy podpis"| HA
    end
    subgraph B["Telefon B"]
        WB["Wallet engine"]
        DB["SQLite: UTXO, DAG, inbox"]
        HB["StrongBox / KeyMint"]
        WB <--> DB
        WB -->|"Generowanie klucza"| HB
    end
    WA <-->|"Uwierzytelniony BLE / transport lokalny"| WB
```

| Komponent | Odpowiedzialność |
|---|---|
| Wallet UI | Kwota, odbiorca, stan; nie jest źródłem prawdy |
| Wallet engine | Wybór monet, przygotowanie transferu, stany |
| Proof verifier | Walidacja emisji, całego DAG, podpisów i atestacji |
| Keystore adapter | Generowanie i użycie kluczy, bez eksportu SK |
| Trust store | Przypięte CA, klucze emitenta, polityka urządzeń |
| Storage | Dowody, UTXO, journal, outbox i inbox |
| Transport | Uwierzytelniona sesja, fragmentacja, retransmisja |

Emitent nie uczestniczy w zwykłych płatnościach. Zaufany emitent jest potrzebny do kontrolowania podaży. Jego uprawnienia można docelowo rozproszyć (np. podpis progowy), lecz nie jest to część MVP.

## 3. Model zagrożeń

Atakujący może modyfikować aplikację i zwykły OS, kopiować bazę i keybloby, przywracać snapshoty, klonować aplikację, manipulować BLE, generować fałszywe klucze i równolegle wywoływać podpisy.

Warunki gwarancji:

- Uczciwy odbiorca poprawnie weryfikuje pełną historię.
- Emitent i jego klucze nie są skompromitowane.
- Zaufane CA wystawiają poprawne atestacje.
- Sprzęt egzekwuje atomowy, nieodwracalny limit jednego podpisu również przy wyścigach, restarcie i odtworzeniu keybloba.
- Kryptografia zachowuje odporność na fałszowanie i kolizje.

Warunek sprzętowy jest hipotezą do potwierdzenia na konkretnych urządzeniach, nie gwarancją dla każdego Androida. Nie ufamy zwykłej bazie jako mechanizmowi antyrollback. Nie zapewniamy odporności na kompromitację StrongBox/CA, utratę telefonu, kradzież środków przez złośliwe UI, odmowę usługi, utratę podpisu podczas awarii ani aktualność odwołań certyfikatów bez synchronizacji. Całkowicie kopiowalne oprogramowanie bez sprzętu lub niezależnego stanu nie może zapobiegać double spending przy dwóch izolowanych telefonach.

## 4. Prymitywy i identyfikatory

| Element | Profil v1 |
|---|---|
| Podpis | ECDSA P-256 + SHA-256 |
| Klucz publiczny | DER SubjectPublicKeyInfo |
| Kodowanie | Deterministyczny CBOR, RFC 8949 |
| Hash | SHA-256 |
| Nonce | 32 bajty CSPRNG |
| Kwoty | Dodatnie liczby całkowite w jednostkach minimalnych |
| Transport | Sprawdzony protokół uwierzytelnionej sesji, np. Noise z OOB |
| Waluta | OTC-TEST |

C(x) oznacza deterministyczny CBOR, H oznacza SHA-256. Podpisy nie są częścią identyfikatora transakcji.

```text
mint_id    = H(C(["OTC/MINT/v1", mint_body]))
tx_id      = H(C(["OTC/TX/v1", tx_body]))
coin_id    = H(C(["OTC/OUT/v1", origin_id, output_index]))
key_id     = H(canonical_spki)
proof_id   = H(C(["OTC/ATTEST/v1", key_proof]))
mint_msg   = C(["OTC/MINT-SIGN/v1", mint_id])
spend_msg  = C(["OTC/SPEND/v1", tx_id, input_coin_id])
```

Android SHA256withECDSA otrzymuje bezpośrednio mint_msg lub spend_msg. Każdy podpis wydania obejmuje pełną transakcję i konkretne wejście. Odrzucać niekanoniczne kodowanie, duplikaty kluczy CBOR, błędne DER ECDSA, nieznane pola v1, przepełnienia i liczby zmiennoprzecinkowe. Weryfikować krzywą i zakres r,s; normalizować low-S przy tworzeniu podpisów i wymagać tej postaci przy walidacji.

## 5. Dane protokołu

Schemat logiczny (nie JSON na łączu):

```text
KeyProof {
  spki: bytes
  chain_der: array<bytes>
  challenge: bytes32
}
Output {
  amount: uint64
  owner_spki: bytes
  attestation_hash: bytes32
}
MintBody {
  version: 1
  network_id: bytes32
  currency: "OTC-TEST"
  issuer_id: bytes32
  serial: bytes32
  outputs: array<Output>
}
Mint {
  body: MintBody
  signature: bytes
}
TxBody {
  version: 1
  network_id: bytes32
  currency: "OTC-TEST"
  offer_id: bytes32
  nonce: bytes32
  inputs: array<bytes32>    // unique, sorted
  outputs: array<Output>   // ordered, index defines coin_id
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
  attestations: map<proof_id, KeyProof>
}
```

Własność i kwota wynikają z podpisanego dokumentu pochodzenia. Każde wejście wskazuje istniejące wyjście, a nie lokalne saldo. Każde wyjście powinno mieć świeży klucz. Odrzucamy ponowne użycie klucza w dostępnym grafie; globalnej świeżości nie można dowieść offline. Jeśli oszust przypisze ten sam klucz do różnych monet, podpis powiązany z konkretnym wejściem nie pozwoli wydać ich obydwu tym samym podpisem; może jednak zablokować własne środki. Identyczny coin_id wolno zaliczyć tylko raz.

## 6. Przygotowanie telefonu

Android API >= 31. Sprawdź dostępność StrongBox oraz FEATURE_KEYSTORE_SINGLE_USE_KEY lub FEATURE_KEYSTORE_LIMITED_USE_KEY. Flagi są wskazówką lokalną, nie dowodem dla odbiorcy.

Przykład generowania klucza w Kotlinie:

```kotlin
val generator = KeyPairGenerator.getInstance("EC", "AndroidKeyStore")
generator.initialize(
    KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
        .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
        .setDigests(KeyProperties.DIGEST_SHA256)
        .setIsStrongBoxBacked(true)
        .setMaxUsageCount(1)
        .setAttestationChallenge(challenge)
        .build()
)
val pair = generator.generateKeyPair()
val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
val chain = store.getCertificateChain(alias)
```

Jeżeli StrongBox jest niedostępny lub certyfikat nie spełnia polityki, odrzuć tryb secure. Nie stosuj programowego fallbacku. Klucz monety jest przeznaczony wyłącznie do podpisu wydania, nigdy do handshake, testu posiadania, ACK ani logowania.

### 6.1 Atestacja

```mermaid
flowchart TD
    A["SPKI i łańcuch X.509"] --> B{"Ścieżka do przypiętego root?"}
    B -->|Nie| X["Odrzuć"]
    B -->|Tak| C{"Atestacja wiąże SPKI?"}
    C -->|Nie| X
    C -->|Tak| D{"StrongBox, hardwareEnforced usageCountLimit = 1?"}
    D -->|Nie| X
    D -->|Tak| E{"GENERATED, SIGN, P-256, SHA-256, challenge?"}
    E -->|Nie| X
    E -->|Tak| F{"Polityka sprzętu i certyfikatów OK?"}
    F -->|Nie| X
    F -->|Tak| G["Akceptuj właściwości klucza"]
```

Weryfikator MUSI:

- Zweryfikować ścieżkę X.509 do lokalnego zaufanego root, nie ufać root z paczki.
- Poprawnie zinterpretować rozszerzenie Android Key Attestation OID 1.3.6.1.4.1.11129.2.1.17. Uwzględnić regułę pierwszego zaufanego wystąpienia rozszerzenia licząc od root; nie ufać dodatkowym certyfikatom dopisanym przez nadawcę.
- Wymagać atestacji i poziomu KeyMint zgodnego z polityką StrongBox, usageCountLimit [405] = 1 w hardwareEnforced, origin GENERATED, purpose SIGN oraz właściwej krzywej i digest.
- Weryfikować challenge oferty/aktualnej emisji; w historii sprawdzić kryptograficzne powiązanie dowodu z kluczem i podpisanym wyjściem.
- Sprawdzić politykę verified boot, deviceLocked, poziomu patchy oraz unieważnień.
- Potwierdzić trwałość zużycia po podpisie na dopuszczonym profilu sprzętowym. Tag rollbackResistance [303] sam nie dowodzi atomowego i nieodwracalnego zużycia; nie zakładać możliwości wymuszenia go publicznym API.
- Nie traktować atestacji przy generowaniu jako dowodu aktualnego stanu systemu albo dostępnego budżetu podpisów.

Pakiet zaufania jest przygotowany przed pracą offline; rotacja root CA, RKP i revocations wymagają polityki odświeżania. Brak świeżych danych uniemożliwia bezterminową gwarancję. Zegar niezaufanego OS nie jest niezależnym źródłem prawdy. Generowanie kluczy z atestacją w trybie samolotowym wymaga testów; RKP może wymagać wcześniejszego zaopatrzenia urządzenia w certyfikaty. Osobny profil puli przygotowanych kluczy byłby możliwy, lecz v1 nie akceptuje niepasującego challenge.

## 7. Emisja

```mermaid
sequenceDiagram
    participant E as Emitent
    participant A as Portfel A
    participant H as StrongBox A
    E->>A: Challenge emisji + kwota + network_id
    A->>H: Generuj SK_A z limitem 1
    H-->>A: PK_A + certyfikaty
    A->>E: PK_A + KeyProof
    E->>E: Walidacja atestacji i autoryzacja emisji
    E-->>A: Mint 10000 + podpis emitenta
    A->>A: Weryfikacja i zapis UTXO M:0
    Note over A,H: SK_A pozostaje w telefonie
```

Emitent podpisuje całość mint_body, w tym sieć, serial, wartość, właściciela i hash atestacji. Klucz emisyjny nie znajduje się w aplikacji klienta. Emisja jest kontrolowana i idempotentna. Powtórny import identycznego Mint nie zwiększa salda. Przy prawdziwych pieniądzach konieczne byłyby pokrycie, wykup i odpowiedni model prawny; MVP tego nie zapewnia.

## 8. Płatność A → B: pełna sekwencja

A ma 100 zł, płaci B 30 zł i otrzymuje 70 zł reszty.

```mermaid
sequenceDiagram
    autonumber
    participant A as Portfel A
    participant HA as StrongBox A
    participant B as Portfel B
    participant HB as StrongBox B
    A->>B: HELLO + nonce_A
    B-->>A: HELLO + nonce_B
    Note over A,B: Uwierzytelniona sesja BLE, potwierdzenie SAS/QR/NFC
    B->>HB: Generuj SK_B, limit 1, challenge sesji
    HB-->>B: PK_B + KeyProof
    B-->>A: RECEIVER_OFFER: 30 zł, PK_B, proof
    A->>A: Sprawdź ofertę i atestację
    A->>HA: Generuj świeży SK_A2 dla reszty
    HA-->>A: PK_A2 + KeyProof
    A->>A: Zbuduj tx: 100 → 30 + 70
    A->>B: PAYMENT_PREPARE: body + dowody
    B->>B: Wstępna walidacja wejść i wyjść
    B-->>A: READY: tx_id
    A->>A: Zapisz intent i zarezerwuj wejście
    A->>HA: Podpisz spend_msg dla M:0
    HA-->>A: SIG_A; budżet SK_A = 0
    A->>A: Trwale zapisz podpis i outbox
    A->>B: PAYMENT_PACKAGE: tx + podpis + DAG
    B->>B: Pełna walidacja i atomowy zapis UTXO
    B-->>A: ACK: tx_id, coin_id, ACCEPTED
    A->>A: Zakończ transfer; udostępnij resztę
    Note over A,B: Brak Internetu i zewnętrznej autoryzacji
```

### 8.1 Handshake i oferta

HELLO negocjuje wspólną wersję i profil, bez downgrade do programowych kluczy. session_id = H(C(["OTC/SESSION/v1", nonce_A, nonce_B, channel_binding])). channel_binding pochodzi z uwierzytelnionego transportu. Użytkownicy potwierdzają sesję przez SAS lub QR/NFC; sam RSSI nie dowodzi bliskości.

B generuje świeży klucz po otrzymaniu nonce_A. challenge = H(C(["OTC/KEY/v1", network_id, session_id, role, nonce_A, nonce_B, slot])). role rozróżnia receiver/change, slot wskazuje numer generowanego klucza. Oferta zawiera session_id, network_id, kwotę, nonce oferty, owner_spki i KeyProof. offer_id = H(C(["OTC/OFFER/v1", offer_body])).

B zapisuje ofertę oraz mapowanie własnego klucza przed jej wysłaniem. A sprawdza dowód. Atestacja nie dowodzi, że klucz nie został już zużyty; złośliwy odbiorca może spalić własne środki.

### 8.2 Przygotowanie i podział

A tworzy nowy klucz dla reszty. TxBody obejmuje wszystkie wejścia, wyjścia, offer_id, nonce, network_id. B sprawdza całość przed podpisaniem i potwierdza tx_id w READY. READY nie stanowi płatności.

```mermaid
flowchart LR
    M["M:0 — 100 zł, PK_A"] --> T["T1 — podpis SK_A"]
    T --> B["T1:0 — 30 zł, PK_B"]
    T --> A["T1:1 — 70 zł, PK_A2"]
    B --> T2["T2 — podpis SK_B"]
    T2 --> C["T2:0 — 30 zł, PK_C"]
```

Suma wejść musi równać się sumie wyjść. Każde wyjście ma deterministyczny coin_id i własny klucz. W MVP jedno wejście, maks. dwa wyjścia. Rozszerzenie wielowejściowe wymaga podpisu dla każdego wejścia; bez wszystkich podpisów żadne wyjście nie jest ważne. Łączenie monet zwiększa ryzyko nieodwracalnej częściowej awarii.

### 8.3 Podpisanie i dostarczenie

A trwale zapisuje niezmienny intent przed podpisem. Keystore podpisuje spend_msg. Sprzęt nie kontroluje kwoty ani semantyki transakcji; robi to weryfikator odbiorcy. Jednorazowość jest egzekwowana sprzętowo.

B otrzymuje cały dowód, sprawdza go i atomowo zapisuje transakcję oraz własne UTXO. Dopiero wtedy odsyła ACK. ACK jest uwierzytelniony kluczem sesji lub oddzielnym kluczem komunikacyjnym — **nigdy SK_B monety**, bo zużyłby on budżet dalszego wydania.

Brak ACK nie cofa podpisu. MVP konserwatywnie odblokowuje resztę po ACK, a przy jego utracie ponawia dostarczenie. Finalność w sensie bezpieczeństwa podaży jest warunkowa po walidacji poprawnie podpisanej transakcji, nie zależy od ACK.

## 9. Walidacja po stronie odbiorcy

```mermaid
flowchart TD
    A["Paczka płatności"] --> B{"Format i sieć poprawne?"}
    B -->|Nie| X["Odrzuć"]
    B -->|Tak| C{"Pełny DAG, brak cykli?"}
    C -->|Nie| X
    C -->|Tak| D{"Emisja i atestacje poprawne?"}
    D -->|Nie| X
    D -->|Tak| E{"Podpisy wszystkich wejść i brak konfliktu?"}
    E -->|Nie| X
    E -->|Tak| F{"Suma wejść = suma wyjść?"}
    F -->|Nie| X
    F -->|Tak| G{"Output odpowiada lokalnej ofercie?"}
    G -->|Nie| X
    G -->|Tak| H["Atomowy zapis lub idempotentny replay"]
    H --> I["ACK"]
```

```text
verifyPayment(package, expectedOffer, localState, trustPolicy):
    boundedCanonicalDecode(package)
    require network, version, currency match policy
    require tx.offer_id == hashOffer(expectedOffer)
    resolve all referenced outputs from the proof graph
    topologically sort required ancestors; reject cycles/missing nodes
    recompute every mint_id, tx_id, coin_id and proof_id
    spentBy = map<coin_id, tx_id>()

    for node in topological order (each unique ID once):
        if Mint:
            require trusted issuer and valid signature
            require valid serial and currency
            require all outputs valid with attested owner keys
        else:
            require nonempty, unique, resolved inputs
            require exactly one valid witness per input
            for each input:
                require no different tx in spentBy[input]
                require ECDSA_verify(input.owner, spend_msg, witness)
                spentBy[input] = node.tx_id
            require checkedSum(inputs) == checkedSum(outputs)
            require outputs positive, bounded and attested
        require no duplicate IDs or conflicting node definitions

    require requested output matches local offer, amount and key
    check conflicts against verified local history
    if already accepted same tx_id: return previous ACK
    require requested output not already spent
    require local key reference exists (do not sign a challenge with it)
    atomically insert proof graph, UTXO and acceptance record
    return ACCEPTED
```

Należy weryfikować wszystkie potrzebne gałęzie historii aż do emisji, nie tylko ostatni transfer. Nie wolno sumować przodka i potomka jako odrębnych pieniędzy ani wielokrotnie liczyć współdzielonych przodków. Konflikt dwóch ważnych transakcji wydających to samo wejście oznacza naruszenie założenia sprzętowego lub kryptograficznego; kwarantanna, a nie arbitralny wybór zwycięzcy.

## 10. Dlaczego kopia telefonu nie tworzy pieniędzy?

```mermaid
flowchart TD
    S["A: 100 zł, SK_A z budżetem 1"] --> K["Kopia bazy przed wydaniem"]
    S --> T["Podpis transferu do B"]
    T --> B["B: 100 zł i nowy klucz"]
    T --> H["StrongBox A: budżet 0"]
    K --> R["Przywrócenie kopii: aplikacja widzi 100 zł"]
    R --> P["Próba nowego transferu do C"]
    H --> P
    P --> X["Sprzęt odmawia — brak ważnego podpisu"]
```

Szkic argumentu bezpieczeństwa:

1. Emisja tworzy określoną wartość.
2. Każde wyjście ma jednoznaczne podpisane pochodzenie.
3. Dwa różne poprawne wydania tego samego wejścia wymagają ważnych podpisów różnych tx_id dla tego samego coin_id i klucza.
4. To wymaga drugiego podpisu sprzętowego, fałszerstwa, kolizji hasha lub naruszenia innego założenia.
5. Replay identycznej transakcji tworzy identyczne coin_id, nie nowe pieniądze.
6. Przy zachowaniu wartości każdej transakcji podaż niewydanych wyjść nie może przekroczyć autoryzowanej emisji.

Nie jest to formalny dowód; konieczne są audyt parsera, atestacji, KeyMint i modelu awarii.

## 11. Awarie i maszyna stanów

```mermaid
stateDiagram-v2
    [*] --> AVAILABLE
    AVAILABLE --> PREPARED: trwały intent
    PREPARED --> AVAILABLE: anulowanie przed próbą podpisu
    PREPARED --> SIGNING: start operacji sprzętowej
    SIGNING --> SIGNED_PENDING: podpis zapisany
    SIGNING --> UNCERTAIN: crash lub nieznany rezultat
    SIGNED_PENDING --> SIGNED_PENDING: retry identycznej paczki
    SIGNED_PENDING --> DELIVERED: ACK
    UNCERTAIN --> SIGNED_PENDING: odzyskano dokładnie ten podpis
    UNCERTAIN --> LOST: brak bezpiecznego odzyskania
    DELIVERED --> [*]
    LOST --> [*]
```

| Awaria | Działanie |
|---|---|
| Przed SIGNING | Anulowanie przygotowania |
| Podpis zapisany, brak wysyłki | Retry z outbox |
| B odebrał, ale nie zapisał | Brak ACK, retransmisja |
| B zapisał, ACK zaginął | Idempotentny ACK bez ponownego kredytowania |
| Sprzęt zużył klucz, podpis nie został zapisany | UNCERTAIN; możliwa trwała utrata wartości |
| Część podpisów transakcji wielowejściowej | Nie uznawaj żadnego wyjścia, nie zmieniaj intent |
| Utrata telefonu lub klucza | Możliwa nieodwracalna utrata środków |

Publiczne API Androida nie zapewnia atomowej operacji „zużyj klucz i trwale zapisz podpis w outbox”. Journal ogranicza ryzyko, ale nie usuwa krytycznego okna. Po rozpoczęciu SIGNING nie wolno automatycznie odblokować wejścia na podstawie timeoutu, braku ACK lub odtworzonej bazy. Wznowienie przesyła identyczny podpisany dokument; nigdy nie tworzy nowego transferu do innego odbiorcy.

## 12. Komunikaty transportowe

| Typ | Kierunek | Zawartość |
|---|---|---|
| HELLO | A ↔ B | wersja, profil, nonce, sesja |
| RECEIVER_OFFER | B → A | session_id, kwota, offer nonce, SPKI, KeyProof |
| PAYMENT_PREPARE | A → B | tx_body, wstępne dowody, tx_id |
| READY | B → A | session_id, tx_id |
| PAYMENT_PACKAGE | A → B | podpisana transakcja, DAG, identyfikator wyjścia |
| ACK | B → A | tx_id, coin_id, ACCEPTED |
| RESUME | A ↔ B | tx_id, status dostarczenia |
| ERROR | A ↔ B | kod błędu, transfer ID |

Każdy komunikat związany z uwierzytelnioną sesją. Wznowienie w nowej sesji wymaga uwierzytelnienia odpowiedniej strony przez wcześniej zapisany oddzielny klucz komunikacyjny lub ponowne potwierdzenie OOB. Nie zmieniamy podpisanego tx_body i offer_id.

BLE GATT: central/peripheral, charakterystyki sterowania i danych, negocjacja MTU, numeracja fragmentów, limity, retransmisja. Nie projektować własnego szyfrowania. Wstępne limity do testów: 1 MiB paczka, 128 węzłów historii, 32 certyfikaty w jednym dowodzie, 1 input / 2 outputs. Nie przycinać historii bez bezpiecznego checkpointu.

## 13. Lokalna baza

```text
coins(coin_id PK, origin_id, output_index, amount, owner_key_id, status)
keys(key_id PK, alias UNIQUE, spki, attestation_hash, role)
proof_nodes(node_id PK, kind, canonical_body, witnesses)
attestations(attestation_hash PK, canonical_proof)
offers(offer_id PK, session_id, expected_amount, key_id, body, status)
transfers(tx_id PK, canonical_body, status, peer_ref)
transfer_inputs(tx_id, coin_id, witness, UNIQUE(tx_id, coin_id))
outbox(tx_id PK, signed_package, delivery_status)
inbox(tx_id PK, accepted_coin_id, ack)
```

Saldo dostępne to suma unikalnych własnych zweryfikowanych UTXO bez blokady, znanego wydania lub stanu niepewnego. Obecność aliasu nie dowodzi dostępnego budżetu podpisów. Po odtworzeniu bazy UI może pokazać błędne saldo, ale sprzęt ma odmówić drugiego podpisu. SQLite nie jest mechanizmem antyrollback. Historia ujawnia kwoty i powiązania; ograniczać logi, stosować szyfrowanie danych w spoczynku i nie eksportować SK.

## 14. Macierz bezpieczeństwa

| Atak | Obrona / ograniczenie |
|---|---|
| Zmiana kwoty/odbiorcy | Podpis całego tx_body |
| Fałszywa emisja | Przypięty klucz emitenta |
| Drugi transfer tej samej monety | Sprzętowy budżet jednego podpisu |
| Kopia systemu / keybloba | Warunkowa odporność sprzętowa, wymaga testów |
| Klon na inne urządzenie | Nieeksportowalny klucz |
| Fałszywy certyfikat / emulator | Walidacja CA, SPKI, challenge i polityki |
| Programowy limit użycia | Odrzucenie bez potwierdzenia hardwareEnforced |
| Replay | Deterministyczne IDs, deduplikacja |
| Powtórzone wejścia / przodkowie | Walidacja DAG, spentBy |
| MITM | Uwierzytelniona sesja OOB i związanie oferty |
| Root / zmodyfikowane UI | Nie rozmnaża wartości przy spełnieniu założeń; może spalić lub ukraść środki |
| Skompromitowany sprzęt/CA | Brak pełnej ochrony offline |
| Przerwanie transferu | Outbox, ryzyko utraty podpisu |
| Nadmierna historia / malformed CBOR | Limity i fuzzing |

## 15. Plan implementacji

```text
app/
  wallet/           # UI i use cases
  protocol/         # modele, CBOR, IDs
  crypto/           # Keystore, ECDSA, hash
  attestation/      # X.509, ASN.1, trust policy
  proof/            # walidacja DAG
  storage/          # SQLite, outbox/inbox
  transport/        # BLE i sesje
issuer-demo/        # narzędzie emisji testowej
tests/
mechanism.md
```

1. **Hardware spike (blokujący):** zidentyfikować dwa rzeczywiste telefony, potwierdzić sprzętowy limit, atestację, generowanie offline i brak drugiego podpisu.
2. **Core:** deterministyczne kodowanie, identyfikatory, test vectors, emisja i weryfikator.
3. **Wallet:** import, stany, jedno wejście i reszta.
4. **BLE:** handshake, oferta, prepare, podpis, dostarczenie, ACK i resume.
5. **Demo:** A dostaje 100, płaci B 30, B przekazuje 30 C, A ma 70; restore A nie pozwala wydać starego UTXO.
6. **Hardening:** crash injection, wyścigi, rollback, fuzzing, audyt i formalizacja.

### Kryteria akceptacji

- [ ] Dwa zgodne telefony działają z wyłączonym Internetem.
- [ ] Certyfikat potwierdza sprzętowe właściwości klucza.
- [ ] Drugi różny podpis po wykorzystaniu klucza nie powstaje.
- [ ] Wyścig równoległych operacji nie daje dwóch ważnych podpisów.
- [ ] Restart i restore bazy nie przywracają zdolności wydania.
- [ ] Odtworzenie keybloba i pełnego stanu testowane na autoryzowanym urządzeniu; sam backup aplikacji nie wystarcza do deklaracji pełnego antyrollback.
- [ ] Odrzucane są klucze programowe, sfałszowane łańcuchy, błędny challenge.
- [ ] Odrzucane są zmienione kwoty, powtórzone wejścia, overflow, niepełny/cykliczny DAG, brak podpisu, obca sieć.
- [ ] Replay nie zwiększa salda; ACK nie zużywa klucza monety.
- [ ] Podział 100 na 30 + 70 i kolejny transfer działają.
- [ ] Awarie w każdym stanie dają przewidywalne zachowanie; UNCERTAIN raportowany.
- [ ] Brak podpisu emitenta uniemożliwia utworzenie ważnej wartości.
- [ ] Nieudana kwalifikacja urządzenia wyłącza secure; mock ma oddzielny network_id.

## 16. Otwarte problemy

| Obszar | Status |
|---|---|
| Sprzętowy limit StrongBox | Niezbędne testy konkretnych urządzeń |
| Wyścigi, restart, restore keybloba | Krytyczne założenie do zweryfikowania |
| Generowanie atestacji offline | Zależne od RKP i urządzenia |
| Atomowe zużycie klucza i zapis podpisu | Brak gwarancji publicznego API |
| iOS | Nie deklarujemy równoważnego bezpieczeństwa |
| Rozrost DAG i liczba kluczy | Limity MVP; wydajność i checkpointy do opracowania |
| Unieważnienia certyfikatów | Wymagana polityka odświeżania zaufania |
| Anonimowość | Brak: jawny DAG ujawnia historię |
| Emisja i wymienialność | Testowy emitent, prawdziwe PLN poza zakresem |
| Formalna weryfikacja | Niezrealizowana; zalecane TLA+/PlusCal i niezależny audyt |

## 17. Źródła techniczne

- [Android KeyGenParameterSpec.Builder](https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec.Builder) — setMaxUsageCount, StrongBox, attestation challenge.
- [Android Key Attestation](https://developer.android.com/privacy-and-security/security-key-attestation) — walidacja łańcucha, root CA i statusy odwołań.
- [AOSP Key and ID attestation](https://source.android.com/docs/security/features/keystore/attestation) — schemat AuthorizationList.
- [Android Keystore](https://developer.android.com/privacy-and-security/keystore).
- [RFC 8949 — CBOR](https://www.rfc-editor.org/rfc/rfc8949).
- [NIST FIPS 186-5 — Digital Signature Standard](https://csrc.nist.gov/pubs/fips/186-5/final).
- [Noise Protocol Framework](https://noiseprotocol.org/noise.html).
- [PayOff](https://arxiv.org/abs/2408.06956) — pokrewna koncepcja płatności offline, nie identyczny protokół.

**Wniosek:** OneTimeCash wykorzystuje sprzętowe ograniczenie jednorazowego podpisu jako lokalne źródło prawdy o możliwości wydania. Nie jest gotowym, udowodnionym bezpiecznym systemem finansowym. Najpierw należy przeprowadzić hardware spike; negatywny wynik oznacza konieczność zmiany modelu bezpieczeństwa, nie obejścia przez programowy limit.
