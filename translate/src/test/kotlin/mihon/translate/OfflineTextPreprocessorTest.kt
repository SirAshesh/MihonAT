package mihon.translate

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class OfflineTextPreprocessorTest {

    @Test
    fun `converts English ALL-CAPS comic text to sentence case while keeping I pronouns`() {
        val input = "HEY! WHAT DO YOU THINK I'M DOING HERE?!"
        val cleaned = OfflineTextPreprocessor.preprocessSource(input, TranslateSourceLanguage.ENGLISH)

        cleaned shouldBe "Hey! What do you think I'm doing here?!"
    }

    @Test
    fun `removes stray spaces inside Japanese OCR text`() {
        val input = "こ ん に ち は ！ 元 気 ？"
        val cleaned = OfflineTextPreprocessor.preprocessSource(input, TranslateSourceLanguage.JAPANESE)

        cleaned shouldBe "こんにちは!元気?"
    }

    @Test
    fun `polishes formal Indonesian ML Kit pronouns into casual dialogue when NATURAL`() {
        val input = "Apakah Anda tahu mengapa saya pergi ?"
        val polished = OfflineTextPreprocessor.postprocessTarget(input, "id", TranslationTone.NATURAL)

        polished shouldBe "Apa kamu tahu kenapa aku pergi?"
    }
}
