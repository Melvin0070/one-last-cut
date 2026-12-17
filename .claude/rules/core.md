---
paths:
  - "core/**"
---

# core modules

- The specs are `docs/architecture/04-solver-spec.md` (solver, planning) and `05-pattern-drafting.md` (drafting). `docs/plans/03-test-plan.md` lists the properties each module must satisfy.
- Same input, same answer: no clock, locale, randomness, hash-order iteration or thread timing in a result.
- Round towards safety: pieces grow, cloth shrinks, partly covered cells are blocked.
- Property tests use `io.kotest:kotest-property` inside ordinary `kotlin.test` tests (decision 0021). Print the seed of a failing case and keep the case as a plain test.
- `core/model` is the shared contract. Changing a serialised type changes hashes and the canned JSON in `testdata/fakes/`.
