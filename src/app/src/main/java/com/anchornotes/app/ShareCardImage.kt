package com.anchornotes.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import java.io.File

/**
 * 把分享卡片画成图片。
 *
 * 这一层离不开系统：Canvas、Paint、Bitmap 都是 Android 的东西。
 * 所以它单独一个文件，跟 ShareCard（纯逻辑）分开：
 * 「写什么字」和「怎么画」是两回事，分开各测各的。
 */
object ShareCardImage {

    /** 标题字号。 */
    private const val TITLE_SIZE = 56f

    /** 正文字号。 */
    private const val BODY_SIZE = 38f

    /** 页脚字号。 */
    private const val FOOT_SIZE = 30f

    /** 左右留白。 */
    private const val MARGIN = 72f

    /** 标题行距。 */
    private const val TITLE_LINE = 78f

    /** 正文行距。 */
    private const val BODY_LINE = 58f

    /** 页脚颜色。 */
    private const val FOOT_COLOR = 0xFF8A94A6.toInt()

    /**
     * 画一张卡片，写成 PNG。
     *
     * 画坏了就返回 false，别把 App 弄崩：分享卡只是锦上添花。
     */
    fun render(card: ShareCard.Card, file: File): Boolean {
        return try {
            val bmp = Bitmap.createBitmap(ShareCard.WIDTH, ShareCard.HEIGHT, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(ShareCard.BG_COLOR)

            val titlePaint = Paint().apply {
                color = ShareCard.ACCENT_COLOR
                textSize = TITLE_SIZE
                isAntiAlias = true
                typeface = Typeface.DEFAULT_BOLD
            }
            val bodyPaint = Paint().apply {
                color = ShareCard.FG_COLOR
                textSize = BODY_SIZE
                isAntiAlias = true
            }
            val footPaint = Paint().apply {
                color = FOOT_COLOR
                textSize = FOOT_SIZE
                isAntiAlias = true
            }

            var y = MARGIN + 60f
            for (line in ShareCard.titleLines(card.title)) {
                canvas.drawText(line, MARGIN, y, titlePaint)
                y += TITLE_LINE
            }
            // 标题下面一道短横：让版面有个分隔
            y += 12f
            canvas.drawRect(MARGIN, y, MARGIN + 120f, y + 8f, titlePaint)
            y += 46f

            for (line in card.lines) {
                canvas.drawText(line, MARGIN, y, bodyPaint)
                y += BODY_LINE
            }

            val footY = ShareCard.HEIGHT - MARGIN - 36f
            canvas.drawText(fit(card.footer, footPaint, ShareCard.WIDTH - MARGIN * 2f), MARGIN, footY, footPaint)
            val label = card.pageLabel()
            if (label.isNotEmpty()) {
                val w = footPaint.measureText(label)
                canvas.drawText(label, ShareCard.WIDTH - MARGIN - w, footY, footPaint)
            }

            file.parentFile?.mkdirs()
            java.io.FileOutputStream(file).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            bmp.recycle()
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** 太宽就截短，末尾加省略号。 */
    private fun fit(text: String, paint: Paint, maxWidth: Float): String {
        if (text.isEmpty() || maxWidth <= 0f) return ""
        if (paint.measureText(text) <= maxWidth) return text
        val sb = StringBuilder()
        for (ch in text) {
            if (paint.measureText(sb.toString() + ch + "…") > maxWidth) break
            sb.append(ch)
        }
        return sb.toString() + "…"
    }
}
