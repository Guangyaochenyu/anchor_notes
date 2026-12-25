package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 分享卡片：折行、要点、分页、文件名。
 */
@RunWith(AndroidJUnit4::class)
class ShareCardTest {

    /** 汉字按字断行。 */
    @Test
    fun 汉字按字断行() {
        val lines = ShareCard.wrap("一二三四五六七八九十", 5)
        assertEquals("行数不对", 2, lines.size)
        assertEquals("第一行不对", "一二三四五", lines[0])
        assertEquals("第二行不对", "六七八九十", lines[1])
    }

    /** 英文按词断，词不拆开。 */
    @Test
    fun 英文按词断() {
        val lines = ShareCard.wrap("hello world again", 7)
        assertEquals("行数不对", 2, lines.size)
        assertEquals("第一行不对", "hello world", lines[0])
        assertEquals("第二行不对", "again", lines[1])
    }

    /** 一个词太长就硬切。 */
    @Test
    fun 太长的词硬切() {
        val lines = ShareCard.wrap("abcdefghijklmnop", 5)
        assertTrue("没切开：" + lines.toString(), lines.size >= 2)
        for (line in lines) assertTrue("太长了：" + line, line.length <= 10)
    }

    /** 空文本没有行。 */
    @Test
    fun 空文本没有行() {
        assertEquals("不该有行", 0, ShareCard.wrap("   ", 10).size)
    }

    /** 列表项就是要点。 */
    @Test
    fun 列表项是要点() {
        val md = "标题\n\n- 第一条\n- 第二条\n\n1. 第三条\n\n正文一段"
        val ps = ShareCard.points(md)
        assertEquals("条数不对", 3, ps.size)
        assertEquals("第一条不对", "第一条", ps[0])
        assertEquals("第三条不对", "第三条", ps[2])
    }

    /** 没有列表就不是要点。 */
    @Test
    fun 没有列表就不是要点() {
        assertEquals("不该有要点", 0, ShareCard.points("就是一段正文\n还是正文").size)
    }

    /** 时间戳不进卡片。 */
    @Test
    fun 时间戳不进卡片() {
        val md = "正文 <span class=\"ts\" data-t0=\"12000\">[00:12-00:35]</span> 后面"
        val lines = ShareCard.cleanLines(md)
        assertEquals("不该留时间戳：" + lines.toString(), 1, lines.size)
        assertTrue("不该留时间戳：" + lines[0], !lines[0].contains("00:12"))
    }

    /** markdown 记号去掉。 */
    @Test
    fun 记号去掉() {
        val tick = 96.toChar().toString()
        val lines = ShareCard.cleanLines("**重点** 和 " + tick + "代码" + tick)
        assertEquals("不对：" + lines.toString(), "重点 和 代码", lines[0])
    }

    /** 有要点就用要点。 */
    @Test
    fun 有要点用要点() {
        val lines = ShareCard.linesOf("- 甲\n- 乙")
        assertEquals("行数不对", 2, lines.size)
        assertTrue("不对：" + lines[0], lines[0].startsWith("· "))
    }

    /** 没要点就用正文。 */
    @Test
    fun 没要点用正文() {
        val lines = ShareCard.linesOf("第一段\n第二段")
        assertEquals("行数不对", 2, lines.size)
        assertEquals("不对", "第一段", lines[0])
    }

    /** 正文太长就分页。 */
    @Test
    fun 正文太长分页() {
        val sb = StringBuilder()
        for (i in 1..40) sb.append("- 第").append(i).append("条\n")
        val cards = ShareCard.paginate("标题", sb.toString(), "落款", 10)
        assertEquals("张数不对", 4, cards.size)
        assertEquals("页码不对", 1, cards[0].index)
        assertEquals("总数不对", 4, cards[0].total)
    }

    /** 每页行数不超上限。 */
    @Test
    fun 每页不超上限() {
        val sb = StringBuilder()
        for (i in 1..25) sb.append("- 第").append(i).append("条\n")
        val cards = ShareCard.paginate("标题", sb.toString(), "落款", 10)
        for (card in cards) {
            assertTrue("超了：" + card.lines.size, card.lines.size <= 10)
        }
    }

    /** 没正文也有一张空卡片。 */
    @Test
    fun 没正文也有卡() {
        val cards = ShareCard.paginate("标题", "", "落款")
        assertEquals("张数不对", 1, cards.size)
        assertEquals("不该有正文", 0, cards[0].lines.size)
    }

    /** 一张卡的时候不写页码。 */
    @Test
    fun 一张卡不写页码() {
        val card = ShareCard.paginate("标题", "- 甲", "落款")[0]
        assertEquals("不该有页码", "", card.pageLabel())
        val many = ShareCard.paginate("标题", "- 甲\n- 乙", "落款", 1)[0]
        assertEquals("页码不对", "1/2", many.pageLabel())
    }

    /** 文件名去掉非法字符。 */
    @Test
    fun 文件名去非法字符() {
        val name = ShareCard.fileName("深度学习/导论:第1讲", 1, 1)
        assertTrue("不该有斜杠：" + name, !name.contains("/"))
        assertTrue("不该有冒号：" + name, !name.contains(":"))
        assertTrue("后缀不对：" + name, name.endsWith(".png"))
    }

    /** 一张卡一个名，多张卡带序号。 */
    @Test
    fun 多张卡带序号() {
        val one = ShareCard.fileName("标题", 1, 1)
        assertTrue("不该有序号：" + one, !one.contains("-1"))
        val two = ShareCard.fileName("标题", 2, 3)
        assertTrue("该有序号：" + two, two.contains("-2"))
    }

    /** 落款里有标题和来源。 */
    @Test
    fun 落款有标题来源() {
        val f = ShareCard.footerOf("课程名", "https://www.bilibili.com/video/BV1xx")
        assertTrue("没有名字：" + f, f.contains("锚点笔记"))
        assertTrue("没有标题：" + f, f.contains("课程名"))
        assertTrue("没有链接：" + f, f.contains("bilibili"))
    }

    /** 链接太长截一段。 */
    @Test
    fun 链接太长截断() {
        val short = ShareCard.shortLink("https://example.com/" + "a".repeat(80))
        assertTrue("太长：" + short, short.length <= 36)
        assertTrue("该有省略号：" + short, short.endsWith("…"))
    }

    /** 卡片的纯文字能读。 */
    @Test
    fun 卡片文字能读() {
        val card = ShareCard.paginate("标题", "- 甲\n- 乙", "落款")[0]
        val text = card.plainText()
        assertTrue("没有标题：" + text, text.contains("标题"))
        assertTrue("没有要点：" + text, text.contains("甲"))
        assertTrue("没有落款：" + text, text.contains("落款"))
    }

    /** 标题折行不超过上限。 */
    @Test
    fun 标题折行有上限() {
        val long = "很长的标题".repeat(10)
        val lines = ShareCard.titleLines(long, 10)
        assertTrue("超了：" + lines.size, lines.size <= ShareCard.TITLE_LINES)
    }
}
