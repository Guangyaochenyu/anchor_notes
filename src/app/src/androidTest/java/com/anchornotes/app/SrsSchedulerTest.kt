package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 间隔重复调度：评分怎么换出下次复习的时间，今天该复习哪几张。
 */
@RunWith(AndroidJUnit4::class)
class SrsSchedulerTest {

    /** 固定一个「现在」，测试不跟真时钟走。 */
    private val now = 1_735_000_000_000L

    /** 一张新卡。 */
    private fun card(): SrsScheduler.Card =
        SrsScheduler.initial(now, "abc12345", "梯度下降 是什么？", "梯度下降是指沿负梯度方向更新参数的方法", 12000L)

    /** 新卡：稳定度、难度、到期时间都在合理范围。 */
    @Test
    fun 新卡的初始状态合理() {
        val c = card()
        assertTrue(c.stability > 0.0)
        assertTrue(c.stability.isFinite())
        assertTrue(c.difficulty in 1.0..10.0)
        assertEquals(0, c.reps)
        assertEquals(0, c.lapses)
        // 新卡今天就到期：抽出来的卡不能等到明天才第一次看
        assertEquals(now, c.dueAt)
    }

    /** 答对之后间隔变长：至少隔一天，不能立刻再问一遍。 */
    @Test
    fun 答对之后间隔变长() {
        val c = card()
        val good = SrsScheduler.schedule(c, SrsScheduler.GOOD, now)
        assertTrue(good.dueAt - now >= SrsScheduler.DAY_MS)
        assertTrue(good.reps == 1)
    }

    /** 连着答对，间隔一次比一次长：记住的东西才值得隔得越来越久。 */
    @Test
    fun 连着答对间隔越来越长() {
        val first = SrsScheduler.schedule(card(), SrsScheduler.GOOD, now)
        val second = SrsScheduler.schedule(first, SrsScheduler.GOOD, first.dueAt)
        assertTrue(second.dueAt - first.dueAt > first.dueAt - now)
        assertTrue(second.stability > first.stability)
    }

    /** 答错之后间隔变短：忘了的东西很快再见，别拖。 */
    @Test
    fun 答错之后间隔变短() {
        val c = card()
        val good = SrsScheduler.schedule(c, SrsScheduler.GOOD, now)
        val again = SrsScheduler.schedule(c, SrsScheduler.AGAIN, now)
        assertTrue(again.dueAt - now < good.dueAt - now)
    }

    /** 答错的卡忘了一次；答对的卡不算忘。 */
    @Test
    fun 答错的卡lapses加一() {
        val c = card()
        val again = SrsScheduler.schedule(c, SrsScheduler.AGAIN, now)
        assertEquals(1, again.lapses)
        assertEquals(1, again.reps)
        val good = SrsScheduler.schedule(c, SrsScheduler.GOOD, now)
        assertEquals(0, good.lapses)
    }

    /** 难度随评分单调变化：EASY < GOOD < HARD。 */
    @Test
    fun 难度随评分单调变化() {
        val c = card()
        val easy = SrsScheduler.schedule(c, SrsScheduler.EASY, now).difficulty
        val good = SrsScheduler.schedule(c, SrsScheduler.GOOD, now).difficulty
        val hard = SrsScheduler.schedule(c, SrsScheduler.HARD, now).difficulty
        assertTrue(easy < good)
        assertTrue(good < hard)
        assertTrue(easy >= 1.0)
        assertTrue(hard <= 10.0)
    }

    /** 间隔最少一天：十分钟后再问一遍只是折磨人。 */
    @Test
    fun 间隔最少一天() {
        val c = card()
        val ratings = intArrayOf(SrsScheduler.AGAIN, SrsScheduler.HARD, SrsScheduler.GOOD, SrsScheduler.EASY)
        for (rating in ratings) {
            val next = SrsScheduler.schedule(c, rating, now)
            assertTrue(next.dueAt - now >= SrsScheduler.DAY_MS)
        }
    }

    /** 非法评分按 AGAIN 处理：跟真答错一模一样，不留半截状态。 */
    @Test
    fun 非法评分按AGAIN处理() {
        val c = card()
        val again = SrsScheduler.schedule(c, SrsScheduler.AGAIN, now)
        assertEquals(again, SrsScheduler.schedule(c, 99, now))
        assertEquals(again, SrsScheduler.schedule(c, 0, now))
        assertEquals(again, SrsScheduler.schedule(c, -5, now))
    }

    /** 到期的卡才排进来，先到期的排前面。 */
    @Test
    fun due只返回到期的卡并按到期排() {
        val early = SrsScheduler.Card("a", "q1", "a1", 0L, 1.0, 5.0, now - 1000L, now - 2000L, 1, 0)
        val late = SrsScheduler.Card("b", "q2", "a2", 0L, 1.0, 5.0, now + 5000L, now - 1000L, 1, 0)
        val list = SrsScheduler.due(listOf(late, early), now)
        // late 还没到期：今天的清单里只有 early
        assertEquals(1, list.size)
        assertEquals("a", list[0].id)
        // 没到期的卡不进今天的清单
        assertTrue(SrsScheduler.due(listOf(late), now).isEmpty())
    }

    /** 保持率在 0 到 1 之间：刚复习完接近 1，久了就掉。 */
    @Test
    fun retention在零到一之间() {
        val c = card()
        val just = SrsScheduler.retention(c, c.lastAt)
        assertTrue(just > 0.99)
        val later = SrsScheduler.retention(c, c.lastAt + 365L * SrsScheduler.DAY_MS)
        assertTrue(later >= 0.0)
        assertTrue(later <= 1.0)
        assertTrue(later < just)
    }

    /** JSON 往返：存进去再读出来，还是同一张卡。 */
    @Test
    fun json往返一样() {
        val c = SrsScheduler.schedule(card(), SrsScheduler.GOOD, now)
        val text = SrsScheduler.toJson(c)
        val back = SrsScheduler.fromJson(text)
        assertNotNull(back)
        assertEquals(c, back)
    }

    /** 坏 JSON 一律读不出来：宁可没有复习进度，也不要错的。 */
    @Test
    fun 坏JSON返回空() {
        assertNull(SrsScheduler.fromJson(""))
        assertNull(SrsScheduler.fromJson("这不是 JSON"))
        assertNull(SrsScheduler.fromJson("{}"))
        assertNull(SrsScheduler.fromJson("{\"id\":\"a\"}"))
        assertNull(SrsScheduler.fromJson("{\"id\":\"a\",\"question\":\"q\",\"answer\":\"a\",\"atMs\":\"不是数字\"}"))
    }

    /** 导出的复习表：一眼看出问什么、什么时候该复习。 */
    @Test
    fun 导出的复习表带着问题和日期() {
        val c = SrsScheduler.schedule(card(), SrsScheduler.GOOD, now)
        val text = SrsScheduler.export(listOf(c))
        assertTrue(text.contains("梯度下降 是什么？"))
        assertTrue(text.contains("下次复习"))
        assertTrue(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}").containsMatchIn(text))
    }

    /** 稳定度答对涨、答错跌。 */
    @Test
    fun 稳定度答对涨答错跌() {
        val c = card()
        assertTrue(SrsScheduler.schedule(c, SrsScheduler.GOOD, now).stability > c.stability)
        assertTrue(SrsScheduler.schedule(c, SrsScheduler.AGAIN, now).stability < c.stability)
    }

    /** 反复复习也不会跑出界：不会负数，不会 NaN，难度一直在 1 到 10。 */
    @Test
    fun 稳定度难度都在界内() {
        var c = card()
        val ratings = intArrayOf(1, 2, 3, 4, 0, 99)
        for (round in 0 until 20) {
            for (rating in ratings) {
                c = SrsScheduler.schedule(c, rating, now + round * 1000L)
                assertTrue(c.stability > 0.0)
                assertTrue(c.stability.isFinite())
                assertTrue(c.difficulty in 1.0..10.0)
                assertTrue(c.dueAt > now)
            }
        }
    }

    /** 今天复习了多少张：新卡不算，上次复习不是今天的也不算。 */
    @Test
    fun reviewCount只数今天复习过的() {
        val reviewed = SrsScheduler.schedule(card(), SrsScheduler.GOOD, now)
        assertEquals(1, SrsScheduler.reviewCount(listOf(reviewed), now))
        assertEquals(0, SrsScheduler.reviewCount(listOf(card()), now))
        val old = SrsScheduler.schedule(card(), SrsScheduler.GOOD, now - 3L * SrsScheduler.DAY_MS)
        assertEquals(0, SrsScheduler.reviewCount(listOf(old), now))
    }

    /** 和抽卡对得上：id、问题、答案、时刻都得是抽卡时的那一份。 */
    @Test
    fun 和抽卡对得上() {
        val quizCard = QuizCards.Card(
            "abc12345",
            "梯度下降 是什么？",
            "梯度下降是指沿负梯度方向更新参数的方法",
            12000L,
            20000L,
            QuizCards.KIND_DEFINE,
        )
        val srs = SrsScheduler.fromQuiz(quizCard, now)
        assertEquals(quizCard.id, srs.id)
        assertEquals(quizCard.question, srs.question)
        assertEquals(quizCard.answer, srs.answer)
        assertEquals(quizCard.atMs, srs.atMs)
    }
}
