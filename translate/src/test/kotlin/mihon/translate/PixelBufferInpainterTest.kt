package mihon.translate

import io.kotest.matchers.floats.shouldBeGreaterThan
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PixelBufferInpainterTest {

    @Test
    fun `removes dark text inside white bubble while preserving outer black bubble border`() {
        val w = 100
        val h = 100
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        val pixels = IntArray(w * h) { white }

        // Outer speech bubble border at x=10, x=90, y=10, y=90
        for (i in 10..90) {
            pixels[10 * w + i] = black
            pixels[90 * w + i] = black
            pixels[i * w + 10] = black
            pixels[i * w + 90] = black
        }

        // Dark source text glyphs inside the bubble (x=35..65, y=35..65)
        for (y in 40..60) {
            for (x in 45..55) {
                pixels[y * w + x] = black
            }
        }

        val cluster = TranslatedCluster(
            box = OcrBox(35, 35, 65, 65, "src"),
            translatedText = "Halo!",
        )

        val result = PixelBufferInpainter.inpaintBubble(pixels, w, h, cluster)

        result?.isLightBackground shouldBe true
        // Source ink center should be erased to white
        pixels[50 * w + 50] shouldBe white
        // Bubble border should remain untouched
        pixels[10 * w + 50] shouldBe black
        pixels[50 * w + 10] shouldBe black
        // Expanded interior width should be wider than the raw 30px box
        result!!.typesetRect.width shouldBeGreaterThan 60
    }

    @Test
    fun `reconstructs gradient background smoothly via diffusion inpaint`() {
        val w = 80
        val h = 80
        val pixels = IntArray(w * h)
        for (y in 0 until h) {
            val gray = (y * 255 / (h - 1)).coerceIn(0, 255)
            val color = (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
            for (x in 0 until w) {
                pixels[y * w + x] = color
            }
        }

        // Place white text stroke on top of the mid-gray gradient (y=36..44)
        val brightText = 0xFFFFFFFF.toInt()
        for (y in 38..42) {
            for (x in 30..50) {
                pixels[y * w + x] = brightText
            }
        }

        val cluster = TranslatedCluster(
            box = OcrBox(25, 32, 55, 48, "SFX"),
            translatedText = "Duar!",
        )

        val result = PixelBufferInpainter.inpaintBubble(pixels, w, h, cluster)

        result?.needsTextOutline shouldBe true
        // Reconstructed center at y=40 (~50% luma) should be near mid-gray, no longer pure white 255
        val centerRed = (pixels[40 * w + 40] ushr 16) and 0xFF
        centerRed.toFloat() shouldBeGreaterThan 80f
        (centerRed < 180) shouldBe true
    }
}
