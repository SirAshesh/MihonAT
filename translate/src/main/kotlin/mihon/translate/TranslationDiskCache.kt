package mihon.translate

import java.io.File
import java.security.MessageDigest

/**
 * Bounded LRU disk cache for translated page images.
 */
class TranslationDiskCache(
    private val cacheDir: File,
) {
    private val lock = Any()

    init {
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
    }

    fun get(key: String): File? = synchronized(lock) {
        val file = File(cacheDir, "$key.webp")
        if (!file.exists() || file.length() <= 0L) return null
        file.setLastModified(System.currentTimeMillis())
        file
    }

    fun put(key: String, maxBytes: Long, writeTo: (File) -> Unit): File = synchronized(lock) {
        if (!cacheDir.exists()) {
            cacheDir.mkdirs()
        }
        val target = File(cacheDir, "$key.webp")
        val temp = File(cacheDir, "$key.tmp")
        try {
            writeTo(temp)
            if (target.exists()) {
                target.delete()
            }
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            target.setLastModified(System.currentTimeMillis())
            trimToSizeLocked(maxBytes)
            target
        } catch (t: Throwable) {
            temp.delete()
            throw t
        }
    }

    fun totalSizeBytes(): Long = synchronized(lock) {
        cacheDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".webp") }
            ?.sumOf { it.length() }
            ?: 0L
    }

    fun clear() = synchronized(lock) {
        cacheDir.listFiles()?.forEach { it.delete() }
    }

    private fun trimToSizeLocked(maxBytes: Long) {
        if (maxBytes <= 0L) {
            clear()
            return
        }
        val files = cacheDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".webp") }
            ?.sortedBy { it.lastModified() }
            ?: return

        var total = files.sumOf { it.length() }
        for (file in files) {
            if (total <= maxBytes) break
            val size = file.length()
            if (file.delete()) {
                total -= size
            }
        }
    }

    companion object {
        private const val RENDER_VERSION = "v3"

        fun buildKey(
            pageIdentifier: String,
            sourceLanguage: String,
            targetLanguage: String,
            fontScalePercent: Int,
            engineSignature: String = "mlkit",
        ): String {
            val raw = listOf(
                RENDER_VERSION,
                pageIdentifier,
                engineSignature,
                sourceLanguage,
                targetLanguage,
                fontScalePercent,
            ).joinToString("|")
            val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
