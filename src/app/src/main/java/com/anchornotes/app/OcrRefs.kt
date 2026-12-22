package com.anchornotes.app

/**
 * 画面上认出来的东西：老师写的板书、课件上的印刷文字，还有自动截下来的图。
 *
 * 拿来修正语音稿：板书的权重最高，其次是课件画面上的字，
 * 都比同一段音频的其它识别结果可靠——那些只是"听起来像"。
 */
class OcrRefs(
    /** 老师当场写在画面上的板书（被圈、被划过的内容也算）。 */
    val board: List<String>,
    /** 课件画面上的其它文字。 */
    val scene: List<String>,
    /** 第几次识别的，用来判断新旧。 */
    val stamp: Long = 0L,
    /** 自动截下来的图：值得留的板书和圈画。 */
    val images: List<String> = emptyList(),
    /** 每张图上写着什么，和 [images] 一一对应。 */
    val imageNotes: List<String> = emptyList(),
) {
    /** 什么都没有：不往请求里加东西。 */
    val empty: Boolean get() = board.isEmpty() && scene.isEmpty() && images.isEmpty()

    companion object {
        /** 空的一份。 */
        val EMPTY = OcrRefs(emptyList(), emptyList(), 0L)
    }
}
