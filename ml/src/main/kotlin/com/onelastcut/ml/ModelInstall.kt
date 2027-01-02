package com.onelastcut.ml

import com.onelastcut.core.model.Backend
import com.onelastcut.core.model.DeviceFacts
import com.onelastcut.core.model.ModelId
import com.onelastcut.core.model.ModelRuntime
import com.onelastcut.core.model.Sha256
import java.io.File
import java.nio.ByteBuffer
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

/** What the app found when it looked for a MobileSAM pair. */
sealed interface ModelInstall {
    /** This build holds no code that can run a model. */
    data object NotInBuild : ModelInstall

    data object Missing : ModelInstall

    /** [reason] names what in the folder is wrong. Nothing was loaded. */
    data class Refused(val reason: String) : ModelInstall

    /**
     * The folder's own description is consistent. Each file is hashed and self-tested when [runtime] first needs it.
     * [clothReference] is false when the self-test compares against a drawn pattern. The encoder stays loaded between
     * photos until it has been idle for 30 s. [close] frees both models at once.
     */
    class Ready(
        val runtime: ModelRuntime,
        val abi: MobileSamAbi,
        val encoder: Sha256,
        val decoder: Sha256,
        val clothReference: Boolean,
        val close: suspend () -> Unit,
    ) : ModelInstall
}

/** [dispatcher] must be single-threaded: a GPU delegate has to run on the thread that created it. */
fun openModelFolder(
    folder: File,
    device: () -> DeviceFacts,
    soc: String,
    fingerprint: String,
    dispatcher: CoroutineDispatcher,
    releaseScope: CoroutineScope,
): ModelInstall = openModelFolder(folder, device, soc, fingerprint, dispatcher, releaseScope, bundledOpeners())

internal fun openModelFolder(
    folder: File,
    device: () -> DeviceFacts,
    soc: String,
    fingerprint: String,
    dispatcher: CoroutineDispatcher,
    releaseScope: CoroutineScope,
    openers: Map<Backend, (ByteBuffer) -> LiteRtInterpreter>,
): ModelInstall {
    if (openers.isEmpty()) return ModelInstall.NotInBuild
    val pack = when (val opened = ModelFolder.open(folder)) {
        ModelFolder.Opened.Missing -> return ModelInstall.Missing
        is ModelFolder.Opened.Refused -> return ModelInstall.Refused(opened.reason)
        is ModelFolder.Opened.Ready -> opened.folder
    }
    fun binder(model: ModelId, contract: InferenceContract): suspend () -> BindResult = {
        val fixture = pack.fixture(model)
        if (fixture == null) {
            BindResult.InvalidReference(null)
        } else {
            LiteRtBinder(dispatcher, { System.nanoTime() / NANOS_PER_MS }, contract, openers, keepEncoder = true)
                .bind(pack.asset(model), fixture)
        }
    }
    val runtime = BoundModelRuntime(
        mapOf(
            ModelId.MOBILESAM_ENC to binder(ModelId.MOBILESAM_ENC, pack.abi.encoder()),
            ModelId.MOBILESAM_DEC to binder(ModelId.MOBILESAM_DEC, pack.abi.decoder()),
        ),
        device, soc, fingerprint, releaseScope,
    )
    return ModelInstall.Ready(
        runtime, pack.abi, pack.pin(ModelId.MOBILESAM_ENC), pack.pin(ModelId.MOBILESAM_DEC), pack.clothReference,
        runtime::close,
    )
}

private const val NANOS_PER_MS = 1_000_000L
