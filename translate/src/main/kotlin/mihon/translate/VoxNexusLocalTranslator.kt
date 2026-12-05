package mihon.translate

import ai.voxnexus.mt.demo.engine.NativeBackend
import ai.voxnexus.mt.demo.engine.Status
import ai.voxnexus.mt.demo.engine.VoxNexusMtException
import android.content.Context
import android.util.LruCache
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

@Inject
@SingleIn(AppScope::class)
class VoxNexusLocalTranslator(
    private val context: Context,
    private val modelManager: LocalModelManager,
) {
    // Keep all native llama/ggml calls on one dedicated thread because the C context is single-threaded.
    private val engineDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "voxnexus-mt-engine").apply { isDaemon = true }
    }.asCoroutineDispatcher()

    private var loadedBackend: NativeBackend? = null
    private var loadedPath: String? = null
    private var loadedLastModified: Long = -1L

    private val textCache = LruCache<String, String>(512)

    fun isEngineAvailable(): Boolean = NativeBackend.isAvailable

    fun isModelReady(): Boolean = NativeBackend.isAvailable && modelManager.currentModelFile() != null

    suspend fun translateAll(
        texts: List<String>,
        sourceCode: String,
        targetCode: String,
    ): List<String> = withContext(engineDispatcher) {
        if (texts.isEmpty()) return@withContext texts

        val sourceFlores = FloresLanguageMapper.toFloresCode(sourceCode)
            ?: error("Bahasa sumber '$sourceCode' tidak didukung VoxNexus-MT")
        val targetFlores = FloresLanguageMapper.toFloresCode(targetCode)
            ?: error("Bahasa target '$targetCode' tidak didukung VoxNexus-MT")
        if (sourceFlores == targetFlores) return@withContext texts

        val modelFile = modelManager.currentModelFile()
            ?: error("Local model VoxNexus-MT belum terpasang")
        val backend = ensureBackendLoaded(modelFile)

        texts.map { sourceText ->
            val trimmed = sourceText.trim()
            if (trimmed.isEmpty()) return@map ""

            val cacheKey = "${modelFile.lastModified()}|$sourceFlores|$targetFlores|$trimmed"
            textCache.get(cacheKey) ?: run {
                val translated = translateSingle(backend, trimmed, sourceFlores, targetFlores)
                if (translated.isNotEmpty()) {
                    textCache.put(cacheKey, translated)
                }
                translated.ifEmpty { trimmed }
            }
        }
    }

    suspend fun testSample(
        sampleText: String,
        sourceCode: String,
        targetCode: String,
    ): Result<String> = runCatching {
        translateAll(listOf(sampleText), sourceCode, targetCode).firstOrNull().orEmpty()
    }

    fun unloadModel() {
        loadedBackend?.let { old ->
            runCatching { old.cancel() }
            runCatching { old.close() }
        }
        loadedBackend = null
        loadedPath = null
        loadedLastModified = -1L
        textCache.evictAll()
    }

    private fun ensureBackendLoaded(modelFile: File): NativeBackend {
        val current = loadedBackend
        val modified = modelFile.lastModified()
        if (current != null && loadedPath == modelFile.path && loadedLastModified == modified) {
            return current
        }

        unloadModel()
        val opened = NativeBackend.open(context.applicationInfo.nativeLibraryDir, modelFile.path)
        loadedBackend = opened
        loadedPath = modelFile.path
        loadedLastModified = modified
        return opened
    }

    private fun translateSingle(
        backend: NativeBackend,
        text: String,
        sourceFlores: String,
        targetFlores: String,
    ): String {
        return try {
            backend.translate(text, sourceFlores, targetFlores).text.trim()
        } catch (e: VoxNexusMtException) {
            if (e.status != Status.INPUT_TOO_LONG) throw e
            val sentences = text.split(Regex("(?<=[.!?。！？…])\\s*"))
                .filter { it.isNotBlank() }
            if (sentences.size <= 1) throw e
            sentences.joinToString(" ") { part ->
                backend.translate(part.trim(), sourceFlores, targetFlores).text.trim()
            }.trim()
        }
    }
}
