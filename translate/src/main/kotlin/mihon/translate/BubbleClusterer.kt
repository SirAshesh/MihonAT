package mihon.translate

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

data class OcrBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val text: String,
    val subBoxes: List<OcrBox> = emptyList(),
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
}

/**
 * Merges nearby OCR blocks/lines belonging to the same speech bubble so multi-line dialogue is
 * translated as a coherent sentence instead of isolated line fragments.
 */
object BubbleClusterer {

    private const val MIN_DIMENSION_PX = 8
    private val PUNCTUATION_ONLY_REGEX = Regex("^[\\p{P}\\p{S}\\s]+$")

    fun cluster(
        boxes: List<OcrBox>,
        isVerticalMangaHint: Boolean = false,
    ): List<OcrBox> {
        val valid = boxes.filter { box ->
            val trimmed = box.text.trim()
            trimmed.isNotEmpty() &&
                box.width >= MIN_DIMENSION_PX &&
                box.height >= MIN_DIMENSION_PX &&
                !PUNCTUATION_ONLY_REGEX.matches(trimmed)
        }
        if (valid.isEmpty()) return emptyList()

        val minSizes = valid.map { min(it.width, it.height) }.sorted()
        val medianCharSize = minSizes[minSizes.size / 2].coerceAtLeast(12)
        val gapThreshold = (medianCharSize * 1.15f).toInt().coerceIn(12, 72)

        val visited = BooleanArray(valid.size)
        val clusters = ArrayList<OcrBox>()

        for (i in valid.indices) {
            if (visited[i]) continue
            visited[i] = true

            val group = ArrayList<OcrBox>()
            val queue = ArrayDeque<Int>()
            queue.add(i)

            while (queue.isNotEmpty()) {
                val currIdx = queue.removeFirst()
                val curr = valid[currIdx]
                group.add(curr)

                for (j in valid.indices) {
                    if (visited[j]) continue
                    if (isAdjacent(curr, valid[j], gapThreshold)) {
                        visited[j] = true
                        queue.add(j)
                    }
                }
            }

            clusters.add(mergeGroup(group, isVerticalMangaHint))
        }

        return clusters.sortedWith(compareBy({ it.top }, { it.left }))
    }

    private fun isAdjacent(a: OcrBox, b: OcrBox, gap: Int): Boolean {
        val horizontalOverlap = min(a.right + gap, b.right) >= max(a.left - gap, b.left)
        val verticalOverlap = min(a.bottom + gap, b.bottom) >= max(a.top - gap, b.top)
        return horizontalOverlap && verticalOverlap
    }

    private fun mergeGroup(group: List<OcrBox>, isVerticalMangaHint: Boolean): OcrBox {
        if (group.size == 1) {
            val single = group.first()
            return single.copy(text = normalizeWhitespace(single.text))
        }

        val left = group.minOf { it.left }
        val top = group.minOf { it.top }
        val right = group.maxOf { it.right }
        val bottom = group.maxOf { it.bottom }

        val verticalLineCount = group.count { it.height > it.width * 1.2f }
        val useVerticalOrder = isVerticalMangaHint && verticalLineCount >= group.size / 2

        val ordered = if (useVerticalOrder) {
            group.sortedWith { a, b ->
                val dx = b.centerX - a.centerX
                if (abs(dx) > max(a.width, b.width) * 0.4f) {
                    dx.compareTo(0f)
                } else {
                    a.centerY.compareTo(b.centerY)
                }
            }
        } else {
            group.sortedWith { a, b ->
                val dy = a.centerY - b.centerY
                if (abs(dy) > max(a.height, b.height) * 0.4f) {
                    dy.compareTo(0f)
                } else {
                    a.centerX.compareTo(b.centerX)
                }
            }
        }

        val separator = if (useVerticalOrder) "" else " "
        val joined = ordered.joinToString(separator) { normalizeWhitespace(it.text) }
        return OcrBox(left, top, right, bottom, normalizeWhitespace(joined), subBoxes = ordered)
    }

    private fun normalizeWhitespace(text: String): String {
        return text.replace(Regex("\\s+"), " ").trim()
    }
}
