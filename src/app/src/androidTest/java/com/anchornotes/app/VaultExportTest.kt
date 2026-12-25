package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 导出到 Obsidian 仓库：路径、front-matter、时间戳链接、双链。
 */
@RunWith(AndroidJUnit4::class)
class VaultExportTest {

    /** 一节课的时间戳正文。 */
    private fun markedBody(): String =
        "第一句话 <span class=\"ts\" data-t0=\"12000\" data-t1=\"35000\">[00:12-00:35]</span>\n" +
            "第二句话"

    /** 一节课的笔记。 */
    private fun note(
        title: String = "深度学习导论 第 1 讲",
        link: String = "https://www.bilibili.com/video/BV1xx",
    ): VaultExport.Note = VaultExport.Note(
        title = title,
        link = link,
        markdown = markedBody(),
        updatedAt = 1_767_225_600_000L,
        durationMs = 3_600_000L,
        tags = listOf("锚点笔记", "课程/深度学习"),
    )

    /** 文件名里的非法字符换成下划线。 */
    @Test
    fun 文件名去掉非法字符() {
        assertEquals("没换", "A_B_C_D", VaultExport.fileName("A/B:C*D"))
        assertEquals("没换", "问_答", VaultExport.fileName("问\"答"))
    }

    /** 名字全是非法字符也给个能用的。 */
    @Test
    fun 名字空了给默认() {
        assertEquals("不对", "未命名", VaultExport.fileName("   "))
        assertEquals("不对", "未命名", VaultExport.fileName("///"))
    }

    /** 太长的名字截一下。 */
    @Test
    fun 太长的名字截断() {
        val out = VaultExport.fileName("课".repeat(200))
        assertTrue("没截断", out.length <= 80)
    }

    /** 目录路径：空的表示直接放仓库根下。 */
    @Test
    fun 目录路径() {
        assertEquals("不对", "", VaultExport.folderPath(""))
        assertEquals("不对", "课程/", VaultExport.folderPath("课程"))
    }

    /** front-matter 里有标题、来源、日期、时长、标签。 */
    @Test
    fun frontmatter齐全() {
        val text = VaultExport.frontMatter(note())
        assertTrue("没标题", text.startsWith("---\n"))
        assertTrue("没标题", text.contains("title: "))
        assertTrue("没来源", text.contains("source: https://www.bilibili.com/video/BV1xx"))
        assertTrue("没日期", text.contains("updated: 20"))
        assertTrue("没时长", text.contains("duration: 3600"))
        assertTrue("没标签", text.contains("tags: ["))
        assertTrue("没封口", text.trimEnd().endsWith("---"))
    }

    /** 没有链接就不写 source，有失真。 */
    @Test
    fun 没链接不写source() {
        val text = VaultExport.frontMatter(note(link = ""))
        assertFalse("写了 source", text.contains("source:"))
    }

    /** 没有标签就不写 tags。 */
    @Test
    fun 没标签不写tags() {
        val n = VaultExport.Note("课", "u", "正文", 0L)
        val text = VaultExport.frontMatter(n)
        assertFalse("写了 tags", text.contains("tags:"))
        assertFalse("写了 duration", text.contains("duration:"))
    }

    /** 值里有冒号就用单引号裹起来，YAML 才散不了架。 */
    @Test
    fun 值里有冒号加引号() {
        val n = VaultExport.Note("第 1 讲: 绪论", "u", "正文", 0L)
        val text = VaultExport.frontMatter(n)
        assertTrue("没加引号", text.contains("title: '第 1 讲: 绪论'"))
    }

    /** 日期是 2026-12-25 这样的写法。 */
    @Test
    fun 日期格式() {
        val out = VaultExport.dateOf(1_767_225_600_000L)
        assertTrue("格式不对：" + out, out.matches(Regex("\\d{4}-\\d{2}-\\d{2}")))
    }

    /** 时间戳变成能点的链接，秒数换算对。 */
    @Test
    fun 时间戳变链接() {
        val out = VaultExport.toLinks(markedBody(), "https://www.bilibili.com/video/BV1xx")
        assertTrue("没变成链接", out.contains("[00:12-00:35](https://www.bilibili.com/video/BV1xx?t=12)"))
        assertFalse("标签还在", out.contains("<span"))
    }

    /** 没有来源链接就原样留着标签。 */
    @Test
    fun 没来源不改格式() {
        val body = markedBody()
        assertEquals("被改了", body, VaultExport.toLinks(body, ""))
    }

    /** 来源里已经有问号就用 & 接参数。 */
    @Test
    fun 来源带问号用连接号() {
        val out = VaultExport.toLinks(markedBody(), "https://x.com/v?p=2")
        assertTrue("参数接错了", out.contains("?p=2&t=12"))
    }

    /** 相关课程写成双链。 */
    @Test
    fun 相关课程写双链() {
        val text = VaultExport.relatedSection(listOf(note("深度学习导论 第 2 讲")))
        assertTrue("没有双链", text.contains("[[深度学习导论 第 2 讲]]"))
        assertTrue("没有来源", text.contains("https://www.bilibili.com/video/BV1xx"))
    }

    /** 没有相关课程就什么也不写。 */
    @Test
    fun 没有相关就不写() {
        assertEquals("不该写", "", VaultExport.relatedSection(emptyList()))
    }

    /** 导出的路径：课程/课程名.md。 */
    @Test
    fun 导出路径() {
        val file = VaultExport.build(note())
        assertEquals("路径不对", "课程/深度学习导论 第 1 讲.md", file.path)
    }

    /** 目录可以换。 */
    @Test
    fun 目录可以换() {
        val file = VaultExport.build(note(), emptyList(), "我的课")
        assertEquals("路径不对", "我的课/深度学习导论 第 1 讲.md", file.path)
    }

    /** 文件内容：front-matter + 正文 + 相关。 */
    @Test
    fun 文件内容齐全() {
        val file = VaultExport.build(note(), listOf(note("深度学习导论 第 2 讲")))
        assertTrue("没 front-matter", file.content.startsWith("---\n"))
        assertTrue("没正文", file.content.contains("第一句话"))
        assertTrue("没链接", file.content.contains("?t=12"))
        assertTrue("没相关", file.content.contains("## 相关"))
    }

    /** 一次导出一批：每节课一个文件。 */
    @Test
    fun 一次导出一批() {
        val files = VaultExport.buildAll(listOf(note("第 1 讲"), note("第 2 讲")))
        assertEquals("文件数不对", 2, files.size)
        assertTrue("路径不对", files[0].path.startsWith("课程/"))
    }

    /** 同一个系列的课算相关。 */
    @Test
    fun 同一个系列算相关() {
        val related = VaultExport.relatedTo(
            note("深度学习导论 第 1 讲"),
            listOf(note("深度学习导论 第 1 讲"), note("深度学习导论 第 2 讲"), note("线性代数")),
        )
        assertTrue("没找到相关的", related.any { it.title.contains("第 2 讲") })
        assertFalse("不该把线性代数算上", related.any { it.title.contains("线性代数") })
    }

    /** 跟自己不算相关。 */
    @Test
    fun 跟自己不算相关() {
        val related = VaultExport.relatedTo(note(), listOf(note()))
        assertTrue("自己跟自己相关了", related.isEmpty())
    }

    /** 相关的条数有上限。 */
    @Test
    fun 相关条数有上限() {
        val others = ArrayList<VaultExport.Note>()
        for (i in 1..8) {
            others.add(note("深度学习导论 第 " + i + " 讲"))
        }
        val related = VaultExport.relatedTo(note("深度学习导论 第 0 讲"), others, 3)
        assertEquals("超了", 3, related.size)
    }

    /** 标题空着也能导。 */
    @Test
    fun 标题空着也能导() {
        val n = VaultExport.Note("", "u", "正文", 0L)
        val file = VaultExport.build(n)
        assertTrue("路径不对", file.path.endsWith("未命名.md"))
    }

    /** zip 里有哪些文件。 */
    private fun zipNames(bytes: ByteArray): List<String> {
        val out = ArrayList<String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                out.add(entry.name)
            }
        }
        return out
    }

    /** zip 里某个文件的内容。 */
    private fun zipText(bytes: ByteArray, name: String): String {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.name == name) return zis.readBytes().toString(Charsets.UTF_8)
            }
        }
        return ""
    }

    /** 正文里引用了哪些图片。 */
    @Test
    fun 找出正文里的图片() {
        val urls = VaultExport.imageUrls("![甲](http://x/img/a.jpg)\n文字\n![乙](http://x/img/b.jpg)")
        assertEquals("数错了", 2, urls.size)
        assertTrue("地址不对", urls.contains("http://x/img/a.jpg"))
    }

    /** 没有图片时是空的。 */
    @Test
    fun 没有图片就是空() {
        assertTrue("不该有", VaultExport.imageUrls("只有文字").isEmpty())
    }

    /** 图片地址换成仓库里的相对路径。 */
    @Test
    fun 图片地址换相对路径() {
        val map = HashMap<String, String>()
        map["http://x/img/a.jpg"] = "media/a.jpg"
        val out = VaultExport.rewriteImages("![图](http://x/img/a.jpg)", map)
        assertEquals("没换", "![图片](media/a.jpg)", out)
    }

    /** 换不了的地址原样留着：图丢了也不能让笔记看着像坏了。 */
    @Test
    fun 换不了的原样留着() {
        val body = "![图](http://x/img/a.jpg)"
        assertEquals("被改了", body, VaultExport.rewriteImages(body, HashMap()))
    }

    /** zip 里有课程文件和说明。 */
    @Test
    fun zip里有课程和说明() {
        val bytes = VaultExport.zip(listOf(note()))
        val names = zipNames(bytes)
        assertTrue("没有课程文件", names.any { it.endsWith(".md") })
        assertTrue("没有说明", names.contains(VaultExport.README_NAME))
    }

    /** 图片跟着进 zip，正文里的地址也跟着换。 */
    @Test
    fun 图片跟着进zip() {
        val n = VaultExport.Note("课", "u", "![图](http://127.0.0.1:8765/img/a.jpg)", 0L)
        val fetcher = VaultExport.ImageFetcher { url ->
            if (url.endsWith("a.jpg")) VaultExport.Image("a.jpg", byteArrayOf(1, 2, 3)) else null
        }
        val bytes = VaultExport.zip(listOf(n), VaultExport.DEFAULT_FOLDER, fetcher)
        assertTrue("图片没进去", zipNames(bytes).contains("media/a.jpg"))
        val content = zipText(bytes, "课程/课.md")
        assertTrue("地址没换", content.contains("![图片](media/a.jpg)"))
    }

    /** 没给取图的办法就不放图，也不报错。 */
    @Test
    fun 没给取图的也不报错() {
        val n = VaultExport.Note("课", "u", "![图](http://x/img/a.jpg)", 0L)
        val names = zipNames(VaultExport.zip(listOf(n)))
        assertFalse("不该有图片", names.any { it.startsWith(VaultExport.MEDIA_DIR + "/") })
    }

    /** 说明里写了怎么用。 */
    @Test
    fun 说明写得清楚() {
        val text = VaultExport.readme()
        assertTrue("没写怎么用", text.contains("Obsidian"))
        assertTrue("没写双链", text.contains("[["))
    }
}
