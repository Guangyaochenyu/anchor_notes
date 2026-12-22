package com.anchornotes.app

import android.os.SystemClock
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 网页里的图片要真的显示出来。
 *
 * 用的是笔记页那条真实的路：Markdown -> HtmlRender -> 网页 -> 内部地址 -> 本地文件。
 * 网页用内部地址（https://local.anchor/img/x.png），由应用直接把本地文件给它；
 * 不走网络，也就不会被系统的明文流量策略拦成破图。
 */
@RunWith(AndroidJUnit4::class)
class WebImageDiagTest {

    @Test
    fun 图片能显示出来() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val instr = InstrumentationRegistry.getInstrumentation()
        val dir = ImageServer.defaultDir(ctx)
        val server = ImageServer(dir)
        server.start()
        server.copyAsset(ctx, "sample/baidu_logo.png", "web_diag.png")
        val bytes = File(dir, "web_diag.png").readBytes()
        val internal = LocalImages.internal(server.urlOf("web_diag.png"))

        val web = ArrayList<WebView>(1)
        instr.runOnMainSync {
            val view = WebView(ctx)
            web.add(view)
            view.settings.javaScriptEnabled = true
            view.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: android.webkit.WebResourceRequest,
                ): WebResourceResponse? {
                    val name = LocalImages.fileName(request.url.toString()) ?: return null
                    val file = File(dir, LocalImages.decode(name))
                    if (!file.exists()) return null
                    return WebResourceResponse("image/png", "utf-8", file.inputStream())
                }
            }
            // 走笔记页真实的渲染路：Markdown 进，HTML 出
            view.loadDataWithBaseURL(
                LocalImages.BASE + "/",
                HtmlRender.html("![图](" + server.urlOf("web_diag.png") + ")"),
                "text/html",
                "utf-8",
                null,
            )
        }
        SystemClock.sleep(2500)
        var out = ""
        instr.runOnMainSync {
            web[0].evaluateJavascript(
                "(function(){var i=document.getElementsByTagName(\"img\")[0];if(!i)return \"no-img\";return i.naturalWidth+\"x\"+i.naturalHeight;})()",
            ) { r -> out = r ?: "" }
        }
        SystemClock.sleep(1500)
        val size = out.trim().trim('"')
        assertEquals("图片要显示出来：" + size + "（内部地址 " + internal + "）", "202x66", size)
        assertTrue("图片字节要对：" + bytes.size, bytes.size > 1000)
        server.stop()
    }
}
