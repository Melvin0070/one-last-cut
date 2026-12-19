package com.onelastcut.app

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

internal const val MARKER_KIT_FILENAME = "marker-kit.pdf"

internal enum class MarkerKitSave { Saving, Saved, Cancelled, Failed }

internal fun saveMarkerKit(openAsset: () -> InputStream, openDestination: (() -> OutputStream?)?): MarkerKitSave {
    if (openDestination == null) return MarkerKitSave.Cancelled
    return try {
        openAsset().use { input ->
            val output = openDestination() ?: return MarkerKitSave.Failed
            output.use { input.copyTo(it) }
        }
        MarkerKitSave.Saved
    } catch (_: IOException) {
        MarkerKitSave.Failed
    } catch (_: SecurityException) {
        MarkerKitSave.Failed
    }
}
