package com.anchornotes.app

import java.util.Locale

/**
 * 关键词 / 待办 / 重点：从一份带时间戳的笔记里把要紧的东西挑出来。
 *
 * 对标的竞品那三样：关键词、待办、重点内容。
 * 这里全用规则挑，不调模型：跟《章节速览》一个道理——
 * 笔记里本来就带着时间戳，规则认得出的就是关键词、待办、重点，
 * 认不出的就当普通笔记放着；
 * 同一份笔记每次挑出来的东西都一样，导出的清单、跳回去的时刻才对得上号。
 *
 * 这个文件只放纯逻辑，不碰 Android 的任何东西：
 * 怎么分三类、关键词怎么算权重、怎么导出，都能单独测。
 */
object KeyPoints {

    /** 挑出来的东西分三类。 */
    enum class Kind {
        /** 笔记里反复出现的专业名词、术语。 */
        关键词,
        /** 还没做的事：要做、要带、下次再说。 */
        待办,
        /** 讲重了的那几句：重点、关键、结论。 */
        重点,
    }

    /**
     * 一条挑出来的东西。
     *
     * 每条都带着它来自视频的哪一刻：点一下就跳回去听原话，
     * 这是这一版最主要的东西。
     */
    class Item(
        /** 这一条是哪一类。 */
        val kind: Kind,
        /** 这一条的内容：关键词是词本身，待办和重点是那句话。 */
        val text: String,
        /** 来自哪一刻（毫秒）。 */
        val atMs: Long,
        /** 那一刻到哪儿结束（毫秒）。 */
        val endMs: Long,
        /** 重要程度，0 到 1：越大越该先看。 */
        val weight: Double,
    )

    /**
     * 从带时间戳的笔记里挑出三类东西。
     *
     * 没有时间戳的行不挑：跳不回去的东西没有意义。
     * 一行只归一类，待办排在重点前面：要做的事比要记住的话更急。
     */
    fun items(markdown: String): List<Item> {
        if (markdown.isBlank()) return emptyList()
        val all = markdown.lines()
        val lines = parseLines(all)
        if (lines.isEmpty()) return emptyList()

        val todos = ArrayList<Item>()
        val highlights = ArrayList<Item>()
        // 候选词：词 -> 它出现了几次、第一次出现在哪儿
        val terms = LinkedHashMap<String, Term>()

        for (line in lines) {
            when {
                isTodo(line.body) -> todos.add(
                    Item(Kind.待办, line.body, line.startMs, line.endMs, todoWeight(line.body))
                )
                isHighlight(line.body) -> highlights.add(
                    Item(Kind.重点, line.body, line.startMs, line.endMs, highlightWeight(line.body))
                )
                // 其余的行才拿来摘关键词：待办和重点已经自成一条，不该再拆成词
                else -> collectTerms(line, terms)
            }
        }

        // 先把碎片筛掉再算权重：碎片的次数不该把真正的词压低
        val kept = ArrayList<Pair<String, Term>>()
        for ((text, term) in terms) {
            if (term.primary) {
                kept.add(text to term)
                continue
            }
            // 长句里截一次的片段多半是巧合，不是术语
            if (term.count < MIN_FRAGMENT_COUNT) continue
            // 碎片整个被一个完整的词包住时也不要：有「注意力机制」就够了
            if (coveredByPrimary(text, terms)) continue
            kept.add(text to term)
        }
        val maxCount = kept.maxOfOrNull { it.second.count } ?: 0

        val keywordItems = ArrayList<Item>()
        for ((text, term) in kept) {
            keywordItems.add(
                Item(
                    Kind.关键词,
                    text,
                    term.atMs,
                    term.endMs,
                    keywordWeight(term.count, maxCount, term.firstLine, all.size)
                )
            )
        }
        // 关键词按重要程度从高到低：出现多的在前
        keywordItems.sortByDescending { it.weight }

        // 同一件事只留一条：文字一样就是同一件事，留下最早出现的那次
        val seen = HashSet<String>()
        val out = ArrayList<Item>()
        for (item in keywordItems) if (seen.add(norm(item.text))) out.add(item)
        for (item in todos.sortedBy { it.atMs }) if (seen.add(norm(item.text))) out.add(item)
        for (item in highlights.sortedBy { it.atMs }) if (seen.add(norm(item.text))) out.add(item)
        return out
    }

    /** 只要关键词，按重要程度从高到低。 */
    fun keywords(markdown: String): List<Item> =
        items(markdown).filter { it.kind == Kind.关键词 }.sortedByDescending { it.weight }

    /** 只要待办，按笔记里的先后排：待办本来就是一条条做的事。 */
    fun todos(markdown: String): List<Item> =
        items(markdown).filter { it.kind == Kind.待办 }.sortedBy { it.atMs }

    /** 只要重点，按笔记里的先后排。 */
    fun highlights(markdown: String): List<Item> =
        items(markdown).filter { it.kind == Kind.重点 }.sortedBy { it.atMs }

    /**
     * 导出成 Markdown：分三段（关键词 / 待办 / 重点），每条带时刻，形如 `- 00:12 文字`。
     *
     * 空的段不写出来：没有待办就别留一个空标题。
     */
    fun export(items: List<Item>): String {
        if (items.isEmpty()) return ""
        val sb = StringBuilder()
        for (kind in KINDS) {
            val group = items.filter { it.kind == kind }
            if (group.isEmpty()) continue
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append("## ").append(kind.name).append('\n')
            for (item in group) {
                sb.append("- ").append(clock(item.atMs)).append(' ')
                    .append(oneLine(item.text)).append('\n')
            }
        }
        return sb.toString().trimEnd('\n')
    }

    /** 停用词表：虚词、代词、泛称，摘关键词时不要。 */
    fun stopWords(): Set<String> = STOP_WORDS

    // ---------- 内部：笔记怎么拆成一行一行 ----------

    /** 一行笔记：正文加上它对应的那段时间。 */
    private class Line(
        /** 正文：没有时间戳标签，也没有 markdown 记号。 */
        val body: String,
        /** 从哪一刻开始（毫秒）。 */
        val startMs: Long,
        /** 到哪一刻结束（毫秒）。 */
        val endMs: Long,
        /** 在原文里的行号。 */
        val index: Int,
    )

    /** 一个候选词，连同它是不是整段切出来的。 */
    private class Cand(
        /** 词本身。 */
        val text: String,
        /** 是不是整段切出来的：长句里截出来的碎片不算。 */
        val primary: Boolean,
    )

    /** 一个候选词：它出现了几次、第一次出现在哪儿。 */
    private class Term {
        /** 出现了几次。 */
        var count: Int = 0
        /** 第一次出现在第几行。 */
        var firstLine: Int = Int.MAX_VALUE
        /** 第一次出现的那一刻（毫秒）。 */
        var atMs: Long = Long.MAX_VALUE
        /** 那一刻到哪儿结束（毫秒）。 */
        var endMs: Long = 0L
        /** 是不是整段切出来的：长句里截出来的碎片不算。 */
        var primary: Boolean = false
    }

    /**
     * 把笔记拆成一行一行：只留带时间戳、有正文的那几行。
     *
     * 标题、分隔线、表格是排版不是内容；没有时间戳的行跳不回去，
     * 挑出来也没用。
     */
    private fun parseLines(all: List<String>): List<Line> {
        val out = ArrayList<Line>()
        for ((index, raw) in all.withIndex()) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            if (trimmed.startsWith("#")) continue
            if (trimmed.startsWith("---") || trimmed.startsWith("***")) continue
            if (TABLE_SEP.matches(trimmed)) continue
            val stamp = stampOf(raw) ?: continue
            val body = clean(raw)
            if (body.isEmpty()) continue
            out.add(Line(body, stamp.first, stamp.second, index))
        }
        return out
    }

    /**
     * 这一行的时间戳：取时间戳那个标签里的起止时刻。
     *
     * 只认时间戳标签：截图锚点自己也有 data-t0，认错了跳回去的地方就不对。
     */
    private fun stampOf(line: String): Pair<Long, Long>? {
        val tag = TS_TAG.find(line) ?: return null
        val t0 = T0.find(tag.value)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        val t1 = T1.find(tag.value)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        return t0 to t1
    }

    /** 去掉时间戳标签和排版记号，只留下话本身。 */
    private fun clean(line: String): String {
        var s = TS_SPAN.replace(line, "")
        s = SHOT_SPAN.replace(s, "")
        s = IMAGE.replace(s, "") // 图片没有字
        s = LINK.replace(s, "$1") // [文字](地址) 只留文字
        s = s.replace("**", "").replace("__", "")
        s = s.replace("\u0060", "")
        s = LIST_PREFIX.replace(s, "") // 行首的列表记号
        s = s.replace("*", "").replace("_", "")
        return s.trim()
    }

    // ---------- 内部：一行是哪一类 ----------

    /** 这一行是不是待办：话说的是「还没做的事」。 */
    private fun isTodo(body: String): Boolean = hasMark(body, TODO_MARKS)

    /** 这一行是不是重点：话说的是「讲重了的那句」。 */
    private fun isHighlight(body: String): Boolean = hasMark(body, HIGHLIGHT_MARKS)

    /**
     * 这一行里有没有这些词。
     *
     * 词被包在术语里就不算：「注意力机制」里的「注意」不是强调，
     * 「关键词提取」里的「关键」也不是——不然一提注意力就成重点了。
     */
    private fun hasMark(body: String, marks: List<String>): Boolean {
        for (mark in marks) {
            var from = 0
            while (from <= body.length) {
                val at = body.indexOf(mark, from)
                if (at < 0) break
                if (!insideTerm(body, at, mark)) return true
                from = at + mark.length
            }
        }
        return false
    }

    /** 这个词是不是被包在某个术语里。 */
    private fun insideTerm(body: String, at: Int, mark: String): Boolean {
        for (term in MARKER_EXCEPTIONS) {
            if (!term.contains(mark)) continue
            var from = 0
            while (from <= body.length) {
                val termAt = body.indexOf(term, from)
                if (termAt < 0) break
                if (at >= termAt && at + mark.length <= termAt + term.length) return true
                from = termAt + term.length
            }
        }
        return false
    }

    /**
     * 待办的权重：越急的事越该先看。
     *
     * 「务必」「一定要」这类词一出现，这条事就急起来；
     * 词越多越急，封顶 1。
     */
    private fun todoWeight(body: String): Double {
        var hits = 0
        for (word in URGENT_WORDS) if (body.contains(word)) hits++
        return (TODO_BASE + TODO_STEP * hits).coerceIn(0.0, 1.0)
    }

    /**
     * 重点的权重：讲得越重的话越该先看。
     *
     * 「重点」「结论」「因此」这类强调词一出现，这句就重起来。
     */
    private fun highlightWeight(body: String): Double {
        var hits = 0
        for (word in EMPHASIS_WORDS) if (body.contains(word)) hits++
        return (HIGHLIGHT_BASE + HIGHLIGHT_STEP * hits).coerceIn(0.0, 1.0)
    }

    // ---------- 内部：关键词怎么摘 ----------

    /**
     * 把这一行里的候选词收进统计表。
     *
     * 同一个词在一行里出现几次就记几次：出现次数是重要程度的主要来源。
     */
    private fun collectTerms(line: Line, terms: MutableMap<String, Term>) {
        for (cand in candidates(line.body)) {
            val term = terms.getOrPut(cand.text) { Term() }
            term.count += 1
            if (line.index < term.firstLine) term.firstLine = line.index
            if (line.startMs < term.atMs) {
                term.atMs = line.startMs
                term.endMs = line.endMs
            }
            if (cand.primary) term.primary = true
        }
    }

    /**
     * 这一行里可能有的词。
     *
     * 汉字连着写没有空格，规则只能靠分隔词猜哪儿断；
     * 字母数字的词（BERT、ResNet、0.01）本身就是词。
     */
    private fun candidates(body: String): List<Cand> {
        val out = ArrayList<Cand>()
        for (match in HAN.findAll(body)) {
            for (seg in splitHan(match.value)) {
                when {
                    seg.length in MIN_TERM_LEN..MAX_TERM_LEN -> {
                        // 整个词才是术语：「在长文本上」这种是半句话
                        if (badEdge(seg)) continue
                        out.add(Cand(seg, true))
                    }
                    seg.length > MAX_TERM_LEN -> {
                        // 太长说明它其实是几句话粘在一起：
                        // 里面只留够长的片段，太短的片段多半是动词和虚词
                        // 同一段里同一个片段只算一次：重叠的窗口会把次数灌水
                        val frags = LinkedHashSet<String>()
                        for (i in 0..seg.length - MIN_FRAGMENT_LEN) {
                            val maxLen = minOf(MAX_TERM_LEN, seg.length - i)
                            for (len in MIN_FRAGMENT_LEN..maxLen) {
                                val frag = seg.substring(i, i + len)
                                if (badEdge(frag)) continue
                                frags.add(frag)
                            }
                        }
                        for (frag in frags) out.add(Cand(frag, false))
                    }
                }
            }
        }
        for (match in ALNUM.findAll(body)) {
            val token = match.value
            if (token.length < MIN_ALNUM_LEN) continue
            // 纯数字太短的多半是序号、页码，不是术语
            if (token.all { it.isDigit() } && token.length < MIN_NUMBER_LEN && !token.contains('.')) continue
            out.add(Cand(token, true))
        }
        return out.filter { !isStop(it.text) }
    }

    /**
     * 把一段汉字切开：分隔词和分隔字就是词的边界。
     *
     * 「梯度下降是指沿负梯度方向更新参数的方法」切成
     * 「梯度下降」「沿负梯度方向更新参数」「方法」。
     */
    private fun splitHan(run: String): List<String> {
        // 「重要」「必要」这类词不许从中间切开，先用占位符护住
        var s = run
        val saved = ArrayList<String>()
        for (word in PROTECTED_WORDS) {
            if (!s.contains(word)) continue
            s = s.replace(word, PLACEHOLDERS[saved.size])
            saved.add(word)
        }
        for (word in SEPARATOR_WORDS) s = s.replace(word, " ")
        val sb = StringBuilder(s.length)
        for (c in s) {
            if (c in SEPARATOR_CHARS) sb.append(' ') else sb.append(c)
        }
        var out = sb.toString()
        for (i in saved.indices) out = out.replace(PLACEHOLDERS[i], saved[i])
        return out.split(' ').filter { it.isNotEmpty() }
    }

    /**
     * 这个词打头或者结尾的字是不是虚词。
     *
     * 「在长文本上」「能处理长文本」这种是半句话，不是术语。
     */
    private fun badEdge(text: String): Boolean =
        EDGE_CHARS.contains(text.first()) || EDGE_CHARS.contains(text.last())

    /** 这个碎片词是不是整个被某个完整的词包住了。 */
    private fun coveredByPrimary(text: String, terms: Map<String, Term>): Boolean {
        for ((other, term) in terms) {
            if (!term.primary) continue
            if (other.length > text.length && other.contains(text)) return true
        }
        return false
    }

    /**
     * 关键词的权重：出现次数为主，位置为辅。
     *
     * 次数算「次数 / 最多次数」，位置算「第一次出现在多靠前」；
     * 位置只占很小一份，所以出现次数多的词一定排在前面，
     * 位置只是给出现次数一样的词排个先后。
     */
    private fun keywordWeight(count: Int, maxCount: Int, firstLine: Int, totalLines: Int): Double {
        if (maxCount <= 0 || count <= 0) return 0.0
        val countNorm = count.toDouble() / maxCount.toDouble()
        val posNorm = if (totalLines <= 1) {
            1.0
        } else {
            (1.0 - firstLine.toDouble() / (totalLines - 1).toDouble()).coerceIn(0.0, 1.0)
        }
        val weight = countNorm * (COUNT_SHARE + POSITION_SHARE * posNorm)
        return weight.coerceIn(0.0, 1.0)
    }

    /** 这个词是不是停用词：虚词、代词，不该当关键词。 */
    private fun isStop(text: String): Boolean {
        if (STOP_WORDS.contains(text)) return true
        return STOP_WORDS.contains(text.lowercase(Locale.US))
    }

    /** 两段话是不是同一句话：去掉标点空格，不看大小写。 */
    private fun norm(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            if (c.isLetterOrDigit()) sb.append(c.lowercaseChar())
        }
        return sb.toString()
    }

    /** 压成一行：导出的清单不能一段一段。 */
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

    /** 毫秒写成 mm:ss：跟笔记里的时间戳一个写法，看的人不用换脑子。 */
    private fun clock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
    }

    // ---------- 常量 ----------
    // 常量就放在这个 object 里：Kotlin 不允许 object 里面再套 companion object

    /** 导出时三段的先后顺序。 */
    private val KINDS = listOf(Kind.关键词, Kind.待办, Kind.重点)

    /** 时间戳那个标签：<span class="ts" data-t0="..." data-t1="...">[00:12]</span> */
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

    private val TABLE_SEP = Regex("^\\|?[\\s:|-]+\\|?$")

    /** 汉字串。 */
    private val HAN = Regex("[\\u4e00-\\u9fff]+")

    /** 字母数字的词：BERT、ResNet、0.01。 */
    private val ALNUM = Regex("[A-Za-z][A-Za-z0-9]*|[0-9]+(?:\\.[0-9]+)*")

    /** 说「还没做」的话：判成待办。 */
    private val TODO_MARKS = listOf("要记得", "需要", "待办", "下次", "记得带", "务必", "一定要")

    /** 说「讲重了」的话：判成重点。 */
    private val HIGHLIGHT_MARKS = listOf("重点", "关键", "注意", "重要", "结论", "因此")

    /**
     * 这些术语里含着强调词，但它们本身是词，不是强调。
     *
     * 不把它们排除掉，一提「注意力机制」整行就成了重点。
     */
    private val MARKER_EXCEPTIONS = listOf(
        "注意力", "关键词", "关键帧", "关键路径", "关键点",
    )

    /** 让待办急起来的词：越多越急。 */
    private val URGENT_WORDS = listOf(
        "务必", "一定", "必须", "马上", "立刻", "赶紧", "尽快",
        "别忘", "不能忘", "待办", "todo", "截止", "要记得", "记得带",
    )

    /** 让重点更重的词：越多越重。 */
    private val EMPHASIS_WORDS = listOf(
        "重点", "关键", "注意", "重要", "结论", "因此", "核心", "尤其", "特别", "总结",
    )

    /**
     * 分隔词：这些词是词的边界，先切它们。
     *
     * 长的排前面：「也就是说」要先于「就是」被切掉。
     */
    private val SEPARATOR_WORDS: List<String> = listOf(
        "也就是说", "换句话说", "简单来说", "比如说", "指的是",
        "意思是", "是指", "叫做", "称为", "定义为",
        "我们", "你们", "他们", "她们", "这个", "那个", "这些", "那些",
        "什么", "怎么", "哪里", "为什么",
        "所以", "但是", "然后", "因此", "如果", "因为", "由于",
        "对于", "关于", "通过", "采用", "使用", "进行", "以及", "并且",
        "可以", "应该", "不能", "不会", "计算", "建模", "得到", "表示",
        "说明", "介绍", "讲解", "提到", "涉及", "包括", "分为", "等于",
        "大概", "大约", "例子", "比如", "例如", "首先", "其次", "最后",
        "就是", "不过", "只是", "还有", "而且", "一下", "一起",
        // 「注意」「关键」不能当分隔词：「注意力」「关键词」是术语，切开就毁了
        "一定", "务必", "记得", "下次", "重点", "结论",
    ).sortedByDescending { it.length }

    /** 分隔字：这些字单独出现，就是一个词的边界。 */
    private val SEPARATOR_CHARS: Set<Char> = setOf(
        '的', '了', '着', '过', '吗', '呢', '吧', '啊', '呀', '哦', '嗯', '们',
        '而', '但', '却', '就', '也', '都', '还', '很', '又', '再', '最', '更',
        '把', '被', '让', '使', '跟', '来', '去', '要',
    )

    /**
     * 不许从中间切开的词：它们本身就是完整的词。
     *
     * 「重要」被切成「重」和「要」就不成词了；
     * 「更新」被「更」切开就变成了「新参数」，更糟。
     */
    private val PROTECTED_WORDS = listOf(
        "重要", "必要", "主要", "要求", "需要", "必须", "只要", "想要", "要点", "要素",
        "更新", "更改", "更换", "更加", "最小", "最大", "最少", "最多", "最新", "最佳",
        "最优", "最终", "再次", "未来", "后来", "出来", "过程", "经过", "着重", "沿着",
        "成就", "还是", "很多",
    )

    /** 护词用的占位符：私用区的字符，不会被当成词。 */
    private val PLACEHOLDERS: List<String> = (0 until PROTECTED_WORDS.size).map { i ->
        String(charArrayOf('\uE100', (0xE101 + i).toChar()))
    }

    /**
     * 这些字打头或者结尾的多半不是词。
     *
     * 「在长文本上」「能处理长文本」是半句话，摘出来当关键词只是噪声。
     */
    private val EDGE_CHARS: Set<Char> = setOf(
        '的', '了', '着', '过', '是', '在', '和', '就', '都', '也', '很', '又', '还',
        '把', '被', '让', '使', '跟', '来', '去', '要', '能', '会', '想', '给', '对',
        '个', '们', '这', '那', '其', '不', '没', '再', '呢', '吗', '吧',
        '啊', '呀', '哦', '嗯', '什', '么', '怎', '样',
    )

    /** 停用词：虚词、代词、泛称，摘关键词时不要。 */
    private val STOP_WORDS: Set<String> = setOf(
        // 单字虚词
        "的", "了", "着", "过", "是", "在", "和", "就", "都", "也", "很", "又", "还",
        "把", "被", "让", "使", "跟", "来", "去", "要", "能", "会", "想", "给", "对",
        "与", "及", "或", "而", "但", "却", "从", "到", "个", "们", "这", "那", "其",
        "不", "没", "更", "最", "再", "为", "以", "于", "之", "者", "所", "将", "该",
        "此", "某", "每", "如", "果", "因", "呢", "吗", "吧", "啊", "呀", "哦", "嗯",
        "什", "么", "怎", "样", "中", "里", "上", "下",
        // 多字虚词、指示词
        "我们", "你们", "他们", "她们", "这个", "那个", "这些", "那些", "什么",
        "怎么", "哪里", "为什么", "就是", "所以", "但是", "然后", "因此", "如果",
        "因为", "由于", "对于", "关于", "通过", "采用", "使用", "进行", "以及",
        "并且", "可以", "需要", "应该", "必须", "不能", "不会", "一定", "务必",
        "记得", "下次", "重点", "关键", "注意", "重要", "结论", "也就是说",
        "换句话说", "指的是", "是指", "叫做", "称为", "定义为", "意思是",
        "首先", "其次", "最后", "比如", "例如", "一下", "一起", "东西", "地方",
        "时候", "方面", "问题", "情况", "方式", "办法", "内容", "部分", "一些",
        "一种", "这种", "那种", "之类", "等等", "方法", "过程", "作用",
        // 英文常见虚词、常用动词：英文笔记里它们同样不是术语
        "the", "a", "an", "and", "or", "but", "of", "to", "in", "is", "are",
        "was", "were", "be", "been", "for", "on", "at", "by", "with", "as",
        "that", "this", "these", "those", "it", "its", "we", "our", "they",
        "their", "he", "she", "you", "your", "not", "no", "so", "if", "then",
        "than", "from", "has", "have", "had", "will", "would", "can", "could",
        "should", "may", "might", "do", "does", "did", "use", "uses", "used",
        "using", "make", "makes", "made", "get", "gets", "take", "takes",
        "give", "gives", "also", "into", "over", "under", "more", "most",
        "less", "very", "such", "there", "here", "when", "where", "which",
        "what", "who", "how", "why", "all", "any", "each", "some", "other",
        "same", "both", "many", "much", "own", "too", "only", "just", "now",
        "one", "two", "three", "first", "second", "next", "last", "self",
    )

    /** 词至少这么长才算术语：一个字的多半是虚词。 */
    private const val MIN_TERM_LEN = 2

    /** 词最多这么长：再长就是半句话了。 */
    private const val MAX_TERM_LEN = 6

    /** 长句里截出来的碎片至少这么长：太短的多半是动词。 */
    private const val MIN_FRAGMENT_LEN = 3

    /** 碎片至少出现这么多次才算数：出现一次的是巧合。 */
    private const val MIN_FRAGMENT_COUNT = 2

    /** 字母数字的词至少这么长。 */
    private const val MIN_ALNUM_LEN = 2

    /** 纯数字至少这么长才算术语：两位数多是序号。 */
    private const val MIN_NUMBER_LEN = 3

    /** 次数在权重里占多少。 */
    private const val COUNT_SHARE = 0.9

    /** 位置在权重里占多少：只用来给次数一样的词排先后。 */
    private const val POSITION_SHARE = 0.1

    /** 待办的底分：有待办这件事本身就值得记一笔。 */
    private const val TODO_BASE = 0.5

    /** 每多一个紧迫词，待办加多少分。 */
    private const val TODO_STEP = 0.2

    /** 重点的底分。 */
    private const val HIGHLIGHT_BASE = 0.5

    /** 每多一个强调词，重点加多少分。 */
    private const val HIGHLIGHT_STEP = 0.15
}
