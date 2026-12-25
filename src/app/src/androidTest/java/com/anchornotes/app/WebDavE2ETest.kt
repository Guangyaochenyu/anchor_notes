package com.anchornotes.app

import java.net.InetSocketAddress
import java.net.Socket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * 端到端验一遍真的 WebDAV 协议。
 *
 * 连的是本机那台假服务器（.tools/FakeDav.java，跑在容器里，
 * 模拟器用 adb reverse tcp:8081 tcp:8081 转到它）。
 *
 * 服务器不在的时候整组跳过，不算失败：
 * 这组是开发脚手架，不该拖垮没有服务器的那台机器。
 */
class WebDavE2ETest {

    private val config = WebDavSync.Config(
        baseUrl = "http://127.0.0.1:8081/dav/",
        user = "davuser",
        password = "davpass",
        folder = "锚点笔记",
    )

    @Before
    fun up() {
        assumeTrue("本机假 WebDAV 没起来，这组测试跳过", serverUp())
    }

    /** 服务器在不在：连个端口，能连上就算在。 */
    private fun serverUp(): Boolean {
        return try {
            val s = Socket()
            s.connect(InetSocketAddress("127.0.0.1", 8081), 2000)
            s.close()
            true
        } catch (t: Throwable) {
            println("[e2e] 服务器连不上: " + t)
            false
        }
    }

    /**
     * PROPFIND 是 WebDAV 的命根子。
     *
     * 以前这里用 HttpURLConnection，它不认 PROPFIND，一设就抛
     * ProtocolException，整个同步在真机上是废的。这条用例就是钉住这点。
     */
    @Test
    fun propfind能发出去() {
        val r = WebDavClient.request(config, "PROPFIND", WebDavSync.url(config, config.folder.trim().trim('/')), null, mapOf("Depth" to "1"))
        println("[e2e] PROPFIND code=" + r.code)
        assertEquals("PROPFIND 没发出去", 207, r.code)
    }

    @Test
    fun 建文件夹传文件再读回来() {
        println("[e2e] ensureFolder=" + WebDavClient.ensureFolder(config))
        val path = WebDavSync.remotePath(config, "20250101-120000-端到端测试")
        println("[e2e] remotePath=" + path)
        val body = "---\ntitle: 端到端测试\nsource: 20250101-120000-端到端测试\n---\n\n正文一二三\n"
        val ok = WebDavClient.put(config, path, body)
        println("[e2e] put=" + ok)
        assertTrue("上传应当成功", ok)

        val got = WebDavClient.get(config, path)
        println("[e2e] get code=" + got.code + " body=" + got.body)
        assertTrue("回读应当成功", got.ok())
        assertTrue("正文应当一致", got.body.contains("正文一二三"))
        assertEquals("认回来的 link", "20250101-120000-端到端测试", WebDavSync.linkOf(got.body))
        assertEquals("剥出来的正文", "正文一二三", WebDavSync.bodyOf(got.body).trim())
    }

    /**
     * 列目录要对得上：服务器回的地址带着它自己那一段（/dav/），
     * 剥掉之后才跟本地算的路径一样。
     */
    @Test
    fun 列目录对得上() {
        assertTrue(WebDavClient.ensureFolder(config))
        val path = WebDavSync.remotePath(config, "20250102-090000-列目录测试")
        WebDavClient.put(config, path, "---\ntitle: 列目录测试\n---\n\n列目录\n")
        val list = WebDavClient.list(config)
        println("[e2e] list size=" + list.size)
        for (r in list) {
            println("[e2e] remote path=" + r.path + " size=" + r.size + " modified=" + r.modifiedAt)
        }
        println("[e2e] 期望 path=" + path)
        val hit = list.any { it.path.trimStart('/') == path.trimStart('/') }
        println("[e2e] 能不能对上=" + hit)
        assertTrue("列目录应当能对上刚上传的文件", hit)
    }

    @Test
    fun 错密码被挡在门外() {
        val bad = WebDavSync.Config(config.baseUrl, config.user, "错密码", config.folder)
        val r = WebDavClient.request(bad, "PROPFIND", WebDavSync.url(bad, config.folder.trim().trim('/')), null, mapOf("Depth" to "1"))
        println("[e2e] 错密码 code=" + r.code)
        assertEquals("错密码应当被挡在门外", 401, r.code)
    }

    /** 本地比远端新 → 该传一份上去。 */
    @Test
    fun 本地更新了就该传() {
        assertTrue(WebDavClient.ensureFolder(config))
        val link = "20250103-080000-上传计划"
        val path = WebDavSync.remotePath(config, link)
        WebDavClient.put(config, path, "---\ntitle: 上传计划\nsource: $link\n---\n\n远端旧内容\n")
        val list = WebDavClient.list(config)
        val local = listOf(WebDavSync.LocalNote(link, "本地新内容", 4102444800000L))
        val plan = WebDavSync.plan(config, local, list)
        println("[e2e] plan=" + plan.summary() + " uploads=" + plan.uploads.size + " downloads=" + plan.downloads.size + " remoteOnly=" + plan.remoteOnly.size)
        assertEquals("上传一份", 1, plan.uploads.size)
        assertEquals("上传的路径要对得上", path, plan.uploads[0].path)
    }

    /** 远端比本地新 → 该拿一份回来。 */
    @Test
    fun 远端更新了就该拿() {
        assertTrue(WebDavClient.ensureFolder(config))
        val link = "20250104-070000-下载计划"
        val path = WebDavSync.remotePath(config, link)
        WebDavClient.put(config, path, "---\ntitle: 下载计划\nsource: $link\n---\n\n远端新内容\n")
        val list = WebDavClient.list(config)
        val remote = list.first { it.path == path }
        val local = listOf(WebDavSync.LocalNote(link, "本地旧内容", remote.modifiedAt - 1000L))
        val plan = WebDavSync.plan(config, local, list)
        println("[e2e] plan=" + plan.summary() + " downloads=" + plan.downloads.size)
        assertEquals("下载一份", 1, plan.downloads.size)
        assertEquals("下载的路径要对得上", path, plan.downloads[0].path)
    }

    /** 远端有、本地没有的：这是另一台设备上写的，得收进来。 */
    @Test
    fun 远端多出来的要收进来() {
        assertTrue(WebDavClient.ensureFolder(config))
        val link = "20250105-060000-远端独有"
        val path = WebDavSync.remotePath(config, link)
        WebDavClient.put(config, path, "---\ntitle: 远端独有\nsource: $link\n---\n\n别的设备写的\n")
        val list = WebDavClient.list(config)
        val local = listOf(WebDavSync.LocalNote("20250103-080000-上传计划", "本地笔记", 4102444800000L))
        val plan = WebDavSync.plan(config, local, list)
        val hit = plan.remoteOnly.any { it.path == path }
        println("[e2e] remoteOnly=" + plan.remoteOnly.size + " 含目标=" + hit)
        assertTrue("远端独有的应当被认出来", hit)
    }
}
