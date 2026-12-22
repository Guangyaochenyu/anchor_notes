package com.anchornotes.app

/**
 * OCR 的结果摆回画面里的位置。
 *
 * 每一块文字按它在画面里的坐标绝对定位：画面左边的东西还在左边，
 * 上面的还在上面，块与块之间的相对关系跟画面里一样。
 *
 * 板书裁下来的图也按原位垫在底下，一眼能看出老师写在哪。
 */
object OcrHtml {

    /** 一张裁图在画面里的位置。 */
    class Shot(
        val url: String,
        val left: Int,
        val top: Int,
        val width: Int,
        val height: Int,
    )

    /** 页面正文。 */
    fun body(
        lines: List<OcrEngine.Line>,
        frameWidth: Int,
        frameHeight: Int,
        strokeCount: Int,
        shots: List<Shot>,
    ): String {
        val sb = StringBuilder()
        sb.append("<div class=\"meta\">画面 ").append(frameWidth).append("×").append(frameHeight)
        sb.append(" · ").append(lines.size).append(" 块")
        if (strokeCount > 0) sb.append(" · 批注 ").append(strokeCount).append(" 处")
        sb.append("</div>")
        val ratio = if (frameWidth > 0 && frameHeight > 0) {
            "padding-bottom:" + percent(frameHeight, frameWidth) + "%;"
        } else {
            ""
        }
        sb.append("<div class=\"stage\" style=\"").append(ratio).append("\">")
        for (shot in shots) {
            sb.append("<img class=\"shot\" src=\"")
                .append(LocalImages.internal(shot.url)).append("\" style=\"")
                .append("left:").append(percent(shot.left, frameWidth)).append("%;")
                .append("top:").append(percent(shot.top, frameHeight)).append("%;")
                .append("width:").append(percent(shot.width, frameWidth)).append("%;")
                .append("height:").append(percent(shot.height, frameHeight)).append("%;")
                .append("\">")
        }
        for (line in lines) {
            sb.append("<div class=\"blk")
            if (line.board) sb.append(" board")
            sb.append("\" style=\"")
                .append("left:").append(percent(line.left, frameWidth)).append("%;")
                .append("top:").append(percent(line.top, frameHeight)).append("%;")
                .append("\">")
            if (line.board) sb.append("✎ ")
            sb.append(escape(line.text)).append("</div>")
        }
        sb.append("</div>")
        return sb.toString()
    }

    /** 百分比。 */
    private fun percent(part: Int, whole: Int): String {
        if (whole <= 0) return "0"
        val value = part * 100.0 / whole
        return String.format(java.util.Locale.US, "%.2f", value)
    }

    /** 转义。 */
    private fun escape(text: String): String = text
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
}
