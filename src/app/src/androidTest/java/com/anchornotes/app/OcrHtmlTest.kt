package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * OCR 结果按画面里的位置摆。
 */
@RunWith(AndroidJUnit4::class)
class OcrHtmlTest {

    @Test
    fun 每块文字按画面里的坐标摆() {
        val lines = listOf(
            OcrEngine.Line("左边的字", 0.9f, 0, 0, 200, 40, board = false),
            OcrEngine.Line("右边的字", 0.9f, 900, 300, 1200, 340, board = true),
        )
        val html = OcrHtml.body(lines, 1260, 708, 2, emptyList())
        assertTrue("左边要在最左：" + html, html.contains("left:0.00%"))
        assertTrue("右边要在七成：" + html, html.contains("left:71.43%"))
        assertTrue("高度按比例：" + html, html.contains("top:42.37%"))
        assertTrue("板书要标出来：" + html, html.contains("board"))
        assertTrue("板书要有记号：" + html, html.contains("✎"))
    }

    @Test
    fun 裁图按原位摆上去() {
        val shots = listOf(OcrHtml.Shot("http://127.0.0.1:8765/img/a.png", 100, 200, 300, 150))
        val html = OcrHtml.body(emptyList(), 1260, 708, 0, shots)
        assertTrue("要有图：" + html, html.contains("<img"))
        assertTrue("位置要对：" + html, html.contains("left:7.94%"))
        assertTrue(html.contains("top:28.25%"))
    }

    @Test
    fun 裁图用内部地址() {
        val shots = listOf(OcrHtml.Shot("http://127.0.0.1:8765/img/a.png", 0, 0, 10, 10))
        val html = OcrHtml.body(emptyList(), 1260, 708, 0, shots)
        assertTrue("要用内部地址：" + html, html.contains("https://local.anchor/img/a.png"))
    }

    @Test
    fun 画面比例要保持() {
        val html = OcrHtml.body(emptyList(), 1260, 708, 0, emptyList())
        assertTrue("高度按画面比例：" + html, html.contains("padding-bottom:56.19%"))
    }
}
