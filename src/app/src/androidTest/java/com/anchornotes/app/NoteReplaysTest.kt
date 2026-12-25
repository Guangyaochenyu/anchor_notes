package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 复习用的片段：笔记覆盖了视频的哪几段。
 */
@RunWith(AndroidJUnit4::class)
class NoteReplaysTest {

    private fun stamp(t0: Long, t1: Long): String =
        "<span class=\"ts\" data-t0=\"" + t0 + "\" data-t1=\"" + t1 + "\">[00:01]</span>"

    @Test
    fun 时间戳变成片段() {
        val md = "- 甲 " + stamp(1000L, 1000L) + "\n- 乙 " + stamp(5000L, 9000L)
        val segs = NoteReplays.segments(md)
        assertEquals(2, segs.size)
        assertEquals(1000L, segs[0].startMs)
        assertEquals(5000L, segs[0].endMs)
        assertEquals(5000L, segs[1].startMs)
        assertEquals(9000L, segs[1].endMs)
    }

    @Test
    fun 没有时间戳就没有片段() {
        assertTrue(NoteReplays.segments("- 甲\n- 乙").isEmpty())
        assertTrue(NoteReplays.segments("").isEmpty())
    }

    @Test
    fun 乱序的时间戳会排好() {
        val md = "- 后 " + stamp(9000L, 9000L) + "\n- 前 " + stamp(2000L, 2000L)
        val segs = NoteReplays.segments(md)
        assertEquals(2, segs.size)
        assertEquals(2000L, segs[0].startMs)
        assertEquals(9000L, segs[1].startMs)
    }

    @Test
    fun 同一时刻只留一段() {
        val md = "- 甲 " + stamp(3000L, 3000L) + "\n- 乙 " + stamp(3000L, 3000L)
        assertEquals(1, NoteReplays.segments(md).size)
    }


    /** 导出去的笔记不能带着标签：微信里显示成一串代码就没法看了。 */
    @Test
    fun 导出时把标签洗掉() {
        val md = "- 甲 " + stamp(12000L, 12000L) + "\n\n正文"
        val plain = NoteReplays.plain(md)
        assertTrue("不该再有标签：" + plain, !plain.contains("<span"))
        assertTrue("也不该再有 data-t0：" + plain, !plain.contains("data-t0"))
        assertTrue("字要留着：" + plain, plain.contains("- 甲"))
        assertTrue("时刻要留着：" + plain, plain.contains("[00:01]"))
    }

    /** 时间点对照表：第几条笔记对应哪一刻。 */
    @Test
    fun 时间点对照表() {
        val md = "- 甲第一条 " + stamp(1000L, 1000L) + "\n- 乙第二条 " + stamp(5000L, 9000L)
        val points = NoteReplays.timeline(md)
        assertEquals(2, points.size)
        assertEquals("甲第一条", points[0].text)
        assertEquals(1000L, points[0].startMs)
        assertEquals("乙第二条", points[1].text)
        assertEquals(5000L, points[1].startMs)
        assertEquals(9000L, points[1].endMs)
    }

    /** 笔记里没有时间戳，对照表就是空的。 */
    @Test
    fun 没有时间戳就没有对照表() {
        assertTrue(NoteReplays.timeline("- 甲\n- 乙").isEmpty())
        assertTrue(NoteReplays.timeline("").isEmpty())
    }

    /** 视频到这一刻，该看的是哪一条。 */
    @Test
    fun 到这一刻该看哪一条() {
        val md = "- 甲 " + stamp(1000L, 1000L) + "\n- 乙 " + stamp(5000L, 9000L)
        assertEquals("甲", NoteReplays.currentAt(md, 3000L)?.text)
        assertEquals("乙", NoteReplays.currentAt(md, 7000L)?.text)
        // 还没到第一条，就没什么可看的
        assertTrue(NoteReplays.currentAt(md, 500L) == null)
    }

    /**
     * 看到那一刻，落在第几段。
     *
     * 按时间算，不按段号：笔记每更新一次，分段就可能变，
     * 段号对不上，「接着上次」就会指错地方。
     */
    @Test
    fun 按时间找段() {
        val md = "- 甲 " + stamp(1000L, 1000L) + "\n- 乙 " + stamp(5000L, 9000L)
        val segs = NoteReplays.segments(md)
        assertEquals(2, segs.size)
        assertEquals(0, NoteReplays.segmentAt(segs, 0L))
        assertEquals(0, NoteReplays.segmentAt(segs, 3000L))
        assertEquals(1, NoteReplays.segmentAt(segs, 5000L))
        assertEquals(1, NoteReplays.segmentAt(segs, 9000L))
    }
}
