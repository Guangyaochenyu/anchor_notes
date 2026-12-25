package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 截图锚点：笔记里的图也能当入口，点一下跳回视频的那一刻。
 */
@RunWith(AndroidJUnit4::class)
class ShotAnchorTest {

    private fun img(caption: String, url: String): String = "![" + caption + "](" + url + ")"

    private val board = "http://127.0.0.1:8080/img/board-1.png"
    private val slide = "http://127.0.0.1:8080/img/slide-2.png"

    @Test
    fun 有时间的图接上时间() {
        val md = "板书在这里\n\n" + img("电容公式", board)
        val out = ShotAnchor.attach(md, mapOf(board to 12000L))
        assertTrue(out.contains("class=\"shot\""))
        assertTrue(out.contains("data-t0=\"12000\""))
        // 图本身要还在，不能被包装吃掉
        assertTrue(out.contains(img("电容公式", board)))
    }

    @Test
    fun 没时间的图不接() {
        val md = img("电容公式", board)
        val out = ShotAnchor.attach(md, mapOf(slide to 5000L))
        assertTrue(!out.contains("class=\"shot\""))
        assertEquals(0, ShotAnchor.count(out))
    }

    @Test
    fun 反复接不会叠起来() {
        val md = img("电容公式", board)
        val once = ShotAnchor.attach(md, mapOf(board to 12000L))
        val twice = ShotAnchor.attach(once, mapOf(board to 12000L))
        // 只该有一个锚点，不能是两层
        assertEquals(1, ShotAnchor.count(twice))
        assertTrue(!twice.contains("<span class=\"shot\" data-shot=\"board-1\" data-t0=\"12000\" data-t1=\"12000\"><span"))
    }

    @Test
    fun 锚点读得出来() {
        val md = ShotAnchor.attach(img("电容公式", board), mapOf(board to 12000L))
        val list = ShotAnchor.anchors(md)
        assertEquals(1, list.size)
        assertEquals(board, list[0].url)
        assertEquals(12000L, list[0].atMs)
        assertEquals("电容公式", list[0].caption)
        assertTrue(list[0].id.isNotEmpty())
    }

    @Test
    fun 点图能找到那一刻() {
        val md = ShotAnchor.attach(img("电容公式", board), mapOf(board to 12000L))
        val id = ShotAnchor.anchors(md)[0].id
        assertEquals(12000L, ShotAnchor.targetOf(md, id))
        // 找不到的图不给乱跳
        assertNull(ShotAnchor.targetOf(md, "没有这张图"))
        assertNull(ShotAnchor.targetOf(md, ""))
    }

    @Test
    fun 清单写清是哪一刻() {
        val md = ShotAnchor.attach(img("电容公式", board), mapOf(board to 12000L))
        val table = ShotAnchor.table(md)
        assertTrue(table.contains("[00:12]"))
        assertTrue(table.contains("电容公式"))
    }

    @Test
    fun 拆掉外壳留下图() {
        val md = ShotAnchor.attach(img("电容公式", board), mapOf(board to 12000L))
        val plain = ShotAnchor.plain(md)
        assertTrue(!plain.contains("class=\"shot\""))
        assertTrue(plain.contains(img("电容公式", board)))
    }

    @Test
    fun 记号是稳定的() {
        assertEquals(ShotAnchor.idOf(board), ShotAnchor.idOf(board))
        assertTrue(ShotAnchor.idOf(board) != ShotAnchor.idOf(slide))
        // 带查询参数的同一个地址也认成同一张图
        assertEquals(ShotAnchor.idOf(board), ShotAnchor.idOf(board + "?t=1"))
    }
}
