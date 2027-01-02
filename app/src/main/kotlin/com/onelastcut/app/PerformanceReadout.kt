package com.onelastcut.app

import android.os.Debug
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.onelastcut.app.design.OlcCard
import com.onelastcut.app.design.OlcTone
import com.onelastcut.core.model.HeatStep
import com.onelastcut.core.model.StageTime
import java.util.Locale
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay

internal data class Performance(
    val frames: FrameSummary?,
    val usedBytes: Long,
    val limitBytes: Long,
    val nativeBytes: Long,
    val heat: HeatStep,
    val reading: HeatReading?,
    val stages: List<StageTime>,
)

internal fun performance(frames: FrameTimes, heat: HeatGuard): Performance = Runtime.getRuntime().run {
    Performance(
        frames.summary(), totalMemory() - freeMemory(), maxMemory(), Debug.getNativeHeapAllocatedSize(),
        heat.state.value.step, heat.reading, Stages.last.value.values.toList(),
    )
}

/** For test builds, on the phone check. */
@Composable
internal fun PerformanceReadout(read: () -> Performance) {
    var now by remember { mutableStateOf(read()) }
    val latest by rememberUpdatedState(read)
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                now = latest()
                delay(REFRESH)
            }
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider()
        Text(stringResource(R.string.perf_title), style = MaterialTheme.typography.titleMedium)
        Detail(stringResource(R.string.perf_note))
        val frames = now.frames
        if (frames == null) {
            Text(stringResource(R.string.perf_no_frames))
        } else {
            Text(stringResource(R.string.perf_frames, frames.frames, frames.medianMs, frames.p90Ms, frames.p99Ms))
            Text(stringResource(R.string.perf_late, frames.late, frames.late * 100.0 / frames.frames))
        }
        Text(
            stringResource(
                R.string.perf_memory, now.usedBytes / BYTES_PER_MB, now.limitBytes / BYTES_PER_MB,
                now.nativeBytes / BYTES_PER_MB,
            ),
        )
        Text(
            stringResource(
                R.string.perf_heat, now.heat.name, now.reading?.status?.toString() ?: PhoneProbeText.UNKNOWN,
                now.reading?.headroom?.let { "%.2f".format(Locale.ROOT, it) } ?: PhoneProbeText.UNKNOWN,
            ),
        )
        Text(stringResource(R.string.perf_stages), style = MaterialTheme.typography.titleSmall)
        if (now.stages.isEmpty()) Text(stringResource(R.string.perf_no_stages))
        for (stage in now.stages) Text(stage.text(), style = MaterialTheme.typography.bodySmall)
    }
}

/** What heat has turned down, for as long as it is, and for a moment after it is back. */
@Composable
internal fun HeatNote(heat: HeatState) {
    val text = when {
        heat.step == HeatStep.HOT -> R.string.heat_hot
        heat.step == HeatStep.WARM -> R.string.heat_warm
        heat.recovered -> R.string.heat_recovered
        else -> return
    }
    OlcCard(tone = if (heat.recovered) OlcTone.Neutral else OlcTone.Warning) {
        Text(stringResource(text))
        if (!heat.recovered) Detail(stringResource(R.string.heat_same))
    }
}

private const val BYTES_PER_MB = 1_000_000L
private val REFRESH = 2.seconds
