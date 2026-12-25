package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 画面内容抽取的纯逻辑测试：切页、起止时刻、说明、速览、导出。
 */
@RunWith(AndroidJUnit4::class)
class SlidePagesTest {

    /** 字一样的连续帧：还是同一页 PPT。 */
    @Test
    fun 文字一样的连续帧算一页() {
        val pages = SlidePages.pages(listOf(
            SlidePages.Frame(0L, "第一章 绪论", false),
            SlidePages.Frame(1000L, "第一章 绪论", false),
            SlidePages.Frame(2000L, "第一章 绪论", false),
        ))
        assertEquals(1, pages.size)
        assertEquals("第一章 绪论", pages[0].text)
    }

    /** 字差很多的相邻帧：已经翻页了。 */
    @Test
    fun 文字差很多的相邻帧分两页() {
        val pages = SlidePages.pages(listOf(
            SlidePages.Frame(0L, "第一章 绪论", false),
            SlidePages.Frame(1000L, "第二章 牛顿定律", false),
        ))
        assertEquals(2, pages.size)
        assertEquals(0L, pages[0].startMs)
        assertEquals(1000L, pages[1].startMs)
    }

    /** 中间空了很久：多半已经换画面，空着的这段时间不算在任何一页上。 */
    @Test
    fun 中间空太久分两页() {
        val pages = SlidePages.pages(listOf(
            SlidePages.Frame(0L, "第一章 绪论", false),
            SlidePages.Frame(10000L, "第一章 绪论", false),
        ))
        assertEquals(2, pages.size)
        assertEquals(0L, pages[0].startMs)
        assertEquals(0L, pages[0].endMs)
        assertEquals(10000L, pages[1].startMs)
    }

    /** 边界：空隙正好等于阈值时不分页（切页的条件是「超过」阈值）。 */
    @Test
    fun 空隙正好等于阈值不分页() {
        val frames = listOf(
            SlidePages.Frame(0L, "第一章 绪论", false),
            SlidePages.Frame(1000L, "第一章 绪论", false),
        )
        assertEquals(1, SlidePages.pages(frames, gapMs = 1000L).size)
        assertEquals("超过一点点就分页", 2, SlidePages.pages(frames, gapMs = 999L).size)
    }

    /** 板书和课件画面不是一回事：分开算页。 */
    @Test
    fun 板书和画面分开算页() {
        val pages = SlidePages.pages(listOf(
            SlidePages.Frame(0L, "板书上的字", true),
            SlidePages.Frame(500L, "课件上的字", false),
        ))
        assertEquals(2, pages.size)
        assertTrue(pages[0].board)
        assertFalse(pages[1].board)
    }

    /** 每页的起止时刻：起点是第一次被认出来的时刻，终点是最后一次。 */
    @Test
    fun 每页的起止时刻正确() {
        val pages = SlidePages.pages(listOf(
            SlidePages.Frame(1000L, "第一章 绪论", false),
            SlidePages.Frame(2000L, "第一章 绪论", false),
            SlidePages.Frame(30000L, "第二章 牛顿定律", false),
        ))
        assertEquals(2, pages.size)
        assertEquals(1000L, pages[0].startMs)
        assertEquals(2000L, pages[0].endMs)
        assertEquals(30000L, pages[1].startMs)
        assertEquals(30000L, pages[1].endMs)
    }

    /** 下一张紧挨着出现：这一页一直挂到那一刻，终点用下一段的起点兜底。 */
    @Test
    fun 下一张紧挨着出现时终点用下一段起点兜底() {
        val pages = SlidePages.pages(listOf(
            SlidePages.Frame(1000L, "第一章 绪论", false),
            SlidePages.Frame(2000L, "第二章 牛顿定律", false),
        ))
        assertEquals(2, pages.size)
        assertEquals(1000L, pages[0].startMs)
        assertEquals(2000L, pages[0].endMs)
        assertEquals(2000L, pages[1].startMs)
    }

    /** 边界：没有帧，或者帧上没字，都切不出页来。 */
    @Test
    fun 空输入得到空列表() {
        assertTrue(SlidePages.pages(emptyList()).isEmpty())
        assertTrue(SlidePages.pages(listOf(SlidePages.Frame(0L, "  ", false))).isEmpty())
        assertEquals("", SlidePages.outline(emptyList()))
        assertEquals("", SlidePages.export(emptyList()))
    }

    /** 页号从 1 开始，一页一页往上数。 */
    @Test
    fun 页号从一开始() {
        val pages = SlidePages.pages(listOf(
            SlidePages.Frame(0L, "甲", false),
            SlidePages.Frame(10000L, "乙", false),
            SlidePages.Frame(20000L, "丙", false),
        ))
        assertEquals(listOf(1, 2, 3), pages.map { it.index })
    }

    /** 帧是乱序来的：切页前先按时刻排。 */
    @Test
    fun 乱序的帧按时间排() {
        val pages = SlidePages.pages(listOf(
            SlidePages.Frame(5000L, "乙", false),
            SlidePages.Frame(1000L, "甲", false),
        ))
        assertEquals(2, pages.size)
        assertEquals(1000L, pages[0].startMs)
        assertEquals(5000L, pages[1].startMs)
    }

    /** 说明的措辞：板书和画面要分得出来。 */
    @Test
    fun 说明的措辞分板书和画面() {
        val board = SlidePages.Page(1, 0L, 1000L, "牛顿第二定律", true)
        assertEquals("板书：牛顿第二定律", SlidePages.summary(board))
        val scene = SlidePages.Page(2, 0L, 1000L, "第一章 绪论", false)
        assertEquals("画面：第一章 绪论", SlidePages.summary(scene))
    }

    /** 速览：每页一行，带起止时刻。 */
    @Test
    fun 速览每页一行带时刻() {
        val pages = SlidePages.pages(listOf(
            SlidePages.Frame(12000L, "第一章 绪论", false),
            SlidePages.Frame(45000L, "第一章 绪论", false),
        ), gapMs = 40_000L)
        val outline = SlidePages.outline(pages)
        assertEquals("## 第 1 页 [00:12-00:45]", outline)
        assertEquals(1, outline.lines().size)
    }

    /** 边界：相似度正好等于阈值时算同一页（切页的条件是「低于」阈值）。 */
    @Test
    fun 相似度正好等于阈值算同一页() {
        // 短的那串 5 个字，最长公共 4 个 → 4/5 = 0.8，正好是默认阈值
        assertEquals(0.8, SlidePages.similarity("abcde", "abcdxxxx"), 1e-9)
        val pages = SlidePages.pages(listOf(
            SlidePages.Frame(0L, "abcde", false),
            SlidePages.Frame(1000L, "abcdxxxx", false),
        ))
        assertEquals("相似度正好等于阈值还算同一页", 1, pages.size)
    }

    /** 相似度低于阈值就分页。 */
    @Test
    fun 相似度低于阈值就分页() {
        // 长短公共 3 个字 → 3/5 = 0.6，低于阈值
        assertEquals(0.6, SlidePages.similarity("abcde", "abcxxx"), 1e-9)
        val pages = SlidePages.pages(listOf(
            SlidePages.Frame(0L, "abcde", false),
            SlidePages.Frame(1000L, "abcxxx", false),
        ))
        assertEquals(2, pages.size)
    }

    /** 同一页认了多次：一模一样的只留一份，不同的按认出来的先后摆着。 */
    @Test
    fun 同一页的字合并去重() {
        val pages = SlidePages.pages(listOf(
            SlidePages.Frame(0L, "牛顿", true),
            SlidePages.Frame(500L, "牛顿", true),
            SlidePages.Frame(1000L, "牛顿定律", true),
        ))
        assertEquals(1, pages.size)
        assertEquals("牛顿 牛顿定律", pages[0].text)
    }

    /** 从时间线的单元里取帧：只取板书和画面，按时刻排。 */
    @Test
    fun 从时间线单元里取帧并排序() {
        val units = listOf(
            NoteTimeline.Unit(NoteTimeline.Kind.画面, "课件上的字", -1, 2000L, 2000L),
            NoteTimeline.Unit(NoteTimeline.Kind.板书, "板书上的字", -1, 1000L, 1000L),
            NoteTimeline.Unit(NoteTimeline.Kind.逐字稿, "老师说的话", 0, 500L, 500L),
            NoteTimeline.Unit(NoteTimeline.Kind.图片, "", -1, 3000L, 3000L, "https://example/1.png"),
        )
        val frames = SlidePages.framesOf(units)
        assertEquals(2, frames.size)
        assertEquals(1000L, frames[0].atMs)
        assertTrue(frames[0].board)
        assertEquals("板书上的字", frames[0].text)
        assertEquals(2000L, frames[1].atMs)
        assertFalse(frames[1].board)
        assertEquals("课件上的字", frames[1].text)
    }

    /** 导出：每页一段，标题带起止时刻，下面是这一页上的字。 */
    @Test
    fun 导出每页一段带起止时刻和文字() {
        val pages = SlidePages.pages(listOf(
            SlidePages.Frame(0L, "甲", false),
            SlidePages.Frame(10000L, "乙", false),
        ))
        val md = SlidePages.export(pages)
        assertEquals(2, md.split("\n\n").size)
        assertTrue("要有第一页：" + md, md.contains("## 第 1 页 [00:00-00:00]"))
        assertTrue("要有第二页：" + md, md.contains("## 第 2 页 [00:10-00:10]"))
        assertTrue("要有画面上的字：" + md, md.contains("画面：甲"))
        assertTrue("要有画面上的字：" + md, md.contains("画面：乙"))
    }
}
