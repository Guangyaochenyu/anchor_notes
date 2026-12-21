package com.anchornotes.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 截帧 OCR：文本框检测与端到端识别。 */
@RunWith(AndroidJUnit4::class)
class OcrTest {

    /** 概率图上画一块文字区域。 */
    private fun probMap(
        width: Int,
        height: Int,
        blocks: List<IntArray>,
    ): FloatArray {
        val prob = FloatArray(width * height)
        for (block in blocks) {
            val x0 = block[0]
            val y0 = block[1]
            val x1 = block[2]
            val y1 = block[3]
            for (y in y0 until y1) {
                for (x in x0 until x1) {
                    prob[y * width + x] = 0.9f
                }
            }
        }
        return prob
    }

    @Test
    fun findsTextLineBoxes() {
        val prob = probMap(200, 100, listOf(intArrayOf(10, 20, 80, 40)))
        val boxes = TextBoxes.find(prob, 200, 100)
        assertEquals("找出一个文本行", 1, boxes.size)
        val box = boxes[0]
        assertTrue("左边要包住那块区域", box.left <= 10)
        assertTrue("右边要包住那块区域", box.right >= 80)
        assertTrue("上边要包住那块区域", box.top <= 20)
        assertTrue("下边要包住那块区域", box.bottom >= 40)
    }

    @Test
    fun ignoresTinyNoise() {
        // 噪点太小，不该当成文本行
        val prob = probMap(200, 100, listOf(intArrayOf(10, 20, 13, 23)))
        assertTrue("小块不算文本行", TextBoxes.find(prob, 200, 100).isEmpty())
    }

    @Test
    fun ignoresLowScore() {
        val prob = FloatArray(200 * 100)
        for (y in 20 until 40) {
            for (x in 10 until 80) {
                prob[y * 200 + x] = 0.35f
            }
        }
        assertTrue("概率太低的不算", TextBoxes.find(prob, 200, 100).isEmpty())
    }

    @Test
    fun ordersBoxesTopToBottom() {
        val prob = probMap(
            200,
            200,
            listOf(intArrayOf(10, 120, 80, 140), intArrayOf(10, 20, 80, 40)),
        )
        val boxes = TextBoxes.find(prob, 200, 200)
        assertEquals("两个文本行", 2, boxes.size)
        assertTrue("上面那行排前面", boxes[0].top < boxes[1].top)
    }

    @Test
    fun loadsTheModelsAndTheDictionary() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val engine = OcrEngine(assets)
        assertTrue("模型要能加载", engine.ensureLoaded())
        assertTrue("加载之后就是就绪状态", engine.ready())
    }

    @Test
    fun recognizesRenderedText() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val bitmap = Bitmap.createBitmap(480, 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = Color.BLACK
        paint.textSize = 64f
        canvas.drawText("识别测试", 30f, 110f, paint)
        val engine = OcrEngine(assets)
        val result = engine.recognize(bitmap)
        val lines = result.lines
        assertTrue("要认出至少一行，实际 " + lines.size, lines.isNotEmpty())
        val text = lines.joinToString("") { it.text }
        assertTrue("认出来的文字里要有'识'，实际「" + text + "」", text.contains("识"))
    }
}