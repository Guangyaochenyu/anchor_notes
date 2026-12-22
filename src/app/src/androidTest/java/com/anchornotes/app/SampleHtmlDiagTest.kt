package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import org.junit.runner.RunWith

/** 把示例渲染出来的 HTML 打出来，看图片那段到底长什么样。 */
@RunWith(AndroidJUnit4::class)
class SampleHtmlDiagTest {

    @Test
    fun printSampleHtml() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val text = ctx.assets.open("sample/markdown_sample.md").bufferedReader().use { it.readText() }
        val md = text.replace("{{IMG_BASE}}", "http://127.0.0.1:8765")
        val html = HtmlRender.html(md)
        val i = html.indexOf("<img")
        val from = if (i < 0) 0 else maxOf(0, i - 120)
        val to = if (i < 0) html.length else minOf(html.length, i + 400)
        val snippet = html.substring(from, to).replace("\n", "~").replace("\r", "")
        println("DIAG|img=" + snippet.replace("\"", "Q"))
        println("DIAG|backslashes=" + snippet.count { it == '\\' })
        println("DIAG|quotes=" + snippet.count { it == '"' })
        // 引号前多一个反斜杠，图片地址就会被当成相对路径
        assertEquals("引号前不能有反斜杠：" + snippet, 0, snippet.count { it == '\\' })
        assertTrue("图片地址要写对：" + snippet, snippet.contains("<img src=\"https://local.anchor/img/baidu_logo.png\""))
    }
}
