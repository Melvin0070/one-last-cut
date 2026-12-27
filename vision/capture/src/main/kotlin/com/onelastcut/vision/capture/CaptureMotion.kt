package com.onelastcut.vision.capture

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.sqrt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * How far the phone is from lying flat, screen up. [rightDeg] is positive with the right edge lower and [topDeg] with
 * the top edge lower, for a phone held upright.
 */
data class PhoneTilt(val fromLevelDeg: Double, val rightDeg: Double, val topDeg: Double)

/** [x], [y] and [z] are the upward direction in the phone's axes, as an accelerometer at rest reports it. */
fun tiltFromUp(x: Double, y: Double, z: Double): PhoneTilt? {
    val length = sqrt(x * x + y * y + z * z)
    if (!length.isFinite() || length <= 0) return null
    return PhoneTilt(
        fromLevelDeg = Math.toDegrees(acos((z / length).coerceIn(-1.0, 1.0))),
        rightDeg = Math.toDegrees(atan2(-x, z)),
        topDeg = Math.toDegrees(atan2(-y, z)),
    )
}

/** From Android's rotation vector, a unit quaternion's x, y, z part and, on most phones, its w part. */
fun tiltFromRotationVector(values: List<Double>): PhoneTilt? {
    if (values.size < 3 || values.take(4).any { !it.isFinite() }) return null
    val (x, y, z) = values
    val w = values.getOrNull(3) ?: sqrt((1 - x * x - y * y - z * z).coerceAtLeast(0.0))
    return tiltFromUp(2 * (x * z - y * w), 2 * (y * z + x * w), 1 - 2 * (x * x + y * y))
}

internal fun visiblyDiffers(a: PhoneTilt?, b: PhoneTilt?): Boolean {
    if (a == null || b == null) return a != b
    return maxOf(abs(a.fromLevelDeg - b.fromLevelDeg), abs(a.rightDeg - b.rightDeg), abs(a.topDeg - b.topDeg)) >=
        VISIBLE_DEG
}

private const val VISIBLE_DEG = 0.5

/** The fastest turn over the last 300 ms, so a frame is not called still in the pause between two shakes. */
internal class TurnWindow {
    private val samples = ArrayDeque<Pair<Long, Double>>()

    @Synchronized
    fun add(nanos: Long, x: Double, y: Double, z: Double) {
        samples.addLast(nanos to Math.toDegrees(sqrt(x * x + y * y + z * z)))
        while (nanos - samples.first().first > WINDOW_NANOS) samples.removeFirst()
    }

    /** Null until the window is covered, and again when samples stop coming. */
    @Synchronized
    fun peakDegPerS(nowNanos: Long): Double? {
        val first = samples.firstOrNull() ?: return null
        val last = samples.last().first
        if (nowNanos - last > STALE_NANOS || last - first.first < WINDOW_NANOS / 2) return null
        return samples.maxOf { it.second }.takeIf(Double::isFinite)
    }

    @Synchronized
    fun clear() = samples.clear()

    private companion object {
        const val WINDOW_NANOS = 300_000_000L
        const val STALE_NANOS = 200_000_000L
    }
}

/** The level and the stillness gate's gyroscope. [start] on resume and [stop] on pause: nothing listens in between. */
class CaptureMotion(context: Context) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val gyroscope: Sensor? = manager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val level: Sensor? = manager?.let {
        it.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: it.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: it.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    }
    private val turns = TurnWindow()
    private var thread: HandlerThread? = null
    private val mutableTilt = MutableStateFlow<PhoneTilt?>(null)

    /** Null when the phone has no level sensor or has not reported yet. */
    val tilt: StateFlow<PhoneTilt?> = mutableTilt.asStateFlow()
    val hasGyroscope get() = gyroscope != null
    val hasLevel get() = level != null

    fun start() {
        stop()
        // On the main thread a busy screen would hold samples back, and the phone would no longer count as still.
        val own = HandlerThread("capture-motion").also { it.start() }
        thread = own
        for (sensor in listOfNotNull(gyroscope, level)) {
            manager?.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME, Handler(own.looper))
        }
    }

    fun stop() {
        manager?.unregisterListener(this)
        thread?.quit()
        thread = null
        turns.clear()
        mutableTilt.value = null
    }

    fun turnDegPerS(nowNanos: Long): Double? = turns.peakDegPerS(nowNanos)

    override fun onSensorChanged(event: SensorEvent) {
        val values = event.values.map(Float::toDouble)
        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> turns.add(event.timestamp, values[0], values[1], values[2])
            Sensor.TYPE_ACCELEROMETER -> publish(tiltFromUp(values[0], values[1], values[2]))
            else -> publish(tiltFromRotationVector(values))
        }
    }

    // The screen redraws for each value, so leave out changes nobody could see.
    private fun publish(next: PhoneTilt?) {
        if (visiblyDiffers(mutableTilt.value, next)) mutableTilt.value = next
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
