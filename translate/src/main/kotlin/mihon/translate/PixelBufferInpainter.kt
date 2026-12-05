package mihon.translate

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class PixelRect(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
    val centerX: Int get() = (left + right) / 2
    val centerY: Int get() = (top + bottom) / 2
}

data class InpaintResult(
    val typesetRect: PixelRect,
    val isLightBackground: Boolean,
    val needsTextOutline: Boolean,
)

/**
 * Pure-Kotlin pixel inpainter operating on ARGB IntArray buffers.
 * Isolates text strokes via local contrast thresholding, preserves speech-bubble outlines,
 * and reconstructs textured or gradient backgrounds via iterative boundary diffusion.
 */
object PixelBufferInpainter {

    private const val LUMA_DIFF_THRESHOLD = 0.14f
    private const val MASK_DILATE_RADIUS = 2

    fun inpaintBubble(
        pixels: IntArray,
        imageWidth: Int,
        imageHeight: Int,
        cluster: TranslatedCluster,
    ): InpaintResult? {
        val raw = cluster.box
        val padX = max(6, (raw.width * 0.08f).roundToInt())
        val padY = max(6, (raw.height * 0.08f).roundToInt())

        val outerRect = PixelRect(
            left = (raw.left - padX).coerceIn(0, imageWidth - 1),
            top = (raw.top - padY).coerceIn(0, imageHeight - 1),
            right = (raw.right + padX).coerceIn(1, imageWidth),
            bottom = (raw.bottom + padY).coerceIn(1, imageHeight),
        )
        if (outerRect.width < 10 || outerRect.height < 10) return null

        val bgStats = samplePerimeterStats(pixels, imageWidth, imageHeight, outerRect)
        val isUniformBubble = bgStats.variance < 0.012f && (bgStats.luma > 0.72f || bgStats.luma < 0.22f)
        val isLightBg = bgStats.luma >= 0.5f

        val maskTargets = if (raw.subBoxes.isNotEmpty()) {
            raw.subBoxes.map { sub ->
                val subPadX = max(4, (sub.width * 0.06f).roundToInt())
                val subPadY = max(4, (sub.height * 0.06f).roundToInt())
                PixelRect(
                    left = (sub.left - subPadX).coerceIn(outerRect.left, outerRect.right - 1),
                    top = (sub.top - subPadY).coerceIn(outerRect.top, outerRect.bottom - 1),
                    right = (sub.right + subPadX).coerceIn(outerRect.left + 1, outerRect.right),
                    bottom = (sub.bottom + subPadY).coerceIn(outerRect.top + 1, outerRect.bottom),
                )
            }
        } else {
            listOf(
                PixelRect(
                    left = raw.left.coerceIn(outerRect.left, outerRect.right - 1),
                    top = raw.top.coerceIn(outerRect.top, outerRect.bottom - 1),
                    right = raw.right.coerceIn(outerRect.left + 1, outerRect.right),
                    bottom = raw.bottom.coerceIn(outerRect.top + 1, outerRect.bottom),
                ),
            )
        }

        // Work inside a slightly padded crop for fast local diffusion
        val cropMargin = 6
        val crop = PixelRect(
            left = (outerRect.left - cropMargin).coerceAtLeast(0),
            top = (outerRect.top - cropMargin).coerceAtLeast(0),
            right = (outerRect.right + cropMargin).coerceAtMost(imageWidth),
            bottom = (outerRect.bottom + cropMargin).coerceAtMost(imageHeight),
        )

        val mask = buildTextStrokeMask(
            pixels = pixels,
            imageWidth = imageWidth,
            crop = crop,
            targets = maskTargets,
            bgLuma = bgStats.luma,
            isUniformBubble = isUniformBubble,
        )

        if (isUniformBubble) {
            fillUniformMask(pixels, imageWidth, crop, mask, bgStats.representativeColor)
        } else {
            diffusionInpaintMask(pixels, imageWidth, crop, mask)
        }

        val bubbleInterior = if (isUniformBubble) {
            expandBubbleInterior(pixels, imageWidth, imageHeight, outerRect, bgStats.luma)
        } else {
            outerRect
        }

        val minReadableWidth = (imageWidth * 0.14f).roundToInt().coerceAtLeast(120)
        val typesetRect = if (bubbleInterior.width < minReadableWidth && raw.height > raw.width * 1.15f) {
            val extraHalf = (minReadableWidth - bubbleInterior.width) / 2
            val newLeft = (bubbleInterior.left - extraHalf).coerceIn(4, max(4, imageWidth - minReadableWidth - 4))
            val newRight = (newLeft + minReadableWidth).coerceAtMost(imageWidth - 4)
            PixelRect(newLeft, bubbleInterior.top, newRight, bubbleInterior.bottom)
        } else {
            bubbleInterior
        }

        return InpaintResult(
            typesetRect = typesetRect,
            isLightBackground = isLightBg,
            needsTextOutline = !isUniformBubble,
        )
    }

    private fun buildTextStrokeMask(
        pixels: IntArray,
        imageWidth: Int,
        crop: PixelRect,
        targets: List<PixelRect>,
        bgLuma: Float,
        isUniformBubble: Boolean,
    ): BooleanArray {
        val cw = crop.width
        val ch = crop.height
        val rawMask = BooleanArray(cw * ch)
        val isLightBg = bgLuma >= 0.5f

        for (target in targets) {
            // Estimate local target contrast threshold
            val threshold = if (isUniformBubble) 0.15f else 0.12f
            for (y in target.top until target.bottom) {
                val cy = y - crop.top
                val rowOffset = y * imageWidth
                for (x in target.left until target.right) {
                    val cx = x - crop.left
                    val pixel = pixels[rowOffset + x]
                    val luma = relativeLuminance(pixel)
                    val isForeground = if (isUniformBubble) {
                        if (isLightBg) luma < bgLuma - threshold else luma > bgLuma + threshold
                    } else {
                        abs(luma - bgLuma) > threshold || isLocalContrastEdge(pixels, imageWidth, crop, x, y, luma)
                    }
                    if (isForeground) {
                        rawMask[cy * cw + cx] = true
                    }
                }
            }
        }

        // Preserve speech-bubble black outlines that connect to the outer edge of the crop
        if (isUniformBubble) {
            suppressBorderConnectedComponents(rawMask, cw, ch)
        }

        return dilateMask(rawMask, cw, ch, MASK_DILATE_RADIUS)
    }

    private fun isLocalContrastEdge(
        pixels: IntArray,
        imageWidth: Int,
        crop: PixelRect,
        x: Int,
        y: Int,
        centerLuma: Float,
    ): Boolean {
        val sampleStep = 4
        var sumLuma = 0f
        var count = 0
        for (dy in -sampleStep..sampleStep step sampleStep) {
            val ny = y + dy
            if (ny !in crop.top until crop.bottom) continue
            for (dx in -sampleStep..sampleStep step sampleStep) {
                if (dx == 0 && dy == 0) continue
                val nx = x + dx
                if (nx !in crop.left until crop.right) continue
                sumLuma += relativeLuminance(pixels[ny * imageWidth + nx])
                count++
            }
        }
        if (count == 0) return false
        val localMean = sumLuma / count
        return abs(centerLuma - localMean) > 0.15f
    }

    /**
     * Flood-fills from mask pixels touching the outer 1px border of the crop and unmarks them,
     * keeping the speech bubble's dark border line intact when an OCR box touches it.
     */
    private fun suppressBorderConnectedComponents(mask: BooleanArray, width: Int, height: Int) {
        val queue = ArrayDeque<Int>()
        for (x in 0 until width) {
            if (mask[x]) {
                mask[x] = false
                queue.add(x)
            }
            val bottomIdx = (height - 1) * width + x
            if (mask[bottomIdx]) {
                mask[bottomIdx] = false
                queue.add(bottomIdx)
            }
        }
        for (y in 1 until height - 1) {
            val leftIdx = y * width
            if (mask[leftIdx]) {
                mask[leftIdx] = false
                queue.add(leftIdx)
            }
            val rightIdx = y * width + (width - 1)
            if (mask[rightIdx]) {
                mask[rightIdx] = false
                queue.add(rightIdx)
            }
        }

        while (queue.isNotEmpty()) {
            val idx = queue.removeFirst()
            val x = idx % width
            val y = idx / width
            for (dy in -1..1) {
                val ny = y + dy
                if (ny !in 0 until height) continue
                for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val nx = x + dx
                    if (nx !in 0 until width) continue
                    val nIdx = ny * width + nx
                    if (mask[nIdx]) {
                        mask[nIdx] = false
                        queue.add(nIdx)
                    }
                }
            }
        }
    }

    private fun dilateMask(src: BooleanArray, width: Int, height: Int, radius: Int): BooleanArray {
        val dst = src.copyOf()
        for (y in 0 until height) {
            for (x in 0 until width) {
                if (!src[y * width + x]) continue
                val yMin = (y - radius).coerceAtLeast(1)
                val yMax = (y + radius).coerceAtMost(height - 2)
                val xMin = (x - radius).coerceAtLeast(1)
                val xMax = (x + radius).coerceAtMost(width - 2)
                for (ny in yMin..yMax) {
                    val row = ny * width
                    for (nx in xMin..xMax) {
                        dst[row + nx] = true
                    }
                }
            }
        }
        return dst
    }

    private fun fillUniformMask(
        pixels: IntArray,
        imageWidth: Int,
        crop: PixelRect,
        mask: BooleanArray,
        fillColor: Int,
    ) {
        val cw = crop.width
        val ch = crop.height
        val fillR = (fillColor ushr 16) and 0xFF
        val fillG = (fillColor ushr 8) and 0xFF
        val fillB = fillColor and 0xFF

        for (cy in 0 until ch) {
            val rowOffset = (crop.top + cy) * imageWidth + crop.left
            val mRow = cy * cw
            for (cx in 0 until cw) {
                if (!mask[mRow + cx]) continue
                // Feather 1px border pixels slightly toward nearby unmasked pixels for smooth anti-aliasing
                val isEdge = (cx > 0 && !mask[mRow + cx - 1]) ||
                    (cx + 1 < cw && !mask[mRow + cx + 1]) ||
                    (cy > 0 && !mask[mRow - cw + cx]) ||
                    (cy + 1 < ch && !mask[mRow + cw + cx])

                pixels[rowOffset + cx] = if (isEdge) {
                    blendWithNeighbors(pixels, imageWidth, crop, mask, cx, cy, fillR, fillG, fillB)
                } else {
                    fillColor
                }
            }
        }
    }

    private fun blendWithNeighbors(
        pixels: IntArray,
        imageWidth: Int,
        crop: PixelRect,
        mask: BooleanArray,
        cx: Int,
        cy: Int,
        fillR: Int,
        fillG: Int,
        fillB: Int,
    ): Int {
        var rSum = fillR * 2
        var gSum = fillG * 2
        var bSum = fillB * 2
        var weight = 2
        val cw = crop.width
        val ch = crop.height

        for (dy in -1..1) {
            val ny = cy + dy
            if (ny !in 0 until ch) continue
            for (dx in -1..1) {
                val nx = cx + dx
                if (nx !in 0 until cw) continue
                if (mask[ny * cw + nx]) continue
                val p = pixels[(crop.top + ny) * imageWidth + crop.left + nx]
                rSum += (p ushr 16) and 0xFF
                gSum += (p ushr 8) and 0xFF
                bSum += p and 0xFF
                weight++
            }
        }
        return (0xFF shl 24) or ((rSum / weight) shl 16) or ((gSum / weight) shl 8) or (bSum / weight)
    }

    /**
     * Onion-peel inward boundary diffusion followed by local smoothing so textured, gradient,
     * and colored backgrounds seamlessly replace text strokes.
     */
    private fun diffusionInpaintMask(
        pixels: IntArray,
        imageWidth: Int,
        crop: PixelRect,
        mask: BooleanArray,
    ) {
        val cw = crop.width
        val ch = crop.height
        val known = BooleanArray(cw * ch) { !mask[it] }
        val remaining = ArrayList<Int>()

        for (i in mask.indices) {
            if (mask[i]) remaining.add(i)
        }
        if (remaining.isEmpty()) return

        val nextLayer = ArrayList<Int>(remaining.size)
        val nextColors = IntArray(cw * ch)

        var maxIterations = 48
        while (remaining.isNotEmpty() && maxIterations-- > 0) {
            nextLayer.clear()
            var progressed = false

            val iter = remaining.iterator()
            while (iter.hasNext()) {
                val idx = iter.next()
                val cx = idx % cw
                val cy = idx / cw

                var rSum = 0f
                var gSum = 0f
                var bSum = 0f
                var wSum = 0f

                for (dy in -1..1) {
                    val ny = cy + dy
                    if (ny !in 0 until ch) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = cx + dx
                        if (nx !in 0 until cw) continue
                        val nIdx = ny * cw + nx
                        if (!known[nIdx]) continue

                        val w = if (dx == 0 || dy == 0) 1.0f else 0.707f
                        val p = pixels[(crop.top + ny) * imageWidth + crop.left + nx]
                        rSum += ((p ushr 16) and 0xFF) * w
                        gSum += ((p ushr 8) and 0xFF) * w
                        bSum += (p and 0xFF) * w
                        wSum += w
                    }
                }

                if (wSum > 0f) {
                    val r = (rSum / wSum).roundToInt().coerceIn(0, 255)
                    val g = (gSum / wSum).roundToInt().coerceIn(0, 255)
                    val b = (bSum / wSum).roundToInt().coerceIn(0, 255)
                    nextColors[idx] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    nextLayer.add(idx)
                    iter.remove()
                    progressed = true
                }
            }

            if (!progressed) break
            for (idx in nextLayer) {
                val cx = idx % cw
                val cy = idx / cw
                pixels[(crop.top + cy) * imageWidth + crop.left + cx] = nextColors[idx]
                known[idx] = true
            }
        }

        // Smooth newly filled pixels slightly (2 passes) to eliminate directional banding
        val scratch = IntArray(cw * ch)
        repeat(2) {
            for (cy in 1 until ch - 1) {
                val mRow = cy * cw
                for (cx in 1 until cw - 1) {
                    val idx = mRow + cx
                    if (!mask[idx]) continue
                    var rSum = 0
                    var gSum = 0
                    var bSum = 0
                    for (dy in -1..1) {
                        val pRow = (crop.top + cy + dy) * imageWidth + crop.left + cx
                        for (dx in -1..1) {
                            val p = pixels[pRow + dx]
                            rSum += (p ushr 16) and 0xFF
                            gSum += (p ushr 8) and 0xFF
                            bSum += p and 0xFF
                        }
                    }
                    scratch[idx] = (0xFF shl 24) or ((rSum / 9) shl 16) or ((gSum / 9) shl 8) or (bSum / 9)
                }
            }
            for (cy in 1 until ch - 1) {
                val mRow = cy * cw
                val pRow = (crop.top + cy) * imageWidth + crop.left
                for (cx in 1 until cw - 1) {
                    val idx = mRow + cx
                    if (mask[idx]) {
                        pixels[pRow + cx] = scratch[idx]
                    }
                }
            }
        }
    }

    fun expandBubbleInterior(
        pixels: IntArray,
        imageWidth: Int,
        imageHeight: Int,
        rect: PixelRect,
        bgLuma: Float,
    ): PixelRect {
        val maxExpandX = max(rect.width * 2, (imageWidth * 0.22f).roundToInt())
        val maxExpandY = max(12, (rect.height * 0.25f).roundToInt())
        val midY1 = (rect.top + rect.height / 3).coerceIn(0, imageHeight - 1)
        val midY2 = (rect.top + (rect.height * 2) / 3).coerceIn(0, imageHeight - 1)
        val midX = rect.centerX.coerceIn(0, imageWidth - 1)

        var newLeft = rect.left
        while (newLeft > max(0, rect.left - maxExpandX)) {
            val probeX = newLeft - 2
            if (probeX < 0) break
            if (!isSameTone(pixels, imageWidth, probeX, midY1, bgLuma) ||
                !isSameTone(pixels, imageWidth, probeX, midY2, bgLuma)
            ) {
                break
            }
            newLeft -= 2
        }

        var newRight = rect.right
        while (newRight < min(imageWidth, rect.right + maxExpandX)) {
            val probeX = newRight + 1
            if (probeX >= imageWidth) break
            if (!isSameTone(pixels, imageWidth, probeX, midY1, bgLuma) ||
                !isSameTone(pixels, imageWidth, probeX, midY2, bgLuma)
            ) {
                break
            }
            newRight += 2
        }

        var newTop = rect.top
        while (newTop > max(0, rect.top - maxExpandY)) {
            val probeY = newTop - 2
            if (probeY < 0 || !isSameTone(pixels, imageWidth, midX, probeY, bgLuma)) break
            newTop -= 2
        }

        var newBottom = rect.bottom
        while (newBottom < min(imageHeight, rect.bottom + maxExpandY)) {
            val probeY = newBottom + 1
            if (probeY >= imageHeight || !isSameTone(pixels, imageWidth, midX, probeY, bgLuma)) break
            newBottom += 2
        }

        return PixelRect(newLeft, newTop, newRight, newBottom)
    }

    private fun isSameTone(
        pixels: IntArray,
        imageWidth: Int,
        x: Int,
        y: Int,
        targetLuma: Float,
    ): Boolean {
        return abs(relativeLuminance(pixels[y * imageWidth + x]) - targetLuma) < LUMA_DIFF_THRESHOLD
    }

    private data class PerimeterStats(
        val representativeColor: Int,
        val luma: Float,
        val variance: Float,
    )

    private fun samplePerimeterStats(
        pixels: IntArray,
        imageWidth: Int,
        imageHeight: Int,
        rect: PixelRect,
    ): PerimeterStats {
        val samples = ArrayList<Int>(24)
        val stepX = max(1, rect.width / 5)
        val stepY = max(1, rect.height / 5)
        val maxX = imageWidth - 1
        val maxY = imageHeight - 1

        var x = rect.left
        while (x <= rect.right) {
            samples.add(pixels[rect.top.coerceIn(0, maxY) * imageWidth + x.coerceIn(0, maxX)])
            samples.add(pixels[rect.bottom.coerceIn(0, maxY) * imageWidth + x.coerceIn(0, maxX)])
            x += stepX
        }
        var y = rect.top
        while (y <= rect.bottom) {
            samples.add(pixels[y.coerceIn(0, maxY) * imageWidth + rect.left.coerceIn(0, maxX)])
            samples.add(pixels[y.coerceIn(0, maxY) * imageWidth + rect.right.coerceIn(0, maxX)])
            y += stepY
        }

        if (samples.isEmpty()) {
            return PerimeterStats(0xFFFFFFFF.toInt(), 1f, 0f)
        }

        val lumas = samples.map { relativeLuminance(it) }
        val meanLuma = lumas.average().toFloat()
        val variance = lumas.map { (it - meanLuma) * (it - meanLuma) }.average().toFloat()

        val sorted = samples.sortedBy { relativeLuminance(it) }
        val medianColor = sorted[sorted.size / 2]
        val medianLuma = relativeLuminance(medianColor)
        val snapped = when {
            medianLuma > 0.86f -> 0xFFFFFFFF.toInt()
            medianLuma < 0.12f -> (0xFF shl 24) or (20 shl 16) or (20 shl 8) or 20
            else -> medianColor
        }
        return PerimeterStats(snapped, medianLuma, variance)
    }

    private fun relativeLuminance(color: Int): Float {
        val r = ((color ushr 16) and 0xFF) / 255f
        val g = ((color ushr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }
}
