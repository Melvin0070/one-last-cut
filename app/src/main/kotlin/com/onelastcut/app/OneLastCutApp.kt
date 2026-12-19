package com.onelastcut.app

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import com.onelastcut.orders.openRunLog
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class OneLastCutApp : Application() {
    internal val usesDiskForSkeletonLog: Boolean
        get() = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private val applicationScope = CoroutineScope(SupervisorJob())
    private val writeFailed = MutableStateFlow(false)
    internal val skeletonLogWriteFailed = writeFailed.asStateFlow()

    // Debug persistence is only for this all-fixture graph. Real orders need deletion integration first.
    val graph by lazy {
        if (usesDiskForSkeletonLog) {
            val log = openRunLog(SkeletonLogContext(this), applicationScope) { writeFailed.value = true }
            AppGraph(filesDir, runLog = log)
        } else {
            AppGraph(filesDir)
        }
    }
}

// Keep fixture logs disposable and separate from the normal orders database path, without touching any old records.
private class SkeletonLogContext(app: Application) : ContextWrapper(app) {
    private val directory = File(app.cacheDir, "skeleton-run-log").apply { mkdirs() }

    override fun getApplicationContext(): Context = this
    override fun getNoBackupFilesDir(): File = directory
}
