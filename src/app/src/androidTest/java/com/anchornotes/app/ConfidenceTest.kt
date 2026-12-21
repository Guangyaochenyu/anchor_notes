package com.anchornotes.app

import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 字级置信度：账本的贝叶斯累加、多路对齐、渲染时的透明度。 */
@RunWith(AndroidJUnit4::class)
class ConfidenceTest {

    /** 依次是：确认过、没看过、新增、删除。 */
    private val colors = intArrayOf(
        0xFF000000.toInt(),
        0xFF888888.toInt(),
        0xFF00AA00.toInt(),
        0xFFFF0000.toInt(),
    )

    @Test
    fun priorIsTheSameEverywhere() {
        val ledger = ConfidenceLedger()
        ledger.setBase("今天天气很好")
        assertEquals(0.75f, ledger.posterior(0), 0.001f)
        assertEquals(0.75f, ledger.posterior(4), 0.001f)
    }

    @Test
    fun agreeingPathsRaiseConfidence() {
        val ledger = ConfidenceLedger()
        ledger.setBase("今天天气很好")
        val before = ledger.posterior(0)
        repeat(4) { ledger.addVote(0, true) }
        assertTrue("四路都一致，可信度要明显上升", ledger.posterior(0) > before)
        assertTrue("而且要接近确定", ledger.posterior(0) > 0.95f)
    }

    @Test
    fun disagreeingPathsLowerConfidence() {
        val ledger = ConfidenceLedger()
        ledger.setBase("今天天气很好")
        val before = ledger.posterior(0)
        repeat(4) { ledger.addVote(0, false) }
        assertTrue("四路都不认，可信度要掉下去", ledger.posterior(0) < before)
        assertTrue("掉到很低才对", ledger.posterior(0) < 0.2f)
    }

    @Test
    fun modelVerdictCountsMoreThanOneVote() {
        val ledger = ConfidenceLedger()
        val one = ConfidenceLedger()
        ledger.setBase("今天天气很好")
        one.setBase("今天天气很好")
        ledger.addVote(0, true)
        one.addVote(0, true)
        ledger.addVerdict(0, true)
        assertTrue("模型判定比一路的票更重", ledger.posterior(0) > one.posterior(0))
    }

    @Test
    fun modelDroppingACharacterLowersIt() {
        val ledger = ConfidenceLedger()
        ledger.setBase("今天天气很好")
        val before = ledger.posterior(0)
        ledger.addVerdict(0, false)
        assertTrue("模型把这个字改掉了，可信度要下降", ledger.posterior(0) < before)
    }

    @Test
    fun termHitIsWeakEvidence() {
        val ledger = ConfidenceLedger()
        ledger.setBase("微分中值定理")
        val before = ledger.posterior(0)
        ledger.addTermHit(0)
        val after = ledger.posterior(0)
        assertTrue("术语命中要加分", after > before)
        assertTrue("但只是弱证据", after < 0.85f)
    }

    @Test
    fun growingTheBaseKeepsScores() {
        val ledger = ConfidenceLedger()
        ledger.setBase("今天天气")
        repeat(4) { ledger.addVote(0, true) }
        val scored = ledger.posterior(0)
        ledger.setBase("今天天气很好")
        assertEquals("往后长，分数留着", scored, ledger.posterior(0), 0.0001f)
        assertEquals("新长出来的字按先验", 0.75f, ledger.posterior(6), 0.001f)
    }

    @Test
    fun rewrittenBaseDropsTheOldScores() {
        val ledger = ConfidenceLedger()
        ledger.setBase("今天天气")
        repeat(4) { ledger.addVote(0, true) }
        ledger.setBase("明天气")
        assertEquals("第一个字被改写了，分数要重给", 0.75f, ledger.posterior(0), 0.001f)
    }

    @Test
    fun lowestUncheckedSkipsWhatWasJudged() {
        val ledger = ConfidenceLedger()
        ledger.setBase("今天天气很好")
        repeat(4) { ledger.addVote(0, true) }
        repeat(4) { ledger.addVote(1, false) }
        assertEquals("最低的是第二个字", 1, ledger.lowestUnchecked(0, 6, 1))
        ledger.markChecked(1, 2)
        assertTrue("判过的不再选", ledger.lowestUnchecked(0, 6, 1) != 1)
    }

    @Test
    fun alignerFindsTheChangedCharacter() {
        val aligner = PathAligner()
        val base = "今天天气很好我们一起出去走走"
        val other = "今天天汽很好我们一起出去走走"
        val votes = collect(aligner, base, other)
        assertEquals("只有一个字不一样", 1, votes.size)
        assertEquals("不一样的是第四个字", 3, votes[0].baseIndex)
        assertFalse("这一路不认这个字", votes[0].agree)
    }

    @Test
    fun alignerAcceptsIdenticalText() {
        val aligner = PathAligner()
        val text = "今天天气很好我们一起出去走走"
        assertTrue("两路一样就没有异议", collect(aligner, text, text).isEmpty())
    }

    @Test
    fun alignerMarksMissingCharacters() {
        val aligner = PathAligner()
        val base = "今天天气很好我们一起出去走走"
        val other = "今天很好我们一起出去走走"
        val votes = collect(aligner, base, other)
        assertTrue("漏掉的字要算异议", votes.isNotEmpty())
        assertTrue("都是不认", votes.none { it.agree })
    }

    @Test
    fun alignerKeepsUpWithGrowingText() {
        val aligner = PathAligner()
        val first = "今天天气很好"
        collect(aligner, first, first)
        val second = "今天天气很好我们开始讲第一讲"
        val votes = collect(aligner, second, second)
        assertTrue("长出来的部分也要对齐，不该有异议", votes.isEmpty())
    }

    @Test
    fun theSameCharacterIsNotCountedTwice() {
        val aligner = PathAligner()
        val base = "今天天气很好我们一起出去走走"
        val other = "今天天汽很好我们一起出去走走"
        assertEquals(1, collect(aligner, base, other).size)
        // 两边又长出一句：回头重对齐时，那个字不该再算一次
        val second = collect(aligner, base + "然后我们继续讲", other + "然后我们继续讲")
        assertTrue("同一个字不重复表态", second.none { it.baseIndex == 3 })
    }

    @Test
    fun unrelatedTextGetsNoVote() {
        val aligner = PathAligner()
        val votes = collect(
            aligner,
            "今天天气很好我们一起出去走走",
            "abcdefghijklmnopqrstuvwx",
        )
        assertTrue("对不上的内容不表态", votes.isEmpty())
    }

    @Test
    fun verifyUsesTheReviewModel() {
        val body = SynthProtocol.verifyBody(
            "今天天气很好",
            emptyList(),
            emptyList(),
            SynthModels.strongest(),
        )
        assertTrue("复核用 M3.1-Flash", body.contains("MiniMax-M3.1-Flash"))
        assertTrue(
            "M3.1-Flash 关不掉思考，只调等级",
            body.contains("\"reasoning_effort\":\"low\""),
        )
        assertTrue("正文预算要留够思考", body.contains("max_tokens"))
        assertTrue("不带 thinking，接口会拒", !body.contains("\"thinking\""))
    }

    @Test
    fun confidenceChangesTransparency() {
        val spans = listOf(DiffSpan(DiffOp.KEEP, "今天"))
        val confident = SubtitleRender.build(spans, colors, floatArrayOf(1f, 1f))
        val unsure = SubtitleRender.build(spans, colors, floatArrayOf(0f, 0f))
        assertTrue("越可信的字越凝实", alphaOf(confident) > alphaOf(unsure))
        assertEquals("完全可信就是不透明", 255, alphaOf(confident))
    }

    @Test
    fun transparencyKeepsTheColor() {
        val spans = listOf(DiffSpan(DiffOp.KEEP, "今天"))
        val marked = SubtitleRender.build(spans, colors, floatArrayOf(0.2f, 0.2f))
        val span = (marked as SpannableStringBuilder)
            .getSpans(0, marked.length, ForegroundColorSpan::class.java)
            .first() as ForegroundColorSpan
        assertEquals("颜色还是原来那个（黑色）", 0, span.foregroundColor and 0x00FFFFFF)
        assertTrue("只是变透明了", (span.foregroundColor ushr 24) < 255)
    }

    /** 把对齐器跑到底，把这一段的所有票收起来。 */
    private fun collect(aligner: PathAligner, base: String, other: String): List<PathVote> {
        val out = ArrayList<PathVote>()
        var result = aligner.align(base, other)
        while (result.advanced) {
            out.addAll(result.votes)
            result = aligner.align(base, other)
        }
        return out
    }

    /** 渲染出来的字最不透明的那个有多不透明。 */
    private fun alphaOf(marked: CharSequence): Int {
        val spans = (marked as SpannableStringBuilder)
            .getSpans(0, marked.length, ForegroundColorSpan::class.java)
        var alpha = 0
        for (span in spans) {
            val color = (span as ForegroundColorSpan).foregroundColor
            alpha = maxOf(alpha, color ushr 24)
        }
        return alpha
    }
}