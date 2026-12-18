# One Last Cut

Offline Android app (Kotlin, Compose). A tailor photographs a customer's cloth; the app measures it and shows which versions of the order it can still make. A wrong "fits" ruins someone's cloth, so correctness and honest refusals come before everything else.

## Commands

| Task | Command |
|---|---|
| Check a change before calling it done | `scripts/verify.sh` (format, tests, lint, module graph, licences, offline manifest) |
| Fix formatting | `./gradlew spotlessApply` |
| Fast loop on one module | `./gradlew :core:solver:test` |
| One test | `./gradlew :core:solver:test --tests '*SomeTest*'` |
| Install on a phone | `./gradlew :app:installDebug` |

No Java on the PATH? Run `. scripts/java-home.sh` first; it uses Android Studio's JDK and SDK.

## Where to look

- `docs/00-index.md` maps every document. Read what the task needs, not the whole set.
- `docs/architecture/01-system-architecture.md`: modules, interfaces, coordinate frames. This is the contract.
- `docs/decisions/decision-log.md`: what was decided and why. It wins over `docs/research/`.
- `docs/plans/02-work-breakdown.md`: tickets (`T-xxx`), each with the check that closes it.
- `docs/plans/07-engineering-handbook.md`: conventions, definition of done, review, merging.

## Rules that must hold

- **Verdicts are sound.** Never return NO FIT from an unfinished or cautious-grid search. Timeouts and errors are `Unresolved`.
- **No silent fallback.** If another path runs (NPU to GPU, AI to manual, fine to coarse), record it in the run log and show it.
- **Offline.** No `INTERNET` permission, from us or from a library.
- **Core is plain Kotlin.** No Android imports in `core/*`. Module dependencies follow the graph in the system architecture.
- **Lengths are typed.** `Um` for stored and verified geometry, `Mm` for measurements in progress. Pixels stay in `vision/`; inches and centimetres stay at the UI edge.
- **Results, not exceptions.** Expected outcomes are sealed types. Exceptions mean a programmer error.
- **Contracts are shared.** Do not change `core/model` types or interfaces to suit one module. Propose a decision record first.
- **Never invent evidence.** Measurements, field results and expected answers come from people or the reference oracle. Do not edit a golden file or loosen a test to get a pass.
- **Credit everything.** A new library or model gets its `THIRD_PARTY.md` row in the same commit. Code is written inside the Cup window; do not paste in finished code from elsewhere.

## Working here

- One branch and one worktree per task, one module per branch. Other sessions may be using the main checkout.
- `main` is protected. Open a pull request; CI must pass.
- Write the tests first in `core/*`, from the ticket's acceptance check.
- Commits: `type(scope): imperative subject`, with feat, fix, chore, refactor, docs, test or perf. The scope is the module. No attribution trailers or AI co-authors.
- Comments say why, never what.
