package com.onelastcut.app

import android.content.Context
import android.os.PowerManager
import com.onelastcut.core.model.HeatStep
import java.util.concurrent.Executor
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** [status] is `PowerManager.currentThermalStatus`. [headroom] is the forecast, where 1 is the SEVERE limit. */
internal data class HeatReading(val status: Int?, val headroom: Float?)

internal interface HeatSource {
    fun read(): HeatReading

    /** Calls [changed] when the phone reports another thermal status, until the returned handle is closed. */
    fun watch(changed: () -> Unit): AutoCloseable
}

internal class PhoneHeat(context: Context) : HeatSource {
    private val power = context.getSystemService(PowerManager::class.java)

    override fun read() = HeatReading(
        status = power?.currentThermalStatus,
        // NaN when the phone has no forecast, or was asked again too soon.
        headroom = power?.getThermalHeadroom(FORECAST_SECONDS)?.takeIf { it.isFinite() && it >= 0 },
    )

    override fun watch(changed: () -> Unit): AutoCloseable {
        val listener = PowerManager.OnThermalStatusChangedListener { changed() }
        power?.addThermalStatusListener(Executor(Runnable::run), listener)
        return AutoCloseable { power?.removeThermalStatusListener(listener) }
    }

    private companion object {
        const val FORECAST_SECONDS = 10
    }
}

/** A phone that reports nothing about its heat. */
internal object NoHeatSource : HeatSource {
    override fun read() = HeatReading(null, null)
    override fun watch(changed: () -> Unit) = AutoCloseable {}
}

internal data class HeatChange(val from: HeatStep, val to: HeatStep, val reading: HeatReading)

/**
 * Which step a phone is on, by the thresholds of decision 0034. It goes down at once, and back up one step at a time,
 * each after [RECOVERY_NANOS] without a warmer reading, so that a phone at a limit does not switch to and fro. A forecast
 * alone never makes it HOT, and an unknown reading is no heat.
 */
internal class HeatLadder(private val nanos: () -> Long) {
    var step = HeatStep.NORMAL
        private set
    private var coolSince: Long? = null

    fun read(reading: HeatReading): HeatChange? {
        val status = reading.status ?: 0
        val headroom = reading.headroom ?: 0f
        val wanted = when {
            status >= PowerManager.THERMAL_STATUS_SEVERE -> HeatStep.HOT
            status >= PowerManager.THERMAL_STATUS_MODERATE || headroom >= WARM_HEADROOM -> HeatStep.WARM
            step == HeatStep.WARM && headroom >= COOL_HEADROOM -> HeatStep.WARM
            else -> HeatStep.NORMAL
        }
        val from = step
        val now = nanos()
        if (wanted >= from) {
            coolSince = null
            step = wanted
        } else {
            val since = coolSince ?: now.also { coolSince = it }
            if (now - since < RECOVERY_NANOS) return null
            coolSince = now
            step = HeatStep.entries[from.ordinal - 1]
        }
        return if (step == from) null else HeatChange(from, step, reading)
    }

    /** Time that nobody watched does not count as time spent cool. */
    fun unwatched() {
        coolSince = null
    }

    companion object {
        const val WARM_HEADROOM = 0.90f
        const val COOL_HEADROOM = 0.80f
        const val RECOVERY_NANOS = 30_000_000_000L
    }
}

/** What the screen says about heat. [recovered] is set for a while after the phone is back to normal. */
internal data class HeatState(val step: HeatStep = HeatStep.NORMAL, val recovered: Boolean = false)

/**
 * Watches the phone's heat while the app is on screen and says what steps down. Only two things do: how often a camera
 * frame is judged, and whether the model takes its second look. The planner is never told, so heat cannot change an
 * answer.
 */
internal class HeatGuard(
    private val source: HeatSource,
    private val scope: CoroutineScope,
    nanos: () -> Long = System::nanoTime,
    private val changed: (HeatChange) -> Unit = {},
) {
    private val ladder = HeatLadder(nanos)
    private val mutableState = MutableStateFlow(HeatState())
    val state = mutableState.asStateFlow()
    val hot get() = state.value.step == HeatStep.HOT
    private var watching: AutoCloseable? = null
    private var polling: Job? = null
    private var settling: Job? = null

    /** The last reading, for the logs. Null until the app has been on screen. */
    @Volatile
    var reading: HeatReading? = null
        private set

    /** Longest at 200 ms: the shutter needs a verdict at least every 400 ms (guided capture, section 5.3). */
    val frameIntervalNanos: Long
        get() = when (state.value.step) {
            HeatStep.NORMAL -> FULL_RATE_NANOS
            HeatStep.WARM -> 2 * FULL_RATE_NANOS
            HeatStep.HOT -> 3 * FULL_RATE_NANOS
        }

    @Synchronized
    fun start() {
        if (watching != null) return
        ladder.unwatched()
        watching = source.watch(::check)
        polling = scope.launch {
            while (true) {
                check()
                delay(POLL)
            }
        }
    }

    @Synchronized
    fun stop() {
        watching?.close()
        watching = null
        polling?.cancel()
        polling = null
    }

    @Synchronized
    fun check() {
        val now = source.read()
        reading = now
        val change = ladder.read(now) ?: return
        settling?.cancel()
        val cooled = change.to == HeatStep.NORMAL
        mutableState.value = HeatState(change.to, recovered = cooled)
        if (cooled) {
            settling = scope.launch {
                delay(RECOVERY_SHOWN)
                mutableState.compareAndSet(HeatState(HeatStep.NORMAL, true), HeatState())
            }
        }
        changed(change)
    }

    companion object {
        /** 15 frames a second, as capture section 5.2 sets it. */
        const val FULL_RATE_NANOS = 66_666_667L
        val POLL = 10.seconds
        val RECOVERY_SHOWN = 20.seconds
    }
}
