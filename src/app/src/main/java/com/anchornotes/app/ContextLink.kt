package com.anchornotes.app

import java.util.Locale
import kotlin.math.abs

/**
 * 闪卡和原文互相找得到。
 *
 * 抽卡只留下「问什么」「答什么」和那一刻，可光有这三样还是差一口气：
 * 答不上来的时候，得能看见自己笔记里当时到底写了什么；
 * 反过来，翻到笔记的某一段，也得能反查它被问过哪几道题。
 *
 * 认原文靠时间：卡身上带着它来自视频的哪一段时间，
 * 笔记每一行末尾也带着自己那一段时间；两段时间对上了，就是同一段话。
 * 对不上宁可没有：认错行比认不到行更糟，错的那句话会把人带偏。
 */
object ContextLink {

    /** 一张卡和它对应的那一行原文。 */
    class Link(
        /** 这张卡。 */
        val card: QuizCards.Card,
        /** 它对应的那一行原文（去掉时间戳标签，只剩话）。 */
        val line: String,
        /** 原文那一行从哪一刻开始。 */
        val startMs: Long,
        /** 原文那一行到哪一刻结束。 */
        val endMs: Long,
    )

    /** 笔记里的一行：正文和它带着的那段时间。 */
    private class Row(
        /** 行号：从 0 起。 */
        val index: Int,
        /** 正文：去掉时间戳标签和排版记号之后的话。 */
        val body: String,
        /** 这一行的起始时刻；没有时间戳的行是空的。 */
        val startMs: Long?,
        /** 这一行的结束时刻；没有时间戳的行是空的。 */
        val endMs: Long?,
    )

    /**
     * 卡找回自己的原文行。
     *
     * 找不到就返回空：宁可让用户知道没有原文，
     * 也不要给一行对不上的话——那句话会把人带偏。
     */
    fun linkOf(card: QuizCards.Card, markdown: String): Link? {
        if (markdown.isBlank()) return null
        val row = bestRow(card, rowsOf(markdown)) ?: return null
        val start = row.startMs ?: return null
        val end = row.endMs ?: return null
        return Link(card, row.body, start, end)
    }

    /**
     * 每张卡都去认它的原文行；认不出来的卡不出现在结果里。
     *
     * 顺序跟卡一致：界面上是一张一张往下念的，
     * 链接也得跟着卡走，不能自己重排。
     */
    fun links(cards: List<QuizCards.Card>, markdown: String): List<Link> {
        val out = ArrayList<Link>()
        for (card in cards) {
            val link = linkOf(card, markdown) ?: continue
            out.add(link)
        }
        return out
    }

    /**
     * 反过来：这一刻对应哪些卡。
     *
     * 视频播到某处，能知道这一段被问过什么：
     * 这是「原文反查闪卡」的那一头。
     */
    fun cardsAt(markdown: String, atMs: Long): List<QuizCards.Card> {
        if (markdown.isBlank()) return emptyList()
        val out = ArrayList<QuizCards.Card>()
        for (card in QuizCards.cards(markdown)) {
            if (atMs < card.atMs || atMs > card.endMs) continue
            out.add(card)
        }
        return out
    }

    /**
     * 卡所在那一行的上下文：前一行、本行、后一行。
     *
     * 只答一句话多半不够：那句话在讲哪件事，得靠前后的话才看得出来。
     * 上下文取的是笔记里挨着的行（有没有时间戳都行）：
     * 标题、承接句都算线索。
     * 到笔记头尾就少拿几行，不越界。
     */
    fun contextOf(
        card: QuizCards.Card,
        markdown: String,
        before: Int = 1,
        after: Int = 1,
    ): String {
        if (markdown.isBlank()) return ""
        val rows = rowsOf(markdown)
        val row = bestRow(card, rows) ?: return ""
        val back = before.coerceAtLeast(0)
        val forward = after.coerceAtLeast(0)
        val first = (row.index - back).coerceAtLeast(0)
        val last = (row.index + forward).coerceAtMost(rows.size - 1)
        if (last < first) return ""
        val parts = ArrayList<String>()
        for (i in first..last) {
            val body = rows[i].body
            if (body.isBlank()) continue
            parts.add(body)
        }
        return parts.joinToString("\n")
    }

    /**
     * 导出的问答表：每张卡下面附上它的原文行。
     *
     * 认不出原文的卡照样在表里，只是没有原文那一行：
     * 少一行原文总比整张卡不见了好。
     */
    fun export(cards: List<QuizCards.Card>, markdown: String): String {
        val parts = ArrayList<String>()
        for (card in cards) {
            val lines = ArrayList<String>()
            lines.add("- **Q**: " + oneLine(card.question))
            lines.add("  - A: " + oneLine(card.answer) + "  [" + clock(card.atMs) + "]")
            val link = linkOf(card, markdown)
            if (link != null) lines.add("  - 原文：" + oneLine(link.line))
            parts.add(lines.joinToString("\n"))
        }
        return parts.joinToString("\n")
    }

    /** 只要原文那一行；认不出返回空。 */
    fun quoteOf(card: QuizCards.Card, markdown: String): String? {
        val link = linkOf(card, markdown) ?: return null
        return link.line
    }

    /**
     * 认一行当这张卡的原文。
     *
     * 三个由近到远的口径：
     * 话对得上（卡就是从这一行抽出来的，最可信）；
     * 时间范围有交集、离卡最近的那一行。
     * 三个都认不到就空着：硬凑一行只会把话带偏。
     */
    private fun bestRow(card: QuizCards.Card, rows: List<Row>): Row? {
        val want = normalize(card.answer)
        var byText: Row? = null
        var byTextDistance = Long.MAX_VALUE
        var byTime: Row? = null
        var byTimeDistance = Long.MAX_VALUE
        for (row in rows) {
            val start = row.startMs ?: continue
            val end = row.endMs ?: continue
            if (row.body.isBlank()) continue
            // 话对得上：卡就是从这一行抽出来的
            if (!want.isEmpty() && normalize(row.body) == want) {
                val distance = abs(start - card.atMs)
                if (distance < byTextDistance) {
                    byTextDistance = distance
                    byText = row
                }
                continue
            }
            // 时间范围有交集，才算同一段话
            if (start > card.endMs || end < card.atMs) continue
            val distance = abs(start - card.atMs)
            if (distance < byTimeDistance) {
                byTimeDistance = distance
                byTime = row
            }
        }
        return byText ?: byTime
    }

    /** 把笔记拆成一行一行：每行的正文和它带着的那段时间。 */
    private fun rowsOf(markdown: String): List<Row> {
        val out = ArrayList<Row>()
        val lines = markdown.lines()
        for (i in lines.indices) {
            val stamp = stampOf(lines[i])
            out.add(Row(i, bodyOf(lines[i]), stamp?.first, stamp?.second))
        }
        return out
    }

    /**
     * 这一行的时间戳：取时间戳那个标签里的起止时刻。
     *
     * 只认时间戳标签：截图锚点自己也有 data-t0，
     * 认错了跳回去的地方就不对。
     */
    private fun stampOf(line: String): Pair<Long, Long>? {
        val tag = TS_TAG.find(line) ?: return null
        val t0 = T0.find(tag.value)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        val t1 = T1.find(tag.value)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        return t0 to t1
    }

    /**
     * 一行笔记去掉时间戳标签和排版记号之后的正文。
     *
     * 跟抽卡一个口径：标签和记号是排版，不是话。
     * 行内单个的星号和下划线留着（可能是词的一部分），
     * 不像抽卡那样整篇抹掉——引用原文要能照着笔记认出来。
     */
    private fun bodyOf(line: String): String {
        var s = TS_SPAN.replace(line, "")
        s = SHOT_SPAN.replace(s, "")
        s = IMAGE.replace(s, "") // 图片没有字
        s = LINK.replace(s, "$1") // [文字](地址) 只留文字
        s = s.replace("**", "").replace("__", "")
        s = s.replace("\u0060", "")
        s = LIST_PREFIX.replace(s, "") // 行首的列表记号
        return s.trim()
    }

    /** 只留下字和数字：大小写、空格、标点都不算。 */
    private fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            if (c.isLetterOrDigit()) sb.append(c.lowercaseChar())
        }
        return sb.toString()
    }

    /** 压成一行：导出的问答表不能一段一段。 */
    private fun oneLine(text: String): String {
        val sb = StringBuilder(text.length)
        var space = false
        for (c in text) {
            if (c.isWhitespace()) {
                space = true
                continue
            }
            if (space && sb.isNotEmpty()) sb.append(' ')
            space = false
            sb.append(c)
        }
        return sb.toString()
    }

    /** 毫秒写成时分秒。 */
    private fun clock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
    }

    /** 时间戳那个标签：<span class="ts" data-t0="..." data-t1="...">[00:01]</span> */
    private val TS_TAG = Regex("<span[^>]*class=\"ts\"[^>]*>")

    /** 时间戳标签的整个外壳：拆掉之后里面只剩话。 */
    private val TS_SPAN = Regex("<span[^>]*class=\"ts\"[^>]*>.*?</span>")

    /** 截图锚点的外壳：里面是图，没有字。 */
    private val SHOT_SPAN = Regex("<span[^>]*class=\"shot\"[^>]*>.*?</span>")

    private val T0 = Regex("data-t0=\"(\\d+)\"")

    private val T1 = Regex("data-t1=\"(\\d+)\"")

    private val IMAGE = Regex("!\\[[^\\]]*\\]\\([^)]*\\)")

    private val LINK = Regex("\\[([^\\]]*)\\]\\([^)]*\\)")

    private val LIST_PREFIX = Regex("^(?:[-*+] |\\d+[.)] )")
}
