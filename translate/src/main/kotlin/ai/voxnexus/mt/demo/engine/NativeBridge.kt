// Adapted from https://github.com/VoxNexusAI/voxnexus-mt-android
// Copyright (c) 2026 VoxNexus, MIT

package ai.voxnexus.mt.demo.engine

/** Receives the translation so far; returning false stops the translation. Called on the engine thread. */
fun interface PartialListener {
    fun onPartial(text: String): Boolean
}

/** Raw result of one native call, built by the JNI layer. */
class NativeResult(
    val text: String,
    val nInputTokens: Int,
    val nOutputTokens: Int,
    val truncated: Boolean,
    val cancelled: Boolean,
    val encodeMs: Double,
    val firstTokenMs: Double,
    val decodeMs: Double,
    val totalMs: Double,
)

/** A failed engine call; [status] is one of the [Status] values. */
class VoxNexusMtException(val status: Int, message: String) : RuntimeException(message)

/** `enum voxnexus_mt_status` of voxnexus-mt.h. */
object Status {
    const val OK = 0
    const val INVALID_ARGUMENT = 1
    const val MODEL_LOAD = 2
    const val MODEL_UNSUPPORTED = 3
    const val LANGUAGE = 4
    const val INPUT_TOO_LONG = 5
    const val INFERENCE = 6
    const val CANCELLED = 7
}

/** Thin binding of voxnexus_mt_jni.cpp; package and signatures must match the compiled .so exactly. */
internal object NativeBridge {
    val isLoaded: Boolean = try {
        System.loadLibrary("voxnexus_mt_jni")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    @JvmStatic external fun init(libDir: String, modelPath: String, nThreads: Int, nThreadsBatch: Int): Long

    @JvmStatic external fun free(handle: Long)

    @JvmStatic external fun languages(handle: Long): Array<String>

    @JvmStatic external fun translate(
        handle: Long,
        text: String,
        source: String,
        target: String,
        listener: PartialListener?,
    ): NativeResult

    @JvmStatic external fun cancel(handle: Long)

    @JvmStatic external fun version(): String

    @JvmStatic external fun cpuVariant(): String
}

/** One loaded model in the native VoxNexus-MT engine. */
class NativeBackend private constructor(private val handle: Long) {
    val languages: List<String> = NativeBridge.languages(handle).toList()

    fun translate(text: String, source: String, target: String, listener: PartialListener? = null): NativeResult =
        NativeBridge.translate(handle, text, source, target, listener)

    fun cancel() = NativeBridge.cancel(handle)

    fun close() = NativeBridge.free(handle)

    companion object {
        val isAvailable: Boolean get() = NativeBridge.isLoaded

        val engineVersion: String
            get() = if (NativeBridge.isLoaded) NativeBridge.version() else "unavailable"

        val cpuVariant: String
            get() = if (NativeBridge.isLoaded) NativeBridge.cpuVariant() else "unsupported"

        fun open(nativeLibraryDir: String, modelPath: String): NativeBackend {
            check(NativeBridge.isLoaded) { "VoxNexus-MT native library is only bundled for arm64-v8a" }
            return NativeBackend(NativeBridge.init(nativeLibraryDir, modelPath, 0, 0))
        }
    }
}
