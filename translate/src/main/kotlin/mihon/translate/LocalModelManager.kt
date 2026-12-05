package mihon.translate

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import eu.kanade.tachiyomi.network.NetworkHelper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

@Serializable
data class LocalModelMetadata(
    val id: String,
    val displayName: String,
    val fileName: String,
    val sizeBytes: Long,
)

sealed interface LocalModelStatus {
    data object NotInstalled : LocalModelStatus
    data class Downloading(val downloadedBytes: Long, val totalBytes: Long) : LocalModelStatus
    data object Importing : LocalModelStatus
    data class Installed(val metadata: LocalModelMetadata, val file: File) : LocalModelStatus
    data class Error(val message: String, val previous: LocalModelMetadata? = null) : LocalModelStatus
}

@Inject
@SingleIn(AppScope::class)
class LocalModelManager(
    private val context: Context,
    networkHelper: NetworkHelper,
) {
    private val modelsDir = File(context.noBackupFilesDir, "translate_models")
    private val metadataFile = File(modelsDir, "voxnexus_model.json")
    private val json = Json { ignoreUnknownKeys = true }

    private val downloadClient = networkHelper.client.newBuilder()
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.MINUTES)
        .build()

    private val _status = MutableStateFlow(loadInstalledStatus())
    val status: StateFlow<LocalModelStatus> = _status.asStateFlow()

    fun currentModelFile(): File? {
        val current = _status.value
        return when (current) {
            is LocalModelStatus.Installed -> current.file.takeIf { it.isFile && it.length() > 0L }
            else -> readMetadataAndFile()?.second
        }
    }

    fun refresh() {
        _status.value = loadInstalledStatus()
    }

    suspend fun downloadVoxNexusFromHuggingFace(hfToken: String): Result<File> = withContext(Dispatchers.IO) {
        val previous = readMetadataAndFile()?.first
        try {
            modelsDir.mkdirs()
            val requestBuilder = Request.Builder().url(VOXNEXUS_GGUF_URL)
            val cleanToken = hfToken.trim()
            if (cleanToken.isNotEmpty()) {
                requestBuilder.header("Authorization", "Bearer $cleanToken")
            }

            downloadClient.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    val msg = when (response.code) {
                        401, 403 ->
                            "Akses ditolak (HTTP ${response.code}). Buka halaman Hugging Face VoxNexus-MT-0.6B-GGUF " +
                                "untuk menyetujui lisensi dan masukkan HF Token, atau gunakan Import .gguf."
                        else -> "HTTP ${response.code}: ${response.message}"
                    }
                    throw IOException(msg)
                }

                val body = response.body
                val totalBytes = body.contentLength()
                val tempFile = File(modelsDir, "$TARGET_GGUF_FILENAME.part")
                val targetFile = File(modelsDir, TARGET_GGUF_FILENAME)
                var downloaded = 0L

                body.byteStream().use { input ->
                    val magic = ByteArray(4)
                    val firstRead = readExact(input, magic)
                    if (firstRead != 4 || String(magic, Charsets.US_ASCII) != "GGUF") {
                        throw IOException(
                            "File yang diunduh bukan GGUF yang valid (kemungkinan butuh HF Token / persetujuan lisensi).",
                        )
                    }
                    tempFile.outputStream().use { out ->
                        out.write(magic, 0, 4)
                        downloaded = 4L
                        _status.value = LocalModelStatus.Downloading(downloaded, totalBytes)

                        val buffer = ByteArray(64 * 1024)
                        var lastEmit = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            out.write(buffer, 0, read)
                            downloaded += read
                            if (downloaded - lastEmit >= 256 * 1024L || downloaded == totalBytes) {
                                lastEmit = downloaded
                                _status.value = LocalModelStatus.Downloading(downloaded, totalBytes)
                            }
                        }
                    }
                }

                if (targetFile.exists()) {
                    targetFile.delete()
                }
                if (!tempFile.renameTo(targetFile)) {
                    tempFile.copyTo(targetFile, overwrite = true)
                    tempFile.delete()
                }

                val meta = LocalModelMetadata(
                    id = VOXNEXUS_REPO_ID,
                    displayName = "VoxNexus-MT-0.6B (Q4_0)",
                    fileName = VOXNEXUS_GGUF_NAME,
                    sizeBytes = targetFile.length(),
                )
                metadataFile.writeText(json.encodeToString(LocalModelMetadata.serializer(), meta))
                _status.value = LocalModelStatus.Installed(meta, targetFile)
                Result.success(targetFile)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            _status.value = LocalModelStatus.Error(t.localizedMessage ?: "Download gagal", previous)
            Result.failure(t)
        }
    }

    suspend fun importLocalGguf(uri: Uri): Result<File> = withContext(Dispatchers.IO) {
        val previous = readMetadataAndFile()?.first
        try {
            _status.value = LocalModelStatus.Importing
            val resolver = context.contentResolver
            var displayName = VOXNEXUS_GGUF_NAME
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                }
            }

            modelsDir.mkdirs()
            val tempFile = File(modelsDir, "$TARGET_GGUF_FILENAME.part")
            val targetFile = File(modelsDir, TARGET_GGUF_FILENAME)

            val input = resolver.openInputStream(uri) ?: throw IOException("Tidak bisa membuka file yang dipilih")
            input.use { stream ->
                val magic = ByteArray(4)
                if (readExact(stream, magic) != 4 || String(magic, Charsets.US_ASCII) != "GGUF") {
                    throw IOException("File bukan format GGUF yang valid")
                }
                tempFile.outputStream().use { out ->
                    out.write(magic, 0, 4)
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = stream.read(buffer)
                        if (read < 0) break
                        out.write(buffer, 0, read)
                    }
                }
            }

            if (targetFile.exists()) {
                targetFile.delete()
            }
            if (!tempFile.renameTo(targetFile)) {
                tempFile.copyTo(targetFile, overwrite = true)
                tempFile.delete()
            }

            val meta = LocalModelMetadata(
                id = "local-import",
                displayName = displayName,
                fileName = displayName,
                sizeBytes = targetFile.length(),
            )
            metadataFile.writeText(json.encodeToString(LocalModelMetadata.serializer(), meta))
            _status.value = LocalModelStatus.Installed(meta, targetFile)
            Result.success(targetFile)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            _status.value = LocalModelStatus.Error(t.localizedMessage ?: "Import gagal", previous)
            Result.failure(t)
        }
    }

    fun deleteInstalledModel() {
        File(modelsDir, TARGET_GGUF_FILENAME).delete()
        File(modelsDir, "$TARGET_GGUF_FILENAME.part").delete()
        metadataFile.delete()
        _status.value = LocalModelStatus.NotInstalled
    }

    private fun loadInstalledStatus(): LocalModelStatus {
        val pair = readMetadataAndFile() ?: return LocalModelStatus.NotInstalled
        return LocalModelStatus.Installed(pair.first, pair.second)
    }

    private fun readMetadataAndFile(): Pair<LocalModelMetadata, File>? {
        val target = File(modelsDir, TARGET_GGUF_FILENAME)
        if (!target.isFile || target.length() <= 4L || !metadataFile.isFile) return null
        val meta = runCatching {
            json.decodeFromString(LocalModelMetadata.serializer(), metadataFile.readText())
        }.getOrNull() ?: return null
        return meta to target
    }

    private fun readExact(stream: java.io.InputStream, buffer: ByteArray): Int {
        var total = 0
        while (total < buffer.size) {
            val read = stream.read(buffer, total, buffer.size - total)
            if (read < 0) break
            total += read
        }
        return total
    }

    companion object {
        const val VOXNEXUS_REPO_ID = "voxnexusai/VoxNexus-MT-0.6B-GGUF"
        const val VOXNEXUS_PAGE_URL = "https://huggingface.co/voxnexusai/VoxNexus-MT-0.6B-GGUF"
        const val VOXNEXUS_GGUF_NAME = "VoxNexus-MT-0.6B-Q4_0.gguf"
        const val VOXNEXUS_GGUF_URL =
            "https://huggingface.co/voxnexusai/VoxNexus-MT-0.6B-GGUF/resolve/main/$VOXNEXUS_GGUF_NAME"
        private const val TARGET_GGUF_FILENAME = "voxnexus_mt_active.gguf"
    }
}
