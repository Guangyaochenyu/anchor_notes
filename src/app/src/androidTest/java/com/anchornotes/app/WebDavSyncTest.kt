package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * WebDAV 同步：地址怎么拼、该传哪些、该拿哪些。
 */
@RunWith(AndroidJUnit4::class)
class WebDavSyncTest {

    /** 一份服务器配置。 */
    private fun config(folder: String = "锚点笔记"): WebDavSync.Config = WebDavSync.Config(
        baseUrl = "https://dav.example.com/dav",
        user = "me",
        password = "secret",
        folder = folder,
    )

    /** 一份本地笔记。 */
    private fun local(link: String = "https://www.bilibili.com/video/BV1xx", at: Long = 1000L): WebDavSync.LocalNote =
        WebDavSync.LocalNote(link, "正文", at)

    /** 远端路径：带文件夹。 */
    @Test
    fun 远端路径带文件夹() {
        val path = WebDavSync.remotePath(config(), "课甲")
        assertTrue("文件夹没了：" + path, path.startsWith("锚点笔记/"))
        assertTrue("没后缀：" + path, path.endsWith(".md"))
    }

    /** 文件夹空了就直接放根下。 */
    @Test
    fun 文件夹空了放根下() {
        val path = WebDavSync.remotePath(config(""), "课甲")
        assertFalse("多出文件夹：" + path, path.contains("/"))
    }

    /** 文件名里的非法字符换成下划线。 */
    @Test
    fun 文件名去非法字符() {
        val name = WebDavSync.fileNameOf("https://x.com/a?b=c")
        assertFalse("还有问号：" + name, name.contains('?'))
        assertFalse("还有冒号：" + name, name.contains(':'))
        assertTrue("没后缀：" + name, name.endsWith(".md"))
    }

    /** 同一个 link 永远得到同一个文件名：文件名一变，两边就对不上。 */
    @Test
    fun 文件名稳定() {
        assertEquals("不一样", WebDavSync.fileNameOf("课甲"), WebDavSync.fileNameOf("课甲"))
    }

    /** 空 link 给个能用的名字。 */
    @Test
    fun 空名字给默认() {
        assertTrue("不对", WebDavSync.fileNameOf("  ").endsWith(".md"))
    }

    /** 太长的名字截一下。 */
    @Test
    fun 太长的名字截断() {
        val name = WebDavSync.fileNameOf("x".repeat(300))
        assertTrue("没截断", name.length <= 124)
    }

    /** 地址拼起来：末尾有没有斜杠都对。 */
    @Test
    fun 地址拼得对() {
        val u = WebDavSync.url(config(), "锚点笔记/课甲.md")
        assertTrue("地址不对：" + u, u.startsWith("https://dav.example.com/dav/"))
        assertTrue("路径丢了：" + u, u.endsWith("锚点笔记/课甲.md"))
    }

    /** 地址空着就拼不出来。 */
    @Test
    fun 地址空着拼不出来() {
        val c = WebDavSync.Config("", "me", "secret", "f")
        assertEquals("不对", "", WebDavSync.url(c, "x.md"))
    }

    /** 配置有问题时给一句人话。 */
    @Test
    fun 配置有问题有提示() {
        assertTrue("没提示", WebDavSync.validate(WebDavSync.Config("", "me", "p", "f")).contains("地址"))
        assertTrue("没提示", WebDavSync.validate(WebDavSync.Config("ftp://x", "me", "p", "f")).contains("http"))
        assertTrue("没提示", WebDavSync.validate(WebDavSync.Config("https://x", " ", "p", "f")).contains("账号"))
        assertEquals("不该报错", "", WebDavSync.validate(config()))
    }

    /** 远端没有的，本地要传上去。 */
    @Test
    fun 远端没有就上传() {
        val plan = WebDavSync.plan(config(), listOf(local()), emptyList())
        assertEquals("该传没传", 1, plan.uploads.size)
        assertEquals("该拿没拿", 1, plan.downloads.size)
    }

    /** 本地比远端新的，要传。 */
    @Test
    fun 本地更新就上传() {
        val note = local(at = 2000L)
        val remote = listOf(WebDavSync.RemoteFile(WebDavSync.remotePath(config(), note.link), 1000L, 10L))
        val plan = WebDavSync.plan(config(), listOf(note), remote)
        assertEquals("该传没传", 1, plan.uploads.size)
        assertEquals("不该拿", 0, plan.downloads.size)
    }

    /** 远端比本地新的，要拿。 */
    @Test
    fun 远端更新就下载() {
        val note = local(at = 1000L)
        val remote = listOf(WebDavSync.RemoteFile(WebDavSync.remotePath(config(), note.link), 5000L, 10L))
        val plan = WebDavSync.plan(config(), listOf(note), remote)
        assertEquals("不该传", 0, plan.uploads.size)
        assertEquals("该拿没拿", 1, plan.downloads.size)
        assertEquals("时间不对", 5000L, plan.downloads[0].modifiedAt)
    }

    /** 一样新就不折腾。 */
    @Test
    fun 一样新就不折腾() {
        val note = local(at = 1000L)
        val remote = listOf(WebDavSync.RemoteFile(WebDavSync.remotePath(config(), note.link), 1000L, 10L))
        val plan = WebDavSync.plan(config(), listOf(note), remote)
        assertEquals("不该传", 0, plan.uploads.size)
        assertEquals("不该拿", 0, plan.downloads.size)
    }

    /** 远端有、本地没有的：收进来。 */
    @Test
    fun 远端多出来的能收() {
        val remote = listOf(WebDavSync.RemoteFile("锚点笔记/别的课.md", 3000L, 20L))
        val plan = WebDavSync.plan(config(), emptyList(), remote)
        assertEquals("没收进来", 1, plan.remoteOnly.size)
        assertTrue("路径不对", plan.remoteOnly[0].path.contains("别的课"))
    }

    /** 从远端正文里认回这节课的 link。 */
    @Test
    fun 认回远端的链接() {
        val body = "---\ntitle: 课甲\nsource: https://www.bilibili.com/video/BV1xx\nupdated: 2026-12-25\n---\n\n正文"
        assertEquals("没认出来", "https://www.bilibili.com/video/BV1xx", WebDavSync.linkOf(body))
    }

    /** 没有 front-matter 就认不出来，也不报错。 */
    @Test
    fun 没有frontmatter认不出() {
        assertEquals("不该认出来", "", WebDavSync.linkOf("就是正文"))
    }

    /** 两边齐了就说齐了。 */
    @Test
    fun 两边齐了() {
        val note = local(at = 1000L)
        val remote = listOf(WebDavSync.RemoteFile(WebDavSync.remotePath(config(), note.link), 1000L, 10L))
        assertEquals("不对", "两边已经齐了", WebDavSync.plan(config(), listOf(note), remote).summary())
    }

    /** 有活要干时说清楚有几份。 */
    @Test
    fun 有活要说清楚() {
        val plan = WebDavSync.plan(config(), listOf(local()), emptyList())
        val text = plan.summary()
        assertTrue("没说上传：" + text, text.contains("上传"))
        assertTrue("没说下载：" + text, text.contains("下载"))
    }

    /** 远端正文里剥掉 front-matter：本地只留正文。 */
    @Test
    fun 剥掉frontmatter() {
        val body = "---\ntitle: 课甲\nsource: https://x\n---\n\n正文在这里"
        assertEquals("没剥干净", "正文在这里", WebDavSync.bodyOf(body))
    }

    /** 没有 front-matter 就原样留着。 */
    @Test
    fun 没frontmatter原样留着() {
        assertEquals("被改了", "正文", WebDavSync.bodyOf("正文"))
    }

    /** 从远端正文里认回课程名。 */
    @Test
    fun 认回课程名() {
        val body = "---\ntitle: 深度学习导论\nsource: https://x\n---\n正文"
        assertEquals("没认出来", "深度学习导论", WebDavSync.titleOf(body))
    }

    /**
     * 服务器地址自己带的那一段路径。
     *
     * 服务器回的地址是完整的一段，像 /dav/锚点笔记/课甲.md，
     * 前面那截 /dav/ 得去掉，本地记的才是相对路径。
     */
    @Test
    fun 服务器那段路径认得出来() {
        assertEquals("不对", "dav/", WebDavSync.basePathOf("https://dav.example.com/dav/"))
        assertEquals("不对", "dav/", WebDavSync.basePathOf("https://dav.example.com/dav"))
        assertEquals("不对", "dav/子目录/", WebDavSync.basePathOf("https://dav.example.com/dav/子目录"))
        assertEquals("不对", "", WebDavSync.basePathOf("https://dav.example.com"))
        assertEquals("不对", "", WebDavSync.basePathOf("https://dav.example.com/"))
        assertEquals("不对", "", WebDavSync.basePathOf(""))
    }

    /** 服务器回的是完整地址，要变成本地用的相对路径。 */
    @Test
    fun 完整地址变相对路径() {
        val base = "https://dav.example.com/dav/"
        assertEquals(
            "不对",
            "锚点笔记/课甲.md",
            WebDavSync.relativeToBase(base, "/dav/锚点笔记/课甲.md")
        )
        assertEquals(
            "不对",
            "锚点笔记/课甲.md",
            WebDavSync.relativeToBase(base, "dav/锚点笔记/课甲.md")
        )
    }

    /** 服务器回的就是相对地址时，别乱切。 */
    @Test
    fun 相对地址原样留着() {
        val base = "https://dav.example.com/dav/"
        assertEquals(
            "被切了",
            "锚点笔记/课甲.md",
            WebDavSync.relativeToBase(base, "/锚点笔记/课甲.md")
        )
    }

    /** 剥完之后正好跟本地算出来的远端路径一样。 */
    @Test
    fun 剥完跟本地路径对得上() {
        val cfg = config()
        val base = "https://dav.example.com/dav/"
        val mine = WebDavSync.remotePath(cfg, "课甲")
        val theirs = WebDavSync.relativeToBase(base, "/dav/" + mine)
        assertEquals("对不上", mine, theirs)
    }
}
