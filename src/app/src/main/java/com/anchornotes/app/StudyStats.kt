package com.anchornotes.app

import java.util.Calendar

/**
 * 学习统计：学过多少、复习了多少、有没有坚持下来。
 *
 * 对标 Readwise Mastery：它每天告诉你「今天复习了几条」，坚持本身是有价值的。
 * 我们不只给数字，还要给一句人话：欠着的还该补。
 *
 * 只放纯逻辑，不碰 Android 的界面：数字怎么算、怎么排、怎么说人话，都能单独测。
 */
object StudyStats {

    /** 一天的起点到下一天隔多久。 */
    const val DAY_MS = 86_400_000L

    /** 复习够几次就算掌握。 */
    const val MASTERED_REPS = 3

    /** 一天的复习情况。 */
    class Day(
        /** 这一天的起点：毫秒。 */
        val dayStart: Long,
        /** 这一天复习了几张卡。 */
        val reviewed: Int,
        /** 这一天新添了几张卡。 */
        val added: Int,
    )

    /** 一份学习报告。 */
    class Report(
        /** 一共记过几节课。 */
        val courses: Int,
        /** 笔记一共多少字。 */
        val chars: Int,
        /** 一共复习了多少次。 */
        val reviews: Int,
        /** 已经掌握了几张。 */
        val mastered: Int,
        /** 还在学的有几张。 */
        val learning: Int,
        /** 刚来的新卡有几张。 */
        val fresh: Int,
        /** 连续学了几天。 */
        val streak: Int,
        /** 最近这些天的复习情况：从早到晚。 */
        val days: List<Day>,
    ) {
        /** 一句人话：这阵子学得怎么样。 */
        fun summary(): String {
            val sb = StringBuilder()
            sb.append("记了 ").append(courses).append(" 节课，").append(chars).append(" 字")
            if (reviews > 0) sb.append("；复习了 ").append(reviews).append(" 次")
            if (streak > 0) sb.append("；连续 ").append(streak).append(" 天")
            if (mastered > 0) sb.append("；掌握 ").append(mastered).append(" 张")
            return sb.toString()
        }

        /** 掌握度占比：已经掌握的占多少。 */
        fun masteredRatio(): Int {
            val total = mastered + learning + fresh
            if (total <= 0) return 0
            return mastered * 100 / total
        }
    }

    /**
     * 一天从什么时候算起：本地时区的零点。
     *
     * 跨夏令时的时候差一小时，但国内不用管这个。
     */
    fun dayStart(ms: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = ms
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /**
     * 统计一份报告。
     *
     * 复习次数按卡片的次数加总；最近几天的分布按卡片最后一次复习落在哪天算。
     */
    fun report(
        courses: Int,
        chars: Int,
        cards: List<SrsScheduler.Card>,
        now: Long,
        days: Int = 14,
    ): Report {
        var reviews = 0
        var mastered = 0
        var learning = 0
        var fresh = 0
        val byDay = HashMap<Long, Int>()
        for (card in cards) {
            reviews += card.reps
            if (card.reps <= 0) {
                fresh++
            } else if (card.reps >= MASTERED_REPS) {
                mastered++
            } else {
                learning++
            }
            if (card.lastAt > 0L) {
                val d = dayStart(card.lastAt)
                byDay[d] = (byDay[d] ?: 0) + 1
            }
        }
        val list = ArrayList<Day>()
        val today = dayStart(now)
        val span = if (days <= 0) 0 else days
        for (i in span - 1 downTo 0) {
            val d = today - i * DAY_MS
            list.add(Day(d, byDay[d] ?: 0, 0))
        }
        return Report(
            courses = courses,
            chars = chars,
            reviews = reviews,
            mastered = mastered,
            learning = learning,
            fresh = fresh,
            streak = streak(cards, now),
            days = list,
        )
    }

    /**
     * 连续学习天数：最近一次复习之后没断过。
     *
     * 今天还没复习不算断：从昨天接着数。
     */
    fun streak(cards: List<SrsScheduler.Card>, now: Long): Int {
        val days = HashSet<Long>()
        for (card in cards) {
            if (card.lastAt > 0L) days.add(dayStart(card.lastAt))
        }
        if (days.isEmpty()) return 0
        val today = dayStart(now)
        var cursor = if (days.contains(today)) today else today - DAY_MS
        if (!days.contains(cursor)) return 0
        var n = 0
        while (days.contains(cursor)) {
            n++
            cursor -= DAY_MS
        }
        return n
    }

    /**
     * 最近几天画成一条条：复习得多的那天条子长。
     *
     * 用字画，不画图：条子用全角方块，宽度正比于复习张数。
     */
    fun bars(days: List<Day>, max: Int = 12): List<String> {
        val out = ArrayList<String>()
        var peak = 0
        for (d in days) {
            if (d.reviewed > peak) peak = d.reviewed
        }
        for (d in days) {
            val n = if (peak <= 0) 0 else d.reviewed * max / peak
            val sb = StringBuilder()
            for (i in 0 until n) sb.append('▇')
            if (n == 0) sb.append('·')
            out.add(sb.toString())
        }
        return out
    }

    /** 一天的中文说法：今天、昨天、几月几号。 */
    fun dayLabel(dayStart: Long, now: Long): String {
        val today = dayStart(now)
        if (dayStart == today) return "今天"
        if (dayStart == today - DAY_MS) return "昨天"
        val cal = Calendar.getInstance()
        cal.timeInMillis = dayStart
        return (cal.get(Calendar.MONTH) + 1).toString() + "月" + cal.get(Calendar.DAY_OF_MONTH) + "日"
    }
}
