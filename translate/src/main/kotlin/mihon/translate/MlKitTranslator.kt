package mihon.translate

import android.util.LruCache
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Inject
@SingleIn(AppScope::class)
class MlKitTranslator(
    private val modelManager: TranslateModelManager,
) {
    private val clientMutex = Mutex()
    private val translators = HashMap<Pair<String, String>, Translator>()
    private val textCache = LruCache<String, String>(512)

    suspend fun translateAll(
        texts: List<String>,
        sourceCode: String,
        targetCode: String,
        requireWifi: Boolean,
    ): List<String> = withContext(Dispatchers.IO) {
        if (texts.isEmpty() || sourceCode == targetCode) return@withContext texts

        val translator = getOrCreateTranslator(sourceCode, targetCode, requireWifi)
        texts.map { sourceText ->
            val cacheKey = "$sourceCode|$targetCode|$sourceText"
            textCache.get(cacheKey) ?: run {
                val translated = translator.translate(sourceText).await().trim()
                if (translated.isNotEmpty()) {
                    textCache.put(cacheKey, translated)
                }
                translated.ifEmpty { sourceText }
            }
        }
    }

    private suspend fun getOrCreateTranslator(
        sourceCode: String,
        targetCode: String,
        requireWifi: Boolean,
    ): Translator = clientMutex.withLock {
        val key = sourceCode to targetCode
        val existing = translators[key]
        if (existing != null) {
            // Ensure models are still available locally
            val conditions = DownloadConditions.Builder().apply {
                if (requireWifi) requireWifi()
            }.build()
            existing.downloadModelIfNeeded(conditions).await()
            return@withLock existing
        }

        val options = TranslatorOptions.Builder()
            .setSourceLanguage(sourceCode)
            .setTargetLanguage(targetCode)
            .build()
        val translator = Translation.getClient(options)
        val conditions = DownloadConditions.Builder().apply {
            if (requireWifi) requireWifi()
        }.build()
        translator.downloadModelIfNeeded(conditions).await()
        modelManager.refreshDownloadedModels()
        translators[key] = translator
        translator
    }
}
