# One Last Cut: risk register, kill criteria and assumptions log

Status: draft v1, 17 Dec 2026.

Owner: P keeps the register; A, V and P own the rows marked with their letter. Review at the end of each day from 17 to 20 Dec and again on 24 Dec before travel. Nothing here has been measured yet, so every likelihood is a judgement, not a result.

How to read it. L is likelihood and I is impact, each H, M or L. Exposure is L times I with H as 3, M as 2 and L as 1, and rows are ordered by it: R01 to R04 score 9, R05 to R21 score 6, R22 to R40 score 4, and the rest score 2 or 3. Source tags: KS1 to KS7 are the seven kill-shots in the [sceptic's review](../../../notes/round1-score-sceptic.md); D followed by four digits is a [decision log](../decisions/decision-log.md) entry; R1, R2, R4, R5, R7 are the research files; "PRD dep" is a row of the PRD dependency table; "concept must-be-true" is the last table in [concept v2](../product/01-concept-v2.md); "OQ" is a PRD open question; "build plan" is `Round2_Build_Plan.md`. Status is Open until a test or answer closes it.

## 1. Register

| ID | Risk | Category | L | I | Early signal | Mitigation | Fallback | Owner | Status |
|---|---|---|---|---|---|---|---|---|---|
| R01 | No development phone is decided, so no measured error, no latency numbers and no NPU rehearsal (PRD dep; R1 question 1; R7 matrix) | device | H | H | No phone in hand by the evening of 17 Dec | Borrow any Android phone for Round 2 (the build plan allows any); prefer a Snapdragon 8-series; probe screen logs SoC and camera table | Round 2 numbers on a borrowed phone, stated; NPU claims wait for the Final | A | Open |
| R02 | Three people and three days against a wide scope (KS7; build plan; PRD slices) | schedule | H | H | Fri 18 Dec gate missed: the phone disagrees with the hand-checked paper cases | Hold the Must, Should and Final line; a Should item ships only if it passes its test; box mode before drafted pieces if needed | Manual tracing as default; report the cases actually run; submit on Sun 20 Dec as planned, earlier if the portal shows an earlier time | P | Open |
| R03 | Fewer than three interviews with numbers, and no pilot shop named, by the deck; impact and business slides rest on assumptions (PRD dep; R5 question 1; KS "no tailor evidence") | business | H | H | None booked by the morning of Fri 18 Dec | Warm introductions first; script and sheet in [the field kit](06-field-kit-and-interviews.md) | Two by phone plus a team member timed by hand, said plainly in the deck (build plan) | P | Open |
| R04 | A lifted or curled cloth edge projects outward, so the cloth measures long: a wrong fit (R2 error row 8; KS2) | measurement | H | H | Test 3 lifted-edge error above half the guard band | 40 degree incidence gate; weights and hand-smoothed edges; edge uncertainty widens the guard; per-photo refusal | Base guard to 10 mm; refuse photos with a visible lift | A | Open |
| R05 | Worst measured error over 2.5 mm forces a 10 mm guard and ordinary orders refuse (concept must-be-true 1; D0004; D0007; PRD objective) | measurement | M | H | Test 2 or 3 worst above 2.5 mm; straight-edge line fit above 1 px | Steel-tape table survey; ChArUco calibration if the straight-edge test fails; tighten the angle gate; shrink the field | 10 mm guard and fewer fits, stated; above 5 mm shrink the field or stop claiming measurement | A | Open |
| R06 | Any wrong fit on the 20-case real-cloth set (concept must-be-true 3; NFR-01; build plan gate) | solver | M | H | One wrong fit in any run | Exact polygon verification, conservative raster, guard band; blind answer key; rerun before every release | Fix it, or remove that cloth type from scope and say so | V | Open |
| R07 | Automatic outline within the guard of a manual outline on fewer than 8 of 10 photos (D0006 Proposed; concept must-be-true 2) | vision | M | H | Capture sheet under 8 of 10, or more corrections than tracing by hand | Edge snap within 3 mm on the full-resolution raster; classic mode against the mat; tap to correct | Manual tracing becomes the default and the AI assists (D0006) | V | Open |
| R08 | Segmenter mask is as coarse as the 5 mm grid, so edges are wrong by a cell (R1 risk 5; R2 error row 10) | vision | M | H | Test 4 AI without refinement above 2.9 mm | Full-resolution gradient snap; per-segment uncertainty widens the guard only where doubtful | Classic edge against the mat on plain cloth; manual outline | V | Open |
| R09 | The search is too slow on a real phone: the per-node cost is an estimate until timed, and cases just below the fit threshold are the slow ones (R3 9; D0008; NFR-03) | solver | M | H | Threshold walk over 3 s on the dev phone; layout decision over 1 s flagship or 3 s mid-range at the 90th percentile; many NOT DECIDED | 10 mm pass before 5 mm; pushed-layout rule; four threads; time budget returns NOT DECIDED; native bit kernel behind one interface as plan B | Box mode with draft rectangles; state the resolution | V | Open |
| R10 | Tailors do not fold or draft as the sources say, or reject fold-mode instructions; fold direction unknown (KS5; D0009; concept must-be-true 4; OQ2) | domain | M | H | Q6 and Q7 contradict fold and half-piece planning | Four ways of folding with the flat layout as the fallback (D0009); interview a boutique cutting master | Narrow to boutiques that use patterns; change the instruction grammar | P | Open |
| R11 | Fewer than 2 of 3 boutiques would pay Rs 299 a month (concept must-be-true 5; R5 stop rule; untested) | business | M | H | Interview Q15; pilot week-2 question | Sell the approval record, not the layout maths; price shown and labelled untested | Re-position as a free training tool, or stop (R5) | P | Open |
| R12 | Short or flawed cloth is too rare to matter; there is no frequency data (KS6; R4 section 7; concept objection) | business | M | H | Q2: no events in three months at two of three shops | Lead with the check before the first cut on every order, not the rescue; yardage advisor (W9) | Lead with the approval record and yardage | P | Open |
| R13 | Install path on the loaner is blocked: accounts, USB prompt, no ADB (R7 risk 1; PRD dep) | device | M | H | No organiser answer by 22 Dec; rehearsal fails on a vivo phone | Three install paths rehearsed and timed; no account on the device; ask now | File transfer and the on-device installer; ask an organiser at minute 15 | A | Open |
| R14 | The live demo fails in front of the jury (runbook) | device | M | H | Any crash in a rehearsal | Screen recording at hour 4; physical template check; judge-run demo twice before the freeze | Play the recording and continue with the templates | P | Open |
| R15 | Round 2 format is known since 18 Dec (five links, team video 60 to 120 seconds); the deadline time is not confirmed, and the organiser questions about the Final are unanswered (R7 risk 7; OQ4; PRD dep) | schedule | M | H | No answer by noon on 19 Dec | Ask now; have a complete package ready by the evening of 19 Dec in case the portal closes early; the plan is Sun 20 Dec | Submit the five links by 14:00 on Sun 20 Dec; save the confirmation | P | Open |
| R16 | Native libraries not 16 KB aligned crash on a 16 KB device; OpenCV 5.0.0 shipped one unaligned; MediaPipe and LiteRT may clash (R7 risk 4; R1 risk 11; NFR-06) | device | M | H | `zipalign -c -P 16` fails; a library fails to load | Pin OpenCV 4.14.0; NDK 28.2; alignment check in the build this week; MediaPipe only if needed | Install the verified build from the stick | A | Open |
| R17 | Join allow-list wrong or not accepted. No source documents joins, and R4 ranks lining substitution first while D0011 omits it (D0011 Proposed; R4 section 5; OQ1) | domain | H | M | Q12: a listed join refused, or an unlisted one named | Allow-list is data; ask Q12 in every interview | Drop the refused join; offer visible design changes instead | P | Open |
| R18 | Marker sheets wrong: printed at the wrong scale, lifting, or mounted on board (R2 risks; markers are never mounted, decision 0003) | measurement | H | M | Bar off by more than 0.5 mm; survey RMS above 1.0 mm; tag size off by more than 0.5 % | Print at 100 % and check at the shop; tape all four sides; refuse the photo | Reprint; flat paper rather than board | P | Open |
| R19 | Glare, clipped highlights, glossy silk, zari or brocade defeat the outline and repeat; a judge may bring one (R2; PRD out of scope) | measurement | H | M | Clipped pixels over 1 % in the gate; repeated refusals | Matte test cloth, diffuse light, no flash, exposure compensation, gate refuses | Say the limit aloud; show the refusal as safe behaviour | A | Open |
| R20 | Drafting formulas disagree with a real blouse; sources conflict and contain misprints (R4 section 3; D0010; OQ7) | domain | H | M | A finished blouse differs from generated pieces beyond tolerance | Self-check each generated piece for S, M, L; allowances editable; cross-check with the Zarapkar book | Boutique's own measurements override; box mode | V | Open |
| R21 | The market is thin: about 11 million tailors earning about Rs 6,000 a month at the median; a stand-alone subscription is small (R5) | business | H | M | Pilot shops expect it free | Say so in the deck; boutiques first; channel and training schools | Free for tailors; channel deals from month 7 | P | Open |
| R22 | The AI is judged decorative (KS4; D0012) | vision | M | M | Capture sheet: AI over half the manual time; the uncertainty band changes no answer | Time the three modes; show the band changing an answer; cut verification | Claim only reading the cloth with no taps | V | Open |
| R23 | Capture-gate thresholds untuned; the 40 degree gate may be unlivable for a 1.1 x 1.0 m cloth (D0004 thresholds Proposed; R2 OQ2) | measurement | M | M | The auto-shutter rarely fires; many retakes | Day-one posture test; tune on 20 sharp and 20 shaken frames | Shrink the cloth field; manual shutter with a refusal check | A | Open |
| R24 | Too many missed fits from the guard, the 5 mm grid and the conservative raster; the Round 1 model refused 108 of 122 (D0008; PRD target under 2 of 20) | solver | M | M | Two or more missed fits in 20 | Coarse to fine; guard spent only where doubtful; option board shows the smallest relaxation | Report missed fits as measured; show the shortfall in mm | V | Open |
| R25 | Hard cloth defeats reading: dark cloth on the dark mat, busy sari borders, irregular prints (R2; R1 risk 7; D0017) | vision | M | M | Failure on the dark piece or the bordered sari | Reversible mat or white sheet; tailor confirms the border; repeat entered by hand | Manual tracing; irregular prints out of scope, rule off and labelled | V | Open |
| R26 | NPU delegate fails on the new chip or delegates under 90 %; no profile job; no team-owned AI Hub account (R7 risk 2; R1 risks 1 to 3; D0005; PRD dep) | device | M | M | No profile job by 24 Dec; hour-4 self-test under 90 % | Account owned by the team; profile job on SM8975; delegate version pinned; three-backend chain | GPU or CPU, logged and said in the pitch | V | Open |
| R27 | A shop will not do the table survey, or the sheets drift and tag positions go stale (D0003; OQ1; R2 OQ1) | measurement | M | M | Residuals creep; survey RMS above 1.0 mm | Five-minute survey; sheets taped flat; per-photo residual check | Re-survey; marker rails later | A | Open |
| R28 | Cut verification, chalk check and moved-cloth detection unreliable on prints (KS2 chalk; D0015; Should and Final items) | vision | M | M | Cloth-dragged test not detected every time; false alarms | Detect shape change, not motion; chalk check on plain cloth only; each feature behind a switch | Drop from the claims; ask for a new photo | V | Open |
| R29 | The tailor cannot see or hear the answer while marking (KS3; D0014) | domain | M | M | Usability task T5: phone ignored or tape distances misread | Spoken tape distances in English and Hindi; phone on the table; large text | Printed plan, or mirror to a second phone (build plan option) | A | Open |
| R30 | Shops will not put a dark mat and taped sheets on the cutting table (D0018 Proposed; OQ3) | domain | M | M | Q14 answers | Cheap and removable; ask in every interview | AI-only reading; dot-lattice mat on the roadmap | P | Open |
| R31 | iQOO 16 camera surprises: stills capped, ultrawide not exposed, distortion keys missing, India unit differs from the China spec (R7 risk 3; R2) | device | M | M | Hour-0 probe shows other sizes or null keys | Design already assumes the main camera at 12 MP; characteristics dump; straight-edge test | No design change; log it | A | Open |
| R32 | HackTracker unknowns: what counts as an agent step, whether the camera is observed; heat and battery in a long session (R7 risk 5; D0012; NFR-10) | device | M | M | Organisers silent; thermal rise in the 15-minute session | Camera only on the capture screen; no inference on preview; no wake locks; ask the organisers | Accept a lower score on step counting; report the device table honestly | A | Open |
| R33 | Venue light and table differ from rehearsal, so the guard measured earlier no longer holds (R7; runbook) | measurement | M | M | Hour 1:00 to 2:00 error test above the home value | Repeat test 2 at the venue; diffuse panel; matte cover; spare marker sets | Use the venue's measured guard; exposure lock | A | Open |
| R34 | The app fails or throttles on mid-range or low-RAM phones; "any Android phone" is untested (NFR-06; R7 test-device matrix) | device | M | M | Out-of-memory kill; verdict over 5 s on mid-range | Unload models; GPU and CPU paths; one run on a low-RAM phone | State the minimum phone | A | Open |
| R35 | The hand answer key is wrong or built to pass, so the headline test is unsound | solver | M | M | Two people disagree on a key; every case passes first time | Blind key; two ring sizes; slack recorded; provable no-fit cases | Re-key; report the set as unreliable | P | Open |
| R36 | "It already exists": HideNest, Lectra, Gerber, Smart Tailor, PacCAM, Fabricaide; HideNest could add woven rules or Android (KS1; business doc: timing, not a moat) | competition | M | M | A judge names a product | Credit them; the narrow claim in the concept; corrected prior-art table | Present it as an integration for a new user | P | Open |
| R37 | Over-claiming in the video or deck, or real customer data or branded cloth appearing (concept "never say"; build plan rules; privacy doc) | legal | M | M | Review finds "first", "saves X %" or "legally valid"; any real name | One P review against the never-say list; invented orders only | Cut the line; re-record | P | Open |
| R38 | DPDP: the shop is the data fiduciary; whether the app maker is one is unsettled; main duties from about May 2027 (R5 section 8) | legal | M | M | A pilot shop asks for terms | No cloud copy, no analytics, delete-all, consent line | One-hour counsel review before any public launch | P | Watching |
| R39 | The approval record is read as legally valid; Section 63 of the Bharatiya Sakshya Adhiniyam 2023 needs a certificate (R5; D0013) | legal | M | M | Card wording says "valid" or "proof" | Say "supports your case"; state the clock and tap limits | Remove the wording | P | Watching |
| R40 | Licences: QNN delegate redistribution, AI Hub assets, MobileSAM; every library credited (R1 risk 8; D0005; NFR-12) | legal | M | M | Licence text unread; an entry missing from `THIRD_PARTY.md` | Read both licences; credit every library and model | Self-export TFLite from Apache source | V | Watching |
| R41 | Old or weak cloth tears after an approved plan and the shop blames the app (KS silk; PRD out of scope) | domain | L | H | Old silk in customer orders | Tailor marks weak areas; intake condition record; no "guarantee" wording | State the scope on the card | P | Watching |
| R42 | No offline Hindi voice on OriginOS or the loaner (R7; R1 risk 10; D0016 Proposed) | device | M | L | Engine list shows no Hindi voice | Bundle a voice; check on any vivo phone | English speech plus the visual plan | A | Watching |

## 2. Top five this week

| Rank | Row | Why now | Trigger that escalates it |
|---|---|---|---|
| 1 | R01 phone | Every measured number, the error table and the device table need one | No phone in hand by the evening of 17 Dec. P asks the organisers about the loaner and A and V borrow any Android phone on 18 Dec |
| 2 | R04 and R05 measurement | The whole claim rests on it, and the build plan's day-one gate is already a day late | Test 2 worst error above 2.5 mm, or the lifted-edge state above half the guard, by noon on Fri 18 Dec. Above 5 mm: shrink the field and tell the team that measuring is the problem |
| 3 | R03 interviews | Business viability is 20 of the 100 Round 2 points and the deck's impact slide uses the same numbers | Fewer than one interview done by the evening of Fri 18 Dec, or fewer than three by noon on Sat 19 Dec. Switch to the phone fallback and the timed team member |
| 4 | R06 and R07 wrong fits and outline gate | Zero wrong fits is the release rule; the outline gate decides whether the AI or the hand leads | Outline within guard on fewer than 8 of 10 on Fri 18 Dec: manual becomes the default. Any wrong fit not fixed by the evening of Sat 19 Dec: that cloth type leaves scope |
| 5 | R02 schedule | One missed day removes the test run | Fri 18 Dec close: the layout does not agree with the hand-checked paper cases. Cut the Should items and use box mode. Sat 19 Dec noon: no full 20-case run under way. Submit with the number actually run |

## 3. Kill criteria

### 3.1 Narrow scope (the team decides, P records, same day)

| Condition | Action | Source |
|---|---|---|
| Worst error at most 2.5 mm | Base guard 5 mm; PRD objective met | R2 section 5.3; NFR-02 |
| Worst error over 2.5 mm and at most 5 mm | Guard 10 mm; tighten the angle gate or shrink the field; fewer fits, said plainly | D0004; R2 |
| Worst error over 5 mm | Shrink the field; if still over, drop the measured-fit claim | Build plan day gate |
| Outline within guard on fewer than 8 of 10 | Manual tracing is the default; AI assists | D0006; build plan |
| Any wrong fit that cannot be fixed | The cloth type leaves scope (prints, borders) | NFR-01; build plan |
| Missed fits 2 or more of 20 | Report; coarse-to-fine; do not loosen the guard | PRD objectives |
| AI capture over half the manual time | Say so; claim only the zero-tap region and the uncertainty band | PRD objectives |
| Print repeat not found | Tailor enters the repeat; irregular prints out of scope | Build plan; D0017 |
| A listed join refused by interviewees | Remove that join from the allow-list; offer design changes instead | D0011 |
| Mat refused by shops | AI-only reading; dot-lattice mat on the roadmap | D0018 |
| NPU under 90 % delegated or fails | GPU or CPU, logged | D0005 |
| Search over budget | Coarser grid, NOT DECIDED on timeout, state the resolution | D0008; build plan |
| Fewer than three interviews | Two by phone plus a timed team member, said in the deck | Build plan |

### 3.2 Stop the idea, or the boutique business

Taken from concept v2 ("What must be true"), the pilot in the business document and R5. These are decided on the evidence by the whole team, not by one person, and only after the sheets in [the field kit](06-field-kit-and-interviews.md) are filled.

| Condition | Then | Source |
|---|---|---|
| The worst error forces a margin that makes ordinary orders fail | Stop: the central promise is false | Concept must-be-true 1 |
| Automatic reading needs more correction than tracing by hand | Stop selling AI; the product is the engine, the approval and manual capture | Concept must-be-true 2 |
| A wrong fit that cannot be fixed or scoped out | Stop until fixed; it is the product's one promise | Concept must-be-true 3; NFR-01 |
| Tailors reject fold-mode instructions, or every join | Stop for tailors; re-test with boutiques that use patterns | Concept must-be-true 4 |
| Fewer than 2 of 3 boutiques say they would pay Rs 299 a month after two weeks | Stop selling to boutiques; re-position as a free tool for training schools | Concept must-be-true 5; R5 section 7 |
| Fewer than two pilot shops use it on more than half their eligible orders | Pivot to training schools or stop | R5 section 7; business doc |
| A pilot shop says the approval photo does not change how it handles customers | Pivot to training schools or stop | R5 section 7 |
| Any pilot wrong fit that would have ruined cloth | Stop the pilot; fix and restart | R5 section 7 |
| Fewer than 40 paying shops by month 6, or 150 by month 12 | The boutique subscription stops | R5 section 6; business doc |

## 4. Assumptions log

Evidence levels: measured (we measured it), sourced (a document says so, with the tag from the research file), estimated (arithmetic or judgement), assumed (no evidence). Nothing is measured yet. Dates are the day the assumption must be resolved.

| # | Assumption | Evidence | Test that would confirm it | Resolve by |
|---|---|---|---|---|
| A1 | Camera chain error is about 1.1 mm and, with the cloth, about 1.5 mm; worst 2.5 to 3 mm (R2 section 5) | Estimated | Steel-rule tests 2 and 3, 90 readings | 18 Dec |
| A2 | The vendor image is already distortion-corrected, and residual distortion is at most 1 px | Sourced (Android reference) and estimated | Straight-edge test 1; read the distortion mode from metadata | 18 Dec |
| A3 | A 12 MP still gives about 0.45 mm per pixel and is available from the main camera | Estimated | Probe screen: still sizes, camera ids | 18 Dec; again 26 Dec |
| A4 | A 40 degree incidence gate is livable for a 1.1 x 1.0 m cloth | Assumed | Day-one posture test; auto-shutter fire rate | 18 Dec |
| A5 | Printed sheets are accurate to 0.5 mm per bar; the survey RMS is at most 1.0 mm | Estimated | Test 0 | 18 Dec |
| A6 | A lifted edge is the unsafe direction and an interior wrinkle is the safe one | Estimated (R2 arithmetic) | Test 3, three cloth states | 18 Dec |
| A7 | MobileSAM with the marker-frame box prompt gives an outline within the guard on 8 of 10 photos | Assumed | Capture-mode sheet, 10 cloths | 19 Dec |
| A8 | Edge snap reduces outline error to 0.5 to 0.9 mm | Estimated | Test 4 with and without refinement | 19 Dec |
| A9 | The layout decision finishes inside 1 s on a flagship and 3 s on a mid-range phone at the 90th percentile; shutter to verdict inside 2 s and 5 s (performance doc) | Estimated from the R3 prototype's node counts | Timed run on the 20 cases on two phones | 19 Dec |
| A10 | Zero wrong fits on real cloth | Assumed | 20-case set against blind keys | 19 Dec |
| A11 | Tailors fold, draft and cut pairs as the sources say | Sourced (snippet and hobby blogs, R4) | Interview Q6, Q7, Q8 | 19 Dec |
| A12 | A blouse piece is about 0.8 m, tight for full sleeves and larger sizes | Sourced (R4, page read) | Interview Q4; test cases F3, F4 | 19 Dec |
| A13 | The three listed joins are accepted; customers approve them | Assumed (R4: no source) | Interview Q12 | 19 Dec |
| A14 | Our drafting formulas match a real tailor's blouse | Sourced but conflicting (R4) | Measure one finished blouse; compare pieces | 19 Dec |
| A15 | Cloth is short or flawed often enough to matter | Assumed (R4: no frequency evidence) | Interview Q1 to Q3; pilot order log | 19 Dec; pilot |
| A16 | Shops will use a dark mat and taped sheets | Assumed | Interview Q14; pilot | 19 Dec; pilot |
| A17 | One disputed order costs Rs 10,000 or more | Sourced (consumer-commission awards of Rs 7,000 to Rs 32,000, snippet) | Interview Q3; pilot summary | 19 Dec; pilot |
| A18 | A boutique would pay Rs 299 a month for the approval record | Assumed | Interview Q15; pilot week-2 question | 19 Dec; pilot end |
| A19 | About 8,000 to 15,000 addressable boutiques | Assumed (business doc) | Hand count of boutiques in one city (R5 question 6) | Before the deck |
| A20 | The QNN delegate loads on the Snapdragon 8 Elite Extreme Gen 6 and delegates at least 90 % | Sourced for the 8 Elite Extreme Gen 6 through AI Hub, not for our model | AI Hub profile job with our `.tflite`; self-test on the loaner | 24 Dec; 26 Dec |
| A21 | The loaner accepts an install by ADB or file transfer with no account | Assumed (terms silent) | Organiser answer; rehearsal on a vivo phone | 24 Dec |
| A22 | An offline Hindi voice exists on the target phone | Unknown | Engine and voice list on a vivo phone | 18 Dec; 26 Dec |
| A23 | The on-device-only app maker is not a data fiduciary under DPDP | Assumed (unsettled in R5) | One-hour counsel review | Before any public launch; main duties from about May 2027 |

## 5. Coverage check

Every source item has at least one row. If a new decision, kill-shot or dependency is added, add its row here first.

| Source | Items and rows |
|---|---|
| Sceptic kill-shots | KS1 R36; KS2 R04, R05, R19, R28; KS3 R29; KS4 R22; KS5 R10; KS6 R12; KS7 R02. "Would a boutique pay" is R11 |
| Proposed decisions | D0004 thresholds R23 (and R05); D0006 R07; D0008 R09 and R24; D0011 R17; D0016 R42 (trade words are interview Q16); D0018 R30 |
| PRD dependencies | Dev phone R01; marker kit R18; three interviews R03; AI Hub account R26; Round 2 limits R15; organiser answers on the loaner R13 |
| R2 risks | Printer scale and lifting R18; oblique and lifted cloth R04; low-resolution mask R08; HAL quirks R31; dark cloth R25; glare R19; OpenCV pin R16; ARCore is not depended on, so no row |
| R4 gaps | Joins R17; formulas R20; frequency R12; fold and workflow R10; weak fabric R41 |
| R5 | Willingness to pay R11; thin market R21; DPDP R38; evidence wording R39; pilot access R03 |
| R7 and R1 | Install R13; NPU R26; camera limits R31; 16 KB R16; HackTracker R32; TTS R42; deadline R15; licences R40; mid-range phones R34; phone choice R01 |

### Final-day failures (26 and 27 Dec)

These are the runbook's "if things go wrong" cases, each tied to a row so the response is decided before the day.

| What happens | Row | First response |
|---|---|---|
| Cannot install by ADB | R13 | Wireless debugging, then file transfer; ask an organiser at minute 15 |
| A native library fails to load | R16 | Read the page size on the probe screen; install the 16 KB-verified build |
| NPU fails or delegates under 90 % | R26 | GPU path, logged with the reason; say so in the pitch |
| Stills capped or ultrawide missing | R31 | No change; the design assumes the main camera at 12 MP |
| Venue light causes glare | R19, R33 | Diffuse panel, matte cover, exposure lock; the gate refuses a bad photo |
| A judge brings glossy silk or brocade | R19 | Show the refusal and say the limit aloud |
| Live demo fails | R14 | Play the hour-4 recording and finish with the templates |
| Heat or battery in the 15-minute session | R32 | Release camera and models when idle; report the figures as measured |

## 6. Review rhythm

1. End of each day from 17 to 20 Dec: P updates status and the likelihood of any row that a test or interview touched, and moves a row to Closed only when its early signal has been checked, not when it has not fired.
2. A row whose early signal fires is escalated the same day, using the triggers in section 2 for the top five and the narrowing table in 3.1 for the rest.
3. 22 Dec, when the top 15 are announced: re-score every device and Final-day row. 24 Dec before travel: confirm R13, R16 and R26 are closed or have a stated fallback.
4. Closed rows are kept, with the date and the evidence that closed them, so the deck's limits slide can be written from the register.
