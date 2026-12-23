package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Markdown 渲染成 HTML。
 */
@RunWith(AndroidJUnit4::class)
class HtmlTest {

    @Test
    fun 表格渲染成真的表格() {
        val html = HtmlRender.html("| 名称 | 说明 |\n|---|---|\n| 甲 | 一 |")
        assertTrue("要有 table：" + html, html.contains("<table>"))
        assertTrue("要有表头：" + html, html.contains("<th"))
        assertTrue("要有格子：" + html, html.contains("<td"))
        assertTrue(html.contains("甲"))
    }

    @Test
    fun 图片套上放大链接() {
        val html = HtmlRender.html("![图](http://127.0.0.1:8765/img/a.png)")
        assertTrue("要有 img：" + html, html.contains("<img"))
        assertTrue("要点能放大：" + html, html.contains("zoom?u="))
        assertTrue("图片要占六成宽：" + html, html.contains("width:60%"))
        assertTrue("图片要居中：" + html, html.contains("margin:.9em auto"))
    }

    @Test
    fun 图片换成内部地址() {
        val html = HtmlRender.html("![图](http://127.0.0.1:8765/img/a.png)")
        assertTrue("要用内部地址：" + html, html.contains("https://local.anchor/img/a.png"))
        assertTrue("原来的地址也要留着能放大：" + html, html.contains("zoom?u="))
    }

    @Test
    fun 引号不能被转义坏() {
        val html = HtmlRender.html("![图](http://127.0.0.1:8765/img/a.png)")
        // 引号前面多一个反斜杠，浏览器就会把地址当成相对路径，图片就成破图
        assertFalse("引号不能被转义坏：" + html, html.contains("\\\""))
        assertTrue("img 的地址要写对：" + html, html.contains("<img src=\"https://local.anchor/img/a.png\""))
    }

    @Test
    fun 删除线和引用块都在() {
        val html = HtmlRender.html("~~作废的一条~~\n\n> 引用的一句话")
        assertTrue("要有删除线：" + html, html.contains("<del>") || html.contains("<s>"))
        assertTrue("要有引用：" + html, html.contains("<blockquote>"))
    }

    @Test
    fun 嵌套列表保留层级() {
        val html = HtmlRender.html("- 第一层\n  - 第二层\n    - 第三层")
        assertTrue(html.contains("<ul>"))
        assertTrue(html.contains("<li>"))
        assertTrue("三层要有三层：" + html, html.split("<ul>").size >= 4)
    }

    @Test
    fun 标题按层级来() {
        val html = HtmlRender.html("# 一级\n\n## 二级\n\n### 三级")
        assertTrue(html.contains("<h1>"))
        assertTrue(html.contains("<h2>"))
        assertTrue(html.contains("<h3>"))
    }

    @Test
    fun 加粗和代码都留着() {
        val html = HtmlRender.html("**重点** 和 `code`")
        assertTrue(html.contains("<strong>"))
        assertTrue(html.contains("<code>"))
    }

    @Test
    fun 空地址的图不渲染() {
        val html = HtmlRender.html("![]( )")
        assertFalse("空地址不该渲染成破图：" + html, html.contains("<img"))
    }

    @Test
    fun 空文本不炸() {
        assertEquals("", HtmlRender.html("   "))
    }

    @Test
    fun 公式原样留着() {
        val html = HtmlRender.html("公式 " + "\$f(x)\$" + " 在这里")
        assertTrue("公式标记要留着：" + html, html.contains("\$f(x)\$"))
    }
}
