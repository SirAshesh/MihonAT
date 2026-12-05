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
) {
    val diskCache = TranslationDiskCache(File(context.cacheDir, "translate_pages"))

    // Limit concurrent OCR/bitmap renders to keep RAM usage predictable on mobile devices.
    private val translationSemaphore = Semaphore(2)

    fun isEnabled(): Boolean = preferences.isConfiguredAndEnabled()

    suspend fun translatePageIfEnabled(
        pageIdentifier: String,
        sourceStream: () -> InputStream,
    ): (() -> InputStream)? {
        if (!isEnabled()) return null

        val sourceLang = preferences.sourceLanguage.get()
        val targetLang = preferences.targetLanguage.get()
        val fontScale = preferences.fontScalePercent.get()
        val maxCacheBytes = preferences.maxCacheSizeMb.get().toLong() * 1024L * 1024L

        val cacheKey = TranslationDiskCache.buildKey(
            pageIdentifier = pageIdentifier,
            sourceLanguage = sourceLang.mlKitCode,
            targetLanguage = targetLang,
            fontScalePercent = fontScale,
        )

        diskCache.get(cacheKey)?.let { cachedFile ->
            return { cachedFile.inputStream() }
        }

        return translationSemaphore.withPermit {
            // Re-check after waiting on semaphore in case another coroutine already translated it.
            diskCache.get(cacheKey)?.let { cachedFile ->
                return@withPermit { cachedFile.inputStream() }
            }

            try {
                translateAndCache(
                    cacheKey = cacheKey,
                    sourceStream = sourceStream,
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
        sourceLang: TranslateSourceLanguage,
        targetLang: String,
        fontScale: Int,
        maxCacheBytes: Long,
    ): (() -> InputStream)? = withContext(Dispatchers.IO) {
        val rawBytes = sourceStream().use { it.readBytes() }
        if (rawBytes.isEmpty()) return@withContext null

        val bitmap = decodeScaledBitmap(rawBytes) ?: return@withContext null
        try {
            val clusters = ocrEngine.recognize(bitmap, sourceLang)
            if (clusters.isEmpty()) return@withContext null

            val translatedTexts = translator.translateAll(
                texts = clusters.map { it.text },
                sourceCode = sourceLang.mlKitCode,
                targetCode = targetLang,
                requireWifi = preferences.requireWifiForModelDownload.get(),
            )

            val renderedClusters = clusters.zip(translatedTexts)
                .mapNotNull { (box, translated) ->
                    val cleaned = translated.trim()
                    if (cleaned.isEmpty() || cleaned.equals(box.text.trim(), ignoreCase = true)) {
                        null
                    } else {
                        TranslatedCluster(box, cleaned)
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
