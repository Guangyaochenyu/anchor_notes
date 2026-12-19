package com.anchornotes.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 术语表按读音匹配的纯逻辑测试：用的是一张小拼音表和几个数学术语。 */
class TermBankTest {

    private val readings = mapOf(
        '微' to "wei", '分' to "fen", '中' to "zhong", '值' to "zhi", '终' to "zhong",
        '止' to "zhi", '定' to "ding", '理' to "li", '罗' to "luo", '尔' to "er",
        '拉' to "la", '格' to "ge", '朗' to "lang", '日' to "ri", '柯' to "ke",
        '西' to "xi", '导' to "dao", '数' to "shu", '宗' to "zong",
    )

    private val bank = TermBank.of(
        readings,
        listOf("微分中值定理", "罗尔定理", "拉格朗日中值定理", "柯西中值定理", "导数"),
    )

    @Test
    fun homophoneErrorFindsTheTerm() {
        val found = bank.candidates("我们来讲微分终止定理")
        assertTrue("同音错字也要能匹配上", found.contains("微分中值定理"))
    }

    @Test
    fun accentErrorStillMatches() {
        // 平卷舌不分：把"中"读成了"宗"
        val found = bank.candidates("我们来讲微分宗值定理")
        assertTrue("平卷舌不分也要能匹配上", found.contains("微分中值定理"))
    }

    @Test
    fun exactTermIsFound() {
        assertTrue(bank.candidates("今天讲导数").contains("导数"))
    }

    @Test
    fun unrelatedTextFindsNothing() {
        assertEquals(emptyList<String>(), bank.candidates("今天天气很好"))
    }

    @Test
    fun longestMatchRanksFirst() {
        assertEquals("拉格朗日中值定理", bank.candidates("拉格朗日终止定理").first())
    }

    @Test
    fun limitIsRespected() {
        assertEquals(1, bank.candidates("我们来讲微分终止定理", 1).size)
    }

    @Test
    fun homophoneNoiseIsFiltered() {
        // "因为"和"音位"读音一模一样，但一个字面都对不上：这种候选只会把模型带偏
        val readings = mapOf(
            '因' to "yin", '为' to "wei", '音' to "yin", '位' to "wei",
            '今' to "jin", '天' to "tian",
        )
        val noisy = TermBank.of(readings, listOf("音位"))
        assertEquals(emptyList<String>(), noisy.candidates("因为今天"))
    }

    @Test
    fun halfLiteralMatchIsKept() {
        // 两个字里有一个字面是对的：这是最典型的同音错字，候选要留下
        val readings = mapOf(
            '成' to "cheng", '诺' to "nuo", '承' to "cheng", '今' to "jin", '天' to "tian",
        )
        val bank = TermBank.of(readings, listOf("承诺"))
        assertTrue(bank.candidates("今天讲成诺").contains("承诺"))
    }

    @Test
    fun candidatesAreLimitedToTheDomain() {
        val readings = mapOf(
            '微' to "wei", '分' to "fen", '中' to "zhong", '值' to "zhi", '终' to "zhong",
            '止' to "zhi", '定' to "ding", '理' to "li", '我' to "wo", '们' to "men",
            '来' to "lai", '讲' to "jiang", '光' to "guang", '合' to "he", '作' to "zuo",
            '用' to "yong",
        )
        val bank = TermBank.ofDomains(
            readings,
            listOf("微分中值定理" to "数学", "光合作用" to "生物"),
        )
        val text = "我们来讲微分终止定理和光合作用"
        val all = bank.candidates(text, 10)
        assertTrue(all.contains("微分中值定理"))
        assertTrue(all.contains("光合作用"))
        val math = bank.candidates(text, 10, "数学")
        assertTrue(math.contains("微分中值定理"))
        assertFalse("别的领域的词不带上", math.contains("光合作用"))
    }

    @Test
    fun unlabelledTermsAlwaysMatch() {
        val readings = mapOf(
            '导' to "dao", '数' to "shu", '今' to "jin", '天' to "tian", '讲' to "jiang",
        )
        val bank = TermBank.of(readings, listOf("导数"))
        assertTrue("没打标签的词库不按领域筛", bank.candidates("今天讲导数", 10, "物理").contains("导数"))
    }

    @Test
    fun allKeepsOrderAndDomainsAreListed() {
        val readings = mapOf(
            '导' to "dao", '数' to "shu", '光' to "guang", '合' to "he", '作' to "zuo",
            '用' to "yong",
        )
        val bank = TermBank.ofDomains(readings, listOf("导数" to "数学", "光合作用" to "生物"))
        assertEquals(listOf("导数", "光合作用"), bank.all())
        assertEquals(setOf("数学", "生物"), bank.domains())
        assertEquals(2, bank.size())
    }
}
