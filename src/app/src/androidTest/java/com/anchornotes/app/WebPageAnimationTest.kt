package com.anchornotes.app

import android.os.Looper
import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 笔记页的逐字动画：真的开一个网页，改一次内容，看新旧字是不是各归各的。
 */
@RunWith(AndroidJUnit4::class)
class WebPageAnimationTest {

    @Test
    fun 新加的字一个个出现_去掉的字一个个淡出() {
        val web = openPage("<p>你好</p>")
        setContent(web, "<p>你好啊</p>")
        Thread.sleep(400)
        assertEquals("新字 1 个、旧字 0 个", "1/0", countMarks(web))

        setContent(web, "<p>你好</p>")
        Thread.sleep(400)
        assertEquals("新字 0 个、旧字 1 个", "0/1", countMarks(web))
    }

    @Test
    fun 没变的字不动() {
        val web = openPage("<p>你好世界</p>")
        setContent(web, "<p>你好</p>")
        Thread.sleep(400)
        assertEquals("整段换掉时旧字 2 个", "0/2", countMarks(web))
    }

    @Test
    fun 第一次显示不动画() {
        val web = openPage("")
        setContent(web, "<p>你好</p>")
        Thread.sleep(400)
        assertEquals("第一次不该有动画", "0/0", countMarks(web))
    }

    /** 开一个网页，等它加载完。 */
    private fun openPage(body: String): WebView {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val loaded = CountDownLatch(1)
        lateinit var web: WebView
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            web = WebView(context)
            web.settings.javaScriptEnabled = true
            web.webViewClient = object : android.webkit.WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    loaded.countDown()
                }
            }
            web.loadDataWithBaseURL(
                "https://local.anchor/",
                WebPage.note(body),
                "text/html",
                "utf-8",
                null,
            )
        }
        loaded.await(20, TimeUnit.SECONDS)
        // 等页面里的脚本跑完
        Thread.sleep(500)
        return web
    }

    /** 换一次内容。 */
    private fun setContent(web: WebView, html: String) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            web.evaluateJavascript("setContent(" + org.json.JSONObject.quote(html) + ")", null)
        }
    }

    /** 数一数：几个字在浮现、几个字在淡出。 */
    private fun countMarks(web: WebView): String {
        val done = CountDownLatch(1)
        val out = StringBuilder()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            web.evaluateJavascript(
                "(function(){var a=document.getElementsByClassName('tin').length;" +
                "var b=document.getElementsByClassName('tout').length;" +
                "return a + '/' + b;})()",
            ) { result ->
                out.append(result?.trim()?.trim('"') ?: "")
                done.countDown()
            }
        }
        done.await(20, TimeUnit.SECONDS)
        return out.toString()
    }
}