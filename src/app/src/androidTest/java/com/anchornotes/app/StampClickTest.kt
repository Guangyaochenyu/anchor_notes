package com.anchornotes.app

import android.webkit.ValueCallback
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * 点笔记里的时间戳：网页那边点一下，Android 这边要收到跳过去的请求。
 *
 * 这一组用真的 WebView 跑：脚本里的事件委托要是没绑上，光看代码发现不了。
 */
@RunWith(AndroidJUnit4::class)
class StampClickTest {

    /** 笔记页的基准地址。 */
    private val base = "https://local.anchor/"

    /** 地址里带时间戳时，能解析出那一刻。 */
    @Test
    fun 时间戳地址能解析出毫秒() {
        assertEquals(12000L, NoteReplays.targetOf("https://local.anchor/stamp?ms=12000"))
        assertNull(NoteReplays.targetOf("https://local.anchor/zoom?u=x"))
        assertNull(NoteReplays.targetOf("https://www.bilibili.com/video/BV1"))
    }

    /**
     * 在真网页里点那个时间戳：它会变成一个跳视频的请求。
     */
    @Test
    fun 点时间戳会跳到视频对应位置() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val loaded = CountDownLatch(1)
        val clicked = CountDownLatch(1)
        val asked = AtomicReference("")

        // WebView 只能在主线程建：别的线程没有 Looper，会直接抛异常
        lateinit var web: WebView
        instrument.runOnMainSync {
            web = WebView(context)
            web.settings.javaScriptEnabled = true
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    loaded.countDown()
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    asked.set(request.url.toString())
                    clicked.countDown()
                    return true
                }
            }
            web.loadDataWithBaseURL(base, WebPage.note(""), "text/html", "utf-8", null)
        }
        assertTrue("页面要加载出来", loaded.await(20, TimeUnit.SECONDS))

        // 笔记是听课时一条条长出来的：先放一条旧的，再更新一次。
        // 只有第二次更新才会走打字机动画，动画会把新条目的字一个个拆开。
        val oldHtml = "- 旧的一条 <span class=\"ts\" data-t0=\"5000\" data-t1=\"5000\">[00:05]</span>"
        update(instrument, web, HtmlRender.html(oldHtml))
        val html = "- 新的一条 <span class=\"ts\" data-t0=\"12000\" data-t1=\"12000\">[00:12]</span>"
        update(instrument, web, HtmlRender.html(html))

        // 时间戳是入口，不能被拆成一堆小字：拆了就不好点
        val inner = AtomicReference("")
        eval(instrument, web, "(function(){var t=document.querySelector('.ts[data-t0=\"12000\"]');" +
            "return t ? t.innerHTML : 'NONE';})()") { value -> inner.set(value) }
        assertTrue("页面上要有时间戳：" + inner.get(), inner.get().contains("00:12"))
        assertTrue("时间戳不该被拆字：" + inner.get(), !inner.get().contains("<span"))

        // 点的位置要贴近真人：点时间戳里的那个字
        eval(instrument, web, "(function(){var t=document.querySelector('.ts[data-t0=\"12000\"]');" +
            "if (!t) return 'NONE';" +
            "var n = t.querySelector('span') || t;" +
            "n.click();" +
            "return 'OK';})()") { }

        assertTrue("点时间戳要发出请求", clicked.await(20, TimeUnit.SECONDS))
        assertTrue("要跳到视频对应位置：" + asked.get(), asked.get().contains("stamp?ms=12000"))

        instrument.runOnMainSync { web.destroy() }
    }

    /**
     * 就算时间戳里面被拆出了别的元素，点它也一样要跳：认的是带 data-t0 的祖先。
     */
    @Test
    fun 点时间戳里面的字也跳得动() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val loaded = CountDownLatch(1)
        val clicked = CountDownLatch(1)
        val asked = AtomicReference("")

        lateinit var web: WebView
        instrument.runOnMainSync {
            web = WebView(context)
            web.settings.javaScriptEnabled = true
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    loaded.countDown()
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    asked.set(request.url.toString())
                    clicked.countDown()
                    return true
                }
            }
            web.loadDataWithBaseURL(base, WebPage.note(""), "text/html", "utf-8", null)
        }
        assertTrue("页面要加载出来", loaded.await(20, TimeUnit.SECONDS))

        // 时间戳里塞了别的元素：点里面的字，也要认到外面那个时间戳
        val frag = "<ul><li>一条笔记 <span class='ts' data-t0='30000' data-t1='30000'>" +
            "<b id='inner'>[00:30]</b></span></li></ul>"
        eval(instrument, web, "document.getElementById('c').innerHTML=" + quote(frag) + ";") { }
        eval(instrument, web, "document.getElementById('inner').click()") { }

        assertTrue("点时间戳要发出请求", clicked.await(20, TimeUnit.SECONDS))
        assertTrue("要跳到视频对应位置：" + asked.get(), asked.get().contains("stamp?ms=30000"))

        instrument.runOnMainSync { web.destroy() }
    }

    /**
     * 视频走到哪儿，笔记里对应那一条要亮起来。
     */
    @Test
    fun 播放时笔记跟着高亮() {
        val instrument = InstrumentationRegistry.getInstrumentation()
        val context = instrument.targetContext
        val loaded = CountDownLatch(1)

        lateinit var web: WebView
        instrument.runOnMainSync {
            web = WebView(context)
            web.settings.javaScriptEnabled = true
            web.webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    loaded.countDown()
                }
            }
            web.loadDataWithBaseURL(base, WebPage.note(""), "text/html", "utf-8", null)
        }
        assertTrue("页面要加载出来", loaded.await(20, TimeUnit.SECONDS))

        val html = "- 第一条 <span class=\"ts\" data-t0=\"10000\" data-t1=\"15000\">[00:10]</span>\n" +
            "- 第二条 <span class=\"ts\" data-t0=\"20000\" data-t1=\"25000\">[00:20]</span>"
        update(instrument, web, HtmlRender.html(html))

        assertTrue("走到 21 秒该亮第二条", highlighted(instrument, web, 21000).contains("第二条"))
        assertTrue("走到 15 秒该亮第一条", highlighted(instrument, web, 15000).contains("第一条"))
        assertEquals("还没到第一条就不该亮", "", highlighted(instrument, web, 5000))

        instrument.runOnMainSync { web.destroy() }
    }

    /** 让页面更新一次内容，走笔记真实的样子：打字机动画会拆字。 */
    private fun update(instrument: android.app.Instrumentation, web: WebView, html: String) {
        val done = CountDownLatch(1)
        val value = AtomicReference("")
        eval(instrument, web, "setContent(" + quote(html) + ")") { result ->
            value.set(result)
            done.countDown()
        }
        assertTrue("内容要更新进去", done.await(10, TimeUnit.SECONDS))
    }

    /** 让页面高亮到那一刻，返回被高亮那一条的文字。 */
    private fun highlighted(instrument: android.app.Instrumentation, web: WebView, ms: Long): String {
        val value = AtomicReference("")
        eval(instrument, web, "highlight(" + ms + ");" +
            "(function(){var e=document.querySelector('#c .cur');" +
            "return e ? e.textContent : '';})()") { result -> value.set(result) }
        return unquote(value.get())
    }

    /** 在页面里跑一段脚本，把结果拿回来。 */
    private fun eval(
        instrument: android.app.Instrumentation,
        web: WebView,
        script: String,
        onValue: (String) -> Unit,
    ) {
        val done = CountDownLatch(1)
        instrument.runOnMainSync {
            web.evaluateJavascript(
                script,
                object : ValueCallback<String> {
                    override fun onReceiveValue(value: String?) {
                        onValue(value ?: "")
                        done.countDown()
                    }
                },
            )
        }
        assertTrue("脚本要跑出结果", done.await(20, TimeUnit.SECONDS))
    }

    /** 把一段文本变成能塞进脚本里的字符串。 */
    private fun quote(text: String): String = JSONObject.quote(text)

    /** evaluateJavascript 回来的是 JSON 编码过的字符串，这里还原成普通文字。 */
    private fun unquote(raw: String): String {
        if (raw.isBlank()) return ""
        return try {
            (JSONTokener(raw).nextValue() as? String) ?: ""
        } catch (e: Exception) {
            raw
        }
    }
}
