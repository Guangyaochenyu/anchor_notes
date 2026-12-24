package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 笔记页的逐字动画：新的字一个个浮现，旧的字一个个淡出。
 */
@RunWith(AndroidJUnit4::class)
class WebPageTest {

    @Test
    fun 笔记页会一个字一个字地换() {
        val page = WebPage.note("")
        assertTrue(page, page.contains("var ANIMATE = true"))
        assertTrue(page, page.contains(".tin {"))
        assertTrue(page, page.contains(".tout {"))
        assertTrue(page, page.contains("function morph"))
    }

    @Test
    fun 时间戳能点开视频() {
        val page = WebPage.note("")
        assertTrue(page, page.contains("stamp?ms="))
        assertTrue(page, page.contains("data-t0"))
        assertTrue(page, page.contains("cursor: pointer"))
    }

    @Test
    fun 视频走到哪里笔记就亮哪里() {
        val page = WebPage.note("")
        assertTrue(page, page.contains("function highlight"))
        assertTrue(page, page.contains(".cur {"))
    }

    @Test
    fun ocr页不一个字一个字地换() {
        val page = WebPage.ocr("")
        assertTrue(page, page.contains("var ANIMATE = false"))
        assertFalse(page, page.contains(".tin {"))
    }
}