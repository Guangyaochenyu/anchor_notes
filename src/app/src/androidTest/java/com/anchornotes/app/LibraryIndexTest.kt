package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 课库索引：切词、跨课搜索、上下文片段、笔记互链。
 */
@RunWith(AndroidJUnit4::class)
class LibraryIndexTest {

    /** 造一份笔记：链接、标题、正文、时间。 */
    private fun note(
        link: String,
        title: String,
        markdown: String,
        updatedAt: Long = 0L,
    ): LibraryIndex.Note = LibraryIndex.Note(link, title, markdown, updatedAt)

    /** 三节课的库：一节讲 Transformer，一节讲梯度下降，一节讲特征工程。 */
    private fun library(): LibraryIndex.Index = LibraryIndex.build(
        listOf(
            note("link-a", "Transformer 专题", "这节课讲 Transformer 架构和注意力机制", 100L),
            note("link-b", "机器学习实战", "我们回顾了梯度下降和反向传播", 200L),
            note("link-c", "计算机视觉", "机器学习里的特征工程在这里", 300L),
        )
    )

    /** 切词：英文按词切并转小写，数字跟着字母走。 */
    @Test
    fun 英文数字按单词切并转小写() {
        val tokens = LibraryIndex.tokenize("Transformer 架构 GPT4")
        assertTrue("英文要转小写：" + tokens, tokens.contains("transformer"))
        assertTrue("数字跟着字母走：" + tokens, tokens.contains("gpt4"))
        assertTrue("汉字照切：" + tokens, tokens.contains("架构"))
        assertFalse("不该保留原样：" + tokens, tokens.contains("Transformer"))
    }

    /** 切词：连续汉字两字一组。 */
    @Test
    fun 连续汉字按两字一组切() {
        assertEquals(listOf("注意", "力机", "制"), LibraryIndex.tokenize("注意力机制"))
    }

    /** 切词：末尾剩下一个字也切出来，一个字的查询才搜得到。 */
    @Test
    fun 剩下的单字也切出来() {
        assertEquals(listOf("甲"), LibraryIndex.tokenize("甲"))
        assertEquals(listOf("注意", "力"), LibraryIndex.tokenize("注意力"))
    }

    /** 切词：标点丢掉，不进索引。 */
    @Test
    fun 标点丢掉不进索引() {
        assertEquals(listOf("你好", "世界"), LibraryIndex.tokenize("你好，世界！"))
    }

    /** 切词：markdown 记号和时间戳标签先去掉。 */
    @Test
    fun markdown记号和时间戳标签先去掉() {
        val md = "- **要点** <span class=\"ts\" data-t0=\"12000\" data-t1=\"20000\">[00:12]</span>"
        assertEquals(listOf("要点"), LibraryIndex.tokenize(md))
    }

    /** 切词：空文本切不出词。 */
    @Test
    fun 空文本切不出词() {
        assertTrue(LibraryIndex.tokenize("").isEmpty())
        assertTrue(LibraryIndex.tokenize("   ").isEmpty())
        assertTrue(LibraryIndex.tokenize("***").isEmpty())
    }

    /** 搜索：正文里命中也能搜出来，并且带上片段。 */
    @Test
    fun 正文命中也能搜出来() {
        val hits = LibraryIndex.search(library(), "注意力", 10)
        assertEquals(1, hits.size)
        assertEquals("link-a", hits[0].link)
        assertEquals("Transformer 专题", hits[0].title)
        assertTrue("片段要带着命中的话：" + hits[0].snippet, hits[0].snippet.contains("注意力"))
    }

    /** 搜索：标题命中比正文命中分高，所以排前面。 */
    @Test
    fun 标题命中的排在正文命中的前面() {
        val hits = LibraryIndex.search(library(), "机器学习", 10)
        assertEquals(2, hits.size)
        assertEquals("link-b", hits[0].link)
        assertEquals("link-c", hits[1].link)
        assertTrue("标题命中分更高：" + hits[0].score, hits[0].score > hits[1].score)
    }

    /** 搜索：标题跟查询一字不差，再加 5 分。 */
    @Test
    fun 标题跟查询一样再加五分() {
        val index = LibraryIndex.build(
            listOf(note("link-x", "Transformer", "这一节讲注意力机制", 100L))
        )
        val hits = LibraryIndex.search(index, "Transformer", 10)
        assertEquals(1, hits.size)
        // 标题里出现一次得 3 分，标题跟查询一样再得 5 分
        assertEquals(8, hits[0].score)
    }

    /** 搜索：分数一样按最后修改时间，新的在前。 */
    @Test
    fun 同分按最后修改时间新的在前() {
        val index = LibraryIndex.build(
            listOf(
                note("link-x", "旧课", "信号处理基础", 100L),
                note("link-y", "新课", "信号与系统", 200L),
            )
        )
        val hits = LibraryIndex.search(index, "信号", 10)
        assertEquals(2, hits.size)
        assertEquals("link-y", hits[0].link)
        assertEquals("link-x", hits[1].link)
    }

    /** 搜索：分数和时间都一样，按 link 字母序。 */
    @Test
    fun 同分同时按link排() {
        val index = LibraryIndex.build(
            listOf(
                note("link-b", "乙课", "信号处理", 500L),
                note("link-a", "甲课", "信号处理", 500L),
            )
        )
        val hits = LibraryIndex.search(index, "信号", 10)
        assertEquals(2, hits.size)
        assertEquals("link-a", hits[0].link)
        assertEquals("link-b", hits[1].link)
    }

    /** 搜索：结果不超过 limit。 */
    @Test
    fun 结果不超过limit() {
        assertEquals(1, LibraryIndex.search(library(), "机器学习", 1).size)
        assertTrue(LibraryIndex.search(library(), "机器学习", 0).isEmpty())
    }

    /** 搜索：空查询返回空列表。 */
    @Test
    fun 空查询返回空列表() {
        assertTrue(LibraryIndex.search(library(), "", 10).isEmpty())
        assertTrue(LibraryIndex.search(library(), "   ", 10).isEmpty())
    }

    /** 搜索：库里的笔记都没这个词，就搜不到。 */
    @Test
    fun 库里没有就搜不到() {
        assertTrue(LibraryIndex.search(library(), "量子纠缠", 10).isEmpty())
    }

    /** 片段：命中位置前后各带几个字。 */
    @Test
    fun 片段前后各带几个字() {
        assertEquals("abcdef", LibraryIndex.snippetOf("abcdefghij", "cd", 2))
        assertEquals("bcde", LibraryIndex.snippetOf("abcdefghij", "cd", 1))
    }

    /** 片段：找不到 keyword 就取开头 radius*2 个字。 */
    @Test
    fun 找不到关键词就取开头() {
        assertEquals("abcd", LibraryIndex.snippetOf("abcdefghij", "zzz", 2))
        assertEquals("", LibraryIndex.snippetOf("", "zzz", 2))
    }

    /** 片段：命中的字在头尾也不越界。 */
    @Test
    fun 片段在头尾不越界() {
        assertEquals("abc", LibraryIndex.snippetOf("abc", "ab", 5))
        assertEquals("abc", LibraryIndex.snippetOf("abc", "c", 5))
    }

    /** 片段：英文不分大小写也找得到。 */
    @Test
    fun 片段英文不分大小写() {
        val snippet = LibraryIndex.snippetOf("这里讲 Transformer 架构", "transformer", 3)
        assertTrue("该找得到：" + snippet, snippet.contains("Transformer"))
    }

    /** 互链：正文里提到了另一节课的标题，就算互相关联。 */
    @Test
    fun 提到别的标题就算互链() {
        val index = LibraryIndex.build(
            listOf(
                note("link-a", "深度学习导论", "这一节接着 机器学习实战 讲", 100L),
                note("link-b", "机器学习实战", "我们回顾了梯度下降", 200L),
                note("link-c", "计算机视觉", "卷积网络在图像分类上的效果很好", 300L),
            )
        )
        val hits = LibraryIndex.related(index, "link-b", 10)
        assertEquals(1, hits.size)
        assertEquals("link-a", hits[0].link)
        assertEquals("深度学习导论", hits[0].title)
        assertTrue("片段要带着提到的话：" + hits[0].snippet, hits[0].snippet.contains("机器学习实战"))
    }

    /** 互链：正文里写了另一节课的链接，也算。 */
    @Test
    fun 提到别的链接也算互链() {
        val index = LibraryIndex.build(
            listOf(
                note("link-a", "深度学习导论", "补充材料在 https://example.com/link-b 那边", 100L),
                note("link-b", "机器学习实战", "我们回顾了梯度下降", 200L),
            )
        )
        val hits = LibraryIndex.related(index, "link-b", 10)
        assertEquals(1, hits.size)
        assertEquals("link-a", hits[0].link)
        assertTrue("片段要带着链接：" + hits[0].snippet, hits[0].snippet.contains("link-b"))
    }

    /** 互链：自己不提自己。 */
    @Test
    fun 互链不包括自己() {
        val index = LibraryIndex.build(
            listOf(note("link-a", "深度学习导论", "这节课讲 深度学习导论 的绪论", 100L))
        )
        assertTrue(LibraryIndex.related(index, "link-a", 10).isEmpty())
    }

    /** 互链：提了几次就几分。 */
    @Test
    fun 提几次算几分() {
        val index = LibraryIndex.build(
            listOf(
                note("link-a", "深度学习导论", "第一处 机器学习实战 和第二处 机器学习实战", 100L),
                note("link-b", "机器学习实战", "我们回顾了梯度下降", 200L),
            )
        )
        val hits = LibraryIndex.related(index, "link-b", 10)
        assertEquals(1, hits.size)
        assertEquals(2, hits[0].score)
    }

    /** 互链：limit 生效；库里没有这节课就没有互链。 */
    @Test
    fun 互链的limit生效() {
        val index = LibraryIndex.build(
            listOf(
                note("link-a", "甲课", "甲的正文", 100L),
                note("link-b", "乙课", "这里提到 甲课", 200L),
                note("link-c", "丙课", "这里提到 甲课", 300L),
            )
        )
        val hits = LibraryIndex.related(index, "link-a", 10)
        assertEquals(2, hits.size)
        assertEquals(1, LibraryIndex.related(index, "link-a", 1).size)
        assertTrue(LibraryIndex.related(index, "link-z", 10).isEmpty())
    }

    /** 互链：两节课互相提到对方。 */
    @Test
    fun 两节课互相提到对方() {
        val index = LibraryIndex.build(
            listOf(
                note("link-a", "甲课", "接下来说 甲课 里没讲完的 乙课", 100L),
                note("link-b", "乙课", "再回头看 甲课 开头", 200L),
            )
        )
        val a = LibraryIndex.related(index, "link-a", 10)
        assertEquals(1, a.size)
        assertEquals("link-b", a[0].link)
        val b = LibraryIndex.related(index, "link-b", 10)
        assertEquals(1, b.size)
        assertEquals("link-a", b[0].link)
    }

    /** 建索引：空列表也没问题，空库里搜不到东西。 */
    @Test
    fun 建索引空列表也没问题() {
        val index = LibraryIndex.build(emptyList())
        assertTrue(index.notes.isEmpty())
        assertTrue(LibraryIndex.search(index, "注意力", 10).isEmpty())
        assertTrue(LibraryIndex.related(index, "link-a", 10).isEmpty())
    }

    /** 建索引：笔记原样收着，顺序不动。 */
    @Test
    fun 建索引原样收着笔记() {
        val notes = listOf(note("link-a", "甲课", "甲", 1L), note("link-b", "乙课", "乙", 2L))
        val index = LibraryIndex.build(notes)
        assertEquals(2, index.notes.size)
        assertEquals("link-a", index.notes[0].link)
        assertEquals("乙课", index.notes[1].title)
        assertNotNull(LibraryIndex.search(index, "甲", 10).firstOrNull())
        assertNull(LibraryIndex.search(index, "找不到的词", 10).firstOrNull())
    }
}
