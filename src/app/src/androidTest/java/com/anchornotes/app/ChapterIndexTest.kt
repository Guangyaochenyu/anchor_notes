package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 章节速览：切分、标题、摘要。
 */
@RunWith(AndroidJUnit4::class)
class ChapterIndexTest {

    /** 一个时间戳标签。 */
    private fun stamp(t0: Long, t1: Long): String =
        "<span class=\"ts\" data-t0=\"" + t0 + "\" data-t1=\"" + t1 + "\">[00:01]</span>"

    /** 笔记里没有时间戳，就切不出章节来。 */
    @Test
    fun 没有时间戳就没有章节() {
        assertTrue(ChapterIndex.chapters("- 甲\n- 乙").isEmpty())
        assertTrue(ChapterIndex.chapters("").isEmpty())
        assertEquals("", ChapterIndex.toc("- 甲\n- 乙"))
        assertEquals("", ChapterIndex.outline("- 甲"))
    }

    /** 只有一条笔记：起止时刻就是它自己的起止时刻。 */
    @Test
    fun 单条笔记是一章() {
        val md = "- 甲第一条 " + stamp(12000L, 23000L)
        val list = ChapterIndex.chapters(md)
        assertEquals(1, list.size)
        assertEquals(1, list[0].index)
        assertEquals(12000L, list[0].startMs)
        assertEquals(23000L, list[0].endMs)
        assertEquals("第 1 章", list[0].title)
        assertEquals(1, list[0].lines.size)
        assertEquals("甲第一条", list[0].lines[0])
    }

    /** 时间挨着：讲得连着，算一章。 */
    @Test
    fun 时间挨着算一章() {
        val md = "- 甲 " + stamp(1000L, 2000L) + "\n- 乙 " + stamp(5000L, 6000L)
        val list = ChapterIndex.chapters(md)
        assertEquals(1, list.size)
        assertEquals(2, list[0].lines.size)
        assertEquals(1000L, list[0].startMs)
        assertEquals(6000L, list[0].endMs)
    }

    /** 中间空了很久：多半换话题了，切开。 */
    @Test
    fun 时间间隙超过阈值就分章() {
        val md = "- 甲 " + stamp(1000L, 2000L) + "\n- 乙 " + stamp(70000L, 80000L)
        val list = ChapterIndex.chapters(md, gapMs = 40000L)
        assertEquals(2, list.size)
        assertEquals(1000L, list[0].startMs)
        assertEquals(2000L, list[0].endMs)
        assertEquals(70000L, list[1].startMs)
        assertEquals(80000L, list[1].endMs)
        assertEquals("第 2 章", list[1].title)
    }

    /** 标题取笔记里的 markdown 标题行；没有标题就自己编号。 */
    @Test
    fun 标题取markdown里的标题行() {
        val md = "# 引入\n- 甲 " + stamp(1000L, 2000L) + "\n- 乙 " + stamp(90000L, 95000L)
        val list = ChapterIndex.chapters(md)
        assertEquals(2, list.size)
        assertEquals("引入", list[0].title)
        assertEquals("第 2 章", list[1].title)
    }

    /** 正文里不该留着标签和 markdown 记号。 */
    @Test
    fun 正文不带标签和记号() {
        val md = "- **甲**要点 " + stamp(12000L, 13000L)
        val list = ChapterIndex.chapters(md)
        assertEquals(1, list.size)
        val text = list[0].lines[0]
        assertEquals("甲要点", text)
        assertTrue("不该有标签：" + text, !text.contains("<span"))
        assertTrue("不该有记号：" + text, !text.contains("**"))
    }

    /** 目录每行一条，带时刻和标题。 */
    @Test
    fun 目录里有时刻和标题() {
        val md = "# 引入\n- 甲 " + stamp(12000L, 13000L)
        val toc = ChapterIndex.toc(md)
        assertTrue("目录里要有时刻：" + toc, toc.contains("[00:12]"))
        assertTrue("目录里要有标题：" + toc, toc.contains("引入"))
        assertTrue("每行一条：" + toc, toc.startsWith("- "))
    }

    /** 摘要优先挑像要点的行。 */
    @Test
    fun 摘要优先挑要点行() {
        val md = "- 这是普通的一句话 " + stamp(1000L, 2000L) +
            "\n- 关键在于数据结构的复杂度 " + stamp(3000L, 4000L) +
            "\n- 另一句普通的话 " + stamp(5000L, 6000L)
        val chapter = ChapterIndex.chapters(md)[0]
        val summary = ChapterIndex.summaryOf(chapter)
        assertTrue("要点要被选中：" + summary, summary.contains("关键在于数据结构的复杂度"))
        assertTrue("普通的不要混进来：" + summary, !summary.contains("普通"))
    }

    /** 没有要点就取前几行，用中文句号拼起来。 */
    @Test
    fun 没有要点就取前几行() {
        val md = "- 甲乙丙丁 " + stamp(1000L, 2000L) +
            "\n- 戊己庚辛 " + stamp(3000L, 4000L) +
            "\n- 壬癸子丑 " + stamp(5000L, 6000L)
        val chapter = ChapterIndex.chapters(md)[0]
        val summary = ChapterIndex.summaryOf(chapter, maxLines = 2)
        assertTrue(summary.contains("甲乙丙丁"))
        assertTrue(summary.contains("戊己庚辛"))
        assertTrue("只取两行：" + summary, !summary.contains("壬癸子丑"))
        assertTrue("用中文句号拼：" + summary, summary.contains("。"))
    }

    /** 边界：空笔记、只有标题、只有标签，都不该切出章来。 */
    @Test
    fun 边界情况不乱切() {
        assertTrue(ChapterIndex.chapters("").isEmpty())
        assertTrue(ChapterIndex.chapters("# 只有标题\n## 小节").isEmpty())
        assertTrue(ChapterIndex.chapters("- " + stamp(1000L, 2000L)).isEmpty())
        assertEquals("", ChapterIndex.toc(""))
        assertEquals("", ChapterIndex.outline(""))
        assertEquals("", ChapterIndex.summaryOf(ChapterIndex.Chapter(1, "第 1 章", 0L, 0L, emptyList())))
    }

    /** 速览整段：每章一个标题行加一句摘要。 */
    @Test
    fun 速览整段有章节和摘要() {
        val md = "# 引入\n- 甲要点 " + stamp(12000L, 13000L) + "\n- 乙要点 " + stamp(90000L, 95000L)
        val outline = ChapterIndex.outline(md)
        assertTrue("要有第一章：" + outline, outline.contains("## 第 1 章 00:12"))
        assertTrue("要有第二章：" + outline, outline.contains("## 第 2 章 01:30"))
        assertTrue("要有标题：" + outline, outline.contains("引入"))
        assertTrue("要有摘要：" + outline, outline.contains("甲要点"))
    }

    /** 笔记写乱了行也要按时间排。 */
    @Test
    fun 乱序的笔记按时间排() {
        val md = "- 后 " + stamp(9000L, 9000L) + "\n- 前 " + stamp(2000L, 3000L)
        val list = ChapterIndex.chapters(md)
        assertEquals(1, list.size)
        assertEquals(2000L, list[0].startMs)
        assertEquals(9000L, list[0].endMs)
        assertEquals("前", list[0].lines[0])
    }
}
