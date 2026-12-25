package com.anchornotes.app

/**
 * 课库索引：把所有课的笔记汇成一张索引，能跨课搜索，还能看出哪节课提到了哪节课。
 *
 * 之前一节课一份笔记，各自藏在各自的链接底下，想找「哪节课讲过 Transformer」
 * 只能一节课一节课点开看。这版把两件事搬到一处：
 * 搜索是跨所有笔记做的，互链是看正文里提到了谁。
 *
 * 全是规则，不调模型也不联网：切词、打分、配上下文片段，每一样都能单独测。
 * 也不怕模型今天这样明天那样，同一份笔记每次搜出来的结果是一样的。
 *
 * 这个文件只放纯逻辑，不碰 Android 的任何东西。
 */
object LibraryIndex {

    /** 一节课的笔记。 */
    class Note(
        /** 这节课的键：一般就是视频链接。 */
        val link: String,
        /** 标题。 */
        val title: String,
        /** 正文（Markdown）。 */
        val markdown: String,
        /** 最后修改时间：毫秒。分数一样的时候拿它排新旧。 */
        val updatedAt: Long,
    )

    /** 搜索结果：命中在哪节课、配了哪一段话、得了多少分。 */
    class Hit(
        /** 命中的是哪节课。 */
        val link: String,
        /** 那节课的标题。 */
        val title: String,
        /** 命中处的上下文片段。 */
        val snippet: String,
        /** 得分：越大越像。 */
        val score: Int,
    )

    /** 建好的索引。 */
    class Index(val notes: List<Note>)

    /**
     * 给所有笔记建索引。
     *
     * 索引现在只是把笔记收拢起来：切词等到搜的时候现做。
     * 几十上百份笔记的规模下这样最省事，也不会留着上一版笔记的陈旧结果。
     * 拷一份列表进来：外面后来改了原列表，索引不受影响。
     */
    fun build(notes: List<Note>): Index = Index(notes.toList())

    /**
     * 切词：中文按字切（连续汉字按 2 字一组），英文按词切。
     *
     * 汉字两字一组是折中：按字切太碎（「注意力机制」切成五片，谁也配不上），
     * 按词切又没有词典，得靠模型；两字一组既是常见的词长，
     * 又保证每一片都是原文字面上真的连着的两个字，搜的时候对得上。
     * 末尾剩下一个字也单独切出来：一个字的查询（「力」）也得能搜到。
     *
     * 英文和数字按单词切并转小写，标点直接丢掉。
     * 切之前先去掉 markdown 记号和时间戳标签：那些是排版，不是内容。
     */
    fun tokenize(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val cleaned = cleanText(text)
        if (cleaned.isEmpty()) return emptyList()
        val tokens = ArrayList<String>()
        var i = 0
        while (i < cleaned.length) {
            val c = cleaned[i]
            if (isCjk(c)) {
                // 连续汉字一段，两字一组
                var j = i
                while (j < cleaned.length && isCjk(cleaned[j])) j++
                var k = i
                while (k + 2 <= j) {
                    tokens.add(cleaned.substring(k, k + 2))
                    k += 2
                }
                // 剩下不足两字的，单字也留一组
                if (k < j) tokens.add(cleaned.substring(k, j))
                i = j
            } else if (isWordChar(c)) {
                // 英文和数字连着算一个词
                var j = i
                while (j < cleaned.length && isWordChar(cleaned[j])) j++
                tokens.add(cleaned.substring(i, j).lowercase())
                i = j
            } else {
                // 标点、空格这些：不进索引
                i++
            }
        }
        return tokens
    }

    /**
     * 搜索：跨所有笔记找，命中多的排前面。
     *
     * 分数怎么算：
     * - 查询切开的词，正文里每出现一次加 1 分；
     * - 标题里每出现一次加 3 分（标题就是这节课的主题，比正文里提一嘴更说明问题）；
     * - 标题跟查询整个字一样再加 5 分（那基本就是用户要找的那节课）。
     *
     * 同分怎么排：先看最后修改时间，新的在前；再一样就看 link，字母序。
     * 这样结果跟写入顺序无关，同样的库每次搜出来都一样。
     */
    fun search(index: Index, query: String, limit: Int): List<Hit> {
        if (limit <= 0) return emptyList()
        val tokens = LinkedHashSet<String>()
        for (token in tokenize(query)) tokens.add(token)
        if (tokens.isEmpty()) return emptyList()
        val hits = ArrayList<Hit>()
        for (note in orderedNotes(index)) {
            val body = bodyOf(note)
            val title = note.title.trim()
            var bodyCount = 0
            var titleCount = 0
            var bodyFirst = -1
            var bodyKeyword = ""
            var titleFirst = -1
            var titleKeyword = ""
            for (token in tokens) {
                val inBody = matchesOf(body, token)
                if (inBody != null) {
                    bodyCount += inBody.count
                    if (bodyFirst < 0) {
                        bodyFirst = inBody.first
                        bodyKeyword = token
                    }
                }
                val inTitle = matchesOf(title, token)
                if (inTitle != null) {
                    titleCount += inTitle.count
                    if (titleFirst < 0) {
                        titleFirst = inTitle.first
                        titleKeyword = token
                    }
                }
            }
            var score = bodyCount + titleCount * TITLE_BONUS
            // 标题跟查询一字不差：这是最像的一条，再加一笔
            if (title.isNotEmpty() && title.equals(query.trim(), ignoreCase = true)) {
                score += EXACT_TITLE_BONUS
            }
            if (score <= 0) continue
            // 片段配正文里第一处命中；正文没命中就配标题
            val snippet = if (bodyFirst >= 0) {
                snippetOf(body, bodyKeyword, SNIPPET_RADIUS)
            } else {
                snippetOf(title, titleKeyword, SNIPPET_RADIUS)
            }
            hits.add(Hit(note.link, note.title, snippet, score))
        }
        // 按分数从高到低；排序是稳的，同分的保留上面那个「时间新的在前」的顺序
        return hits.sortedByDescending { it.score }.take(limit)
    }

    /**
     * 找互相关联的笔记：正文里提到了别的笔记的标题或键。
     *
     * 拿这节课当主角，找那些在正文里提过它标题或链接的课：
     * 「这节课接着上一节讲」这种话，落到笔记里就是提到了别的课的标题或链接。
     * 提了几次就几分，提得越多越相关。主角自己不算。
     */
    fun related(index: Index, link: String, limit: Int): List<Hit> {
        if (limit <= 0) return emptyList()
        val source = index.notes.firstOrNull { it.link == link } ?: return emptyList()
        // 能当互链凭据的两个说法：它的标题、它的链接
        val keys = ArrayList<String>()
        val title = source.title.trim()
        // 一个字的标题到处都撞得上，不能拿来判互链
        if (title.length >= 2) keys.add(title)
        val srcLink = source.link.trim()
        if (srcLink.isNotEmpty()) keys.add(srcLink)
        if (keys.isEmpty()) return emptyList()
        val hits = ArrayList<Hit>()
        for (other in orderedNotes(index)) {
            // 自己不提自己
            if (other.link == source.link) continue
            val body = bodyOf(other)
            if (body.isEmpty()) continue
            var count = 0
            var first = -1
            var keyword = ""
            for (key in keys) {
                val hit = matchesOf(body, key)
                if (hit == null) continue
                count += hit.count
                if (first < 0) {
                    first = hit.first
                    keyword = key
                }
            }
            if (count <= 0) continue
            // 片段就是提到它的那段上下文
            hits.add(Hit(other.link, other.title, snippetOf(body, keyword, SNIPPET_RADIUS), count))
        }
        return hits.sortedByDescending { it.score }.take(limit)
    }

    /**
     * 取一段上下文：命中位置前后各带一点字。
     *
     * 找的是 keyword 第一次出现的地方，往前 radius 个字、往后 radius 个字，
     * 拼起来给界面显示：光给一个命中词，谁也看不出那节课在讲什么。
     * 找不到 keyword 就退而求其次，取正文开头 radius*2 个字，好歹让界面有话可说。
     */
    fun snippetOf(text: String, keyword: String, radius: Int): String {
        if (text.isEmpty()) return ""
        val r = radius.coerceAtLeast(0)
        val kw = keyword.trim()
        if (kw.isEmpty()) return text.take(r * 2)
        val at = indexOfIgnoreCase(text, kw, 0)
        if (at < 0) return text.take(r * 2)
        val start = (at - r).coerceAtLeast(0)
        val end = (at + kw.length + r).coerceAtMost(text.length)
        return text.substring(start, end)
    }

    /**
     * 笔记的顺序：最后修改时间新的在前，一样就看 link。
     *
     * 搜索和互链都按这个顺序扫，分数一样的时候谁在前就定了。
     */
    private fun orderedNotes(index: Index): List<Note> =
        index.notes.sortedWith(compareByDescending<Note> { it.updatedAt }.thenBy { it.link })

    /** 一节课的正文：去掉 markdown 记号和时间戳标签。 */
    private fun bodyOf(note: Note): String = cleanText(note.markdown)

    /**
     * 去掉 markdown 记号和时间戳标签，只留内容。
     *
     * 搜索和配片段都用清洗过的正文：不然「[00:12]」这种时间戳也能被搜出来，
     * 搜「00」会命中一整篇笔记，没意义。
     */
    private fun cleanText(text: String): String {
        if (text.isEmpty()) return ""
        var s = SPAN.replace(text, "")
        s = HTML_TAG.replace(s, "")
        s = BRACKET_STAMP.replace(s, "")
        for (mark in MARKDOWN_MARKS) s = s.replace(mark, "")
        s = LIST_MARK.replace(s, "")
        s = ORDERED_MARK.replace(s, "")
        val lines = ArrayList<String>()
        for (line in s.lines()) {
            val t = line.trim()
            if (t.isNotEmpty()) lines.add(t)
        }
        return lines.joinToString(" ")
    }

    /** 一个词在一段文字里的命中情况。 */
    private class Matches(
        /** 一共出现几次。 */
        val count: Int,
        /** 第一次出现在哪儿。 */
        val first: Int,
    )

    /**
     * 词在文字里出现了几次、第一次出现在哪儿。
     *
     * 找不出来返回 null，调用方好区分「没命中」和「命中零次」。
     * 不分大小写：查询切出来的英文是小写的，正文里可能是大写的。
     */
    private fun matchesOf(text: String, token: String): Matches? {
        if (text.isEmpty() || token.isEmpty()) return null
        var count = 0
        var first = -1
        var from = 0
        while (from <= text.length - token.length) {
            val at = indexOfIgnoreCase(text, token, from)
            if (at < 0) break
            if (count == 0) first = at
            count++
            // 不重叠地数：同一个词连着写两遍，算两次
            from = at + token.length
        }
        if (count == 0) return null
        return Matches(count, first)
    }

    /**
     * 在 text 里找 needle，忽略大小写，找不到返回 -1。
     *
     * from 用来接着往后找（数第二次、第三次命中）。
     * 自己写而不用正则：链接里有 . / : 这些正则记号，转义容易写漏。
     */
    private fun indexOfIgnoreCase(text: String, needle: String, from: Int): Int {
        val n = needle.length
        val last = text.length - n
        for (i in from..last) {
            var k = 0
            while (k < n && text[i + k].equals(needle[k], ignoreCase = true)) k++
            if (k == n) return i
        }
        return -1
    }

    /** 是不是汉字。 */
    private fun isCjk(c: Char): Boolean =
        c.code in 0x4E00..0x9FFF || c.code in 0x3400..0x4DBF || c.code in 0xF900..0xFAFF

    /** 是不是单词里的字符：字母、数字、下划线。 */
    private fun isWordChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_'

    /** 时间戳和截图锚点的标签：连里面的文字一起去掉。 */
    private val SPAN = Regex("<span[^>]*>.*?</span>", RegexOption.DOT_MATCHES_ALL)

    /** 别的 HTML 标签：<br>、<img> 之类。 */
    private val HTML_TAG = Regex("</?[A-Za-z][^>]*>")

    /** 裸写的时间戳：[00:12]、[1:02:03]。 */
    private val BRACKET_STAMP = Regex("""\[\d{1,2}:\d{2}(?::\d{2})?(?:\.\d+)?\]""")

    /** 行首的列表符号：- xxx、+ xxx。 */
    private val LIST_MARK = Regex("""(?m)^[ \t]*[-+][ \t]+""")

    /** 行首的序号：1. xxx。 */
    private val ORDERED_MARK = Regex("""(?m)^[ \t]*\d+[.、][ \t]+""")

    /** markdown 记号：粗体、斜体、标题、代码、表格这些。 */
    private val MARKDOWN_MARKS = listOf("**", "__", "*", "#", "`", "~", ">", "|")

    /** 标题里命中一次比正文里命中一次值钱。 */
    private const val TITLE_BONUS = 3

    /** 标题跟查询一字不差，再加一笔。 */
    private const val EXACT_TITLE_BONUS = 5

    /** 上下文片段前后各带几个字。 */
    private const val SNIPPET_RADIUS = 24
}
