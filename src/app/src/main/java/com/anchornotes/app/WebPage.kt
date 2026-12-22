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
        "body { padding: 10px 12px 24px; font-size: 15px; line-height: 1.6;" +
        " color: #212121; background: #ffffff; -webkit-text-size-adjust: 100%; }\n" +
        "h1 { font-size: 1.4em; margin: .6em 0 .3em; padding-bottom: 4px; border-bottom: 2px solid #e3e6e8; }\n" +
        "h2 { font-size: 1.22em; margin: .9em 0 .3em; padding-bottom: 3px; border-bottom: 1px solid #e3e6e8; }\n" +
        "h3 { font-size: 1.1em; margin: .8em 0 .25em; }\n" +
        "h4, h5 { font-size: 1em; margin: .7em 0 .2em; }\n" +
        "p { margin: .45em 0; }\n" +
        "ul, ol { margin: .4em 0; padding-left: 1.5em; }\n" +
        "li { margin: .28em 0; }\n" +
        "table { border-collapse: collapse; width: 100%; margin: .6em 0; font-size: .92em; table-layout: fixed; }\n" +
        "th, td { border: 1px solid #b9c0c7; padding: 6px 8px; text-align: left;" +
        " vertical-align: top; word-break: break-word; }\n" +
        "th { background: #edf0f3; font-weight: 600; }\n" +
        "tbody tr:nth-child(even) td { background: #f7f8fa; }\n" +
        "code { background: #f2f3f5; padding: 1px 4px; border-radius: 3px;" +
        " font-family: monospace; font-size: .92em; }\n" +
        "pre { background: #f2f3f5; padding: 10px; border-radius: 4px; overflow-x: auto; }\n" +
        "pre code { background: none; padding: 0; }\n" +
        "blockquote { margin: .6em 0; padding: 2px 12px; border-left: 3px solid #9aa0a6; color: #5f6368; }\n" +
        "hr { border: none; border-top: 1px solid #d0d4d8; margin: 1em 0; }\n" +
        "a { color: #1a73e8; text-decoration: none; }\n" +
        "img { width: 60%; max-width: 100%; display: block; margin: .5em auto;" +
        " border-radius: 4px; border: 1px solid #e0e0e0; }\n" +
        ".ts { color: #b3b3b3; font-size: .8em; margin-left: .4em; font-weight: normal; }\n"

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
