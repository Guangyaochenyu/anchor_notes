package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Calendar

/**
 * 每日复习：今天该复习哪几张、欠着的算几张、连续几天没断。
 */
@RunWith(AndroidJUnit4::class)
class DailyReviewTest {

    /** 固定一个「现在」，测试不跟真时钟走。 */
    private val now = 1_735_000_000_000L

    /** 今天零点（本地时区）。 */
    private val today0 = DailyReview.startOfDay(now)

    /** 今天过了一半的时刻：一定是今天的，而且不晚于现在。 */
    private val midToday = (today0 + now) / 2

    /** 一张卡：到期时刻、上次复习时刻、复习次数都能自己定。 */
    private fun card(
        id: String,
        dueAt: Long,
        lastAt: Long = today0 - SrsScheduler.DAY_MS,
        reps: Int = 1,
    ): SrsScheduler.Card = SrsScheduler.Card(
        id = id,
        question = "问题 $id",
        answer = "答案 $id",
        atMs = 0L,
        stability = 5.0,
        difficulty = 5.0,
        dueAt = dueAt,
        lastAt = lastAt,
        reps = reps,
        lapses = 0,
    )

    /** 新卡：一次都没复习过。 */
    private fun fresh(id: String, dueAt: Long): SrsScheduler.Card =
        card(id, dueAt, lastAt = dueAt, reps = 0)

    /** N 个日历天前的零点：跨夏令时也数得准。 */
    private fun daysAgo(days: Int): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = today0
        cal.add(Calendar.DAY_OF_MONTH, -days)
        return cal.timeInMillis
    }

    /** 到期的卡进今天的清单，顺序按到期先后。 */
    @Test
    fun 到期的卡进今天的清单且按到期先后排序() {
        val early = card("early", midToday - 1000L)
        val mid = card("mid", midToday)
        val late = card("late", midToday + 1000L)
        val p = DailyReview.plan(listOf(late, early, mid), now)
        assertEquals(3, p.cards.size)
        assertEquals(listOf("early", "mid", "late"), p.cards.map { it.id })
        assertEquals(3, p.due)
        assertEquals(0, p.overdue)
    }

    /** 超过 limit 的卡被截断：只留最早到期的那些。 */
    @Test
    fun 超过limit的卡被截断() {
        val cards = (0 until 7).map { card("c$it", midToday + it * 100L) }
        val p = DailyReview.plan(cards, now, limit = 3)
        assertEquals(3, p.cards.size)
        assertEquals(listOf("c0", "c1", "c2"), p.cards.map { it.id })
    }

    /** 新卡最多占一半：老卡先占位置，新卡挤不进去。 */
    @Test
    fun 新卡最多占一半老卡优先() {
        val old1 = card("old1", midToday - 2000L)
        val old2 = card("old2", midToday - 1000L)
        val freshCards = (0 until 5).map { fresh("f$it", midToday) }
        val all = listOf(freshCards[0], old1, freshCards[1], old2) + freshCards.drop(2)
        val p = DailyReview.plan(all, now, limit = 4)
        // 老卡在前
        assertEquals("old1", p.cards[0].id)
        assertEquals("old2", p.cards[1].id)
        // 四张里最多两张新卡
        assertEquals(2, p.fresh)
        assertEquals(4, p.cards.size)
    }

    /** 新卡最多只进 limit 的一半：位置不能被新卡吃光。 */
    @Test
    fun 新卡最多只进limit的一半() {
        val cards = (0 until 6).map { fresh("f$it", midToday) }
        val p = DailyReview.plan(cards, now, limit = 5)
        assertEquals(2, p.cards.size)
        assertEquals(2, p.fresh)
        // 位置没被新卡吃光：清单里没塞满 limit
        assertTrue(p.cards.size < 5)
    }

    /** overdue 算得对：过期算欠着，当天到期不算欠着。 */
    @Test
    fun overdue的张数算对() {
        val late = card("overdue", today0 - 1000L)
        val today = card("today", midToday)
        val p = DailyReview.plan(listOf(late, today), now)
        assertEquals(1, p.overdue)
        assertEquals(2, p.due)
        assertEquals(0, p.fresh)
        // 欠着的排前面
        assertEquals("overdue", p.cards[0].id)
    }

    /** startOfDay 给的是今天零点（本地时区）。 */
    @Test
    fun startOfDay返回当天零点() {
        val s = DailyReview.startOfDay(now)
        assertTrue(s <= now)
        // 零点再算一次还是零点
        assertEquals(s, DailyReview.startOfDay(s))
        // 当天之内都算同一个零点
        assertEquals(s, DailyReview.startOfDay(s + 12 * 3600_000L))
        // 墙上时间就是零点
        val cal = Calendar.getInstance()
        cal.timeInMillis = s
        assertEquals(0, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals(0, cal.get(Calendar.MINUTE))
        assertEquals(0, cal.get(Calendar.SECOND))
    }

    /** daysSince 算得对：按日历天算，不是按 24 小时算。 */
    @Test
    fun daysSince算得对() {
        assertEquals(0, DailyReview.daysSince(card("a", midToday, lastAt = today0), now))
        assertEquals(1, DailyReview.daysSince(card("b", midToday, lastAt = daysAgo(1)), now))
        assertEquals(3, DailyReview.daysSince(card("c", midToday, lastAt = daysAgo(3)), now))
    }

    /** 连续复习的天数算得对。 */
    @Test
    fun streak连续天数算得对() {
        val today = card("t", midToday + 1000L, lastAt = today0 + 3600_000L, reps = 1)
        val yesterday = card("y", midToday + 1000L, lastAt = daysAgo(1), reps = 1)
        val before = card("b", midToday + 1000L, lastAt = daysAgo(2), reps = 1)
        // 今天、昨天、前天都复习过：连续三天
        assertEquals(3, DailyReview.streak(listOf(today, yesterday, before), now))
        // 今天还没复习：昨天复习过就不算断
        assertEquals(2, DailyReview.streak(listOf(yesterday, before), now))
        // 只有前天复习过：已经断了
        assertEquals(0, DailyReview.streak(listOf(before), now))
    }

    /** 新卡不算复习过：它是被建起来的那天，不是被人复习的那天。 */
    @Test
    fun 新卡不算复习过() {
        assertEquals(0, DailyReview.streak(listOf(fresh("f", midToday + 1000L)), now))
    }

    /** 摘要里有「今天」和张数。 */
    @Test
    fun summary里有今天和张数() {
        val p = DailyReview.plan(listOf(card("a", midToday), card("b", today0 - 1000L)), now)
        val text = DailyReview.summary(p, now)
        assertTrue(text.contains("今天"))
        assertTrue(text.contains("${p.cards.size}"))
        assertTrue(text.contains("欠着"))
        assertTrue(text.contains("新卡"))
        assertTrue(text.contains("${p.overdue}"))
    }

    /** 没有到期卡时，提示说「今天没有该复习的」。 */
    @Test
    fun reminder在没有到期卡时说今天没有该复习() {
        // 只有还没到期的新卡：今天没有该复习的
        val p = DailyReview.plan(listOf(fresh("f", now + 100_000L)), now)
        assertEquals(0, p.due)
        assertTrue(DailyReview.reminder(p).contains("今天没有该复习的"))
        // 有到期卡：说清楚有几张
        val p2 = DailyReview.plan(listOf(card("a", midToday), card("b", midToday)), now)
        assertTrue(DailyReview.reminder(p2).contains("今天有"))
        assertTrue(DailyReview.reminder(p2).contains("${p2.due}"))
    }

    /** nextDue 找到最早到期的那张。 */
    @Test
    fun nextDue找到最早到期的那张() {
        val cards = listOf(
            card("a", now + 50_000L),
            card("b", now + 10_000L),
            card("c", now + 90_000L),
        )
        assertEquals(now + 10_000L, DailyReview.nextDue(cards, now))
        // 已经过期的卡不算「下次」，它们属于今天该补的
        assertEquals(now + 10_000L, DailyReview.nextDue(listOf(card("d", now - 1000L)) + cards, now))
        // 没有卡就是没有下次
        assertNull(DailyReview.nextDue(emptyList(), now))
    }

    /** 还没到期的新卡也进今天的清单：抽出来的卡不等人。 */
    @Test
    fun 还没到期的新卡也进今天的清单() {
        val p = DailyReview.plan(listOf(fresh("f", now + 100_000L)), now)
        assertEquals(1, p.cards.size)
        assertEquals(1, p.fresh)
        assertEquals(0, p.due)
    }

    /** limit 给零就是今天不过卡。 */
    @Test
    fun limit为零时清单为空() {
        val p = DailyReview.plan(listOf(card("a", midToday)), now, limit = 0)
        assertEquals(0, p.cards.size)
        assertEquals(0, p.due)
        assertEquals(0, p.fresh)
    }
}
