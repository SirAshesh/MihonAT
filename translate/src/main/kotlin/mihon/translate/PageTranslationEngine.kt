package mihon.translate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import logcat.LogPriority
import tachiyomi.core.common.util.system.logcat
import java.io.File
import java.io.InputStream
import kotlin.math.max

@Inject
@SingleIn(AppScope::class)
class PageTranslationEngine(
    context: Context,
    val preferences: TranslatePreferences,
    private val ocrEngine: MlKitOcrEngine,
    private val translator: MlKitTranslator,
    private val llmClient: LlmTranslationClient,
    private val voxNexusTranslator: VoxNexusLocalTranslator,
) {
    val diskCache = TranslationDiskCache(File(context.cacheDir, "translate_pages"))

    // Limit concurrent OCR/bitmap renders to keep RAM usage predictable on mobile devices.
    private val translationSemaphore = Semaphore(2)

    fun isEnabled(): Boolean {
        if (!preferences.isConfiguredAndEnabled()) return false
        if (preferences.engineMode.get() == TranslateEngineMode.LOCAL_VOXNEXUS) {
            return voxNexusTranslator.isModelReady()
        }
        return true
    }

    suspend fun translatePageIfEnabled(
        pageIdentifier: String,
        sourceStream: () -> InputStream,
    ): (() -> InputStream)? {
        if (!isEnabled()) return null

        val engineMode = preferences.engineMode.get()
        val sourceLang = preferences.sourceLanguage.get()
        val targetLang = preferences.targetLanguage.get()
        val fontScale = preferences.fontScalePercent.get()
        val maxCacheBytes = preferences.maxCacheSizeMb.get().toLong() * 1024L * 1024L
        val engineSig = when (engineMode) {
            TranslateEngineMode.ML_KIT_OFFLINE -> "mlkit:${preferences.translationTone.get().name}"
            TranslateEngineMode.LOCAL_VOXNEXUS -> "voxnexus:${preferences.translationTone.get().name}"
            TranslateEngineMode.LLM_TEXT, TranslateEngineMode.LLM_VISION ->
                "${engineMode.name}:${preferences.llmModel.get().trim()}:${preferences.translationTone.get().name}"
        }

        val cacheKey = TranslationDiskCache.buildKey(
            pageIdentifier = pageIdentifier,
            sourceLanguage = sourceLang.mlKitCode,
            targetLanguage = targetLang,
            fontScalePercent = fontScale,
            engineSignature = engineSig,
        )

        diskCache.get(cacheKey)?.let { cachedFile ->
            return { cachedFile.inputStream() }
        }

        return translationSemaphore.withPermit {
            diskCache.get(cacheKey)?.let { cachedFile ->
                return@withPermit { cachedFile.inputStream() }
            }

            try {
                translateAndCache(
                    cacheKey = cacheKey,
                    sourceStream = sourceStream,
                    engineMode = engineMode,
                    sourceLang = sourceLang,
                    targetLang = targetLang,
                    fontScale = fontScale,
                    maxCacheBytes = maxCacheBytes,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                logcat(LogPriority.WARN, t) { "Auto-translate failed for $pageIdentifier; falling back to original" }
                null
            }
        }
    }

    private suspend fun translateAndCache(
        cacheKey: String,
        sourceStream: () -> InputStream,
        engineMode: TranslateEngineMode,
        sourceLang: TranslateSourceLanguage,
        targetLang: String,
        fontScale: Int,
        maxCacheBytes: Long,
    ): (() -> InputStream)? = withContext(Dispatchers.IO) {
        val rawBytes = sourceStream().use { it.readBytes() }
        if (rawBytes.isEmpty()) return@withContext null

        val bitmap = decodeScaledBitmap(rawBytes) ?: return@withContext null
        try {
            val targetName = preferences.targetLanguageDisplayName(targetLang)
            val renderedClusters = when (engineMode) {
                TranslateEngineMode.LLM_VISION -> {
                    llmClient.translatePageWithVision(bitmap, sourceLang, targetName)
                }
                TranslateEngineMode.LLM_TEXT -> {
                    val clusters = ocrEngine.recognize(bitmap, sourceLang)
                    if (clusters.isEmpty()) {
                        emptyList()
                    } else {
                        llmClient.translateTextBatch(clusters, sourceLang, targetName)
                    }
                }
                TranslateEngineMode.LOCAL_VOXNEXUS -> {
                    translateWithVoxNexus(bitmap, sourceLang, targetLang)
                }
                TranslateEngineMode.ML_KIT_OFFLINE -> {
                    translateWithMlKit(bitmap, sourceLang, targetLang)
                }
            }

            if (renderedClusters.isEmpty()) return@withContext null

            val cachedFile = diskCache.put(cacheKey, maxCacheBytes) { outFile ->
                MangaPageRenderer.renderToFile(
                    sourceBitmap = bitmap,
                    clusters = renderedClusters,
                    fontScalePercent = fontScale,
                    outputFile = outFile,
                )
            }
            return@withContext { cachedFile.inputStream() }
        } finally {
            bitmap.recycle()
        }
    }

    private suspend fun translateWithVoxNexus(
        bitmap: Bitmap,
        sourceLang: TranslateSourceLanguage,
        targetLang: String,
    ): List<TranslatedCluster> {
        val clusters = ocrEngine.recognize(bitmap, sourceLang)
        if (clusters.isEmpty()) return emptyList()

        val tone = preferences.translationTone.get()
        val preparedInputs = clusters.map { cluster ->
            OfflineTextPreprocessor.preprocessSource(cluster.text, sourceLang)
        }

        val translatedTexts = voxNexusTranslator.translateAll(
            texts = preparedInputs,
            sourceCode = sourceLang.mlKitCode,
            targetCode = targetLang,
        )

        return clusters.zip(translatedTexts)
            .mapNotNull { (box, translated) ->
                val polished = OfflineTextPreprocessor.postprocessTarget(translated, targetLang, tone)
                if (polished.isEmpty() || polished.equals(box.text.trim(), ignoreCase = true)) {
                    null
                } else {
                    TranslatedCluster(box, polished)
                }
            }
    }

    private suspend fun translateWithMlKit(
        bitmap: Bitmap,
        sourceLang: TranslateSourceLanguage,
        targetLang: String,
    ): List<TranslatedCluster> {
        val clusters = ocrEngine.recognize(bitmap, sourceLang)
        if (clusters.isEmpty()) return emptyList()

        val tone = preferences.translationTone.get()
        val preparedInputs = clusters.map { cluster ->
            OfflineTextPreprocessor.preprocessSource(cluster.text, sourceLang)
        }

        val translatedTexts = translator.translateAll(
            texts = preparedInputs,
            sourceCode = sourceLang.mlKitCode,
            targetCode = targetLang,
            requireWifi = preferences.requireWifiForModelDownload.get(),
        )

        return clusters.zip(translatedTexts)
            .mapNotNull { (box, translated) ->
                val polished = OfflineTextPreprocessor.postprocessTarget(translated, targetLang, tone)
                if (polished.isEmpty() || polished.equals(box.text.trim(), ignoreCase = true)) {
                    null
                } else {
                    TranslatedCluster(box, polished)
                }
            }
    }

    private fun decodeScaledBitmap(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        val maxDim = max(bounds.outWidth, bounds.outHeight)
        while (maxDim / sampleSize > MAX_DECODE_DIMENSION_PX) {
            sampleSize *= 2
        }

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    }

    companion object {
        private const val MAX_DECODE_DIMENSION_PX = 4096
    }
}
