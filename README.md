# One Last Cut

Before the first cut, and after every cut, the phone shows a tailor which versions of an order the customer's cloth can still make, and the customer approves one before anything is cut.

iQOO Builders Cup 2026, Productivity track. Android, Kotlin and Compose, fully offline.

**Status, 20 Dec 2026:** the app walks one order from start to finish, with real modules landing behind the interfaces (solver, planning, drafting, capture, rectify, reading, orders). On commit `0f14387`, 618 JVM and Robolectric tests passed across 12 modules, and a release APK built with `scripts/release.sh` passed the 16 KB alignment, signature and no-`INTERNET` checks; see the [evidence index](docs/plans/13-evidence-index.md). Those are desktop results. Nothing in this repository yet records a measurement on a phone or on real cloth; handset and field checks are tracked in [handset checks](docs/plans/09-handset-checks.md).

## Build it

You need Android Studio, with SDK platform 37.1 and build-tools 36.0.0 from its SDK Manager.

```bash
./gradlew :app:installDebug   # install on a connected phone (Android 12 or later, arm64)
scripts/verify.sh             # every check a change must pass
scripts/release.sh            # release APK plus its checks and SHA-256 (team keystore; --debug-key to rehearse)
python3 tools/evidence_index.py --release build/release/<apk>.txt   # refresh the evidence index after a test run
```

No Java on the PATH? Run `. scripts/java-home.sh` first to use Android Studio's JDK and SDK.

Coding agents read [AGENTS.md](AGENTS.md); it is also the shortest summary of the rules for people.

## Start here

| If you are… | Read |
|---|---|
| Anyone | [docs/00-index.md](docs/00-index.md) |
| Deciding what we are building | [Concept v2](docs/product/01-concept-v2.md), then the [PRD](docs/product/04-prd.md) |
| Building | [System architecture](docs/architecture/01-system-architecture.md), [decision log](docs/decisions/decision-log.md), [work breakdown](docs/plans/02-work-breakdown.md) |
| Running the week | [Build plan](docs/plans/01-roadmap-and-build-plan.md) |
| Doing the field work | [Field kit and interviews](docs/plans/06-field-kit-and-interviews.md) |
| Pitching | [Demo, video and deck](docs/plans/05-demo-video-deck.md) |

## Rules we work under

- All code is written inside the Cup window, with dated commits.
- Every open-source library and model is credited in `THIRD_PARTY.md`.
- Every number we publish was measured and sits on a result sheet.
- The app never shows a layout it could not verify.
