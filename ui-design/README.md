# UnplugPay UI design

Native PNG exports (1×) of all 13 top-level Penpot boards. These are design references, not implemented screens.

[Editable Penpot source](https://design.portal.resource-portal.pl/#/workspace?team-id=9825214c-750d-81fa-8009-0ce26e2c42b7&file-id=9825214c-750d-81fa-8009-0ce2a77ae403&page-id=9825214c-750d-81fa-8009-0ce2a77b39a1)

- [00-design-system](screens/00-design-system.png)
- [01-portfel](screens/01-portfel.png)
- [02-zaplac](screens/02-zaplac.png)
- [03-odbierz](screens/03-odbierz.png)
- [04-potwierdzenie](screens/04-potwierdzenie.png)
- [05-historia](screens/05-historia.png)
- [06-status-transferu](screens/06-status-transferu.png)
- [07-platnosci-wybor](screens/07-platnosci-wybor.png)
- [08-odbierz-kwota](screens/08-odbierz-kwota.png)
- [09-konta](screens/09-konta.png)
- [10-wplac](screens/10-wplac.png)
- [11-wyplac](screens/11-wyplac.png)
- [12-zarzadzaj-srodkami](screens/12-zarzadzaj-srodkami.png)

## Implemented Android design contract (PR #19)

The PNG exports above are original inspiration, not the current screen implementation. For the Android MVP the authoritative typography is the device's system sans-serif (typically Roboto), with native text scaling. Palette: navy #14234B, blue #354EDB, ink #121B32, background #F1F4FA; common card radius 28dp, action radius 22dp, fields 20dp, minimum action height 56dp. The history screen includes actual payment/issuer journal entries and a separate coin-state section. All displayed amounts use the neutral OTC denomination (not PLN). The launcher and wallet UI use UnplugPay without demo/test badges. The wire currency and network separation remain unchanged. Dedicated amount, token and confirmation sheets use scrollable content and fixed bottom actions. Pending receive recovery is tied to a known transfer, while ACK-only retry belongs to accepted history. Online actions are disabled when connectivity is unavailable. The Penpot source and PNG exports have not been overwritten; their original Inter Tight/PLN labels are superseded by this implementation contract.

### Hardware compatibility screen

Automatically run the real local single-use key check and show only a progress state, then “Telefon zgodny” with Continue or “Telefon niezgodny” with Retry. A missing secure lock offers the system lock setup action. No profile selector, hardware flags, experimental consent or diagnostics actions are exposed in onboarding, settings or error views. StrongBox is preferred automatically; TEE must pass independently, and registration also checks the authenticated issuer policy. Original mockups are reference material.

When a local authenticated key-exhaustion test succeeds but the usage-limit attestation field is missing, display “Telefon zgodny” with a concise note that the issuer will check qualification at activation. A system PIN/biometric prompt authorizes the disposable test only. Cancellation is a retry state, not an incompatible result. If the issuer requires the missing attestation field, activation fails with the explicit issuer message. No profile selectors or diagnostics are reintroduced.

### Current compatibility behavior (supersedes earlier runtime test)

Automatically inspect Android declarations and signed attestation tags without signing or prompting for biometric authentication. A hardware-limit success shows “Telefon zgodny” and Continue; a software-limit fallback displays an amber “Telefon zgodny — limit programowy”, details and Continue. An unsuccessful screen displays “Telefon niezgodny”, with green passed checks, red missing/invalid required parameters, amber informational declarations and gray unavailable checks, grouped by StrongBox and TEE. Include missing tag numbers and required values. An explicit software tag 405 = 1 is amber rather than red; all other required checks remain unchanged. Hardware limit takes precedence over profile (StrongBox then TEE). No manual profile choice or separate diagnostic screen. Issuer qualification is still mandatory.


### Issuer registration retry

On the issuer registration screen, show a concise red reason for activation failure (including up to two profile-specific rejection reasons if applicable). Do not repeat the hardware compatibility declaration list. Keep the retry and secure-lock controls; retry performs full issuer and local verification again.


### Web issuer console

The web console uses the implemented mobile palette (#14234B, #354EDB, #F1F4FA, #121B32, #087D61, #A35B10), system sans serif and rounded panels/buttons. Responsive navigation, overview metrics and data tables, password-only authentication, explicit confirmation before administrative mutations. Amounts use OTC test units and ledger views distinguish known state from unknown offline transfers.


### Managed device and ledger controls

Device list supports adding exact attested identifiers, editing admission flags, archiving/restoring and irrevocable revocation. Use existing rounded form/dialog controls. Wallet caps, notes, manual quarantine and expired registration cleanup are administrative actions; signed financial data and historical trust remain read-only.


- PoC danger zone at the bottom of each admin page: red Resetuj system button, confirmation modal, exact typed phrase and current password. Hide unless enabled in server config.
