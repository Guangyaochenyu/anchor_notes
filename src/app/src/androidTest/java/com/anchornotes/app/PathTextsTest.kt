package com.anchornotes.app

import org.junit.Assert.assertEquals
import org.junit.Test

/** 八路文本按音频分片对齐的纯逻辑测试。 */
class PathTextsTest {

    @Test
    fun referencesAreFullTextsWhenNothingCommitted() {
        val paths = PathTexts(3)
        paths.recordChunk(0, 0, "今天天气")
        paths.recordChunk(1, 0, "今天天汽")
        paths.recordChunk(2, 0, "今天天气")
        assertEquals(listOf("今天天汽", "今天天气"), paths.references(0))
    }

    @Test
    fun referencesSkipWhatTheFirstPathAlreadyCommitted() {
        val paths = PathTexts(3)
        paths.recordChunk(0, 0, "今天天气")
        paths.recordChunk(1, 0, "今天天汽")
        paths.recordChunk(2, 0, "今天天气")
        paths.recordChunk(0, 1, "今天天气很好我们")
        paths.recordChunk(1, 1, "今天天汽很好我们")
        paths.recordChunk(2, 1, "今天天气很好咱们")
        // 第一路定稿了前 4 个字：各路从那一刻自己的长度往后取
        assertEquals(listOf("很好我们", "很好咱们"), paths.references(4))
    }

    @Test
    fun laggingPathHasNoReference() {
        val paths = PathTexts(2)
        paths.recordChunk(0, 0, "今天天气")
        paths.recordChunk(1, 0, "今天天汽")
        paths.recordChunk(0, 1, "今天天气很好")
        // 第二路还没喂到第 1 个分片：这一段它没有可参考的内容
        assertEquals(listOf(""), paths.references(4))
    }

    @Test
    fun referenceFollowsTheChunkWhenThePathWasLate() {
        val paths = PathTexts(2)
        paths.recordChunk(0, 0, "第一个利用罗尔中子为地")
        paths.recordChunk(1, 0, "")
        paths.recordChunk(0, 1, "第一个利用罗尔中子为地证明含有中止可赛的等式就是含有这种")
        paths.recordChunk(1, 1, "第一个利用罗尔中值定理简称罗尔定理证明含有中值可赛的等式就是含有这种")
        val chunk = "证明含有中止可赛的等式就是含有这种"
        // 第二路在那一刻还没有字（结果晚到）：不给原文就只能从它开头取，把上一块的内容也带进来
        assertEquals(listOf("第一个利用罗尔中值定理"), paths.references(11, 11))
        // 给了这一块的原文：按内容对上去，只给这一块对应的参考
        assertEquals(listOf("证明含有中值可赛的等式"), paths.references(11, 11, chunk))
    }

    @Test
    fun referenceIsEstimatedWhenThePathHadNoTextYet() {
        val paths = PathTexts(2)
        paths.recordChunk(0, 0, "好点我的我")
        paths.recordChunk(1, 0, "")
        paths.recordChunk(0, 1, "好点我的我肯爱谁")
        paths.recordChunk(1, 1, "")
        paths.recordChunk(0, 2, "好点我的我肯爱谁今天我们来讲第四讲")
        paths.recordChunk(1, 2, "Hello, world, what can I say? Today we start lecture four.")
        // 第一路第 8 个字之后：第二路在第 1 个分片时还没有字，第 2 个分片才一起到，按时间比例估在全文一半处
        // 两种语言一个字都对不上：还是用估出来的位置，不从头取
        assertEquals(listOf(" Today we start lecture four."), paths.references(8, 100, "肯爱谁今天我们"))
    }

    @Test
    fun anchorOffsetMarksWhereTheChunkStarts() {
        val paths = PathTexts(2)
        paths.recordChunk(0, 0, "前面一段多余的话")
        paths.recordChunk(1, 0, "")
        paths.recordChunk(0, 1, "前面一段多余的话证明含有中止可赛的等式就是含有这种")
        paths.recordChunk(1, 1, "前面一段多余的话证明含有中值可赛的等式就是含有这种")
        val anchor = "前面一段多余的话证明含有中止可赛的等式"
        // 对齐的是带上前文的那一段；这一块从 anchor 的第 8 个字开始
        assertEquals(listOf("证明含有中值可赛的等式"), paths.references(8, 11, anchor, 8))
        // 不给偏移：前文也被当成这一块的参考
        assertEquals(listOf("前面一段多余的话证明含"), paths.references(8, 11, anchor))
    }

    @Test
    fun finalTextUpdatesWithoutTouchingChunks() {
        val paths = PathTexts(2)
        paths.recordChunk(0, 0, "今天天气")
        paths.recordChunk(1, 0, "今天天汽")
        paths.recordText(0, "今天天气很好")
        paths.recordText(1, "今天天汽很好")
        assertEquals("今天天气很好", paths.text(0))
        assertEquals(listOf("今天天汽很好"), paths.references(0))
    }

    @Test
    fun resetClearsEverything() {
        val paths = PathTexts(2)
        paths.recordChunk(0, 0, "今天天气")
        paths.recordChunk(1, 0, "今天天汽")
        paths.reset()
        assertEquals("", paths.text(0))
        assertEquals(listOf(""), paths.references(0))
    }

    @Test
    fun outOfRangePathIsIgnored() {
        val paths = PathTexts(2)
        paths.recordChunk(5, 0, "不该进来")
        paths.recordText(-1, "不该进来")
        assertEquals("", paths.text(0))
        assertEquals("", paths.text(1))
    }
}
