package com.anchornotes.app

import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.HtmlRenderer

/**
 * Markdown 渲染成 HTML。
 *
 * 表格交给 HTML 自己排：真表格，有边框、表头底色、列能自动换行。
 * 这些在文本框里做不到——文本框只能拿空格凑对齐，列一宽就散了。
 */
object HtmlRender {

    /** 表格和删除线。 */
    private val extensions = listOf(TablesExtension.create(), StrikethroughExtension.create())

    /** Markdown -> HTML。 */
    fun html(markdown: String): String {
        if (markdown.isBlank()) return ""
        val parser = Parser.builder().extensions(extensions).build()
        val document = parser.parse(markdown)
        val renderer = HtmlRenderer.builder().extensions(extensions).build()
        return wrapTables(linkImages(renderer.render(document)))
    }

    /**
     * 表格：外面套一层，表太宽时可以横向滑。
     *
     * 列宽交给网页自己排：窄表格按内容收紧，宽表格才会撑开。
     */
    private fun wrapTables(body: String): String = body
        .replace("<table>", "<div class=\"tw\"><table>")
        .replace("</table>", "</table></div>")

    /**
     * 图片：定好宽居中排，外面套一层链接。
     *
     * 宽高写在内联样式里，网页样式表偶尔会不生效，内联的稳。
     * 放大用相对地址：网页的基准地址就是图片服务器，
     * 这样点图片一定在应用里放大，不会跳到浏览器。
     */
    private fun linkImages(body: String): String {
        val pattern = Regex("<img\\s+src=\\\"([^\\\"]*)\\\"\\s+alt=\\\"([^\\\"]*)\\\"[^>]*>")
        return pattern.replace(body) { match ->
            val url = match.groupValues[1]
            // 空地址就是破图：浏览器会拿页面自己的地址去请求，只会显示一块空白
            if (url.isBlank()) return@replace ""
            val alt = match.groupValues[2]
            val zoom = "zoom?u=" + java.net.URLEncoder.encode(url, "UTF-8")
            "<a href=\"" + zoom + "\">" +
                "<img src=\"" + LocalImages.internal(url) + "\" alt=\"" + alt + "\" " +
                "style=\"width:60%;max-width:100%;display:block;margin:.9em auto;border:1px solid #e4e4e7;\" /></a>"
        }
    }
}
