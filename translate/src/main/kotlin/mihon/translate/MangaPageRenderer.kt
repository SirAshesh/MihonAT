package mihon.translate

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class TranslatedCluster(
    val box: OcrBox,
    val translatedText: String,
)

/**
 * Expands tight OCR boxes to the enclosing speech bubble where possible and renders crisp,
 * high-contrast translated lettering onto a WebP copy of the page.
 */
object MangaPageRenderer {

    private const val MIN_READABLE_PX = 16f
    private val COMIC_TYPEFACE = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

    fun renderToFile(
        sourceBitmap: Bitmap,
        clusters: List<TranslatedCluster>,
        fontScalePercent: Int,
        outputFile: File,
    ) {
        val mutableBitmap = if (sourceBitmap.isMutable && sourceBitmap.config == Bitmap.Config.ARGB_8888) {
            sourceBitmap
        } else {
            sourceBitmap.copy(Bitmap.Config.ARGB_8888, true)
        }

        try {
            val canvas = Canvas(mutableBitmap)
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = max(1.5f, mutableBitmap.width * 0.002f)
            }
            val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = COMIC_TYPEFACE
            }
            val scaleFactor = (fontScalePercent / 100f).coerceIn(0.6f, 1.8f)

            for (cluster in clusters) {
                if (cluster.translatedText.isBlank()) continue
                drawBubble(canvas, mutableBitmap, cluster, scaleFactor, fillPaint, borderPaint, textPaint)
            }

            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            FileOutputStream(outputFile).use { out ->
                mutableBitmap.compress(format, 92, out)
            }
        } finally {
            if (mutableBitmap !== sourceBitmap) {
                mutableBitmap.recycle()
            }
        }
    }

    private fun drawBubble(
        canvas: Canvas,
        bitmap: Bitmap,
        cluster: TranslatedCluster,
        scaleFactor: Float,
        fillPaint: Paint,
        borderPaint: Paint,
        textPaint: TextPaint,
    ) {
        val rawBox = cluster.box
        val padX = max(8, (rawBox.width * 0.12f).roundToInt())
        val padY = max(8, (rawBox.height * 0.10f).roundToInt())

        val initialRect = Rect(
            (rawBox.left - padX).coerceAtLeast(0),
            (rawBox.top - padY).coerceAtLeast(0),
            (rawBox.right + padX).coerceAtMost(bitmap.width),
            (rawBox.bottom + padY).coerceAtMost(bitmap.height),
        )
        if (initialRect.width() < 12 || initialRect.height() < 12) return

        val bgColor = sampleBackgroundColor(bitmap, initialRect)
        val bgLuma = relativeLuminance(bgColor)
        val isUniformBubble = bgLuma > 0.78f || bgLuma < 0.18f

        val bubbleRect = if (isUniformBubble) {
            expandToBubbleInterior(bitmap, initialRect, bgLuma)
        } else {
            initialRect
        }

        // Prevent vertical-Japanese narrow boxes from squeezing horizontal Indonesian/English text
        val minReadableWidth = (bitmap.width * 0.15f).roundToInt().coerceAtLeast(130)
        val expandedBeyondBubble = bubbleRect.width() < minReadableWidth && rawBox.height > rawBox.width * 1.1f
        val finalRect = if (expandedBeyondBubble) {
            val extraHalf = (minReadableWidth - bubbleRect.width()) / 2
            val newLeft = (bubbleRect.left - extraHalf).coerceIn(4, max(4, bitmap.width - minReadableWidth - 4))
            val newRight = (newLeft + minReadableWidth).coerceAtMost(bitmap.width - 4)
            Rect(newLeft, bubbleRect.top, newRight, bubbleRect.bottom)
        } else {
            bubbleRect
        }

        val boxWidth = finalRect.width()
        val boxHeight = finalRect.height()
        if (boxWidth < 16 || boxHeight < 16) return

        fillPaint.color = bgColor
        val rectF = RectF(finalRect)
        val cornerRadius = min(boxWidth, boxHeight) * 0.18f
        canvas.drawRoundRect(rectF, cornerRadius, cornerRadius, fillPaint)

        val isLightBg = bgLuma > 0.5f
        if (expandedBeyondBubble || !isUniformBubble) {
            borderPaint.color = if (isLightBg) Color.argb(90, 30, 30, 30) else Color.argb(90, 230, 230, 230)
            canvas.drawRoundRect(rectF, cornerRadius, cornerRadius, borderPaint)
        }

        textPaint.color = if (isLightBg) Color.rgb(18, 18, 18) else Color.rgb(245, 245, 245)

        val innerPadX = max(8, (boxWidth * 0.07f).roundToInt())
        val innerPadY = max(6, (boxHeight * 0.06f).roundToInt())
        val textWidth = (boxWidth - innerPadX * 2).coerceAtLeast(16)
        val textHeight = (boxHeight - innerPadY * 2).coerceAtLeast(16)

        val layout = fitTextLayout(
            text = cluster.translatedText,
            paint = textPaint,
            maxWidth = textWidth,
            maxHeight = textHeight,
            imageWidth = bitmap.width,
            scaleFactor = scaleFactor,
        )

        val offsetX = finalRect.left + innerPadX.toFloat()
        val offsetY = finalRect.top + innerPadY + max(0f, (textHeight - layout.height) / 2f)

        canvas.save()
        canvas.translate(offsetX, offsetY)
        layout.draw(canvas)
        canvas.restore()
    }

    /**
     * Probes outward from the tight OCR box along horizontal/vertical scanlines until hitting
     * speech-bubble borders so horizontal translations can use the full interior width.
     */
    private fun expandToBubbleInterior(
        bitmap: Bitmap,
        box: Rect,
        bgLuma: Float,
    ): Rect {
        val maxExpandX = max(box.width() * 2, (bitmap.width * 0.22f).roundToInt())
        val maxExpandY = max(12, (box.height() * 0.25f).roundToInt())
        val midY1 = box.top + box.height() / 3
        val midY2 = box.top + (box.height() * 2) / 3
        val midX = box.centerX().coerceIn(0, bitmap.width - 1)

        var newLeft = box.left
        while (newLeft > max(0, box.left - maxExpandX)) {
            val probeX = newLeft - 2
            if (probeX < 0) break
            if (!isSameTone(bitmap, probeX, midY1, bgLuma) || !isSameTone(bitmap, probeX, midY2, bgLuma)) {
                break
            }
            newLeft -= 2
        }

        var newRight = box.right
        while (newRight < min(bitmap.width, box.right + maxExpandX)) {
            val probeX = newRight + 1
            if (probeX >= bitmap.width) break
            if (!isSameTone(bitmap, probeX, midY1, bgLuma) || !isSameTone(bitmap, probeX, midY2, bgLuma)) {
                break
            }
            newRight += 2
        }

        var newTop = box.top
        while (newTop > max(0, box.top - maxExpandY)) {
            val probeY = newTop - 2
            if (probeY < 0 || !isSameTone(bitmap, midX, probeY, bgLuma)) break
            newTop -= 2
        }

        var newBottom = box.bottom
        while (newBottom < min(bitmap.height, box.bottom + maxExpandY)) {
            val probeY = newBottom + 1
            if (probeY >= bitmap.height || !isSameTone(bitmap, midX, probeY, bgLuma)) break
            newBottom += 2
        }

        return Rect(newLeft, newTop, newRight, newBottom)
    }

    private fun isSameTone(bitmap: Bitmap, x: Int, y: Int, targetLuma: Float): Boolean {
        val pixel = bitmap.getPixel(x.coerceIn(0, bitmap.width - 1), y.coerceIn(0, bitmap.height - 1))
        return abs(relativeLuminance(pixel) - targetLuma) < 0.16f
    }

    private fun fitTextLayout(
        text: String,
        paint: TextPaint,
        maxWidth: Int,
        maxHeight: Int,
        imageWidth: Int,
        scaleFactor: Float,
    ): StaticLayout {
        val preferredMin = (imageWidth * 0.017f).coerceIn(MIN_READABLE_PX, 28f) * scaleFactor
        val preferredMax = (imageWidth * 0.044f).coerceIn(36f, 68f) * scaleFactor

        var low = preferredMin
        var high = max(preferredMin + 2f, preferredMax)
        var bestSize = low

        paint.textSize = low
        val minCheck = buildStaticLayout(text, paint, maxWidth)
        if (minCheck.height > maxHeight) {
            // Step down slightly only when text cannot fit at preferredMin
            low = 13f * scaleFactor.coerceAtMost(1.1f)
            high = preferredMin
            bestSize = low
        }

        repeat(9) {
            val mid = (low + high) / 2f
            paint.textSize = mid
            val candidate = buildStaticLayout(text, paint, maxWidth)
            if (candidate.height <= maxHeight && candidate.lineCount <= 12) {
                bestSize = mid
                low = mid
            } else {
                high = mid
            }
        }

        paint.textSize = bestSize
        return buildStaticLayout(text, paint, maxWidth)
    }

    private fun buildStaticLayout(text: String, paint: TextPaint, width: Int): StaticLayout {
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setIncludePad(false)
            .setLineSpacing(0f, 1.08f)
            .build()
    }

    private fun sampleBackgroundColor(bitmap: Bitmap, rect: Rect): Int {
        val samples = ArrayList<Int>(20)
        val stepX = max(1, rect.width() / 4)
        val stepY = max(1, rect.height() / 4)
        val maxX = bitmap.width - 1
        val maxY = bitmap.height - 1

        var x = rect.left
        while (x <= rect.right) {
            samples.add(bitmap.getPixel(x.coerceIn(0, maxX), rect.top.coerceIn(0, maxY)))
            samples.add(bitmap.getPixel(x.coerceIn(0, maxX), rect.bottom.coerceIn(0, maxY)))
            x += stepX
        }
        var y = rect.top
        while (y <= rect.bottom) {
            samples.add(bitmap.getPixel(rect.left.coerceIn(0, maxX), y.coerceIn(0, maxY)))
            samples.add(bitmap.getPixel(rect.right.coerceIn(0, maxX), y.coerceIn(0, maxY)))
            y += stepY
        }

        if (samples.isEmpty()) return Color.WHITE
        val sortedByLuma = samples.sortedBy { relativeLuminance(it) }
        val medianColor = sortedByLuma[sortedByLuma.size / 2]

        val luma = relativeLuminance(medianColor)
        return when {
            luma > 0.82f -> Color.WHITE
            luma < 0.14f -> Color.rgb(20, 20, 20)
            else -> medianColor
        }
    }

    private fun relativeLuminance(color: Int): Float {
        val r = Color.red(color) / 255f
        val g = Color.green(color) / 255f
        val b = Color.blue(color) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }
}
