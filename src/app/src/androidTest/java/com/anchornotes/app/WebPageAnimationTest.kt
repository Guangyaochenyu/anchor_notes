package com.anchornotes.app

import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 笔记页的逐字动画：只动真正变了的地方。
 *
 * 模型每次都把整篇笔记返回，但真正新讲的往往只有一两条。
 * 所以没变的条目必须一个字都不动，只有新增的条目才逐字浮现。
 */
@RunWith(AndroidJUnit4::class)
class WebPageAnimationTest {

    @Test
    fun 没变的条目一个字都不动() {
        val web = openPage("<ul><li>第一条</li><li>第二条</li></ul>")
        setContent(web, "<ul><li>第一条</li><li>第二条</li><li>第三条</li></ul>")
        Thread.sleep(400)
        assertEquals("只有新加的那条在动", "3/0", countMarks(web))
    }

    @Test
    fun 去掉一条会逐字淡出() {
        val web = openPage("<ul><li>第一条</li><li>第二条</li></ul>")
        setContent(web, "<ul><li>第一条</li></ul>")
        Thread.sleep(400)
        assertEquals("去掉的那条要淡出", "0/3", countMarks(web))
    }

    @Test
    fun 改写一条等于旧的淡出新的浮现() {
        val web = openPage("<ul><li>第一条</li></ul>")
        setContent(web, "<ul><li>第一条改了</li></ul>")
        Thread.sleep(400)
        assertEquals("改写等于删旧加新", "5/3", countMarks(web))
    }

    @Test
    fun 新加的条目是一个字一个字出来的() {
        val web = openPage("<ul><li>第一条</li></ul>")
        setContent(web, "<ul><li>第一条</li><li>新的一条很长很长</li></ul>")
        Thread.sleep(120)
        val first = visibleCount(web, "tin")
        Thread.sleep(260)
        val second = visibleCount(web, "tin")
        assertTrue("字应该一个一个出来：先 " + first + " 个，后来 " + second + " 个", second > first)
        assertTrue("一开始不该全出来：" + first, first < 8)
    }

    @Test
    fun 第一次显示不动画() {
        val web = openPage("")
        setContent(web, "<ul><li>你好</li></ul>")
        Thread.sleep(400)
        assertEquals("第一次不该有动画", "0/0", countMarks(web))
    }

    /** 有几个字在浮现、几个字在淡出。 */
    private fun countMarks(web: WebView): String {
        val js = "(function(){var a=document.getElementsByClassName('tin').length;" +
            "var b=document.getElementsByClassName('tout').length;" +
            "return a + '/' + b;})()"
        return eval(web, js)
    }

    /** 现在已经看得见的字有几个。 */
    private fun visibleCount(web: WebView, cls: String): Int {
        val js = "(function(){var n=document.getElementsByClassName('" + cls + "');" +
            "var c=0;for(var i=0;i<n.length;i++){if(parseFloat(getComputedStyle(n[i]).opacity)>0.05){c++;}}return c;})()"
        return eval(web, js).toIntOrNull() ?: 0
    }

    private fun eval(web: WebView, js: String): String {
        val done = CountDownLatch(1)
        val out = StringBuilder()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            web.evaluateJavascript(js) { r -> out.append(r?.trim()?.trim('"') ?: "0"); done.countDown() }
        }
        done.await(20, TimeUnit.SECONDS)
        return out.toString()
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
        Thread.sleep(500)
        return web
    }

    /** 换一次内容。 */
    private fun setContent(web: WebView, html: String) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            web.evaluateJavascript("setContent(" + org.json.JSONObject.quote(html) + ")", null)
        }
    }
}