package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 分 P：一部视频拆成好几集，一集一份笔记。
 */
@RunWith(AndroidJUnit4::class)
class PartIndexTest {

    /** 合集课：同一个视频页里挂着好几集。 */
    private val base = "https://www.bilibili.com/video/BV1xx411c7mD"

    /** 另一部视频：拿来验键和身份都不会撞。 */
    private val other = "https://www.bilibili.com/video/BV1GB8j6jEXR"

    @Test
    fun 没有p参数就是第一集() {
        val part = PartIndex.partOf(base)
        assertEquals(1, part.page)
        assertEquals(0, part.index)
    }

    @Test
    fun 有p参数就是那一集() {
        val part = PartIndex.partOf(base + "?p=3")
        assertEquals(3, part.page)
        assertEquals(2, part.index)
    }

    @Test
    fun p写坏了回第一集() {
        assertEquals(1, PartIndex.partOf(base + "?p=0").page)
        assertEquals(1, PartIndex.partOf(base + "?p=-1").page)
        assertEquals(1, PartIndex.partOf(base + "?p=abc").page)
        // 名字像 p 的别的参数不算 p
        assertEquals(1, PartIndex.partOf(base + "?player=1").page)
    }

    @Test
    fun p在别的参数后面也认得出来() {
        assertEquals(2, PartIndex.partOf(base + "?t=10&p=2").page)
    }

    @Test
    fun p在最后也认得出来() {
        assertEquals(2, PartIndex.partOf(base + "?p=2&t=10").page)
    }

    /**
     * 同一集，键必须一模一样。
     *
     * 带不带 p、手机版还是网页版，都得是同一个键：
     * 否则同一集的笔记会散成好几份。
     */
    @Test
    fun 同一个视频同一个p键一样() {
        assertEquals(PartIndex.keyOf(base), PartIndex.keyOf(base + "?p=1"))
        assertEquals(
            PartIndex.keyOf(base + "?p=2"),
            PartIndex.keyOf("https://m.bilibili.com/video/BV1xx411c7mD?p=2"),
        )
    }

    @Test
    fun 同一个视频不同p键不一样() {
        assertTrue(PartIndex.keyOf(base + "?p=1") != PartIndex.keyOf(base + "?p=2"))
    }

    @Test
    fun 不同视频键不一样() {
        assertTrue(PartIndex.keyOf(base + "?p=1") != PartIndex.keyOf(other + "?p=1"))
    }

    @Test
    fun 拼链接会把旧的p换掉() {
        assertEquals(base + "?p=3", PartIndex.withPart(base + "?p=2", 3))
    }

    @Test
    fun 拼链接不会拼出两个p() {
        val out = PartIndex.withPart(base + "?p=2", 3)
        assertEquals(1, countOf(out, "?p="))
        assertEquals(3, PartIndex.partOf(out).page)
    }

    @Test
    fun 拼链接会补上没有的p() {
        assertEquals(base + "?p=2", PartIndex.withPart(base, 2))
    }

    @Test
    fun 拼链接留着别的参数() {
        assertEquals(base + "?t=10&p=2", PartIndex.withPart(base + "?t=10", 2))
    }

    @Test
    fun 同一视频不同p算同一个视频() {
        assertTrue(PartIndex.isSameVideo(base + "?p=1", base + "?p=3"))
        assertTrue(PartIndex.isSameVideo(base, base + "?p=3"))
    }

    @Test
    fun 不同视频不是同一个视频() {
        assertFalse(PartIndex.isSameVideo(base + "?p=1", other + "?p=1"))
    }

    @Test
    fun 只有一集就是只有一集() {
        val parts = PartIndex.pagesOf(base, 1)
        assertEquals(1, parts.size)
        assertEquals(1, parts[0].page)
        assertEquals(0, parts[0].index)
    }

    @Test
    fun 集数按顺序排() {
        val parts = PartIndex.pagesOf(base, 3)
        assertEquals(3, parts.size)
        assertEquals(1, parts[0].page)
        assertEquals(2, parts[1].page)
        assertEquals(3, parts[2].page)
        assertEquals(0, parts[0].index)
        assertEquals(2, parts[2].index)
    }

    @Test
    fun 没有集数就是没有() {
        assertTrue(PartIndex.pagesOf(base, 0).isEmpty())
    }

    /** 每一集都有自己的链接：笔记才落得到自己的地方去。 */
    @Test
    fun 每一集都有自己的链接() {
        val links = PartIndex.pagesOf(base, 3).map { PartIndex.withPart(base, it.page) }
        assertEquals(3, links.toSet().size)
        for (i in links.indices) {
            assertEquals(i + 1, PartIndex.partOf(links[i]).page)
        }
    }

    /** 数一段文字里出现了几次。 */
    private fun countOf(text: String, part: String): Int {
        var n = 0
        var i = text.indexOf(part)
        while (i >= 0) {
            n++
            i = text.indexOf(part, i + part.length)
        }
        return n
    }
}
