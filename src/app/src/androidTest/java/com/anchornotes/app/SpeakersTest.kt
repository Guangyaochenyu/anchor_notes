package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 说话人分离：把逐字稿按人分开。
 */
@RunWith(AndroidJUnit4::class)
class SpeakersTest {

    /** 一句话。 */
    private fun say(startMs: Long, endMs: Long, text: String) =
        Speakers.Utterance(startMs, endMs, text)

    /** 一个时间戳标签：跟笔记里的一模一样。 */
    private fun stamp(t0: Long, t1: Long): String =
        "<span class=\"ts\" data-t0=\"" + t0 + "\" data-t1=\"" + t1 + "\">[00:01]</span>"

    /** 只取逐字稿，空文本的段不要。 */
    @Test
    fun 逐字稿变成句子() {
        val units = listOf(
            NoteTimeline.Unit(NoteTimeline.Kind.板书, "电容公式", 0, 1000L, 1000L),
            NoteTimeline.Unit(NoteTimeline.Kind.逐字稿, "同学们好", 0, 2000L, 4000L),
            NoteTimeline.Unit(NoteTimeline.Kind.逐字稿, "   ", 0, 5000L, 6000L),
            NoteTimeline.Unit(NoteTimeline.Kind.逐字稿, "今天讲什么", 0, 1000L, 1500L),
        )
        val list = Speakers.utterances(units)
        assertEquals("空白的和板书都不要", 2, list.size)
        assertEquals("按时间排", "今天讲什么", list[0].text)
        assertEquals(1000L, list[0].startMs)
        assertEquals("同学们好", list[1].text)
        assertEquals(2000L, list[1].startMs)
    }

    /** 中间空了很久：一定换了人。 */
    @Test
    fun 停顿很长就换人() {
        val list = Speakers.diarize(listOf(
            say(0L, 3000L, "老师开场"),
            say(20000L, 23000L, "同学提问"),
        ))
        assertEquals(2, list.size)
        assertEquals("说话人 1", list[0].speaker)
        assertEquals("说话人 2", list[1].speaker)
        assertEquals(0L, list[0].startMs)
        assertEquals(20000L, list[1].startMs)
    }

    /** 空得不多，而且这句说得够长：是同一个人接着说。 */
    @Test
    fun 说得够长就不换人() {
        val list = Speakers.diarize(listOf(
            say(0L, 3000L, "今天讲扩散模型"),
            say(3200L, 8000L, "先看它的定义"),
        ))
        assertEquals("同一个人就该是一段", 1, list.size)
        assertEquals("说话人 1", list[0].speaker)
        assertTrue("两句话都要留着：" + list[0].text, list[0].text.contains("今天讲扩散模型"))
        assertTrue("两句话都要留着：" + list[0].text, list[0].text.contains("先看它的定义"))
        assertEquals(0L, list[0].startMs)
        assertEquals(8000L, list[0].endMs)
    }

    /** 上一段还没说够长，这一句又短：多半是别人插话。 */
    @Test
    fun 短发言算别人插话() {
        val list = Speakers.diarize(listOf(
            say(0L, 1000L, "老师"),
            say(1100L, 2000L, "同学提问"),
        ))
        assertEquals(2, list.size)
        assertEquals("说话人 1", list[0].speaker)
        assertEquals("插话是另一个人", "说话人 2", list[1].speaker)

        // 插话过去，老师接着说：又回到说话人 1
        val three = Speakers.diarize(listOf(
            say(0L, 1000L, "老师"),
            say(1100L, 2000L, "同学提问"),
            say(2100L, 9000L, "老师接着讲"),
        ))
        assertEquals(3, three.size)
        assertEquals("说话人 1", three[0].speaker)
        assertEquals("说话人 2", three[1].speaker)
        assertEquals("说话人 1", three[2].speaker)
    }

    /** 编号按出现的先后排：说话人 1、说话人 2、说话人 3…… */
    @Test
    fun 说话人从一开始编号() {
        val list = Speakers.diarize(listOf(
            say(0L, 3000L, "第一段"),
            say(20000L, 23000L, "第二段"),
            say(40000L, 43000L, "第三段"),
        ))
        assertEquals(3, list.size)
        assertEquals("说话人 1", list[0].speaker)
        assertEquals("说话人 2", list[1].speaker)
        assertEquals("说话人 3", list[2].speaker)
    }

    /** 同一个人连着说的几句并成一段，不拆开。 */
    @Test
    fun 同一个人连着说合成一段() {
        val list = Speakers.diarize(listOf(
            say(0L, 5000L, "第一句"),
            say(5100L, 9000L, "第二句"),
            say(9100L, 14000L, "第三句"),
        ))
        assertEquals("合成一段", 1, list.size)
        assertEquals("说话人 1", list[0].speaker)
        assertEquals(0L, list[0].startMs)
        assertEquals(14000L, list[0].endMs)
    }

    /** 什么都没有就还什么都没有。 */
    @Test
    fun 空输入是空列表() {
        assertTrue(Speakers.utterances(emptyList()).isEmpty())
        assertTrue(Speakers.diarize(emptyList()).isEmpty())
        assertTrue(Speakers.turnsOf("").isEmpty())
        assertEquals("", Speakers.transcriptOf(emptyList()))
        assertEquals("", Speakers.export(emptyList()))
    }

    /** 标签写清是谁、从哪到哪。 */
    @Test
    fun 标签写清说话人和时刻() {
        val turn = Speakers.SpeakerTurn("说话人 1", 12000L, 45000L, "讲了什么")
        assertEquals("说话人 1 [00:12-00:45]", Speakers.label(turn))
    }

    /** 拼出来的逐字稿：每人一段。 */
    @Test
    fun 逐字稿拼成每人一段() {
        val turns = listOf(
            Speakers.SpeakerTurn("说话人 1", 0L, 3000L, "老师讲的"),
            Speakers.SpeakerTurn("说话人 2", 20000L, 23000L, "同学问的"),
        )
        val text = Speakers.transcriptOf(turns)
        assertTrue("第一段要有说话人：" + text, text.contains("说话人 1：老师讲的"))
        assertTrue("第二段要有说话人：" + text, text.contains("说话人 2：同学问的"))
        assertEquals("每人一段", 2, text.lines().size)
    }

    /** 导出的 Markdown：每段一行，带说话人和时刻。 */
    @Test
    fun 导出每段带说话人和时刻() {
        val turns = listOf(
            Speakers.SpeakerTurn("说话人 1", 12000L, 45000L, "扩散模型"),
            Speakers.SpeakerTurn("说话人 2", 20000L, 23000L, "举个例子"),
        )
        val md = Speakers.export(turns)
        assertTrue("第一行：" + md, md.contains("- **说话人 1** [00:12] 扩散模型"))
        assertTrue("第二行：" + md, md.contains("- **说话人 2** [00:20] 举个例子"))
        assertEquals("每段一行", 2, md.lines().size)
    }

    /** 备用入口：带时间戳的笔记也能解析出说话人。 */
    @Test
    fun 笔记能解析出说话人() {
        val md = "- 今天讲扩散模型 " + stamp(0L, 3000L) + "\n- 那我们开始吧 " + stamp(20000L, 23000L)
        val turns = Speakers.turnsOf(md)
        assertEquals(2, turns.size)
        assertEquals("说话人 1", turns[0].speaker)
        assertEquals("今天讲扩散模型", turns[0].text)
        assertEquals("说话人 2", turns[1].speaker)
        assertEquals("那我们开始吧", turns[1].text)
    }
}
