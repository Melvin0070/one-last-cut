# Order planner

`OrderPlanner` is the one way from cloth and an order to verdicts. The studio plans through it.

```kotlin
OrderPlanner(drafter, PlanSettings(grid, pieceGap)).plan(cloth, order, joins = null): Flow<OrderPlan>
```

Each `OrderPlan` holds the order as written, then every other acceptable sleeve length, then a joined option if one was tried. An option is `Pending`, `NotPlanned` (the order is outside a flat single-layer plan) or `Decided` with the exact `Problem`, the verdict and the step that settled it.

| Step | What it can answer |
|---|---|
| `SIZE` | NO FIT, when one piece or the total area cannot fit inside the guard at any position |
| `ROWS` | FITS, from bounding boxes in columns on a plain rectangle. Milliseconds, no cell cap |
| `GRID` | FITS, TOO TIGHT, NO FIT or NOT DECIDED, over every turn the template allows with pairs on one turn |
| `JOIN` | FITS WITH ONE JOIN or NOT DECIDED, only after the plain order is proven not to fit |

## Photographed cloth

```kotlin
val cloth = (squareCloth(measured) as ClothSquaring.Squared).cloth
val chalk = (chalkFrame(cloth) as ChalkFraming.Ready).frame
planner.plan(SquaredStock(cloth, guard, chalk), order)
```

| Step | Problem | What it can answer |
|---|---|---|
| 1 | Outer rectangle, size only | NO FIT |
| 2 | Inner rectangle, with 3/5 of the time | FITS, after the exact check on the outline as measured |
| 3 | Outer rectangle, with the rest | NO FIT from a completed search. Its layouts are never shown |

Anything else is NOT DECIDED. `Decided.problem` is the outer problem for NO FIT and the inner one otherwise. The inner problem also keeps `ChalkFrame.reserve` clear, because its sides have to be chalked before marking (decision 0029). Pass `chalk = null` only when the sides are edges the tailor can touch. `replayFit` and `tapeGuide` take the same `SquaredStock` and repeat the check. Joins and the three advice functions below take a `PlanCloth` only.

## After a cut

```kotlin
val check = checkRemnant(stock, before, earlier, claimed, waiting, now)
val left = SquaredStock((stock.cloth.without(check.gone) as ClothSquaring.Squared).cloth, guard, chalk)
planner.plan(left, order, cut = listOf(CutPiece(id, turn)))
```

`checkRemnant` compares the cloth as photographed after a cut with the approved plan. It says for each claimed cut how far it is from its line, and for each piece still to cut whether its place is `SAFE`, `UNPROVEN` beside a neighbouring cut, or `LOST`. Plan nothing from it when `explained` is false. `without` keeps the squared frame, so layouts and chalk lines keep their coordinates. Only `certain` areas can help to prove NO FIT. Pieces in `cut` need no cloth, and the other piece of a pair keeps the turn of the one already cut. Pass the same `cut` to `replayFit` and `tapeGuide`. A taped rectangle goes through the same path as a `SquaredStock` with no uncertainty and `chalk = null`.

## Checks and advice

Every fit is checked again exactly on the raw cut lines before it is returned. `replayFit` repeats that check on a stored fit. `minClearance` is the residual of solver spec section 5: an edge distance less that edge's guard, a neighbour distance less the piece gap.

`longestSleeveThatFits`, `shortestLengthThatFits` and `conflictingPieces` say what would make a refused order fit. They take seconds, so callers run them on request.

Not covered: folds, borders, print repeats, optional pieces the flat converter cannot represent. Joins need exact four-cornered cut lines. The blouse has curved bodices, and the drafter bevels the corner between two allowances, so no blouse join can be searched yet.
