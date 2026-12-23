package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 笔记里的图片地址：模型写坏了要能认回来。
 *
 * 模型经常把长地址丢掉，只留下图上的字，页面就成了一张张破图。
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
    fun 对不上就不乱改() {
        val md = "![别的东西](http://127.0.0.1:8765/img/nope.png)"
        assertEquals(md, NoteImages.fix(md, shots))
    }

    @Test
    fun 数得清有几张图() {
        assertEquals(2, NoteImages.count("![a](x.png)\n![b](y.png)"))
    }
}