package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 闪卡和原文互相找得到：卡回原文、原文回卡、上下文、导出。
 */
@RunWith(AndroidJUnit4::class)
class ContextLinkTest {

    /** 时间戳标签：跟笔记里的一模一样。 */
    private fun stamp(t0: Long, t1: Long): String =
        "<span class=\"ts\" data-t0=\"" + t0 + "\" data-t1=\"" + t1 + "\">[00:01]</span>"

    /**
     * 一份笔记：定义、公式、要点、回顾各一行，
     * 外加一行没有时间戳的（跳不回去，认不到原文）。
     */
    private fun md(): String = listOf(
        "- 梯度下降是指沿负梯度方向更新参数的方法 " + stamp(12000L, 20000L),
        "加速度公式：a = (v - v0)/t " + stamp(21000L, 30000L),
        "- 注意力机制：分配权重的方式 " + stamp(31000L, 35000L),
        "这节课讲了怎么复习 " + stamp(40000L, 45000L),
        "- 这一行没有时间戳，跳不回去",
    ).joinToString("\n")

    /** 只有两行的笔记：用来试笔记头尾不越界。 */
    private fun twoLines(): String = listOf(
        "- 梯度下降是指沿负梯度方向更新参数的方法 " + stamp(12000L, 20000L),
        "这节课讲了怎么复习 " + stamp(40000L, 45000L),
    ).joinToString("\n")

    /** 笔记里根本没有的一张卡：谁都认不到它的原文。 */
    private fun orphan(): QuizCards.Card =
        QuizCards.Card("orphan", "这节课讲了什么？", "答不上来", 99000L, 99900L, QuizCards.KIND_REVIEW)

    /** 卡能找回自己的原文行。 */
    @Test
    fun 卡能找回自己的原文行() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_DEFINE }
        val link = ContextLink.linkOf(card, md())!!
        assertEquals(card.id, link.card.id)
        assertEquals("梯度下降是指沿负梯度方向更新参数的方法", link.line)
        // 原文那一行的时刻就是卡来的那一刻
        assertEquals(12000L, link.startMs)
        assertEquals(20000L, link.endMs)
    }

    /** 原文行的正文里没有时间戳标签：给用户看的是话，不是标签。 */
    @Test
    fun 原文行的正文里没有时间戳标签() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_DEFINE }
        val link = ContextLink.linkOf(card, md())!!
        assertFalse(link.line.contains("data-t0"))
        assertFalse(link.line.contains("data-t1"))
        assertFalse(link.line.contains("<span"))
        assertFalse(link.line.contains("class=\"ts\""))
    }

    /** 找不到对应行的卡返回空：宁可没有，也不要一行对不上的话。 */
    @Test
    fun 找不到对应行的卡返回空() {
        assertNull(ContextLink.linkOf(orphan(), md()))
        assertNull(ContextLink.linkOf(orphan(), ""))
    }

    /** links 跳过认不出原文的卡。 */
    @Test
    fun links跳过认不出原文的卡() {
        val cards = ArrayList<QuizCards.Card>()
        cards.addAll(QuizCards.cards(md()))
        cards.add(orphan())
        val links = ContextLink.links(cards, md())
        // 四张真卡各认到一行，孤儿卡没有
        assertEquals(4, links.size)
        assertTrue(links.none { it.card.id == "orphan" })
        assertEquals(QuizCards.cards(md()).map { it.id }, links.map { it.card.id })
    }

    /** cardsAt 反向找得到某一刻的卡。 */
    @Test
    fun cardsAt反向找得到某一刻的卡() {
        val at15000 = ContextLink.cardsAt(md(), 15000L)
        assertEquals(1, at15000.size)
        assertEquals("梯度下降 是什么？", at15000[0].question)
        val at32000 = ContextLink.cardsAt(md(), 32000L)
        assertEquals(1, at32000.size)
        assertEquals("笔记里关于 注意力机制 说了什么？", at32000[0].question)
        // 这一刻落在卡的范围里（含末尾）
        assertEquals(1, ContextLink.cardsAt(md(), 45000L).size)
        // 两张卡之间的空档，谁也不属于
        assertTrue(ContextLink.cardsAt(md(), 20500L).isEmpty())
        assertTrue(ContextLink.cardsAt(md(), 5000L).isEmpty())
    }

    /** contextOf 带上前一行和后一行。 */
    @Test
    fun contextOf带上前一行和后一行() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_POINT }
        val context = ContextLink.contextOf(card, md())
        assertTrue(context.contains("注意力机制"))
        assertTrue(context.contains("加速度公式"))
        assertTrue(context.contains("这节课讲了怎么复习"))
        // 前一行、本行、后一行，三行
        assertEquals(3, context.lines().size)
    }

    /** contextOf 在笔记开头时不越界。 */
    @Test
    fun contextOf在笔记开头时不越界() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_DEFINE }
        val lines = ContextLink.contextOf(card, md()).lines()
        // 前面没有行可拿，只能是自己和后一行
        assertEquals(2, lines.size)
        assertEquals("梯度下降是指沿负梯度方向更新参数的方法", lines[0])
    }

    /** contextOf 在笔记结尾时不越界。 */
    @Test
    fun contextOf在笔记结尾时不越界() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_REVIEW }
        val lines = ContextLink.contextOf(card, twoLines()).lines()
        // 后面没有行可拿，只能是前一行和自己
        assertEquals(2, lines.size)
        assertEquals("这节课讲了怎么复习", lines[1])
    }

    /** export 里每张卡都带原文行。 */
    @Test
    fun export里每张卡都带原文行() {
        val text = ContextLink.export(QuizCards.cards(md()), md())
        assertTrue(text.contains("- **Q**: 梯度下降 是什么？"))
        assertTrue(text.contains("  - A: 梯度下降是指沿负梯度方向更新参数的方法  [00:12]"))
        assertTrue(text.contains("  - 原文：梯度下降是指沿负梯度方向更新参数的方法"))
        assertTrue(text.contains("[00:21]"))
        // 四张卡四行原文
        assertEquals(4, text.lines().count { it.startsWith("  - 原文：") })
    }

    /** 认不出原文的卡也在表里，只是没有原文那一行。 */
    @Test
    fun 认不出原文的卡也在表里() {
        val cards = ArrayList<QuizCards.Card>()
        cards.addAll(QuizCards.cards(md()))
        cards.add(orphan())
        val text = ContextLink.export(cards, md())
        assertTrue(text.contains("- **Q**: 这节课讲了什么？"))
        assertEquals(4, text.lines().count { it.startsWith("  - 原文：") })
    }

    /** quoteOf 只要那一行。 */
    @Test
    fun quoteOf只要那一行() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_POINT }
        assertEquals("注意力机制：分配权重的方式", ContextLink.quoteOf(card, md()))
        // 认不出就没有
        assertNull(ContextLink.quoteOf(orphan(), md()))
    }

    /** 空笔记：什么都没得认。 */
    @Test
    fun 空笔记返回空结果() {
        val card = QuizCards.cards(md()).first { it.kind == QuizCards.KIND_DEFINE }
        assertTrue(ContextLink.links(QuizCards.cards(""), "").isEmpty())
        assertTrue(ContextLink.cardsAt("", 15000L).isEmpty())
        assertEquals("", ContextLink.contextOf(card, ""))
        assertNull(ContextLink.linkOf(card, ""))
        assertEquals("", ContextLink.export(emptyList(), ""))
    }
}
