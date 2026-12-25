package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 导出成网页、Word、PDF。
 */
@RunWith(AndroidJUnit4::class)
class ExportFormatsTest {

    /** 一条带时间戳的笔记，和应用里存的样子一样。 */
    private val note = """
        # 扩散模型

        - 老师讲了扩散模型 <span class="ts" data-t0="12000" data-t1="15000">[00:12]</span>
        - 第二条 <span class="ts" data-t0="65000" data-t1="65000">[01:05]</span>
    """.trimIndent()

    @Test
    fun 网页是能直接打开的完整文档() {
        val html = ExportFormats.html("扩散模型课", "https://example.com/watch?v=1", note)
        assertTrue("要有 doctype：" + html, html.startsWith("<!DOCTYPE html>"))
        assertTrue("要声明 utf-8：" + html, html.contains("<meta charset=\"utf-8\">"))
        assertTrue("要有标题：" + html, html.contains("<title>扩散模型课</title>"))
        assertTrue("正文里要有标题：" + html, html.contains("扩散模型"))
        assertTrue("要有来源链接：" + html, html.contains("<a href=\"https://example.com/watch?v=1\">"))
        assertTrue("样式要内联：" + html, html.contains("<style>"))
    }

    @Test
    fun 网页正文里没有时间戳标签() {
        val html = ExportFormats.html("标题", "https://example.com/a", note)
        assertFalse("不能有时间戳标签：" + html, html.contains("<span class=\"ts\""))
        assertFalse("不能有 data-t0：" + html, html.contains("data-t0"))
        assertTrue("正文要留着：" + html, html.contains("老师讲了扩散模型"))
    }

    @Test
    fun 网页末尾有时间点对照表() {
        val html = ExportFormats.html("标题", "https://example.com/a", note)
        assertTrue("要有时间点：" + html, html.contains("时间点"))
        assertTrue("要有表格：" + html, html.contains("<table"))
        assertTrue("要有时刻：" + html, html.contains("00:12"))
        assertTrue("表要放在正文后面：" + html, html.indexOf("时间点") > html.indexOf("老师讲了扩散模型"))
    }

    @Test
    fun Word三块内容都不空() {
        val doc = ExportFormats.docx("扩散模型课", "https://example.com/a", note)
        assertTrue("正文不能空", doc.documentXml.isNotBlank())
        assertTrue("类型表不能空", doc.contentTypes.isNotBlank())
        assertTrue("关系表不能空", doc.rels.isNotBlank())
        assertTrue("正文要从 <w:document 开始：" + doc.documentXml, doc.documentXml.startsWith("<w:document"))
        assertTrue("要有正文块：" + doc.documentXml, doc.documentXml.contains("<w:body>"))
        assertTrue("类型表要对得上：" + doc.contentTypes, doc.contentTypes.contains("/word/document.xml"))
        assertTrue("关系表要对得上：" + doc.rels, doc.rels.contains("styles.xml"))
    }

    @Test
    fun Word里的特殊字符转义了() {
        val doc = ExportFormats.docx("标题", "https://example.com/a", "价格 5 & 6 < 7 > 2 \"很好\"")
        val xml = doc.documentXml
        assertTrue("& 要转义：" + xml, xml.contains("&amp;"))
        assertTrue("< 要转义：" + xml, xml.contains("&lt;"))
        assertTrue("> 要转义：" + xml, xml.contains("&gt;"))
        assertTrue("引号要转义：" + xml, xml.contains("&quot;"))
        assertFalse("不能有裸的 &：" + xml, xml.contains("5 & 6"))
        assertFalse("不能有裸的 <：" + xml, xml.contains("< 7"))
    }

    @Test
    fun Word正文里没有时间戳标签() {
        val doc = ExportFormats.docx("标题", "https://example.com/a", note)
        assertFalse("不能有时间戳标签：" + doc.documentXml, doc.documentXml.contains("<span class=\"ts\""))
        assertFalse("不能有 data-t0：" + doc.documentXml, doc.documentXml.contains("data-t0"))
        assertTrue("笔记要留着：" + doc.documentXml, doc.documentXml.contains("老师讲了扩散模型"))
    }

    @Test
    fun Word里有时间点表() {
        val doc = ExportFormats.docx("标题", "https://example.com/a", note)
        assertTrue("要有时间点：" + doc.documentXml, doc.documentXml.contains("时间点"))
        assertTrue("要有表格：" + doc.documentXml, doc.documentXml.contains("<w:tbl>"))
        assertTrue("要有时刻：" + doc.documentXml, doc.documentXml.contains("00:12"))
    }

    @Test
    fun Word包根有关系表() {
        val rels = ExportFormats.rootRels()
        assertTrue("要指向正文：" + rels, rels.contains("word/document.xml"))
        assertTrue("要用 officeDocument：" + rels, rels.contains("officeDocument"))
    }

    @Test
    fun PDF中文按两宽折行() {
        val lines = ExportFormats.pdfLines("中".repeat(25), 40)
        assertEquals("要折成两行：" + lines, 2, lines.size)
        assertEquals("第一行要满：" + lines, 40, width(lines[0]))
        assertEquals("第二行剩十个字：" + lines, 10, width(lines[1]))
        for (line in lines) {
            assertTrue("每行都不能超宽：" + line, width(line) <= 40)
        }
    }

    @Test
    fun PDF英文按一宽折行() {
        val lines = ExportFormats.pdfLines("a".repeat(50), 40)
        assertEquals("要折成两行：" + lines, 2, lines.size)
        assertEquals("第一行要满：" + lines, 40, width(lines[0]))
        assertEquals("第二行剩十个字：" + lines, 10, width(lines[1]))
    }

    @Test
    fun PDF空行留着() {
        val lines = ExportFormats.pdfLines("第一段\n\n第二段", 40)
        assertEquals("行数要对：" + lines, 3, lines.size)
        assertEquals("第一段", "第一段", lines[0])
        assertEquals("空行要留着：" + lines, "", lines[1])
        assertEquals("第二段", "第二段", lines[2])
    }

    @Test
    fun PDF记号清掉了() {
        val lines = ExportFormats.pdfLines("# 标题\n**重点**\n- 列表项", 40)
        assertEquals("标题：" + lines, "标题", lines[0])
        assertEquals("重点：" + lines, "重点", lines[1])
        assertEquals("列表：" + lines, "列表项", lines[2])
        for (line in lines) {
            assertFalse("不能有井号：" + line, line.contains("#"))
            assertFalse("不能有星号：" + line, line.contains("*"))
            assertFalse("不能有列表记号：" + line, line.startsWith("-"))
        }
    }

    @Test
    fun 文件名里的非法字符换成下划线() {
        val name = ExportFormats.fileNameFor("课/堂:笔记*?<>|\"x\"", "abc123def456", "pdf")
        assertTrue("扩展名要对：" + name, name.endsWith(".pdf"))
        assertTrue("要带记号：" + name, name.contains("-abc123def456"))
        for (c in listOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')) {
            assertFalse("不能有 " + c + "：" + name, name.contains(c))
        }
    }

    @Test
    fun 文件名标题为空用note() {
        val name = ExportFormats.fileNameFor("   ", "0123456789abcdef", "html")
        assertEquals("名字要对：" + name, "note-0123456789ab.html", name)
    }

    @Test
    fun 文件名记号只取十二位() {
        val name = ExportFormats.fileNameFor("课堂笔记", "0123456789abcdef", "docx")
        assertTrue("扩展名要对：" + name, name.endsWith(".docx"))
        assertTrue("标题要留着：" + name, name.startsWith("课堂笔记"))
        assertTrue("记号要十二位：" + name, name.contains("-0123456789ab."))
        assertFalse("不能多取：" + name, name.contains("cdef"))
    }

    /** 一行字有多宽：中文两格，其余一格。 */
    private fun width(text: String): Int {
        var total = 0
        for (c in text) {
            total += if (c.code in 0x2E80..0xA4CF || c.code in 0xFF00..0xFF60) 2 else 1
        }
        return total
    }
}
