# Round 2: 16:00 IST handoff

**Current APK:** Use the [live sample solver rehearsal](11-live-solver-demo.md) for the merged demo. This page retains the earlier fixture-only recording as a fallback for the historical `041b5df` APK. Start with the current video script, not the historical button names.

**Portal screenshot:** 20 Dec 2026, 23:59 shown. **Team target:** tonight, Sat 19 Dec IST. Do not plan around the portal cutoff. This is the recording and submission plan for today. [The original demo plan](05-demo-video-deck.md) is the source for submission fields and rubric maxima, not a list of completed features.

## Lead: five links, one final check

| # | Paste into portal | Pass before submission |
|---|---|---|
| 1 | Prototype: signed, installable Android APK URL | From a signed-out/private window, download the actual APK. Fresh-install that exact file on a compatible phone, open **Start demo order**, and run the sample with airplane mode visible. No app account, marker kit or camera needed for the sample. Do not use an actions artifact or private release URL that requires sign-in. |
| 2 | Working prototype demo video: YouTube, Loom or Drive | Signed-out playback, sharp readable screen and clear sound. Use the sample script below. Keep the walkthrough continuous and label any separate desktop proof segment. The repo's ~3 min is a target, not a portal limit. |
| 3 | Team video: separate YouTube, Loom or Drive link | Signed-out playback, **60–120 seconds**, all three people on camera, names and why we built it. Aim for 85–95 seconds and time the exported file. |
| 4 | GitHub/GitLab code repository URL | If public, open signed out and check the submitted source ref. If private, keep it private unless the lead approves changing visibility. Confirm correct organiser accounts have accepted access by Dec 20 and can open the repo and intended ref. An invite sent, a teammate's login or a signed-out 404 proves nothing about organiser access. |
| 5 | Pitch deck: Google Slides or an openable PDF URL | Signed-out read/view access. Check captions, credits and repository references on the exact exported copy. No unsupported numbers or features. |

Use a second checker for the four signed-out links, and the appropriate reviewer account for a private repo. In the lead's private submission sheet log each URL, owner, check time/result, and the APK source SHA/ref. Pin the source ref that built the tested APK (the repo plan calls the submission tag `r2-submission`). Verify the portal preview and save a confirmation screenshot after the lead submits. Keep footage and captures free of customer or account data.

**Optional portal text (under 1,000 characters, for the fixture walkthrough):**

> No app login is needed. Install the APK and tap Start demo order. This walkthrough uses a built-in sample photo and order. The approval and cutting steps are simulated. Do not use this prototype to cut real cloth. Separately, the repository contains a Kotlin layout solver and tests on constructed inputs. The prototype does not demonstrate live cloth measurement, AI acceleration or real-cloth accuracy.

## Freeze the evidence before recording

- **Real kernel, repository evidence:** [Kotlin solver](../../core/solver), [planning](../../core/planning), and [independent desktop oracle](../../tools/oracle/README.md). `BoundedGridCascadeTest` includes an authored case where a 10 mm grid miss is followed by a verified fit on 5 mm, plus budget/cancellation cases. `PreparedFlatBoardTest` runs the real solver for a prepared flat baseline and alternatives. `LengthwiseFoldPairTest` covers scoped fold-pair verification, not all fold patterns or a phone workflow. `AuthoredRuleRegressionTest` is authored regression coverage, not field data. Oracle comparisons cover their declared input domain. Report a pass/count only from the matching run and commit.
- **Fixture phone workflow at baseline `041b5df`:** [AppGraph and OrderWalk](../../app/src/main/kotlin/com/onelastcut/app) use canned capture, cloth and order on the demo route. The approval interaction is real UI acting on a sample option without a join. It does not display or approve a real layout. Marking, recheck and cutting are simulated. Approval gates the simulation. Do not call the fixture option a real solver result.
- **Upgrade only if verified on the selected APK:** If the live sample solver lands, show a proof and its grid from the actual app trace, tied to the shown sample and build. Say “The solver computed this result now from bundled sample data.” Call any remaining fixture stage out. If the UI still cannot show that result or its provenance, keep the walkthrough and real-kernel proof separate. Never use a canned screen as a substitute for computation evidence.
- **Not measured for this handoff:** Live physical capture/accuracy, wrong/missed fits on real cloth, shop demand, phone performance or second-device support, AI vs manual, and GPU/NPU results. Existing runtime or handset scaffolding is not measurement. [Paper intake](../../testdata/paper/README.md) explicitly has no executed P6 field corpus checked in. A grid miss is not a physical impossibility. A timeout, unsupported input or unfinished search is not `NO FIT`.

**Verified desktop run, `041b5df`, 19 Dec:** `:core:solver:test :core:planning:test` passed (62 solver tests, 68 planning tests, no failures or skips, Gradle XML reports). The differential test logged `compared=1000 live=0`: those were cached oracle expectations, not 1,000 live oracle executions. Re-run on the frozen submission commit before using these numbers against that build.

## Prototype demo: read aloud

Keep **“Demo only. Canned data, not for cutting real cloth.”** visible in the walkthrough. Rehearse on the exact APK. Omit a shot if it cannot be verified, not its limitation.

| Time | Show | Say |
|---|---|---|
| 0:00–0:20 | Cloth and chalk as illustration, then phone in airplane mode if verified | “Once a tailor cuts a customer's cloth, they can't put it back. What if the blouse as ordered won't fit, but a shorter sleeve would? One Last Cut is designed to help make that decision before the first cut.” |
| 0:20–0:55 | **Start demo order** → **Record demo consent** → **Use sample photo** → **Confirm sample cloth** → **Enter sample order** → **Check sample options** | “This is the built-in sample. We're not using the camera or measuring the cloth on the table. The sample lets you try the flow without a kit or an account.” |
| 0:55–1:30 | **Show demo option to customer** → **Refuse demo option**. Show that cutting remains locked, show the option again, then choose **Approve demo option** → **Simulate marking and cutting** → **Finish demo order** → **Order timeline** | “A refusal keeps simulated cutting locked. An approval lets the sample continue, and the timeline records the steps. This is a sample approval, not approval of a real layout, and no cloth is cut.” |
| 1:30–2:15 | Clearly labelled **Desktop JVM proof · authored geometry · source SHA**, with real test run and assertions. If using a verified live sample solver instead, use only the upgrade line above and show the actual trace. | “Separately, here's the real Kotlin solver on a constructed input. This case finds no placement on the ten-millimetre grid, then verifies one on the five-millimetre grid. A grid miss isn't proof that no layout exists. If the search can't finish, we report unresolved, not no fit.” |
| 2:15–2:35 | Limits/next-evidence card | “The open question is how well this holds up on real cloth. Next we need measured capture and independently checked layouts before anyone should trust it with a real cut.” |

**Desktop proof command** (use the repo's Android Studio JDK/SDK; show source and exit status, not just a title card):

```bash
. scripts/java-home.sh
./gradlew --console=plain :core:solver:test --tests '*BoundedGridCascadeTest' :core:planning:test --tests '*PreparedFlatBoardTest'
```

## Team video: read aloud, all three on camera

Replace the bracketed names/roles with actual contributions. Roll footage behind the speaker as needed. Do not fill time with unmeasured numbers.

- **0:00–0:22, all three visible, speaker 1:** “We're the team behind One Last Cut. I'm [name and role], and with me are [names]. Think about a customer bringing cloth for a blouse. If the cloth won't take the sleeve they want, learning that after the first cut is too late. We built this to move that decision earlier.”
- **0:22–0:49, speaker 2:** “I'm [name], and I worked on [actual contribution]. Our goal isn't just to say yes or no. It's to show a usable alternative the tailor can discuss with the customer. Here in the bundled sample, refusing an option keeps the simulated cutting step locked. The sample isn't a live measurement or a real approval.”
- **0:49–1:12, speaker 3:** “I'm [name], and I worked on [actual contribution]. The layout engine is real Kotlin code. In this constructed test, one grid misses a layout that the finer grid can verify. That's why we keep a grid miss separate from a proven impossibility, and an unfinished search stays unresolved.”
- **1:12–1:27, all three visible:** “Our first buyer hypothesis is a boutique that handles customer-supplied cloth. Next we'll check the layouts against real cloth and see whether an approval record is valuable enough to pay for. Until then, this is a prototype, not a cutting instruction.”

## Deck: paste ready, with evidence to drop in

| Slide copy | Evidence check |
|---|---|
| **1 · Decide before the first cut.** One Last Cut, Productivity track. | Team names only. Use an illustrative cloth shot, not a customer story attributed to an interview. |
| **2 · One piece of cloth, different ways to make the order.** If the original sleeve doesn't fit, discuss a shorter one before cutting. | Label it an illustrative scenario. Contrast pre-cut choices with production nesting; credit prior art using [Concept v2](../product/01-concept-v2.md). |
| **3 · Try the bundled sample.** Sample photo → option → customer response → simulated cut. | Use exact-APK shots and label them **Fixture workflow**. Show refusal and approval as interactions, not approval of a real layout or join. |
| **4 · Real geometry behind the decision.** Verified placement ≠ grid miss ≠ unfinished search. | Add the actual cascade test output and commit. Label 10 mm and 5 mm as search-grid spacing in the authored test, not photo error or guard accuracy. Add prepared sleeve-option or fold-pair proof only with matching test source/run. |
| **5 · What the phone proves today.** Bundled sample on a phone; live capture and accelerator validation are next. | Use tested device/build/airplane-mode evidence only if collected. “No `INTERNET` permission” needs the released APK manifest check. Do not equate offline UI with AI or phone benchmarks. |
| **6 · Boutique first, price untested.** Free cloth check, paid approval record as a hypothesis. | Proposed two-week pilot, not traction. Compare decisions against a tailor's independent layout check. Stop if any wrong fit appears. Interview evidence only with anonymised source and permission. |
| **7 · Next: validate capture, then the cutting decision.** Measure against known dimensions; replay independently keyed cloth cases; profile actual backends on phones. | Mark all unrun work as **Next**. Do not promise NPU, AR, real post-cut checks or supported hardware beyond observed tests. |

## Score honestly (rubric ceilings, not predicted points)

| Max | Round 2 rubric | Where we can credibly compete |
|---:|---|---|
| 35 | Technical merit and feasibility | Strongest engineering evidence: exact placement evidence, explicit proof scope and refusals, authored regressions and independent oracle checks on supported inputs. Lab tests do not earn a real-cloth accuracy claim. |
| 20 | Innovation | Make the distinction concrete: choose a feasible order variant before cutting, not just nest a fixed list of pieces. Scoped sleeve/fold kernel evidence plus the fixture approval story. Do not claim the end-to-end workflow or customer-approved joins are shipped. |
| 20 | Business viability | Specific first buyer and a pilot that can disprove the proposal. No willingness-to-pay, traction, savings or market-size claim without a source. |
| 15 | Phone readiness | Inspectable APK, no-login sample and an actual offline run. Missing device/thermal/battery/accelerator results limit the evidence. |
| 10 | Presentation (team video) | Most directly controllable: all three on camera, clear stakes, one labelled proof clip and honest limits within 60–120 seconds. |
| **100** | **Total possible** | Lead with technical merit and innovation (**55 max combined**), make presentation easy to judge, and avoid sacrificing access checks for late features. |

## 16:00 IST ownership handoff

Suggested roles from the [build plan](01-roadmap-and-build-plan.md): **P** product/submission, **A** Android/camera, **V** vision/layout. Lead confirms a name and backup for each at 16:00.

| Owner | Bring at 16:00 | Tonight's finish condition |
|---|---|---|
| A · APK and app proof | Candidate build SHA, install path, clean demo run; state exactly which stages are fixtures | Freeze one installable APK. Record an offline sample on the exact artifact. If live wiring fails or misses freeze, record the fixture route plus a separate desktop proof. |
| V · Kernel proof and claim check | Actual kernel test output and evidence index with source/run, scope and unknowns. Identify any genuinely measured handset or field evidence. | Record the desktop proof clip with labels. Strike every claim not supported by the artifact or evidence. Do not block the demo on field or accelerator tests. |
| P · Demo edit, deck, team video and portal | Names/lines, deck draft, five-link tracker, repo access decision and named backup | Record/export both videos and PDF, assign signed-out and private-repo checks to a second person, then submit tonight and save the portal confirmation. |

At 16:00 write down the APK SHA and proof mode (**fixture + desktop** or **verified live sample**), who records and checks each URL, and the evening check-in time. If release packaging or reviewer access fails, tell P immediately. Fix access or package the already verified route before polishing. Never mark a link or test passed before someone checks it.
