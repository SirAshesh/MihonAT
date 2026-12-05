package mihon.translate

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class TranslatedCluster(
    val box: OcrBox,
    val translatedText: String,
)

/**
 * Renders translated text over detected speech bubbles onto a mutable bitmap and encodes it as WebP.
 */
object MangaPageRenderer {

    private const val MIN_TEXT_SIZE_PX = 10f
    private const val MAX_TEXT_SIZE_PX = 48f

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
            val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
            val scaleFactor = (fontScalePercent / 100f).coerceIn(0.6f, 1.8f)

            for (cluster in clusters) {
                if (cluster.translatedText.isBlank()) continue
                drawBubble(canvas, mutableBitmap, cluster, scaleFactor, fillPaint, textPaint)
            }

            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            FileOutputStream(outputFile).use { out ->
                mutableBitmap.compress(format, 90, out)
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
        textPaint: TextPaint,
    ) {
        val box = cluster.box
        val padX = max(4, (box.width * 0.08f).roundToInt())
        val padY = max(4, (box.height * 0.08f).roundToInt())

        val drawLeft = (box.left - padX).coerceAtLeast(0).toFloat()
        val drawTop = (box.top - padY).coerceAtLeast(0).toFloat()
        val drawRight = (box.right + padX).coerceAtMost(bitmap.width).toFloat()
        val drawBottom = (box.bottom + padY).coerceAtMost(bitmap.height).toFloat()

        val boxWidth = (drawRight - drawLeft).toInt()
        val boxHeight = (drawBottom - drawTop).toInt()
        if (boxWidth < 12 || boxHeight < 12) return

        val bgColor =
            sampleBackgroundColor(bitmap, drawLeft.toInt(), drawTop.toInt(), drawRight.toInt(), drawBottom.toInt())
        fillPaint.color = bgColor
        val cornerRadius = min(boxWidth, boxHeight) * 0.14f
        canvas.drawRoundRect(RectF(drawLeft, drawTop, drawRight, drawBottom), cornerRadius, cornerRadius, fillPaint)

        val isLightBg = relativeLuminance(bgColor) > 0.5f
        textPaint.color = if (isLightBg) Color.rgb(18, 18, 18) else Color.rgb(245, 245, 245)

        val innerPadding = max(4, (min(boxWidth, boxHeight) * 0.06f).roundToInt())
        val textWidth = (boxWidth - innerPadding * 2).coerceAtLeast(8)
        val textHeight = (boxHeight - innerPadding * 2).coerceAtLeast(8)

        val layout = fitTextLayout(
            text = cluster.translatedText,
            paint = textPaint,
            maxWidth = textWidth,
            maxHeight = textHeight,
            scaleFactor = scaleFactor,
        )

        val offsetX = drawLeft + innerPadding
        val offsetY = drawTop + innerPadding + max(0f, (textHeight - layout.height) / 2f)

        canvas.save()
        canvas.translate(offsetX, offsetY)
        layout.draw(canvas)
        canvas.restore()
    }

    private fun fitTextLayout(
        text: String,
        paint: TextPaint,
        maxWidth: Int,
        maxHeight: Int,
        scaleFactor: Float,
    ): StaticLayout {
        var low = MIN_TEXT_SIZE_PX
        var high = (MAX_TEXT_SIZE_PX * scaleFactor).coerceAtLeast(MIN_TEXT_SIZE_PX + 2f)
        var bestSize = low

        repeat(8) {
            val mid = (low + high) / 2f
            paint.textSize = mid
            val candidate = buildStaticLayout(text, paint, maxWidth)
            if (candidate.height <= maxHeight && candidate.lineCount <= 10) {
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
            .setLineSpacing(0f, 1.05f)
            .build()
    }

    private fun sampleBackgroundColor(
        bitmap: Bitmap,
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
    ): Int {
        val samples = ArrayList<Int>(16)
        val stepX = max(1, (right - left) / 4)
        val stepY = max(1, (bottom - top) / 4)

        val maxX = bitmap.width - 1
        val maxY = bitmap.height - 1

        var x = left
        while (x <= right) {
            samples.add(bitmap.getPixel(x.coerceIn(0, maxX), top.coerceIn(0, maxY)))
            samples.add(bitmap.getPixel(x.coerceIn(0, maxX), bottom.coerceIn(0, maxY)))
            x += stepX
        }
        var y = top
        while (y <= bottom) {
            samples.add(bitmap.getPixel(left.coerceIn(0, maxX), y.coerceIn(0, maxY)))
            samples.add(bitmap.getPixel(right.coerceIn(0, maxX), y.coerceIn(0, maxY)))
            y += stepY
        }

        if (samples.isEmpty()) return Color.WHITE
        val sortedByLuma = samples.sortedBy { relativeLuminance(it) }
        val medianColor = sortedByLuma[sortedByLuma.size / 2]

        // Snap near-white manga backgrounds to pure white for crisp bubble fill
        val luma = relativeLuminance(medianColor)
        return when {
            luma > 0.85f -> Color.WHITE
            luma < 0.12f -> Color.rgb(20, 20, 20)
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
