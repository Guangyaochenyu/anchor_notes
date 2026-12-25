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
import org.junit.Assume.assumeTrue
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

    /**
     * 跑一轮真同步：本地笔记传上去，远端多出来的收进来。
     *
     * 连的是本机那台假 WebDAV 服务器（.tools/FakeDav.java）：
     * 服务器不在就跳过，不算失败。
     */
    @Test
    fun 跑一轮真同步() {
        assumeTrue("本机假 WebDAV 没起来，这个用例跳过", serverUp())
        val act = activity!!
        val config = WebDavSync.Config("http://127.0.0.1:8081/dav/", "davuser", "davpass", "锚点笔记")

        // 远端放一份本地没有的：模拟另一台设备上写的笔记
        val remoteLink = "dav-remote-" + System.currentTimeMillis()
        val path = WebDavSync.remotePath(config, remoteLink)
        assertTrue("远端那份没放上去", WebDavClient.put(config, path, "---\ntitle: 远端写的\nsource: $remoteLink\n---\n\n远端正文\n"))

        // 本地也放一份：应该被传上去
        NoteStore.save(context, "dav-local-" + System.currentTimeMillis(), "本地写的", "本地正文")

        val r = act.syncOnce(config)
        println("[sync] 上传 " + r.uploaded + " 下载 " + r.downloaded + " 收进 " + r.imported)
        assertTrue("本地笔记该传上去", r.uploaded >= 1)
        assertTrue("远端多的该收进来", r.imported >= 1)
        assertTrue("收进来的笔记没在本地", NoteStore.has(context, remoteLink))
        assertTrue("收进来的正文不对", NoteStore.load(context, remoteLink).contains("远端正文"))
    }

    /** 假服务器在不在：连个端口，能连上就算在。 */
    private fun serverUp(): Boolean {
        return try {
            val s = java.net.Socket()
            s.connect(java.net.InetSocketAddress("127.0.0.1", 8081), 2000)
            s.close()
            true
        } catch (t: Throwable) {
            println("[sync] 假服务器连不上: " + t)
            false
        }
    }
}
