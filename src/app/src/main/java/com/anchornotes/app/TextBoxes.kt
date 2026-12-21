package com.anchornotes.app

/** 一个文本行框（像素坐标，左闭右开）。 */
class TextBox(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    /** 这一框里属于文字的平均概率。 */
    val score: Float,
)

/**
 * 从检测输出的概率图里找出文本行框。
 *
 * DBNet 给出的是每个像素属于文字的概率：二值化之后，同一行字会连成一片，
 * 所以按连通域（八邻域）找出每一块，再取它的外接矩形就是一个文本行。
 *
 * 不用 OpenCV：自己写一遍连通域，省掉十几兆的依赖，也省掉一套 JNI。
 */
object TextBoxes {

    /** 二值化的阈值：低于这个概率算背景。 */
    const val THRESHOLD = 0.3f

    /** 一框里属于文字的平均概率要超过这个数，否则丢掉。 */
    const val MIN_SCORE = 0.5f

    /** 框小于这个尺寸就丢掉（碎笔画、噪点）。 */
    const val MIN_SIZE = 8

    /** 框要往外扩的比例：手写的笔画会伸出框外。 */
    const val UNCLIP_X = 0.10f
    const val UNCLIP_Y = 0.20f

    /**
     * 找出所有文本行框，按从上到下、从左到右排好。
     */
    fun find(prob: FloatArray, width: Int, height: Int): List<TextBox> {
        val total = width * height
        if (total <= 0 || prob.size < total) return emptyList()
        val mask = BooleanArray(total)
        for (i in 0 until total) {
            mask[i] = prob[i] > THRESHOLD
        }
        val visited = BooleanArray(total)
        val queue = IntArray(total)
        val found = ArrayList<TextBox>()
        for (start in 0 until total) {
            if (!mask[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true
            var minX = width
            var maxX = -1
            var minY = height
            var maxY = -1
            var count = 0
            var sum = 0f
            while (head < tail) {
                val index = queue[head++]
                val x = index % width
                val y = index / width
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                count++
                sum += prob[index]
                for (dy in -1..1) {
                    val ny = y + dy
                    if (ny < 0 || ny >= height) continue
                    for (dx in -1..1) {
                        if (dx == 0 && dy == 0) continue
                        val nx = x + dx
                        if (nx < 0 || nx >= width) continue
                        val neighbour = ny * width + nx
                        if (mask[neighbour] && !visited[neighbour]) {
                            visited[neighbour] = true
                            queue[tail++] = neighbour
                        }
                    }
                }
            }
            val boxWidth = maxX - minX + 1
            val boxHeight = maxY - minY + 1
            if (boxWidth < MIN_SIZE || boxHeight < MIN_SIZE) continue
            val score = sum / count
            if (score < MIN_SCORE) continue
            val dx = (boxWidth * UNCLIP_X).toInt()
            val dy = (boxHeight * UNCLIP_Y).toInt()
            val left = (minX - dx).coerceAtLeast(0)
            val top = (minY - dy).coerceAtLeast(0)
            val right = (maxX + dx + 1).coerceAtMost(width)
            val bottom = (maxY + dy + 1).coerceAtMost(height)
            found.add(TextBox(left, top, right, bottom, score))
        }
        return arrange(found)
    }

    /**
     * 把框按行整理：上下挨得近的算同一行，行内从左到右。
     */
    private fun arrange(boxes: List<TextBox>): List<TextBox> {
        if (boxes.isEmpty()) return boxes
        val sorted = boxes.sortedBy { it.top }
        val rows = ArrayList<MutableList<TextBox>>()
        for (box in sorted) {
            val row = rows.lastOrNull()
            if (row != null && row.any { overlaps(row, it, box) }) {
                row.add(box)
            } else {
                rows.add(ArrayList<TextBox>().apply { add(box) })
            }
        }
        val out = ArrayList<TextBox>(boxes.size)
        for (row in rows) {
            row.sortBy { it.left }
            out.addAll(row)
        }
        return out
    }

    /** 这个框和同一行里已经有的框是不是一行。 */
    private fun overlaps(row: MutableList<TextBox>, other: TextBox, box: TextBox): Boolean {
        for (it in row) {
            val top = maxOf(it.top, other.top)
            val bottom = minOf(it.bottom, other.bottom)
            val overlap = bottom - top
            val shorter = minOf(it.bottom - it.top, other.bottom - other.top)
            if (shorter > 0 && overlap * 2 > shorter) return true
        }
        return false
    }
}