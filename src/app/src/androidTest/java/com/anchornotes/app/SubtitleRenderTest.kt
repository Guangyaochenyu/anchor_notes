package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 上下两个文本区的渲染：上面带对比标注，下面只留修改后的文字。 */
@RunWith(AndroidJUnit4::class)
class SubtitleRenderTest {

    /** 依次是：确认过、没看过、新增、删除。 */
    private val colors = intArrayOf(
        0xFF000000.toInt(),
        0xFF888888.toInt(),
        0xFF00AA00.toInt(),
        0xFFFF0000.toInt(),
    )

    @Test
    fun plainTextDropsDeletedCharacters() {
        val spans = TextDiff.diff("今天天汽很好", "今天天气很好。")
        val plain = SubtitleRender.buildPlain(spans, colors[0])
        assertEquals("删掉的字不显示，添上的字照常显示", "今天天气很好。", plain.toString())
    }

    @Test
    fun plainTextStillRendersFormulas() {
        val spans = listOf(
            DiffSpan(DiffOp.KEEP, "设函数 "),
            DiffSpan(DiffOp.INSERT, "\$f(x)\$"),
            DiffSpan(DiffOp.KEEP, " 连续"),
        )
        val plain = SubtitleRender.buildPlain(spans, colors[0])
        assertTrue("公式照样渲染：" + plain, plain.toString().contains("f(x)"))
        assertFalse("定界符不显示", plain.toString().contains("$"))
    }

    @Test
    fun markedTextKeepsDeletedCharacters() {
        val spans = TextDiff.diff("今天天汽很好", "今天天气很好。")
        val marked = SubtitleRender.build(spans, colors)
        assertTrue("上面那一半照样显示删掉的字", marked.toString().contains("汽"))
    }
}
