# Data model

Status: draft v1, 17 Dec 2026.

Scope: the `orders` module and the persistence of everything else. Types and interfaces come from [system architecture](01-system-architecture.md) and are not changed here; where they are wrong or incomplete, section 15 lists it. Privacy position and threats are in [privacy and security](08-privacy-security.md); the decisions are 0002 (offline) and 0013 (hash chain). Requirements served: FR-04, FR-06, FR-10, NFR-05, NFR-07, NFR-11, US-503 to 508, US-801, US-806.

## 1. Principles

1. **Bytes are the record.** Verification hashes stored bytes; it never re-computes a document from geometry. Re-canonicalising a parsed document must give the same bytes (tested).
2. **Events are small, documents are blobs.** An event row holds a small canonical JSON payload. Large things are content-addressed files named in the payload by hash, so the chain covers them.
3. **The database is a cache of the chain, plus settings.** Order state, head hash and "current" pointers can be rebuilt by replaying events.
4. **No network, no sync.** No remote id, revision vector or conflict rule. A second phone is a second shop. Nothing hashed contains a float.

## 2. Entities and relationships

```mermaid
erDiagram
  SHOP_SETTINGS ||--o{ SIGNING_KEY : "current key"
  SHOP_SETTINGS ||--o{ TABLE_SURVEY : "active survey"
  TABLE_SURVEY ||--o{ MEASURED_PROFILE : "accuracy test rows"
  TABLE_SURVEY ||--o{ ORDER : "used by"
  ORDER ||--|{ ORDER_EVENT : "hash chain"
  SIGNING_KEY ||--o{ ORDER_EVENT : "signs"
  ORDER ||--o{ BLOB : "owns"
  ORDER_EVENT ||--o{ EVENT_BLOB : "refers"
  BLOB ||--o{ EVENT_BLOB : "referred by"
  ORDER ||--o| ORDER_DRAFT : "unsaved step"
  ORDER ||--o{ RUN_LOG_ENTRY : "logs"
  DEVICE_REPORT ||--o{ RUN_LOG_ENTRY : "session of"
```

`DEVICE_REPORT` to `RUN_LOG_ENTRY` is a soft link (`reportId` inside the entry's JSON), not a foreign key. All timestamps are epoch milliseconds, UTC. Identifiers: `orderId` and `captureId` are random UUID v4 strings; `orderNo` is a per-install counter shown to humans; `kid` is the first 16 hex characters of the SHA-256 of a public key's SubjectPublicKeyInfo.

### 2.1 `shop_settings` (one row, `id = 1`)

`shopName` (printed on the card), `language` (`en`, `hi`), `unit` (`IN_EIGHTHS` default, `CM`; display only, FR-08), `retentionMonths` (12), `compactAfterDays` (90, 0 = never; section 9), `defaultCaptureMode`, `activeSurveyId`, `currentKid`, `nextOrderNo` (incremented in the transaction that creates an order), `lastRetentionPromptMs`, `noticeVersion`.

### 2.2 `signing_key`

`kid` (PK), `alias` (Keystore alias, `olc.approval.<n>`; debug builds `olc.approval.debug.<n>`), `spki` (public key, so verification needs no Keystore access), `securityLevel` (`STRONGBOX`, `TRUSTED_ENVIRONMENT`, `SOFTWARE`, `NONE`), `fallback` (why the key is not in StrongBox, as the phone reported it; NULL when it is), `createdMs`, `retiredMs`, `retiredBecause` (`KeyMissing`, `KeyInvalidated`, or why StrongBox could not sign). The table is in database version 3. No attestation is kept (decision 0031).

### 2.3 `table_survey` (immutable once written, except `active`)

`surveyId` (PK), `name`, `createdMs`, `tagFamily` (`36h11`), `tagSizeUm` (120000; decision 0003), `doc` (canonical JSON: the eleven steel-tape distances (plus the four optional ones if they were asked for), check-bar measurement, solved tag centres in µm, each tag's in-plane rotation, the anchor-photo hash, RMS; the source of truth), `surveyHash` (SHA-256 of `doc`, copied into every intake event so a later re-survey cannot change history), `rmsUm` (refused above 1000, R2), `active` (at most one row is 1, by partial unique index). A survey is written once, after its anchor photo is accepted.

### 2.3a `measured_profile` (append-only)

`surveyId`, `deviceModel`, `cameraId`, `posture` (`NEAR_NADIR` or `TILTED`), `worstErrorUm`, `medianErrorUm`, `baseGuardUm`, `measuredOn`, `sheetRef` (hash of the raw protocol sheet, a content-addressed file under `files/profiles/`, outside any order). The key is (`surveyId`, `deviceModel`, `cameraId`, `posture`); the newest row per key wins and rows are never updated or deleted, except by Reset app. It lives beside `table_survey` so the survey stays immutable. With no row for a key, the guard is 10 mm and the plan is labelled "accuracy not yet measured".

### 2.4 `order` (a projection; the chain is the source)

| Column | Type | Notes |
|---|---|---|
| orderId | TEXT PK | |
| orderNo | INT UNIQUE | |
| label | TEXT NULL | Optional. Defaults to "Order 42". Never in a file path. |
| templateId | TEXT | |
| surveyId | TEXT | |
| state | TEXT | `INTAKE, READ, ORDERED, DECIDED, CUTTING, DONE, STOPPED`. |
| headSeq, headHash | INT, TEXT | Last event. Checked against the events on every start. |
| clothHash, orderHash, boardHash, chosenHash | TEXT NULL | Hashes of the current documents. |
| approvalSeq | INT NULL | Seq of the live approval, cleared by a re-plan. |
| createdMs, lastActivityMs, closedMs | INT, INT, INT NULL | |

### 2.5 `order_event`

Primary key `(orderId, seq)`; `seq` starts at 0 and has no gaps. A trigger aborts any UPDATE; rows go only through `deleteOrder`.

| Column | Type | Notes |
|---|---|---|
| type | TEXT | `EventType` name, section 4. |
| tMs, boot, elapsedMs, tzMin | INT | Wall clock, boot count, `elapsedRealtime`, UTC offset in minutes. All hashed. |
| appVersionCode | INT | Hashed (`av`). |
| payload | BLOB | Canonical JSON, at most a few KB. |
| payloadHash, prevHash, eventHash | TEXT | Lowercase hex. `eventHash` is indexed (card lookup). |
| kid, signature | TEXT NULL, BLOB NULL | Present on signed types only. DER ECDSA. |

### 2.6 `blob` and `event_blob`

`blob` has primary key `(orderId, hash)`: `kind`, `ext`, `bytes`, `state` (`PRESENT` or `PRUNED`), `createdSeq`, `prunedMs`. `event_blob` has primary key `(orderId, seq, role)` and a `hash`. The same bytes may serve several events (an unchanged cloth record is referenced again by the next board).

| Kind | Format | Content | Hashed over |
|---|---|---|---|
| `STILL` | JPEG, camera bytes untouched | The photographed cloth (intake only) | File bytes |
| `RASTER` | JPEG q90, 0.5 mm per px | Metric raster (`RectifiedPlan.imageRef`) | File bytes |
| `CLOTH_RECORD` | canonical JSON | `ClothRecord` as confirmed, flaws included | File bytes |
| `PIECES` | canonical JSON | `List<Piece>` for the order as entered | File bytes |
| `OPTION_BOARD` | canonical JSON | `OptionBoard`, all variants, verdicts without timings | File bytes |
| `CHOSEN_LAYOUT` | canonical JSON | The chosen variant: its `Order`, pieces, `Layout`, verdict, basis | File bytes |
| `APPROVAL_IMAGE` | JPEG q90 | The exact image the customer was shown | File bytes |
| `CARD_DOC` | canonical JSON | The card's fields (section 7) | File bytes |
| `SCAN` | JSON, opaque | A manual intake's photo details and the size estimate read from it, or why there was none (decision 0026) | File bytes |
| `IMPORTED` | JSON, opaque | An order file from before the store, byte for byte (decision 0026) | File bytes |
| `EVIDENCE` | JPEG, optional | Screenshot attached to a remote approval | File bytes |
| `NOTICE` | UTF-8 text | The consent notice exactly as shown | File bytes |

Not blobs: the rendered card PNG and PDF, and previews. They are derived, regenerable and live in `cacheDir` (section 3).

### 2.7 Smaller tables

- `order_draft`: one row per order (`screen`, `json`, `updatedMs`) holding unsaved input, so a process death loses no more than the last gesture. Not hashed. Deleted in the transaction that commits the step.
- `run_log_entry`: `id`, `tMs`, `orderId` (NULL for session entries), `captureId` NULL, `kind`, `json`; index on `(orderId, tMs)`. Not hashed or signed. Schema in section 11.
- `device_report`: `reportId`, `tMs`, `appVersionCode`, `build` (`release` or `debug`), `socModel`, `deviceModel` (`Build.SOC_MODEL`, `Build.MODEL`), `androidApi`, `pageSizeBytes`, `ramMb`, and `json` with cameras, voices and `backends[]` of `{name, passed, maxAbsErr, ms, nodesDelegated, nodesTotal, reason}`. The product of `ModelRuntime.selfTest()` and the probe screen (US-807). Kept: the newest per `(appVersionCode, socModel)`, at most 20.
- `deletion_receipt`: `id`, `deletedMs`, `scope` (`ONE`, `ALL`, `RETENTION`), `orderNo` NULL, `eventCount`. No label or content; it lets a shop show a deletion request was honoured. "Reset app" removes it.

## 3. File layout

```
<filesDir>/
  orders/<orderId>/
    blobs/<sha256hex>.<ext>        content-addressed, written once, never modified
    tmp/<sha256hex>.part           in-flight writes; emptied at start
<databaseDir>/olc.db, olc.db-wal, olc.db-shm
<cacheDir>/
  exports/<orderNo>/card.png, card.pdf      derived; cleared after sharing and at start
  previews/<orderId>/<hash>.jpg             derived; Android may reclaim
```

- Names carry no customer information. `orderId` is random.
- The manifest sets `allowBackup="false"` and data-extraction rules that exclude every domain, so no cloud or device-transfer copy exists (decision 0002). Exports reach other apps only through `FileProvider` with a one-time grant (08-privacy-security).
- **In the database:** settings, surveys, measured profiles, keys, order projection, events with small payloads, blob index, drafts, run log, device reports. **As files:** every blob in 2.6.

## 4. Event model

Every transition in the state machine appends one event. Seq 0 is `CONSENT_TICKED`, or `ORDER_IMPORTED` for an order saved before the store held it (decision 0026, proposed); the order row is created in the same transaction. "Doc" means a blob named in `refs`. All payloads also carry `"v":1` and, where a document is referenced, `"refs":{"<role>":"<hash>"}`. The store checks the transition against the table and rejects an illegal one.

| Type | State change | Payload (beyond `v`) | Signed |
|---|---|---|---|
| `CONSENT_TICKED` | `[*]` to INTAKE | `noticeVersion`, `locale`, `retentionMonths` shown; refs `notice` (the exact text shown) | No |
| `INTAKE_CAPTURED` | INTAKE to READ; also allowed in CUTTING with `phase` `RECHECK`, changing no state | `captureId`, `phase` (`INTAKE` or `RECHECK`), `captureMode`, `surveyId`, `surveyHash` (filled by the store), `mmPerPxUm` (500), `baseGuardUm`, `accuracyMeasured` (boolean), `partial`, residual summary (`rmsPxMilli`, per-tag `sizeErrPpm[]`, `posErrUm[]`); refs `still`, `raster` | No |
| `FLAW_ADDED` | none (READ, ORDERED, DECIDED, CUTTING) | `flawId`, `phase` (`INTAKE` or `CUTTING`), `source` (`TAILOR`, `MODEL` or `STICKER`), `polygon` (µm, at most 32 vertices), `note` | No |
| `CLOTH_CONFIRMED` | READ to READ/ORDERED | `captureMode`, `corrections`, `partial`, `repeat` kind; refs `cloth` (the `ClothRecord`) | No |
| `ORDER_ENTERED` | READ to ORDERED; DECIDED to ORDERED | `revision` (from 1), `reason` (`INITIAL`, `CHANGED`), `templateId`, `measurementsUm{}`, `options`, `allowancesUm{}`, `done[]` | No |
| `BOARD_COMPUTED` | ORDERED to DECIDED | `inputsHash` (filled by the store: over the `cloth` and `pieces` refs, the latest `ORDER_ENTERED` payload hash and the guard), `asOrdered` verdict kind (`FITS`, `FITS_WITH_JOIN`, `TIGHT`, `NO_FIT`, `UNRESOLVED`) and `proof` (`SAFE_LAYOUT`, `NONE_ON_GRID`, `NONE_ANYWHERE`, `INCOMPLETE`), `variantCount`, `engineVersion`; refs `cloth` (effective, flaws applied), `pieces`, `board` | No |
| `OPTION_CHOSEN` | DECIDED (selects) | `variantId`, `verdictKind`, `join` (`kind`, `where-worn` key) or absent, `minClearanceUm`, `basis{}`, `relaxation` or absent; refs `layout` | No |
| `APPROVAL_SHOWN` | DECIDED | `chosenLayoutHash`, `locale`; refs `image` (its hash is the record of what was shown) | No |
| `APPROVED` | DECIDED to CUTTING | `shownSeq`, `shownImageHash`, `chosenLayoutHash`, `approverMethod` (`TAP`), `joinAcknowledged`, `keyLevel`, optional `note` | **Yes** |
| `REFUSED` | DECIDED (stays) | `shownSeq`, `reason` (`TOO_TIGHT`, `PREFERS_OTHER`, `OTHER`), `keyLevel`, optional `note` | **Yes** |
| `APPROVED_REMOTELY` | DECIDED to CUTTING | `note` (required), `channel` (`WHATSAPP`, `CALL`, `OTHER`), `chosenLayoutHash`, `cardHash` of the proposal card sent (the `card` ref of its `CARD_ISSUED`), `keyLevel`; optional ref `evidence` | **Yes** |
| `CARD_ISSUED` | none | `forSeq` (the event the card is for: `APPROVAL_SHOWN`, `APPROVED`, `APPROVED_REMOTELY` or `REFUSED`), `shopName` and `orderLabel` as printed; refs `card` (the `CARD_DOC`, added by the store). The image and PDF are renderings kept in cache; they are not stored and their hashes are not recorded | No |
| `CUT_RECORDED` | CUTTING to CUTTING | `pieceIds[]`, `staleResult` (`SAME`, `SLID`), `slideUm{dx,dy}`, `rotMicroDeg`, `deviationUm{pieceId:max}`, `outcome` (`UNCHANGED`); refs `raster`, `cloth`, `layout` (re-solved remainder) | No |
| `REPLANNED` | CUTTING to DECIDED | `reason` (`OPTION_CHANGED`, `JOIN_ADDED`, `FLAW_FOUND`, `CLOTH_CHANGED`), `previousLayoutHash`, `previousApprovalSeq`; refs `cloth`, `board` | No |
| `STALE_PLAN_REFUSED` | none (CUTTING stays, locked) | `residualUm`, `thresholdUm` (half guard), `plannedClothHash`; refs `cloth_now` | No |
| `ORDER_COMPLETED` | CUTTING to DONE | `piecesDone`, `remnantAreaMm2` or absent, `keyLevel` | **Yes** |
| `ORDER_STOPPED` | READ, ORDERED, DECIDED or CUTTING to STOPPED | `reason` (`NO_FIT`, `ALL_REFUSED`, `ABANDONED`, `TAILOR_STOPPED`), `basis{}` and `shortfallMm` summary when the reason is `NO_FIT`, `keyLevel` | **Yes** |
| `MANUAL_INTAKE` | INTAKE to READ; READ, ORDERED, DECIDED or CUTTING back to READ | `source` (`TAPE`, `PHOTO_ESTIMATE`, `PHOTO_CORRECTED`), `length` and `width` in µm; refs `cloth`, and `still` with `scan` when there is a photo (required for the photo sources) | No |
| `MARKING_PROGRESSED` | none (CUTTING) | `step` of the tape guide on screen (from 0), `finished` | No |
| `CUT_CHECKED` | none (CUTTING) | `pieceIds[]` (not empty), `source`, `maxDeviation{pieceId: µm}`; refs `cloth` (what is gone from the planned cloth), and `still` with `scan` for a photo | No |
| `CUT_DISPUTED` | none (CUTTING, marking locked) | `claimed[]` (not empty); refs `still`, `scan` | No |
| `REMNANT_INTAKE` | CUTTING to READ | as `CUT_CHECKED`; `pieceIds[]` is empty when the only cut spoiled its piece | No |
| `ORDER_IMPORTED` | `[*]` to INTAKE | `createdMs`, `consentMs` and `approvedMs` as the old file claimed them, `layoutsKept`; refs `imported` | No |

Notes.
- `CUT_CHECKED` and `REMNANT_INTAKE` come from decision 0032. So does `CUT_DISPUTED`, which only a photo `CUT_CHECKED` or `REMNANT_INTAKE` clears. The first two need a standing approval, add their pieces to `done`, and rule out any later `MANUAL_INTAKE`.
- `MANUAL_INTAKE`, `MARKING_PROGRESSED` and `ORDER_IMPORTED` are from decision 0026. A `MANUAL_INTAKE` stands for both the photo and the cloth confirmation. A later one drops the board, the choice and the approval, and is rejected once a cut is recorded or while a stale-plan check or a new flaw is open. `MARKING_PROGRESSED` needs a standing approval and records no cut. `ORDER_IMPORTED` grants no approval.
- For a studio order the `cloth` document holds the confirmed size and any excluded area as typed, and for a photographed cloth the outline or damaged areas it was planned on, `pieces` the placed outlines of each option that fits, `board` the options, `layout` the chosen `Layout`, and `image` a PNG drawn from the approved outlines.
- `CUT_RECORDED` for a re-check includes a new `raster` and `cloth`; the new still is discarded after rectification (section 9).
- A new photo after a cut that finds the shape changed appends `STALE_PLAN_REFUSED`. When the tailor retakes, the photo is an `INTAKE_CAPTURED` with `phase` `RECHECK` (state stays CUTTING), followed by `CUT_RECORDED` if the cloth now matches the plan, or `REPLANNED` with reason `CLOTH_CHANGED` (back to DECIDED, new approval needed) if it does not.
- `basis{}` is `{gridUm, turns[], guardUm, pieceGapUm, proof, joinsTried, foldScheme, residualRmsUm, captureMode, partial, accuracyMeasured}`: the data for the stated-basis line (FR-04). Every field is required. `foldScheme` is the scheme of the layout for a fit and `FLAT` for TOO TIGHT, NO FIT and NOT DECIDED, which come only from the flat search (decision 0009). `core:planning` assembles it from the solver's `SearchBasis`, which has no fold scheme of its own, the scheme it solved under and the capture facts. Solver `millis` and `nodes` are deliberately not in it (section 5).
- **A caller never computes a hash.** Every hash in a payload is one of three things: a ref the store fills in from the event's `docs`; a value the caller copies from the `refs` an earlier `append` returned (`chosenLayoutHash`, `shownImageHash`, `plannedClothHash`, the `cardHash` in `APPROVED_REMOTELY`); or a field the store derives itself (`surveyHash`, `inputsHash`). The card's hash is needed before the card can be drawn, because it is inside the QR, so the store builds `CARD_DOC` and returns it with its hash (`OrderStore.cardDoc`); the caller appends `CARD_ISSUED` (the store adds the `card` ref) and renders the image and PDF from that document.
- **`keyLevel` is on every signed payload** (`APPROVED`, `APPROVED_REMOTELY`, `REFUSED`, `ORDER_COMPLETED`, `ORDER_STOPPED`) and is filled by the store, which owns the key; a caller leaves it unset. A card's signing line comes from the `keyLevel` of its `forSeq` event. A proposal card is for an unsigned event and prints no signing line.
- **Which event a card belongs to.** A card is always for one event, `forSeq`, and its kind follows that event's type. For `APPROVED` or `APPROVED_REMOTELY` it is an approval card; for `REFUSED`, a refusal card; for `APPROVAL_SHOWN`, a proposal card, watermarked `NOT YET APPROVED`. `Share for approval` (customer not present) appends `APPROVAL_SHOWN` with the image to be sent, then `CARD_ISSUED` for that event; this is the card `APPROVED_REMOTELY.cardHash` names. Once the reply is recorded, an approval card can be issued for the `APPROVED_REMOTELY` event as usual. The QR and short hash on any card carry the `eventHash` of its own `forSeq` event.
- **Reading back.** `OrderEvent.refs` gives every event's role-to-hash map, `OrderStore.payload` returns an event's payload (with the refs and hashes the store filled in) and `OrderStore.read` returns a stored document as `Present(file)` or, after compaction, `Pruned(at)`. Every document is a real file once stored, including one supplied in memory. An unknown hash is a programmer error and throws. An order resumed after a restart therefore has every earlier hash and document without keeping anything in memory.
- **The order label** is set with `OrderStore.setLabel`. It lives in the `order` row, outside the chain, and can change at any time. A card records the label and shop name as printed in its own `CARD_ISSUED` event, so `CARD_DOC` is still derived from the record alone and a later rename does not alter a card already issued. `cardDoc` always builds from the record and the current label and shop name: if nothing has changed, the document and its hash equal the card already issued and it is shared again with no new event; after a rename it is a new card with its own `CARD_ISSUED`, and both cards verify.
- `APPROVED` is signed over a chain that already contains the shown image's hash, so the signature covers what the customer saw. Unsigned events are covered by every later signature through the chain.
- Approval moves the order straight to CUTTING (there is no separate approved state). READ to ORDERED needs both `CLOTH_CONFIRMED` and `ORDER_ENTERED`, in either order. A no-fit re-plan returns the order to DECIDED; it is stopped only by `ORDER_STOPPED`.

## 5. Canonical JSON

One writer, `Canon`, used for every hashed document. Rules:

| Rule | Detail |
|---|---|
| Encoding | UTF-8, no BOM, no trailing newline, no whitespace outside strings. |
| Keys | Field names are ASCII `[a-z][A-Za-z0-9]*`. Map keys that are data, not field names (measurement keys such as `B`, allowance classes such as `SIDE`, piece and edge ids such as `sleeve_l`, blob roles such as `cloth_now`), are ASCII `[A-Za-z0-9_.]+`. All keys are sorted by byte value (so `A` precedes `a`). No duplicates. |
| Absent values | `null` is never written. An optional field that has no value is omitted. Lists are always written, even empty. |
| Integers | Decimal, no leading zeros, no `+`, no `-0`, no exponent. Magnitude at most 2^53 − 1. |
| No floats | A JSON number with `.` or `e` is a writer error. |
| Lengths | Integer micrometres, field suffix `Um`. 1 mm = 1000, so an eighth of an inch (3.175 mm) is exactly 3175. Converted once, at the edge: `round-half-even(mm × 1000.0)`. |
| Areas | Integer mm², suffix `Mm2`, rounded the same way. |
| Ratios | Integer parts per million, suffix `Ppm`. Angles: integer micro-degrees, `MicroDeg`. Pixels in an audit: milli-pixels, `PxMilli`. |
| Time | Integer epoch milliseconds, UTC. No ISO strings. Durations `Ms`. |
| Strings | NFC-normalised. Escape `"` `\` and controls U+0000 to U+001F: `\b \t \n \f \r` where they exist, otherwise `\u00xx` in lowercase hex. Nothing else is escaped, including `/` and non-ASCII. Lone surrogates are a writer error. User text is not trimmed. |
| Enums | Upper snake case strings. |
| Hashes | 64 lowercase hex characters; `kid` 16. |
| Sets and maps | A `Set` is a list sorted by byte value of its elements; a `Map` is an object, keys sorted. Lists that are ordered by meaning (polygon vertices, `turns` sorted ascending) keep that order. |
| Polygons | List of `[xUm, yUm]` pairs, no repeated closing vertex, counter-clockwise from the lowest-then-leftmost vertex. |
| Version | Every document has `"v"`. Changing a rule above is `canon` version 2 with a decision record; readers for version 1 stay. |

Timings are not hashed. `SearchBasis.millis` and `nodes` differ between phones and between runs; putting them in a hashed document would make the same cloth and order hash differently on two devices. They go to the run log. Lengths computed as `Double` by the engine are rounded to µm once when written; the document read back is what the card and later checks use (conflict 6).

### Worked example: event 11, `APPROVED`

Hashes of the referenced blobs are inputs here (stand-in byte strings were hashed for the example).

Step 1, payload, canonical bytes (265 bytes):

```json
{"approverMethod":"TAP","chosenLayoutHash":"76357fdd429ccf5577e2cd3fae82b4a94a5348752023676eb948f0a724f6b503","joinAcknowledged":true,"keyLevel":"TRUSTED_ENVIRONMENT","shownImageHash":"f067e477951c9a85be5f839f1b9f46a45097909fcadd53d6fc8514691d2e5d64","shownSeq":10}
```

`payloadHash` = SHA-256 of those bytes = `b8090064711c1653bfa8bfe165bd7cbf34eff589696ab55f3468330e3cb0b655`.

Step 2, event body (324 bytes). `prev` is the `eventHash` of seq 10; `t` is 17 Dec 2026 10:15:30 UTC:

```json
{"av":1,"clk":{"boot":57,"elMs":412345678,"tzMin":330},"kid":"f910152c80be10ee","order":"5f3c2a9e-8b1d-4c7a-9e02-6d41b7a0c3f8","ph":"b8090064711c1653bfa8bfe165bd7cbf34eff589696ab55f3468330e3cb0b655","prev":"1c5ffdb8c322386db78069364a5c533d50bdaa610a09d50a897ebfb74b52cc64","seq":11,"t":1797502530000,"type":"APPROVED","v":1}
```

Step 3: `eventHash` = SHA-256(body) = `cd448e66c4570a4d06cd362c87bbdde32340287e8648cf5179c7aee0b2ed5e4d`. Short hash on the card: `CD44-8E66-C457`.

Step 4: `signature` = ECDSA P-256 with SHA-256 over the same 324 body bytes, DER-encoded, stored in `order_event.signature`. It is random per signing, so a test checks it with the public key and does not compare bytes.

`TRUSTED_ENVIRONMENT` is the Keystore security level of the signing key. These are the numbers a Kotlin test and the Python oracle must both reproduce.

## 6. Hash chain and signature

**Chain.** `eventHash(n) = SHA-256(body(n))`, where `body(n).prev = eventHash(n−1)`. For seq 0, `prev` is 64 zeros. The contract's `OrderEvent.prevHash` is this value and `payloadHash` is `ph`. `Order.headHash` is `eventHash` of the last row. Because each body contains the previous hash, a signature on event *n* covers events 0 to *n*, so unsigned events are protected by later signed ones.

**Signed types:** `APPROVED`, `APPROVED_REMOTELY`, `REFUSED` (decision 0013 and 08-privacy), plus `ORDER_COMPLETED` and `ORDER_STOPPED`, so the cutting history is sealed at close. Signing every event is not needed and would cost a Keystore call per step.

**Key.**

| Property | Value |
|---|---|
| Alias | `olc.approval.1` (rotation increments; debug variant `olc.approval.debug.1`) |
| Algorithm | EC, curve secp256r1; signature `SHA256withECDSA` |
| Purposes | `PURPOSE_SIGN` only. Digest `SHA-256`. |
| Auth | `setUserAuthenticationRequired(false)`: a tailor with chalk on their hands cannot be asked for a fingerprint per approval. The device lock still protects the phone. |
| Hardware | Try `setIsStrongBoxBacked(true)`; on `StrongBoxUnavailableException` retry without. If a StrongBox key is made but cannot sign, retire it and sign with one ordinary key; StrongBox is not tried again on this install. Read the achieved level from `KeyInfo.securityLevel` (API 31 and later, our minimum). |
| Attestation | Not requested (decision 0031): nothing in the app checks it, and it would not show who holds the phone. |
| Export | Non-exportable (private key never leaves the Keystore). The public key is copied to `signing_key.spki`. |

**Phone without hardware-backed keys.** The level is recorded as `SOFTWARE` in `signing_key`, in the `keyLevel` field of each signed payload, and on the card ("signed with a software key; weaker protection"). Signing still works. If key generation fails outright, the approval (or any other signed event) still goes ahead with `kid` and `signature` absent and `keyLevel` `NONE`; verification returns `Ok` with the warning `UNSIGNED_APPROVAL`, and the card says "not signed on this phone". The studio does not start marking from an unsigned approval (decision 0031); the customer approves again once signing works.

**Key loss.** Clearing app data or reinstalling deletes the key and the database together. If only the key is missing, old events still verify from `spki`; new approvals generate the next alias and a new `signing_key` row. A key that Android reports as invalidated, or whose signature does not verify against the stored `spki`, is replaced the same way. `spki` is trusted because it is in this database: whoever can write the database can replace it (08-privacy-security, "The approval record").

**Verification** (`OrderStore.verify`). Quick mode runs 1 to 6 and 8; deep mode (settings, and before a card is called verified) adds 7.

| # | Check | Failure code and message shown |
|---|---|---|
| 1 | Seq runs 0..n with no gap; row count equals `headSeq + 1` | `SEQ_GAP`: "Step N is missing from the record. Something was removed." |
| 2 | Re-canonicalise `payload`, compare to the stored bytes; `payloadHash` matches | `PAYLOAD_HASH`: "Step N (type) no longer matches what was saved." |
| 3 | Rebuild `body`, hash, compare `eventHash` | `EVENT_HASH`: "Step N was changed after it was saved." |
| 4 | `prev` equals `eventHash` of N−1 | `CHAIN_LINK`: "The record breaks at step N: it does not follow step N−1." |
| 5 | Replay the state machine over types and refs | `BAD_ORDER`: "Step N (type) cannot follow step N−1." |
| 6 | Signed types have a signature that verifies with the `spki` of `kid` | `SIGNATURE`: "The signature on step N does not match this phone's key." / `KEY_UNKNOWN`: "Step N was signed by a key this phone does not hold." |
| 7 | Every referenced blob present, bytes hash to the name | `BLOB_MISSING` / `BLOB_HASH`: "A file for step N (kind) is missing / was changed." A `PRUNED` blob is reported as `PRUNED`, not as failure. |
| 8 | `order.headSeq` and `headHash` equal the last event | `HEAD_MISMATCH`: "Later steps are missing from this order." |

Warnings, which do not fail: `CLOCK_JUMP` (same `boot`, but the wall clock moved by more than 60 s against `elapsedMs`, or went backwards), `SOFTWARE_KEY`, `UNSIGNED_APPROVAL`, `PRUNED`. Result type (undefined in the contract, so proposed): `ChainStatus = Ok(head: Sha256, signed: Int, warnings) | Broken(seq: Int, code, message)`. The first failing check names the first bad step; later steps are not trusted.

**Limits, stated to the user.** The chain can be shortened from the tail back to an earlier event and still verify; a card issued after that point then fails to find its hash. A modified app could sign false records with the phone's key; attestation shows which app created the key, nothing more. The clock is the phone's.

## 7. The approval card and PDF

The card is a rendering of `CARD_DOC`, a canonical document derived only from the record, so any phone with the record produces the same fields.

| Field | Source |
|---|---|
| Shop name, order label or number | `CARD_ISSUED` (`shopName`, `orderLabel` as printed); the order number from `order` |
| Date and time with offset | `t` and `tzMin` of the event at `forSeq`, printed as "17 Dec 2026, 3:45 pm (UTC+5:30)" |
| Approval kind | From the type of the event at `forSeq`: "Approved on the shop's phone", "Approved remotely, [channel], [note]", "Refused", or the watermark "NOT YET APPROVED" on a proposal card (never styled as the same) |
| Cloth photo with the chosen layout drawn on it | `APPROVAL_IMAGE`, the same bytes the customer saw |
| Intake condition | Flaw count, each flaw's note, from `FLAW_ADDED` with phase `INTAKE` |
| Chosen option | `variantId` name, relaxation, join and where it sits when worn |
| Stated basis line | Template below |
| Signing line | "Signed with a hardware key" / "software key" / "not signed" from the `keyLevel` of the event at `forSeq`; none on a proposal card |
| Short hash, app version | First 12 hex of `eventHash` of the event at `forSeq`, grouped `XXXX-XXXX-XXXX`, uppercase; `av` as "v0.1.0 (1)" |
| QR | See below |
| Footer | "The time is this phone's clock. The record shows what was shown and tapped on this phone." (08-privacy-security limits) |

**Stated-basis line** (FR-04), one function, same output on every phone, lengths always in millimetres:
`Checked on a 5 mm grid, turns 0° and 180°, guard band 6.5 mm, piece gap 3 mm, laid flat, table error 0.8 mm rms, cloth read by AI, whole cloth.` The grid is the one the answer came from (10, 5 or 2.5 mm; decision 0008). The fold clause is "laid flat", "one lengthwise fold", "gate fold" or "strip, then fold". A proof clause follows the grid when no layout was found: "no layout on this grid" (`NONE_ON_GRID`, TOO TIGHT), "no layout at any position" (`NONE_ANYWHERE`, NO FIT) or "search not finished" (`INCOMPLETE`, NOT DECIDED); with joins tried, "N joins tried" is added. The last clause is "partial cloth" when `partial` is true; when `accuracyMeasured` is false the clause "accuracy not yet measured" is added after the guard band figure; the reading clause is "by AI", "by classic edge finding" or "by hand".

**QR content**, plain text, no URL: `OLC1:<eventHash>:<cardHash>` with `eventHash` that of the event at `forSeq` and `cardHash` the SHA-256 of `CARD_DOC`. Example: `OLC1:cd448e66c4570a4d06cd362c87bbdde32340287e8648cf5179c7aee0b2ed5e4d:33e0fea8a99342c0200c51bcd3ee2eec763258e94c32321251e47111dbf2d03b`. 134 characters, which is a version 8 code (49 modules a side) at medium correction. It names the signed event and does not carry the signature: DER signature and public key would add over 160 bytes to a code that has to survive print. A phone with the record needs neither, and another phone gets both from the signature file (decision 0031).

**QR drawing.** OpenCV's `QRCodeEncoder`, byte mode, medium error correction; modules drawn as squares in the card and the PDF (0024). The app reads each code back before it prints it. If OpenCV does not load, the card says it has no code.

**PDF.** One A5 page: the approval JPEG embedded as is, text as vector, the same QR. Generated with `android.graphics.pdf.PdfDocument`; no library. Written to `cacheDir/exports`, shared through `FileProvider`. PNG and PDF bytes may differ between phones, so they are never recorded and never the verification anchor; `CARD_DOC` is.

**Re-verifying a card** (scan the QR, or type the short hash):
1. Look up `eventHash` (or the short prefix; more than one match is shown as a list).
2. Run deep `verify`. Any failure is shown with the codes in section 6.
3. Find the `CARD_ISSUED` event with that event as `forSeq` whose `card` ref equals the QR's `cardHash`, rebuild `CARD_DOC` from the record and that event's printed label and shop name, and compare hashes. No such event, or a different hash, gives `CARD_FIELDS`: "The card's details differ from the record."
4. Show the result: "Matches the record on this phone: order 42, approved 17 Dec 2026 3:45 pm", with warnings. For a proposal card the result states what followed: "This card is a proposal. Order 42 was approved remotely on 17 Dec 2026 3:45 pm", "was refused on ..." or "has no reply recorded". No match: `CARD_NOT_FOUND`: "No record on this phone matches this card. It was made on another phone or the order was deleted."

Re-verification checks the QR, not the picture. A card whose printed text was edited in an image editor is caught only by comparing it to the screen. This is stated on the verify screen.

**Signature file**, for a phone without the record: one canonical JSON file with the signed `body`, its `payload`, the `signature`, the `spki` and the `kid`. It is shared separately from the card. The other phone can check that this key signed this approval step, its time, its layout hash and its approval code. It cannot check whose phone holds the key, who tapped, the clock, the picture, the sizes, or whether the order was changed later. Those need the shop's phone. The customer compares the key ID and approval code with the shop's phone or card.

**What the studio's card prints today** (#302): order number, never the label; date and time; garment, sleeve change, cloth size and where it came from (tape, photo estimate or audited photo); the check's margins; the approval image; key level and key ID; approval code; app build; the QR code. `CARD_DOC` also names the cloth record by hash and carries its basis. The card of an approval after a `REMNANT_INTAKE` also says which pieces were cut before it, and its `CARD_DOC` leaves out the size entered for the uncut cloth: `clothHash` names the record with the size planned on. `APPROVAL_IMAGE` in the studio is a plain drawing of the approved layout, not the customer's view of it on the cloth photo, so the signature covers the layout and that drawing only (decisions 0026 and 0031). Not built: the shop name, remote, refusal and proposal cards, and typing the short hash.

## 8. Resume and crash safety

**Write order for one step** (`OrderStore.append`):

1. Take the order's append lock, read the head, build the payload, canonicalise, hash, and build `body` with `prev` from that head. The store, not the caller, fills these in (section 15).
2. Write each new blob to `tmp/<hash>.part`, `fsync`, rename to `blobs/<hash>.<ext>` (same directory tree, so atomic). Content-addressing makes a repeat harmless.
3. Sign the body if the type is signed (Keystore call outside the transaction).
4. One Room transaction: re-confirm `headSeq + 1 == seq` and the head hash; insert `blob` and `event_blob` rows; insert the `order_event` row; update the `order` projection; delete `order_draft`; for `CONSENT_TICKED`, insert the order and bump `nextOrderNo`.
5. Commit. Then publish to the `timeline` flow.

The database uses WAL with `PRAGMA synchronous=FULL` (set in `onOpen`), so a committed step survives power loss, not only process death. The commit in step 4 is the only point at which a step exists; before it, nothing refers to the files.

**On start** (`OrderStore.recover()`, before any screen):

| Finding | Meaning | Action |
|---|---|---|
| `tmp/*.part` | Write interrupted | Delete. |
| File in `blobs/` with no `blob` row | Crash between steps 2 and 4 | Delete. |
| `blob` row, file missing | Damage after commit, not a crash artefact | Keep the row; `verify` reports `BLOB_MISSING`. |
| `order.headSeq` behind the last `order_event` row | Crash after the event row but before projection (cannot happen inside one transaction; guards a future bug) | Rebuild the projection from events. |
| `order.headSeq` ahead of the events | Rows lost | Mark the order `DAMAGED`; do not append; offer export of what remains. |
| Directory `orders/<id>` with no `order` row | Crash during delete | Delete the directory. |
| `order_draft` older than its order's head | Stale | Delete. |

The UI resumes from `order.state` and the latest events (FR-10, US-806). A half-finished step (a capture whose event was never committed) is discarded, and the tailor is shown the previous screen with the draft restored. The still of an uncommitted capture is lost and the photo is retaken; this is the accepted cost, shown as "last photo was not saved".

The run log is written in separate, best-effort transactions and may contain entries for steps that never committed. That is intended: a refused capture has no event and still has a log line.

## 9. Deletion

| Action | What is removed | What is not |
|---|---|---|
| **Delete one order** | One transaction deletes `run_log_entry`, `event_blob`, `blob`, `order_event`, `order_draft` and `order` rows for the order and adds a `deletion_receipt`. Then `orders/<id>/` is removed recursively, then `cache/exports/<orderNo>` and `cache/previews/<id>`. After commit: `PRAGMA wal_checkpoint(TRUNCATE)`. | Cards the shop has already shared. The screen says so before the tap. |
| **Delete all orders** | The same for every order; the run-log entries with no order; `exports/` and `previews/` in full. | Shop settings, surveys, measured profiles, signing key, receipts. |
| **Reset app** (separate, with a typed confirmation) | Everything above plus settings, surveys, measured profiles, receipts, device reports, and the Keystore key (`deleteEntry`). | Shared cards, which can no longer be verified on this phone; the screen says so. |

`PRAGMA secure_delete=ON` is set so freed database pages are overwritten. Files are unlinked, not overwritten: on flash storage overwrites are not reliable, and the data sits under file-based encryption. State this plainly in the policy rather than promise erasure.

Crash during deletion: the database commits first; leftover directories are removed at start (section 8). Files can never outlive their rows by more than one launch.

**Retention prompt.** On a cold start, if any order's `closedMs` (or `lastActivityMs` for unfinished orders) is older than `retentionMonths`, and `lastRetentionPromptMs` is more than 30 days ago, show one dialog: "N orders are older than 12 months (about X MB). Review, Delete, Keep." Review lists them with date, label and size. Nothing is deleted without a tap. Unfinished orders are listed separately with a warning. "Keep" sets `lastRetentionPromptMs` to now. Deleting through the prompt writes a `deletion_receipt` with scope `RETENTION`.

**Compaction** is separate from deletion. `compactAfterDays` after `closedMs`, the app deletes the `STILL` and re-check `RASTER` files and marks the `blob` rows `PRUNED`, keeping hashes. The chain is untouched; `verify` reports `PRUNED` and `OrderStore.read` returns `Pruned` for such a file, which screens show as "photo removed to save space". The intake raster, approval image and all JSON documents are kept, so a card still verifies and can be re-rendered.

## 10. Schema versioning and migration

Three versions. **Database:** Room `version`, schema JSON exported to the repository, auto-migrations for additive changes, hand-written `Migration` otherwise, each tested with `MigrationTestHelper` from every released version. **Document:** `"v"` in each canonical JSON; a new version is written only by new code, old ones are read through an up-caster to the current in-memory type and never rewritten. **Canonicalisation:** frozen; changed only by decision record.

- `fallbackToDestructiveMigration` is forbidden in every build except one flagged `prototype-wipe`; a destructive fallback would delete approval records.
- A migration may add columns, tables and indexes and rebuild projections. It may not touch `payload`, `payloadHash`, `eventHash`, `signature` or any blob file.
- A database newer than the app: Room refuses; the app shows "This data was made by a newer version" and does not write.
- **Data freeze point.** Until the first build is installed on a phone holding real orders, schema changes may reset the database (Round 2 prototype and the Final loaner hold invented data only). From that build, version 1 is the baseline and every change migrates. The freeze is a decision record.
- A pilot backup format (a user-held encrypted archive of blobs and rows) is reserved as `exportVersion`; not designed here.

## 11. Run log

One row per record in `run_log_entry`, one JSON object per line when exported as JSONL. Not hashed. Field names are snake_case to match R1 section 4, and numbers may carry decimals. `kind` selects the schema.

**`INFERENCE`** (one per model call). The field list is owned by 03-cloth-reading-ai, section 8.7, and is repeated here only so the table is in one place; if the two differ, 03 wins:
`ts, order_id, capture_id, mode, stage, model_id, model_sha256, runtime_version, delegate_version, accel_requested[], accel_actual, delegate_status, nodes_delegated, nodes_total, cache_hit, init_ms, preprocess_ms, run_ms, postprocess_ms, prompts_n, mask_iou_pred, stability, edge_uncertainty_mm_p95, snap_accept_pct, snap_at_limit_pct, pss_mb_peak, thermal_status, thermal_headroom, battery_pct, soc_model, device_model, page_size`.
`stage` is `selftest`, `encode`, `decode` or `tile_encode`, so an encode and each decode are separate entries with their own `run_ms`; there is no `encode_ms` or `decode_ms[]`. The caller of the model writes the entry (`vision:reading`; `ml` for `selftest`). A `selftest` entry has no `order_id`, `capture_id` or `mode`. `init_ms` and `run_ms` come from `ml`; `preprocess_ms`, `postprocess_ms` and `prompts_n` come from the caller (03, section 8.7). The export is flat, whatever nesting the type uses. `soc_model` and `device_model` carry `Build.SOC_MODEL` and `Build.MODEL`. `fallback_reason` is added when the backend differs from the first requested: `soc_unsupported`, `delegate_load_failed`, `partial_delegation<90%`, `selftest_mismatch`, `checksum_mismatch`, `thermal_moderate`, `thermal_severe`, `user_forced`. In `CLASSIC` and `MANUAL` modes no `INFERENCE` entry is written, which is the evidence that the model was not opened.

**Other kinds**, sharing `ts`, `order_id` (nullable), `capture_id`, `app_version_code`:

| Kind | Fields |
|---|---|
| `CAPTURE_GATE` | `gates{blur_lapvar, glare_pct, tags_found, tags_expected, tilt_deg, shake_score, cloth_in_frame}`, `result` (`PASS`, `REFUSED`), `cause`, `action`, `attempt_n`, `auto_shutter_ms` |
| `RECTIFY` | `tag_size_err_ppm[6]`, `tag_pos_err_um[6]`, `rms_px`, `check_bar_err_um`, `base_guard_um`, `partial`, `result`, `cause` |
| `READING` | `mode`, `prompts_n`, `taps_n`, `corrections_n`, `edge_uncertainty_mm_p95`, `repeat_kind`, `repeat_confidence_ppm`, `seconds_total` |
| `SOLVE` | `variant_id`, `solver_version`, `basis{grid_um, turns[], guard_um, piece_gap_um, proof, joins_tried, fold_scheme}` (one entry per solve attempt, so `fold_scheme` is the scheme attempted), `nodes`, `millis`, `threads`, `verdict_kind` (`FITS`, `FITS_WITH_JOIN`, `TIGHT`, `NO_FIT`, `UNRESOLVED`), `min_clearance_um`, `join_kind`, `cancelled` |
| `STALE_CHECK` | `result`, `slide_um{dx, dy}`, `rot_microdeg`, `residual_um`, `threshold_um` |
| `BACKEND_SELFTEST` | `report_id`, `backends[]`, `chosen`, `reason` |
| `BACKEND_CHOICE` | `cpu_only`; written each time "Use CPU" is turned on or off (decision 0033) |
| `BACKEND_PATH` | `path`: every step from NPU to CPU in words, with its reason; written with a self-test asked for on the phone check (decision 0033) |
| `CLOTH_SIZE` | `source`, `outcome` (`ESTIMATED`, `REFUSED`, `SWITCHED_TO_TAPE`, `CONFIRMED`), `cause`; a manual order only (decision 0026) |
| `SESSION` | `event` (`START`, `STOP`), `build`, `report_id`, `thermal_status` |

Example `SOLVE`:

```json
{"kind":"SOLVE","ts":1797502401234,"order_id":"5f3c2a9e-8b1d-4c7a-9e02-6d41b7a0c3f8","capture_id":"c1","variant_id":"as_ordered","solver_version":"0.3.1","basis":{"grid_um":5000,"turns":[0,180],"guard_um":6500,"piece_gap_um":3000,"proof":"SAFE_LAYOUT","joins_tried":0,"fold_scheme":"FLAT"},"nodes":184211,"millis":1450,"threads":6,"verdict_kind":"FITS","min_clearance_um":9500,"join_kind":null}
```

Pruning: entries die with their order. Session entries (`orderId` NULL) keep the newest 500 or 30 days. A user export is JSONL through the share sheet.

## 12. Size estimates

All figures are estimates until measured on the iQOO 16 and a mid-range phone.

| Item | Arithmetic | Size |
|---|---|---|
| Still | 12 MP × 0.33 B/px (JPEG q95) | 4.0 MB |
| Raster | whole tag hull, 2940 × 2740 px at 0.5 mm/px (02 section 6.4) = 8.06 MP × 0.3 B/px (JPEG q90; per-megapixel size is an estimate) | 2.4 MB |
| Measured profile row | 9 fields, about 150 B; the raw sheet blob is about 20 KB | 20 KB per profile |
| Cloth record, pieces, board, chosen layout | 15 + 20 + 12 + 25 KB (outline 150 vertices × 30 B; 5 pieces × 2 polygons × 60 vertices × 20 B; 6 variants × 2 KB) | 72 KB |
| Approval image | 1600 × 1100 = 1.8 MP × 0.3 B/px | 0.5 MB |
| Event rows, run log | 30 × 600 B + 40 entries × 0.8 KB | 50 KB |
| Card PDF and PNG | Derived, in cache | 1.6 MB, transient |

Per order before compaction: intake 4.0 + 2.4 + 0.5 = 6.9 MB; three re-checks keeping raster and documents only, 3 × (2.4 + 0.07) = 7.4 MB; documents and rows 0.15 MB. **About 14.5 MB** (about 26.5 MB if re-check stills were kept, 14.5 + 3 × 4.0). After compaction (intake raster, approval image, documents, rows): 2.4 + 0.5 + 0.15 = **about 3.05 MB**. Measured profiles are per survey, not per order, and are not counted.

Budget for a shop doing 8 orders a week for 12 months (about 416 orders; an assumption to check in interviews): no compaction 416 × 14.5 MB = **6.0 GB**; compaction at 90 days 104 × 14.5 + 312 × 3.05 = **2.5 GB**; database alone 416 × 50 KB = **22 MB**. Limits: warn at 4 GB† of order data; refuse a capture under 300 MB free space with a one-action message; database under 50 MB at 500 orders.

## 13. Tests for this module

| Area | Case | Pass condition |
|---|---|---|
| Canon | 40 golden documents from the Python oracle: key order, `-0`, large ints, NFC vs NFD, control characters, empty lists, sets; parse and re-canonicalise each | Byte-identical on JVM and on device; re-canonicalising changes nothing; a `Double` reaching the writer is an error |
| Hash stability | The worked example in section 5; same cloth, order and guard solved on 1, 2 and 6 threads | Same `payloadHash`, `eventHash`, short hash and `inputsHash` on the JVM, the iQOO 16 and a mid-range phone |
| Tamper | Flip one byte of a payload, blob, `eventHash` or `prev`; delete the first, a middle and the last event; insert a forged event; swap two events; edit `tMs` | `verify` fails with the expected code at the right first bad seq |
| Tamper | Signature from another key, or truncated; truncate the tail past `APPROVED`, then check the earlier card | `SIGNATURE` or `KEY_UNKNOWN`; truncated chain verifies (stated limit) and the card gives `CARD_NOT_FOUND` |
| Signing | Software key (emulator); injected key-generation failure | Warnings `SOFTWARE_KEY`, `UNSIGNED_APPROVAL`; card text matches |
| Crash replay | Kill the process after each of the five write steps for every event type; copy database and files at each step boundary to simulate power loss | Orphans removed, head equals last committed event, order resumes on the previous screen with draft restored (US-806) |
| State machine | Every (state, type) pair | Legal accepted; all others rejected without writing |
| Deletion | Delete one order, then scan `files/`, `cache/`, database and WAL for its hashes, label and ids; kill between commit and directory removal; delete all; Reset app | No hit; other orders intact; receipt present; directory gone after next start; Keystore alias absent after Reset |
| Retention, compaction | Clock set 13 months ahead; compact then verify and re-render a card | One prompt, not repeated for 30 days, nothing deleted without a tap; `verify` Ok with `PRUNED`, `cardHash` unchanged |
| Card | Scan the QR from a rendered PDF; alter one `CARD_DOC` field | Match; `CARD_FIELDS` |
| Migration, clock, storage | Open every released schema and verify seeded orders; wall clock set back within a boot; fill to the free-space limit | Chains verify; `CLOCK_JUMP`; capture refused, orders intact |

## 14. Open items

1. If key generation fails, block the approval rather than leave it unsigned? (Decided in 0031: record it, label it on the card, and do not start marking from it.)
2. A shop-level anchor against tail truncation, for example each order's genesis carrying the previous order's head hash. Not in version 1.
3. Keep re-check stills (26.5 MB per order) or discard them (proposed, 14.5 MB)? Default `compactAfterDays` and the 8 orders a week assumption: confirm in interviews.
4. Remote approval: allow a screenshot (`EVIDENCE`) from the system photo picker, which needs no storage permission? Not in Round 2. Approval is by tap only in version 1 (decided).
5. JSON writer: hand-written (about 150 lines, no dependency, proposed) or a library.
6. Whether the customer label may hold a name; notice wording; counsel's view (08-privacy-security, "Before a public launch").
7. A user-held encrypted export for pilot backup, and what happens to cards if the key is lost.
8. Stated-basis line in millimetres always, or the shop unit (proposed).
9. Debug-build records: distinct alias and a "DEBUG" card watermark so test records are never mistaken for shop records.

## 15. Conflicts raised, and how they were settled (17 Dec 2026)

| # | Raised | Ruling |
|---|---|---|
| 1 | `OrderEvent` lacked `orderId`, `seq`, `eventHash`, `kid` | Added to the contract. `prevHash` is the previous `eventHash`. Clock fields and app version stay in the hashed body, not the contract type. |
| 2 | `OrderStore.append` took hashes and signature from the caller | The caller supplies an `EventDraft` (type, time, payload); the store fills the rest. |
| 3 | Undefined types | `ChainStatus` and `EventDraft` are in the contract. The sketches here stand for `EventType`, `Payload`, `LogEntry`, `Sha256`, `FileRef`; the owning specs define `Layout`, `Relaxation`, `Flaw` (with an id), `MeasurementAudit`, `BackendReport`. |
| 4 | State machine gaps | No separate approved state. READ to ORDERED takes two events. `ORDER_STOPPED` is allowed from READ, ORDERED, DECIDED and CUTTING with a reason. |
| 5 | Documents stored as files | Confirmed: documents are content-addressed files; rendered cards and previews are cache. |
| 6 | `Mm` as `Double` against hashed integers | All geometry that is stored, shown or verified is in whole micrometres; the solver verifies the integer values (01-system-architecture, "Quantised geometry"). |
| 7 | `SearchBasis.millis` and `nodes` | Logged, not hashed. |
| 8 | Signature scope | Confirmed: `APPROVED`, `APPROVED_REMOTELY`, `REFUSED`, `ORDER_COMPLETED`, `ORDER_STOPPED`. |
| 9 | Backup rule | Added to 08-privacy-security. |

Open items 1, 3 and 8 are settled as proposed here, except 8: the stated-basis line stays in millimetres (FR-08).
