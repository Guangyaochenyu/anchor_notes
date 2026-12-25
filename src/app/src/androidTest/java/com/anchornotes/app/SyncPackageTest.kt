package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 同步包：打包、拆包、两边合并。
 *
 * 注意断言的写法：JUnit4 的 assertEquals 把提示语放在第一个参数，
 * assertTrue / assertFalse / assertNull / assertNotNull 也是把提示语放第一个参数。
 */
@RunWith(AndroidJUnit4::class)
class SyncPackageTest {

    /** 造一条笔记。 */
    private fun entry(
        link: String,
        title: String = link,
        markdown: String = "# " + link,
        updatedAt: Long = 0L,
    ) = SyncPackage.Entry(link, title, markdown, updatedAt)

    /** 把一条笔记摊成几个能比的字，好一眼看出哪儿不一样。 */
    private fun shape(one: SyncPackage.Entry): List<String> =
        listOf(one.link, one.title, one.markdown, one.updatedAt.toString())

    /** 打包再拆回来，内容一点不差。 */
    @Test
    fun 打包再拆回来内容一样() {
        val list = listOf(
            entry("b-course", "第二节", "## 第二节\n- 内容 B", 200L),
            entry("a-course", "第一节", "## 第一节\n- 内容 A", 100L),
        )
        val text = SyncPackage.pack(list, 1700000000000L)
        val pkg = SyncPackage.unpack(text)
        assertNotNull("自己打出来的包应该拆得回来", pkg)
        val p = pkg!!
        assertEquals("版本号要一样", 1, p.version)
        assertEquals("打包时间要一样", 1700000000000L, p.exportedAt)
        assertEquals("条数要一样", 2, p.entries.size)
        assertEquals("第一条要原样", shape(list[0]), shape(p.entries[0]))
        assertEquals("第二条要原样", shape(list[1]), shape(p.entries[1]))
    }

    /** 顶层三个字段都在。 */
    @Test
    fun 顶层字段齐全() {
        val text = SyncPackage.pack(listOf(entry("x", updatedAt = 5L)), 42L)
        assertTrue("要有 version 字段", text.contains("\"version\": 1"))
        assertTrue("要有 exportedAt 字段", text.contains("\"exportedAt\": 42"))
        assertTrue("要有 entries 字段", text.contains("\"entries\": ["))
    }

    /** 顶层字段顺序写死，方便两份包拿文本对着比。 */
    @Test
    fun 顶层字段顺序固定() {
        val text = SyncPackage.pack(listOf(entry("x")), 1L)
        val iVersion = text.indexOf("\"version\"")
        val iExported = text.indexOf("\"exportedAt\"")
        val iEntries = text.indexOf("\"entries\"")
        assertTrue("version 要在最前", iVersion >= 0 && iVersion < iExported)
        assertTrue("exportedAt 在 version 之后", iExported < iEntries)
    }

    /** 每条笔记的字段顺序也写死。 */
    @Test
    fun 每条字段顺序固定() {
        val text = SyncPackage.pack(listOf(entry("x", "标题", "正文", 7L)), 42L)
        val iLink = text.indexOf("\"link\"")
        val iTitle = text.indexOf("\"title\"")
        val iMarkdown = text.indexOf("\"markdown\"")
        val iAt = text.indexOf("\"updatedAt\"")
        assertTrue("link 要在最前", iLink >= 0 && iLink < iTitle)
        assertTrue("title 在 link 之后", iTitle < iMarkdown)
        assertTrue("markdown 在 title 之后", iMarkdown < iAt)
    }

    /** 文本坏了就是坏包，拆不出来的东西不能往课库里塞。 */
    @Test
    fun 坏json返回空() {
        assertNull("空文本不是包", SyncPackage.unpack(""))
        assertNull("乱码不是包", SyncPackage.unpack("这不是 json"))
        assertNull("括号没配对不是包", SyncPackage.unpack("{\"version\":1,\"exportedAt\":1,\"entries\":["))
        assertNull("多了逗号不是包", SyncPackage.unpack("{\"version\":1,}"))
        assertNull("缺右括号不是包", SyncPackage.unpack("{\"version\":1,\"exportedAt\":1"))
        assertNull("包后面还有东西不是包", SyncPackage.unpack("{\"version\":1,\"exportedAt\":1,\"entries\":[]} 后半截"))
    }

    /** 不是对象的文本也不是包。 */
    @Test
    fun 不是对象的包不认() {
        assertNull("数组不是包", SyncPackage.unpack("[]"))
        assertNull("字符串不是包", SyncPackage.unpack("\"hello\""))
        assertNull("数字不是包", SyncPackage.unpack("42"))
        assertNull("null 不是包", SyncPackage.unpack("null"))
    }

    /** 版本不对就返回 null：更新的版本将来再说，别瞎猜。 */
    @Test
    fun 版本不对返回空() {
        assertNull("版本小了不认", SyncPackage.unpack("{\"version\":0,\"exportedAt\":1,\"entries\":[]}"))
        assertNull("版本大了不认", SyncPackage.unpack("{\"version\":2,\"exportedAt\":1,\"entries\":[]}"))
        assertNull("版本是字符串不认", SyncPackage.unpack("{\"version\":\"1\",\"exportedAt\":1,\"entries\":[]}"))
        assertNull("没有版本不认", SyncPackage.unpack("{\"exportedAt\":1,\"entries\":[]}"))
        assertNull("版本是小数不认", SyncPackage.unpack("{\"version\":1.5,\"exportedAt\":1,\"entries\":[]}"))
    }

    /** 缺 updatedAt 当 0：早先的包可能没这个字段。 */
    @Test
    fun 缺updatedAt当零() {
        val pkg = SyncPackage.unpack(
            "{\"version\":1,\"exportedAt\":9,\"entries\":[{\"link\":\"a\",\"title\":\"t\",\"markdown\":\"m\"}]}",
        )
        assertNotNull("缺 updatedAt 也要拆得开", pkg)
        val p = pkg!!
        assertEquals("缺 updatedAt 当 0", 0L, p.entries[0].updatedAt)
        assertEquals("其它字段照常读", "a", p.entries[0].link)
        assertEquals("其它字段照常读", "t", p.entries[0].title)
        assertEquals("其它字段照常读", "m", p.entries[0].markdown)
    }

    /** 缺 title、markdown 当空串；exportedAt 缺了当 0。 */
    @Test
    fun 缺字段能容忍() {
        val pkg = SyncPackage.unpack(
            "{\"version\":1,\"entries\":[{\"link\":\"a\"},{\"link\":\"b\",\"title\":\"B\"}]}",
        )
        assertNotNull("缺字段也要拆得开", pkg)
        val p = pkg!!
        assertEquals("缺 title 当空串", "", p.entries[0].title)
        assertEquals("缺 markdown 当空串", "", p.entries[0].markdown)
        assertEquals("有 title 就用 title", "B", p.entries[1].title)
        assertEquals("exportedAt 缺了当 0", 0L, p.exportedAt)
    }

    /** entries 字段整个没有：当空包，不当坏包。 */
    @Test
    fun 缺entries当空包() {
        val pkg = SyncPackage.unpack("{\"version\":1,\"exportedAt\":3}")
        assertNotNull("缺 entries 也算一个包", pkg)
        val p = pkg!!
        assertTrue("里面没有笔记", p.entries.isEmpty())
        assertEquals("打包时间照常读", 3L, p.exportedAt)
    }

    /** 空课库也是合法的包。 */
    @Test
    fun 空课库也是包() {
        val pkg = SyncPackage.unpack("{\"version\":1,\"exportedAt\":5,\"entries\":[]}")
        assertNotNull("空数组是合法的包", pkg)
        assertTrue("里面没有笔记", pkg!!.entries.isEmpty())
        val text = SyncPackage.pack(emptyList(), 5L)
        val again = SyncPackage.unpack(text)
        assertNotNull("空包也拆得开", again)
        assertTrue("空包里没有笔记", again!!.entries.isEmpty())
    }

    /** 没见过的字段直接忽略，不能因此把包判成坏的。 */
    @Test
    fun 多余字段忽略() {
        val pkg = SyncPackage.unpack(
            "{\"version\":1,\"exportedAt\":5,\"extra\":{\"a\":1}," +
                "\"entries\":[{\"link\":\"a\",\"title\":\"t\",\"markdown\":\"m\",\"updatedAt\":3,\"unknown\":[1,2]}]}",
        )
        assertNotNull("多余字段不影响拆包", pkg)
        val p = pkg!!
        assertEquals("该读的字段照常读", "a", p.entries[0].link)
        assertEquals("该读的字段照常读", 3L, p.entries[0].updatedAt)
    }

    /** 同一个 link 有两份，听最后修改时间大的那份。 */
    @Test
    fun 合并听新的那份() {
        val local = listOf(entry("a", "本地", "本地正文", 100L))
        val remote = listOf(entry("a", "远端", "远端正文", 200L))
        val merged = SyncPackage.merge(local, remote)
        assertEquals("合完还是一条", 1, merged.size)
        assertEquals("远端更新就该听远端的", "远端", merged[0].title)
        assertEquals("远端更新就该听远端的", 200L, merged[0].updatedAt)
    }

    /** 本地没有的，对面有就补进来。 */
    @Test
    fun 合并补进本地没有的() {
        val local = listOf(entry("a", "本地", "本地正文", 100L))
        val remote = listOf(entry("b", "远端", "远端正文", 200L))
        val merged = SyncPackage.merge(local, remote)
        assertEquals("两条都在", 2, merged.size)
        assertEquals("本地的还在", "a", merged[0].link)
        assertEquals("远端的补进来了", "b", merged[1].link)
    }

    /** 合并结果按 link 排好，每次合并结果都一样。 */
    @Test
    fun 合并结果按link排序() {
        val local = listOf(entry("c"), entry("a"), entry("b"))
        val merged = SyncPackage.merge(local, emptyList<SyncPackage.Entry>())
        assertEquals("按 link 排好", listOf("a", "b", "c"), merged.map { it.link })
    }

    /** 两边混起来的也要排好。 */
    @Test
    fun 合并结果把两边混起来排() {
        val local = listOf(entry("m", updatedAt = 10L), entry("z", updatedAt = 10L))
        val remote = listOf(entry("a", updatedAt = 10L), entry("m", updatedAt = 20L))
        val merged = SyncPackage.merge(local, remote)
        assertEquals("按 link 排好", listOf("a", "m", "z"), merged.map { it.link })
        assertEquals("同一个 link 只留一条", 20L, merged[1].updatedAt)
    }

    /** 时间一样大听本地的：刚改的东西不该被同刻的远端盖掉。 */
    @Test
    fun 时间一样听本地的() {
        val local = listOf(entry("a", "本地", "本地正文", 100L))
        val remote = listOf(entry("a", "远端", "远端正文", 100L))
        val merged = SyncPackage.merge(local, remote)
        assertEquals("一样大听本地的", "本地", merged[0].title)
    }

    /** 合并是幂等的：合并两遍跟合并一遍一样，两台手机不会来回震荡。 */
    @Test
    fun 合并两遍结果一样() {
        val local = listOf(entry("a", "本地", "x", 100L), entry("b", "b", "y", 50L))
        val remote = listOf(entry("a", "远端", "z", 200L), entry("c", "c", "w", 10L))
        val once = SyncPackage.merge(local, remote)
        val twice = SyncPackage.merge(once, remote)
        assertEquals("合并要幂等", once.map { shape(it) }, twice.map { shape(it) })
    }

    /** 本地有、对方没有的：要往上传。 */
    @Test
    fun 只有本地有的要上传() {
        val local = listOf(entry("a", updatedAt = 100L))
        val up = SyncPackage.toUpload(local, emptyList<SyncPackage.Entry>())
        assertEquals("本地独有的要传上去", 1, up.size)
        assertEquals("本地独有的要传上去", "a", up[0].link)
    }

    /** 本地比对方新的：也要往上传，上传的是本地那份。 */
    @Test
    fun 本地更新的要上传() {
        val local = listOf(entry("a", "本地", "x", 200L))
        val remote = listOf(entry("a", "远端", "y", 100L))
        val up = SyncPackage.toUpload(local, remote)
        assertEquals("本地更新就该上传", 1, up.size)
        assertEquals("上传的是本地那份", "本地", up[0].title)
    }

    /** 对方有、本地没有的：要拿回来。 */
    @Test
    fun 只有对方有的要下载() {
        val remote = listOf(entry("b", updatedAt = 100L))
        val down = SyncPackage.toDownload(emptyList<SyncPackage.Entry>(), remote)
        assertEquals("对方独有的要拿回来", 1, down.size)
        assertEquals("对方独有的要拿回来", "b", down[0].link)
    }

    /** 对方比本地新的：要拿回来，拿的是对方那份。 */
    @Test
    fun 对方更新的要下载() {
        val local = listOf(entry("a", "本地", "x", 100L))
        val remote = listOf(entry("a", "远端", "y", 200L))
        val down = SyncPackage.toDownload(local, remote)
        assertEquals("对方更新就该拿回来", 1, down.size)
        assertEquals("拿的是对方那份", "远端", down[0].title)
    }

    /** 一模一样的两边都不出现，不来回折腾。 */
    @Test
    fun 一模一样的两边都不用传() {
        val local = listOf(entry("a", "标题", "正文", 100L))
        val remote = listOf(entry("a", "标题", "正文", 100L))
        assertTrue("一样的不用上传", SyncPackage.toUpload(local, remote).isEmpty())
        assertTrue("一样的不用下载", SyncPackage.toDownload(local, remote).isEmpty())
    }

    /** 上传和下载的清单也都按 link 排好。 */
    @Test
    fun 上传下载的清单也排序() {
        val local = listOf(entry("c", updatedAt = 10L), entry("a", updatedAt = 10L))
        val remote = listOf(entry("b", updatedAt = 10L))
        assertEquals("上传清单按 link 排", listOf("a", "c"), SyncPackage.toUpload(local, remote).map { it.link })
        assertEquals("下载清单按 link 排", listOf("b"), SyncPackage.toDownload(local, remote).map { it.link })
    }

    /** link 一样就是同一条，不管标题正文差多少。 */
    @Test
    fun 同一个link就是同一条() {
        assertTrue(
            "link 一样就是同一条",
            SyncPackage.isSame(entry("a"), entry("a", "别的标题", "别的正文", 999L)),
        )
        assertFalse("link 不一样就不是同一条", SyncPackage.isSame(entry("a"), entry("b")))
    }

    /** 引号、换行、反斜杠这些要能原样还原。 */
    @Test
    fun 引号换行反斜杠都能还原() {
        val md = "# 标题\n- 有 \"引号\"\n- 有 \\ 反斜杠\n- 中文也要在"
        val list = listOf(entry("a", "标题 \"带引号\"", md, 1L))
        val pkg = SyncPackage.unpack(SyncPackage.pack(list, 2L))
        assertNotNull("带转义的包拆得开", pkg)
        val p = pkg!!
        assertEquals("markdown 要原样还原", md, p.entries[0].markdown)
        assertEquals("title 要原样还原", "标题 \"带引号\"", p.entries[0].title)
    }

    /** 别的工具写的 unicode 转义也得认。 */
    @Test
    fun unicode转义能还原() {
        val text =
            "{\"version\":1,\"exportedAt\":1,\"entries\":[" +
                "{\"link\":\"a\",\"title\":\"\\u4e2d\\u6587\",\"markdown\":\"m\",\"updatedAt\":1}]}"
        val pkg = SyncPackage.unpack(text)
        assertNotNull("带 unicode 转义的包拆得开", pkg)
        assertEquals("中文要还原出来", "中文", pkg!!.entries[0].title)
    }

    /** 笔记里的时间戳标签原样保留。 */
    @Test
    fun 时间戳标签原样保留() {
        val md = "- 甲 <span class=\"ts\" data-t0=\"1000\" data-t1=\"2000\">[00:16]</span>"
        val list = listOf(entry("a", "标题", md, 1L))
        val pkg = SyncPackage.unpack(SyncPackage.pack(list, 2L))
        assertNotNull("拆得开", pkg)
        assertEquals("标签要原样还原", md, pkg!!.entries[0].markdown)
    }

    /** 没有 link 的条目认不出是谁，进不来。 */
    @Test
    fun 没有link的条目丢掉() {
        val pkg = SyncPackage.unpack(
            "{\"version\":1,\"exportedAt\":1,\"entries\":[{\"title\":\"没有键\"},{\"link\":\"a\",\"title\":\"T\"}]}",
        )
        assertNotNull("拆得开", pkg)
        assertEquals("没有 link 的进不来", 1, pkg!!.entries.size)
        assertEquals("有 link 的还在", "a", pkg.entries[0].link)
    }

    /** 坏条目跳过，好的留下，整包不算坏。 */
    @Test
    fun 坏条目跳过() {
        val pkg = SyncPackage.unpack(
            "{\"version\":1,\"exportedAt\":1,\"entries\":[\"不是对象\"," +
                "{\"link\":\"a\",\"title\":\"T\",\"markdown\":\"m\",\"updatedAt\":2}]}",
        )
        assertNotNull("拆得开", pkg)
        assertEquals("坏条目跳过，好的留下", 1, pkg!!.entries.size)
        assertEquals("好的那条还在", "a", pkg.entries[0].link)
    }

    /** 两边都空就没什么可干。 */
    @Test
    fun 两边都空就没什么可干() {
        assertTrue("两个都空合起来还是空", SyncPackage.merge(emptyList(), emptyList()).isEmpty())
        assertTrue("没有要上传的", SyncPackage.toUpload(emptyList(), emptyList()).isEmpty())
        assertTrue("没有要下载的", SyncPackage.toDownload(emptyList(), emptyList()).isEmpty())
    }
}
