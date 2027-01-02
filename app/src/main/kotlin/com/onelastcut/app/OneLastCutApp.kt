package com.onelastcut.app

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.os.BatteryManager
import android.os.Build
import android.system.Os
import android.system.OsConstants
import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.HeatStep
import com.onelastcut.ml.deviceModelRuntime
import com.onelastcut.orders.ApprovalKeys
import com.onelastcut.orders.KeystoreKeys
import com.onelastcut.orders.openRunLog
import com.onelastcut.speech.voice.AndroidTtsEngine
import com.onelastcut.speech.voice.SystemSpeaker
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

open class OneLastCutApp : Application() {
    internal val usesDiskForSkeletonLog get() = testBuild

    internal val testBuild: Boolean
        get() = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    private val applicationScope = CoroutineScope(SupervisorJob())
    private val writeFailed = MutableStateFlow(false)
    internal val skeletonLogWriteFailed = writeFailed.asStateFlow()

    // Debug persistence is only for this all-fixture graph. Real orders are in [studio].
    val graph by lazy {
        val speaker = SystemSpeaker(AndroidTtsEngine(this))
        if (usesDiskForSkeletonLog) {
            val log = openRunLog(SkeletonLogContext(this), applicationScope) { writeFailed.value = true }
            AppGraph(filesDir, models = models(), speaker = speaker, runLog = log)
        } else {
            AppGraph(filesDir, models = models(), speaker = speaker)
        }
    }

    /** Signs approvals. Open so that a test, which has no Android Keystore, can hold its keys in memory. */
    internal open val approvalKeys: ApprovalKeys by lazy { KeystoreKeys(this) }

    /** The tailor studio's real orders and their run log. One per process, since each owns its database. */
    internal val studio by lazy { StudioStore.open(this, applicationScope) }

    /** The model that cross-checks the cloth, from files a person installed (ml/README.md). It says when it cannot. */
    internal val clothChecker by lazy {
        val model = InstalledClothModel(
            File(noBackupFilesDir, "models/mobilesam"), soc, Build.FINGERPRINT, applicationScope, device = ::device,
        )
        ClothChecker(model, File(noBackupFilesDir, "model-check-running"), tooHot = { heat.hot })
    }

    /** Watched while the app is on screen (decision 0034). Open so that a test can heat the phone. */
    internal open val heatSource: HeatSource by lazy { PhoneHeat(this) }
    internal val heat by lazy {
        HeatGuard(heatSource, CoroutineScope(applicationScope.coroutineContext + Dispatchers.Default)) { change ->
            studio.logHeat(change)
            if (change.to == HeatStep.HOT) releaseModel()
        }
    }

    internal val frames = FrameTimes()

    override fun onCreate() {
        super.onCreate()
        Stages.tracer = SystemTracer
    }

    /** Hidden, or short of memory: the model is the largest thing that can be loaded again. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_RUNNING_LOW) releaseModel()
    }

    private fun releaseModel() {
        applicationScope.launch { clothChecker.release() }
    }

    private fun device() = DeviceFacts(
        pssMbPeak = null,
        thermalStatus = heat.reading?.status,
        thermalHeadroom = heat.reading?.headroom?.toDouble(),
        batteryPct = getSystemService(BatteryManager::class.java)
            ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)?.takeIf { it in 0..100 },
        socModel = soc,
        deviceModel = Build.MODEL,
        pageSize = runCatching { Os.sysconf(OsConstants._SC_PAGESIZE).toInt() }.getOrDefault(0),
    )

    private fun models() = deviceModelRuntime(
        device = ::device,
        soc = soc,
        fingerprint = Build.FINGERPRINT,
        releaseScope = applicationScope,
    )

    private val soc get() = PhoneProbeText.soc(Build.SOC_MANUFACTURER, Build.SOC_MODEL)
}

// Keep fixture logs disposable and separate from the normal orders database path, without touching any old records.
private class SkeletonLogContext(app: Application) : ContextWrapper(app) {
    private val directory = File(app.cacheDir, "skeleton-run-log").apply { mkdirs() }

    override fun getApplicationContext(): Context = this
    override fun getNoBackupFilesDir(): File = directory
}
