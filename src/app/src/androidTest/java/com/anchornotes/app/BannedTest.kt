package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 违禁词库：命中检测、压低可信度、显示时换成星号。 */
@RunWith(AndroidJUnit4::class)
class BannedTest {

    /** 依次是：确认过、没看过、新增、删除。 */
    private val colors = intArrayOf(
        0xFF000000.toInt(),
        0xFF888888.toInt(),
        0xFF00AA00.toInt(),
        0xFFFF0000.toInt(),
    )

    @Test
    fun findsTheBannedWord() {
        val bank = BannedBank.of(listOf("我是你爹"))
        val hits = bank.hits("今天天气很好我是你爹我们出发")
        assertEquals("命中一处", 1, hits.size)
        assertEquals("位置对", 6, hits[0].first)
        assertEquals("长度对", 4, hits[0].last - hits[0].first + 1)
    }

    @Test
    fun longerWordWins() {
        val bank = BannedBank.of(listOf("你爹", "我是你爹"))
        val hits = bank.hits("我是你爹")
        assertEquals("只命中一处", 1, hits.size)
        assertEquals("长的那个说了算", 0, hits[0].first)
        assertEquals("四个字", 4, hits[0].last - hits[0].first + 1)
    }

    @Test
    fun noOverlapBetweenHits() {
        val bank = BannedBank.of(listOf("你爹", "我是你爹"))
        val hits = bank.hits("我是你爹你爹")
        assertEquals("长的那个一处，后面那个短的另算一处", 2, hits.size)
        assertEquals("第一处是长的那个", 0, hits[0].first)
        assertEquals("第二处是后面独立的短词", 4, hits[1].first)
    }

    @Test
    fun cleanTextHasNoHit() {
        val bank = BannedBank.of(listOf("我是你爹"))
        assertTrue("干净的文本不该命中", bank.hits("今天天气很好").isEmpty())
    }

    @Test
    fun bannedWordIsShownAsStars() {
        val service = newService()
        service.setBannedBank(BannedBank.of(listOf("我是你爹")))
        service.append("今天天气很好我是你爹我们出发")
        service.processPending()
        val (spans, confidence) = service.buildSpans()
        val text = spans.joinToString("") { it.text }
        assertFalse("违禁词不能原样显示", text.contains("我是你爹"))
        assertTrue("要换成三个星号", text.contains("***"))
        assertEquals("打码之后前后照旧", "今天天气很好***我们出发", text)
        assertEquals("可信度数组要一个字对一个", text.length, confidence.size)
    }

    @Test
    fun modelAddedWordIsAlsoMasked() {
        val service = newService()
        service.setBannedBank(BannedBank.of(listOf("我是你爹")))
        service.append("今天天气很好")
        service.processPending()
        val version = service.snapshot().version
        service.submit(SubtitlePatch(version, 2, "天气", "天气我是你爹", service.snapshot().epoch))
        service.processPending()
        val (spans, _) = service.buildSpans()
        val text = spans.joinToString("") { it.text }
        val detail = "实际=[" + text + "] 片段=[" +
            spans.joinToString("|") { "${it.op}:${it.text}" } + "]"
        assertFalse("模型新加的违禁词也要打码 " + detail, text.contains("我是你爹"))
        assertTrue("要换成三个星号 " + detail, text.contains("***"))
    }

    @Test
    fun rewrittenTextNoLongerMasked() {
        val service = newService()
        service.setBannedBank(BannedBank.of(listOf("我是你爹")))
        service.append("今天我是你爹天气")
        service.processPending()
        val version = service.snapshot().version
        val epoch = service.snapshot().epoch
        service.submit(SubtitlePatch(version, 2, "我是你爹", "我是你爹说的", epoch))
        service.processPending()
        val (spans, _) = service.buildSpans()
        val text = spans.joinToString("") { it.text }
        assertTrue("原文还在就还是打码", text.contains("***"))
        assertFalse("不能露出违禁词", text.contains("我是你爹"))
    }

    @Test
    fun bannedWordLowersConfidence() {
        val ledger = ConfidenceLedger()
        ledger.setBase("今天我是你爹天气")
        val before = ledger.posterior(2)
        ledger.addBannedPenalty(2, 6)
        assertTrue("命中之后可信度要掉", ledger.posterior(2) < before)
        assertEquals("还要掉到最低才轮得到复核", 2, ledger.lowestUnchecked(0, 8, 1))
    }

    @Test
    fun bannedPenaltyIsNotCountedTwice() {
        val ledger = ConfidenceLedger()
        ledger.setBase("我是你爹")
        ledger.addBannedPenalty(0, 4)
        val once = ledger.posterior(0)
        ledger.addBannedPenalty(0, 4)
        assertEquals("同一个字不重复压", once, ledger.posterior(0), 0.0001f)
    }

    @Test
    fun modelKeepingTheWordRaisesItBack() {
        val ledger = ConfidenceLedger()
        ledger.setBase("我是你爹")
        ledger.addBannedPenalty(0, 4)
        val low = ledger.posterior(0)
        ledger.addVerdict(0, true)
        assertTrue("模型确认说过，可信度要回升", ledger.posterior(0) > low)
    }

    @Test
    fun onePathIsNotEnoughToCount() {
        val tally = VoteTally(2)
        tally.cast(0, true)
        assertTrue("只有一路表态还不能作数", tally.resolve(10).isEmpty())
    }

    @Test
    fun twoAgreeingPathsCountAsOneVote() {
        val tally = VoteTally(2)
        tally.cast(0, true)
        tally.cast(0, true)
        val votes = tally.resolve(10)
        assertEquals("合成一票", 1, votes.size)
        assertTrue("两路都认就是认同", votes[0].agree)
    }

    @Test
    fun majorityWinsButTieDoesNot() {
        val tally = VoteTally(2)
        tally.cast(0, true)
        tally.cast(0, true)
        tally.cast(0, false)
        val votes = tally.resolve(10)
        assertTrue("两路认同一路不认同，严格过半算认同", votes[0].agree)
    }

    @Test
    fun tieIsNotAgreement() {
        val tally = VoteTally(2)
        tally.cast(0, true)
        tally.cast(0, false)
        val votes = tally.resolve(10)
        assertEquals("也要合出一票", 1, votes.size)
        assertFalse("平局不算认同", votes[0].agree)
    }

    @Test
    fun oneVoteIsNeverCountedTwice() {
        val tally = VoteTally(2)
        tally.cast(0, true)
        tally.cast(0, true)
        assertEquals(1, tally.resolve(10).size)
        assertTrue("合过票的位置不再来第二票", tally.resolve(10).isEmpty())
    }

    @Test
    fun sameSourcePathsDoNotStackUp() {
        // 四路都是同一个模型，一起听错的时候不能当成四票
        val stacked = ConfidenceLedger()
        stacked.setBase("我是你爹")
        repeat(4) { stacked.addVote(0, true) }
        val merged = ConfidenceLedger()
        merged.setBase("我是你爹")
        merged.addVote(0, true)
        assertTrue(
            "合成一票之后分要低得多",
            merged.posterior(0) < stacked.posterior(0),
        )
        assertTrue("但还是比先验高", merged.posterior(0) > 0.75f)
    }

    private fun newService(): SubtitleService =
        SubtitleService(colors) { _, _ -> }
}