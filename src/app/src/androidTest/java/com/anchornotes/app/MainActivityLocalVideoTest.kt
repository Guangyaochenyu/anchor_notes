package com.anchornotes.app

import android.content.Intent
import android.os.SystemClock
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 本机视频：来源认得准、文件复制得进来。
 *
 * 这一版把「视频从哪儿来」分清楚了：B 站链接、本机文件、
 * 还有认得出来但这版做不了的（YouTube）——认不出来的说清楚，不装懂。
 */
@RunWith(AndroidJUnit4::class)
class MainActivityLocalVideoTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private var activity: MainActivity? = null

    @Before
    fun setUp() {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity = instrumentation.startActivitySync(intent) as MainActivity
        instrumentation.waitForIdleSync()
    }

    @After
    fun tearDown() {
        val act = activity
        activity = null
        act?.finish()
        instrumentation.waitForIdleSync()
        SystemClock.sleep(1_000L)
    }

    /** 造一个几字节的假视频文件。 */
    private fun fakeVideo(name: String): File {
        val dir = File(context.cacheDir, "local-import")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, name)
        file.writeBytes("假视频内容".toByteArray())
        return file
    }

    /** 界面上的东西只能在主线程动。 */
    private fun applyInput(act: MainActivity, text: String): String {
        var result = ""
        instrumentation.runOnMainSync { result = act.applyVideoInput(text) }
        return result
    }

    /** 本机视频：复制进自己的目录，内容一样，名字带 local-。 */
    @Test
    fun 本机视频能复制进自己的目录() {
        val act = activity!!
        val source = fakeVideo("测试视频一.mp4")
        val target = act.importLocalNow(source)
        assertNotNull("复制不进来了", target)
        val file = target!!
        assertTrue("文件不在：" + file.absolutePath, file.exists())
        assertTrue("文件是空的", file.length() > 0L)
        assertTrue("名字不对：" + file.name, file.name.startsWith("local-"))
        assertTrue(
            "不在私有目录里：" + file.absolutePath,
            file.absolutePath.startsWith(context.filesDir.absolutePath)
        )
        assertEquals("内容不一样", source.readText(), file.readText())
    }

    /** 没有的文件：导不进来，也不该出错。 */
    @Test
    fun 不存在的文件导不进来() {
        val act = activity!!
        val missing = File(context.cacheDir, "根本没有这个.mp4")
        assertNull("不该复制出来", act.importLocalNow(missing))
    }

    /** 认不出来的来源：说清楚，不乱换视频。 */
    @Test
    fun 认不出来的来源会说明白() {
        val act = activity!!
        val badge = act.findViewById<TextView>(R.id.video_badge)
        val before = badge.text.toString()
        assertEquals("unknown", applyInput(act, "随便一段不是链接的话"))
        assertEquals("不该换视频：" + before, before, badge.text.toString())
    }

    /** YouTube：认得出来，但这版做不了，要说清楚。 */
    @Test
    fun YouTube链接说清楚这版不支持() {
        val act = activity!!
        val badge = act.findViewById<TextView>(R.id.video_badge)
        val before = badge.text.toString()
        assertEquals("youtube", applyInput(act, "https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("不该换视频：" + before, before, badge.text.toString())
    }

    /** 本机视频的路径：认得出来，复制在后台做，等它拷完。 */
    @Test
    fun 本机视频路径认得出来() {
        val act = activity!!
        val source = fakeVideo("测试视频二.mp4")
        assertEquals("local", applyInput(act, source.absolutePath))
        val target = File(File(context.filesDir, "videos"), "local-" + source.name)
        var ok = false
        for (i in 0 until 50) {
            if (target.exists() && target.length() > 0L) {
                ok = true
                break
            }
            SystemClock.sleep(100L)
        }
        assertTrue("没复制进来：" + target.absolutePath, ok)
    }

    /** 不同来源的缓存记号不会撞：B 站和本机文件各走各的。 */
    @Test
    fun 不同来源的缓存记号不会撞() {
        val bili = VideoKinds.cacheKeyOf("https://www.bilibili.com/video/BV1GB8j6jEXR")
        val local = VideoKinds.cacheKeyOf("/sdcard/Movies/课堂录像.mp4")
        val yt = VideoKinds.cacheKeyOf("https://youtu.be/dQw4w9WgXcQ")
        assertTrue("B 站记号不对：" + bili, bili.startsWith("bili-"))
        assertTrue("本机记号不对：" + local, local.startsWith("local-"))
        assertTrue("YouTube 记号不对：" + yt, yt.startsWith("yt-"))
        assertTrue("撞名了", bili != local && bili != yt && local != yt)
    }
}