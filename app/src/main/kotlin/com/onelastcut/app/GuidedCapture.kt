package com.onelastcut.app

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.compose.CameraXViewfinder
import androidx.camera.core.Preview
import androidx.camera.core.SurfaceRequest
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcColors
import com.onelastcut.app.design.OlcPill
import com.onelastcut.app.design.OlcShapes
import com.onelastcut.app.design.OlcSpace
import com.onelastcut.app.design.OlcTone
import com.onelastcut.core.model.CaptureConfig
import com.onelastcut.core.model.GateState
import com.onelastcut.core.model.PointMm
import com.onelastcut.core.model.Refused
import com.onelastcut.core.model.SpokenArg
import com.onelastcut.core.model.SpokenText
import com.onelastcut.core.model.TagId
import com.onelastcut.vision.capture.CameraFailure
import com.onelastcut.vision.capture.CameraJpeg
import com.onelastcut.vision.capture.CameraOutcome
import com.onelastcut.vision.capture.CameraXLiveSession
import com.onelastcut.vision.capture.CaptureCue
import com.onelastcut.vision.capture.CaptureMotion
import com.onelastcut.vision.capture.FramePoint
import com.onelastcut.vision.capture.FrameView
import com.onelastcut.vision.capture.FramingHint
import com.onelastcut.vision.capture.GuidedGateSource
import com.onelastcut.vision.capture.GuidedProblem
import com.onelastcut.vision.capture.ManualShutter
import com.onelastcut.vision.capture.PhoneTilt
import com.onelastcut.vision.capture.ReadyCue
import com.onelastcut.vision.capture.SurveyResult
import com.onelastcut.vision.capture.TagLocator
import com.onelastcut.vision.capture.TagSight
import com.onelastcut.vision.capture.captureTextResource
import com.onelastcut.vision.capture.firstOpen
import com.onelastcut.vision.capture.firstRefusal
import com.onelastcut.vision.capture.framingHint
import com.onelastcut.vision.capture.manualShutter
import com.onelastcut.vision.capture.refusal
import com.onelastcut.vision.rectify.PreviewTagLocator
import com.onelastcut.vision.rectify.PreviewTags
import com.onelastcut.vision.rectify.SensorIntrinsics
import com.onelastcut.vision.rectify.rectifyTextResource
import java.util.concurrent.Executors
import kotlin.math.roundToInt
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val REFUSAL_SHOWN_NANOS = 3_000_000_000L
private const val FRESH_NANOS = 1_000_000_000L
private const val VIEWFINDER_SHARE = 0.42f
private const val LEVEL_FULL_SCALE_DEG = 45f
private const val LEVEL_OK_DEG = 30.0

/** Marker detection for the live stream, from the module that owns it. */
internal fun previewLocator(centres: Map<TagId, PointMm>): TagLocator {
    val tags = PreviewTagLocator(centres)
    return TagLocator { width, height, luma, lens ->
        val intrinsics = lens?.let { SensorIntrinsics(it.fx, it.fy, it.cx, it.cy, it.source) }
        when (val seen = tags.locate(width, height, luma, intrinsics)) {
            PreviewTags.DetectorUnavailable -> TagSight.Unavailable
            is PreviewTags.Seen -> TagSight.Seen(
                seen.corners.mapValues { (_, quad) -> quad.map { (x, y) -> FramePoint(x, y) } },
                seen.imageToTable, seen.maxIncidenceDeg, seen.moved,
            )
        }
    }
}

/** A refusal's text from the module that raised it. Null for a key neither camera module knows. */
@Composable
internal fun spoken(text: SpokenText): String? {
    val id = captureTextResource(text.textKey) ?: rectifyTextResource(text.textKey) ?: return null
    val args = text.args.values.mapNotNull {
        when (it) {
            is SpokenArg.Count -> it.value
            is SpokenArg.Decimal -> it.value
            else -> null
        }
    }
    return stringResource(id, *args.toTypedArray<Any>())
}

@Composable
internal fun spoken(refusal: Refused): String =
    listOfNotNull(spoken(refusal.cause), spoken(refusal.action)).joinToString(". ")

/** The camera for a surveyed table: it coaches, takes the photo by itself, and says why it will not. */
@Composable
internal fun ColumnScope.GuidedCapture(
    table: ScanTable,
    frameIntervalNanos: () -> Long = { HeatGuard.FULL_RATE_NANOS },
    onPhoto: (CameraJpeg, ShotRecord) -> Unit,
) {
    var plain by rememberSaveable { mutableStateOf<EstimateReason?>(null) }
    val reason = plain
    val centres = remember(table) { (table.solve() as? SurveyResult.Solved)?.centres }
    if (reason != null) {
        Text(stringResource(R.string.guided_plain_note))
        OrderCamera(true) { onPhoto(it, ShotRecord(manual = true, notAudited = reason)) }
    } else if (centres != null) {
        GuidedCamera(centres, frameIntervalNanos, onPhoto) { plain = it }
    }
}

@Composable
private fun ColumnScope.GuidedCamera(
    centres: Map<TagId, PointMm>,
    frameIntervalNanos: () -> Long,
    onPhoto: (CameraJpeg, ShotRecord) -> Unit,
    onPlain: (EstimateReason) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val haptics = LocalHapticFeedback.current
    val deliver by rememberUpdatedState(onPhoto)
    val interval by rememberUpdatedState(frameIntervalNanos)
    val permitted = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var asked by remember { mutableStateOf(permitted) }
    if (!asked) {
        CameraPermission { asked = true }
        return
    }
    val motion = remember { CaptureMotion(context) }
    var surface by remember { mutableStateOf<SurfaceRequest?>(null) }
    var session by remember { mutableStateOf<CameraXLiveSession?>(null) }
    var gates by remember { mutableStateOf<GateState?>(null) }
    var view by remember { mutableStateOf<FrameView?>(null) }
    var tilt by remember { mutableStateOf<PhoneTilt?>(null) }
    var slow by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<GuidedProblem?>(null) }
    var stopped by remember { mutableStateOf<Refused?>(null) }
    var refused by remember { mutableStateOf<Refused?>(null) }
    var seenAt by remember { mutableLongStateOf(0L) }
    var refusedAt by remember { mutableLongStateOf(0L) }
    var taking by remember { mutableStateOf(false) }
    DisposableEffect(owner, centres) {
        val executor = Executors.newSingleThreadExecutor()
        val scope = MainScope()
        var active = true
        val cue = ReadyCue()
        val source = GuidedGateSource(
            centres, previewLocator(centres), motion::turnDegPerS, { motion.tilt.value?.fromLevelDeg },
        )
        val camera = CameraXLiveSession(
            context, owner,
            Preview.SurfaceProvider { if (active) surface = it else it.willNotProvideSurface() },
            executor,
            evaluate = { frame -> Stages.time(Stage.ANALYSE) { source.evaluate(frame, CaptureConfig.Full) } },
            maxUnobservedNanos = source.maxUnobservedNanos,
            onState = { state ->
                seenAt = System.nanoTime()
                gates = state
                view = source.view
                problem = source.problem
                slow = source.tooSlow
                if (seenAt - refusedAt > REFUSAL_SHOWN_NANOS) refused = null
                if (cue.update(state?.ready == true, seenAt) == CaptureCue.READY) {
                    haptics.performHapticFeedback(HapticFeedbackType.ContextClick)
                }
            },
            onCapture = { manual, outcome ->
                motion.stop()
                taking = false
                val atShutter = gates
                if (active) {
                    when (outcome) {
                        is CameraOutcome.Available -> if (atShutter == null) {
                            stopped = CameraFailure.STILL.refusal()
                        } else {
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                            deliver(outcome.value, shotRecord(outcome.value, atShutter, manual))
                        }
                        is CameraOutcome.Failed -> stopped = outcome.reason.refusal()
                    }
                }
            },
            // The camera is off now, so nothing needs the sensors until it starts again.
            onTimeout = {
                motion.stop()
                stopped = it
            },
            onFailed = {
                motion.stop()
                stopped = it.refusal()
            },
            onOptics = { source.optics = it },
            frameIntervalNanos = { interval() },
        )
        session = camera
        scope.launch { motion.tilt.collect { tilt = it } }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    motion.start()
                    stopped = null
                    camera.start()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    motion.stop()
                    gates = null
                    view = null
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            active = false
            owner.lifecycle.removeObserver(observer)
            motion.stop()
            scope.cancel()
            session = null
            camera.close()
            surface = null
            executor.shutdown()
        }
    }

    problem?.let { found ->
        ProblemCard(found, onPlain)
        // Without the detector there is nothing to coach with. Without lens data the live picture still helps framing.
        if (found == GuidedProblem.NO_DETECTOR) return
    }
    // What to fix goes above the picture, so that it and the shutter fit on the screen with it.
    CoachLine(gates, motion.hasGyroscope, refused, stopped)
    Viewfinder(surface, view, tilt) { x, y -> session?.focus(x, y) }
    MarkerRow(view)
    if (stopped != null) {
        SecondaryAction({
            stopped = null
            motion.start()
            session?.start()
        }) { Text(stringResource(R.string.live_restart)) }
    } else {
        PrimaryAction({
            // A frame from before a stall says nothing about what the camera sees now.
            val fresh = gates.takeIf { System.nanoTime() - seenAt <= FRESH_NANOS }
            val answer = manualShutter(fresh, motion.hasGyroscope)
            val blocked = when {
                answer is ManualShutter.Blocked -> answer.refusal
                session?.takePicture() == true -> null
                else -> CameraFailure.NOT_READY.refusal()
            }
            if (blocked == null) {
                taking = true
            } else {
                refused = blocked
                refusedAt = System.nanoTime()
                haptics.performHapticFeedback(HapticFeedbackType.Reject)
            }
        }, enabled = !taking) {
            Text(stringResource(if (taking) R.string.live_taking else R.string.live_take))
        }
        CoachDetails(gates, view, tilt, motion, refused, slow)
    }
}

@Composable
private fun CameraPermission(onGrant: () -> Unit) {
    val context = LocalContext.current
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) onGrant() }
    // The tailor may have allowed the camera in the system settings and come back.
    val granted by rememberUpdatedState(onGrant)
    LifecycleResumeEffect(Unit) {
        if (context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) granted()
        onPauseOrDispose {}
    }
    PrimaryAction({ request.launch(Manifest.permission.CAMERA) }) { Text(stringResource(R.string.live_permission)) }
    Text(stringResource(R.string.live_denied))
}

@Composable
private fun ProblemCard(problem: GuidedProblem, onPlain: (EstimateReason) -> Unit) {
    OlcCard(tone = OlcTone.Warning) {
        Text(
            stringResource(
                when (problem) {
                    GuidedProblem.NO_LENS_DATA -> R.string.guided_no_lens
                    GuidedProblem.NO_DETECTOR -> R.string.guided_no_detector
                },
            ),
        )
        Text(stringResource(R.string.guided_plain_note), style = MaterialTheme.typography.bodySmall)
        SecondaryAction({
            onPlain(
                when (problem) {
                    GuidedProblem.NO_LENS_DATA -> EstimateReason.NO_LENS_DATA
                    GuidedProblem.NO_DETECTOR -> EstimateReason.NO_DETECTOR
                },
            )
        }) { Text(stringResource(R.string.guided_plain)) }
    }
}

@Composable
private fun Viewfinder(
    surface: SurfaceRequest?,
    view: FrameView?,
    tilt: PhoneTilt?,
    onFocus: (Float, Float) -> Unit,
) {
    val rotation = view?.rotationDegrees ?: 90
    // The same shape as the analysis frame, so a marker is outlined where it is seen.
    val shape = if (rotation % 180 == 0) 4f / 3 else 3f / 4
    val focus by rememberUpdatedState(onFocus)
    val window = LocalWindowInfo.current.containerSize.height
    val limit = with(LocalDensity.current) { (window * VIEWFINDER_SHARE).toDp() }
    Box(
        Modifier.heightIn(max = limit).aspectRatio(shape).clip(OlcShapes.card).background(OlcColors.Ink)
            .pointerInput(rotation) {
                detectTapGestures {
                    val shown = ImageFraction(it.x.toDouble() / size.width, it.y.toDouble() / size.height)
                    val frame = shown.turned((360 - rotation) % 360)
                    focus(frame.x.toFloat(), frame.y.toFloat())
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (surface == null) {
            Text(stringResource(R.string.live_opening), color = Color.White)
        } else {
            CameraXViewfinder(surface, Modifier.matchParentSize())
        }
        if (view != null) Canvas(Modifier.matchParentSize()) { markers(view) }
        if (tilt != null) {
            Canvas(Modifier.align(Alignment.TopEnd).padding(OlcSpace.md).size(56.dp)) { level(tilt) }
        }
    }
}

private fun DrawScope.markers(view: FrameView) {
    for ((id, quad) in view.corners) {
        val path = Path()
        quad.forEachIndexed { i, p ->
            val at = ImageFraction((p.x + 0.5) / view.widthPx, (p.y + 0.5) / view.heightPx)
                .turned(view.rotationDegrees)
            val x = at.x.toFloat() * size.width
            val y = at.y.toFloat() * size.height
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        val colour = if (id == view.facts.movedMarker) OlcColors.NegativeWash else OlcColors.PositiveWash
        drawPath(path, colour, style = Stroke(3.dp.toPx()))
    }
}

/** A bubble level: the bubble runs to the higher edge. */
private fun DrawScope.level(tilt: PhoneTilt) {
    val radius = size.minDimension / 2
    val colour = if (tilt.fromLevelDeg <= LEVEL_OK_DEG) OlcColors.PositiveWash else OlcColors.WarningWash
    drawCircle(Color.Black.copy(alpha = 0.45f), radius)
    drawCircle(colour, radius, style = Stroke(2.dp.toPx()))
    val reach = radius * 0.8f
    val x = (-tilt.rightDeg.toFloat() / LEVEL_FULL_SCALE_DEG).coerceIn(-1f, 1f) * reach
    val y = (tilt.topDeg.toFloat() / LEVEL_FULL_SCALE_DEG).coerceIn(-1f, 1f) * reach
    drawCircle(colour, radius * 0.22f, center + Offset(x, y))
}

@Composable
private fun MarkerRow(view: FrameView?) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(OlcSpace.xs),
        verticalArrangement = Arrangement.spacedBy(OlcSpace.xs),
    ) {
        for (id in 0..5) {
            val seen = view != null && TagId(id) in view.corners
            val moved = view?.facts?.movedMarker == TagId(id)
            val (tone, description) = when {
                moved -> OlcTone.Negative to R.string.guided_marker_moved
                seen -> OlcTone.Positive to R.string.guided_marker_seen
                else -> OlcTone.Neutral to R.string.guided_marker_hidden
            }
            val spoken = stringResource(description, id)
            OlcPill(
                stringResource(R.string.guided_marker, id),
                Modifier.clearAndSetSemantics { contentDescription = spoken }, tone,
            )
        }
    }
}

/** The one thing to do now. */
@Composable
private fun CoachLine(gates: GateState?, hasGyroscope: Boolean, refused: Refused?, stopped: Refused?) {
    val first = gates?.firstOpen(hasGyroscope)
    val text = when {
        stopped != null -> spoken(stopped)
        refused != null -> spoken(refused)
        gates == null -> stringResource(R.string.guided_looking)
        first != null -> spoken(first)
        else -> stringResource(R.string.guided_ready)
    }
    Text(
        text, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = if (stopped == null && refused == null) OlcColors.Ink else OlcColors.Negative,
        minLines = 2, style = MaterialTheme.typography.titleMedium,
    )
}

@Composable
private fun CoachDetails(
    gates: GateState?,
    view: FrameView?,
    tilt: PhoneTilt?,
    motion: CaptureMotion,
    refused: Refused?,
    slow: Boolean,
) {
    val first = gates?.firstRefusal()
    val hint = when (view?.let { framingHint(it.facts) }) {
        FramingHint.CLOSER -> stringResource(R.string.guided_closer)
        FramingHint.HIGHER -> stringResource(R.string.guided_higher)
        null -> null
    }
    val level = when {
        tilt != null -> stringResource(R.string.guided_level, tilt.fromLevelDeg.roundToInt())
        motion.hasLevel -> null
        else -> stringResource(R.string.guided_level_unknown)
    }
    val others = gates?.readings.orEmpty().mapNotNull { it.refusal }.filter { it != first && it != refused }
    val lines = listOfNotNull(hint, level) + others.mapNotNull { spoken(it.cause) }
    val how = when {
        !motion.hasGyroscope -> R.string.guided_no_gyro
        slow -> R.string.guided_slow
        else -> R.string.guided_auto
    }
    Column(verticalArrangement = Arrangement.spacedBy(OlcSpace.xs)) {
        if (lines.isNotEmpty()) Text(lines.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
        Text(
            stringResource(how) + " " + stringResource(R.string.guided_focus),
            color = OlcColors.MutedInk, style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** Says on what footing a size from a photo stands. Shown wherever the size is offered for confirmation. */
@Composable
internal fun ScanBasisNote(scan: ClothScan) {
    Column(verticalArrangement = Arrangement.spacedBy(OlcSpace.xs)) {
        val audit = scan.audit
        val worst = audit?.measurement?.perTag?.mapNotNull { it.centreErrorMm }?.maxOrNull()
        val why = when (scan.estimated) {
            EstimateReason.NO_LENS_DATA -> stringResource(R.string.scan_why_lens)
            EstimateReason.NO_DETECTOR -> stringResource(R.string.scan_why_detector)
            EstimateReason.NO_SHOT_DATA -> stringResource(R.string.scan_why_shot)
            null -> null
        }
        val note = if (scan.basis == ScanBasis.ESTIMATE) {
            OlcPill(stringResource(R.string.scan_basis_estimate), tone = OlcTone.Warning)
            why
        } else {
            val label = if (audit?.lensChecked == true) R.string.scan_basis_checked else R.string.scan_basis_audited
            OlcPill(stringResource(label), tone = OlcTone.Info)
            if (audit == null || worst == null) {
                null
            } else {
                stringResource(R.string.scan_audit, worst, audit.measurement.maxIncidenceDeg, audit.guard.value)
            }
        }
        if (note != null) Text(note, color = OlcColors.MutedInk, style = MaterialTheme.typography.bodySmall)
    }
}

/** The audit's own cause and action, or null when the scan was not refused by it. */
@Composable
internal fun refusedScan(scan: ClothScan): String? = scan.refusal?.let { spoken(it) }
