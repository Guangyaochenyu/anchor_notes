package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * AI 托管：什么时候该干活、这一轮该干什么活、整理出来的东西长什么样。
 */
@RunWith(AndroidJUnit4::class)
class AutoTidyTest {

    // ---------- shouldRun：到点了没有 ----------

    /** 距上次跑够间隔了，才轮到托管动手。 */
    @Test
    fun 够间隔了才干活() {
        val last = 0L
        val now = 30L * 60_000L
        assertTrue("过了 30 分钟、间隔也是 30 分钟，该跑", AutoTidy.shouldRun(last, now, 30))
    }

    /** 间隔没到就老实等着：刚跑过又跑一遍是白费模型的。 */
    @Test
    fun 间隔没到不干活() {
        val last = 0L
        val now = 29L * 60_000L
        assertFalse("才过了 29 分钟，不该跑", AutoTidy.shouldRun(last, now, 30))
    }

    /** 间隔为零是「不托管」：用户关了自动托管，这时绝不能当成每分钟都跑。 */
    @Test
    fun 间隔为零视为不托管() {
        assertFalse("间隔 0 就是不托管", AutoTidy.shouldRun(0L, 10_000_000L, 0))
    }

    /** 负间隔也是不托管：传坏了的间隔不能让托管疯跑。 */
    @Test
    fun 负间隔也视为不托管() {
        assertFalse("负间隔就是不托管", AutoTidy.shouldRun(0L, 10_000_000L, -5))
    }

    /** 手机时间被改回去了：不跑。负的间隔看着像「隔了特别久」，可根本不知道过了多久。 */
    @Test
    fun 时间倒流不干活() {
        val now = 1_000_000L
        val last = now + 60_000L
        assertFalse("时间倒流时不该跑", AutoTidy.shouldRun(last, now, 30))
    }

    // ---------- nextAction：下一轮该干什么 ----------

    /** 有到期的卡就先复习：欠着的比新整理的急。 */
    @Test
    fun 有到期卡先复习() {
        val stats = AutoTidy.NoteStats(
            textLength = 100,
            segments = 3,
            quizCards = 5,
            dueCards = 2,
            minutesSinceTidy = 120,
        )
        assertEquals("该复习", AutoTidy.Action.复习, AutoTidy.nextAction(stats))
    }

    /** 复习排在整理前头：就算正文已经攒了一大堆，到期卡也得先过。 */
    @Test
    fun 复习排在整理前头() {
        val stats = AutoTidy.NoteStats(
            textLength = 2000,
            segments = 10,
            quizCards = 5,
            dueCards = 1,
            minutesSinceTidy = 600,
        )
        assertEquals("复习优先", AutoTidy.Action.复习, AutoTidy.nextAction(stats))
    }

    /** 正文够长、离上次整理够久：该整理了。 */
    @Test
    fun 正文够长又够久没整理就整理() {
        val stats = AutoTidy.NoteStats(
            textLength = 800,
            segments = 6,
            quizCards = 5,
            dueCards = 0,
            minutesSinceTidy = 30,
        )
        assertEquals("该整理", AutoTidy.Action.整理, AutoTidy.nextAction(stats))
    }

    /** 刚整理过就不整理：同一个正文整理两遍是白费模型。 */
    @Test
    fun 刚整理过就不整理() {
        val stats = AutoTidy.NoteStats(
            textLength = 900,
            segments = 6,
            quizCards = 5,
            dueCards = 0,
            minutesSinceTidy = 10,
        )
        assertNull("刚整理过，不该再整理", AutoTidy.nextAction(stats))
    }

    /** 有内容却一张卡都没有：必须补上，哪怕刚整理过。 */
    @Test
    fun 有内容却没有卡就整理() {
        val stats = AutoTidy.NoteStats(
            textLength = 120,
            segments = 2,
            quizCards = 0,
            dueCards = 0,
            minutesSinceTidy = 1,
        )
        assertEquals("没卡就得整理", AutoTidy.Action.整理, AutoTidy.nextAction(stats))
    }

    /** 什么活儿都没有：返回 null，让托管这一轮歇着。 */
    @Test
    fun 没活干返回空() {
        val stats = AutoTidy.NoteStats(
            textLength = 0,
            segments = 0,
            quizCards = 0,
            dueCards = 0,
            minutesSinceTidy = 0,
        )
        assertNull("没活干就该是 null", AutoTidy.nextAction(stats))
    }

    // ---------- planFor：这一轮的步骤 ----------

    /** 整理这轮：先整理、后快照。 */
    @Test
    fun 整理时先整理后快照() {
        val stats = AutoTidy.NoteStats(
            textLength = 900,
            segments = 6,
            quizCards = 5,
            dueCards = 0,
            minutesSinceTidy = 60,
        )
        val plan = AutoTidy.planFor(stats)
        assertEquals("两步：干活的 + 快照", 2, plan.size)
        assertEquals("第一步是整理", AutoTidy.Action.整理, plan[0].action)
        assertEquals("第二步是快照", AutoTidy.Action.快照, plan[1].action)
    }

    /** 复习这轮：也是先干活、后快照。 */
    @Test
    fun 复习时先复习后快照() {
        val stats = AutoTidy.NoteStats(
            textLength = 300,
            segments = 4,
            quizCards = 8,
            dueCards = 3,
            minutesSinceTidy = 60,
        )
        val plan = AutoTidy.planFor(stats)
        assertEquals("两步：干活的 + 快照", 2, plan.size)
        assertEquals("第一步是复习", AutoTidy.Action.复习, plan[0].action)
        assertEquals("第二步是快照", AutoTidy.Action.快照, plan[1].action)
    }

    /** 没活干就没有步骤：空列表，不是一张快照。 */
    @Test
    fun 没活干时没有步骤() {
        val stats = AutoTidy.NoteStats(
            textLength = 10,
            segments = 0,
            quizCards = 0,
            dueCards = 0,
            minutesSinceTidy = 0,
        )
        assertTrue("没活干就没有步骤", AutoTidy.planFor(stats).isEmpty())
    }

    /** 每一步都带着理由：界面上要告诉用户托管为什么动手。 */
    @Test
    fun 每一步都带着理由() {
        val stats = AutoTidy.NoteStats(
            textLength = 300,
            segments = 4,
            quizCards = 8,
            dueCards = 3,
            minutesSinceTidy = 60,
        )
        for (step in AutoTidy.planFor(stats)) {
            assertNotNull("步骤得有理由", step.reason)
            assertTrue("理由不能是空串：" + step.reason, step.reason.isNotBlank())
        }
    }

    // ---------- tidy：整理出来长什么样 ----------

    /** 按空行分段：空行是作者自己分的节，跟着他分最准。 */
    @Test
    fun 按空行分成几段() {
        val text = "## 梯度下降\n沿负梯度方向更新参数\n\n## 卷积\n卷积核滑动窗口逐个相乘"
        val out = AutoTidy.tidy(text)
        assertEquals("分成两段", 2, out.size)
        assertEquals("第一段", "梯度下降: 沿负梯度方向更新参数", out[0])
        assertEquals("第二段", "卷积: 卷积核滑动窗口逐个相乘", out[1])
    }

    /** 段首当小标题：标题行自己不算正文。 */
    @Test
    fun 段首当小标题() {
        val text = "损失函数\n衡量预测和真实值之间的差距"
        val out = AutoTidy.tidy(text)
        assertEquals("一段", 1, out.size)
        assertTrue("段首当标题：" + out[0], out[0].startsWith("损失函数: "))
    }

    /** 小标题里的 markdown 记号要去掉：#、** 都是排版，不是标题本身。 */
    @Test
    fun 小标题去掉行首记号() {
        val text = "## **重点**\n这节课讲损失函数"
        val out = AutoTidy.tidy(text)
        assertEquals("一段", 1, out.size)
        assertTrue("记号要去掉：" + out[0], out[0].startsWith("重点: "))
    }

    /** 没有换行：整段当一段，不该拆出好几段来。 */
    @Test
    fun 没有换行整段当一段() {
        val text = "这是一段没有换行的笔记"
        val out = AutoTidy.tidy(text)
        assertEquals("整段算一段", 1, out.size)
        assertTrue("整段都在：" + out[0], out[0].contains("没有换行的笔记"))
    }

    /** 空正文没有段：别造出空标题。 */
    @Test
    fun 空正文没有段() {
        assertTrue("空白正文没有段", AutoTidy.tidy("   ").isEmpty())
        assertTrue("空正文没有段", AutoTidy.tidy("").isEmpty())
    }

    /** 整段只有一行时：只返回这个标题，不硬凑一个空冒号。 */
    @Test
    fun 只有一行时只返回标题() {
        val out = AutoTidy.tidy("# 只有一个标题")
        assertEquals("一段", 1, out.size)
        assertEquals("就一个标题", "只有一个标题", out[0])
    }

    // ---------- keyPointsOf：要点怎么挑 ----------

    /** 含「重点」「作业」的行排在前面：作者自己写了强调，那行八成就是要考的。 */
    @Test
    fun 要点词的行排在前面() {
        val text = "老师讲了梯度下降的基本原理\n重点：学习率要盯着看\n作业：下周交实验报告"
        val out = AutoTidy.keyPointsOf(text)
        assertEquals("三条", 3, out.size)
        assertTrue("重点排前面：" + out[0], out[0].contains("重点"))
        assertTrue("作业排前面：" + out[1], out[1].contains("作业"))
        assertTrue("普通的排在后面：" + out[2], out[2].contains("梯度下降"))
    }

    /** 重复的只留一条：同一句话抄两遍还是一件事。 */
    @Test
    fun 重复的只留一条() {
        val text = "重点：记得复习\n重点：记得复习"
        assertEquals("重复的只留一条", 1, AutoTidy.keyPointsOf(text).size)
    }

    /** 每条裁到 40 字：清单是给人扫一眼的，太长看不清。 */
    @Test
    fun 每行裁到四十字() {
        val long = "这是".repeat(30)
        val out = AutoTidy.keyPointsOf(long)
        assertEquals("一条", 1, out.size)
        assertEquals("裁到 40 字", 40, out[0].length)
    }

    /** 最多十条：再多就扫不完了。 */
    @Test
    fun 最多十条() {
        val text = (1..12).joinToString("\n") { "这是第 " + it + " 行内容" }
        assertEquals("最多十条", 10, AutoTidy.keyPointsOf(text).size)
    }

    /** 太短的行不要：「好的」这种应答不是要点。 */
    @Test
    fun 短行不要() {
        val text = "好的\n老师讲了梯度下降的基本原理"
        val out = AutoTidy.keyPointsOf(text)
        assertEquals("短行不算要点", 1, out.size)
        assertTrue("留下的是长句：" + out[0], out[0].contains("梯度下降"))
    }

    /** 空正文没有要点。 */
    @Test
    fun 空正文没有要点() {
        assertTrue("空正文没有要点", AutoTidy.keyPointsOf("").isEmpty())
        assertTrue("空白正文没有要点", AutoTidy.keyPointsOf("  \n  ").isEmpty())
    }

    // ---------- makeCards：闪卡怎么造 ----------

    /** 正面是整句，反面把第一个关键词挖成下划线。 */
    @Test
    fun 挖掉第一个关键词() {
        val text = "梯度下降是指沿负梯度方向更新参数的方法。"
        val cards = AutoTidy.makeCards(text, 5)
        assertEquals("造一张", 1, cards.size)
        assertEquals("正面是整句", "梯度下降是指沿负梯度方向更新参数的方法", cards[0].first)
        assertEquals("反面挖掉关键词", "____是指沿负梯度方向更新参数的方法", cards[0].second)
    }

    /** 英文术语也认：BERT 这种词天生就是关键词。 */
    @Test
    fun 英文术语也认() {
        val text = "Transformer 依赖自注意力机制建模序列关系"
        val cards = AutoTidy.makeCards(text, 5)
        assertEquals("造一张", 1, cards.size)
        assertTrue("正面带着原词：" + cards[0].first, cards[0].first.contains("Transformer"))
        assertTrue("反面挖掉了：" + cards[0].second, cards[0].second.startsWith("____"))
    }

    /** 最多造指定那么多张。 */
    @Test
    fun 最多造指定张数() {
        val text = "梯度下降是指沿负梯度方向更新参数的方法。" +
            "卷积核会滑动窗口逐个相乘再累加求和。" +
            "自注意力机制按权重聚合序列中各个位置的信息。"
        val cards = AutoTidy.makeCards(text, 2)
        assertEquals("最多两张", 2, cards.size)
    }

    /** 短句不造卡：挖了也没东西可挖。 */
    @Test
    fun 短句不造卡() {
        val cards = AutoTidy.makeCards("好的。嗯。", 5)
        assertTrue("短句都跳过了", cards.isEmpty())
    }

    /** 卡数为零时不造卡。 */
    @Test
    fun 卡数为零时不造卡() {
        val text = "梯度下降是指沿负梯度方向更新参数的方法。"
        assertTrue("要零张就一张也别造", AutoTidy.makeCards(text, 0).isEmpty())
    }

    /** 正面裁到 60 字：卡面太长在手机上放不下。 */
    @Test
    fun 正面不超过六十字() {
        val text = "梯度下降是通过计算损失函数对参数求导来更新的方法因此需要设置合适的学习率否则参数容易震荡甚至发散所以要注意学习率的衰减策略以及批量大小的影响"
        val cards = AutoTidy.makeCards(text, 5)
        assertEquals("造一张", 1, cards.size)
        assertEquals("正面裁到 60 字", 60, cards[0].first.length)
        assertTrue("反面也挖了：" + cards[0].second, cards[0].second.startsWith("____"))
    }

    /** 空正文造不出卡。 */
    @Test
    fun 空正文造不出卡() {
        assertTrue("空正文没卡", AutoTidy.makeCards("", 5).isEmpty())
        assertTrue("空白正文没卡", AutoTidy.makeCards("  ", 5).isEmpty())
    }

    // ---------- 枚举 ----------

    /** 四种活儿都有中文名，界面上直接拿来显示。 */
    @Test
    fun 四种活儿都有中文名() {
        assertEquals("快照", "快照", AutoTidy.Action.快照.label)
        assertEquals("整理", "整理", AutoTidy.Action.整理.label)
        assertEquals("复习", "复习", AutoTidy.Action.复习.label)
        assertEquals("导出", "导出", AutoTidy.Action.导出.label)
    }
}
