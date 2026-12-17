---
name: ticket
description: Take a ticket (T-xxx) from the work breakdown to a reviewed pull request. Use when asked to build, start or finish a ticket.
argument-hint: T-xxx
---

Ticket: $ARGUMENTS

1. Read its row in `docs/plans/02-work-breakdown.md`, the stories it names in `docs/product/03-user-stories.md`, and the architecture document for its module. Check that the tickets it depends on are merged; if one is not, say so and stop.
2. Work in a worktree on a branch named `<type>/<ticket>-<slug>`, cut from `origin/main`. Touch one module.
3. Turn "Closes when" into failing tests. If it needs a phone, real cloth or a person, build up to that point and say what is left for a person to do.
4. Implement against the interfaces in `core/model`. If one does not fit, stop and propose a decision record instead of changing it.
5. Replace the module's fake in `AppGraph` only once the real one passes its tests.
6. Run `scripts/verify.sh`. For native or packaging changes also run `./gradlew build`.
7. Have the `ticket-reviewer` agent review the diff against the ticket, and fix what it finds.
8. Open a pull request with the template filled in. Do not merge it.
