package com.anchornotes.app

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 本地导入：认得出音频、PDF、幻灯片，也知道它们各自该怎么办。
 *
 * 这一版的规矩是：音频去转写，文档去认字，视频照旧播。
 */
@RunWith(AndroidJUnit4::class)
class MainActivityLocalImportTest {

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
        SystemClock.sleep(500L)
    }

    /** 界面上的东西只能在主线程动。 */
    private fun applyInput(act: MainActivity, text: String): String {
        var result = ""
        instrumentation.runOnMainSync { result = act.applyVideoInput(text) }
        return result
    }

    /** 音频路径：认得出来。 */
    @Test
    fun 音频路径认得出来() {
        val act = activity!!
        assertEquals("local", applyInput(act, "/sdcard/Movies/讲台录音.mp3"))
    }

    /** PDF 路径：认得出来。 */
    @Test
    fun PDF路径认得出来() {
        val act = activity!!
        assertEquals("local", applyInput(act, "/sdcard/Documents/讲义.pdf"))
    }

    /** 幻灯片路径：认得出来。 */
    @Test
    fun 幻灯片路径认得出来() {
        val act = activity!!
        assertEquals("local", applyInput(act, "/sdcard/Documents/第一章.pptx"))
    }

    /** 后缀不认得：还是认不出来。 */
    @Test
    fun 认不出来的后缀还是认不出来() {
        val act = activity!!
        assertEquals("unknown", applyInput(act, "/sdcard/Documents/讲义.xyz"))
    }

    /** 音频：转写，不认字。 */
    @Test
    fun 音频要去转写() {
        val plan = LocalImport.planOf("讲台录音.mp3")
        assertNotNull("方案丢了", plan)
        assertEquals(LocalImport.Kind.音频, plan!!.kind)
        assertTrue("音频该转写", plan.needsAsr)
        assertFalse("音频不用认字", plan.needsOcr)
    }

    /** PDF：认字，不转写。 */
    @Test
    fun PDF要去认字() {
        val plan = LocalImport.planOf("讲义.pdf")
        assertNotNull("方案丢了", plan)
        assertEquals(LocalImport.Kind.PDF, plan!!.kind)
        assertTrue("PDF 该认字", plan.needsOcr)
        assertFalse("PDF 不用转写", plan.needsAsr)
    }

    /** 幻灯片：认字。 */
    @Test
    fun 幻灯片要去认字() {
        val plan = LocalImport.planOf("第一章.pptx")
        assertNotNull("方案丢了", plan)
        assertEquals(LocalImport.Kind.PPT, plan!!.kind)
        assertTrue("幻灯片该认字", plan.needsOcr)
    }

    /** 音频也复制得进来：文件名安全、内容一样。 */
    @Test
    fun 音频也复制得进来() {
        val act = activity!!
        val dir = File(context.cacheDir, "local-import")
        if (!dir.exists()) dir.mkdirs()
        val source = File(dir, "课堂录音 一.mp3")
        source.writeBytes("假音频".toByteArray())
        val target = act.importLocalNow(source)
        assertNotNull("复制不进来了", target)
        assertTrue("名字不安全：" + target!!.name, target.name.startsWith("local-"))
        assertFalse("名字里还有空格", target.name.contains(" "))
        assertEquals("内容不一样", source.readText(), target.readText())
    }
}