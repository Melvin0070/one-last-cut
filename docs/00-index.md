# Documentation index

Status: draft v1, 17 Dec 2026. Everything needed before the first line of code. Evidence levels are kept honest throughout: **measured** (none yet), **sourced** (a page was read), **estimated** (arithmetic shown) or **assumed**.

## The product in three lines

A tailor photographs the customer's cloth once. The phone measures it, reads its border, print and flaws, drafts the garment from the tailor's own measurements and shows every version of the order that cloth can still make, each verified by a complete search. The customer approves one, the tailor marks from the fold and the border with the phone speaking the distances, and after every cut a new photo gives a new answer.

## Map

### Product
| Doc | What it settles |
|---|---|
| [01 Concept v2](product/01-concept-v2.md) | What changed since Round 1, the wedge bets, the claim, judge objections |
| [02 Users and use cases](product/02-users-and-use-cases.md) | Five personas, jobs, the journey, 16 use cases, edge cases |
| [03 User stories](product/03-user-stories.md) | 70 stories in nine epics with acceptance criteria and priority |
| [04 PRD](product/04-prd.md) | Objectives and measures, scope in and out, cross-cutting requirements, release slices |
| [05 UX specification](product/05-ux-spec.md) | Screens, states, copy, voice, accessibility |
| [06 Business and pilot](product/06-business-and-pilot.md) | Buyer, price, go-to-market, pilot, compliance, claims to avoid |

### Architecture
| Doc | What it settles |
|---|---|
| [01 System architecture](architecture/01-system-architecture.md) | Modules, contracts, pipeline, frames, state machine, refusals |
| [02 Capture and measurement](architecture/02-capture-and-measurement.md) | Marker kit, table survey, capture gates, rectification, error budget |
| [03 Cloth reading and on-device AI](architecture/03-cloth-reading-ai.md) | Three capture modes, MobileSAM pipeline, edge refinement, model runtime |
| [04 Solver](architecture/04-solver-spec.md) | The decision algorithm, soundness, rules, joins, option board |
| [05 Pattern drafting](architecture/05-pattern-drafting.md) | Template format, blouse formulas, joins catalogue, marking steps |
| [06 Data model](architecture/06-data-model.md) | Entities, event chain, approval card, resume, deletion |
| [07 Performance and compatibility](architecture/07-performance-and-compatibility.md) | Targets, bill of materials, accelerator policy, budgets, devices |
| [08 Privacy and security](architecture/08-privacy-security.md) | No internet permission, data inventory, approval integrity, threats |

### Decisions
| Doc | What it settles |
|---|---|
| [Decision log](decisions/decision-log.md) | Twenty decisions with reasons and the condition that reopens each |

### Plans
| Doc | What it settles |
|---|---|
| [01 Roadmap and build plan](plans/01-roadmap-and-build-plan.md) | Workstreams, day plan 17–20 Dec, gates G0–G5, who decides |
| [02 Work breakdown](plans/02-work-breakdown.md) | 96 tickets with dependencies and closing checks |
| [03 Test plan](plans/03-test-plan.md) | Unit, property, oracle, golden-scene, replay and physical tests; exit criteria |
| [04 Risk register](plans/04-risk-register.md) | Risks, kill criteria, assumptions log |
| [05 Demo, video and deck](plans/05-demo-video-deck.md) | Rubric evidence map, video beats, deck outline, submission checklist |
| [06 Field kit and interviews](plans/06-field-kit-and-interviews.md) | Kit, test cloth, measurement sheets, interview script, pilot sheet |
| [07 Engineering handbook](plans/07-engineering-handbook.md) | Repository layout, conventions, definition of done, working with agents |
| [08 Final 30-hour runbook](plans/08-final-30h-runbook.md) | Organiser questions, pre-travel list, hour plan, fallbacks |
| [10 Round 2 handoff](plans/10-round2-handoff.md) | Current recording scripts, evidence, five links and 16:00 ownership |
| [13 Evidence index](plans/13-evidence-index.md) | Generated test counts per module and the release APK check; rerun, do not hand-edit |
| [14 Studio on a handset](plans/14-integrated-studio-handset.md) | What one OnePlus session of the tailor studio showed on 21 Dec, and the acceptance work still open |
| [15 Audit and plan for the Final](plans/15-audit-and-final-plan.md) | What a 27 Dec audit found, what blocks a credible demo, and the work in order |

### Research
| Doc | Main finding |
|---|---|
| [R1 On-device AI stack](research/R1-on-device-ai-stack.md) | LiteRT with an NPU → GPU → CPU chain; MobileSAM; no LLM |
| [R2 Camera, measurement, classic CV](research/R2-camera-measurement-cv.md) | Six surveyed AprilTags; angled capture; printer scale and lifted edges are the real errors |
| [R3 Layout solver](research/R3-layout-solver.md) | Build our own exact grid search; two grids so that "no fit" is a proof; one pruning rule cuts the search by 99 percent |
| [R4 Tailoring domain](research/R4-tailoring-domain.md) | Direct drafting on folded cloth; 0.8 m blouse piece is borderline; joins are undocumented |
| [R5 Market and business](research/R5-market-business.md) | Large in headcount, thin in money; sell the approval record to boutiques |
| [R6 Competitive and prior art](research/R6-competitive-prior-art.md) | HideNest is closest; the combination is open; claims to avoid |
| [R7 Device and platform](research/R7-device-platform.md) | iQOO 16 facts, toolchain pins, HackTracker posture, Final-day risks |

[Glossary](glossary.md)

The research files are the evidence as it was gathered and are not kept in step. Where a research file and the decision log differ, the decision log is right.

## Reading order by role

| Role | Order |
|---|---|
| **P** (Melvin) product, field, pitch | Concept → Users and use cases → PRD → Business → Field kit → Demo and deck → Risk register |
| **A** (Abraham) Android and camera | System architecture → Decision log → Capture and measurement → Performance and compatibility → Data model → UX spec → Work breakdown WS0, 4, 6, 7 |
| **V** (Sriman) vision and layout | System architecture → Decision log → Solver → Cloth reading → Pattern drafting → Test plan → Work breakdown WS1, 2, 3, 5, 8 |

## What is decided

1. Native Kotlin and Compose; plain-Kotlin core for geometry, drafting and the solver.
2. Offline only: no internet permission, no account, no server.
3. Six surveyed AprilTag markers; a homography per photo; a guard band set from measured error plus the model's edge uncertainty.
4. MobileSAM reads the cloth, prompted by the marker frame; classic and manual modes always available and timed against it.
5. A complete search decides, on two grids: a fit on the cautious grid is safe in the real world, a miss on the generous grid is a proof. Five answers: fits, fits with one join, too tight, no fit, not decided.
6. The plan follows how tailors cut: folded cloth, half-pieces on the fold, instructions as tape distances. Four ways of folding are tried; "no fit" comes only from the flat layout, which covers them all.
7. An option board, not a single verdict.
8. One hidden join per order, approved by the customer before cutting; the approval is hash-chained.
9. No LLM in the decision or instruction path.
10. Sell the approval record to boutiques; the check is free.

## What is not known yet

| Unknown | Closed by | When |
|---|---|---|
| Measurement error on a real phone and table | Steel-rule test | Fri 18 Dec, gate G1 |
| Whether automatic reading matches a manual outline | Ten photos, three modes | Fri 18 Dec, gate G2 |
| Wrong and missed fits on real cloth | Twenty hand-checked cases | Sat 19 Dec, gate G4 |
| How tailors fold, which joins they accept, what they would pay | Three interviews | By Sat 19 Dec |
| Whether generated blouse pieces match a real blouse | One tailor, one finished blouse | Before the video |
| Installing on the loaner; what HackTracker counts as an AI agent step | The organisers | Before 24 Dec |
| Which Qualcomm delegate version loads on the Final chip | AI Hub profile job | 23 Dec |

## Actions only the team can take

1. Borrow a dev phone, ideally an iQOO or vivo with a Snapdragon 8-series chip.
2. Confirm the organisers can open the Round 2 repository. The portal screenshot shows 20 Dec at 23:59. Team target: the evening of 19 Dec IST.
3. Send the organiser questions listed in the Final runbook.
4. Print the six marker sheets at 100%; buy the mat, cloths and steel tape.
5. Arrange three tailor or boutique conversations.
6. Create a Qualcomm AI Hub account owned by the team.
7. Read the redistribution terms of the Qualcomm delegate and the model assets before the repository goes public.

## Earlier material

The Round 1 folder (`01_Decision` to `05_Experiments`, `ideas`, `notes`, `research` at the project root) is kept as it was. `01_Decision/Round2_Build_Plan.md` is superseded by the build plan here. The sceptic's review in `notes/round1-score-sceptic.md` is the origin of most changes in concept v2.
