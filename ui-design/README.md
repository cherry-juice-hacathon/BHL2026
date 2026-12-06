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

The PNG exports above are the latest green Penpot reference. Android uses the green design system below; native screen layout and actual operational states take precedence over illustrative examples. For the Android MVP the authoritative typography is the device's system sans-serif (typically Roboto), with native text scaling. Palette: forest #06352B, primary #087C34, ink #11171A, background #EDF3EF, surface #FDFEFD, mint #E8F4EC, muted #43554D, success #08752D and amber #854A00. Main gradient runs bottom-left to top-right #042822 → #063A2D (62%) → #0B8246; flat primary buttons, 28dp action radius, 36dp recent-activity sheet, 38dp floating navigation with 33dp selected pill. Native vector action and tab icons, 90dp send/receive actions, real recent activity. Launcher uses the original exported SVG foreground and adaptive white background. The history screen includes actual payment/issuer journal entries and a separate coin-state section. Android displays PLN for the demo amounts; this is presentation only, not legal tender or real settlement. The launcher and wallet UI use UnplugPay without demo/test badges. The wire currency and network separation remain unchanged. Dedicated amount, token and confirmation sheets use scrollable content and fixed bottom actions. Pending receive recovery is tied to a known transfer, while ACK-only retry belongs to accepted history. Online actions are disabled when connectivity is unavailable. The Penpot source and PNG exports have not been overwritten; the system sans-serif is retained instead of Inter Tight.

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

### First-run landing (PR #28)

Dedicated gradient welcome screen with a compact brand header, original two-phone vector illustration, prominent offline-payment headline, and a rounded light activation sheet containing a flat green CTA. Native scalable text and scrollable content; no simulated financial data or claims of hardware qualification. The existing hardware check follows the CTA unchanged.

### Home refinement (PR #28)

The 01-portfel reference drives profile header, search/settings/operation-status shortcuts, inline PLN balance, two recent real records, outlined funds action and integrated light navigation footer. Real network status and wallet ID are shown. Technical status remains accessible via the bell and settings. Android display labels use PLN; cryptographic wire denomination, amounts and test-only network unchanged. Native scalable typography retained; physical comparison pending.

### Secondary tabs and payment screens

References 02–12 now drive the secondary Android screens: gradient title/back header, rounded white sheet, light mint operation cards, search and filter pills in history, real journal rows with expandable details, payment/funds action tiles, actual nearby discovery state, larger amount keypad, real token and confirmation sheets with explicit irreversible-payment warning. Settings and settlement use the same style. No mock balances, tokens, completion states or bank withdrawal flows are introduced. Existing recovery, acknowledgement retry and online controls are retained. Physical layout and device flow verification pending.

### Original branding (PR #34)

Native Android vectors are derived directly from `svg/LogoUp.svg`, `svg/LogoUpText.svg` and `svg/ic_launcher_foreground.svg`, retaining original path coordinates, even-odd fill and green #19CE36. For dark backgrounds only, ink #11171A is replaced with #FDFEFD. The wordmark is used in welcome, registration, loading and activation success, with the original mark in home and secondary headers. The launcher uses the supplied 108-unit adaptive foreground, white #FDFEFD background and round launcher resource. No SVG renderer dependency. Physical verification pending.

### API compatibility and icon alignment

The hardware onboarding screen now requests a disposable challenge and sends public attestation evidence for StrongBox/TEE to the issuer. Only its explicit binary verdict is displayed (Kompatybilne/Niekompatybilne); unavailable API or missing lock is a retry state. This supersedes previous local diagnostic UI descriptions; real registration still independently validates fresh attestation and keeps profile selection unchanged. Centered icon/label groups, equal padding, centered navigation and back vectors. Requires updated backend and physical UI verification.

### Payment discovery and results

Remove raised navigation shadow; keep flat outlined navigation. Dedicated nearby search uses three pulsing rings (decorative, not proximity measurement), real receiver/payer search status, cancellation before peer authentication and no fabricated device. Respect disabled system animations and stop animation on detach/window hide/peer discovery. Result screens map verified PaymentEngine outcomes to success, pending, cancellation or error; never infer delivery from a connection. Amounts come from the confirmed payer amount or accepted coin; uncertain transfers retain existing recovery controls and warn against resending. No auto-sync replaces the visible result.

### Measured icon/label button alignment

IconLabelButton keeps native button behavior while measuring text (including spans and wrapped lines) and icon as a single content block. Inline and stacked groups are centered; action tiles align at start and center icon against the full title/subtitle block. Icon-only back buttons center in both axes; navigation icons use a consistent 22dp size. No layout-listener padding corrections. Tests cover alignment geometry; physical rendering still requires device verification.
