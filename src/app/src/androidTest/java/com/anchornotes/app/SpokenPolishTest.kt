package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 口语书面化：口头禅、重复字、标点，时间戳标签不能动。
 */
@RunWith(AndroidJUnit4::class)
class SpokenPolishTest {

    /** 删掉「嗯」。 */
    @Test
    fun 删掉嗯() {
        assertEquals("嗯没删掉", "，这个方法很好", SpokenPolish.stripFillers("嗯，这个方法很好"))
    }

    /** 删掉「就是说」。 */
    @Test
    fun 删掉就是说() {
        assertEquals("就是说没删掉", "这个方法很好", SpokenPolish.stripFillers("就是说这个方法很好"))
    }

    /** 「这个」可能指着东西，默认留着。 */
    @Test
    fun 这个默认留着() {
        assertEquals("这个不该删", "这个方法很好", SpokenPolish.stripFillers("这个方法很好"))
    }

    /** 用户点头了，「这个」「那个」才删。 */
    @Test
    fun 点头了就删指代词() {
        assertEquals("指代词没删", "方法很好", SpokenPolish.stripFillers("这个方法很好", true))
        assertEquals("指代词没删", "很好", SpokenPolish.stripFillers("那个很好", true))
    }

    /** 有态度的词不删。 */
    @Test
    fun 有态度的词不删() {
        val text = "我觉得这个可能大概有点难"
        assertEquals("态度词被删了", text, SpokenPolish.stripFillers(text))
    }

    /** 重复的「我我」压掉。 */
    @Test
    fun 压掉重复的我() {
        assertEquals("重复没压掉", "我觉得这个对", SpokenPolish.dedupe("我我觉得这个对"))
    }

    /** 长词优先：「我们我们」别被拆成「我我们」。 */
    @Test
    fun 长词优先() {
        assertEquals("拆错了", "我们一起看", SpokenPolish.dedupe("我们我们一起看"))
    }

    /** 拟声词不压：「哈哈哈」是笑声。 */
    @Test
    fun 拟声词不压() {
        assertEquals("笑声被压了", "哈哈哈太好笑了", SpokenPolish.dedupe("哈哈哈太好笑了"))
    }

    /** 「非常非常」这种叠词要压。 */
    @Test
    fun 压掉叠词() {
        assertEquals("叠词没压", "非常的重要", SpokenPolish.dedupe("非常非常的重要"))
    }

    /** 时间戳标签原样留着。 */
    @Test
    fun 时间戳不动() {
        val tag = "<span class=\"ts\" data-t0=\"0\" data-t1=\"5000\">[00:00-00:05]</span>"
        val out = SpokenPolish.polishLine("这个讲得清楚 " + tag)
        assertTrue("标签没了", out.contains(tag))
        assertTrue("标签里的时刻没了", out.contains("[00:00-00:05]"))
        assertTrue("正文没补句号", out.startsWith("这个讲得清楚。"))
    }

    /** 已经有句号的句子不动。 */
    @Test
    fun 已有句号不动() {
        assertEquals("动了", "今天讲了三个要点。", SpokenPolish.polishLine("今天讲了三个要点。"))
    }

    /** 标题不是句子，不动。 */
    @Test
    fun 标题不动() {
        assertEquals("动了", "## 第一章", SpokenPolish.polishLine("## 第一章"))
    }

    /** 列表不是句子，不动。 */
    @Test
    fun 列表不动() {
        assertEquals("动了", "- 第一点", SpokenPolish.polishLine("- 第一点"))
    }

    /** 图片行不动：动了链接就坏了。 */
    @Test
    fun 图片行不动() {
        val line = "![画面](http://x/1.jpg)"
        assertEquals("动了", line, SpokenPolish.polishLine(line))
    }

    /** 长句切开并补句号。 */
    @Test
    fun 长句切开() {
        val text = "第一句话讲的是注意力机制第二句话讲的是位置编码第三句话讲的是训练方法第四句话讲的是评估指标"
        val out = SpokenPolish.polishLine(text)
        assertTrue("没切开", out.count { it == '。' } >= 2)
        assertTrue("结尾不对", out.endsWith("。"))
    }

    /** 切口尽量落在逗号后面。 */
    @Test
    fun 在逗号处断开() {
        val text = "第一句话讲的是注意力机制，第二句话讲的是位置编码，第三句话讲的是训练方法，第四句话讲的是评估指标"
        val out = SpokenPolish.polishLine(text)
        assertTrue("没在逗号处断", out.contains("，。"))
        assertTrue("结尾不对", out.endsWith("评估指标。"))
    }

    /** 空行留着。 */
    @Test
    fun 空行留着() {
        assertEquals("结构变了", "第一行。\n\n第二行。", SpokenPolish.polish("第一行\n\n第二行"))
    }

    /** 多行的行数不变。 */
    @Test
    fun 行数不变() {
        val out = SpokenPolish.polish("第一行\n第二行\n第三行")
        assertEquals("行数变了", 3, out.split('\n').size)
    }

    /** 中文标点前后不留空格。 */
    @Test
    fun 标点前后不留空格() {
        assertEquals("没收拾干净", "你好，世界", SpokenPolish.squeeze("你好 ，世界"))
    }

    /** 连着的空格压成一格。 */
    @Test
    fun 连着空格压一格() {
        assertEquals("没压", "你好 世界", SpokenPolish.squeeze("你好    世界"))
    }

    /** 删口头禅后行首留下的逗号要清掉。 */
    @Test
    fun 行首逗号清掉() {
        assertEquals("行首逗号还在", "那个方法很好。", SpokenPolish.polishLine("嗯，那个方法很好"))
    }

    /** 数一数删了几个口头禅。 */
    @Test
    fun 数口头禅() {
        val stats = SpokenPolish.analyze("嗯，呃，这个方法很好")
        assertEquals("数错了", 2, stats.fillersRemoved)
    }

    /** 数一数压掉了几个字。 */
    @Test
    fun 数重复字() {
        val stats = SpokenPolish.analyze("我我觉得这个对")
        assertEquals("数错了", 1, stats.duplicatesRemoved)
    }

    /** 数一数补了几个句号。 */
    @Test
    fun 数句号() {
        val stats = SpokenPolish.analyze("今天讲了两个要点")
        assertEquals("数错了", 1, stats.punctuationAdded)
    }

    /** 一句话说明改了什么。 */
    @Test
    fun 改了什么说清楚() {
        val text = "嗯，我我觉得这个方法很好"
        val summary = SpokenPolish.analyze(text).summary()
        assertTrue("没说口头禅", summary.contains("口头禅"))
        assertTrue("没说重复", summary.contains("重复"))
    }

    /** 没得改的时候就说没得改。 */
    @Test
    fun 没得改() {
        assertEquals("不对", "没改出东西来", SpokenPolish.analyze("").summary())
    }

    /** 空文本不崩。 */
    @Test
    fun 空文本() {
        assertEquals("不对", "", SpokenPolish.polish(""))
        assertEquals("不对", "", SpokenPolish.polish("   "))
    }

    /** 英文不受影响。 */
    @Test
    fun 英文不受影响() {
        assertEquals("英文被改了", "Hello world。", SpokenPolish.polishLine("Hello world"))
    }

    /** 叠着的标点压成一个。 */
    @Test
    fun 叠标点压一个() {
        assertEquals("没压", "，好", SpokenPolish.stripFillers("嗯，，，好"))
    }

    /** 上限传零就按默认四十字切。 */
    @Test
    fun 上限传零用默认() {
        val out = SpokenPolish.polishLine("啊".repeat(100), maxChars = 0)
        assertTrue("切得不对", out.count { it == '。' } == 3)
    }

    /** 口语改完还是能读的。 */
    @Test
    fun 改完还是能读() {
        val text = "嗯，呃，就是说这个方法就是说很好用"
        val out = SpokenPolish.polish(text)
        assertFalse("还有口头禅", out.contains("嗯"))
        assertFalse("还有口头禅", out.contains("就是说"))
        assertTrue("没有句号", out.endsWith("。"))
    }

    /** 一整篇一起改，行数不变、标签不丢。 */
    @Test
    fun 整篇一起改() {
        val tag = "<span class=\"ts\" data-t0=\"0\" data-t1=\"5000\">[00:00-00:05]</span>"
        val text = "嗯第一行 " + tag + "\n第二行"
        val out = SpokenPolish.polish(text)
        assertEquals("行数变了", 2, out.split('\n').size)
        assertTrue("标签丢了", out.contains(tag))
        assertFalse("口头禅还在", out.contains("嗯"))
    }
}
