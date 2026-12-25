package com.anchornotes.app

/**
 * 分享卡片：把一节课的笔记变成一张能发出去的图片。
 *
 * 对标 B 站笔记公开：整理好的笔记发到动态里，别人看得到、也能收藏。
 * 我们这套发出去的是「结构化的课堂笔记」，不是一堆截图：
 * 标题、要点、来源都在里面，别人点链接还能跳回视频那一刻。
 *
 * 这一层只管「卡片上写什么字、怎么折行、怎么分页」，
 * 画成图片是 App 那边的事（Canvas 那套离不开系统）。
 */
object ShareCard {

    /** 卡片宽度：像素。竖版 3:4。 */
    const val WIDTH = 1080

    /** 卡片高度：像素。 */
    const val HEIGHT = 1440

    /** 一行正文放多少个汉字（宽度按半角算）。 */
    const val BODY_CHARS = 22

    /** 一张卡片放多少行正文。 */
    const val LINES_PER_CARD = 14

    /** 标题最多几行。 */
    const val TITLE_LINES = 3

    /** 背景色。 */
    const val BG_COLOR = 0xFF101418.toInt()

    /** 正文颜色。 */
    const val FG_COLOR = 0xFFF2F4F7.toInt()

    /** 强调色：标题、要点前面的小方块。 */
    const val ACCENT_COLOR = 0xFFFF7A45.toInt()

    /** 落款用的名字。 */
    const val APP_NAME = "锚点笔记"

    /** 一张卡片：第几张、总共几张、标题、正文行、落款。 */
    class Card(
        /** 第几张，从 1 开始。 */
        val index: Int,
        /** 一共几张。 */
        val total: Int,
        /** 标题（可能已经折成几行）。 */
        val title: String,
        /** 正文行。 */
        val lines: List<String>,
        /** 落款。 */
        val footer: String,
    ) {
        /** 页码文字：一张的时候不写页码。 */
        fun pageLabel(): String = if (total <= 1) "" else index.toString() + "/" + total.toString()

        /** 这张卡片的全部文字：给无障碍读，也给「复制文字」用。 */
        fun plainText(): String {
            val sb = StringBuilder()
            if (title.isNotBlank()) sb.append(title).append("\n")
            for (line in lines) sb.append(line).append("\n")
            if (footer.isNotBlank()) sb.append(footer)
            return sb.toString().trim()
        }
    }

    /**
     * 折行：按显示宽度排。
     *
     * 汉字占两格，英文和数字占一格——不然一行汉字能塞下二十多个，
     * 一行英文才十来个，看着就不是一个版式。
     * 英文按词断，实在太长的词（比如一串地址）才硬切。
     */
    fun wrap(text: String, chars: Int): List<String> {
        val limit = chars.coerceAtLeast(4) * 2
        val out = ArrayList<String>()
        for (raw in text.split("\n")) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            var cur = StringBuilder()
            var curW = 0
            for (tok in tokens(line)) {
                if (tok.width > limit) {
                    // 一个词比一整行还宽：只能硬切
                    if (curW > 0) {
                        out.add(cur.toString().trimEnd())
                        cur = StringBuilder()
                        curW = 0
                    }
                    val sb = StringBuilder()
                    var w = 0
                    for (ch in tok.text) {
                        val cw = widthOf(ch)
                        if (w + cw > limit) {
                            out.add(sb.toString().trimEnd())
                            sb.setLength(0)
                            w = 0
                        }
                        sb.append(ch)
                        w += cw
                    }
                    if (sb.isNotEmpty()) {
                        cur.append(sb)
                        curW = w
                    }
                    continue
                }
                if (curW + tok.width > limit) {
                    out.add(cur.toString().trimEnd())
                    cur = StringBuilder()
                    curW = 0
                }
                cur.append(tok.text)
                curW += tok.width
            }
            if (cur.isNotEmpty()) out.add(cur.toString().trimEnd())
        }
        return out
    }

    /** 一个排版单元：一段词或一个汉字。 */
    private class Tok(val text: String, val width: Int)

    /** 把一行切成排版单元：汉字单独一个，英文和数字成词。 */
    private fun tokens(line: String): List<Tok> {
        val out = ArrayList<Tok>()
        val word = StringBuilder()
        fun flush() {
            if (word.isNotEmpty()) {
                out.add(Tok(word.toString(), word.length))
                word.setLength(0)
            }
        }
        for (ch in line) {
            if (isCjk(ch)) {
                flush()
                out.add(Tok(ch.toString(), 2))
            } else if (ch == ' ') {
                flush()
                out.add(Tok(" ", 1))
            } else {
                word.append(ch)
            }
        }
        flush()
        return out
    }

    /** 一个字符占多宽：汉字两格，别的��格。 */
    private fun widthOf(c: Char): Int = if (isCjk(c)) 2 else 1

    /** 是不是汉字。 */
    private fun isCjk(c: Char): Boolean =
        c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF || c.code in 0xF900..0xFAFF

    /** 时间戳标签：连里面的时刻一起去掉，卡片上不显示这些。 */
    private val SPAN = Regex("<span[^>]*>.*?</span>", RegexOption.DOT_MATCHES_ALL)

    /** 别的 HTML 标签。 */
    private val HTML_TAG = Regex("</?[A-Za-z][^>]*>")

    /** 裸写的时间戳：[00:12]。 */
    private val BRACKET_STAMP = Regex("""\[\d{1,2}:\d{2}(?::\d{2})?(?:\.\d+)?\]""")

    /** 行首的列表符号：- xxx、* xxx。 */
    private val LIST_MARK = Regex("""^[ \t]*[-+*][ \t]+""")

    /** 行首的序号：1. xxx。 */
    private val ORDERED_MARK = Regex("""^[ \t]*\d+[.、][ \t]+""")

    /** markdown 记号。96 是反引号的码位。 */
    private val MD_MARKS = listOf("**", "__", "*", "#", 96.toChar().toString(), "~", ">", "|")

    /** 无序列表的一整行。 */
    private val LIST_LINE = Regex("""^[-+*]\s+(.*)$""")

    /** 有序列表的一整行。 */
    private val ORDERED_LINE = Regex("""^\d+[.、]\s+(.*)$""")

    /** 把一行里的排版记号去掉。 */
    private fun cleanLine(text: String): String {
        var s = SPAN.replace(text, "")
        s = HTML_TAG.replace(s, "")
        s = BRACKET_STAMP.replace(s, "")
        s = LIST_MARK.replace(s, "")
        s = ORDERED_MARK.replace(s, "")
        for (mark in MD_MARKS) s = s.replace(mark, "")
        return s.trim()
    }

    /** 清干净的行：去掉时间戳和各种记号，空行不要了。 */
    fun cleanLines(markdown: String): List<String> {
        val out = ArrayList<String>()
        for (raw in markdown.lines()) {
            val t = cleanLine(raw)
            if (t.isNotEmpty()) out.add(t)
        }
        return out
    }

    /**
     * 笔记里的要点：列表项就是要点。
     *
     * 课堂笔记的要点一般都在列表里（我们自己写的、模型抽的也都是），
     * 没有列表就退而求其次，用正文。
     */
    fun points(markdown: String): List<String> {
        val out = ArrayList<String>()
        for (raw in markdown.lines()) {
            val t = raw.trim()
            if (t.isEmpty()) continue
            val m = LIST_LINE.matchEntire(t) ?: ORDERED_LINE.matchEntire(t) ?: continue
            val text = cleanLine(m.groupValues[1])
            if (text.isNotBlank()) out.add(text)
        }
        return out
    }

    /** 卡片上的正文行：有点数要点就用要点，没有就用正文。 */
    fun linesOf(markdown: String): List<String> {
        val ps = points(markdown)
        if (ps.isNotEmpty()) {
            val out = ArrayList<String>()
            for (p in ps) {
                val wrapped = wrap(p, BODY_CHARS)
                if (wrapped.isEmpty()) continue
                out.add("· " + wrapped[0])
                for (i in 1 until wrapped.size) out.add("  " + wrapped[i])
            }
            return out
        }
        val out = ArrayList<String>()
        for (line in cleanLines(markdown)) {
            for (w in wrap(line, BODY_CHARS)) out.add(w)
        }
        return out
    }

    /**
     * 分页：正文太长就分成几张卡片。
     *
     * 标题每张都有，落款每张都有——单看一张也知道是哪节课。
     */
    fun paginate(
        title: String,
        markdown: String,
        footer: String,
        linesPerCard: Int = LINES_PER_CARD,
    ): List<Card> {
        val per = linesPerCard.coerceAtLeast(1)
        val body = linesOf(markdown)
        val chunks = ArrayList<List<String>>()
        if (body.isEmpty()) {
            chunks.add(emptyList())
        } else {
            var i = 0
            while (i < body.size) {
                val end = minOf(i + per, body.size)
                chunks.add(body.subList(i, end))
                i = end
            }
        }
        val total = chunks.size
        val out = ArrayList<Card>()
        for (i in chunks.indices) {
            out.add(Card(i + 1, total, title.trim(), chunks[i], footer.trim()))
        }
        return out
    }

    /** 标题折行。 */
    fun titleLines(title: String, chars: Int = 16): List<String> =
        wrap(title, chars).take(TITLE_LINES)

    /** 落款：App 名、标题、来源链接。 */
    fun footerOf(title: String, link: String): String {
        val sb = StringBuilder()
        sb.append(APP_NAME)
        val t = title.trim()
        val l = link.trim()
        if (t.isNotEmpty()) sb.append(" · ").append(t)
        if (l.isNotEmpty()) sb.append(" · ").append(shortLink(l))
        return sb.toString()
    }

    /** 链接太长就截一段。 */
    fun shortLink(link: String, max: Int = 36): String {
        if (link.length <= max) return link
        return link.substring(0, max - 1) + "…"
    }

    /** 卡片图片的文件名：一节课一张就一个名，多张就带序号。 */
    fun fileName(title: String, index: Int, total: Int): String {
        val sb = StringBuilder()
        var hasReal = false
        for (ch in title.trim()) {
            if (ch.code < 32 || ch in "/\\:*?\"<>|") {
                sb.append('_')
            } else {
                if (!ch.isWhitespace()) hasReal = true
                sb.append(ch)
            }
        }
        var s = sb.toString().trim()
        if (!hasReal || s.isBlank()) s = "课堂笔记"
        if (s.length > 40) s = s.substring(0, 40).trim()
        if (s.isBlank()) s = "课堂笔记"
        val suffix = if (total > 1) "-" + index.toString() else ""
        return s + suffix + ".png"
    }

    /** 一次导出多张时的文件名。 */
    fun fileNames(title: String, cards: List<Card>): List<String> {
        val out = ArrayList<String>()
        for (card in cards) out.add(fileName(title, card.index, card.total))
        return out
    }
}
