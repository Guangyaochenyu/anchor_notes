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
}
