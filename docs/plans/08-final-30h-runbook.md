# The Final: 30-hour runbook

Status: draft v1, 17 Dec 2026. Applies only if the team is in the top 15 (announced 22 Dec). Final is 26–27 Dec in Bengaluru on a loaned iQOO 16. Evidence: [R7](../research/R7-device-platform.md) sections 6 and 7, [R1](../research/R1-on-device-ai-stack.md).

Scoring to aim at: working solution on the iQOO 16 (30), use of AI and the phone (20), HackTracker (10), innovation and track fit (15), business viability (15), pitch (10). Sixty points are for what the build does on the phone.

## Questions to send the organisers now

Through the mentor or the participants' channel. The first is the one that can cost hours.

1. Does the loaner arrive with developer options and USB debugging on? Is `adb install` permitted? If the install prompt asks for a vivo account, is a neutral one provided?
2. Is Wi-Fi provided, and may the phone use it?
3. What counts as an "AI agent step" in HackTracker? Does an on-device vision pipeline with a decision engine register?
4. Is Office Kit or phone-to-laptop bridging scored, as it was at the city battles?
5. Is the loaner an India retail unit (camera and RAM)?
6. May we bring printed markers, cloth, a small light and a tripod? How much table space is there?
7. Round 2: the exact deadline time on 20 Dec.
8. Are there "red light" periods when laptops are restricted? When, how long, and may a laptop still build and install?

## Red light and green light (unconfirmed)

An [iQOO community post](https://community.iqoo.com/in/thread/187010) of 14 Dec, describing a campaign graphic, says the 30 hours have two modes. Red light: iQOO phone only, laptops restricted. Green light: both devices, covering the opening sprint, mentor rounds, the overnight window and demo polishing. It gives no hours. The official site says to bring a laptop and, like the terms, does not mention the modes where we looked. Until question 8 is answered, plan for both:

- Do laptop work first in every green period: builds, installs, model changes. Never enter a red period without a working build on the phone.
- Keep a red-light list that needs only the phone: the steel-rule test, the 20 real-cloth cases, the device session, demo rehearsal, pitch practice.
- Guard band, thresholds and feature switches must be changeable inside the app, so tuning needs no rebuild.
- Before travel, rehearse one small fix made from a phone: edit in the GitHub web editor, let CI build, install the APK. This needs network and a signed CI build, and only if the rules allow it.
- The post also lists Office Kit (screen mirror, shared clipboard, file transfer, remote control). Whether remote control is allowed in red light is part of question 8.

## Before travel (by 24 Dec)

| Item | Done when |
|---|---|
| Release APK from a clean checkout, fixed keystore | Installs over a previous build with data intact |
| 16 KB check | `zipalign -c -P 16 -v 4` passes; every `.so` has 0x4000 LOAD alignment |
| Everything offline | Models, voices and test images are inside the APK; a second copy is on the laptop and on a USB-C stick |
| Install rehearsal on a vivo or iQOO phone with no account | All three paths timed: `adb install`, wireless debugging, file transfer plus the on-device installer |
| NPU profile on AI Hub for SM8975 | Our exact `.tflite` runs with at least 90% of nodes on the NPU; delegate version pinned |
| Red-light readiness | Guard band, thresholds and feature switches editable in the app; one phone-only fix rehearsed |
| Probe screen | Shows SoC, page size, RAM, camera table, backend self-test, text-to-speech engines and voices |
| Field kit packed | Three printed marker sets (120 mm tags, loose sheets to tape flat on the table, never mounted on board), steel rule, tape, chalk, shears, flaw stickers, transparent templates, pattern weights, test cloths (plain, regular print, one bordered piece), spare of each |
| Lighting | Small diffuse LED panel; matte table cover in a colour that contrasts with every test cloth |
| Laptop kit | Platform-tools, two data-rated USB-C cables, USB-C to A adapter, power strip |
| Backup evidence | The Round 2 video and a screen recording of a full run, in case the live demo fails |

## Hour plan

| Hours | Goal | Exit check |
|---|---|---|
| 0:00–0:30 | Handover. Note the time and any rules sheet. No account is added, ever | Rules on ADB, Wi-Fi and charging are known |
| 0:30–1:00 | Install by the first path that works. Grant camera only. Open the probe screen and photograph it | App runs; probe values written into the run notes |
| 1:00–2:00 | Marker capture under venue light. Steel-rule error test at 10 points. Set the guard band from the worst error | Measured error table for this phone and this room |
| 2:00–4:00 | Backend self-test. NPU path proven with the delegated-node share, or the reason it failed logged. First full flow end to end; record the screen | **Gate at hour 4:** if the NPU or any feature is unstable, ship the fallback and stop tuning it |
| 4:00–10:00 | Final-only features in priority order (below). Mentor round one with a complete flow | Each feature is behind a switch and off unless it passes its test |
| 10:00–12:00 | Real-cloth test set on the loaner: 20 cases, wrong fits must be zero | Result table |
| 12:00–18:00 | Rest in shifts; one person always on the device. Fix only what the test set exposed | No new features after hour 18 |
| 18:00–22:00 | Fifteen-minute device session with our own log: latency, memory, thermal, battery. Mentor round two with the full judge-run demo | Device table; demo runs twice without help |
| 22:00–26:00 | Pitch rehearsal, three timed runs. Deck numbers updated to the loaner's measurements | Everyone can run the demo alone |
| 26:00–freeze | Final build, tag `final-freeze`, push. Hands off | Repository matches the build on the phone |

## Final-only features, in order

Each must pass its own test before it is switched on. None may put a wrong fit at risk.

1. NPU path for cloth reading with the on-screen backend chip and log. This is the "use of AI and the phone" line.
2. Tiled boundary refinement on the NPU for sharper edges, with a measured outline-error comparison against the Round 2 path.
3. Cut verification, if it did not ship in Round 2: after a cut, the new photo is compared with the plan and the deviation is reported.
4. Tap-to-outline for a flaw, replacing the sticker threshold.
5. The remaining "Final only" items in [the PRD](../product/04-prd.md), in this order and only if 1 to 4 are done by hour 10: the chalk check on plain cloth (about half a day's work, so started only with a clear run); voice commands for next and repeat; Kannada; spoken measurement entry; close-range point guidance with sticker tags.

## Demo on the day

The judge-run script is in [demo, video and deck](05-demo-video-deck.md). At the venue: the judge chooses the cloth and the measurements, plays the customer for the join approval, and places the flaw. Say one limit out loud before a judge finds it.

## Hygiene

- No Google or vivo account. No app other than ours. No system setting changed beyond developer options and what the handover sheet allows.
- No benchmark apps and no performance overlays during the scored period; they show up in the same trace as our app.
- No debug logging to logcat in the release build; the app's own run log is enough.
- At return: clear app data from settings, uninstall if asked.

## If things go wrong

| Problem | Response |
|---|---|
| Cannot install by ADB | Wireless debugging, then file transfer and the on-device installer. Ask an organiser at minute 15, not hour 2 |
| Native library fails to load | Check page size on the probe screen; install the 16 KB-verified build from the stick |
| NPU delegate fails or delegates under 90% | GPU path, logged with the reason. Say so in the pitch; a logged fallback is in the rubric |
| Stills capped at 12 MP or the ultrawide is unavailable | No change; the design assumes the main camera at 12 MP |
| Venue light causes glare | Diffuse panel, matte cover, exposure lock; the capture gate refuses a bad photo |
| No offline Hindi voice | Bundled voice |
| Live demo fails in front of the jury | Play the screen recording made at hour 4 and continue with the physical template check |
