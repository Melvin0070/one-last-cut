package com.onelastcut.vision.rectify

import java.io.File
import java.io.IOException
import org.opencv.android.OpenCVLoader
import org.opencv.core.Core

private const val EXPECTED_VERSION = "4.14.0"

/** Loads OpenCV once. False when it is missing, is another version, or would crash this process. */
internal val nativeDetectorReady: Boolean by lazy {
    !crashesOnLoad(cpuFeatures()) && OpenCVLoader.initLocal() && Core.getVersionString() == EXPECTED_VERSION
}

/**
 * OpenCV 4.14.0 runs an SVE instruction (`rdvl`) while loading whenever the CPU reports SVE2. The Android emulator on
 * Apple silicon reports `sve2` without `sve`, so the process dies with SIGILL, which no catch can stop. A real CPU
 * with SVE2 also has SVE.
 */
internal fun crashesOnLoad(cpuFeatures: Set<String>) = "sve2" in cpuFeatures && "sve" !in cpuFeatures

/** Empty when the list cannot be read. Loading then goes ahead, as it would without this check. */
private fun cpuFeatures(): Set<String> = try {
    File("/proc/cpuinfo").useLines { lines ->
        lines.firstOrNull { it.startsWith("Features") }?.substringAfter(':')?.trim()?.split(' ')?.toSet().orEmpty()
    }
} catch (_: IOException) {
    emptySet()
}
