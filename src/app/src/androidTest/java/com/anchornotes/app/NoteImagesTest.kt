package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 笔记里的图片地址：模型写坏了要能认回来，认不回来的就删掉。
 *
 * 模型经常把长地址丢掉，只留下图上的字，页面就成了一张张破图。
 * 更麻烦的是坏地址会一轮轮传下去：模型每轮照抄【现有图片】里的地址。
 */
@RunWith(AndroidJUnit4::class)
class NoteImagesTest {

    private val shots = listOf(
        ImageServer.Shot("board-1.png", "http://127.0.0.1:8765/img/board-1.png", "芯板坊出"),
        ImageServer.Shot("board-2.png", "http://127.0.0.1:8765/img/board-2.png", "硬件必备"),
    )

    @Test
    fun 地址没坏就不动() {
        val md = "![芯板坊出](http://127.0.0.1:8765/img/board-1.png)"
        assertEquals(md, NoteImages.fix(md, shots))
    }

    @Test
    fun 地址空了就按图上的字认回来() {
        val md = "![芯板坊出]()"
        val fixed = NoteImages.fix(md, shots)
        assertTrue(fixed, fixed.contains("http://127.0.0.1:8765/img/board-1.png"))
    }

    @Test
    fun 地址写残了也能认回来() {
        val md = "![硬件必备](http://127.0.0.1:8765/img/board-2)"
        val fixed = NoteImages.fix(md, shots)
        assertTrue(fixed, fixed.contains("board-2.png"))
    }

    @Test
    fun 文字有出入也能认回来() {
        val shots = listOf(
            ImageServer.Shot("b1.png", "http://127.0.0.1:8765/img/b1.png", "电子元器件零基础入门、尚硅谷讲师：张天宇"),
        )
        // 模型抄的时候错了一两个字：「讲师」写成「进师」，「宇」写成「禹」
        val md = "![电子元器件零基礁入門、尚硅谷进师：张天禹]()"
        val fixed = NoteImages.fix(md, shots)
        assertTrue(fixed, fixed.contains("b1.png"))
    }

    @Test
    fun 认不出来的坏地址整条删掉() {
        val md = "- 一点正文\n- ![对不上](http://127.0.0.1:8765/img/nope.png)\n- 还有一点"
        val fixed = NoteImages.fix(md, shots)
        assertFalse("坏地址不该留着：" + fixed, fixed.contains("nope.png"))
        assertFalse("不该留下空条目：" + fixed, fixed.contains("- ]"))
        assertTrue("正文要留着：" + fixed, fixed.contains("一点正文"))
    }

    @Test
    fun 好几张图里挑最像的那张() {
        val many = listOf(
            ImageServer.Shot("b1.png", "http://127.0.0.1:8765/img/b1.png", "芯板坊出"),
            ImageServer.Shot("b2.png", "http://127.0.0.1:8765/img/b2.png", "硬件必备·模电必会·嵌入式入门第一课"),
        )
        val md = "![硬件必备·模电必会·嵌入式入门第一课]()"
        val fixed = NoteImages.fix(md, many)
        assertTrue(fixed, fixed.contains("b2.png"))
    }

    @Test
    fun 空地址整条删掉() {
        val md = "- 一点正文\n- ![]( )\n- 还有一点"
        val fixed = NoteImages.fix(md, shots)
        assertFalse("空地址不该留着：" + fixed, fixed.contains("![]("))
        assertFalse("不该留下空条目：" + fixed, fixed.contains("- ]"))
        assertTrue("正文要留着：" + fixed, fixed.contains("一点正文"))
    }

    @Test
    fun 没有清单也不留空地址() {
        val md = "![]( )\n正文"
        val fixed = NoteImages.fix(md, emptyList())
        assertFalse("空地址不该留着：" + fixed, fixed.contains("![]("))
        assertTrue("正文要留着：" + fixed, fixed.contains("正文"))
    }

    @Test
    fun 数得清有几张图() {
        assertEquals(2, NoteImages.count("![a](x.png)\n![b](y.png)"))
    }
}