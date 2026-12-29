# System architecture

Status: draft v1, 17 Dec 2026. This is the contract the modules are built against. A change to a type or interface here needs a decision record. Detailed designs: [capture and measurement](02-capture-and-measurement.md), [cloth reading](03-cloth-reading-ai.md), [solver](04-solver-spec.md), [pattern drafting](05-pattern-drafting.md), [data model](06-data-model.md).

## Context

```mermaid
flowchart LR
  T[Tailor] -->|photo, measurements, taps| APP
  C[Customer] -->|approve / refuse| APP
  KIT[Marker kit on the table] -.seen by camera.-> APP
  subgraph PHONE[Android phone, offline]
    APP[One Last Cut]
    CAM[Camera]
    NPU[NPU / GPU / CPU]
    TTS[Speech]
    KS[Keystore]
    APP --- CAM
    APP --- NPU
    APP --- TTS
    APP --- KS
  end
  APP -->|share sheet: approval card, PDF| W[WhatsApp, files, print]
```

There is no backend. The app holds no network permission. The only way data leaves is a file the user shares.

## Principles

1. **Geometry decides, AI reads.** Models produce a cloth record. A deterministic engine produces the verdict from that record. The same record gives the same verdict on every phone.
2. **Refuse rather than guess.** Every stage can return a refusal with a cause and an action. No stage passes on data it could not vouch for.
3. **The core is plain Kotlin.** Geometry, drafting and the solver have no Android dependency and are tested on the laptop.
4. **Everything automatic has a manual path** that produces the same data type.
5. **Bursts, not streams.** The camera and the models run for moments and are released.

## Modules

```mermaid
flowchart TB
  app --> orders & speech & reading & rectify & capture & planning
  planning --> solver & drafting & geometry & model
  reading --> ml & geometry & model
  rectify --> geometry & model
  capture --> model
  solver --> geometry & model
  drafting --> geometry & model
  orders --> model
  speech --> model
  ml --> model
  geometry --> model
```

| Module | Responsibility | Android? | Owner |
|---|---|---|---|
| `core:model` | Shared value types and sealed results | No | V |
| `core:geometry` | Polygons, offsets, booleans, conservative rasterisation, transforms, units | No | V |
| `core:drafting` | Garment templates; pieces from measurements; marking steps | No | V |
| `core:solver` | Layout decision for one problem: fits, no fit or unresolved, with diagnostics | No | V |
| `core:planning` | Variants, fold schemes, join splits and relaxations; builds each problem from drafted pieces and assembles the option board | No | V |
| `vision:capture` | CameraX session, pre-shutter gates, auto-shutter | Yes | A |
| `vision:rectify` | Tag detection, homography, residual audit, metric raster | Yes (OpenCV) | A |
| `vision:reading` | Outline, border, cut-outs, flaws, repeat; AI, classic and manual implementations; edge snap and uncertainty | Yes (OpenCV) | V |
| `ml` | Model loading, backend chain, self-test; reports the facts of each run (the caller writes the inference log entry) | Yes (LiteRT) | A |
| `speech` | Templated sentences spoken from recorded clips, system text-to-speech as fallback (0022), optional speech input | Yes | A |
| `orders` | Order store, event chain, approval signing, card and PDF export | Yes (Room, Keystore) | A |
| `app` | Compose screens, Navigation 3 back stack derived from the order state (0023), composition root, probe and log screens | Yes | A |
| `kit`, `tools`, `testdata` | Marker PDFs; Python oracle and scene generator; golden cases | Dev only | A (kit), V |

Dependency rule: arrows point inward only. `core:*` never imports `vision`, `ml` or `app`.

All interfaces are declared in `core:model`. Where the smaller ones are implemented: `GuidanceBuilder` in `core:drafting`; `OptionPlanner` in `core:planning`; `StalePlanCheck` in `vision:rectify`; `CutVerifier` in `vision:reading`; `PreviewRenderer` in `app`.

## The pipeline

```mermaid
sequenceDiagram
  participant U as Tailor
  participant Cap as capture
  participant Rec as rectify
  participant Rd as reading
  participant Dr as drafting
  participant Pl as planning
  participant So as solver
  participant Or as orders
  U->>Cap: hold phone over cloth
  Cap-->>U: live gates (markers, angle, blur, glare)
  Cap->>Rec: still image
  Rec-->>U: refusal (cause, action) or
  Rec->>Rd: RectifiedPlan (mm raster, residual, guard band)
  Rd->>U: ClothRecord for confirmation
  U->>Rd: corrections, flaws, border edge
  U->>Dr: template, measurements, options
  Dr->>Pl: Pieces
  Rd->>Pl: ClothRecord
  Pl->>So: one Problem per variant, fold and join
  So-->>Pl: Verdict
  Pl-->>U: OptionBoard (verdict per variant)
  U->>Or: chosen option, customer approval
  Or-->>U: approval card
  Dr->>U: MarkingPlan (spoken)
  U->>Cap: new photo after a cut
  Note over Cap,So: same path, pieces already cut removed from the order
```

## Coordinate frames

| Frame | Unit | Defined by | Used by |
|---|---|---|---|
| Image | px | The still as captured, sensor orientation | `capture`, `rectify` only |
| Table | mm | The surveyed marker layout; origin at tag 0's centre, x along the long side | `rectify`, `reading`, stale-plan check |
| Cloth | mm | Origin at the cloth corner where the chosen reference edges meet (fold or selvedge, and border); x along the selvedge | `solver`, `drafting`, marking instructions, approval card |

Marking distances are in the cloth frame. They stay true if the cloth slides on the table; they stop being true if the cloth changes shape.

## Core types (`core:model`)

Signatures are indicative Kotlin. Lengths are `Mm`, a value class over `Double`.

```kotlin
data class Still(
    val imageRef: FileRef, val rotationDegrees: Int,
    val meta: CaptureMeta,            // camera id, size, distortion-correction mode, exposure, gate values at the shutter
    val partial: PartialDeclaration?, // which cloth edges are outside the frame, declared by the tailor
    val manualShutter: Boolean,
)

data class TableSurvey(
    val id: SurveyId, val tagPositions: Map<TagId, PointMm>, val residualMm: Double,
    val profiles: Map<ProfileKey, MeasuredProfile>,   // key: device model + camera id + posture
)
data class MeasuredProfile(val worstErrorMm: Double, val medianErrorMm: Double, val baseGuard: Mm, val measuredOn: LocalDate)
// A phone and table with no measured profile use a 10 mm base guard and every plan is labelled "accuracy not yet measured".

data class MeasurementAudit(
    val rmsPx: Double, val tagsUsed: Int,
    val perTag: List<TagAudit>,       // id, found, edge-length error %, centre error mm
    val maxIncidenceDeg: Double,
)

data class RectifiedPlan(
    val imageRef: FileRef,            // metric raster, 0.5 mm per px, table frame
    val mmPerPx: Double,
    val imageToTable: Homography, val surveyId: SurveyId,
    val tagHull: Polygon,             // inner hull of the tag sheets: box prompt and mat ring
    val accuracyMeasured: Boolean,    // false when no measured profile exists: 10 mm base guard and the label "accuracy not yet measured"
    val audit: MeasurementAudit,
    val baseGuard: Mm,                // from the measured profile: 2 × worst error, min 5 mm
    val partial: Boolean,
)

data class ClothRecord(               // geometry is in the table frame of its photo
    val outline: UncertainPolygon,    // vertices plus per-segment uncertainty in mm
    val holes: List<UncertainPolygon>,// existing cut-outs
    val borders: List<BorderBand>,    // edge id, band polygon, width, confirmed by tailor
    val flaws: List<Flaw>,            // polygon, note, source (TAILOR | MODEL | STICKER)
    val repeat: PrintRepeat,          // Regular(v1, v2?, phase, confidence, source) | Irregular | None; two lattice vectors cover half-drops, one covers stripes
    val grainAxis: Axis, val oneWay: Boolean,
    val tableToCloth: Rigid2D?,       // set when the tailor confirms the reference edges; the solver works in the cloth frame
    val captureMode: CaptureMode,     // AI | CLASSIC | MANUAL
    val corrections: Int, val partial: Boolean,
)

sealed interface StaleResult {
    data class Same(val residualMm: Double) : StaleResult
    data class Slid(val move: Rigid2D, val residualMm: Double) : StaleResult
    data class Changed(val residualMm: Double, val where: PointMm) : StaleResult
}
data class CutCheck(val pieceId: PieceId, val maxInward: Mm, val maxOutward: Mm, val where: EdgeRef, val withinGuard: Boolean)

data class Order(
    val templateId: String, val measurements: Map<String, Mm>,
    val options: OrderOptions,
    val allowances: EdgeAllowances,
    val done: Set<PieceId>,           // pieces already cut
)
data class OrderOptions(
    val sleeveLength: Mm, val acceptableSleeveLengths: List<Mm>,      // shorter lengths the customer would take, for relaxations
    val borderEdges: Set<BorderChoice>, val optionalPieces: Set<String>,
    val foldSchemes: Set<FoldScheme>,                                  // which the shop will use; default all
    val boxMode: Boolean, val curveMode: CurveMode,                    // ENVELOPE (default) | DRAWN
    val allowedJoins: Set<JoinId>, val nudges: List<Nudge>,            // tailor's point adjustments (US-305)
)
enum class FoldScheme { FLAT, LENGTHWISE, GATE, STRIP_THEN_FOLD }      // decision 0009
enum class AllowanceClass { SIDE, SHOULDER, ARMHOLE, NECK, HEM, JOIN, FOLD, NONE }
data class EdgeAllowances(val byClass: Map<AllowanceClass, Mm>)
data class EdgeRef(val pieceId: PieceId, val edgeId: String)
data class DraftPoint(val id: String, val at: PointMm, val edges: Set<String>, val textKey: String)   // piece seam frame
sealed interface DraftResult { data class Drafted(val pieces: List<Piece>, val warnings: List<DraftWarning>) : DraftResult
                               data class Invalid(val errors: List<FieldError>) : DraftResult }

data class Piece(
    val id: PieceId, val name: String,
    val seamLine: Polygon, val cutLine: Polygon,   // cutLine = seamLine offset by per-edge allowance
    val foldEdge: EdgeRef?, val mirrorOf: PieceId?,  // every copy has its own id (patti ×4 is four pieces). A piece with a fold edge is a half; planning
                                                    // unfolds it for FLAT. A mirrored pair is one placement through two layers under a fold, two placements when flat
    val grain: Axis, val turns: Set<Turn>,          // subset of {0, 90, 180, 270}. Pieces are drafted with the grain along their own y (length of the garment);
                                                    // planning rotates each into the cloth frame (grain along x). Turn 0 = piece y-down pointing along cloth +x
    val borderEdges: Set<EdgeRef>, val matchGroup: String?,
    val draftPoints: List<DraftPoint>,              // for marking instructions
)

sealed interface Verdict {                                                                 // five answers; see 04-solver-spec.md
    data class Fits(val layout: Layout, val scheme: FoldScheme, val minClearance: Um, val remnant: RectUm?, val basis: SearchBasis) : Verdict
    data class FitsWithJoin(val layout: Layout, val scheme: FoldScheme, val join: JoinProposal, val minClearance: Um, val basis: SearchBasis) : Verdict
    data class Tight(val basis: SearchBasis, val diagnostics: List<Shortfall>) : Verdict       // TOO TIGHT: no safe layout on this grid; not proven impossible
    data class NoFit(val basis: SearchBasis, val diagnostics: List<Shortfall>) : Verdict       // proven: no layout at any position
    data class Unresolved(val basis: SearchBasis, val reason: String) : Verdict                // shown as NOT DECIDED
}
data class SearchBasis(val grid: Um, val turns: Set<Turn>, val guard: Um, val pieceGap: Um,
                       val proof: Proof,                                                    // SAFE_LAYOUT | NONE_ON_GRID | NONE_ANYWHERE | INCOMPLETE
                       val joinsTried: Int, val nodes: Long, val millis: Long)
data class Layout(val placements: List<Placement>, val foldLines: List<LineUm>, val stripDepth: Um?)
data class Placement(val pieceId: PieceId, val turn: Turn, val mirrored: Boolean, val at: PointUm, val layers: Int)
data class OptionBoard(val asOrdered: Verdict, val variants: List<VariantResult>, val relaxations: List<Relaxation>)
data class MarkingPlan(val fold: FoldInstruction?, val steps: List<MarkingStep>)   // each step: reference edges, distances, spoken text key and arguments
data class EventDraft(val type: EventType, val time: Instant, val payload: Payload,
                      val docs: Map<String, BlobSource> = emptyMap())                        // what a caller supplies. docs: files by role (still, raster, cloth, layout...);
                                                                                             // the store writes them, hashes them and puts the hashes in the payload's refs
data class Appended(val event: OrderEvent, val refs: Map<String, Sha256>)                    // role to hash, for the caller. Callers never compute a hash (06-data-model, section 4)
data class CardDoc(val canonical: Bytes, val hash: Sha256)
sealed interface StoredDoc { data class Present(val file: FileRef) : StoredDoc; data class Pruned(val at: Instant) : StoredDoc }   // unknown hash: programmer error, throws
data class OrderSummary(val id: OrderId, val orderNo: Int, val state: OrderState, val label: String?, val headSeq: Int, val updated: Instant)
data class OrderEvent(val orderId: OrderId, val seq: Int, val type: EventType, val time: Instant,
                      val payloadHash: Sha256, val prevHash: Sha256 /* eventHash of seq-1; zeros at seq 0 */, val eventHash: Sha256,
                      val kid: KeyId?, val signature: Bytes?, val refs: Map<String, Sha256>)   // every field after `time` is filled by the store. refs: role to hash of each document
sealed interface ChainStatus { data class Ok(val head: Sha256, val signed: Int, val warnings: List<ChainWarning>) : ChainStatus
                               data class Broken(val seq: Int, val code: ChainFault, val message: String) : ChainStatus }
```

## Interfaces between modules

```kotlin
interface CaptureController { fun start(config: CaptureConfig); val gates: Flow<GateState>; suspend fun capture(): CaptureResult; fun stop() }
                                                                                                             // config: FULL | PARTIAL | CLOSE_RANGE (Final). Result: Still | Refused(cause, action)
interface Rectifier        { fun rectify(still: Still, survey: TableSurvey): RectifyResult }                 // RectifiedPlan | Refused; picks the measured profile for this device
interface ClothReader      { suspend fun open(plan: RectifiedPlan, hints: ReadHints): ReadSession }          // three implementations: AI, CLASSIC, MANUAL
interface ReadSession      { val result: StateFlow<ReadResult>; suspend fun apply(edit: ReadEdit): ReadResult; fun close() }
                                                                                                             // keeps the image embedding for taps, border confirmation and flaw outlines. ReadResult: ClothRecord | Refused
data class ReadHints(val mode: CaptureMode, val previous: ClothRecord?, val matPresent: Boolean, val plannedLayout: Layout?)
interface CutVerifier      { fun check(planned: Layout, before: ClothRecord, after: ClothRecord): List<CutCheck> }
interface Drafter          { fun draft(order: Order): DraftResult }                                          // Drafted(pieces, warnings) | Invalid(errors)
interface LayoutSolver     { suspend fun decide(problem: Problem, budget: Budget): Verdict }                 // cancellable
interface OptionPlanner    { fun board(cloth: ClothRecord, order: Order, guard: Mm): Flow<OptionBoard> }     // in core:planning; emits as variants resolve
interface PreviewRenderer  { fun render(plan: RectifiedPlan, layout: Layout): PreviewSet }
interface GuidanceBuilder  { fun marking(cloth: ClothRecord, layout: Layout, pieces: List<Piece>): MarkingPlan }
interface StalePlanCheck   { fun compare(planned: ClothRecord, now: ClothRecord, guard: Mm): StaleResult }    // Same | Slid | Changed
interface ModelRuntime     { suspend fun selfTest(): BackendReport; suspend fun warm(model: ModelId); suspend fun run(model: ModelId, inputs: Map<String, Tensor>): InferenceResult; fun release(model: ModelId) }
                                                                                                             // InferenceResult: named output tensors + facts: InferenceFacts. The caller of run() writes the log entry
data class InferenceFacts(val modelSha256: Sha256, val runtimeVersion: String, val delegateVersion: String?, val requested: List<Backend>, val actual: Backend,
                          val delegateStatus: String, val fallback: FallbackReason?, val nodesDelegated: Int, val nodesTotal: Int, val cacheHit: Boolean,
                          val initMs: Double, val runMs: Double, val device: DeviceFacts)   // the caller measures pre- and post-processing itself. DeviceFacts: pssMbPeak, thermalStatus, thermalHeadroom, batteryPct, socModel, deviceModel, pageSize
interface Speaker          { fun say(step: SpokenText, locale: Locale) }
interface OrderStore       { suspend fun open(consent: EventDraft): OrderId; fun orders(): Flow<List<OrderSummary>>; fun order(orderId: OrderId): Flow<OrderSummary>; suspend fun delete(orderId: OrderId)
                             suspend fun payload(orderId: OrderId, seq: Int): Payload; suspend fun read(orderId: OrderId, hash: Sha256): StoredDoc    // read back, for resume
                             suspend fun setLabel(orderId: OrderId, label: String?); suspend fun cardDoc(orderId: OrderId, forSeq: Int): CardDoc   // label: outside the chain. CardDoc: canonical bytes + hash, built by the store
                             suspend fun append(orderId: OrderId, draft: EventDraft): Appended; fun timeline(orderId: OrderId): Flow<List<OrderEvent>>; suspend fun verify(orderId: OrderId, deep: Boolean = false): ChainStatus; suspend fun recover() }
                                                                                                             // the store owns the head, the hashes and the signing key, and rejects an illegal transition
interface RunLog           { fun record(entry: LogEntry); fun forOrder(orderId: OrderId): Flow<List<LogEntry>> }
```

**Quantised geometry.** Everything that is stored, hashed, shown or verified is in whole micrometres. `Drafter` and `ClothReader` round their output to 1 µm once; the solver places pieces on whole grid steps and at turns from a fixed set, and exact verification runs on those same integer values. A layout on screen is therefore the layout that was verified, bit for bit. `SearchBasis.nodes` and `millis` go to the run log and are left out of hashed documents, because they differ between phones.

`Problem` is what the solver sees and nothing else: usable cloth as polygons with per-segment guard, forbidden regions, pieces, rules, grid. It contains no pixels.

## Order state machine

```mermaid
stateDiagram-v2
  [*] --> Intake
  Intake --> Read: photo accepted, or size entered by hand
  Read --> Ordered: cloth confirmed and order entered (two events, either order)
  Ordered --> Decided: board computed
  Decided --> Cutting: customer approves an option, instructions unlocked
  Decided --> Ordered: order changed
  Ordered --> Read: size entered by hand again
  Decided --> Read: size entered by hand again
  Cutting --> Read: size entered by hand again, before any cut
  Cutting --> Cutting: marking progress, cut recorded or checked, plan unchanged
  Cutting --> Read: check after a cut finds the plan stale (studio)
  Cutting --> Decided: re-plan changes option or adds a join
  Cutting --> Done: all pieces cut
  Cutting --> Stopped: tailor stops the order
  Read --> Stopped: abandoned
  Ordered --> Stopped: abandoned
  Decided --> Stopped: no fit accepted, all options refused, or abandoned
  Done --> [*]
  Stopped --> [*]
```

Every transition appends an event. The moves for a size entered by hand are from decision 0026, and the check after a cut from decision 0032 (proposed). Instructions are available only in `Cutting`. When a re-plan finds no fit, the order returns to `Decided` with a new board of relaxations and joins; it becomes `Stopped` only when the tailor chooses to stop. `Stopped` carries a reason: `NO_FIT`, `ALL_REFUSED`, `ABANDONED` or `TAILOR_STOPPED`. A refusal and a stale-plan refusal are events that change no state. The event list, canonical form, chain and signing rules are in [06-data-model.md](06-data-model.md).

## Refusals

| Stage | Causes | What the user is told to do |
|---|---|---|
| Survey | Residual too large; check bar off-scale | Re-measure the named distance; reprint at 100% |
| Capture | Tag hidden; angle too steep; shake; blur; glare; cloth outside the frame | One action per cause |
| Rectify | Tag size or position inconsistent | Flatten or re-tape the named tag |
| Reading | Low contrast; outline ambiguous | Add a tap, use the mat, or switch mode |
| Drafting | Implausible or inconsistent measurement | Check the named field |
| Solver | Budget exceeded | Unresolved: retry longer or at a coarser, labelled grid |
| Stale plan | Shape changed since the photo | Take a new photo |
| Model | Checksum mismatch; backend self-test failed | Falls back and logs; AI mode disabled if no backend passes |

## Concurrency

| Dispatcher | Threads | Work |
|---|---|---|
| Main | 1 | Compose, navigation |
| Camera | 1 | CameraX analysis callbacks, gates |
| Inference | 1 | All model calls, serialised; holds the interpreter |
| Solver | cores − 2, minimum 1 | Option-board variants in parallel; each cancellable |
| IO | pool | Files, database, rasters |

Structured concurrency throughout: leaving a screen cancels its work. Nothing runs in the background.

## Storage

App-private only. `files/orders/<id>/` holds the still, the metric raster, previews and cards; Room holds orders, events, the run log, table surveys and shop settings. Canonical JSON (sorted keys, fixed number format) is what gets hashed. Details in the data model.

## Build variants

| Variant | For | Differences |
|---|---|---|
| `release` | Submission, the Final, pilot | Minified; no logcat output; probe, log viewer and capture-mode switch reachable from settings |
| `debug` | Development | Synthetic-scene loader; solver trace overlay |

One APK serves the demo and real use; nothing is faked for the demo.

## How this is tested

| Layer | Method |
|---|---|
| `core:*` | JVM unit and property tests; the paper answer key; comparison with the Python reference oracle |
| `vision:*` | Synthetic scenes rendered with known ground truth (tag layout, cloth polygon, homography, blur, glare) run through the real code on the JVM where OpenCV allows, otherwise instrumented |
| `ml` | Reference-tensor self-test per backend; identical cloth record across backends within tolerance |
| End to end | Recorded stills replayed through the whole pipeline; verdicts compared with hand-checked answers |
| Physical | Steel-rule error test, 20 real-cloth cases, device session; done by people |

Full plan in [the test plan](../plans/03-test-plan.md).
