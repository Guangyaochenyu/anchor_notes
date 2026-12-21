package com.anchornotes.app

/**
 * 把认出来的文字摆回它在画面里的位置。
 *
 * 想法很简单：一行字排一行，横向按它在画面里的位置缩进，
 * 纵向按它的高低分行。板书用另一种颜色标出来。
 * 这样第三栏看着还是一段文字，但能看出哪块字在画面左边、
 * 哪块在右边，讲义的大致结构还在。
 */
object LayoutText {

    /** 横向分多少列。中文占两列。 */
    const val COLUMNS = 60

    /** 板书用这个颜色。 */
    const val BOARD_COLOR = "#D32F2F"

    /** 摘要行用这个颜色。 */
    const val MUTED_COLOR = "#888888"

    /**
     * 排版：返回可以直接丢给 TextView 的 HTML。
     */
    fun render(
        lines: List<OcrEngine.Line>,
        frameWidth: Int,
        frameHeight: Int,
        strokeCount: Int,
    ): String {
        if (lines.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("<font color='").append(MUTED_COLOR).append("'>")
        sb.append("画面 ").append(frameWidth).append("×").append(frameHeight)
        sb.append(" · ").append(lines.size).append(" 块")
        if (strokeCount > 0) sb.append(" · 批注 ").append(strokeCount).append(" 处")
        sb.append("</font>\n")
        for (row in rows(lines)) {
            var cursor = 0
            var first = true
            for (line in row.sortedBy { it.left }) {
                var col = if (frameWidth > 0) line.left * COLUMNS / frameWidth else 0
                col = col.coerceIn(0, COLUMNS - 1)
                if (!first) {
                    val gap = col - cursor
                    if (gap > 0) sb.append(spaces(gap)) else sb.append(' ')
                }
                if (line.board) {
                    sb.append("<font color='").append(BOARD_COLOR).append("'>✎ ")
                    sb.append(escape(line.text))
                    sb.append("</font>")
                } else {
                    sb.append(escape(line.text))
                }
                cursor = col + widthOf(line.text) + if (line.board) 2 else 0
                first = false
            }
            sb.append('\n')
        }
        return sb.toString()
    }

    /**
     * 把框按高低分行：上下挨得近的算同一行，行内从左到右。
     */
    private fun rows(lines: List<OcrEngine.Line>): List<List<OcrEngine.Line>> {
        val out = ArrayList<List<OcrEngine.Line>>()
        var current = ArrayList<OcrEngine.Line>()
        var currentTop = 0
        var currentBottom = 0
        for (line in lines.sortedBy { it.top }) {
            val overlap = minOf(currentBottom, line.bottom) - maxOf(currentTop, line.top)
            val shorter = minOf(currentBottom - currentTop, line.bottom - line.top)
            if (current.isNotEmpty() && shorter > 0 && overlap * 2 > shorter) {
                current.add(line)
                currentTop = minOf(currentTop, line.top)
                currentBottom = maxOf(currentBottom, line.bottom)
            } else {
                if (current.isNotEmpty()) out.add(current)
                current = ArrayList()
                current.add(line)
                currentTop = line.top
                currentBottom = line.bottom
            }
        }
        if (current.isNotEmpty()) out.add(current)
        return out
    }

    /** 一个字符串占几列：中文两列，其余一列。 */
    private fun widthOf(text: String): Int {
        var width = 0
        for (ch in text) {
            width += if (ch.toInt() >= 0x2E80) 2 else 1
        }
        return width
    }

    private fun spaces(count: Int): String {
        if (count <= 0) return ""
        val sb = StringBuilder(count)
        repeat(count) { sb.append(' ') }
        return sb.toString()
    }

    private fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}
