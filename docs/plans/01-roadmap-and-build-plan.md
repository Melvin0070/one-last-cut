# Roadmap and build plan

Status: draft v1, 17 Dec 2026. Replaces `01_Decision/Round2_Build_Plan.md`. Nothing from the 16 Dec plan has been done, so this is re-baselined from tonight. Tickets are in [the work breakdown](02-work-breakdown.md); tests in [the test plan](03-test-plan.md).

## Shape of the plan

Coding capacity is not the constraint: each workstream is built by a coding agent session against a fixed contract, reviewed by a person. The constraints are the things only people can do, and they set the critical path:

1. A phone in hand and a printed, surveyed marker kit.
2. The steel-rule error test, which fixes the guard band everything else depends on.
3. Twenty real-cloth cases, hand-checked.
4. Three tailor conversations.
5. Two videos: the continuous-take demo, and a 60 to 120 second team video with all three on camera.

So the plan starts the physical work first and lets the software converge on it.

## Roadmap

| Slice | Dates | Outcome |
|---|---|---|
| R2 prototype | 17–20 Dec 2026 | Release build on a phone, offline; measured error, 20-case result, AI on/off table; five links submitted: APK, demo video, team video, repository, deck |
| Evaluation | 21–22 Dec | Top 15 announced 22 Dec; RSVP 22–23 Dec |
| Final preparation | 22–25 Dec | NPU profile on AI Hub; install rehearsal on a vivo or iQOO phone; kit packed; Final-only features built behind switches |
| Final | 26–27 Dec, Bengaluru | 30-hour build on the iQOO 16; see [the runbook](08-final-30h-runbook.md) |
| Pilot | From Jan 2027 | Two weeks in two or three boutiques; pass or stop |

## Workstreams

One agent session and one branch per workstream. Two sessions never write the same module.

Owners: A is Abraham (Android and camera), V is Sriman (vision and layout), P is Melvin (product, field, pitch).

| WS | Scope | Modules | Human owner | Depends on |
|---|---|---|---|---|
| WS0 | Repository, Gradle, CI, shared types, a fake for every interface | all, `core:model` | A | — |
| WS1 | Geometry: polygons, offsets, conservative rasterisation | `core:geometry` | V | WS0 |
| WS2 | Decision engine, joins, option board, diagnostics; Python oracle | `core:solver`, `core:planning`, `tools` | V | WS1 |
| WS3 | Templates, blouse drafting, marking steps | `core:drafting` | V | WS1 |
| WS4 | Capture, gates, rectification, audit; marker PDFs | `vision:capture`, `vision:rectify`, `kit` | A | WS0 |
| WS5 | Cloth reading (AI, classic, manual), edge refinement, repeat; model runtime | `vision:reading`, `ml` | V with A | WS0, WS4 for real images |
| WS6 | Order store, event chain, approval card, export | `orders` | A | WS0 |
| WS7 | Screens, navigation, speech, probe and log screens | `app`, `speech` | A | WS0; fakes until others land |
| WS8 | Synthetic scene generator, golden cases, replay harness | `testdata`, `tools` | V | WS0 |
| WS9 | Field: kit, measurement, test set, interviews, demo video, team video, deck | — | P | A phone; WS4 for measurement |

## Day plan

Times are IST. A gate is a decision, not a hope: each has a pass condition and a stated action if it fails.

### Thu 17 Dec, evening: foundations

| Who | Work |
|---|---|
| A | `git init`. WS0: Gradle skeleton, version catalogue, CI, `core:model` types and a fake for every interface from the system architecture. Borrow the dev phone |
| V | Review the solver research when it lands; freeze the solver contract. Start WS1 and WS8 sessions |
| P | Check the portal for the Round 2 deadline time and limits. Send the organiser questions. Order or buy: mat, cloths, steel tape, print the six marker sheets at 100%. Message three tailors or boutiques for tomorrow |

**Gate G0 (tonight):** the skeleton builds, CI is green, every interface has a fake, and all workstream sessions can start. *If not:* A finishes WS0 before anything else starts.

### Fri 18 Dec: everything in parallel

| Who | Morning | Afternoon |
|---|---|---|
| A | WS4 capture and rectification on the phone; table survey screen | WS6 orders and approval card; WS7 screens against fakes |
| V | WS2 solver against the paper answer key and the oracle; WS3 drafting | WS5 reading: MobileSAM on GPU or CPU, edge refinement, classic mode |
| P | Tape and survey the markers. Two interviews | **Steel-rule test** as soon as WS4 runs. Cut templates. Build the first 10 test cases |

**Gate G1 (Fri 14:00), measurement:** worst error over 1 m with the angled hold is at most 2.5 mm on flat matte cotton, so the base guard band is 5 mm. *If not:* tighten the angle gate, lower the phone or shrink the field until it is; the guard band is whatever the measurement says, and the solver takes it as a parameter.

**Gate G2 (Fri 22:00), engines:** the solver agrees with every paper case and with the oracle on generated cases, zero wrong fits; generated blouse pieces match the reference dimensions; the automatic outline is within the guard band of a manual outline on 8 of 10 photos. *If the outline gate fails:* manual tracing becomes the default and the AI refines; say so in the deck with the timing.

### Sat 19 Dec: integrate, test, measure

| Who | Morning | Afternoon |
|---|---|---|
| A | Integration: real modules replace fakes; re-plan flow; stale-plan check; speech | Release build; install on a second phone; 15-minute device session; QNN delegate if the phone is Snapdragon |
| V | Option board, joins, preview rendering; fix what integration exposes | Should items that pass their tests: cut verification, yardage advisor, matched sleeves, motif placement |
| P | Third interview. Finish the 20 cases | **Full test run:** 20 cases, three capture modes on 10 cloths, timed. One tailor tries the prototype. Deck draft with real numbers. Film the team video's talking parts while all three are together. Decide repository access: public, or organisers added |

**Gate G3 (Sat 13:00), end to end:** on the phone, in aeroplane mode: photo → reading → order → board → approval → spoken instructions → cut → new photo → new answer. *If not:* stop all Should work until it does.

**Gate G4 (Sat 21:00), evidence:** zero wrong fits on the 20 cases; missed fits counted; AI, classic and manual timings recorded; device session inside budget. *If there is a wrong fit:* fix it tonight or remove that cloth type from scope and say so. No exceptions.

### Sun 20 Dec: submit

| Time | Work |
|---|---|
| 09:00 | Code freeze. Tag `r2-submission`. `THIRD_PARTY.md` complete. README final |
| 09:00–11:00 | Demo video in one continuous take; two retakes allowed. Deck numbers checked against the result sheets |
| 11:00–12:00 | Cut the team video to 60–120 seconds with a clip from the demo. Write the optional 1000-character note |
| 12:00–14:00 | Submit the five links: APK, demo video, team video, repository, deck. Open each in a private window first. Save the confirmation |
| Buffer | The deadline is Dec 20; two other teams' public repositories say 23:59 IST, which the portal text we have does not confirm. If the portal shows an earlier time, everything moves up to match; if it shows none, submit by 14:00 |

**Gate G5:** submitted and confirmed.

## Who decides what

| Area | Responsible | Consulted | Decides |
|---|---|---|---|
| Contracts and decision log | V | A | V and A together; a contract change is an ADR |
| Guard band and accuracy claims | P runs the test | V | The measurement |
| Scope cuts at a failed gate | P | A, V | P |
| What goes in the deck and video | P | A, V | P; every number must be on a result sheet |
| Release build and submission | A | P | A |
| Tailor and organiser contact | P | — | P |

## Working with agent sessions

- Each session gets: its module's contract, its tickets, the acceptance tests, the engineering handbook. It works on its own branch in its own worktree.
- `core:*` sessions write tests first from the acceptance criteria, then the code.
- A session may not change a contract. If it needs to, it stops and reports; a person decides.
- Every pull request is reviewed against its ticket by a person or a fresh-context review agent before merge.
- Sessions cannot run the physical tests. Their numbers come from P's sheets in `testdata/field/`.

## Between Round 2 and the Final (22–25 Dec, if shortlisted)

| Day | Work |
|---|---|
| 22 Dec | RSVP. Review mentor feedback. Decide Final-only scope from the runbook list |
| 23 Dec | AI Hub profile job on SM8975 with our exact model; pin the delegate version. Tiled refinement and cut verification behind switches |
| 24 Dec | Install rehearsal on a vivo or iQOO phone with no account, three paths, timed. Kannada strings and voice. Pack the kit |
| 25 Dec | Full dress rehearsal of the judge-run demo on the dev phone. Travel |

## What would change the plan

| Event | Response |
|---|---|
| No phone by Friday morning | A and V continue on synthetic scenes; P's measurement moves to the hour a phone arrives; G1 slips, G2 does not |
| No tailor reachable | Two phone interviews and one team member timed by hand; the deck says so |
| Solver too slow on the phone | Coarse grid first, refine around solutions; resolution stated with every answer |
| MobileSAM will not run acceptably | MediaPipe interactive segmenter, or classic mode as default with the AI as an assist |
| Not shortlisted on 22 Dec | Stop the Final work. Decide separately whether to run the pilot |
