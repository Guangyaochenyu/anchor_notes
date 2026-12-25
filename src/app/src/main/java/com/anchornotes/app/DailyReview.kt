package com.anchornotes.app

import java.util.Calendar

/**
 * 每日复习：决定今天要过哪几张卡。
 *
 * 为什么要有这一块：上一版有了间隔重复调度（每张卡知道自己下次什么时候该复习），
 * 但「该复习」不等于「会来复习」。Readwise Mastery 的做法是每天只重现五到十条旧高亮，
 * 数量小到不构成负担，人就愿意天天回来；一上来把二十张到期卡全摊开，人只会躲一次就再也不来。
 * 所以这里给的是「今天这一小份」：先补欠着的，再过今天到期的，最后才轮到新卡。
 *
 * 这一份是纯逻辑：不碰安卓的类，机器上就能跑测试，界面层（MainActivity）只管调用和显示。
 */
object DailyReview {

    /** 默认一天过几张：五到十张才不构成负担。 */
    const val DEFAULT_LIMIT = 5

    /** 今天的复习计划。 */
    class Plan(
        /** 今天要过的卡：按该过的顺序排好了。 */
        val cards: List<SrsScheduler.Card>,
        /** 清单里今天到期（到期时刻不晚于现在）的张数。 */
        val due: Int,
        /** 清单里欠着的（到期时刻早于今天零点）张数。 */
        val overdue: Int,
        /** 清单里新卡（一次都没复习过）的张数。 */
        val fresh: Int,
    )

    /**
     * 排今天的清单。
     *
     * 顺序：先欠着的、再今天到期的、最后新卡。
     * 欠着的排前面——它们欠得最久；新卡排最后而且最多占一半——
     * 新卡永远学不完，老卡永远轮不上就等于白背，新卡得让位给老卡。
     *
     * 最多 [limit] 张：超出的分到明天去。
     */
    fun plan(cards: List<SrsScheduler.Card>, now: Long, limit: Int = DEFAULT_LIMIT): Plan {
        val today = startOfDay(now)
        // 新卡最多占一半（整除：奇数时少给一张，宁可少不可多）
        val maxFresh = limit / 2

        val picked = ArrayList<SrsScheduler.Card>()
        var freshCount = 0

        // 欠着的：到期时刻比今天零点还早
        val overdue = cards.filter { it.dueAt < today }.sortedBy { it.dueAt }
        // 今天到期的：同样今天到期，老卡排前面（老卡的到期时刻一般更早）
        val dueToday = cards
            .filter { it.dueAt >= today && it.dueAt <= now }
            .sortedWith(compareBy<SrsScheduler.Card> { it.dueAt }.thenBy { if (it.reps == 0) 1 else 0 })
        // 还没到期的新卡：今天也一并学了（抽出来的卡不等人）
        val freshLater = cards
            .filter { it.reps == 0 && it.dueAt > now }
            .sortedBy { it.dueAt }

        // 第一轮：欠着的先补
        for (card in overdue) {
            if (picked.size >= limit) break
            // 新卡要让位给老卡：位置有限，老卡先占
            if (card.reps == 0 && freshCount >= maxFresh) continue
            picked.add(card)
            if (card.reps == 0) freshCount++
        }
        // 第二轮：今天到期的
        for (card in dueToday) {
            if (picked.size >= limit) break
            if (card.reps == 0 && freshCount >= maxFresh) continue
            picked.add(card)
            if (card.reps == 0) freshCount++
        }
        // 第三轮：还没到期的新卡
        for (card in freshLater) {
            if (picked.size >= limit) break
            if (freshCount >= maxFresh) break
            picked.add(card)
            freshCount++
        }

        return Plan(
            cards = picked,
            due = picked.count { it.dueAt <= now },
            overdue = picked.count { it.dueAt < today },
            fresh = picked.count { it.reps == 0 },
        )
    }

    /**
     * 今天零点（本地时区）。
     *
     * 用本地时区而不是 UTC：人说的「今天」是墙上的日历，不是 UTC 的日期。
     * 用 Calendar 截到零点：夏令时那种「一天只有 23 小时」的日子也算得准。
     */
    fun startOfDay(now: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = now
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    /**
     * 距上次复习几天（按日历天算）。
     *
     * 按日历天而不是按 24 小时：昨天上午复习、今天上午再问，这是「隔了一天」；
     * 按 24 小时算会得到 0 天，说不出「一天没见」这句话。
     */
    fun daysSince(card: SrsScheduler.Card, now: Long): Int =
        (dayNumber(now) - dayNumber(card.lastAt)).coerceAtLeast(0)

    /**
     * 连续复习了多少天。
     *
     * 今天还没复习不算断：人是一天里某个时刻回来的，今天没来不代表断了。
     * 所以昨天复习过就从昨天往前数，昨天也没复习才算真的断了。
     */
    fun streak(cards: List<SrsScheduler.Card>, now: Long): Int {
        val days = HashSet<Int>()
        for (card in cards) {
            // 新卡不算：它是被建起来的那天，不是被人复习的那天
            if (card.reps <= 0) continue
            days.add(dayNumber(card.lastAt))
        }
        val today = dayNumber(now)
        var cursor = when {
            days.contains(today) -> today
            days.contains(today - 1) -> today - 1
            else -> return 0
        }
        var count = 0
        while (days.contains(cursor)) {
            count++
            cursor--
        }
        return count
    }

    /** 一句话摘要：今天要过几张、欠着几张、新卡几张。 */
    fun summary(plan: Plan, now: Long): String =
        "今天 ${plan.cards.size} 张，欠着 ${plan.overdue} 张，新卡 ${plan.fresh} 张"

    /**
     * 给用户的一句话提示。
     *
     * 没有到期卡时说「今天没有该复习的」：让人知道今天可以歇——
     * 这也是人愿意天天回来的原因，不是天天都欠着债。
     */
    fun reminder(plan: Plan): String =
        if (plan.due <= 0) "今天没有该复习的" else "今天有 ${plan.due} 张该复习"

    /**
     * 下一张卡什么时候到期：还没到期的卡里最早的那个。
     *
     * 只看还没到期的：已经过期的属于「今天该补」，不是「下次」。
     */
    fun nextDue(cards: List<SrsScheduler.Card>, now: Long): Long? {
        var best = Long.MAX_VALUE
        var found = false
        for (card in cards) {
            if (card.dueAt <= now) continue
            if (!found || card.dueAt < best) {
                best = card.dueAt
                found = true
            }
        }
        return if (found) best else null
    }

    /**
     * 某个时刻是第几天：从纪元算起的本地日历天序号。
     *
     * 先把时刻挪到本地时区的墙上时间，再整除一天：
     * 这样夏令时多出来（或者少掉）的那一个小时不会把日期算错一天。
     */
    private fun dayNumber(ms: Long): Int {
        val cal = Calendar.getInstance()
        cal.timeInMillis = ms
        val offset = cal.get(Calendar.ZONE_OFFSET).toLong() + cal.get(Calendar.DST_OFFSET).toLong()
        val shifted = ms + offset
        // 向下取整的除法：负数（纪元之前）也要算对
        var days = shifted / SrsScheduler.DAY_MS
        if (shifted < 0 && shifted % SrsScheduler.DAY_MS != 0L) days--
        return days.toInt()
    }
}
