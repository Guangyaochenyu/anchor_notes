package com.anchornotes.app

import android.content.Context
import android.content.Intent
import android.os.SystemClock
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

/**
 * WebDAV 同步：配置存在这台设备上，本地笔记换成了同步要的样子。
 */
@RunWith(AndroidJUnit4::class)
class MainActivityWebDavTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private val context = instrumentation.targetContext

    private var activity: MainActivity? = null

    @Before
    fun setUp() {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity = instrumentation.startActivitySync(intent) as MainActivity
        instrumentation.waitForIdleSync()
        // 配置是留着跨次运行的，先清掉，测试才有干净的起点
        context.getSharedPreferences("anchor_notes", Context.MODE_PRIVATE)
            .edit().remove("webdav_url").remove("webdav_user").remove("webdav_pass").commit()
    }

    @After
    fun tearDown() {
        val act = activity
        activity = null
        act?.finish()
        instrumentation.waitForIdleSync()
        SystemClock.sleep(300L)
    }

    /** 没配过就没什么可读的。 */
    @Test
    fun 没配过是空的() {
        assertNull("不该有配置", activity!!.webDavConfig())
    }

    /** 配过就能读回来。 */
    @Test
    fun 配置存得住() {
        val act = activity!!
        val config = WebDavSync.Config("https://dav.example.com/dav", "me", "pw")
        act.saveWebDavConfig(config)
        val back = act.webDavConfig()
        assertNotNull("没存住", back)
        assertEquals("地址不对", "https://dav.example.com/dav", back!!.baseUrl)
        assertEquals("账号不对", "me", back.user)
        assertEquals("密码不对", "pw", back.password)
    }

    /** 配置有问题时给一句人话。 */
    @Test
    fun 配置有问题有提示() {
        val act = activity!!
        act.saveWebDavConfig(WebDavSync.Config("不是地址", "me", "pw"))
        val back = act.webDavConfig()
        assertNotNull("不该存空配置", back)
        assertTrue("没提示", WebDavSync.validate(back!!).isNotEmpty())
    }

    /** 本地笔记换成了同步要的样子：正文带 front-matter。 */
    @Test
    fun 本地笔记带frontmatter() {
        val act = activity!!
        NoteStore.save(context, "dav-test-" + System.currentTimeMillis(), "课程丁", "正文在这里")
        val notes = act.syncLocalNotes()
        assertTrue("没有笔记", notes.isNotEmpty())
        val one = notes.first { it.markdown.contains("正文在这里") }
        assertTrue("没有 front-matter", one.markdown.startsWith("---\n"))
        assertTrue("没有来源", one.markdown.contains("source:"))
    }
}
