package com.onelastcut.core.model

import com.onelastcut.core.model.fakes.Canned
import com.onelastcut.core.model.fakes.fixtureJson
import kotlin.reflect.KClass
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Instant
import kotlinx.serialization.KSerializer
import kotlinx.serialization.serializer

class SerialisationTest {
    private val hash = Sha256("ab".repeat(32))
    private val refs = mapOf(BlobRole.CLOTH to hash)
    private val piece = PieceId("back")
    private val square =
        Polygon(listOf(PointMm(Mm(0.0), Mm(0.0)), PointMm(Mm(1.5), Mm(0.0)), PointMm(Mm(1.5), Mm(1.5))))
    private val squareUm =
        PolygonUm(listOf(PointUm(Um(0), Um(0)), PointUm(Um(1500), Um(0)), PointUm(Um(1500), Um(1500))))
    private val text = SpokenText("key", mapOf("n" to SpokenArg.Count(1)))
    private val refused = Refused(text, text)
    private val now = Instant.fromEpochMilliseconds(1_797_502_530_000)
    private val order = OrderId("o1")
    private val capture = CaptureId("c1")
    private val statedBasis = StatedBasis(
        Um(5000), setOf(Turn.DEG_0), Um(6000), Um(3000), Proof.SAFE_LAYOUT, 0, FoldScheme.FLAT, Um(400),
        CaptureMode.AI, partial = false, accuracyMeasured = true,
    )

    private val facts = InferenceFacts(
        hash, "2.5.0", "2.40", listOf(Backend.NPU_QNN, Backend.GPU), Backend.GPU, "ok", FallbackReason.SOC_UNSUPPORTED,
        90, 100, cacheHit = true, initMs = 1.0, runMs = 3.0,
        DeviceFacts(300.0, 0, 0.5, 80, "soc", "phone", 16_384),
    )

    @Test
    fun `canned documents round-trip`() {
        roundTrip(Canned.survey)
        roundTrip(Canned.still)
        roundTrip(Canned.plan)
        roundTrip(Canned.cloth)
        roundTrip(Canned.clothAfterCut)
        roundTrip(Canned.order)
        roundTrip(Canned.pieces)
        roundTrip(Canned.board)
        roundTrip(Canned.marking)
        roundTrip(Canned.backendReport)
    }

    @Test
    fun `every stage result round-trips`() {
        everyCase(CaptureResult::class, listOf(Canned.still, refused))
        everyCase(RectifyResult::class, listOf(Canned.plan, refused))
        everyCase(ReadResult::class, listOf(Canned.cloth, refused))
        everyCase(
            DraftResult::class,
            listOf(
                DraftResult.Drafted(Canned.pieces, listOf(DraftWarning("SG", text))),
                DraftResult.Invalid(listOf(FieldError("W", text))),
            ),
        )
        everyCase(
            StaleResult::class,
            listOf(
                StaleResult.Same(0.4),
                StaleResult.Slid(Rigid2D(12.5, VecMm(Mm(3.0), Mm(-4.0)), reflected = true), 0.5),
                StaleResult.Changed(9.0, PointMm(Mm(1.0), Mm(2.0))),
            ),
        )
        everyCase(
            ChainStatus::class,
            listOf(
                ChainStatus.Ok(hash, 1, ChainWarning.entries),
                ChainStatus.Broken(3, ChainFault.CHAIN_LINK, "broken at 3"),
            ),
        )
    }

    @Test
    fun `every verdict and its parts round-trip`() {
        everyCase(Verdict::class, listOf(Canned.board.asOrdered) + Canned.board.variants.map { it.verdict })
        val changes = listOf(
            Change.ShortenSleeve(Um(1)),
            Change.NarrowSideAllowance(Um(1)),
            Change.AllowCrossGrain(piece),
            Change.ReleaseBorder(BorderChoice("sleeve_hem")),
            Change.AllowJoin(JoinId("cb_seam")),
        )
        everyCase(Change::class, changes)
        val rect = RectUm(Um(0), Um(0), Um(1), Um(1))
        everyCase(
            Shortfall::class,
            listOf(
                Shortfall.Area(100, Um(1)),
                Shortfall.PieceTooLarge(piece, rect, rect),
                Shortfall.CannotFitTogether(setOf(piece)),
                Shortfall.NeedsChange(changes.first()),
            ),
        )
    }

    @Test
    fun `problem and links round-trip`() {
        val links = listOf(
            Link.SameTurn(piece, PieceId("front")),
            Link.PrintPhase(piece, PieceId("front"), VecUm(Um(1), Um(2)), Um(3000)),
            Link.RigidGroup(setOf(piece)),
        )
        everyCase(Link::class, links)
        val edge = LineUm(PointUm(Um(0), Um(0)), PointUm(Um(1500), Um(0)))
        val band = ClothEdgeId("e0")
        roundTrip(
            Problem(
                cloth = squareUm,
                holes = listOf(squareUm),
                edgeGuard = List(6) { Um(6000) },
                flaws = listOf(squareUm),
                bands = listOf(Band(band, squareUm)),
                repeat = PrintRepeat.None,
                pieces = listOf(
                    SolvePiece(
                        piece, squareUm, setOf(Turn.DEG_0), listOf(BorderEdge(edge, band, Um(0))),
                        FoldMark(edge, listOf(edge)), null,
                    ),
                ),
                pieceGap = Um(3000),
                grid = Um(5000),
                links = links,
            ),
        )
        roundTrip(Budget(3000, 200_000))
    }

    @Test
    fun `reading inputs round-trip`() {
        val edge = ClothEdgeId("e0")
        val flaw = Canned.cloth.flaws.first()
        val at = PointMm(Mm(1.0), Mm(2.0))
        val repeats = listOf(Canned.cloth.repeat, PrintRepeat.Irregular, PrintRepeat.None)
        everyCase(PrintRepeat::class, repeats)
        everyCase(
            ReadEdit::class,
            listOf(
                ReadEdit.Tap(at, onCloth = true),
                ReadEdit.ReplaceOutline(square),
                ReadEdit.AddHole(square),
                ReadEdit.RemoveHole(0),
                ReadEdit.ConfirmBorder(edge, Mm(80.0)),
                ReadEdit.RejectBorder(edge),
                ReadEdit.AddFlaw(flaw),
                ReadEdit.TapFlaw(at, null),
                ReadEdit.RemoveFlaw(flaw.id),
                ReadEdit.SetRepeat(repeats.first()),
                ReadEdit.SetOneWay(true),
                ReadEdit.ConfirmReferenceEdges(edge, ClothEdgeId("e1")),
            ),
        )
        everyCase(
            CaptureConfig::class,
            listOf(
                CaptureConfig.Full,
                CaptureConfig.Partial(PartialDeclaration(setOf(TableSide.LEFT))),
                CaptureConfig.CloseRange,
            ),
        )
    }

    @Test
    fun `spoken arguments and references round-trip`() {
        everyCase(
            SpokenArg::class,
            listOf(
                SpokenArg.Distance(TapeDistance(99, TapeUnit.EIGHTH_INCH)),
                SpokenArg.Count(2),
                SpokenArg.Decimal(94.1),
                SpokenArg.Term("piece.back"),
            ),
        )
        everyCase(
            Reference::class,
            listOf(
                Reference.Fold, Reference.Selvedge, Reference.Border, Reference.ReferenceLine,
                Reference.PieceCorner, Reference.Point("SP"),
            ),
        )
    }

    @Test
    fun `every event payload round-trips`() {
        val payloads = listOf(
            Payload.ConsentTicked(1, "en-IN", 12, refs),
            Payload.IntakeCaptured(
                CapturePhase.RECHECK, capture, CaptureMode.AI, SurveyId("s1"), Um(500), Um(5000),
                accuracyMeasured = true, partial = false, rmsPxMilli = 400, sizeErrPpm = listOf(1000),
                posErr = listOf(Um(400)), surveyHash = hash, refs = refs,
            ),
            Payload.FlawAdded(FlawId("f1"), FlawPhase.INTAKE, FlawSource.TAILOR, squareUm, "stain"),
            Payload.ClothConfirmed(CaptureMode.AI, 1, false, RepeatKind.REGULAR, refs),
            Payload.OrderEntered(
                1, EntryReason.INITIAL, "blouse.plain_darted", mapOf("B" to Um(914_400)),
                EnteredOptions(
                    Um(254_000), listOf(Um(152_400)), setOf(BorderChoice("sleeve_hem")), emptySet(),
                    setOf(FoldScheme.FLAT), false, CurveMode.ENVELOPE, setOf(JoinId("cb_seam")),
                    listOf(EnteredNudge(piece, "SP", VecUm(Um(3175), Um(0)))),
                ),
                mapOf(AllowanceClass.SIDE to Um(38_100)), emptySet(),
            ),
            Payload.BoardComputed(VerdictKind.NO_FIT, Proof.NONE_ANYWHERE, 4, "0.1.0", hash, refs),
            Payload.OptionChosen(
                VariantId("v1"), VerdictKind.FITS_WITH_JOIN, ChosenJoin(JoinId("cb_seam"), "join.worn.centre_back"),
                Um(7000), statedBasis, Change.ShortenSleeve(Um(152_400)), refs,
            ),
            Payload.ApprovalShown(hash, "hi-IN", refs),
            Payload.Approved(5, hash, hash, ApproverMethod.TAP, true, null, KeyLevel.NONE),
            Payload.RefusedByCustomer(5, RefusalReason.OTHER, "later", KeyLevel.STRONGBOX),
            Payload.ApprovedRemotely("on a call", RemoteChannel.CALL, hash, hash, KeyLevel.SOFTWARE, refs),
            Payload.CardIssued(6, "Demo shop", "Order 42", refs),
            Payload.CutRecorded(setOf(piece), true, VecUm(Um(9), Um(-9)), 1200, mapOf(piece to Um(1500)), refs),
            Payload.Replanned(ReplanReason.CLOTH_CHANGED, hash, 6, refs),
            Payload.StalePlanRefused(Um(9000), Um(2500), hash, refs),
            Payload.OrderCompleted(setOf(piece), 125_000, KeyLevel.TRUSTED_ENVIRONMENT),
            Payload.OrderStopped(StopReason.NO_FIT, statedBasis, Um(41_275), KeyLevel.SOFTWARE),
            Payload.ManualIntake(ClothSizeSource.TAPE, Um(1_800_000), Um(1_300_000), refs),
            Payload.MarkingProgressed(3, finished = false),
            Payload.CutChecked(setOf(piece), ClothSizeSource.PHOTO_ESTIMATE, mapOf(piece to Um(1200)), refs),
            Payload.CutDisputed(setOf(piece), refs),
            Payload.RemnantIntake(emptySet(), ClothSizeSource.TAPE, emptyMap(), refs),
            Payload.OrderImported(1, 2, null, layoutsKept = true, refs),
        )
        everyCase(Payload::class, payloads)
        assertEquals(EventType.entries.size, payloads.size)
        val sources = listOf(BlobSource.InMemory(Bytes(byteArrayOf(1, 2))), BlobSource.OnDisk(FileRef("still.jpg")))
        everyCase(BlobSource::class, sources)
        everyCase(StoredDoc::class, listOf(StoredDoc.Present(FileRef("still.jpg")), StoredDoc.Pruned(now)))
        roundTrip(EventDraft(EventType.CONSENT_TICKED, now, payloads.first(), mapOf(BlobRole.STILL to sources.last())))
        val event =
            OrderEvent(order, 0, EventType.APPROVED, now, hash, hash, hash, KeyId("ab"), Bytes(byteArrayOf(1, 2)), refs)
        roundTrip(Appended(event, refs))
        roundTrip(CardDoc(Bytes(byteArrayOf(1, 2)), hash))
        roundTrip(OrderSummary(order, 42, OrderState.CUTTING, null, 0, now))
    }

    @Test
    fun `every run log entry round-trips`() {
        everyCase(
            LogEntry::class,
            listOf(
                LogEntry.CaptureGate(now, order, capture, Canned.still.meta.gatesAtShutter, refused, 1, 500),
                LogEntry.Rectify(now, order, capture, Canned.plan.audit, Mm(5.0), false, null),
                LogEntry.Reading(now, order, capture, CaptureMode.AI, 1, 0, 0, 1.0, RepeatKind.NONE, null, 2.5),
                LogEntry.Inference(
                    now, order, capture, CaptureMode.AI, InferenceStage.DECODE, ModelId.MOBILESAM_DEC, 2.0, 0.5,
                    1, facts, DecodeFigures(0.9, 0.95, 1.0, 88.0, 2.0),
                ),
                LogEntry.Solve(
                    now, order, capture, VariantId("v1"), "0.1.0", Canned.board.asOrdered.basis, FoldScheme.FLAT, 4,
                    VerdictKind.NO_FIT, null, null, false,
                ),
                LogEntry.StaleCheck(now, order, capture, StaleResult.Same(0.4), Mm(2.5)),
                LogEntry.BackendSelfTest(now, null, null, Canned.backendReport),
                LogEntry.ClothSize(
                    now, order, null, ClothSizeSource.TAPE, ClothSizeOutcome.SWITCHED_TO_TAPE, "camera not used",
                ),
                LogEntry.ApprovalKey(now, order, null, null, KeyLevel.NONE, "no such device"),
                LogEntry.Heat(now, null, null, HeatStep.NORMAL, HeatStep.HOT, 3, null),
                LogEntry.StageTimes(now, order, null, listOf(StageTime("OLC/solve", 2, 1.5, 9.0, 9.0))),
                LogEntry.Session(now, null, null, SessionEvent.START, "debug", 0),
            ),
        )
    }

    @Test
    fun `an inference entry has only the groups its stage allows`() {
        val figures = DecodeFigures(0.9, 0.95, null, null, null)
        fun entry(stage: InferenceStage, order: OrderId?, mode: CaptureMode?, figures: DecodeFigures?) =
            LogEntry.Inference(now, order, null, mode, stage, ModelId.MOBILESAM_ENC, 2.0, 0.5, 0, facts, figures)
        roundTrip<LogEntry>(entry(InferenceStage.SELFTEST, null, null, null))
        roundTrip<LogEntry>(entry(InferenceStage.ENCODE, order, CaptureMode.AI, null))
        assertFailsWith<IllegalArgumentException> { entry(InferenceStage.SELFTEST, order, null, null) }
        assertFailsWith<IllegalArgumentException> { entry(InferenceStage.SELFTEST, null, CaptureMode.AI, null) }
        assertFailsWith<IllegalArgumentException> { entry(InferenceStage.ENCODE, order, CaptureMode.MANUAL, null) }
        assertFailsWith<IllegalArgumentException> { entry(InferenceStage.TILE_ENCODE, order, CaptureMode.AI, figures) }
    }

    private inline fun <reified T : Any> roundTrip(value: T) = roundTrip(serializer<T>(), value)

    private fun <T> roundTrip(serializer: KSerializer<T>, value: T) =
        assertEquals(value, fixtureJson.decodeFromString(serializer, fixtureJson.encodeToString(serializer, value)))

    /** Also fails when a new case is added to the sealed type without a sample here. */
    private inline fun <reified T : Any> everyCase(type: KClass<T>, samples: List<T>) {
        assertEquals(type.java.permittedSubclasses.toSet(), samples.map { it.javaClass }.toSet<Class<*>>())
        samples.forEach { roundTrip<T>(it) }
    }
}
