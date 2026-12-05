package mihon.translate

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.maps.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class LlmResponseParserTest {

    @Test
    fun `parses markdown fenced vision json and scales normalized coordinates`() {
        val raw =
            """
            ```json
            [
              {"box_2d": [100, 200, 300, 500], "text": "Hei, mau ke mana?"},
              {"box_2d": [500, 600, 650, 900], "text": "   "}
            ]
            ```
            """.trimIndent()

        val result = LlmResponseParser.parseVisionBubbles(raw, imageWidth = 1000, imageHeight = 2000)

        result shouldHaveSize 1
        result[0].box.left shouldBe 200
        result[0].box.top shouldBe 200
        result[0].box.right shouldBe 500
        result[0].box.bottom shouldBe 600
        result[0].translatedText shouldBe "Hei, mau ke mana?"
    }

    @Test
    fun `parses wrapped object text batch response`() {
        val raw = """{"translations": [{"id": 0, "text": "Serius?!"}, {"id": 1, "text": "Tentu saja!"}]}"""

        val result = LlmResponseParser.parseTextBatch(raw)

        result shouldContainExactly mapOf(
            0 to "Serius?!",
            1 to "Tentu saja!",
        )
    }
}
