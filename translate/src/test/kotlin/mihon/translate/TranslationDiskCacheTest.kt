package mihon.translate

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class TranslationDiskCacheTest {

    @TempDir
    lateinit var tempDir: File

    @Test
    fun `buildKey varies by language and font scale`() {
        val k1 = TranslationDiskCache.buildKey("manga1/ch1/0", "ja", "id", 100)
        val k2 = TranslationDiskCache.buildKey("manga1/ch1/0", "ja", "en", 100)
        val k3 = TranslationDiskCache.buildKey("manga1/ch1/0", "ja", "id", 120)

        k1 shouldNotBe k2
        k1 shouldNotBe k3
    }

    @Test
    fun `evicts oldest entries when exceeding maxBytes`() {
        val cache = TranslationDiskCache(tempDir)

        val first = cache.put("first", maxBytes = 15L) { file ->
            file.writeBytes(ByteArray(10) { 1 })
        }
        first.setLastModified(1_000L)

        cache.put("second", maxBytes = 15L) { file ->
            file.writeBytes(ByteArray(10) { 2 })
        }

        cache.get("first").shouldBeNull()
        cache.get("second").shouldNotBeNull()
        cache.totalSizeBytes() shouldBe 10L
    }
}
