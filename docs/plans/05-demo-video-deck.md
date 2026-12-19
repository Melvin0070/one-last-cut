# Demo, video and deck

Status: draft v1, 17 Dec 2026. Owner: P. Round 2 is scored from the repository, a team video and a deck by a mentor panel on 21–22 Dec. The portal asks for five links, listed next (form text read 18 Dec).

**For today’s recording and submission, use the [Round 2 handoff](10-round2-handoff.md).** The feature beats below are goals, not claims about the APK.

## What the portal asks for

| # | Link | Portal requirement | Ours |
|---|---|---|---|
| 1 | Prototype | A web app, an APK or a Play Store link that works on a phone | Signed release APK, downloadable without signing in. A release on a private GitHub repository is not; use a Drive link if the repository stays private |
| 2 | Demo video | The prototype working; YouTube, Loom or Drive. No length given | The continuous take below, about three minutes |
| 3 | Team video | **60 to 120 seconds**, everyone on the team, who you are and why you built this; YouTube, Loom or Drive | The team video below, aimed at 90 seconds. The rubric's 10 presentation points name this video |
| 4 | Code repository | GitHub or GitLab, public or with the organisers added by Dec 20 | Private on 18 Dec. Decide by Sat 19 Dec: make it public, or add the organisers. Public also exposes these planning documents |
| 5 | Pitch deck | Google Slides, a PDF on Drive, or similar | PDF on Drive, anyone with the link |
| + | Anything else (optional) | Up to 1000 characters: a test login, what works and what does not yet | Filled in; see below |

The portal screenshot shows Dec 20, 23:59. The team target is the evening of Dec 19 IST.

## What Round 2 scores, and the evidence for each line

| Criterion | Points | What we show | Where |
|---|---|---|---|
| Technical merit and feasibility | 35 | Measured error table and the guard band derived from it; 20 real-cloth cases with wrong fits and missed fits; complete search with a stated resolution; re-plan after a cut working on the phone; tests in CI against an independent oracle | Demo video beats 2, 4, 6; deck slides 5–7; repository |
| Innovation | 20 | Option board; fold-aware planning in drafting grammar; guard band that widens where the model is unsure; customer-approved join. Prior art named and credited | Deck slides 3, 4, 8 |
| Business viability | 20 | Interview numbers; first buyer; free check and paid approval record at a stated, untested price; pilot with a stop rule; the honest size of the market | Deck slides 9–10 |
| Phone readiness | 15 | Release build, aeroplane mode visible, no internet permission, backend chip and log, 15-minute device table, runs on a second phone | Demo video beats 1, 7; deck slide 7 |
| Presentation, on the team video | 10 | All three of us on camera, why we built it, one real clip and one measured number, inside 120 seconds | Team video |

Rule for every number: it is on a result sheet in `testdata/field/`, or it is not in the deck.

## The demo video

The portal gives no length; we hold it to three minutes. One continuous take on a second phone or camera; the demo phone's screen is readable or shown picture-in-picture from a screen recording made in the same take. No cuts inside the demonstration. Invented order details; unbranded cloth.

| Beat | Seconds | On screen | Said |
|---|---|---|---|
| 0. Problem | 0–15 | A bordered blouse piece, a tape, chalk | "A customer brings her mother's sari. This blouse piece is 80 centimetres. Will it make the blouse she wants, with the border on the sleeves? Today the first cut decides." |
| 1. Offline | 15–22 | Status bar in aeroplane mode; the six markers on the table | "Any Android phone, no signal, nothing leaves it." |
| 2. One photo | 22–45 | Gates turn green; the phone vibrates and captures; outline, border and repeat appear; the residual and guard band are visible | "One photo. The phone measures the cloth to within N millimetres here and finds the outline and border by itself." |
| 3. The order | 45–60 | Measurements entered; pieces drawn on the fold | "The measurements the tailor already takes. Pieces drafted on the fold, the way tailors cut." |
| 4. The board | 60–90 | Option board: as asked misses by a stated amount; elbow sleeves fit; with one under-arm join fits. Tap an option: pieces filled with the real cloth | "Not a yes or no. Every version this cloth can still make, each one checked. 'No fit' means a complete search found none." |
| 5. Approval | 90–105 | Phone turned to a teammate playing the customer; join shown where it sits when worn; tap approve; card appears | "The customer approves the join before it exists. That record stays with the order." |
| 6. Cut, flaw, again | 105–140 | Spoken instructions; one sleeve cut; someone off-camera names where to stick the flaw; new photo; new board | "After every cut, a new photo and a new answer. The flaw goes wherever you say." |
| 7. Proof | 140–165 | Transparent template laid on the marked piece; then the capture-mode switch: AI, classic, manual with their times; the backend chip | "Marked from spoken distances, checked against a template. And the same capture with the AI off: N seconds against N." |
| 8. Limit and ask | 165–180 | Result table | "Twenty real-cloth cases, zero wrong fits, N missed. It does not judge drape or find weak silk; the tailor does. Next: two boutiques for two weeks." |

Shot list for P: table from above before the take; the kit; the result sheets. Record two full takes; submit the better one. Keep the raw files.

## The team video

60 to 120 seconds is a hard limit; aim for 90. All three on camera. Cuts are fine here; the continuous-take rule is for the demo video only.

| Seconds | On screen | Said |
|---|---|---|
| 0–15 | All three at the cutting table | Names, and what each of us did |
| 15–40 | P with a bordered blouse piece | Why we built this: what a tailor told us, quoted only if they agreed. With no interview, say why the problem caught us and claim no tailor evidence |
| 40–65 | Clip from the demo video: board, then approval | "Before the first cut, the phone shows what this cloth can still become, and the customer approves it." |
| 65–80 | A and V with the phone | The hardest thing we solved, and one number from a result sheet |
| 80–90 | All three | Who pays first, one limit, what we do at the Final |

## The optional 1000 characters

Write it on Sunday from the result sheets, in this order: no login needed; how to try it without the marker kit; what works; what does not yet; known limits. The kit matters: a judge with only the APK has no markers or cloth, so the app needs a bundled sample cloth that runs the whole flow, labelled as a sample.

## The deck

Twelve slides, PDF. One idea per slide; numbers from sheets.

| # | Slide | Content |
|---|---|---|
| 1 | Title | One Last Cut. "Before the first cut, the phone shows what this cloth can still become." Track, team |
| 2 | The problem | Customer cloth cannot be rebought; a blouse piece is about 0.8 m; where the border lands is decided by the first cut. One quote from an interview |
| 3 | The product | Three moments: intake, decide, cut. One screenshot each |
| 4 | What is new | Option board; fold-aware drafting grammar; customer-approved join; re-check after every cut. Prior art credited in one line each: HideNest, Lectra, Smart Tailor |
| 5 | How it works | Pipeline in one picture: photo → measured plan → cloth record → pieces → complete search → board → approval → instructions |
| 6 | Accuracy | Error table from the steel-rule test; the guard band; why a lifted edge is the unsafe direction; what is refused |
| 7 | Results on the phone | 20 real-cloth cases: wrong fits, missed fits, time to answer. Capture modes: AI, classic, manual. Device session: latency, memory, heat, battery. Backend that ran |
| 8 | Where the AI is necessary | Reads the cloth with no taps; sets the margin where it is unsure; checks each cut. "The decision is geometry, and we say so" |
| 9 | Who pays | Interview numbers. Boutiques first. Free check, paid approval record at Rs 299 a month, labelled untested |
| 10 | Market and plan | 11 million tailors, median self-employed income about Rs 6,000 a month, so boutiques first and channels later. Two-week pilot, pass and stop rules |
| 11 | Limits | What version 1 does not do. What would stop us |
| 12 | The Final | NPU path on the iQOO 16, tiled edges, cut verification, the judge-run demo. Repository link |

Backup slides: prior-art matrix; solver completeness and oracle testing; privacy (no internet permission, hash-chained record); the decision log index.

## Questions to be ready for

Answers are in [concept v2](../product/01-concept-v2.md) under "Judge objections, answered". Each teammate should be able to answer these without notes:

1. Doesn't HideNest or Lectra already do this?
2. Why is the AI needed if geometry decides?
3. How accurate is it, and how do you know?
4. What does "no fit" actually mean?
5. Tailors fold the cloth and draft on it. Does this fit how they work?
6. How often is cloth actually short?
7. Who pays, and how much?
8. What happens on glossy silk or brocade?
9. Why no LLM?
10. What runs on the NPU, and what if it does not?

## The repository as evidence

Reviewers open the repository. The first screen should answer "is this real?".

| File | Content |
|---|---|
| `README.md` | One paragraph, the video link, a results table, how to build and install, how to print the kit, limits |
| `docs/` | This documentation set |
| `THIRD_PARTY.md` | Every library and model with licence and use |
| `testdata/field/` | The filled sheets: survey, steel-rule test, 20 cases, capture-mode comparison, device session, anonymised interview notes |
| CI badge | Tests and the oracle comparison passing |
| Commit history | Dated, inside the Cup window, by module |

## Submission checklist

- [ ] Deadline time confirmed on the portal
- [ ] All five links open in a private window without signing in (the repository only if it is public)
- [ ] Team video is between 60 and 120 seconds and shows all three of us
- [ ] Optional field filled, 1000 characters or fewer
- [ ] A judge can run the whole flow from the APK alone, on the bundled sample cloth
- [ ] Release APK built from the tagged commit, installed on two phones, runs in aeroplane mode
- [ ] All numbers in the video and deck traced to a sheet
- [ ] Prior art credited; none of the claims on the "never say" list appear
- [ ] No real customer data, names or branded cloth anywhere
- [ ] `THIRD_PARTY.md` complete; licences of the model and the Qualcomm delegate read
- [ ] Both videos play from the uploaded copies; audio clear
- [ ] Deck is a PDF on Drive, anyone with the link
- [ ] Repository is public, or the organisers have been added and can open it
- [ ] Upload confirmed; confirmation screenshot saved

## The judge-run demo for the Final

The use case is UC-15. Two differences from the video:

- The judge chooses the cloth, the size, whether to approve the join, and where the flaw goes.
- The stale-plan beat changes with decision 0015: fold a corner of the cloth and the phone refuses to continue; slide the cloth and it rightly carries on. Explain why: the distances are measured from the cloth's own edges.

Bring: two cloths (one generous, one tight), templates for three sizes, flaw stickers, the kit, a spare of everything. Have the hour-4 screen recording ready.
