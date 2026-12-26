# Final research: iQOO Builders Cup 2026 (checked 27 Dec 2026)

Tags: **VERIFIED** = read this session. VERIFIED (3rd party) = read, but not an official source. **FROM-LOCAL-NOTES**. **UNVERIFIED** = inference, or a search summary only. Confidence: H / M / L. Quotes of 15 words or fewer came through a page reader, except terms and home page text, which I read as raw HTML text.

Short URLs: HOME = https://iqoobuilderscup.reskilll.com/ · TERMS = https://iqoobuilderscup.reskilll.com/terms/ (**"Last updated Dec 22, 2026"**, newer than the 10 Dec version in local notes)

## 0. What changes the plan

1. **Building everything before the Final is a rules risk.** TERMS: "Carrying in a completed product is not allowed" and repos are "checked against the HackTracker record". Ask the organiser in writing.
2. **LiteRT's released builds do not list the Final's chip.** Use the QNN TFLite delegate 2.53.0 as the main NPU path.
3. **Android 17 has an NPU declaration rule**, and third parties report Gen 6 (v85) failing QNN until the app targets SDK 37. The project targets 36.
4. **The sponsor states the agenda:** local LLMs and on-device AI, and "push the phone's performance, camera and sensors to the max".
5. **HackTracker's formula is not public.** Do not assume the city-battle 15% + 10% split applies.

## 1. Final rubric
VERIFIED, H. HOME, "At the Final":

| Criterion | Points |
|---|---|
| Working solution on the iQOO 16 | 30 |
| Use of AI and the phone | 20 |
| HackTracker performance and integrity | 10 |
| Innovation and track fit | 15 |
| Business viability | 15 |
| Pitch | 10 |

- "60 of 100 points at the Final are for what the build does on the phone."
- No per-criterion descriptors are published (VERIFIED, H).
- "The iQOO angle, in every track. Build mobile-first" … "push the phone's performance, camera and sensors to the max."
- "Every solution must be a mobile experience built for and presented on the iQOO 16" (TERMS).
- HOME shows the intended pipeline: "pick model" → "quantise" → "adb install" → "profile" → "demo … Run it live". So `adb install` looks expected (M).
- Mentors "score two rounds, one on each day"; then all 15 teams pitch; "a jury of industry leaders and iQOO decides". At least 2 evaluators per entry, re-review at 30% divergence, ties to higher technical score (VERIFIED, H).

## 2. HackTracker

**Builders Cup (VERIFIED, H)**
- HOME FAQ: "battery, heat, memory, CPU and GPU load, frame rate, the phone features it uses and how its AI agents behave", from handover to freeze.
- TERMS: records "phone capabilities used and the steps of AI agents, to score and verify builds".
- It does not read the *content* of messages, contacts, call logs, photos, files, location, camera or microphone.
- "Teams do not see live HackTracker data". Tampering, reverse engineering or "working around" it = disqualification.
- "Prizes are subject to verification of eligibility, identity, rules compliance and HackTracker evidence."
- Weight: 10/100, "performance and integrity".

**Not public:** app name or mechanism, sub-metrics, formula, what counts as an agent step, whether laptop-side agent work is seen (searches found nothing; VERIFIED absence, M). "Agent steps" could mean on-device coding agents or the app's own agent (UNVERIFIED).

**Earlier 2026 iQOO × Reskilll events** (organiser blogs, VERIFIED as published, M; they disagree with each other)
- City battles: 75% jury + 25% HackTracker = "creative phone use" 15% + "Office Kit usage" 10%. https://reskilll.com/blogs/how-to-win-iqoo-city-battles-strategy-guide-phone-first-ai-hackathon/
- Prep guide: "More phone-bridge time = more points." https://reskilll.com/blogs/how-to-prepare-for-iqoo-hackathon-2026-a-complete-guide-for-participants/
- Advice there: use camera, mic and on-device AI; use Office Kit for mirroring, clipboard, file transfer.
- A participant repo restates this: https://github.com/gokulrajmisox/PrivacyFirewall ("Its usage is scored from HackTracker telemetry"). Also ~55% Red Light / 45% Green Light for that event (VERIFIED 3rd party, M).
- A search summary of an event page said buildScore was snapshotted at judging round 2 (UNVERIFIED, L; the event pages themselves render no content).

**Red light / Green light for this Cup** (VERIFIED, M): https://community.iqoo.com/in/thread/187010 — Red = iQOO phone only, laptops restricted; Green = both (opening sprint, mentor rounds, overnight, polishing). Lists Office Kit: Screen Mirror, Shared Clipboard, File Transfer, Remote Control. Thread 187157 also says laptops are restricted in the phone-only phase. Neither HOME nor TERMS mentions it. It was written for the 26–27 Dec date.

**How to score well without gaming it** (my judgement, UNVERIFIED)
- Connect Office Kit early and keep using it for real work (files, clipboard, mirror, remote).
- Use real capabilities for real jobs: camera, mic/speech, speaker/TTS, haptics, motion sensors, NPU, GPU.
- Keep load bursty: no idle preview inference, release camera and models, smooth frames, no crashes, no thermal throttling.
- If an on-device agent exists, make its steps bounded and visible. Do not fake activity.
- Prepare a phone-only work loop (GitHub web/Codespaces or an on-phone terminal, CI-built APK) for Red Light.

## 3. Pre-built code and the January Final

**Wording (VERIFIED, H), TERMS:**
- "All work must be original and built within the hackathon window."
- "Open source libraries, frameworks and models may be used with attribution."
- "Carrying in a completed product is not allowed."
- "Repositories are locked at the freeze and checked against the HackTracker record."
- "The Organiser may verify that a build was made inside the hackathon window."
- HOME FAQ: "Work must be original and built during the Cup."

**May the repo keep developing between Round 2 and the Final?** Not stated either way. "Hackathon window" is not defined. "Built during the Cup" suggests Dec 9 to the Final counts, so work since Round 2 is probably inside the window (UNVERIFIED, M). But "completed product" could catch a repo that arrives finished (UNVERIFIED, M). This is the biggest open question.

Suggested message: "Between Round 2 and the January Final, may we keep developing the same repository? What on-site work is expected, given 'completed product' is not allowed?"

Safe posture while waiting: keep honest, dated commit history; never rewrite or squash it away; plan substantial, visible on-site work (NPU path, device tuning, camera calibration, final-only features).

**Dates (VERIFIED, H):** "January 2027 (exact dates to be announced)". "Finale dates have changed to January '27". Bengaluru, 30 hours, two mentor rounds, pitch and winners on day two. Venue not named (coordinates only). No finalist list or new date found by search (M).

**Provided (VERIFIED, H):** one loaned iQOO 16 per finalist, returned at the end; USD 50 AI credits for the Final. "Bring your own laptop." Prize pool INR 30 lakh.

**Loaner rules (VERIFIED, H):**
- Do not "sell, lend, pledge, open, root, modify or use third-party repair".
- Keep "software, features and any unreleased information confidential"; use "only for building their hackathon solution".
- No personal data; "must not … sign in to personal accounts"; remove accounts before return; may be erased.
- A device handover form, device terms and a **Participant NDA** form part of the terms and are not public.
- Sideloading, developer options and USB debugging: **not mentioned** in TERMS. HOME's "adb install" step implies ADB is allowed (M).
- You pay for loss or negligent damage; FIR within 24 h for loss or theft.

**Other clauses worth knowing (VERIFIED, H):** no iQOO/vivo names, logos or device images in your material except as permitted; disclose sponsorship when posting; iQOO may build similar ideas independently; working professionals confirm they are not using employer time, resources or code.

## 4. iQOO 16 facts

Specs below are the China model unless stated. The loaner may differ; probe at handover.

| Item | Fact | Source / tag / conf. |
|---|---|---|
| SoC | Snapdragon 8 Elite Extreme Gen 6, **SM8975**, 2 nm | https://www.qualcomm.com/smartphones/products/8-series/snapdragon-8-elite-extreme-gen-6-mobile-platform (FROM-LOCAL-NOTES, H) |
| NPU | **Hexagon v85**, LiteRT soc id 103, LPAI v7 | https://github.com/google-ai-edge/LiteRT/blob/main/litert/vendors/qualcomm/supported_soc.csv "Qualcomm,SM8975,v85,103,v7" VERIFIED, H |
| GPU | Adreno ("850" per FoneArena only) | VERIFIED 3rd party, L |
| RAM / storage | 12/16 GB LPDDR5X; 256 GB–1 TB UFS 4.1 | https://www.fonearena.com/blog/493703/iqoo-16-price-specifications.html VERIFIED 3rd party, M |
| Software | Android 17, OriginOS 7; India reported the same | FoneArena; search summary. M |
| Main camera | 50 MP, 1/1.3", f/1.68, OIS; reported OmniVision OV50Q | FoneArena; https://gadgets.beebom.com/news/iqoo-16-camera-setup-official-with-bigger-sensor-3x-periscope (UNVERIFIED search summary for sensor) M/L |
| Ultrawide | 50 MP f/2.05; OIS and AF not stated; reported GalaxyCore GC50F0 | FoneArena; sensor UNVERIFIED L |
| Telephoto | 50 MP 3x periscope, 1/1.95" Sony, f/2.65, OIS | FoneArena, M |
| Laser AF / ToF / spectral sensor | **Not mentioned anywhere found** | Treat as absent. M |
| Display | 6.85" 3168×1440 LTPO AMOLED, 165 Hz | FoneArena, M |
| Battery | 8,400 mAh, 100 W, 40 W wireless (some India reports: 8,000) | FoneArena; search. M |
| Cooling / modes | 8,500 mm² vapour chamber; "Monster Hyper-Core Engine" scheduler | FoneArena, M. No third-party Monster-mode API found |
| Chip Q4 | iQOO gaming chip (ray tracing, super-resolution, frame rate) | FoneArena, M. **No public SDK found**; treat as not addressable |
| IR, NFC, fingerprint | IR yes, NFC yes, 3D ultrasonic in-display | FoneArena, M |
| Haptics | X + Z linear motors | search summary, UNVERIFIED, L |
| UWB | Not in any spec sheet found | Treat as absent. L–M |
| India launch | 7 Jan 2027 (with iQOO 16s) | multiple press; FROM-LOCAL-NOTES + search, M |

**vivo/iQOO AI SDK:** none found for third-party apps on India devices (search only, M). OriginOS 7 announced an on-device BlueLM 30B with agent protocols (MCP, A2A) for partners; no usable SDK found (UNVERIFIED, L).

**Gemini Nano:** ML Kit's Prompt API list has iQOO 13 and 15, **not iQOO 16** (https://developers.google.com/ml-kit/genai, VERIFIED, H). Do not depend on it. For a local LLM, bundle one (LiteRT-LM).

**Office Kit:** consumer phone↔PC feature; no third-party API found (M). https://community.iqoo.com/in/thread/119930

### NPU support, late 2026

- **LiteRT 2.5.0** (17 Dec 2026, latest on Google Maven, VERIFIED H): `supported_soc.csv` at tags v2.3.0, v2.4.0, v2.4.2 and v2.5.0 has no SM8975. It was added on `main` on 16 Dec ("Update SoC mappings for QAIRT 2.53"), so not in a release yet. `com.google.ai.edge.litert:litert-npu-runtime-qualcomm` exists up to 2.5.0.
- Google's NPU page lists Hexagon runtimes only up to v81, and the Qualcomm page stops at SM8850 (VERIFIED, H). https://developers.google.com/edge/litert/next/npu · https://developers.google.com/edge/litert/next/qualcomm
- So `CompiledModel` + `Accelerator.NPU` on the loaner with released artefacts is **not supported on paper** (H). Probe it, do not rely on it.
- **QNN delegate:** `com.qualcomm.qti:qnn-litert-delegate:2.53.0` and `qnn-runtime:2.53.0` are on Maven Central (9 Dec, VERIFIED H). One project's PR says 2.53.0 is the first Maven release with v85 (3rd party, M). The project's NPU worktree already pins 2.53.0 (`../olc-ml-npu`). Verify with `unzip -l` on the AAR that V85 Skel/Stub libs are inside.
- AI Hub lists SM8975 as a cloud device for profiling (FROM-LOCAL-NOTES, H).

**Android 17 NPU rule (act on this)**
- "Apps targeting Android 17 must declare the FEATURE_NEURAL_PROCESSING_UNIT hardware feature to directly access" the NPU. https://developer.android.com/about/versions/17/release-notes VERIFIED, H.
- Manifest: `<uses-feature android:name="android.hardware.npu" android:required="false" />` (https://source.android.com/docs/core/perf/npu-manager, VERIFIED H).
- Third party: on SM8975, QNN failed ("remote work start failed", "Failed to load skel, error: 1002") until **targetSdk 37** plus the declaration. https://github.com/xororz/local-dream/pull/370 and https://github.com/AbrahamPaulJ/nightmare-mobile/issues/62. M. Nobody tested whether targetSdk 36 fails.
- The project has `androidTargetSdk = "36"` (`gradle/libs.versions.toml`). **Make targetSdk 37 + the declaration the Final build, behind a tested variant.** Targeting 37 also needs native libs loaded via `System.load()` to be read-only.
- Android 17 also adds per-app memory limits by device RAM for all apps (VERIFIED, H): watch peak memory while loading models.

## 5. Judges, mentors, past winners

- December/January jury and mentors: **not published** (VERIFIED, H).
- Oct 2026 Grand Finale jury included Nipun Marya, CEO iQOO India (VERIFIED, H). Other names (Karthik Ramachandra, Microsoft; Revathi Raghunath; Vishal Kuchanur, Varaha) are FROM-LOCAL-NOTES, M.
- Finale winners (VERIFIED, M) https://blogs.reskilll.com/iqoo-hackathon-2026-grand-finale-winners/ :
  - The Alchemist: camera-based speech therapy for children.
  - SKAY: body movement as controls for mobile games.
  - ZXRO 77: camera + sensors verify physical steps happened in order.
  - Tokito: CV identifies PCB parts, aligns a 3D model. Chanakya: offline eye-movement communication. Maynards: pooled devices for AI workloads.
- No judge reasoning is published. The blog notes most winners ran AI on the phone, many offline, for specific user groups.
- All 24 city winners: https://reskilll.com/blogs/iqoo-hackathon-2026-city-battles-results-winners/ . Pattern (my reading): live camera/sensor interaction, offline, a named user, visible in seconds.
- A search summary alleged a different finale list; I trust the blog (L on the conflict).

## 6. Sponsor agenda and ideas for a cloth-measuring app

**Stated:** local LLMs and on-device AI; performance, camera, sensors "to the max"; phone central (VERIFIED, H). **Inferred:** iQOO wants filmed, visible "only this phone" moments before the 7 Jan launch and afterwards (the Final is filmed; broad promo licence) (M). Red Light + Office Kit means they want the phone shown as the build machine (M).

Ideas (UNVERIFIED, all need device tests). Keep the soundness rule: none may turn a cautious answer into a wrong "fits".

| Idea | Capability | Why it scores | Caution |
|---|---|---|---|
| NPU segmentation with a live chip: backend, ms, NPU vs CPU toggle | v85 NPU | "Use of AI and the phone"; honest proof | Show fallback reason |
| Multi-frame burst, median outline, uncertainty band drawn on cloth | camera + NPU speed | Speed buys accuracy, not decoration | Bursty only |
| Level and height coach with haptic ticks, auto-shutter when stable and flat | gyro/accel, motors | Visible sensor use, fewer bad photos | Cheap; do early |
| Main for measure, 3x tele for weave/flaw/border close-up, ultrawide for long cloth | three cameras | "camera to the max" | Check physical IDs and calibration first |
| Torch raking light pass to reveal flaws or creases | LED | Real tailoring use | Glare on silk |
| Offline voice: speak measurements in Hindi/Tamil/English, app reads back and confirms | mic, on-device ASR | Hands busy; accessibility | Keypad confirm always |
| Bundled small LLM parses a spoken order into typed fields and explains a refusal | local LLM | Sponsor's first ask; creates agent steps | Never produces a number or verdict; the solver does |
| Bounded on-device agent: check photo → ask for retake → ask missing measure → run solver → draft approval card | agent steps | Matches "AI agents behave" | Log each step; deterministic tools |
| NFC tag on the order bag reopens the order | NFC | Small, tangible | Optional |
| Cut verification: rephotograph and compare with plan | camera + NPU | Closes the loop (ZXRO 77 pattern) | Strong demo |
| Office Kit: mirror for the jury, send the cut plan / pattern PDF to the laptop | Office Kit | Likely tracked; natural use | No third-party API; user-driven |

Skip: IR blaster, UWB, Q4 gaming chip. No honest tailoring use or no access.

## Open questions for the organiser
1. Can the repo be developed between now and the Final? What must be built on-site?
2. Exact dates and venue.
3. Are ADB, developer options and wireless debugging allowed on the loaner? Any account prompt on USB install?
4. What does HackTracker score in this Cup, and what is an AI agent step?
5. Do Red Light / Green Light and Office Kit apply in January? Hours?
6. Can we see the device terms and Participant NDA early?

## Gaps in this research
Event sub-sites (iqoo-blr, iqoo-delhi) render no readable content. No finalist write-up on HackTracker mechanics found. No official India spec sheet. I did not inspect the QNN AAR contents. No login or form was used, and no team details were sent.
