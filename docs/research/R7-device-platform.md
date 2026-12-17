# R7 Device, platform and compatibility research

Written 17 Dec 2026. Scope: iQOO 16, vivo/OriginOS quirks, Android toolchain, Snapdragon AI/GPU, HackTracker budget, Final logistics, Round 2 submission, test devices.

Tag legend: [page read] = I opened the page and read it. [snippet] = from a search result summary only. [memory, unverified] = from my own background knowledge, not checked today; treat as a hypothesis to test on a device.

Browser note: the `browse` skill reported `NEEDS_ASIDE` (Aside not installed), so I used WebFetch as the fallback for all page reads. I did not log in, submit forms or download anything. About 33 lookups, slightly over the ~25 budget, because the device facts were scattered.

---

## 1. Summary and recommendation

**What our notes got right.** "Snapdragon 8 Elite Extreme Gen 6" is the correct, official name. India launch on 7 January 2027 is correct (iQOO India CEO Nipun Marya announced it on X; reported 8 Dec 2026). That is 11 days after the Final, as the notes say.

**What our notes are missing or should soften.**
1. China launch was **29 Sep 2026** (not in our notes).
2. A "Q4" companion chip sits next to the Snapdragon. It is iQOO's own, not Qualcomm's. It matters for HackTracker only if it shows up in load figures; it is not a developer-addressable NPU.
3. Everything below on cameras, RAM and storage is the **China** spec. The India camera and RAM spec was still unpublished as of 8 Dec 2026. The Final loaner may be an India or pre-production unit. Verify on handover, do not hard-code.
4. The iQOO 16 GPU is reported by one outlet as "Adreno 850". Qualcomm's own page gives no number. Do not cite a GPU model number anywhere in our docs.
5. Qualcomm AI Hub already lists the exact SoC (SM8975) as a cloud device since 12 Oct 2026. That is a free way to profile before the Final.

**Recommendations (decisions to take now).**
- **Build target:** minSdk 31, targetSdk 36, compileSdk 37. The reasoning: LiteRT NPU needs API 31+ and arm64-v8a; the Final phone runs Android 17 (API 37); Play's targetSdk rule (36) is irrelevant to a sideloaded prototype but costs nothing to meet.
- **Toolchain pin:** AGP 9.5.3, Gradle 9.6, JDK 17, NDK 28.2 (16 KB aligned by default), Kotlin 2.4.21, Compose BOM 2026.12.00, CameraX 1.7.0. Do not chase Kotlin 2.5.0 or CameraX 1.8.0-alpha.
- **Do not depend on any vivo, Google-account or cloud service on the Final device.** Bundle every model, the TTS voices and the markers' resources in the APK or in `adb push`ed files. Prove the install path with a vivo phone before the Final (section 3.1).
- **NPU strategy:** ship a model that runs on three delegates (NPU via LiteRT/QNN, GPU, CPU) and choose at first launch by a 1-second self-test. Do not rely on ahead-of-time (AOT) compiled NPU binaries built for an older Hexagon version; the Gen 6 Hexagon architecture version is not public in anything I could read (section 5).
- **HackTracker posture:** treat the metric list as a scoring rubric for efficiency. Design for low, flat power: no continuous camera, burst inference, release camera and models when idle. Do nothing to hide or throttle what HackTracker sees.
- **Round 2 submission:** the deadline is "by Dec 20" with no time. Plan to submit by the evening of 19 Dec.

---

## 2. iQOO 16 specification

All values are for the **China** model unless stated. Primary sources are launch-day press write-ups (29 Sep 2026); iQOO has not published an official spec sheet that I could read.

| Item | Value | Status | Source |
|---|---|---|---|
| SoC | Snapdragon 8 Elite Extreme Gen 6, 2 nm, octa-core, up to 5 GHz prime cores (Qualcomm) | Confirmed | Qualcomm product page [page read] https://www.qualcomm.com/smartphones/products/8-series/snapdragon-8-elite-extreme-gen-6-mobile-platform.md (undated); FoneArena 29 Sep 2026 [page read] |
| Companion chip | iQOO "Q4" gaming/compute chip (dual-chip design). iQOO claims 19% AI processing gain | Confirmed (iQOO claim) | Gizbot 8 Dec 2026 [page read] |
| Qualcomm model number | SM8975 (Extreme Gen 6); SM8950 (Gen 6) | Confirmed | Qualcomm AI Hub release notes, 14 Dec 2026 [page read] |
| NPU | Reengineered Hexagon NPU with Element Accelerator for transformers; Qualcomm claims 35% faster, 33% better perf/W vs previous gen | Confirmed (vendor claim) | Qualcomm page [page read]; GSMArena 10 Sep 2026 [page read] |
| GPU | Adreno, Qualcomm claims +44% performance and +40% efficiency; supports OpenCL 3.0 FP, OpenGL ES 3.2, Vulkan 1.4 | Confirmed (no model number) | Qualcomm page [page read] |
| GPU model number | "Adreno 850" | **Unverified**; one outlet only, other outlets conflict | FoneArena [page read]; Android Headlines [snippet] |
| RAM | 12 GB or 16 GB LPDDR5X | Confirmed (China) | FoneArena [page read] |
| Storage | 256 GB, 512 GB or 1 TB UFS 4.1 | Confirmed (China). China SKUs: 12+256, 12+512, 16+512, 16+1TB | FoneArena, Gizbot 30 Sep 2026 [page read] |
| Main camera | 50 MP, 1/1.3", f/1.68, OIS | Confirmed (China) | FoneArena [page read] |
| Ultrawide | 50 MP, f/2.05 (sensor size, OIS, focal length not listed) | Confirmed (China). India reports conflict: TelecomTalk says 50 MP, but the iQOO 16s is reported at 8 MP | FoneArena; TelecomTalk/91mobiles [snippet] |
| Telephoto | 50 MP periscope, 3x optical, 1/1.95" Sony sensor, f/2.65, OIS (CIPA 5.0) | Confirmed (China) | FoneArena [page read] |
| Focal lengths (mm), minimum focus distance, per-lens OIS on ultrawide | **Not published anywhere I found** | Unknown. Measure with Camera2 `LENS_INFO_AVAILABLE_FOCAL_LENGTHS` and `LENS_INFO_MINIMUM_FOCUS_DISTANCE` on first boot | n/a |
| Selfie | 32 MP, f/2.2 | Confirmed (China) | FoneArena [page read] |
| Display | 6.85", 3168x1440, Samsung M16 LTPO AMOLED, up to 165 Hz, 2,800 nits HBM, 10,000 nits peak, HDR10+, Dolby Vision | Confirmed (China) | FoneArena [page read] |
| Battery / charging | 8,400 mAh, 100 W wired, 40 W wireless | Confirmed (China). One early leak said 8,500 mAh; ignore | FoneArena; Gizbot [page read] |
| Software | Android 17 with OriginOS 7 (China). India software not stated in launch coverage; Amazon India page confirms OriginOS 7 per one outlet | China confirmed; India likely OriginOS 7 (iQOO 15 shipped OriginOS 6 in India) | FoneArena [page read]; Gizbot/other [snippet] |
| Other | Wi-Fi 7, BT 5.4, USB-C 3.2 Gen 1, NFC, IP68+IP69, 163.75 x 76.9 mm, 222-230 g, ultrasonic fingerprint, IR blaster | Confirmed (China) | FoneArena [page read] |
| China launch | **29 Sep 2026** (on sale next day) | Confirmed | FoneArena 29 Sep 2026 [page read]; Notebookcheck [snippet] |
| India launch | **7 Jan 2027**, with iQOO 16s, announced by Nipun Marya on X; Amazon India microsites live | Confirmed (announcement), 8 Dec 2026 | Gizbot https://www.gizbot.com/mobile/news/iqoo-announces-launch-date-for-iqoo-16-and-iqoo-16s-in-india-what-to-expect-130143.html [page read] |
| India price | Rumour only (about Rs 86,000 to 89,999) | Rumour | 91mobiles/Gizbot [snippet] |

**Implications for the app.**
- The loaner may expose 50 MP sensors but Camera2 for third-party apps on vivo often caps output near 12.5 MP binned (section 3.3). 12 MP is enough for fiducial rectification of a garment on a table. Plan for it.
- The telephoto is a long-focus periscope; its minimum focus distance is probably much longer than the main camera's [memory, unverified]. Use the main camera (and possibly the ultrawide) for close-range garment capture, and test tele only for far-field framing.
- 16 GB RAM variants exist, so a model memory ceiling of roughly 1 GB resident is safe on the Final, but not on the mid and low-RAM test devices.

---

## 3. OriginOS and vivo quirks

Almost none of this was verifiable from public pages today. My searches for OriginOS developer-option, USB-install and background-restriction documentation returned nothing relevant [snippet]. Everything in 3.1 to 3.5 is [memory, unverified] and should be turned into a **rehearsal on any vivo or iQOO phone before 20 Dec**, ideally an iQOO 15 or vivo X300 that already runs OriginOS 6. The point is to find the surprises before the 30-hour clock starts.

### 3.1 Developer options and installing without an account
- Developer options: Settings, About phone, Software version, tap the build/version number about 7 times [memory, unverified]. Then enable USB debugging. vivo has historically had extra toggles such as "USB debugging (Security settings)" and "Install via USB", and sometimes a PIN prompt [memory, unverified].
- Risk: on some vivo builds, `adb install` triggers an on-device "Install from USB" confirmation, and some require a vivo account sign-in to allow it [memory, unverified]. The Final forbids personal accounts, so this could cost hours. Mitigations, in order:
  1. Rehearse `adb install -r -t app.apk` on a vivo phone with no vivo account and note every prompt.
  2. Wireless debugging (`adb pair`/`adb connect`) as a second path.
  3. Sideload via file transfer and the on-device package installer (needs "install unknown apps" for the file manager; likely allowed).
  4. Ask the organisers now whether the loaner arrives with developer options on and whether a team-neutral vivo/Google account exists for the install prompt. This is the single most useful question to ask. See section 9.
- Use a **release-signed or debug-signed APK with a fixed keystore** so reinstall over the top works with no uninstall (uninstall would wipe offline models in app storage). Prefer pushing models to `/sdcard/Android/data/<pkg>/files/` via `adb push` or bundling them as install-time assets.
- Rules check: terms say no modification of the device and no interference with HackTracker [page read, https://iqoobuilderscup.reskilll.com/terms/, fetched 17 Dec 2026]. Enabling developer options and installing an app is not "modification" in any ordinary sense, but the terms do not mention it. Confirm in writing.

### 3.2 Background and battery restrictions
- OriginOS/Funtouch kills background and "high power consumption" apps aggressively, and may stop a foreground service when the screen goes off [memory, unverified]. Check: Settings, Battery, Background power consumption management; "Autostart"; "High background power consumption". For a capture app that is foreground the whole time this mostly does not matter, but a long TTS or inference job that survives a screen lock would. Design so a job completes in the foreground with `FLAG_KEEP_SCREEN_ON` or a short foreground service, and never rely on background work.
- Do not ask the user to alter battery settings during judging; that is a mod to the device state and also shows up in HackTracker.

### 3.3 Camera API
- Camera2 hardware level on vivo flagships is usually FULL or LEVEL_3 [memory, unverified]. Verify with `adb shell dumpsys media.camera | grep -i "hardware level"` or a 20-line Camera2 probe in the app.
- Multi-camera: vivo exposes a logical back camera with physical IDs. One public forum report (vivo X60 Pro+) shows the logical camera returning four physical IDs, and "highest resolution 12 MP" even though the phone advertises 50/100 MP, with the full-res modes appearing locked to the stock camera app [snippet, https://community.latenode.com/t/how-to-access-full-resolution-photos-from-vivo-x60-pro-using-camera2-api/28635, undated, single anecdote]. Expect similar on iQOO 16: binned 12.5 MP output by default; `SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION` may or may not be exposed.
- Third-party access to ultrawide and tele: generally via `physicalCameraIds` of the logical camera and `CameraX` zoom ratio. CameraX 1.7.0 supports concurrent camera and zoom; the 1.8.0-alpha01 notes show device-specific physical-ID quirks on at least one other OEM [page read, https://developer.android.com/jetpack/androidx/releases/camera, fetched 17 Dec 2026]. Plan: CameraX for preview and capture on the default back camera (main). Add Camera2 interop only if you need the ultrawide.
- Recommendation: design the capture pipeline to need only the main camera at 12 MP. Treat ultrawide and tele as optional stretch.
- Probe list for the first hour: hardware level, focal lengths, min focus distance, available physical IDs, max JPEG size per ID, `LENS_INTRINSIC_CALIBRATION` and `LENS_DISTORTION` availability, OIS, `CONTROL_AF_AVAILABLE_MODES`, and whether the HAL returns a processed (skin, beauty, HDR) look on YUV vs JPEG. Print them to a screen; do not rely on `adb` if it is blocked.

### 3.4 ARCore
- ARCore certification is not required by the project (we use fiducials, not SLAM). I did not find a certification statement for the iQOO 16 and did not spend lookups on it. Do not take a dependency.

### 3.5 Text-to-speech and Indian languages
- Google Speech Services (Google TTS) is typically the default engine on India vivo/iQOO builds, with voice data downloadable per language [memory, unverified]. Offline voices must be downloaded **before** use, which on a loaner with no account and unknown Wi-Fi is risky.
- Recommendation: do not depend on the system TTS voice pack. Bundle an on-device TTS (for example a small Piper or Sherpa-ONNX voice) as the primary, with system TTS as a fallback. This also keeps "fully offline" honest. (Details belong to the AI-stack researcher, R1.)

### 3.6 AICore / Gemini Nano
- A Gizbot article lists vivo X300/X300 Pro (and X200 line) as Gemini Nano v3 devices; **iQOO 15 is not in that list**, and I found nothing on the iQOO 16 [snippet, https://www.gizbot.com/mobile/news/vivo-x300-pixel-10-galaxy-s26-oneplus-15-google-gemini-intelligence-supported-devices-125645.html, undated]. Model download also needs internet and likely a Google account. Treat as unavailable. Do not build on it.

---

## 4. Android targets and toolchain versions (as of 17 Dec 2026)

| Item | Current value | Recommendation | Source |
|---|---|---|---|
| Latest Android | Android 17, API level 37, released June 2026 | compileSdk 37; the iQOO 16 ships Android 17 | Android Developers Blog, Jun 2026 [snippet] https://android-developers.googleblog.com/2026/06/Android-17.html |
| Google Play target rule | New apps and updates must target API 36 by 31 Aug 2026 (extension to 1 Nov 2026) | targetSdk 36 (not needed for sideloading, but zero cost). API 37 is allowed; it removes the opt-out for orientation/resizability restrictions on large screens, which is not relevant to a phone | Play Help page [snippet] https://support.google.com/googleplay/android-developer/answer/11926878 |
| minSdk | n/a | **31**. LiteRT NPU requires API 31+ and arm64-v8a | LiteRT NPU docs [page read] https://developers.google.com/edge/litert/next/npu |
| 16 KB page size | Play: apps targeting API 35+ must support 16 KB pages on 64-bit devices; updates blocked from **1 Feb 2027** if not. NDK r28+ builds 16 KB aligned by default; AGP 8.5.1+ needed for zip alignment | Build with NDK 28.2 and verify with `zipalign -c -P 16 -v 4` and `check_elf_alignment.sh` | Android docs [page read] https://developer.android.com/guide/practices/page-sizes |
| AGP | **9.5.3** (9.5 line); needs Gradle 9.6.0, JDK 17, SDK Build Tools 36.0.0, default NDK 28.2.13676358; max API 37 | AGP 9.5.3, Gradle 9.6 | AGP release notes [page read] https://developer.android.com/build/releases/gradle-plugin |
| Kotlin | 2.4.21 listed as latest; 2.4.0 released 3 Jun 2026, 2.4.20 on 7 Sep 2026; 2.5.0 planned Dec 2026 (RC2 25 Nov), not confirmed released | Pin **2.4.21** | JetBrains blog / kotlinlang.org [snippet] https://kotlinlang.org/docs/releases.html |
| Compose BOM | **2026.12.00** (latest listed; release date not shown) | Use it | Android docs BOM mapping [page read] https://developer.android.com/develop/ui/compose/bom/bom-mapping |
| CameraX | **1.7.0**, released 18 Nov 2026 (1.8.0-alpha01 on 16 Dec 2026). The Compose artifact `camera-compose` 1.7.0 requires compileSdk 37 and AGP 9.2.0+ | CameraX 1.7.0 | CameraX release page [page read] https://developer.android.com/jetpack/androidx/releases/camera |
| LiteRT | 2.3.0+ ships NPU runtime libraries as Maven packages; AI Hub moved to LiteRT 2.4.0 on 14 Dec 2026 | LiteRT 2.4.x; check stable status | LiteRT NPU docs [page read]; AI Hub release notes [page read] |
| OpenCV | GitHub shows 5.1.0 as latest release ("06 Nov"; year not shown). The 5.0.0 notes say the Android SDK was built with an old NDK and its C++ standard library is **not 16 KB aligned**; a package with a "16kb-page-fix" suffix is provided for Play | Use a 16 KB-fixed package, or build OpenCV with NDK r28. **Run the alignment check on the shipped `libopencv_java*.so`** | OpenCV GitHub releases [page read] https://github.com/opencv/opencv/releases; a single blog says 4.12.0 fixed it [snippet] |
| ONNX Runtime | AI Hub added ORT 1.30 and the QNN execution provider update in Sep and Dec 2026. Android 16 KB status of the Maven AAR not checked | If used, run the alignment check | AI Hub release notes [page read] |
| Qualcomm libs | QAIRT/QNN libs for Android have been 16 KB page-aligned since v2.30.0 (31 Dec 2024) | OK | Qualcomm release notes [page read] https://docs.qualcomm.com/bundle/publicresource/80-63442-10/topics/release_notes.md |

**Edge-to-edge, predictive back, permissions** [memory, unverified; not checked today]: with targetSdk 35+ edge-to-edge is enforced, so use `enableEdgeToEdge()` and `WindowInsets` padding; predictive-back animations are on by default from API 36 targets, so use `BackHandler` / `PredictiveBackHandler`. Camera needs only the `CAMERA` runtime permission; for saving to the gallery use MediaStore (no storage permission); there is no need for the audio or location permissions, and not requesting them is good HackTracker hygiene.

---

## 5. Snapdragon AI and GPU support

**What I confirmed.**
- Qualcomm AI Hub lists **Snapdragon 8 Elite Gen 6 (SM8950) and 8 Elite Extreme Gen 6 (SM8975) as cloud devices since 12 Oct 2026**. Latest QAIRT is **2.53.0** (7 Dec 2026), AI Hub client 0.60.0, LiteRT 2.4.0, ORT 1.30 + QNN EP; TFLite models need TF Lite 2.19.0+ [page read, https://workbench.aihub.qualcomm.com/docs/hub/release_notes.html, release of 14 Dec 2026].
- Qualcomm AI Engine Direct SDK page downloads at 2.52.0 (31 Oct 2026); release notes only say "Support new SoC" without naming it, so **I cannot name the first SDK version that supports Gen 6**. Practical reading: AI Hub supports SM8975 with QAIRT 2.53.0, so use 2.53.0 or newer [page read, https://docs.qualcomm.com/bundle/publicresource/80-63442-10/topics/release_notes.md; and AI Hub notes].
- LiteRT NPU: Qualcomm AI Engine Direct is supported with both AOT and on-device (JIT) compilation. The docs list Hexagon runtime modules v65 to **v81**; I saw no later module [page read, LiteRT NPU docs, 17 Dec 2026]. Gen 5 is v81. The Gen 6 Hexagon version number is not in any page I read. **Risk:** an AOT-compiled model for v81 may not load on Gen 6 hardware. JIT compile on the device, or fall back to GPU/CPU, is the safe path. Delivery in LiteRT docs is via Play AI Packs; for a sideloaded build, put the `.tflite` in `assets/` for JIT compile [page read].
- GPU compute: Qualcomm lists OpenCL 3.0 FP, OpenGL ES 3.2 and Vulkan 1.4 for the platform [page read]. On Android, vendor OpenCL is not guaranteed to be loadable by third-party apps (it is `libOpenCL.so` in the vendor partition and sometimes blocked by namespace rules) [memory, unverified]. LiteRT's GPU delegate (OpenCL/OpenGL/Vulkan backends internally) is the safer route.
- Gen 6 NPU architecture: new Element Accelerator, shared memory 50% larger, up to 50% faster INT4 prefill [page read, GSMArena 10 Sep 2026]. These help LLMs; a segmentation CNN gains little. Do not over-invest in NPU for a small segmentation model: a quantised model at 512x512 on GPU is likely a few milliseconds and less risky. Decide by benchmark on AI Hub (free) and on the device.

**What works unchanged on a mid-range Snapdragon or a MediaTek phone for Round 2.**
- CameraX, OpenCV (ArUco/AprilTag detection, homography, `warpPerspective`), the CPU layout solver, system TTS and the bundled TTS: all device-independent.
- LiteRT with CPU (XNNPACK) and GPU delegates works across vendors. NPU delegate works with Qualcomm HTP and MediaTek NeuroPilot (both listed in LiteRT docs, MediaTek modules v8 and v9) but support on mid-range chips is spotty [page read for list; "spotty" is memory, unverified]. Auto-fall back and record which delegate ran.
- Do not use QNN-only or vendor SDK APIs directly in the app; go through LiteRT so that the same APK runs on any Android phone for the Round 2 demo, as the rules require ("Any Android phone works for the prototype").

---

## 6. HackTracker and the performance budget

### 6.1 What is public
- Official: "How a build runs on a finalist's competition phone, from handover to the build freeze: battery, heat, memory, CPU and GPU load, frame rate, the phone features it uses and how its AI agents behave." Teams see no live data and are told before the handover. 10 of 100 Final points are for HackTracker performance and integrity [page read, https://iqoobuilderscup.reskilll.com/, 17 Dec 2026].
- Terms section 6: records "battery, temperature, memory, processor load, phone capabilities used, and AI agent steps". It does not read the content of personal messages, contacts, call logs, photos or files. My fetch summary also said it excludes location, camera and microphone *content*, but the wording was condensed, so re-read the exact sentence before relying on it. Tampering, disabling, reverse engineering or working around HackTracker means disqualification [page read, https://iqoobuilderscup.reskilll.com/terms/, 17 Dec 2026].
- **Earlier 2026 events used HackTracker as a hard scorer.** City-battle weights (post dated 22 Aug 2026): End product quality 30% (jury), Novelty and impact 20%, **Creative phone use (camera, voice, on-device AI) 15% from HackTracker**, Technical depth 15%, **Office Kit usage 10% from HackTracker**, Demo 10%. The data "is measured automatically, so pitches can't claim phone-first use that the data doesn't show" [page read, https://blogs.reskilll.com/iqoo-hackathon-2026-india-phone-first-ai-hackathon-iqoo-reskilll/, 22 Aug 2026]. A 29 May 2026 guide says Office Kit usage "directly impacts your score" and more phone-laptop bridging earns more [page read, https://blogs.reskilll.com/how-to-prepare-for-iqoo-hackathon-2026-a-complete-guide-for-participants/].
- **The Builders Cup rubric does not mention Office Kit** and gives HackTracker only 10 points plus 30 points for "working solution" and 20 for "Use of AI and the phone". Whether phone-feature breadth is also pulled from HackTracker into those 50 points is unknown. Assume yes.
- I found **no public write-up by earlier finalists describing HackTracker's mechanics** (searches returned only organiser posts). Mechanism is not public.

### 6.2 Reading the metrics as a rubric
| Metric | What it probably rewards | Our design implication |
|---|---|---|
| Battery | Low drain per unit work | Burst compute, idle between captures, no wakelocks |
| Heat | Staying cool, no throttling | Cap sustained inference, release GPU/NPU after use, avoid max brightness |
| Memory | Low, stable RSS, no leaks | Models loaded on demand, bitmaps recycled, cap ~600 MB peak |
| CPU / GPU load | Efficient use; possibly *evidence* of NPU/GPU use | Use the accelerator for the segmentation model; avoid busy loops |
| Frame rate | Smooth UI | 60 Hz UI with no jank; preview at 30 fps |
| Phone features used | Breadth of real phone use (camera, TTS, sensors) | Use camera, torch (if needed), haptics, TTS, display brightness lightly, and the accelerometer for tilt; make each use purposeful |
| AI agent behaviour | Visible, bounded, sensible agent steps | Our pipeline has no LLM agent. Log pipeline stages with structured step names in our own log so the story is clear; do not fake "agent" activity. Ask organisers what counts as an agent step (section 9) |

### 6.3 Engineering budget (design targets, [memory, unverified] as engineering judgement; validate on device)
- **Preview:** 30 fps analysis stream at 640x480 for marker detection with `ImageAnalysis` `STRATEGY_KEEP_ONLY_LATEST`; preview surface at 30 fps. Do not run ML on the preview. Run fiducial detection at ≤15 Hz and stop analysing once a stable lock is held for N frames.
- **Capture:** one still capture (12 MP) on lock; rectify; run segmentation once. Total user-perceived time target under 2 s from shutter to result on the flagship, under 4 s on mid-range.
- **Camera release:** release the camera in `onPause` and after the capture result is shown (the user is viewing a result, not a live feed). Re-bind on demand. Never hold the camera while TTS is speaking.
- **Inference batching:** one image per capture, batch size 1. Warm the delegate once at app start with a dummy tensor, off the main thread. Unload (close interpreter, release GPU context) after 30 s idle.
- **Thermal:** use ADPF thermal APIs (`PowerManager.getThermalHeadroom`, `OnThermalStatusChangedListener`) and drop to the next delegate (NPU to GPU to CPU) or skip optional refinement when status is MODERATE or worse. Keep inside "light" use; do not run benchmarks in the Final build.
- **Memory:** peak RSS under about 600 MB on the flagship and 350 MB on the low-RAM device; models quantised (INT8 or FP16) and under about 50 MB each. AGP 9.5 adds per-process "App memory budgets" declaration, which can help document this [page read, AGP notes].
- **Display:** let the system manage brightness; do not force max. Dark UI helps on AMOLED.
- **Logging:** keep an in-app, on-device run log (stage, delegate, ms) that the team can show in the pitch. It shows an honest efficiency story and does not touch HackTracker.

### 6.4 How to measure the same things ourselves
- `adb shell dumpsys batterystats --reset`, run scenario, `dumpsys batterystats --charged <pkg>`; Battery Historian for charts.
- `adb shell dumpsys meminfo <pkg>` for PSS/RSS; Android Studio Memory Profiler; `adb shell showmap`.
- `adb shell dumpsys gfxinfo <pkg> framestats` for frame times; **JankStats** library in-app; **Macrobenchmark** for startup and frame timing scenarios.
- **Perfetto** system traces for CPU/GPU frequency, thermal, wakeups, and the HAL; Android Studio System Trace.
- `PerformanceHintManager` (ADPF) sessions for CPU hints; `getThermalHeadroom()` for predicted throttling.
- Skin and CPU temperatures: `adb shell dumpsys thermalservice`; battery temp from `dumpsys battery`.
- `adb shell top -H -p <pid>` or Perfetto for per-thread load.
- GPU load on Adreno: `/sys/class/kgsl/kgsl-3d0/gpubusy` is often restricted on newer Android; use Perfetto GPU counters where exposed [memory, unverified].
- Qualcomm AI Hub gives per-layer latency and delegate placement for SM8975 (cloud device), which gives a good proxy for NPU timing before the Final [page read].

---

## 7. Final-day pre-flight checklist

Source facts: devices are issued at check-in on 26 Dec; no personal data or accounts on the device; participants must remove accounts before returning it; the terms do not address installing apps, internet access or USB [page read, terms, 17 Dec 2026]. Everything about the venue is unknown.

**Before travel (by 24 Dec)**
1. Build a signed release APK (and a debug APK) from a clean checkout. Run `zipalign -c -P 16 -v 4` and `check_elf_alignment.sh` on both.
2. Pack: APK, all models, TTS voice files, test images, printed markers (see 4), a spare copy of everything on a USB-C stick and on the laptop. Do not depend on downloading anything at the venue.
3. Laptop: Android SDK platform-tools, USB-C cable (data-rated, two of them), a USB-C to A adapter, a power strip, a phone stand, a small tripod.
4. Print markers on matte paper (not glossy), at the exact scale you calibrated, in 2 sizes, and a rigid backing board. Laminate with matte film or tape flat. Print 3 copies.
5. Lighting: bring a small diffuse LED panel or at least a desk lamp with a dimmer; table space is unknown, so design for an A3 area and test a smaller one.
6. Rehearse the whole install with a vivo phone with no account (section 3.1) and time it.

**First four hours at the venue**
- H0:00 (check-in): note handover time; photograph the device's initial state (no personal data) for your own record; read any handover sheet for rules on ADB, Wi-Fi, charging.
- H0:15: connect to the venue network if provided; do not sign in to any account. Enable developer options and USB debugging if permitted; if not, use the file-transfer install path.
- H0:30: install the APK. Grant camera permission only. Launch and run the in-app probe screen: Camera2 hardware level, physical IDs, max sizes, focal lengths, min focus, `getconf PAGE_SIZE`, delegate self-test (NPU/GPU/CPU latencies), TTS engines and languages, free storage, RAM.
- H1:00: capture the first test shots on the printed marker board under venue lighting; measure rectification error; set the default delegate from the self-test.
- H1:30: run a 10-minute soak, observing `dumpsys batterystats`, temperature and meminfo; do not leave debug overlays running during the real run.
- H2:00: freeze the camera config (resolution, lens, exposure lock) based on measurements; write the numbers into the pitch notes.
- H3:00: first end-to-end demo run on the device, record a backup screen recording (Android's built-in recorder) in case the live demo fails.
- H4:00: decision gate: if NPU or any feature is unstable, ship the fallback path and stop fiddling.

**Hygiene**
- Never add a Google or vivo account. Do not install any app other than ours. Do not change system settings other than developer options and what the handover sheet permits.
- Do not run any other benchmarks or performance tools that would inflate load (they also show up in HackTracker).
- Remove any accounts (none should exist) and clear app data before returning, as the terms require [page read].

---

## 8. Round 2 submission requirements

Public information only. The Reskilll portal submission form and any login-gated fields were not visible, so I stopped there.
- Prototype due "by Dec 20". **No time of day is published.** For comparison, Round 1 closed at 23:59 IST on 15 Dec [page read, https://iqoobuilderscup.reskilll.com/terms/, last updated 10 Dec 2026].
- "Repositories, demo videos and pitch decks must be submitted on the Reskilll platform before each deadline. Late submissions may be penalised or not accepted." [page read, terms].
- **Not published:** repository host or visibility requirements, video length, deck format or slide cap, file size limits, and the exact time zone handling. The rubric says 10 points for "Presentation, on the team video", so the video is the main presentation artefact.
- Evaluation 21 to 22 Dec by the mentor panel, top 15 on 22 Dec, RSVP 22 to 23 Dec [page read, rubric from the portal].
- Mentors: "No mentor scores a team they mentored"; named December jury and mentors are not published; FAQ says "a jury of industry leaders and iQOO decides the winners" [page read, https://iqoobuilderscup.reskilll.com/, 17 Dec 2026]. The earlier October finale jury names are in intel.md.
- Recommendation: submit a complete package by the evening of 19 Dec: public or shared repository with a README and attributions for open-source libraries and models (required by the terms), a demo video of under 3 minutes unless told otherwise (assumption), and a deck as PDF. Capture video on a real phone, showing the device model on screen and the on-device numbers (latency, no network icon). It supports "Phone readiness" (15 points).

---

## 9. Test-device matrix (Round 2)

| Slot | Candidate (any equivalent) | Why / properties that matter |
|---|---|---|
| **Flagship** | Any Snapdragon 8 Elite (Gen 5 class) phone with Hexagon v81, 12+ GB RAM, UFS 4, Android 16 or 17. Examples: iQOO 15, vivo X300, Samsung Galaxy S26 (Snapdragon variant, an AI Hub device since 9 Jun 2026 [page read]). If the team has none, use the AI Hub cloud SM8975 device for NPU timings and any Android 15+ phone for the rest | Closest to the Final: NPU delegate, 12 MP binned main, multi-camera, vendor ROM quirks; test 16 KB page size if available |
| **Mid-range** | Snapdragon 7 Gen 3 / 7s Gen 3 or Dimensity 7300 / 8300 class, 8 GB RAM, Android 14 or 15 | Tests GPU/CPU fallback, delegate selection, thermals under sustained load, slower camera HAL |
| **Low-RAM** | 4 GB RAM, Snapdragon 4 Gen 2 / Helio G-series class, Android 13 to 14, eMMC or slow UFS | Tests memory ceiling, model unload, low-light noise, OOM kills, time-to-result; proves "any phone" claim |

Properties to record per device: SoC and Hexagon/APU generation, RAM, Android version and API, OEM skin, camera HAL level and max third-party resolution, page size (4 KB vs 16 KB), TTS engines, delegates available, cold start time, per-stage latency, peak RSS, temperature rise over 10 minutes, battery drain per 10 captures.

---

## 10. Risks and open questions

**Risks (ranked).**
1. **Install path on the loaner** (accounts, USB prompts) could eat hours. Mitigation: rehearsal, three install paths, ask organisers.
2. **NPU incompatibility on the new Hexagon**: AOT binaries may not load; a JIT path and a GPU/CPU fallback are mandatory.
3. **Camera API surprises**: tele and ultrawide may not be exposed to third-party apps, or may be capped at 12.5 MP; the India unit may differ from the China spec.
4. **16 KB alignment**: OpenCV 5.0.0's Android SDK shipped an unaligned C++ standard library. Check every `.so`. The iQOO 16 may boot with a 16 KB page size; an unaligned library could crash or run in compat mode with a warning dialog.
5. **HackTracker unknowns**: mechanism, whether Office Kit or phone-feature breadth is scored again, what an "AI agent step" is, whether camera use is observed.
6. **Offline TTS voices**: system voice data needs a pre-download; bundle our own.
7. **Time zone and unknown time of the Round 2 deadline**.

**Open questions for the organisers (send now through the mentor or WhatsApp group).**
1. Does the loaner arrive with developer options and USB debugging on, and is ADB install permitted? Is Wi-Fi provided?
2. If the install prompt needs a vivo account, will the organisers supply a neutral one?
3. What counts as an "AI agent step" for HackTracker, and is a non-LLM vision pipeline considered?
4. Is Office Kit or any phone-laptop bridge scored in the Final as it was at the city battles?
5. Round 2: exact deadline time, repository requirements, video length, deck format.
6. Will the loaner be an India retail unit or a China/pre-production unit (camera and RAM spec)?
7. May we bring our own printed markers, lighting and tripod? Table space?

**Things I could not verify.** vivo-specific developer quirks (section 3), OriginOS 7 on India units, Gen 6 Hexagon version, first QAIRT version supporting Gen 6, ORT and LiteRT 16 KB status, Android 17 behaviour on edge-to-edge and predictive back, whether Kotlin 2.5.0 has shipped, and the exact release year of the OpenCV 5.1.0 tag.

---

## 11. Sources (access date 17 Dec 2026 unless noted)

Spec and launch
- FoneArena, iQOO 16 announced, 29 Sep 2026 [page read]: https://www.fonearena.com/blog/493703/iqoo-16-price-specifications.html
- Gizbot, iQOO 16 launched, 30 Sep 2026 [page read]: https://www.gizbot.com/mobile/news/iqoo-16-launched-snapdragon-8-elite-extreme-gen-6-8400mah-battery-165hz-display-android-17-128859.html
- Gizbot, India launch date 7 Jan 2027, 8 Dec 2026 [page read]: https://www.gizbot.com/mobile/news/iqoo-announces-launch-date-for-iqoo-16-and-iqoo-16s-in-india-what-to-expect-130143.html
- Gadgets360 camera/software article (listed in our notes): fetch refused, not read: https://www.gadgets360.com/mobiles/news/iqoo-16-16s-camera-configuration-software-support-battery-revealed-india-launch-specifications-features-12449921/amp
- Search snippets on India camera and iQOO 16s: 91mobiles https://www.91mobiles.com/hub/iqoo-16s-camera-specs-software-update-policy-india-launch/ ; TelecomTalk https://telecomtalk.info/iqoo-16s-16-india-camera-battery-details/1014966/ [snippet]
- Qualcomm product page, Snapdragon 8 Elite Extreme Gen 6 (undated) [page read]: https://www.qualcomm.com/smartphones/products/8-series/snapdragon-8-elite-extreme-gen-6-mobile-platform.md
- GSMArena, Hexagon NPU details, 10 Sep 2026 [page read]: https://www.gsmarena.com/qualcomm_outlines_the_improvements_in_the_snapdragon_8_elite_gen_6_pros_new_npu-news-74569.php

Android and toolchain
- Android 16 KB page sizes (Play deadline 1 Feb 2027) [page read]: https://developer.android.com/guide/practices/page-sizes
- AGP 9.5 release notes [page read]: https://developer.android.com/build/releases/gradle-plugin
- CameraX releases (1.7.0 on 18 Nov 2026) [page read]: https://developer.android.com/jetpack/androidx/releases/camera
- Compose BOM mapping (2026.12.00) [page read]: https://developer.android.com/develop/ui/compose/bom/bom-mapping
- Kotlin releases [snippet]: https://kotlinlang.org/docs/releases.html
- Android 17 release, June 2026 [snippet]: https://android-developers.googleblog.com/2026/06/Android-17.html
- Google Play target API requirement [snippet]: https://support.google.com/googleplay/android-developer/answer/11926878
- OpenCV releases [page read]: https://github.com/opencv/opencv/releases

Snapdragon AI
- Qualcomm AI Hub release notes, 14 Dec 2026 [page read]: https://workbench.aihub.qualcomm.com/docs/hub/release_notes.html
- Qualcomm AI Engine Direct release notes (v2.52.0, 31 Oct 2026) [page read]: https://docs.qualcomm.com/bundle/publicresource/80-63442-10/topics/release_notes.md
- LiteRT NPU docs [page read]: https://developers.google.com/edge/litert/next/npu

HackTracker, rules, event
- Portal [page read]: https://iqoobuilderscup.reskilll.com/
- Terms, last updated 10 Dec 2026 [page read]: https://iqoobuilderscup.reskilll.com/terms/
- Reskilll blog on earlier event weighting, 22 Aug 2026 [page read]: https://blogs.reskilll.com/iqoo-hackathon-2026-india-phone-first-ai-hackathon-iqoo-reskilll/
- Reskilll prep guide, 29 May 2026 [page read]: https://blogs.reskilll.com/how-to-prepare-for-iqoo-hackathon-2026-a-complete-guide-for-participants/
- Vivo camera2 forum anecdote [snippet]: https://community.latenode.com/t/how-to-access-full-resolution-photos-from-vivo-x60-pro-using-camera2-api/28635
- Gemini Nano device list [snippet]: https://www.gizbot.com/mobile/news/vivo-x300-pixel-10-galaxy-s26-oneplus-15-google-gemini-intelligence-supported-devices-125645.html
