package com.onelastcut.app

import android.app.ActivityManager
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.speech.tts.TextToSpeech
import android.system.Os
import android.system.OsConstants
import com.onelastcut.core.model.Backend
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

internal data class CameraRow(
    val id: String,
    val facing: String,
    val largestStill: String?,
    val focusModes: List<String>,
    val hardwareLevel: String,
)

internal sealed interface VoiceProbe {
    data class Listed(val engine: String?, val voices: List<String>) : VoiceProbe
    data object EngineUnavailable : VoiceProbe
    data object VoiceListUnavailable : VoiceProbe
    data object TimedOut : VoiceProbe
}

internal data class PhoneProbe(
    val manufacturer: String,
    val model: String,
    val soc: String,
    val android: String,
    val totalRamBytes: Long?,
    val pageSizeBytes: Long?,
    val cameras: List<CameraRow>?,
    val backends: List<Backend>,
    val voices: VoiceProbe,
    val internetPermission: Boolean,
)

internal object PhoneProbeText {
    fun ram(bytes: Long?): String = bytes?.let { "%.1f GiB".format(Locale.ROOT, it / GIB) } ?: UNKNOWN
    fun pageSize(bytes: Long?): String = bytes?.let { if (it % 1024 == 0L) "${it / 1024} KiB" else "$it B" } ?: UNKNOWN
    fun soc(manufacturer: String, model: String): String =
        listOf(manufacturer, model).filter { it.isNotBlank() && it != Build.UNKNOWN }.joinToString(" ")
            .ifEmpty { UNKNOWN }

    fun export(probe: PhoneProbe): String = buildString {
        appendLine("Device: ${probe.manufacturer} ${probe.model}")
        appendLine("SoC: ${probe.soc}")
        appendLine("Android: ${probe.android}")
        appendLine("RAM: ${ram(probe.totalRamBytes)}")
        appendLine("Page size: ${pageSize(probe.pageSizeBytes)}")
        appendLine("Internet permission: ${if (probe.internetPermission) "REQUESTED" else "none"}")
        appendLine("Cameras:")
        when {
            probe.cameras == null -> appendLine("  unavailable")
            probe.cameras.isEmpty() -> appendLine("  none reported")
        }
        probe.cameras.orEmpty().forEach {
            val still = it.largestStill ?: UNKNOWN
            val focus = it.focusModes.joinToString(",").ifEmpty { UNKNOWN }
            appendLine("  ${it.id} ${it.facing} still=$still level=${it.hardwareLevel} focus=$focus")
        }
        appendLine("ML backend candidates: ${probe.backends.joinToString(", ")} (self-test not run)")
        when (val v = probe.voices) {
            is VoiceProbe.Listed -> appendLine(
                "Voices (${v.engine ?: UNKNOWN}): ${v.voices.joinToString(", ").ifEmpty {
                    "none"
                }}",
            )
            VoiceProbe.EngineUnavailable -> appendLine("Voices: no speech engine")
            VoiceProbe.VoiceListUnavailable -> appendLine("Voices: voice list unavailable")
            VoiceProbe.TimedOut -> appendLine("Voices: engine did not answer")
        }
    }

    private const val GIB = 1024.0 * 1024.0 * 1024.0
    const val UNKNOWN = "unknown"
}

/** Read-only queries. Opens no camera session and requests no permission. */
internal class PhoneProber(private val context: Context) {
    suspend fun probe(): PhoneProbe = withContext(Dispatchers.IO) { read(voices()) }

    private fun read(voices: VoiceProbe) = PhoneProbe(
        manufacturer = Build.MANUFACTURER,
        model = Build.MODEL,
        soc = PhoneProbeText.soc(Build.SOC_MANUFACTURER, Build.SOC_MODEL),
        android = "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
        totalRamBytes = totalRam(),
        pageSizeBytes = runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }.getOrNull()?.takeIf { it > 0 },
        cameras = cameras(),
        // Listed in the self-test order; the per-backend self-test is not wired into the app yet.
        backends = Backend.entries,
        voices = voices,
        internetPermission = hasInternetPermission(),
    )

    private fun totalRam(): Long? {
        val manager = context.getSystemService(ActivityManager::class.java) ?: return null
        val info = ActivityManager.MemoryInfo()
        manager.getMemoryInfo(info)
        return info.totalMem.takeIf { it > 0 }
    }

    private fun cameras(): List<CameraRow>? {
        val manager = context.getSystemService(CameraManager::class.java) ?: return null
        return try {
            manager.cameraIdList.map { id -> row(id, manager.getCameraCharacteristics(id)) }
        } catch (_: CameraAccessException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun row(id: String, c: CameraCharacteristics): CameraRow {
        val sizes = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.getOutputSizes(ImageFormat.JPEG)
        val largest = sizes?.maxByOrNull { it.width.toLong() * it.height }
        return CameraRow(
            id = id,
            facing = when (c.get(CameraCharacteristics.LENS_FACING)) {
                CameraCharacteristics.LENS_FACING_BACK -> "back"
                CameraCharacteristics.LENS_FACING_FRONT -> "front"
                CameraCharacteristics.LENS_FACING_EXTERNAL -> "external"
                else -> PhoneProbeText.UNKNOWN
            },
            largestStill = largest?.let { "${it.width}x${it.height}" },
            focusModes = c.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.map(::focusName).orEmpty(),
            hardwareLevel = when (c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)) {
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "legacy"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "limited"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "full"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "level 3"
                CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "external"
                else -> PhoneProbeText.UNKNOWN
            },
        )
    }

    private fun focusName(mode: Int) = when (mode) {
        CameraCharacteristics.CONTROL_AF_MODE_OFF -> "off"
        CameraCharacteristics.CONTROL_AF_MODE_AUTO -> "auto"
        CameraCharacteristics.CONTROL_AF_MODE_MACRO -> "macro"
        CameraCharacteristics.CONTROL_AF_MODE_CONTINUOUS_VIDEO -> "continuous-video"
        CameraCharacteristics.CONTROL_AF_MODE_CONTINUOUS_PICTURE -> "continuous-picture"
        CameraCharacteristics.CONTROL_AF_MODE_EDOF -> "edof"
        else -> "mode $mode"
    }

    private suspend fun voices(): VoiceProbe {
        val ready = CompletableDeferred<Int>()
        val tts = try {
            TextToSpeech(context) { ready.complete(it) }
        } catch (_: RuntimeException) {
            return VoiceProbe.EngineUnavailable
        }
        return try {
            val status = withTimeoutOrNull(VOICE_TIMEOUT_MS) { ready.await() } ?: return VoiceProbe.TimedOut
            if (status != TextToSpeech.SUCCESS) return VoiceProbe.EngineUnavailable
            val available = try {
                tts.voices
            } catch (_: RuntimeException) {
                null
            } ?: return VoiceProbe.VoiceListUnavailable
            val names = available
                .filter { !it.isNetworkConnectionRequired }
                .map { it.name }
                .sorted()
            VoiceProbe.Listed(tts.defaultEngine, names)
        } finally {
            tts.shutdown()
        }
    }

    private fun hasInternetPermission(): Boolean = context.checkSelfPermission(android.Manifest.permission.INTERNET) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED

    private companion object {
        const val VOICE_TIMEOUT_MS = 3_000L
    }
}
