package com.onelastcut.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class MarkerKitViewModel(private val app: Application) : AndroidViewModel(app) {
    private val result = MutableStateFlow<MarkerKitSave?>(null)
    val save = result.asStateFlow()

    fun pickerUnavailable() {
        result.value = MarkerKitSave.Failed
    }

    fun export(destination: Uri?) {
        val openAsset = { app.assets.open(MARKER_KIT_FILENAME) }
        if (destination == null) {
            result.value = saveMarkerKit(openAsset, null)
            return
        }
        if (destination.scheme != "content") {
            result.value = MarkerKitSave.Failed
            return
        }
        result.value = MarkerKitSave.Saving
        viewModelScope.launch {
            result.value = withContext(Dispatchers.IO) {
                saveMarkerKit(openAsset) {
                    app.contentResolver.openOutputStream(destination, "wt")
                }
            }
        }
    }
}
