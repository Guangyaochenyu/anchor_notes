package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 笔记翻译：认语言、拆行、挑术语、拼请求、排对照、导出。
 */
@RunWith(AndroidJUnit4::class)
class TranslateTest {

    /** 时间戳标签：跟笔记里的一模一样。 */
    private fun stamp(t0: Long, t1: Long): String =
        "<span class=\"ts\" data-t0=\"" + t0 + "\" data-t1=\"" + t1 + "\">[00:01]</span>"

    /**
     * 一份带时间戳的笔记：
     * 标题不算内容，没有时间戳的行跳不回去，也不该收。
     */
    private fun md(): String = listOf(
        "# 课程标题",
        "- 梯度下降是指沿负梯度方向更新参数的方法 " + stamp(12000L, 20000L),
        "- 注意力机制通过计算注意力权重建模序列 " + stamp(21000L, 30000L),
        "这一行没有时间戳，跳不回去",
    ).joinToString("\n")

    /** 中文文本判成中文。 */
    @Test
    fun 中文判成中文() {
        assertEquals(Translate.Lang.ZH, Translate.detect("注意力机制是一种模型"))
        assertEquals(Translate.Lang.ZH, Translate.detect("梯度下降是指沿负梯度方向更新参数的方法"))
    }

    /** 英文文本判成英文。 */
    @Test
    fun 英文判成英文() {
        assertEquals(Translate.Lang.EN, Translate.detect("Gradient descent is an optimization algorithm"))
        assertEquals(Translate.Lang.EN, Translate.detect("The attention mechanism models the sequence"))
    }

    /** 日文里有假名，假名是日语独有的记号。 */
    @Test
    fun 日文判成日文() {
        assertEquals(Translate.Lang.JA, Translate.detect("今日は注意機構について説明します"))
        assertEquals(Translate.Lang.JA, Translate.detect("こんにちは"))
    }

    /** 韩文和俄文看的是谚文和西里尔字母。 */
    @Test
    fun 韩文和俄文认得出来() {
        assertEquals(Translate.Lang.KO, Translate.detect("안녕하세요 여러분"))
        assertEquals(Translate.Lang.RU, Translate.detect("Привет мир"))
    }

    /** 英法德西都是拉丁字母：看重音字符和常见虚词。 */
    @Test
    fun 英法德西分得开() {
        assertEquals(Translate.Lang.FR, Translate.detect("Le gradient est une méthode d'optimisation"))
        assertEquals(Translate.Lang.DE, Translate.detect("Der Gradient ist eine Methode zur Optimierung"))
        assertEquals(Translate.Lang.ES, Translate.detect("El gradiente es un método de optimización"))
    }

    /** 混着写的时候看谁占的多。 */
    @Test
    fun 混合文本按占比判() {
        // 中文多，判中文
        assertEquals(Translate.Lang.ZH, Translate.detect("梯度下降是一种常用的优化方法 gradient descent"))
        // 英文多，判英文
        assertEquals(Translate.Lang.EN, Translate.detect("The gradient descent method updates parameters 梯度下降"))
    }

    /** 空文本、空符号也得给个说得通的答案，不能崩。 */
    @Test
    fun 空文本判断不崩() {
        // 拿不准就当中文：这个 App 的主力场景就是中文课
        assertEquals(Translate.Lang.ZH, Translate.detect(""))
        assertEquals(Translate.Lang.ZH, Translate.detect("   "))
        assertEquals(Translate.Lang.ZH, Translate.detect("123"))
        assertEquals(Translate.Lang.ZH, Translate.detect("😀"))
    }

    /** 拆行能拿到时刻和正文。 */
    @Test
    fun 拆行拿到时刻和正文() {
        val rows = Translate.lines(md())
        assertEquals(2, rows.size)
        assertEquals("00:12", rows[0].first)
        assertEquals("梯度下降是指沿负梯度方向更新参数的方法", rows[0].second)
        assertEquals("00:21", rows[1].first)
        assertEquals("注意力机制通过计算注意力权重建模序列", rows[1].second)
        // 没有时间戳的行不收
        assertTrue(rows.none { it.second.contains("跳不回去") })
        // 空笔记拆不出东西
        assertTrue(Translate.lines("").isEmpty())
        assertTrue(Translate.lines("   \n\n ").isEmpty())
    }

    /** 正文里没有时间戳标签，也没有 markdown 记号。 */
    @Test
    fun 正文里没有时间戳标签() {
        for (row in Translate.lines(md())) {
            assertFalse("正文里还有标签：" + row.second, row.second.contains("<span"))
            assertFalse("正文里还有标签：" + row.second, row.second.contains("data-t0"))
            assertFalse("正文里还有列表记号：" + row.second, row.second.startsWith("- "))
        }
    }

    /** 术语表认得出英文术语、缩写和数字型号。 */
    @Test
    fun 术语表认出英文术语和数字型号() {
        val terms = Translate.glossary("ResNet-50 用 BERT 架构，学习率是 0.01，GPU 显存 16GB")
        assertTrue("没认出术语：" + terms, terms.contains("ResNet-50"))
        assertTrue("没认出术语：" + terms, terms.contains("BERT"))
        assertTrue("没认出数值：" + terms, terms.contains("0.01"))
        assertTrue("没认出缩写：" + terms, terms.contains("GPU"))
        assertTrue("没认出型号：" + terms, terms.contains("16GB"))
        // 同一个词只留一次
        assertEquals(terms.size, terms.toSet().size)
    }

    /** 公式和代码原样留着；常见虚词和序号不收。 */
    @Test
    fun 公式和代码留着虚词不收() {
        val terms = Translate.glossary("损失函数是 \$f(x)\$，用 torch 实现，第 12 步 the of is")
        assertTrue("没认出公式：" + terms, terms.contains("f(x)"))
        assertTrue("没认出代码：" + terms, terms.contains("torch"))
        // 常见英文虚词是要翻的，不该进术语表
        assertFalse("虚词不该收：" + terms, terms.contains("the"))
        assertFalse("虚词不该收：" + terms, terms.contains("of"))
        assertFalse("虚词不该收：" + terms, terms.contains("is"))
        // 两位数多半是序号
        assertFalse("序号不该收：" + terms, terms.contains("12"))
        // 空文本没有术语
        assertTrue(Translate.glossary("").isEmpty())
    }

    /** 术语表是空的也能拼出请求。 */
    @Test
    fun 术语表空也能构造请求() {
        val req = Translate.translateRequest("这是一段要翻译的笔记。", Translate.Lang.ZH, Translate.Lang.EN, emptyList())
        assertTrue(req.isNotEmpty())
        assertTrue(req.contains("这是一段要翻译的笔记。"))
        assertTrue(req.contains("【术语表】"))
    }

    /** 请求里有原语言、目标语言和术语表。 */
    @Test
    fun 请求里有原语言目标语言和术语表() {
        val req = Translate.translateRequest(
            "梯度下降是一种优化方法。",
            Translate.Lang.ZH,
            Translate.Lang.EN,
            listOf("BERT", "ResNet-50"),
        )
        assertTrue("没写原语言：" + req, req.contains("中文"))
        assertTrue("没写目标语言：" + req, req.contains("English"))
        assertTrue("没写术语：" + req, req.contains("BERT"))
        assertTrue("没写术语：" + req, req.contains("ResNet-50"))
        assertTrue("没写原文：" + req, req.contains("梯度下降是一种优化方法。"))
        assertTrue("没说要只输出译文：" + req, req.contains("只输出译文"))
    }

    /** 原语言和目标语言一样就不用翻。 */
    @Test
    fun 原语言目标语言相同返回空串() {
        assertEquals("", Translate.translateRequest("你好", Translate.Lang.ZH, Translate.Lang.ZH, emptyList()))
        assertEquals("", Translate.translateRequest("你好", Translate.Lang.EN, Translate.Lang.EN, listOf("BERT")))
        // 原文是空的也不用翻
        assertEquals("", Translate.translateRequest("", Translate.Lang.ZH, Translate.Lang.EN, emptyList()))
    }

    /** 对照排版一行一条，每条里有原文也有译文。 */
    @Test
    fun 对照排版每条一行() {
        val text = Translate.bilingual("你好\n再见", "Hello\nGoodbye")
        val rows = text.lines()
        assertEquals(2, rows.size)
        assertTrue(rows[0].contains("你好"))
        assertTrue(rows[0].contains("Hello"))
        assertTrue(rows[1].contains("再见"))
        assertTrue(rows[1].contains("Goodbye"))
        assertTrue(rows[0].contains("⇒"))
        // 两边都空的时候不输出东西
        assertEquals("", Translate.bilingual("", ""))
    }

    /** 导出的对照带时刻，译文按时刻存、按原文存都认。 */
    @Test
    fun 导出带时刻和对照() {
        val rows = listOf(
            "00:12" to "梯度下降是指沿负梯度方向更新参数的方法",
            "00:21" to "注意力机制通过计算注意力权重建模序列",
        )
        val text = Translate.export(
            rows,
            mapOf(
                "00:12" to "Gradient descent updates parameters along the negative gradient",
                "注意力机制通过计算注意力权重建模序列" to "Attention mechanism models the sequence",
            ),
        )
        assertTrue("没写时刻：" + text, text.contains("- 00:12"))
        assertTrue("没写时刻：" + text, text.contains("- 00:21"))
        assertTrue("没写原文：" + text, text.contains("梯度下降是指沿负梯度方向更新参数的方法"))
        assertTrue("没写译文：" + text, text.contains("Gradient descent updates parameters"))
        assertTrue("没写译文：" + text, text.contains("Attention mechanism models the sequence"))
        assertTrue("没有对照记号：" + text, text.contains("⇒"))
        // 还没翻出来的那条只写原文
        val partial = Translate.export(listOf("00:30" to "这一条还没翻"), emptyMap())
        assertTrue(partial.contains("- 00:30 这一条还没翻"))
        assertFalse("没翻的条不该有对照记号：" + partial, partial.contains("⇒"))
        // 空的导不出东西
        assertEquals("", Translate.export(emptyList(), emptyMap()))
    }

    /** 语种列表至少八种。 */
    @Test
    fun 语种列表至少八种() {
        assertTrue(Translate.Lang.values().size >= 8)
        assertTrue(Translate.supported().size >= 8)
        assertTrue(Translate.isSupported(Translate.Lang.ZH))
        assertTrue(Translate.isSupported(Translate.Lang.EN))
        assertTrue(Translate.isSupported(Translate.Lang.JA))
        // 认得出但还没做的语言要挡掉
        assertFalse(Translate.isSupported(Translate.Lang.IT))
        assertTrue(Translate.supported().none { it == Translate.Lang.IT })
    }
}
