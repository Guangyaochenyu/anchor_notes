package com.anchornotes.app

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URL

/**
 * 图片服务器：地址能取到，图能拿回来。
 */
@RunWith(AndroidJUnit4::class)
class ImageDiagTest {

    @Test
    fun 服务器能供图() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val server = ImageServer(ImageServer.defaultDir(ctx))
        server.start()
        server.copyAsset(ctx, "sample/baidu_logo.png", "diag_logo.png")
        val url = server.urlOf("diag_logo.png")
        assertTrue("地址要指向本机：" + url, url.startsWith("http://127.0.0.1:"))

        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        assertEquals("要拿到图：" + url, 200, conn.responseCode)
        val bytes = conn.inputStream.use { it.readBytes() }
        assertTrue("图不能是空的：" + bytes.size, bytes.size > 1000)
        server.stop()
    }

    @Test
    fun 取图器能拿到图() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val dir = ImageServer.defaultDir(ctx)
        val server = ImageServer(dir)
        server.start()
        server.copyAsset(ctx, "sample/baidu_logo.png", "diag_logo2.png")
        ImageLoader.useDir(dir)
        val url = server.urlOf("diag_logo2.png")
        var done = false
        ImageLoader.load(url) { done = true }
        var waited = 0
        while (!done && waited < 10000) {
            SystemClock.sleep(250)
            waited += 250
        }
        val bitmap = ImageLoader.cached(url)
        assertNotNull("要拿到位图：" + url, bitmap)
        assertEquals("宽要对", 202, bitmap?.width)
        server.stop()
    }
}
