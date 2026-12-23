package com.anchornotes.app

import android.webkit.WebView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 逐字动画是"一个一个"出来的，不是一下子全换。
 *
 * 办法：动画跑到一半时数一数页面上有几个字已经看得见了。
 * 这个数应该随时间往上走。
 */
@RunWith(AndroidJUnit4::class)
class WebPageAnimationTest {

    @Test
    fun 新加的字一个个出来_去掉的字一个个没() {
        val web = openPage("<p>你好</p>")
        setContent(web, "<p>你好啊乙丙丁戊己庚辛</p>")
        Thread.sleep(120)
        val first = visibleCount(web, "tin")
        Thread.sleep(260)
        val second = visibleCount(web, "tin")
        assertTrue("字应该是一个一个出现的：先 " + first + " 个，后来 " + second + " 个", second > first)
        assertTrue("一开始不该全出来：" + first, first < 8)

        Thread.sleep(1200)
        setContent(web, "<p>你好</p>")
        Thread.sleep(120)
        val gone1 = visibleCount(web, "tout")
        Thread.sleep(300)
        val gone2 = visibleCount(web, "tout")
        assertTrue("旧字应该是一个一个淡出的：先 " + gone1 + " 个，后来 " + gone2 + " 个", gone2 < gone1)
    }

    /** 现在已经看得见的字有几个。 */
    private fun visibleCount(web: WebView, cls: String): Int {
        val js = "(function(){var n=document.getElementsByClassName('" + cls + "');" +
            "var c=0;for(var i=0;i<n.length;i++){if(parseFloat(getComputedStyle(n[i]).opacity)>0.05){c++;}}return c;})()"
        val done = CountDownLatch(1)
        val out = StringBuilder()
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            web.evaluateJavascript(js) { r -> out.append(r?.trim()?.trim('"') ?: "0"); done.countDown() }
        }
        done.await(20, TimeUnit.SECONDS)
        return out.toString().toIntOrNull() ?: 0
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