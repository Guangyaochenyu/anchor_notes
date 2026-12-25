package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Calendar

/**
 * 学习统计：学过多少、复习了多少、连续了几天。
 */
@RunWith(AndroidJUnit4::class)
class StudyStatsTest {

    /** 造一张卡。 */
    private fun card(
        id: String,
        reps: Int,
        lastAt: Long,
    ): SrsScheduler.Card = SrsScheduler.Card(
        id = id,
        question = "问题" + id,
        answer = "答案" + id,
        atMs = lastAt,
        stability = 1.0,
        difficulty = 5.0,
        dueAt = lastAt,
        lastAt = lastAt,
        reps = reps,
        lapses = 0,
    )

    /** 某天的某个时刻。 */
    private fun at(dayOffset: Int, hour: Int): Long {
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, dayOffset)
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /** 时间戳归到那天的零点。 */
    @Test
    fun 归到当天零点() {
        val start = StudyStats.dayStart(at(0, 13))
        val cal = Calendar.getInstance()
        cal.timeInMillis = start
        assertEquals("小时不对", 0, cal.get(Calendar.HOUR_OF_DAY))
        assertEquals("分钟不对", 0, cal.get(Calendar.MINUTE))
    }

    /** 课数和字数照实报。 */
    @Test
    fun 课数字数照实报() {
        val r = StudyStats.report(3, 1234, emptyList(), at(0, 10))
        assertEquals("课数不对", 3, r.courses)
        assertEquals("字数不对", 1234, r.chars)
    }

    /** 复习次数按卡片加总。 */
    @Test
    fun 复习次数加总() {
        val cards = listOf(card("a", 2, at(0, 9)), card("b", 3, at(-1, 9)))
        val r = StudyStats.report(1, 100, cards, at(0, 10))
        assertEquals("次数不对", 5, r.reviews)
    }

    /** 卡片按复习次数分成新卡、在学、掌握三档。 */
    @Test
    fun 卡片分三档() {
        val cards = listOf(
            card("new", 0, 0L),
            card("learning", 1, at(0, 9)),
            card("mastered", 5, at(0, 9)),
        )
        val r = StudyStats.report(1, 100, cards, at(0, 10))
        assertEquals("新卡不对", 1, r.fresh)
        assertEquals("在学不对", 1, r.learning)
        assertEquals("掌握不对", 1, r.mastered)
    }

    /** 掌握度占比。 */
    @Test
    fun 掌握度占比() {
        val cards = listOf(card("a", 5, at(0, 9)), card("b", 5, at(0, 9)), card("c", 1, at(0, 9)), card("d", 0, 0L))
        val r = StudyStats.report(1, 100, cards, at(0, 10))
        assertEquals("占比不对", 50, r.masteredRatio())
    }

    /** 最近几天的复习分布：从早到晚排好。 */
    @Test
    fun 最近几天排好() {
        val cards = listOf(card("a", 1, at(0, 9)), card("b", 1, at(-1, 9)), card("c", 1, at(-1, 20)))
        val r = StudyStats.report(1, 100, cards, at(0, 10), 7)
        assertEquals("天数不对", 7, r.days.size)
        assertEquals("今天不对", 1, r.days[6].reviewed)
        assertEquals("昨天不对", 2, r.days[5].reviewed)
        assertEquals("更早不对", 0, r.days[4].reviewed)
    }

    /** 连续学习天数：连着三天。 */
    @Test
    fun 连续天数算得对() {
        val cards = listOf(card("a", 1, at(0, 9)), card("b", 1, at(-1, 9)), card("c", 1, at(-2, 9)))
        assertEquals("天数不对", 3, StudyStats.streak(cards, at(0, 10)))
    }

    /** 今天还没复习：从昨天接着数，不算断。 */
    @Test
    fun 今天没复习从昨天算() {
        val cards = listOf(card("a", 1, at(-1, 9)), card("b", 1, at(-2, 9)))
        assertEquals("天数不对", 2, StudyStats.streak(cards, at(0, 10)))
    }

    /** 断了就是断了。 */
    @Test
    fun 断了就是断了() {
        val cards = listOf(card("a", 1, at(-3, 9)))
        assertEquals("不该算连续", 0, StudyStats.streak(cards, at(0, 10)))
    }

    /** 一张卡都没有就是零。 */
    @Test
    fun 没卡就是零() {
        assertEquals("不对", 0, StudyStats.streak(emptyList(), at(0, 10)))
    }

    /** 报告里有一句人话。 */
    @Test
    fun 报告说人话() {
        val cards = listOf(card("a", 5, at(0, 9)))
        val text = StudyStats.report(2, 500, cards, at(0, 10)).summary()
        assertTrue("没说课数：" + text, text.contains("2 节课"))
        assertTrue("没说复习：" + text, text.contains("复习"))
        assertTrue("没说掌握：" + text, text.contains("掌握"))
    }

    /** 画条子：复习多的那天条子长。 */
    @Test
    fun 条子按复习量画() {
        val cards = listOf(card("a", 1, at(0, 9)), card("b", 1, at(0, 9)), card("c", 1, at(-1, 9)))
        val r = StudyStats.report(1, 100, cards, at(0, 10), 3)
        val bars = StudyStats.bars(r.days)
        assertEquals("条数不对", 3, bars.size)
        assertTrue("今天最长：" + bars[2], bars[2].length > bars[1].length)
    }

    /** 一张卡都没复习的日子画个点。 */
    @Test
    fun 没复习的日子画点() {
        val r = StudyStats.report(1, 100, emptyList(), at(0, 10), 2)
        val bars = StudyStats.bars(r.days)
        for (bar in bars) {
            assertEquals("不该是空的", "·", bar)
        }
    }

    /** 日子说得让人看得懂。 */
    @Test
    fun 日子说人话() {
        val today = StudyStats.dayStart(at(0, 10))
        assertEquals("不对", "今天", StudyStats.dayLabel(today, at(0, 10)))
        assertEquals("不对", "昨天", StudyStats.dayLabel(today - StudyStats.DAY_MS, at(0, 10)))
        assertTrue("不对", StudyStats.dayLabel(today - 3 * StudyStats.DAY_MS, at(0, 10)).contains("月"))
    }
}
