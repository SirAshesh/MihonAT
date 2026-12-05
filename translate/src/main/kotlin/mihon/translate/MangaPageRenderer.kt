package mihon.translate

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

data class TranslatedCluster(
    val box: OcrBox,
    val translatedText: String,
)

/**
 * Removes original text naturally using [PixelBufferInpainter] and typesets crisp, readable
 * translations with automatic scanlator-style halo outlines over textured artwork.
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
            val width = mutableBitmap.width
            val height = mutableBitmap.height
            val pixels = IntArray(width * height)
            mutableBitmap.getPixels(pixels, 0, width, 0, 0, width, height)

            val drawJobs = clusters.mapNotNull { cluster ->
                if (cluster.translatedText.isBlank()) return@mapNotNull null
                val inpaint = PixelBufferInpainter.inpaintBubble(pixels, width, height, cluster)
                    ?: return@mapNotNull null
                inpaint to cluster.translatedText
            }

            mutableBitmap.setPixels(pixels, 0, width, 0, 0, width, height)

            val canvas = Canvas(mutableBitmap)
            val fillTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = COMIC_TYPEFACE
            }
            val outlineTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = COMIC_TYPEFACE
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
            val scaleFactor = (fontScalePercent / 100f).coerceIn(0.6f, 1.8f)

            for ((inpaint, text) in drawJobs) {
                drawTypesetText(
                    canvas = canvas,
                    inpaint = inpaint,
                    text = text,
                    imageWidth = width,
                    scaleFactor = scaleFactor,
                    fillPaint = fillTextPaint,
                    outlinePaint = outlineTextPaint,
                )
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

    private fun drawTypesetText(
        canvas: Canvas,
        inpaint: InpaintResult,
        text: String,
        imageWidth: Int,
        scaleFactor: Float,
        fillPaint: TextPaint,
        outlinePaint: TextPaint,
    ) {
        val rect = inpaint.typesetRect
        val boxWidth = rect.width
        val boxHeight = rect.height
        if (boxWidth < 16 || boxHeight < 16) return

        val innerPadX = max(8, (boxWidth * 0.07f).roundToInt())
        val innerPadY = max(6, (boxHeight * 0.06f).roundToInt())
        val textWidth = (boxWidth - innerPadX * 2).coerceAtLeast(16)
        val textHeight = (boxHeight - innerPadY * 2).coerceAtLeast(16)

        fillPaint.color = if (inpaint.isLightBackground) {
            Color.rgb(18, 18, 18)
        } else {
            Color.rgb(248, 248, 248)
        }

        val fillLayout = fitTextLayout(
            text = text,
            paint = fillPaint,
            maxWidth = textWidth,
            maxHeight = textHeight,
            imageWidth = imageWidth,
            scaleFactor = scaleFactor,
        )

        val offsetX = rect.left + innerPadX.toFloat()
        val offsetY = rect.top + innerPadY + max(0f, (textHeight - fillLayout.height) / 2f)

        canvas.save()
        canvas.translate(offsetX, offsetY)

        if (inpaint.needsTextOutline) {
            outlinePaint.color = if (inpaint.isLightBackground) {
                Color.argb(235, 255, 255, 255)
            } else {
                Color.argb(235, 16, 16, 16)
            }
            outlinePaint.textSize = fillPaint.textSize
            outlinePaint.strokeWidth = max(3f, fillPaint.textSize * 0.18f)
            buildStaticLayout(text, outlinePaint, textWidth).draw(canvas)
        }

        fillLayout.draw(canvas)
        canvas.restore()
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
}
