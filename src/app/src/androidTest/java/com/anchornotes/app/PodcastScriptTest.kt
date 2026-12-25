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
 * 播客稿：开场白、结尾、把笔记写成稿子、切段、估时长、拼纯文本。
 */
@RunWith(AndroidJUnit4::class)
class PodcastScriptTest {

    /** 时间戳标签：跟笔记里的一模一样。 */
    private fun stamp(t0: Long, t1: Long): String =
        "<span class=\"ts\" data-t0=\"" + t0 + "\" data-t1=\"" + t1 + "\">[00:01]</span>"

    /**
     * 一份笔记：三行带时间戳的，外加一行没有时间戳的。
     */
    private fun md(): String = listOf(
        "- 第一条要点 " + stamp(1000L, 2000L),
        "- **第二条**要点 " + stamp(3000L, 4000L),
        "第三条要点 " + stamp(5000L, 6000L),
        "这一行没有时间戳，不该被收进来",
    ).joinToString("\n")

    /** 开场白：标题要带书名号。 */
    @Test
    fun 开场白带书名号() {
        val text = PodcastScript.opening("线性代数")
        assertTrue("要有欢迎语：" + text, text.contains("欢迎收听"))
        assertTrue("标题要带书名号：" + text, text.contains("《线性代数》这一节"))
        assertTrue("要说重点：" + text, text.contains("我们用几分钟把这节课的重点过一遍。"))
    }

    /** 没有标题就说「这节课」，不留空书名号。 */
    @Test
    fun 开场白没有标题说这节课() {
        val text = PodcastScript.opening("")
        assertTrue("空标题要说这节课：" + text, text.contains("这节课"))
        assertFalse("不该有空书名号：" + text, text.contains("《》"))
    }

    /** 标题两边的空格不算标题。 */
    @Test
    fun 开场白把标题两边的空格去掉() {
        assertTrue("空格要去掉", PodcastScript.opening("  矩阵  ").contains("《矩阵》"))
    }

    /** 结尾是写死的那两句。 */
    @Test
    fun 结尾是固定的两句话() {
        assertEquals(
            "结尾文案不对",
            "好，这节课的重点就到这里。复习的时候记得回看笔记。",
            PodcastScript.closing(),
        )
    }

    /** 一份笔记变一集稿子：开场白在前，结尾在后。 */
    @Test
    fun 笔记变成分段稿子() {
        val list = PodcastScript.scriptOf(md(), "测试课")
        assertEquals("段数不对", 5, list.size)
        assertEquals("第一段是开场白", PodcastScript.opening("测试课"), list[0].text)
        assertEquals("第一段是老师", PodcastScript.TEACHER, list[0].speaker)
        assertEquals("最后一段是结尾", PodcastScript.closing(), list[4].text)
        assertEquals("最后一段是老师", PodcastScript.TEACHER, list[4].speaker)
    }

    /** 正文里不该留着时间戳标签和 markdown 记号。 */
    @Test
    fun 时间戳和记号都剥掉() {
        val body = PodcastScript.scriptOf(md(), "测试课")[1]
        assertEquals("正文应该是干净的", "第一条要点", body.text)
        assertFalse("不该有标签：" + body.text, body.text.contains("<span"))
        assertFalse("不该有时刻：" + body.text, body.text.contains("[00:01]"))
        assertFalse("不该有记号：" + body.text, body.text.contains("*"))
    }

    /** 没有时间戳的行不收：跟抽问答卡一个口径。 */
    @Test
    fun 没有时间戳的行不收() {
        val list = PodcastScript.scriptOf(md(), "测试课")
        assertTrue("没时间戳的行不该进来", list.none { it.text.contains("没有时间戳") })
    }

    /** 老师学生轮流说话。 */
    @Test
    fun 老师学生轮流说话() {
        val list = PodcastScript.scriptOf(md(), "测试课")
        assertEquals("第一条是老师", PodcastScript.TEACHER, list[1].speaker)
        assertEquals("第二条是学生", PodcastScript.STUDENT, list[2].speaker)
        assertEquals("第三条是老师", PodcastScript.TEACHER, list[3].speaker)
    }

    /** 空笔记：只有开场白和结尾两段。 */
    @Test
    fun 空笔记只有开场白和结尾() {
        val list = PodcastScript.scriptOf("", "测试课")
        assertEquals("空笔记只有两段", 2, list.size)
        assertEquals("第一段是开场白", PodcastScript.opening("测试课"), list[0].text)
        assertEquals("第二段是结尾", PodcastScript.closing(), list[1].text)
    }

    /** 全是空白的笔记也一样：两段。 */
    @Test
    fun 全是空白的笔记也只有两段() {
        assertEquals("空白笔记只有两段", 2, PodcastScript.scriptOf("   \n\n  ", "测试课").size)
    }

    /** 段号从 1 开始，一段不缺。 */
    @Test
    fun 段落序号从一开始连续() {
        val list = PodcastScript.scriptOf(md(), "测试课")
        for (i in list.indices) {
            assertEquals("段号要连续", i + 1, list[i].index)
        }
    }

    /** 正文后面要留停顿给对面接话，结尾说完就停。 */
    @Test
    fun 正文后面有停顿结尾不拖() {
        val list = PodcastScript.scriptOf(md(), "测试课")
        assertTrue("开场白后要停一下", list[0].pauseMs > 0L)
        assertTrue("正文后面要停一下", list[1].pauseMs > 0L)
        assertTrue("学生后面也要停一下", list[2].pauseMs > 0L)
        assertEquals("结尾说完就停", 0L, list[list.size - 1].pauseMs)
    }

    /** 学生的话前面有复述的引子，后面是笔记本身。 */
    @Test
    fun 学生的话带复述引子() {
        val student = PodcastScript.scriptOf(md(), "测试课")[2]
        assertEquals("是学生在说", PodcastScript.STUDENT, student.speaker)
        assertTrue(
            "学生的话要有引子：" + student.text,
            PodcastScript.STUDENT_LEADINS.any { student.text.startsWith(it) },
        )
        assertTrue("引子后面是笔记本身：" + student.text, student.text.endsWith("第二条要点"))
    }

    /** 图片没有话，不念；图旁边的话留着。 */
    @Test
    fun 图片不念出来() {
        val note = "- 看这张图 ![示意图](local://a.png) 讲的是排序 " + stamp(1000L, 2000L)
        val list = PodcastScript.scriptOf(note, "测试课")
        assertEquals("一段正文", 3, list.size)
        assertFalse("不该有图片：" + list[1].text, list[1].text.contains("!["))
        assertFalse("不该有地址：" + list[1].text, list[1].text.contains("local://"))
        assertTrue("图旁边的话要留着：" + list[1].text, list[1].text.contains("讲的是排序"))
    }

    /** 标题行是排版，不念。 */
    @Test
    fun 标题行不念出来() {
        val note = "# 第一节 引入\n- 甲 " + stamp(1000L, 2000L)
        val list = PodcastScript.scriptOf(note, "测试课")
        assertEquals("标题不算一段", 3, list.size)
        assertFalse("不该念标题", list.any { it.text.contains("引入") })
    }

    /** 只有标签没有内容的行撑不起一段话。 */
    @Test
    fun 只有标签没有内容的行不收() {
        val note = stamp(1000L, 2000L) + "\n- 有内容 " + stamp(3000L, 4000L)
        val list = PodcastScript.scriptOf(note, "测试课")
        assertEquals("空标签那行不收", 3, list.size)
    }

    /** 表格的一格一格，念成顿开。 */
    @Test
    fun 表格行也念得出来() {
        val note = "| 甲 | 90 | " + stamp(1000L, 2000L) + "\n| 乙 | 80 |"
        val list = PodcastScript.scriptOf(note, "测试课")
        assertEquals("一段正文", 3, list.size)
        assertEquals("表格念成顿开", "甲，90", list[1].text)
    }

    /** 切段：短句拼到快超过上限才断开。 */
    @Test
    fun 切段按句子断开并凑满上限() {
        val chunks = PodcastScript.chunkForTts("第一句。第二句！第三句？", 8)
        assertEquals("切成两段", 2, chunks.size)
        assertEquals("第一段", "第一句。第二句！", chunks[0])
        assertEquals("第二段", "第三句？", chunks[1])
    }

    /** 太长的句子按上限硬切，切完还是原来那段话。 */
    @Test
    fun 太长的句子按上限硬切() {
        val text = "甲乙丙丁戊己庚辛壬癸子丑"
        val chunks = PodcastScript.chunkForTts(text, 5)
        assertEquals("切成三段", 3, chunks.size)
        assertEquals("第一段", "甲乙丙丁戊", chunks[0])
        assertEquals("第二段", "己庚辛壬癸", chunks[1])
        assertEquals("第三段", "子丑", chunks[2])
        assertEquals("切完还是原来那段话", text, chunks.joinToString(""))
    }

    /** 空文本切不出段来。 */
    @Test
    fun 空文本切不出段来() {
        assertTrue(PodcastScript.chunkForTts("", 100).isEmpty())
        assertTrue(PodcastScript.chunkForTts("   \n ", 100).isEmpty())
        assertNull("空文本没有第一段", PodcastScript.chunkForTts("", 100).firstOrNull())
    }

    /** 上限给 0 或者负数，按两百字处理。 */
    @Test
    fun 上限非正按两百字处理() {
        val text = "甲".repeat(450)
        val chunks = PodcastScript.chunkForTts(text, 0)
        assertEquals("按两百字切", 3, chunks.size)
        assertEquals("第一段两百字", 200, chunks[0].length)
        assertEquals("第二段两百字", 200, chunks[1].length)
        assertEquals("剩下五十字", 50, chunks[2].length)
        assertEquals("负数也一样", chunks, PodcastScript.chunkForTts(text, -10))
    }

    /** 每段都不超过上限。 */
    @Test
    fun 每段都不超过上限() {
        val chunks = PodcastScript.chunkForTts("第一句。第二句！第三句？第四句。", 10)
        assertTrue("不该切出空段", chunks.isNotEmpty())
        for (c in chunks) {
            assertTrue("不该超上限：" + c, c.length <= 10)
        }
    }

    /** 时长至少一秒：空稿子也是一秒。 */
    @Test
    fun 时长至少一秒() {
        assertEquals("空稿子也有一秒", 1, PodcastScript.estimateSeconds(emptyList(), 300))
    }

    /** 时长 = 字数算出来的说话时间 + 停顿。 */
    @Test
    fun 时长按字数和停顿算() {
        val segs = listOf(
            PodcastScript.Segment(1, PodcastScript.TEACHER, "一二三四五", 1000L),
            PodcastScript.Segment(2, PodcastScript.STUDENT, "一二三四五", 0L),
        )
        assertEquals("十个字每分钟六十字是一分钟，再加一秒停顿", 11, PodcastScript.estimateSeconds(segs, 60))
    }

    /** 停顿也算进时长里。 */
    @Test
    fun 停顿算进时长里() {
        val withPause = listOf(PodcastScript.Segment(1, PodcastScript.TEACHER, "一二三四五", 5000L))
        val without = listOf(PodcastScript.Segment(1, PodcastScript.TEACHER, "一二三四五", 0L))
        assertTrue(
            "有停顿要更长",
            PodcastScript.estimateSeconds(withPause, 60) > PodcastScript.estimateSeconds(without, 60),
        )
    }

    /** 每分钟字数给 0，按默认值算，免得除出个数来。 */
    @Test
    fun 每分钟字数非正按默认值算() {
        val segs = listOf(PodcastScript.Segment(1, PodcastScript.TEACHER, "一二三四五", 0L))
        assertEquals(
            "0 和 300 一样",
            PodcastScript.estimateSeconds(segs, 300),
            PodcastScript.estimateSeconds(segs, 0),
        )
    }

    /** 整集的时长算得出来。 */
    @Test
    fun 整集时长算得出来() {
        val list = PodcastScript.scriptOf(md(), "测试课")
        assertNotNull("应该有开场白", list.firstOrNull())
        assertTrue("时长要大于零", PodcastScript.estimateSeconds(list, 300) > 0)
    }

    /** 纯文本：每段一行，说话人加冒号。 */
    @Test
    fun 纯文本每段一行带说话人() {
        val list = PodcastScript.scriptOf(md(), "测试课")
        val text = PodcastScript.toPlainText(list)
        val lines = text.split("\n")
        assertEquals("行数等于段数", list.size, lines.size)
        assertEquals(
            "第一行是开场白",
            PodcastScript.TEACHER + "：" + PodcastScript.opening("测试课"),
            lines[0],
        )
        assertTrue("要有老师：", text.contains("老师："))
        assertTrue("要有学生：", text.contains("学生："))
    }

    /** 空稿子拼出来是空字符串。 */
    @Test
    fun 空稿子拼出来是空字符串() {
        assertEquals("", PodcastScript.toPlainText(emptyList()))
    }
}
