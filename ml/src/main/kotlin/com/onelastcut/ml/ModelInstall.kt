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
     * [clothReference] is false when the self-test compares against a drawn pattern. [ladder] says which backend each
     * model got and why, once [runtime] has tested it. [close] frees both models.
     */
    class Ready(
        val runtime: ModelRuntime,
        val abi: MobileSamAbi,
        val encoder: Sha256,
        val decoder: Sha256,
        val clothReference: Boolean,
        val ladder: (ModelId) -> BackendLadder?,
        val close: suspend () -> Unit,
    ) : ModelInstall
}

/** Loads the verified bytes. The file holds the same model, for a runtime that cannot load from memory. */
internal typealias ModelOpener = (ByteBuffer, File) -> LiteRtInterpreter

/** The backends this build has code for, whether or not this phone can run them. */
fun backendsInBuild(): Set<Backend> = bundledOpeners().keys

/**
 * [dispatcher] must be single-threaded: a GPU delegate has to run on the thread that created it. With [cpuOnly] no
 * accelerator is opened, and the ladder says that this was asked for.
 */
fun openModelFolder(
    folder: File,
    device: () -> DeviceFacts,
    soc: String,
    fingerprint: String,
    dispatcher: CoroutineDispatcher,
    releaseScope: CoroutineScope,
    cpuOnly: Boolean = false,
): ModelInstall = openFolder(folder, device, soc, fingerprint, dispatcher, releaseScope, bundledOpeners(), cpuOnly)

internal fun openModelFolder(
    folder: File,
    device: () -> DeviceFacts,
    soc: String,
    fingerprint: String,
    dispatcher: CoroutineDispatcher,
    releaseScope: CoroutineScope,
    openers: Map<Backend, (ByteBuffer) -> LiteRtInterpreter>,
    cpuOnly: Boolean = false,
): ModelInstall = openFolder(
    folder, device, soc, fingerprint, dispatcher, releaseScope,
    openers.mapValues { (_, open) -> { bytes, _ -> open(bytes) } }, cpuOnly,
)

private fun openFolder(
    folder: File,
    device: () -> DeviceFacts,
    soc: String,
    fingerprint: String,
    dispatcher: CoroutineDispatcher,
    releaseScope: CoroutineScope,
    openers: Map<Backend, ModelOpener>,
    cpuOnly: Boolean,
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
            val file = pack.file(model)
            val loaders = openers.mapValues { (_, open) -> { bytes: ByteBuffer -> open(bytes, file) } }
            LiteRtBinder(dispatcher, { System.nanoTime() / NANOS_PER_MS }, contract, loaders)
                .bind(pack.asset(model), fixture, cpuOnly = cpuOnly)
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
        runtime::ladder, runtime::close,
    )
}

private const val NANOS_PER_MS = 1_000_000L
