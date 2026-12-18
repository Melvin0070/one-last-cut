# Engineering handbook

Status: draft v1, 17 Dec 2026. How the team and its coding agents work in this repository. Tool and library versions live in [performance and compatibility](../architecture/07-performance-and-compatibility.md); this file holds the rules.

## Cup rules that bind the repository

- All code is written inside the Cup window. `git init` happens when the build starts; commits are dated and frequent. No finished code is carried in.
- Every open-source library and model is credited in `THIRD_PARTY.md` (name, version, licence, URL, what we use it for) in the same commit that adds it.
- No personal accounts or data on the loaned iQOO 16. The app needs no sign-in, and test data is invented.
- Nothing in the app inspects, throttles or interferes with HackTracker.
- Demo video and screenshots use invented order details and unbranded cloth.

## Repository layout

```
one-last-cut/
  README.md
  AGENTS.md                rules for coding agents; CLAUDE.md imports it
  THIRD_PARTY.md
  scripts/                 verify.sh, the one check to run before calling a change done
  docs/                    product, architecture, decisions, plans, research
  app/                     Android application module (Compose UI, navigation, DI wiring)
  core/
    model/                 pure Kotlin data types shared by every module (no Android imports)
    geometry/              polygons, offsets, rasterisation, units (pure Kotlin)
    solver/                layout decision engine (pure Kotlin, JVM-testable)
    drafting/              garment templates and drafting from measurements (pure Kotlin)
    planning/              variants, fold schemes, joins, option board (pure Kotlin; uses solver and drafting)
  vision/
    capture/               CameraX capture and pre-shutter checks
    rectify/               fiducial detection, homography, measurement audit
    reading/               cloth outline, border, cut-outs, repeat; AI and classic paths
  ml/                      model runtime wrapper, backend selection and logging
  speech/                  recorded clips (system text-to-speech as fallback), speech input
  orders/                  order store, approval records, export
  kit/                     printable marker sheets and their generator
  testdata/                synthetic cloth scenes, golden cases, the paper answer key
  tools/                   Python reference oracle and scene generator (dev machine only)
```

The split is deliberate: `core/*` has no Android dependency, so the solver, geometry and drafting are tested on the laptop in seconds and can be built by separate agents in parallel against the contracts in [system architecture](../architecture/01-system-architecture.md).

## Conventions

- Commits: Conventional Commits, `type(scope): imperative subject`. Types: feat, fix, chore, refactor, docs, test, perf. Scope is the module (`solver`, `rectify`, `app`). No attribution trailers and no AI co-author lines.
- Format: ktlint and the Compose rules, run by Spotless. `./gradlew spotlessApply` fixes it; the rules are in the root `build.gradle.kts`.
- Property tests: `io.kotest:kotest-property` inside ordinary `kotlin.test` tests (decision 0021).
- Comments explain a non-obvious why: intent, trade-off, workaround. They never restate the code.
- Dependencies: small, well-known packages with no transitive tree are fine. Anything large, anything with a native build step, or anything overlapping an existing dependency needs a decision record first.
- Units: every length in the domain layer is a value class (`Um` whole micrometres for stored and verified geometry, `Mm` for measurements in progress). Pixels exist only inside `vision/`. Inches and centimetres exist only at the UI edge.
- Coordinates: three frames, defined once in `core/model` and described in the system architecture: image pixels, the table frame (origin at the centre of marker T0) and the cloth frame (origin where the chosen reference edges meet, x along the grain). Stored and verified geometry is in whole micrometres.
- Errors: domain results are sealed types (`Verdict`, `CaptureResult`); exceptions are for programmer errors only. A verdict of `Unresolved` is a result, not an exception.
- No silent fallbacks. Whenever the app falls back (NPU to GPU, AI to manual, fine grid to coarse grid) it records and shows which path ran.

## Definition of done for a change

1. Unit tests pass on the JVM for any `core/*` change, including the property tests in [the test plan](03-test-plan.md).
2. Golden-scene tests pass for any `vision/*` change.
3. A solver change runs the paper answer key and the reference oracle comparison with zero wrong fits.
4. The app builds a release variant and starts on a phone.
5. New libraries or models are in `THIRD_PARTY.md`.
6. A decision that changes a contract or an ADR updates the ADR in the same commit.
7. `scripts/verify.sh` passes.

## Branching and review

- `main` always builds and passes tests. A ruleset on GitHub enforces it: pull requests only, the `build` and `title` checks must pass, no force push, no deletion. The repository admin can bypass the checks on a pull request in an emergency.
- Work on short branches, one module per branch, merged by pull request. Squash by default. Rebase when the commits stand on their own and the dated history is worth keeping. No merge commits.
- Each pull request is reviewed against its ticket in [the work breakdown](02-work-breakdown.md) by a person or a fresh-context review agent before merge.
- Tag `r2-submission` at the Round 2 upload and `final-freeze` at the venue freeze.

## Continuous integration

GitHub Actions on every pull request: the module graph check, then `./gradlew build` (format, lint, tests, release build, offline manifest, `THIRD_PARTY.md`), then 16 KB alignment. The solver oracle comparison and the golden-scene suite join when they exist. Actions are pinned to commit hashes, and Dependabot raises them monthly. The APK from `main` is kept as a build artefact so any teammate can install the latest build.

## Working with coding agents

- `AGENTS.md` holds the rules every agent loads. Detail that only matters in some folders is in `.claude/rules/`; `/ticket T-xxx` and `/add-dependency` carry the two routine procedures.
- One agent session per module branch, each in its own git worktree. Two sessions never write the same module, and none works in a checkout another is using.
- Each session is given: the module's contract from the architecture doc, its tickets, its tests' acceptance criteria and the definition of done above. It is not given freedom to change contracts; contract changes come back to the humans as an ADR proposal.
- Agents write the tests first for `core/*` modules, from the acceptance criteria.
- Physical checks cannot be delegated: the steel-rule error test, real-cloth cases and tailor trials are done by people, and their numbers are entered in `testdata/field/`.

## Agent tooling still to evaluate

Not adopted yet. Each is tried once and kept only if it saves time.

| Tool | What it would add | Check |
|---|---|---|
| Google's Android CLI with Android skills (preview) | Device streaming and SDK setup that agents can drive; official skills for AGP 9, R8 and edge-to-edge | Whether streamed devices include a vivo or Snapdragon 8-series phone, and whether it adds anything over `adb` |
| Screenshot tests on the JVM (Roborazzi, or Google's Compose screenshot plugin) | An agent can see a screen without a phone, and a changed screen shows up in review | Which is more mature with AGP 9.5; that it runs under `scripts/verify.sh` in seconds |

## Development environment (checked on the build Mac, 17 Dec 2026)

| Item | State |
|---|---|
| Android Studio | Installed. Use its bundled JDK (25); no separate Java runtime is on the PATH. `scripts/java-home.sh` finds it |
| Android SDK | Platforms 36, 37.0 and 37.1, build-tools 35.0.0 and 36.0.0, NDK 27.1 and 30.0, platform-tools (adb) |
| Rust | 1.97, available if a native solver is ever needed |
| Python | 3.14 without NumPy or OpenCV. Create `tools/.venv` and install `numpy`, `opencv-python`, `shapely`, `hypothesis` for the oracle and scene generator |
| CMake, Ninja | Not on the PATH; the SDK's own CMake is used by Gradle if native code is added |
| Phone | None attached yet. See the device matrix in performance and compatibility |

## Logging and diagnostics on the device

The app keeps a local, user-visible run log per order: capture checks, marker residual, guard band, backend used for each model call with its latency, solver nodes and time, verdict. Nothing leaves the phone. The same log feeds the device test in the test plan and is what we show a judge who asks what the phone did.
