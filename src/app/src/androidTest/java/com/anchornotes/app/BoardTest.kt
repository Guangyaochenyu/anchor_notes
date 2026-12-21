package com.anchornotes.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 板书检测和版面还原的测试。
 */
@RunWith(AndroidJUnit4::class)
class BoardTest {

    /** 画一个实心矩形，不用抗锯齿，免得边缘混色影响判定。 */
    private fun canvasOf(width: Int, height: Int): Pair<Bitmap, Canvas> {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        canvas.drawColor(Color.WHITE)
        return bmp to canvas
    }

    private fun fill(canvas: Canvas, color: Int, left: Int, top: Int, right: Int, bottom: Int) {
        val paint = Paint()
        paint.isAntiAlias = false
        paint.color = color
        canvas.drawRect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat(), paint)
    }

    @Test
    fun 黑色文字不算墨水() {
        val (bmp, canvas) = canvasOf(200, 100)
        fill(canvas, Color.BLACK, 20, 20, 120, 40)
        val analysis = BoardDetector.analyze(bmp)
        assertEquals(0f, analysis.inkRatio(20, 20, 120, 40), 0.02f)
        assertEquals(0, analysis.strokes.size)
    }

    @Test
    fun 红色笔迹算墨水() {
        val (bmp, canvas) = canvasOf(200, 100)
        fill(canvas, Color.RED, 20, 20, 120, 40)
        val analysis = BoardDetector.analyze(bmp)
        assertTrue("红笔的墨水占比应该很高", analysis.inkRatio(20, 20, 120, 40) > 0.8f)
    }

    @Test
    fun 大块红色算批注() {
        val (bmp, canvas) = canvasOf(200, 100)
        fill(canvas, Color.RED, 10, 10, 150, 30)
        val analysis = BoardDetector.analyze(bmp)
        assertEquals(1, analysis.strokes.size)
        assertEquals(10, analysis.strokes[0].left)
        assertEquals(10, analysis.strokes[0].top)
    }

    @Test
    fun 小块红色不算批注() {
        // 课件里偶尔有彩色小字，尺寸太小不该当成批注
        val (bmp, canvas) = canvasOf(200, 100)
        fill(canvas, Color.RED, 10, 10, 24, 20)
        val analysis = BoardDetector.analyze(bmp)
        assertEquals(0, analysis.strokes.size)
    }

    @Test
    fun 黄色不算墨水() {
        // 课件的黄色标签不该被当成批注
        val (bmp, canvas) = canvasOf(200, 100)
        fill(canvas, Color.YELLOW, 10, 10, 150, 40)
        val analysis = BoardDetector.analyze(bmp)
        assertEquals(0f, analysis.inkRatio(10, 10, 150, 40), 0.02f)
        assertEquals(0, analysis.strokes.size)
    }

    @Test
    fun 蓝色不算墨水() {
        // 课件里蓝色小标题很多，算成批注就满屏都是
        val (bmp, canvas) = canvasOf(200, 100)
        fill(canvas, Color.BLUE, 10, 10, 150, 40)
        val analysis = BoardDetector.analyze(bmp)
        assertEquals(0f, analysis.inkRatio(10, 10, 150, 40), 0.02f)
        assertEquals(0, analysis.strokes.size)
    }

    @Test
    fun 被圈住的字算板书() {
        val (bmp, canvas) = canvasOf(200, 100)
        // 画一个红圈：四条边
        fill(canvas, Color.RED, 40, 30, 120, 36)
        fill(canvas, Color.RED, 40, 64, 120, 70)
        fill(canvas, Color.RED, 40, 30, 46, 70)
        fill(canvas, Color.RED, 114, 30, 120, 70)
        val analysis = BoardDetector.analyze(bmp)
        assertTrue("圈应该被当成批注", analysis.strokes.size >= 1)
        assertTrue("圈里的字算板书", analysis.isBoard(70, 40, 100, 60))
        assertFalse("圈外的字不算板书", analysis.isBoard(10, 40, 30, 60))
    }

    @Test
    fun 红色印刷字不算板书() {
        // 只是颜色红，但没有圈也没有划线，那是课件自己的配色
        val (bmp, canvas) = canvasOf(200, 100)
        fill(canvas, Color.RED, 20, 20, 30, 30)
        val analysis = BoardDetector.analyze(bmp)
        assertFalse(analysis.isBoard(20, 20, 30, 30))
    }

    @Test
    fun 版面保留左右位置() {
        val lines = listOf(
            OcrEngine.Line("右边", 0.9f, 100, 0, 160, 20, false),
            OcrEngine.Line("左边", 0.9f, 0, 0, 60, 20, false),
        )
        val html = LayoutText.render(lines, 200, 100, 0)
        assertTrue("左边应该排在右边前面", html.indexOf("左边") < html.indexOf("右边"))
    }

    @Test
    fun 板书有标记() {
        val lines = listOf(OcrEngine.Line("板书", 0.9f, 0, 0, 60, 20, true))
        val html = LayoutText.render(lines, 200, 100, 3)
        assertTrue(html.contains("✎"))
        assertTrue(html.contains("批注 3 处"))
    }

    @Test
    fun 空结果不炸() {
        assertEquals("", LayoutText.render(emptyList(), 200, 100, 0))
    }
}
