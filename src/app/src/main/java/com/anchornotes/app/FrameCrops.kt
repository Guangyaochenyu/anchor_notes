package com.anchornotes.app

import android.graphics.Bitmap

/**
 * 从画面里裁出值得留的图块。
 *
 * 裁的是**板书行**：老师当场写的、被圈被划出来的那几行字。
 * 这些地方信息密度最高，截下来存进笔记，比一整屏课件有用得多。
 *
 * 相邻的几行会合成一块，免得笔记里全是窄条。
 */
object FrameCrops {

    /** 最小宽度：太窄的碎行不要。 */
    const val MIN_WIDTH = 80

    /** 最小高度。 */
    const val MIN_HEIGHT = 28

    /** 最多留几张，免得笔记里全是图。 */
    const val MAX_CROPS = 4

    /** 相邻两行间隔这么近就合成一块。 */
    const val MERGE_GAP = 50

    /** 边上留一点，别把笔画切掉。 */
    const val PADDING = 8

    /** 一块裁好的图，连着这块图上写的字。 */
    class Crop(val bitmap: Bitmap, val left: Int, val top: Int, var text: String = "")

    /**
     * 从板书行里挑出值得留的，裁成图。
     *
     * [lines] 是这一帧认出��的所有文字行，[board] 标出来的是板书行。
     */
    fun fromBoardLines(frame: Bitmap, lines: List<OcrEngine.Line>): List<Crop> {
        if (lines.isEmpty() || frame.width <= 0 || frame.height <= 0) return emptyList()
        val groups = mergeAdjacent(lines.filter { it.board })
        val crops = ArrayList<Crop>()
        for (group in groups) {
            val left = group.minOf { it.left }
            val top = group.minOf { it.top }
            val right = group.maxOf { it.right }
            val bottom = group.maxOf { it.bottom }
            if (right - left < MIN_WIDTH || bottom - top < MIN_HEIGHT) continue
            val crop = crop(frame, left, top, right, bottom)
            if (crop != null) {
                crop.text = group.joinToString("；") { it.text.trim() }
                crops.add(crop)
            }
            if (crops.size >= MAX_CROPS) break
        }
        return crops
    }

    /**
     * 把挨得近的几行合成一块。
     */
    private fun mergeAdjacent(lines: List<OcrEngine.Line>): List<List<OcrEngine.Line>> {
        val sorted = lines.sortedBy { it.top }
        val groups = ArrayList<ArrayList<OcrEngine.Line>>()
        for (line in sorted) {
            val last = groups.lastOrNull()
            if (last != null) {
                val lastBottom = last.maxOf { it.bottom }
                val lastTop = last.minOf { it.top }
                val lastRight = last.maxOf { it.right }
                val lastLeft = last.minOf { it.left }
                val gap = line.top - lastBottom
                val overlaps = line.left < lastRight && line.right > lastLeft
                if (gap <= MERGE_GAP && (overlaps || gap <= 0)) {
                    last.add(line)
                    continue
                }
            }
            groups.add(arrayListOf(line))
        }
        return groups
    }

    /** 裁一块。 */
    private fun crop(frame: Bitmap, left: Int, top: Int, right: Int, bottom: Int): Crop? {
        val l = (left - PADDING).coerceAtLeast(0)
        val t = (top - PADDING).coerceAtLeast(0)
        val r = (right + PADDING).coerceAtMost(frame.width)
        val b = (bottom + PADDING).coerceAtMost(frame.height)
        val w = r - l
        val h = b - t
        if (w <= 0 || h <= 0) return null
        // 拷一份出来：原帧后面会被回收
        val bitmap = Bitmap.createBitmap(frame, l, t, w, h)
            .copy(Bitmap.Config.ARGB_8888, false)
        return Crop(bitmap, l, t)
    }
}
