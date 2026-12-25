package com.anchornotes.app

import java.util.Locale

/**
 * 导出成别的样子：网页、Word、PDF。
 *
 * 现在只出 Markdown，拿到手全是井号和星号，收件人看着头疼。
 * 这里把同一份笔记再排一遍，给出能直接看的排版。
 *
 * 这个文件只做纯逻辑：不 import 任何 android 类，
 * 排版全在这里算好，写文件、画 PDF 留给上一层去做。
 */
object ExportFormats {

    /**
     * Word 包里的几块内容。
     *
     * 一个 .docx 就是个 zip：把这些部件放进去就是一份 Word。
     * 包根的 _rels/.rels 也要有，缺了 Word 会说文件坏了，那一份单独给。
     */
    class Docx(
        /** word/document.xml：正文。 */
        val documentXml: String,
        /** [Content_Types].xml：包里有哪些文件。 */
        val contentTypes: String,
        /** word/_rels/document.xml.rels：正文部件的关系。 */
        val rels: String,
    )

    /**
     * 一份能直接双击打开的网页。
     *
     * 正文用 HtmlRender 转，时间戳标签先洗掉：
     * 那是应用内部的东西，给别人看会显示成一串代码。
     */
    fun html(title: String, source: String, markdown: String): String {
        val head = title.ifBlank { "笔记" }
        val body = HtmlRender.html(NoteReplays.plain(markdown))
        val points = NoteReplays.timeline(markdown)
        val out = StringBuilder()
        out.append("<!DOCTYPE html>\n")
        out.append("<html lang=\"zh-CN\">\n")
        out.append("<head>\n")
        out.append("<meta charset=\"utf-8\">\n")
        out.append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">\n")
        out.append("<title>").append(escHtml(head)).append("</title>\n")
        out.append("<style>\n").append(CSS).append("</style>\n")
        out.append("</head>\n")
        out.append("<body>\n")
        out.append("<main class=\"doc\">\n")
        out.append("<h1 class=\"ttl\">").append(escHtml(head)).append("</h1>\n")
        if (source.isNotBlank()) {
            out.append("<p class=\"src\">来源：<a href=\"").append(escHtml(source))
                .append("\">").append(escHtml(source)).append("</a></p>\n")
        }
        out.append("<div class=\"body\">\n").append(body).append("\n</div>\n")
        if (points.isNotEmpty()) {
            out.append("<h2 class=\"tl-h\">时间点</h2>\n")
            out.append("<table class=\"tl\">\n")
            out.append("<thead><tr><th class=\"c\">时刻</th><th>笔记</th></tr></thead>\n")
            out.append("<tbody>\n")
            for (point in points) {
                out.append("<tr><td class=\"c\">").append(clock(point.startMs))
                    .append("</td><td>").append(escHtml(point.text)).append("</td></tr>\n")
            }
            out.append("</tbody>\n")
            out.append("</table>\n")
        }
        out.append("</main>\n")
        out.append("</body>\n")
        out.append("</html>\n")
        return out.toString()
    }

    /**
     * 一份能打开的 Word（OOXML）。
     *
     * 正文第一眼就是 <w:document>：XML 声明可以省，默认就是 UTF-8。
     */
    fun docx(title: String, source: String, markdown: String): Docx {
        val head = title.ifBlank { "笔记" }
        val body = NoteReplays.plain(markdown)
        val points = NoteReplays.timeline(markdown)
        val out = StringBuilder()
        out.append("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">\n")
        out.append("<w:body>\n")
        out.append(paragraph(head, "Title"))
        if (source.isNotBlank()) out.append(paragraph("来源：" + source, null))
        for (line in body.lines()) {
            val p = markdownParagraph(line)
            if (p.isNotEmpty()) out.append(p)
        }
        if (points.isNotEmpty()) {
            out.append(paragraph("时间点", "Heading2"))
            out.append(timeTable(points))
            // 表后面必须再跟一段，否则 Word 认为文档没写完
            out.append("<w:p/>\n")
        }
        out.append("<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>")
        out.append("<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\"/>")
        out.append("</w:sectPr>\n")
        out.append("</w:body>\n")
        out.append("</w:document>\n")
        return Docx(out.toString(), contentTypes(), rels())
    }

    /**
     * 给 PDF 用的分行。
     *
     * 中文一个算两格，英文数字一个算一格，超出宽度就折行；
     * 空行原样留着，段落之间的空隙在 PDF 里也要有。
     */
    fun pdfLines(markdown: String, width: Int = 40): List<String> {
        val limit = width.coerceAtLeast(1)
        val out = ArrayList<String>()
        for (raw in NoteReplays.plain(markdown).lines()) {
            val text = stripMarks(raw)
            if (text.isBlank()) {
                out.add("")
                continue
            }
            out.addAll(wrap(text, limit))
        }
        return out
    }

    /**
     * 导出文件的名字。
     *
     * 名字里带上视频的记号：好几节课都叫「课堂笔记」，会互相覆盖。
     */
    fun fileNameFor(title: String, key: String, ext: String): String {
        val base = safeFileName(title)
        val mark = sanitize(key.take(12))
        val suffix = if (mark.isBlank()) "" else "-" + mark
        val tail = ext.trim().trimStart('.').trim()
        return if (tail.isEmpty()) base + suffix else base + suffix + "." + tail
    }

    /** 文件名里不能有的字符换成下划线；空名字换成 note。 */
    fun safeFileName(name: String): String {
        val cleaned = sanitize(name)
        return if (cleaned.isBlank()) "note" else cleaned.take(60)
    }

    /** [Content_Types].xml：包里有哪些文件。 */
    fun contentTypes(): String {
        val out = StringBuilder()
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        out.append("<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">")
        out.append("<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>")
        out.append("<Default Extension=\"xml\" ContentType=\"application/xml\"/>")
        out.append("<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>")
        out.append("<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>")
        out.append("</Types>\n")
        return out.toString()
    }

    /** word/_rels/document.xml.rels：正文部件的关系。 */
    fun rels(): String {
        val out = StringBuilder()
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        out.append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
        out.append("<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>")
        out.append("</Relationships>\n")
        return out.toString()
    }

    /**
     * _rels/.rels：包根的关系。
     *
     * 少了这一份，Word 打开 .docx 会说文件坏了：
     * 它靠这里才知道正本是哪个。
     */
    fun rootRels(): String {
        val out = StringBuilder()
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        out.append("<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">")
        out.append("<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>")
        out.append("</Relationships>\n")
        return out.toString()
    }

    /** word/styles.xml：标题的字号。少了它标题就和平常的字一样大。 */
    fun stylesXml(): String {
        val out = StringBuilder()
        out.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n")
        out.append("<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">")
        out.append("<w:docDefaults><w:rPrDefault><w:rPr>")
        out.append("<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\" w:eastAsia=\"SimSun\"/>")
        out.append("<w:sz w:val=\"22\"/></w:rPr></w:rPrDefault>")
        out.append("<w:pPrDefault><w:pPr><w:spacing w:after=\"120\" w:line=\"300\" w:lineRule=\"auto\"/></w:pPr></w:pPrDefault>")
        out.append("</w:docDefaults>")
        out.append("<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\"><w:name w:val=\"Normal\"/></w:style>")
        out.append("<w:style w:type=\"paragraph\" w:styleId=\"Title\"><w:name w:val=\"Title\"/><w:basedOn w:val=\"Normal\"/>")
        out.append("<w:pPr><w:spacing w:after=\"240\"/></w:pPr><w:rPr><w:b/><w:sz w:val=\"40\"/></w:rPr></w:style>")
        out.append("<w:style w:type=\"paragraph\" w:styleId=\"Heading1\"><w:name w:val=\"heading 1\"/><w:basedOn w:val=\"Normal\"/>")
        out.append("<w:pPr><w:outlineLvl w:val=\"0\"/><w:spacing w:before=\"240\" w:after=\"120\"/></w:pPr>")
        out.append("<w:rPr><w:b/><w:sz w:val=\"32\"/></w:rPr></w:style>")
        out.append("<w:style w:type=\"paragraph\" w:styleId=\"Heading2\"><w:name w:val=\"heading 2\"/><w:basedOn w:val=\"Normal\"/>")
        out.append("<w:pPr><w:outlineLvl w:val=\"1\"/><w:spacing w:before=\"200\" w:after=\"100\"/></w:pPr>")
        out.append("<w:rPr><w:b/><w:sz w:val=\"28\"/></w:rPr></w:style>")
        out.append("<w:style w:type=\"paragraph\" w:styleId=\"Heading3\"><w:name w:val=\"heading 3\"/><w:basedOn w:val=\"Normal\"/>")
        out.append("<w:pPr><w:outlineLvl w:val=\"2\"/><w:spacing w:before=\"160\" w:after=\"80\"/></w:pPr>")
        out.append("<w:rPr><w:b/><w:sz w:val=\"24\"/></w:rPr></w:style>")
        out.append("</w:styles>\n")
        return out.toString()
    }

    /** 一行 Markdown 变成一段 Word。 */
    private fun markdownParagraph(line: String): String {
        val text = line.trim()
        if (text.isEmpty()) return ""
        // 分隔线：画一条细底线
        if (text == "---" || text == "***" || text == "___") {
            return "<w:p><w:pPr><w:pBdr><w:bottom w:val=\"single\" w:sz=\"6\" w:space=\"1\" w:color=\"d0d3d6\"/>" +
                "</w:pBdr></w:pPr></w:p>\n"
        }
        val heading = HEADING.find(text)
        if (heading != null) {
            val level = heading.groupValues[1].length.coerceAtMost(3)
            return paragraph(heading.groupValues[2].trim(), "Heading" + level)
        }
        // 列表：没有编号表，一个圆点打头，缩进对齐
        val bullet = BULLET.find(text)
        if (bullet != null) {
            return "<w:p><w:pPr><w:ind w:left=\"420\"/></w:pPr>" +
                runs("• " + bullet.groupValues[1].trim()) + "</w:p>\n"
        }
        // 引用：缩进 + 斜体 + 灰字
        val quote = QUOTE.find(text)
        if (quote != null) {
            return "<w:p><w:pPr><w:ind w:left=\"420\"/></w:pPr>" +
                "<w:r><w:rPr><w:i/><w:color w:val=\"5b6470\"/></w:rPr>" +
                "<w:t xml:space=\"preserve\">" + escXml(quote.groupValues[1].trim()) +
                "</w:t></w:r></w:p>\n"
        }
        return paragraph(text, null)
    }

    /** 一段 Word 文字。 */
    private fun paragraph(text: String, style: String?): String {
        val props = if (style.isNullOrEmpty()) {
            ""
        } else {
            "<w:pPr><w:pStyle w:val=\"" + style + "\"/></w:pPr>"
        }
        return "<w:p>" + props + runs(text) + "</w:p>\n"
    }

    /** 一段文字拆成几个 Word 片段：**加粗** 和 `代码` 分出来。 */
    private fun runs(text: String): String {
        val out = StringBuilder()
        var index = 0
        while (index < text.length) {
            val bold = text.indexOf("**", index)
            val code = text.indexOf("`", index)
            val next = when {
                bold < 0 && code < 0 -> -1
                bold < 0 -> code
                code < 0 -> bold
                else -> minOf(bold, code)
            }
            if (next < 0) {
                out.append(run(text.substring(index)))
                break
            }
            if (next > index) out.append(run(text.substring(index, next)))
            if (text.startsWith("**", next)) {
                val end = text.indexOf("**", next + 2)
                if (end < 0) {
                    out.append(run(text.substring(next)))
                    break
                }
                out.append("<w:r><w:rPr><w:b/></w:rPr><w:t xml:space=\"preserve\">")
                    .append(escXml(text.substring(next + 2, end)))
                    .append("</w:t></w:r>")
                index = end + 2
            } else {
                val end = text.indexOf("`", next + 1)
                if (end < 0) {
                    out.append(run(text.substring(next)))
                    break
                }
                out.append("<w:r><w:rPr><w:rFonts w:ascii=\"Consolas\" w:hAnsi=\"Consolas\"/></w:rPr>")
                    .append("<w:t xml:space=\"preserve\">")
                    .append(escXml(text.substring(next + 1, end)))
                    .append("</w:t></w:r>")
                index = end + 1
            }
        }
        return out.toString()
    }

    /** 一段普通文字。 */
    private fun run(text: String): String =
        "<w:r><w:t xml:space=\"preserve\">" + escXml(text) + "</w:t></w:r>"

    /** 时间点对照表。 */
    private fun timeTable(points: List<NoteReplays.Point>): String {
        val out = StringBuilder()
        out.append("<w:tbl>\n<w:tblPr><w:tblW w:w=\"5000\" w:type=\"pct\"/><w:tblBorders>")
        for (edge in arrayOf("top", "left", "bottom", "right", "insideH", "insideV")) {
            out.append("<w:").append(edge)
                .append(" w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"d0d3d6\"/>")
        }
        out.append("</w:tblBorders></w:tblPr>\n")
        // 列宽也写一份，Word 才知道表格怎么分列
        out.append("<w:tblGrid><w:gridCol w:w=\"1200\"/><w:gridCol w:w=\"3800\"/></w:tblGrid>\n")
        out.append("<w:tr>").append(cell("时刻", true)).append(cell("笔记", false)).append("</w:tr>\n")
        for (point in points) {
            out.append("<w:tr>").append(cell(clock(point.startMs), true))
                .append(cell(point.text, false)).append("</w:tr>\n")
        }
        out.append("</w:tbl>\n")
        return out.toString()
    }

    /** 表格里的一格。 */
    private fun cell(text: String, narrow: Boolean): String {
        val width = if (narrow) "<w:tcPr><w:tcW w:w=\"1200\" w:type=\"dxa\"/></w:tcPr>" else ""
        return "<w:tc>" + width + paragraph(text, null) + "</w:tc>"
    }

    /** 把 Markdown 记号去掉，只留话本身。 */
    private fun stripMarks(line: String): String {
        var text = line.trim()
        text = HEADING.replace(text) { it.groupValues[2] }
        text = QUOTE.replace(text) { it.groupValues[1] }
        text = BULLET.replace(text) { it.groupValues[1] }
        text = text.replace("**", "")
        return text.trim()
    }

    /** 按宽度折行。 */
    private fun wrap(text: String, limit: Int): List<String> {
        val out = ArrayList<String>()
        val line = StringBuilder()
        var used = 0
        for (unit in units(text)) {
            val width = displayWidth(unit)
            if (used + width > limit && line.isNotEmpty()) {
                out.add(line.toString().trimEnd())
                line.setLength(0)
                used = 0
            }
            if (width > limit) {
                // 一个单元自己就超宽（很长的英文词）：按字符硬断
                for (c in unit) {
                    val cw = charWidth(c)
                    if (used + cw > limit && line.isNotEmpty()) {
                        out.add(line.toString().trimEnd())
                        line.setLength(0)
                        used = 0
                    }
                    line.append(c)
                    used += cw
                }
                continue
            }
            // 行首的空格不要，折行后顶格更整齐
            if (unit == " " && line.isEmpty()) continue
            line.append(unit)
            used += width
        }
        if (line.isNotEmpty()) out.add(line.toString().trimEnd())
        return out
    }

    /** 把一行拆成排版单元：中文一个字一个，英文一个词一个，空格单独一个。 */
    private fun units(text: String): List<String> {
        val out = ArrayList<String>()
        val word = StringBuilder()
        for (c in text) {
            when {
                c == ' ' || c == '\t' -> {
                    if (word.isNotEmpty()) {
                        out.add(word.toString())
                        word.setLength(0)
                    }
                    out.add(" ")
                }
                charWidth(c) == 2 -> {
                    if (word.isNotEmpty()) {
                        out.add(word.toString())
                        word.setLength(0)
                    }
                    out.add(c.toString())
                }
                else -> word.append(c)
            }
        }
        if (word.isNotEmpty()) out.add(word.toString())
        return out
    }

    /** 一段字有多宽。 */
    private fun displayWidth(text: String): Int {
        var total = 0
        for (c in text) total += charWidth(c)
        return total
    }

    /** 一个字符占几格：中文两格，其余一格。 */
    private fun charWidth(c: Char): Int {
        val code = c.code
        val wide = code in 0x1100..0x115F ||   // 谚文字母
            code in 0x2E80..0xA4CF ||           // 中日韩文字与标点
            code in 0xAC00..0xD7A3 ||           // 谚文音节
            code in 0xF900..0xFAFF ||           // 兼容汉字
            code in 0xFE30..0xFE4F ||           // 竖排标点
            code in 0xFF00..0xFF60 ||           // 全角字符
            code in 0xFFE0..0xFFE6 ||
            code in 0x20000..0x3FFFD            // 扩展区汉字与表情
        return if (wide) 2 else 1
    }

    /** 毫秒写成 mm:ss。 */
    private fun clock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
    }

    /** 只换字符，不做别的处理。 */
    private fun sanitize(name: String): String = name.replace(ILLEGAL, "_").trim()

    /** HTML 里的特殊字符。 */
    private fun escHtml(text: String): String {
        val out = StringBuilder()
        for (c in text) {
            when (c) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                '\'' -> out.append("&#39;")
                else -> out.append(c)
            }
        }
        return out.toString()
    }

    /** XML 里的特殊字符，顺手扔掉不能进 XML 的控制字符。 */
    private fun escXml(text: String): String {
        val out = StringBuilder()
        for (c in text) {
            when (c) {
                '&' -> out.append("&amp;")
                '<' -> out.append("&lt;")
                '>' -> out.append("&gt;")
                '"' -> out.append("&quot;")
                '\'' -> out.append("&apos;")
                else -> {
                    val code = c.code
                    // XML 1.0 不许出现控制字符，带过去 Word 会说文件坏了
                    if (code < 0x20 && c != '\t' && c != '\n' && c != '\r') {
                        // 扔掉
                    } else {
                        out.append(c)
                    }
                }
            }
        }
        return out.toString()
    }

    // 常量就放在这个 object 里：Kotlin 不允许 object 里面再套 companion object
        /** 文件名里不能有的字符。 */
        val ILLEGAL = Regex("[\\\\/:*?\"<>|]")

        /** Markdown 的标题记号。 */
        val HEADING = Regex("^(#{1,6})\\s+(.*)$")

        /** Markdown 的列表记号。 */
        val BULLET = Regex("^[-*+]\\s+(.*)$")

        /** Markdown 的引用记号。 */
        val QUOTE = Regex("^>\\s*(.*)$")

        /**
         * 网页的样式。
         *
         * 手机上看是主场景：行距松一点，字大一点，表格有边框能看清。
         */
        val CSS = """
            * { box-sizing: border-box; }
            body {
                margin: 0;
                padding: 16px 14px 40px;
                background: #f4f5f7;
                color: #1f2328;
                font-family: -apple-system, "PingFang SC", "Hiragino Sans GB", "Microsoft YaHei", "Noto Sans CJK SC", sans-serif;
                font-size: 16px;
                line-height: 1.8;
            }
            .doc {
                max-width: 760px;
                margin: 0 auto;
                background: #ffffff;
                border-radius: 12px;
                padding: 20px 18px 28px;
                box-shadow: 0 1px 3px rgba(0, 0, 0, 0.06);
            }
            .ttl { font-size: 21px; line-height: 1.45; margin: 0 0 8px; }
            .src { margin: 0 0 20px; font-size: 13px; color: #6b7280; word-break: break-all; }
            .src a { color: #2563eb; }
            .body h1 { font-size: 19px; margin: 22px 0 8px; }
            .body h2 { font-size: 17px; margin: 20px 0 8px; }
            .body h3 { font-size: 16px; margin: 18px 0 6px; }
            .body p { margin: 0 0 12px; }
            .body ul, .body ol { margin: 0 0 12px; padding-left: 1.5em; }
            .body li { margin: 4px 0; }
            .body blockquote {
                margin: 0 0 12px;
                padding: 8px 12px;
                border-left: 3px solid #dcdfe3;
                background: #fafbfc;
                color: #4b5563;
            }
            .body pre {
                overflow-x: auto;
                padding: 10px 12px;
                background: #f6f8fa;
                border-radius: 8px;
                line-height: 1.6;
            }
            .body code { background: #f0f2f5; padding: 1px 4px; border-radius: 4px; font-size: 14px; }
            .body pre code { background: none; padding: 0; }
            .body img { max-width: 100%; height: auto; }
            .body hr { border: 0; border-top: 1px solid #e4e6eb; margin: 20px 0; }
            .tl-h { font-size: 17px; margin: 24px 0 10px; }
            .tl { width: 100%; border-collapse: collapse; font-size: 14px; line-height: 1.6; }
            .tl th, .tl td { border: 1px solid #e0e3e8; padding: 7px 9px; text-align: left; vertical-align: top; }
            .tl th { background: #f4f5f7; font-weight: 600; }
            .tl .c { width: 74px; white-space: nowrap; }
        """.trimIndent()
}
