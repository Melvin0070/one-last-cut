# Privacy and security

Status: draft v1, 17 Dec 2026. General engineering position, not legal advice. Legal background is in [R5](../research/R5-market-business.md) section 8.

## Position

The customer's cloth, measurements and approval stay on the shop's phone. The app has no account, no server and, in version 1, **no `INTERNET` permission in its manifest**. "Offline" is therefore a property anyone can check on the installed APK, not a promise. The manifest also sets `allowBackup="false"` and data-extraction rules that exclude every domain, so no cloud backup or device-transfer copy of the records exists.

Sharing is always started by the user through the Android share sheet. The receiving app (WhatsApp, Files, a printer) does the sending.

## Data inventory

| Data | Where it comes from | Stored | Leaves the phone |
|---|---|---|---|
| Cloth photo and rectified plan | Camera | App-private files | Only inside an approval card or export the user shares |
| Cloth reading (outline, border, cut-outs, flaws, repeat) | On-device models and the tailor's corrections | App-private database | Same |
| Measurements and order options | Typed or spoken by the tailor | App-private database | Same |
| Customer label | Optional. Defaults to an order number, not a name or phone number | App-private database | Same |
| Approval (who tapped, when, what was shown) | Customer's tap on the shop's phone (no signature capture in version 1) | App-private database, hash-chained | In the approval card |
| Run log (checks, residuals, backend, timings, verdict) | The app | App-private database | Only if the user exports it |
| Voice audio | Microphone, only while speech input is on | Never stored; discarded after recognition | Never |

No analytics, crash reporting or advertising SDK. No photo is ever used to train anything.

## Permissions

| Permission | When asked | If refused |
|---|---|---|
| `CAMERA` | On first opening the capture screen | The order can still be planned from a typed cloth size (yardage advisor); no cloth check |
| `RECORD_AUDIO` | Only when the tailor first taps the microphone | Typing works everywhere |
| Storage, location, contacts, internet | Never requested | Not applicable |

Images are saved in app-private storage. Exports go through a `FileProvider` URI with a one-time read grant.

## The approval record

The approval is the thing a shop pays for, so altering it quietly must not be easy.

- Each order keeps an append-only event list: captured, read, planned, approval shown, approved or refused, cut recorded, re-planned.
- Each event stores the SHA-256 of its payload (photo bytes, plan JSON in canonical form, the image the customer was shown) and the hash of the previous event. Editing a stored step or document without recomputing the hashes after it breaks the chain, and recomputing them breaks the signature on the approval.
- The approval event is signed with a device key held in the Android Keystore (non-exportable, hardware-backed where the phone supports it). The card names the key's protection level. An approval the phone could not sign says so and is not one to mark from.
- The approval card and PDF print the short hash, the time and the app version, with a QR code of the full hash. The app can re-verify any card against its own record. A separate signature file, shared only when the shop chooses, holds the public key and the signed step, and no name, measurements or photo.

**The main limit of "Signed".** Checking a record trusts the public key in `signing_key`, which is in the same app-private database as the record. Anyone who can write that database (a rooted phone, a modified build, a flaw in the app) can sign an altered record with a key of their own, put that key in the table, and the app will call it verified. So can anyone who can make the app's own Keystore key sign. The chain and signature catch an edit made without that, and damage. A key ID or approval code that the customer noted or got on a card before the change is the only outside check: a replaced key has another ID. The database's protection is Android's app sandbox and file encryption, not the signature.

A signature file brings its own key, so anyone can make one that is consistent. The app says "Signature matches the key in this file" and whether that key is one of this phone's or unknown. It never calls the file verified.

Limits, stated on the card's help screen and in the pitch: the time is the phone's clock, not a trusted timestamp; the record shows what was shown and tapped on that phone, not who tapped; it supports a shop's account of events and guarantees no legal outcome.

## Consent and customer rights

- Before the first photo in an order the shop shows the customer a one-line notice in the app's language: what is photographed and noted, that it stays on the shop's phone unless the shop shares an approval card, what such a card shows, that whoever gets it can keep it, and that the order can be deleted on request. The exact text is stored with the order; new wording gets a new notice version and leaves earlier orders as they were. A tick is recorded as an event.
- Delete one order, or delete everything, from settings. Deletion removes files and database rows; exported cards the shop already shared are outside the app's reach, and the screen says so.
- Retention: the app suggests clearing orders older than a period the shop chooses (default 12 months).

## Threats considered

| Threat | Mitigation | Residual |
|---|---|---|
| Lost or stolen phone | Data is in app-private storage under Android file-based encryption and the device lock | A phone with no lock screen is exposed; the app warns once |
| Shop edits a plan after approval | Hash chain and Keystore signature make edits through the app detectable | Someone who can write the app's database can replace the key as well as the record (see "The main limit of Signed"). A shop can delete an order entirely; the customer's shared card remains |
| Clock set back before an approval | None in an offline app | Stated limit |
| Tampered or swapped model file | SHA-256 of every bundled model checked at load; mismatch disables the AI path and falls back to CLASSIC reading (manual remains available) | None significant |
| Another app reading exports | One-time URI grants; nothing written to shared storage | The receiving app's own behaviour |
| Wrong answer presented as certain | Not a security threat but the product's main safety issue; handled by the guard band, the completeness rule and the refusal states in [the solver spec](04-solver-spec.md) | See the risk register |

## On the Final loaner

No account is added and none is needed. All order data is invented. Before the phone is returned the app's data is cleared from settings and the app is uninstalled if the organisers ask. The app does not query, block or alter any other process, including HackTracker.

## Before a public launch

1. Counsel's view on whether an on-device-only app maker is a data fiduciary under the DPDP Act, and on the consent wording.
2. A privacy policy URL and Google Play Data safety form stating that no data is collected or shared.
3. A decision on encrypted backups: version 1 has none, so a broken phone loses the shop's records. A user-held encrypted export is the likely answer.
