package com.anchornotes.app

import android.graphics.Bitmap

/**
 * 板书检测：在画面里找出老师用笔批注过的地方。
 *
 * 判定靠颜色：课件正文是黑的，而批注（圈画、下划线、手写的字）是彩色的，
 * 饱和度高。所以先把高饱和、又落在红/绿/蓝色系上的像素算作「墨水」，
 * 再看每个文本框里有多少墨水——墨水多，说明这一框是批注出来的内容。
 *
 * 大块的圈画和长划线另外挑出来，作为「批注块」单独标出位置。
 *
 * 认不出来的：纯黑的手写。它和课件黑字在颜色上没有区别，
 * 除非拿前后两帧做差，否则只能靠位置猜。
 */
object BoardDetector {

    /** 饱和度超过这个值才算彩色（0..255）。 */
    const val SAT_MIN = 120

    /** 明度太低的彩色像素不算，深色看不清。 */
    const val VAL_MIN = 60

    /**
     * 一个框和批注块重叠到这个比例，就算被批注过。
     */
    const val BOARD_OVERLAP = 0.20f

    /** 一个框里墨水占到这个比例，就当成批注内容。 */
    const val INK_RATIO = 0.15f

    /** 大块批注的最小宽（圈画、下划线）。 */
    const val STROKE_MIN_W = 50

    /** 大块批注的最小高。 */
    const val STROKE_MIN_H = 25

    /** 一块批注。 */
    data class Stroke(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        /** 这块里有多少墨水像素。 */
        val pixels: Int,
    )

    /** 分析结果：墨水掩膜 + 大块批注。 */
    class Analysis(
        /** 逐像素：这里是不是墨水。 */
        val ink: BooleanArray,
        /** 画面宽高。 */
        val width: Int,
        val height: Int,
        /** 大块批注。 */
        val strokes: List<Stroke>,
    ) {
        /**
         * 这个框是不是被批注过：和批注块（圈画、划线）重叠得够多就是。
         *
         * 用重叠而不是「框里有没有彩色像素」：课件里本来就有红字蓝字，
         * 那是课件自己的配色，不是老师写的。
         */
        fun isBoard(left: Int, top: Int, right: Int, bottom: Int): Boolean {
            val w = right - left
            val h = bottom - top
            if (w <= 0 || h <= 0) return false
            var hit = 0
            for (stroke in strokes) {
                val ix = minOf(right, stroke.right) - maxOf(left, stroke.left)
                val iy = minOf(bottom, stroke.bottom) - maxOf(top, stroke.top)
                if (ix > 0 && iy > 0) hit += ix * iy
            }
            return hit.toFloat() / (w * h) >= BOARD_OVERLAP
        }

        /** 这个框里墨水占多少。 */
        fun inkRatio(left: Int, top: Int, right: Int, bottom: Int): Float {
            val w = right - left
            val h = bottom - top
            if (w <= 0 || h <= 0) return 0f
            var count = 0
            for (y in top until bottom) {
                if (y < 0 || y >= height) continue
                val row = y * width
                for (x in left until right) {
                    if (x < 0 || x >= width) continue
                    if (ink[row + x]) count++
                }
            }
            return count.toFloat() / (w * h)
        }
    }

    /**
     * 扫一遍画面，算出墨水掩膜和大块批注。
     */
    fun analyze(bitmap: Bitmap): Analysis {
        val w = bitmap.width
        val h = bitmap.height
        val total = w * h
        val pixels = IntArray(total)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        val ink = BooleanArray(total)
        for (i in 0 until total) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val max = maxOf(r, g, b)
            if (max < VAL_MIN) continue
            val sat = (max - minOf(r, g, b)) * 255 / max
            if (sat < SAT_MIN) continue
            if (!isInkHue(hueOf(r, g, b, max))) continue
            ink[i] = true
        }
        return Analysis(ink, w, h, findStrokes(ink, w, h))
    }

    /**
     * 色相落在红、绿这两段才算批注。
     *
     * 蓝色不算：课件里蓝色印刷字太多（各种小标题都是蓝的），
     * 算进去就满屏都是「板书」了。黄色橙色同理，课件标签常用。
     */
    private fun isInkHue(h: Int): Boolean =
        h <= 12 || h >= 168 || (h in 40..85)

    /** OpenCV 那套色相（0..179，红色是 0）。 */
    private fun hueOf(r: Int, g: Int, b: Int, max: Int): Int {
        val min = minOf(r, g, b)
        val d = max - min
        if (d == 0) return 0
        var h = when (max) {
            r -> 60.0 * (g - b) / d
            // 这里必须先转成小数再除：整数除法会把色相算成固定值
            g -> 60.0 * (2 + (b - r).toDouble() / d)
            else -> 60.0 * (4 + (r - g).toDouble() / d)
        }
        if (h < 0) h += 360.0
        return ((h / 2).toInt()) % 180
    }

    /**
     * 找出大块的批注：圈画、下划线、长箭头。
     * 小的彩色印刷字不算，它们是课件自己的一部分。
     */
    private fun findStrokes(ink: BooleanArray, width: Int, height: Int): List<Stroke> {
        val total = width * height
        if (total <= 0) return emptyList()
        val visited = BooleanArray(total)
        val queue = IntArray(total)
        val found = ArrayList<Stroke>()
        for (start in 0 until total) {
            if (!ink[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            var minX = width
            var maxX = -1
            var minY = height
            var maxY = -1
            var count = 0
            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                count++
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val neighbour = ny * width + nx
                        if (ink[neighbour] && !visited[neighbour]) {
                            visited[neighbour] = true
                            queue[tail++] = neighbour
                        }
                    }
                }
            }
            val boxWidth = maxX - minX + 1
            val boxHeight = maxY - minY + 1
            if (boxWidth < STROKE_MIN_W && boxHeight < STROKE_MIN_H) continue
            found.add(Stroke(minX, minY, maxX + 1, maxY + 1, count))
        }
        return found
    }
}
