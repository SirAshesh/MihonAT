package mihon.translate

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class BubbleClustererTest {

    @Test
    fun `merges adjacent horizontal lines in same bubble`() {
        val boxes = listOf(
            OcrBox(100, 100, 220, 130, "Hello"),
            OcrBox(105, 136, 215, 166, "world!"),
            OcrBox(500, 500, 620, 535, "Separate"),
        )

        val clusters = BubbleClusterer.cluster(boxes, isVerticalMangaHint = false)

        clusters shouldHaveSize 2
        clusters[0].text shouldBe "Hello world!"
        clusters[0].left shouldBe 100
        clusters[0].bottom shouldBe 166
        clusters[1].text shouldBe "Separate"
    }

    @Test
    fun `orders vertical Japanese columns right to left`() {
        val boxes = listOf(
            OcrBox(120, 100, 150, 240, "世界"),
            OcrBox(160, 100, 190, 240, "こんにちは"),
        )

        val clusters = BubbleClusterer.cluster(boxes, isVerticalMangaHint = true)

        clusters shouldHaveSize 1
        clusters[0].text shouldBe "こんにちは世界"
    }

    @Test
    fun `filters punctuation-only and tiny noise boxes`() {
        val boxes = listOf(
            OcrBox(10, 10, 14, 14, "a"),
            OcrBox(50, 50, 120, 90, "?!?"),
            OcrBox(100, 100, 220, 140, "Real text"),
        )

        val clusters = BubbleClusterer.cluster(boxes)

        clusters shouldHaveSize 1
        clusters[0].text shouldBe "Real text"
    }
}
