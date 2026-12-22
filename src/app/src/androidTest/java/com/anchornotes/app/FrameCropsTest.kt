package com.anchornotes.app

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 自动截取值得留的画面。
 */
@RunWith(AndroidJUnit4::class)
class FrameCropsTest {

    @Test
    fun 板书行能裁成图() {
        val frame = Bitmap.createBitmap(1260, 708, Bitmap.Config.ARGB_8888)
        frame.eraseColor(Color.WHITE)
        val lines = listOf(
            OcrEngine.Line("对立统一规律", 0.9f, 100, 200, 400, 240, board = true),
            OcrEngine.Line("矛盾是发展的动力", 0.9f, 100, 250, 460, 290, board = true),
        )
        val crops = FrameCrops.fromBoardLines(frame, lines)
        assertEquals("挨得近的两行要合成一块", 1, crops.size)
        assertTrue("裁出来的图要有尺寸", crops[0].bitmap.width > 0)
    }

    @Test
    fun 挨得远的行分成两块() {
        val frame = Bitmap.createBitmap(1260, 708, Bitmap.Config.ARGB_8888)
        frame.eraseColor(Color.WHITE)
        val lines = listOf(
            OcrEngine.Line("上面", 0.9f, 100, 100, 400, 140, board = true),
            OcrEngine.Line("下面", 0.9f, 100, 500, 400, 540, board = true),
        )
        val crops = FrameCrops.fromBoardLines(frame, lines)
        assertEquals(2, crops.size)
    }

    @Test
    fun 不是板书的行不裁() {
        val frame = Bitmap.createBitmap(1260, 708, Bitmap.Config.ARGB_8888)
        frame.eraseColor(Color.WHITE)
        val lines = listOf(
            OcrEngine.Line("课件上的印刷字", 0.9f, 100, 200, 400, 240, board = false),
        )
        val crops = FrameCrops.fromBoardLines(frame, lines)
        assertTrue("课件字不该截", crops.isEmpty())
    }
}
