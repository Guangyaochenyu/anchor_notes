package com.anchornotes.app

/**
 * 网页模板。
 *
 * 笔记页和 OCR 页都用 WebView 显示，样式和脚本都写在这里。
 *
 * 滚动这块是关键：内容不停在变，如果每次都整页重载，
 * 滚动条就会跳来跳去，看着晕。所以更新内容时把滚动位置按住：
 * 原来在底部就继续贴底，用户拉上去了就停在用户看到的地方。
 */
object WebPage {

    /** 正文样式。 */
    private const val STYLE =
        "* { box-sizing: border-box; }\n" +
        "html, body { margin: 0; padding: 0; }\n" +
        // 正文：衬线字体、宽行距、两端对齐，像论文正文
        "body { padding: 14px 18px 30px; font-family: Georgia, \"Times New Roman\"," +
        " \"Songti SC\", \"Noto Serif CJK SC\", serif; font-size: 16px; line-height: 1.75;" +
        " color: #1a1a1a; background: #ffffff; -webkit-text-size-adjust: 100%; }\n" +
        // 标题：一级居中，二级带细线，像论文的章节层级
        "h1 { font-size: 1.32em; text-align: center; margin: .35em 0 .7em; font-weight: 700; letter-spacing: .02em; }\n" +
        "h2 { font-size: 1.14em; margin: 1.25em 0 .45em; padding-bottom: .16em;" +
        " border-bottom: 1px solid #c9ced4; font-weight: 700; }\n" +
        "h3 { font-size: 1.02em; margin: .95em 0 .3em; font-weight: 700; }\n" +
        "h4, h5 { font-size: 1em; margin: .8em 0 .25em; font-weight: 700; }\n" +
        "p { margin: .6em 0; text-align: justify; }\n" +
        "ul, ol { margin: .5em 0; padding-left: 1.6em; }\n" +
        "li { margin: .32em 0; }\n" +
        // 表格：三线表（期刊标准样式），列宽按内容自适应
        // 不给表格设宽度上限：列宽按内容定死，宽了让外层横向滑，而不是把列压扁换行
        ".tw { overflow-x: auto; margin: 1.1em 0; -webkit-overflow-scrolling: touch; }\n" +
        ".tw table { border-collapse: collapse; width: max-content; margin: 0;" +
        " font-size: .9em; table-layout: auto;" +
        " border-top: 1.5px solid #1f2328; border-bottom: 1.5px solid #1f2328; }\n" +
        ".tw th, .tw td { padding: 7px 14px; text-align: left; vertical-align: top;" +
        " word-break: normal; overflow-wrap: break-word; max-width: 24em; }\n" +
        ".tw thead th { border-bottom: 1px solid #6b7280; font-weight: 700; color: #111; text-align: center; }\n" +
        ".tw tbody tr:last-child td { border-bottom: none; }\n" +
        "code { background: #f4f4f5; padding: 1px 4px;" +
        " font-family: \"SFMono-Regular\", Consolas, \"Liberation Mono\", monospace; font-size: .88em; }\n" +
        "pre { background: #fafafa; border: 1px solid #e4e4e7; padding: 10px 12px; overflow-x: auto; line-height: 1.5; }\n" +
        "pre code { background: none; padding: 0; }\n" +
        "blockquote { margin: .9em 0; padding: .1em 0 .1em 1.4em; border-left: 2px solid #9aa0a6; color: #4b5563; }\n" +
        "hr { border: none; border-top: 1px solid #c9ced4; margin: 1.5em 0; }\n" +
        "a { color: #1a4d8f; text-decoration: underline; text-underline-offset: 2px; }\n" +
        "img { width: 60%; max-width: 100%; display: block; margin: .9em auto; border: 1px solid #e4e4e7; }\n" +
        ".ts { color: #b3b3b3; font-size: .78em; margin-left: .4em; font-weight: normal; }\n"

    /** OCR 页的样式：按坐标绝对定位。 */
    private const val OCR_STYLE =
        "* { box-sizing: border-box; }\n" +
        "html, body { margin: 0; padding: 0; }\n" +
        "body { padding: 8px 10px 24px; font-size: 12px; line-height: 1.2; color: #333;" +
        " background: #ffffff; -webkit-text-size-adjust: 100%; }\n" +
        ".meta { color: #888; font-size: 11px; margin-bottom: 8px; }\n" +
        ".stage { position: relative; width: 100%; }\n" +
        ".stage > div { position: absolute; }\n" +
        ".blk { position: absolute; white-space: pre; font-size: 12px; line-height: 1.15; }\n" +
        ".blk.board { color: #d32f2f; font-weight: 600; }\n" +
        ".shot { position: absolute; border: 1px solid rgba(0,0,0,.12); }\n"

    /** 更新内容时按住滚动位置的脚本。 */
    private const val SCRIPT =
        "function setContent(html) {\n" +
        "  var c = document.getElementById('c');\n" +
        "  var y = window.pageYOffset;\n" +
        "  var atBottom = (window.innerHeight + y) >= (document.documentElement.scrollHeight - 8);\n" +
        "  c.innerHTML = html;\n" +
        "  var restore = function() {\n" +
        "    if (atBottom) { window.scrollTo(0, document.documentElement.scrollHeight); }\n" +
        "    else { window.scrollTo(0, y); }\n" +
        "  };\n" +
        "  restore(); setTimeout(restore, 80); setTimeout(restore, 500);\n" +
        "}\n" +
        "function scrollBottom() { window.scrollTo(0, document.documentElement.scrollHeight); }\n"

    /** 笔记页。 */
    fun note(body: String): String = page(body, STYLE)

    /** OCR 页。 */
    fun ocr(body: String): String = page(body, OCR_STYLE)

    /** 拼一个页面。 */
    private fun page(body: String, style: String): String =
        "<!DOCTYPE html><html><head><meta charset=\"utf-8\">\n" +
        "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n" +
        "<style>" + style + "</style></head>\n" +
        "<body><div id=\"c\">" + body + "</div>\n" +
        "<script>" + SCRIPT + "</script></body></html>"
}
