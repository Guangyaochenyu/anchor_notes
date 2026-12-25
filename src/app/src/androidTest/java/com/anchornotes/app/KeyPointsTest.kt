package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 关键词 / 待办 / 重点：分类、摘词、排序、去重、导出。
 */
@RunWith(AndroidJUnit4::class)
class KeyPointsTest {

    /** 时间戳标签：跟笔记里的一模一样。 */
    private fun stamp(t0: Long, t1: Long): String =
        "<span class=\"ts\" data-t0=\"" + t0 + "\" data-t1=\"" + t1 + "\">[00:01]</span>"

    /**
     * 一份笔记：术语行、待办行、重点行各一行，
     * 外加一行没有时间戳的（跳不回去，不该被挑出来）。
     */
    private fun md(): String = listOf(
        "- 梯度下降是指沿负梯度方向更新参数的方法 " + stamp(12000L, 20000L),
        "- 注意力机制通过计算注意力权重建模序列 " + stamp(21000L, 30000L),
        "- 要记得下周交课程设计报告 " + stamp(31000L, 35000L),
        "- 重点：卷积神经网络是图像处理的基础 " + stamp(40000L, 45000L),
        "- 梯度下降的学习率要调参 " + stamp(46000L, 50000L),
        "- 注意力机制在长文本上更稳 " + stamp(51000L, 55000L),
        "- 这一行没有时间戳，跳不回去",
    ).joinToString("\n")

    /** 同一件事写了两遍，只是时刻不同。 */
    private fun 重复的笔记(): String = listOf(
        "- 要记得下周交课程设计报告 " + stamp(31000L, 35000L),
        "- 要记得下周交课程设计报告 " + stamp(60000L, 65000L),
    ).joinToString("\n")

    /** 一整行都是虚词：不该摘出任何关键词。 */
    private fun 虚词那行(): String = "- 我们的这个就是这样 " + stamp(1000L, 2000L)

    /** 说「还没做」的行判成待办。 */
    @Test
    fun 含要记得的行判成待办() {
        val todos = KeyPoints.todos(md())
        assertEquals(1, todos.size)
        assertEquals(KeyPoints.Kind.待办, todos[0].kind)
        assertTrue(todos[0].text.contains("要记得"))
        assertTrue(todos[0].text.contains("课程设计报告"))
    }

    /** 说「讲重了」的行判成重点。 */
    @Test
    fun 含重点的行判成重点() {
        val highlights = KeyPoints.highlights(md())
        assertEquals(1, highlights.size)
        assertEquals(KeyPoints.Kind.重点, highlights[0].kind)
        assertTrue(highlights[0].text.contains("重点"))
        assertTrue(highlights[0].text.contains("卷积神经网络"))
    }

    /** 虚词不当关键词。 */
    @Test
    fun 关键词里没有停用词() {
        val stops = KeyPoints.stopWords()
        for (item in KeyPoints.keywords(md())) {
            assertTrue("不该摘出停用词：" + item.text, !stops.contains(item.text))
        }
        // 一整行虚词，一个词都摘不出来
        assertTrue(KeyPoints.keywords(虚词那行()).isEmpty())
        // 停用词表里确实有常见的虚词
        assertTrue(stops.contains("的"))
        assertTrue(stops.contains("了"))
        assertTrue(stops.contains("我们"))
        assertTrue(stops.contains("这个"))
        assertTrue(stops.contains("就是"))
        assertTrue(stops.contains("所以"))
    }

    /** 出现次数多的词排在前面。 */
    @Test
    fun 关键词按出现次数排序() {
        val keywords = KeyPoints.keywords(md())
        // 「梯度下降」和「注意力机制」都出现了两次，其余只出现一次
        assertEquals("梯度下降", keywords[0].text)
        assertEquals("注意力机制", keywords[1].text)
        assertTrue(keywords.indexOfFirst { it.text == "学习率" } > keywords.indexOfFirst { it.text == "注意力机制" })
        // 权重本身是从高到低的
        for (i in 1 until keywords.size) {
            assertTrue(
                "权重没有从高到低",
                keywords[i - 1].weight >= keywords[i].weight,
            )
        }
    }

    /** 没有时间戳的行被跳过：跳不回去的东西没有意义。 */
    @Test
    fun 没有时间戳的行被跳过() {
        val items = KeyPoints.items(md())
        // 六个关键词、一条待办、一条重点
        assertEquals(8, items.size)
        assertTrue(items.none { it.text.contains("没有时间戳") })
        // 笔记里没有时间戳就什么都挑不出来
        assertTrue(KeyPoints.items("- 甲乙丙").isEmpty())
    }

    /** 同一件事只留一条：留下最早出现的那次。 */
    @Test
    fun 同样的文字只留一条() {
        val todos = KeyPoints.todos(重复的笔记())
        assertEquals(1, todos.size)
        assertEquals(31000L, todos[0].atMs)
        // 整份清单里也没有重复的文字
        val texts = KeyPoints.items(重复的笔记()).map { it.text }
        assertEquals(texts.size, texts.toSet().size)
    }

    /** 每条都带着它来自视频的哪一刻。 */
    @Test
    fun 每条都带着时刻() {
        val items = KeyPoints.items(md())
        val todo = items.first { it.kind == KeyPoints.Kind.待办 }
        assertEquals(31000L, todo.atMs)
        assertEquals(35000L, todo.endMs)
        val highlight = items.first { it.kind == KeyPoints.Kind.重点 }
        assertEquals(40000L, highlight.atMs)
        assertEquals(45000L, highlight.endMs)
        // 关键词带着它第一次出现的那一刻
        val keyword = items.first { it.kind == KeyPoints.Kind.关键词 }
        assertEquals("梯度下降", keyword.text)
        assertEquals(12000L, keyword.atMs)
        assertEquals(20000L, keyword.endMs)
    }

    /** 重要程度都在 0 到 1 之间。 */
    @Test
    fun 权重都在零到一之间() {
        for (item in KeyPoints.items(md())) {
            assertTrue("权重不在范围内：" + item.weight, item.weight >= 0.0)
            assertTrue("权重不在范围内：" + item.weight, item.weight <= 1.0)
        }
    }

    /** 导出的清单分三段，每条带时刻。 */
    @Test
    fun 导出分三段且带时刻() {
        val text = KeyPoints.export(KeyPoints.items(md()))
        assertTrue(text.contains("## 关键词"))
        assertTrue(text.contains("## 待办"))
        assertTrue(text.contains("## 重点"))
        assertTrue(text.contains("- 00:12 梯度下降"))
        assertTrue(text.contains("- 00:31 要记得下周交课程设计报告"))
        assertTrue(text.contains("- 00:40 重点：卷积神经网络是图像处理的基础"))
        // 三段各有一段标题，互不串段
        assertTrue(text.indexOf("## 关键词") < text.indexOf("## 待办"))
        assertTrue(text.indexOf("## 待办") < text.indexOf("## 重点"))
        // 空的清单导不出东西来
        assertEquals("", KeyPoints.export(emptyList()))
    }

    /** 空笔记挑不出东西。 */
    @Test
    fun 空笔记挑不出东西() {
        assertTrue(KeyPoints.items("").isEmpty())
        assertTrue(KeyPoints.items("   \n\n  ").isEmpty())
        assertTrue(KeyPoints.keywords("").isEmpty())
        assertTrue(KeyPoints.todos("").isEmpty())
        assertTrue(KeyPoints.highlights("").isEmpty())
    }

    /** 三个入口各自只返回自己那一类。 */
    @Test
    fun 三个入口各自只返回自己那一类() {
        val keywords = KeyPoints.keywords(md())
        val todos = KeyPoints.todos(md())
        val highlights = KeyPoints.highlights(md())
        assertTrue(keywords.isNotEmpty())
        assertTrue(todos.isNotEmpty())
        assertTrue(highlights.isNotEmpty())
        assertTrue(keywords.all { it.kind == KeyPoints.Kind.关键词 })
        assertTrue(todos.all { it.kind == KeyPoints.Kind.待办 })
        assertTrue(highlights.all { it.kind == KeyPoints.Kind.重点 })
        // 三类加起来就是全部
        assertEquals(
            KeyPoints.items(md()).size,
            keywords.size + todos.size + highlights.size,
        )
    }
}
