package com.anchornotes.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 逐字对比与结果把关的纯逻辑测试，不需要模型。 */
class TextDiffTest {

    @Test
    fun identicalTextHasNoMarks() {
        assertEquals(
            listOf(DiffSpan(DiffOp.KEEP, "今天天气很好")),
            TextDiff.diff("今天天气很好", "今天天气很好"),
        )
    }

    @Test
    fun correctionShowsDeleteThenInsert() {
        val spans = TextDiff.diff("今天天汽很好", "今天天气很好。")
        val text = spans.joinToString("") { it.text }
        assertTrue("拼起来应该包含删除和新增", text.contains("汽") && text.contains("气"))
        assertTrue(spans.any { it.op == DiffOp.DELETE && it.text.contains("汽") })
        assertTrue(spans.any { it.op == DiffOp.INSERT && it.text.contains("气") })
        assertTrue("句号是新增", spans.any { it.op == DiffOp.INSERT && it.text.contains("。") })
    }

    @Test
    fun splitKeepsBothSidesAligned() {
        val raw = "第一个句子。第二个句子还没有说完"
        val opt = "第一个句子。第二个句子还没说完"
        val split = TextDiff.splitAt(raw, opt, 6)
        assertEquals("第一个句子。", split.rawHead)
        assertEquals("第一个句子。", split.optHead)
        assertEquals(raw.substring(6), split.rawTail)
        assertEquals(opt.substring(6), split.optTail)
    }

    @Test
    fun promptCoversTheRulesThatMatter() {
        val prompt = SynthProtocol.system()
        assertTrue("不换同义词", prompt.contains("不换同义词"))
        assertTrue("要交代参考怎么用", prompt.contains("【参考】"))
        assertTrue("公式也在这一个请求里", prompt.contains("行内 LaTeX"))
        assertTrue("要按读音纠正", prompt.contains("按读音纠正错别字"))
        assertTrue("术语按表里的写法", prompt.contains("【术语表】里的词按表里的写法写"))
    }

    @Test
    fun cleanStripsLabelsAndQuotes() {
        assertEquals("你好。", SynthText.clean("  校对后：“你好。”  "))
        assertEquals("你好。", SynthText.clean("原文：你好。"))
    }

    @Test
    fun cleanRemovesListFormatting() {
        assertEquals(
            "第一部分：两种提醒第一个利用罗尔定理",
            SynthText.clean("第一部分：两种提醒\n1. 第一个利用罗尔定理"),
        )
    }

    @Test
    fun implausibleOutputIsRejected() {
        // 原文要够长（20 字以上）才会走"和原文对不上"的判定
        val raw = "今天天汽很好我们一起出去走走吧，顺便去公园看看花"
        assertTrue(SynthText.plausible(raw, "今天天气很好，我们一起出去走走吧。"))
        assertFalse(SynthText.plausible(raw, ""))
        assertNotNull(
            "长度差太多、又和原文对不上，说明模型在自由发挥",
            SynthText.reject(
                "今天的天气非常好，我们一起出去散步吧，你觉得怎么样呢？要不要再叫上几个人一起走？",
                raw,
            ),
        )
    }

    @Test
    fun explanationAndLoopsAreRejected() {
        val raw = "我们今天讲微分终止定理"
        assertNull("正常输出不该被拒", SynthText.reject("我们今天讲微分中值定理。", raw))
        assertNull(
            "写说明的输出截掉说明后还能用",
            SynthText.reject("我们今天讲微分中值定理。（注：原文里是同音错字，已修正。）", raw),
        )
        assertNotNull(
            "复读的输出不能用",
            SynthText.reject("今天跟你们讲个，今天我们讲个，".repeat(12), raw),
        )
        assertNotNull(
            "把术语表抄进输出不能用",
            SynthText.reject(
                "我们今天讲微分中值定理、罗尔定理、拉格朗日中值定理。",
                raw,
                listOf("微分中值定理", "罗尔定理", "拉格朗日中值定理"),
            ),
        )
    }

    @Test
    fun copiedExamplesAreRejected() {
        val raw = "有中止可赛的人次就是还有这种可算可赛叫中子可为什么叫宗子因为可赛建于什么可赛建于"
        assertNotNull(
            "照抄提示词里的示例不能用",
            SynthText.reject("今天天气很好，我们一起出去走走吧。我跟你们讲讲啊，今天我们讲个万能公式。", raw),
        )
        assertNull(
            "正常校对不该被拒",
            SynthText.reject(
                "有中止可赛的人次，就是还有这种可算可赛叫中子可，为什么叫宗子？因为可赛建于什么，可赛建于。",
                raw,
            ),
        )
    }

    @Test
    fun trailingExplanationIsCutNotRejected() {
        val raw = "我们今天讲微分终止定理"
        val text = "我们今天讲微分中值定理。\n术语：微分中值定理"
        assertNull("说明会被截掉，不用整段作废", SynthText.reject(text, raw))
        assertEquals("我们今天讲微分中值定理。", SynthText.clean(text, raw))
        assertTrue(
            "原文里本来就有这个字样时不该截",
            SynthText.clean("术语：微分中值定理", "术语：微分中值定理").contains("术语"),
        )
    }

    @Test
    fun lineBreaksAreJoinedNotRejected() {
        // 模型喜欢一句一行：换行不算自由发挥，接回一段就行
        val raw = "好同学们大家好那今天我们来讲第四讲微分终止定理"
        val text = "好同学们大家好，那今天我们来讲第四讲微分中值定理。\n分两部分来讲。\n第一部分：两种题型。"
        assertNull(SynthText.reject(text, raw))
        assertEquals(
            "好同学们大家好，那今天我们来讲第四讲微分中值定理。分两部分来讲。第一部分：两种题型。",
            SynthText.clean(text),
        )
    }

    @Test
    fun budgetLeavesRoomForThinking() {
        val raw = "今天天汽很好我们一起出去走走吧"
        assertTrue(SynthProtocol.maxTokens(raw, true) >= raw.length * 4 + 1024)
        assertTrue(SynthProtocol.maxTokens(raw, false) >= raw.length * 4 + 1024)
    }
}
