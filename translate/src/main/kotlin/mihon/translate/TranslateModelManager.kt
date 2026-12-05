package mihon.translate

import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateRemoteModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

@Inject
@SingleIn(AppScope::class)
class TranslateModelManager {

    private val modelManager = RemoteModelManager.getInstance()

    private val _downloadedModels = MutableStateFlow<Set<String>>(emptySet())
    val downloadedModels: StateFlow<Set<String>> = _downloadedModels.asStateFlow()

    private val _downloadingModels = MutableStateFlow<Set<String>>(emptySet())
    val downloadingModels: StateFlow<Set<String>> = _downloadingModels.asStateFlow()

    suspend fun refreshDownloadedModels(): Set<String> = withContext(Dispatchers.IO) {
        val models = modelManager.getDownloadedModels(TranslateRemoteModel::class.java).await()
        val codes = models.map { it.language }.toSet()
        _downloadedModels.value = codes
        codes
    }

    suspend fun downloadModel(languageCode: String, requireWifi: Boolean) {
        if (languageCode.isBlank()) return
        _downloadingModels.value += languageCode
        try {
            withContext(Dispatchers.IO) {
                val model = TranslateRemoteModel.Builder(languageCode).build()
                val conditions = DownloadConditions.Builder().apply {
                    if (requireWifi) {
                        requireWifi()
                    }
                }.build()
                modelManager.download(model, conditions).await()
            }
            refreshDownloadedModels()
        } finally {
            _downloadingModels.value -= languageCode
        }
    }

    suspend fun deleteModel(languageCode: String) {
        if (languageCode.isBlank()) return
        withContext(Dispatchers.IO) {
            val model = TranslateRemoteModel.Builder(languageCode).build()
            modelManager.deleteDownloadedModel(model).await()
        }
        refreshDownloadedModels()
    }
}
