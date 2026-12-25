package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 主动回忆：抽卡、判分、答错的清单、选择题、导出。
 */
@RunWith(AndroidJUnit4::class)
class QuizCardsTest {

    /** 时间戳标签：跟笔记里的一模一样。 */
    private fun stamp(t0: Long, t1: Long): String =
        "<span class=\"ts\" data-t0=\"" + t0 + "\" data-t1=\"" + t1 + "\">[00:01]</span>"

    /**
     * 一份笔记：定义、公式、要点、回顾各一行，
     * 外加一行没有时间戳的（跳不回去，不该抽成卡）。
     */
    private fun md(): String = listOf(
        "- 梯度下降是指沿负梯度方向更新参数的方法 " + stamp(12000L, 20000L),
        "加速度公式：a = (v - v0)/t " + stamp(21000L, 30000L),
        "- 注意力机制：分配权重的方式 " + stamp(31000L, 35000L),
        "这节课讲了怎么复习 " + stamp(40000L, 45000L),
        "- 这一行没有时间戳，跳不回去",
    ).joinToString("\n")

    /** 定义型的行抽成定义卡。 */
    @Test
    fun 定义型的行抽成定义卡() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_DEFINE }
        assertEquals("梯度下降 是什么？", card.question)
        assertTrue(card.answer.contains("梯度下降是指"))
    }

    /** 公式型的行抽成公式卡。 */
    @Test
    fun 公式型的行抽成公式卡() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_FORMULA }
        assertEquals("加速度公式 的公式是什么？", card.question)
        assertTrue(card.answer.contains("a ="))
    }

    /** 列表项抽成要点卡。 */
    @Test
    fun 列表项抽成要点卡() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_POINT }
        assertEquals("笔记里关于 注意力机制 说了什么？", card.question)
        assertTrue(card.answer.contains("分配权重"))
    }

    /** 别的行兜底成回顾卡。 */
    @Test
    fun 其它行兜底成回顾卡() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_REVIEW }
        assertEquals("这节课讲了怎么复习", card.question)
        assertEquals("这节课讲了怎么复习", card.answer)
    }

    /** 没有时间戳的行被跳过：跳不回去的卡没有意义。 */
    @Test
    fun 没有时间戳的行被跳过() {
        val cards = QuizCards.cards(md())
        assertEquals(4, cards.size)
        assertTrue(cards.none { it.answer.contains("没有时间戳") })
    }

    /** 每张卡都带着它来自视频的哪一刻。 */
    @Test
    fun 每张卡都带着对的时刻() {
        val cards = QuizCards.cards(md())
        val define = cards.first { it.kind == QuizCards.KIND_DEFINE }
        assertEquals(12000L, define.atMs)
        assertEquals(20000L, define.endMs)
        val formula = cards.first { it.kind == QuizCards.KIND_FORMULA }
        assertEquals(21000L, formula.atMs)
        assertEquals(30000L, formula.endMs)
        val point = cards.first { it.kind == QuizCards.KIND_POINT }
        assertEquals(31000L, point.atMs)
        assertEquals(35000L, point.endMs)
    }

    /** 同一份笔记两次生成，id 得一模一样：复习进度要对得上号。 */
    @Test
    fun 同一份笔记两次生成id一样() {
        val one = QuizCards.cards(md())
        val two = QuizCards.cards(md())
        assertEquals(one.size, two.size)
        assertEquals(one.map { it.id }, two.map { it.id })
        // 四张卡四种记号，不能撞在一起
        assertEquals(4, one.map { it.id }.toSet().size)
    }

    /** 答对就算对。 */
    @Test
    fun 答对算对() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_DEFINE }
        assertTrue(QuizCards.isCorrect(card, card.answer))
    }

    /** 答不上来就算错。 */
    @Test
    fun 答错算错() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_DEFINE }
        assertFalse(QuizCards.isCorrect(card, "完全不相干的一句话"))
    }

    /** 手打的时候带着空格和标点，不该算错。 */
    @Test
    fun 带空格标点也算对() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_DEFINE }
        assertTrue(QuizCards.isCorrect(card, "  梯 度 下 降，  "))
    }

    /** 只答出关键词也算对：复习的人常常只记得一个词。 */
    @Test
    fun 只答出关键词也算对() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_DEFINE }
        assertTrue(QuizCards.isCorrect(card, "负梯度方向"))
    }

    /** 答错的卡才留在清单里：这几张就是「跳回那一刻」的清单。 */
    @Test
    fun 答错的卡才留在清单里() {
        val cards = QuizCards.cards(md())
        val define = cards.first { it.kind == QuizCards.KIND_DEFINE }
        val formula = cards.first { it.kind == QuizCards.KIND_FORMULA }
        val answers = mapOf(define.id to "完全不相干", formula.id to formula.answer)
        val wrong = QuizCards.wrongOf(cards, answers)
        assertEquals(1, wrong.size)
        assertEquals(define.id, wrong[0].id)
        // 清单里的卡自带那一刻：点一下就能跳回去
        assertEquals(12000L, wrong[0].atMs)
    }

    /** 选择题：选项里没有重复的正确答案，选项也不能少于两个。 */
    @Test
    fun 选项里没有重复答案且不少于两个() {
        val cards = QuizCards.cards(md())
        val quizzes = QuizCards.quiz(cards)
        assertEquals(cards.size, quizzes.size)
        for (quiz in quizzes) {
            assertTrue(quiz.options.size >= 2)
            assertTrue(quiz.options.contains(quiz.card.answer))
            // 正确答案只出现一次
            assertEquals(1, quiz.options.count { it == quiz.card.answer })
            // 选项之间不重复
            assertEquals(quiz.options.size, quiz.options.toSet().size)
        }
    }

    /** 导出的问答表里得有问、有答、有时刻。 */
    @Test
    fun 导出的问答表带着问题和时刻() {
        val text = QuizCards.export(QuizCards.cards(md()))
        assertTrue(text.contains("- **Q**: 梯度下降 是什么？"))
        assertTrue(text.contains("  - A: 梯度下降是指沿负梯度方向更新参数的方法  [00:12]"))
        assertTrue(text.contains("[00:21]"))
        assertTrue(text.contains("[00:40]"))
    }
}
