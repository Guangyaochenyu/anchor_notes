package com.anchornotes.app

/** 模型输出的清洗和把关：模型自由发挥（写说明、抄术语表、复读、越界补字）时把结果作废或裁掉。 */
internal object SynthText {

    private val PREFIXES = listOf(
        "校对后：", "校对后:", "校对：", "校对:", "修改后：", "修改后:", "原文：", "原文:",
        "标注后：", "标注后:", "结果：", "结果:",
    )

    /** 行首的编号或项目符号：模型偶尔会把转写文本排成清单。 */
    private val LINE_MARK = Regex("(?m)^\\s*(?:\\d+\\s*[.、)）]|[-*•#]+)\\s*")

    /** 出现这些字样，说明模型没在处理文本，而是在写说明或者把提示词里的标签抄了出来。 */
    private val EXPLAIN_MARKS = listOf(
        "（注", "(注", "术语参考", "术语：", "术语:", "根据您", "根据你",
        "已修正", "已进行", "供参考", "校对说明", "以上是",
    )

    /** 术语表是一串用顿号隔开的词：输出里出现这种挨着的组合，说明模型把它抄了进来。 */
    private val TERM_JOINS = listOf("、", "，", ",", " ", "；", ";")

    /** 原文里没有的术语最多查这么多条，两两比对太费。 */
    private const val MAX_EXTRA_TERMS = 30

    /** 结果长度和原文差太多，说明模型开始自由发挥，不能用。 */
    private const val MIN_RATIO = 0.5f
    private const val MAX_RATIO = 2.2f

    /** 标点和 LaTeX 会让结果比原文长一点，留几个字的余量。 */
    private const val RATIO_SLACK = 8

    /** 参考里的词落在这一块范围里才算补进来的术语：允许比原文长出这么多（原文漏字）。 */
    private const val SPAN_SLACK = 4

    /** 开头重复的至少这么多个字才裁。 */
    private const val MIN_REPEAT = 6

    /** 开头重复的字最多在前多少个字里找。 */
    private const val HEAD_SCAN = 40

    /** 原文开头这么多字里有这截字，就算真的又说了一遍。 */
    private const val RAW_HEAD_SCAN = 12

    /** 裁掉重复之后至少还要剩这么多个字，否则整个输出都作废。 */
    private const val MIN_REST = 4

    /** 前面写过的字原样重复这么多个字以上才算复读：术语、常见短语不算。 */
    private const val MIN_RUN = 16

    /** 往前看多少个字。 */
    private const val RECENT_SCAN = 96

    private val LATEX_COMMAND = Regex("\\\\[a-zA-Z]+")

    /** 模型输出里偶尔会带标签、前缀、引号或清单排版，去掉。 */
    fun clean(text: String, raw: String = ""): String {
        var out = text.trim()
        val junk = junkIndex(out, raw)
        if (junk >= 0) out = out.substring(0, junk).trim()
        for (prefix in PREFIXES) {
            if (out.startsWith(prefix)) {
                out = out.removePrefix(prefix).trim()
                break
            }
        }
        out = joinLines(LINE_MARK.replace(out, "")).trim()
        if (out.length >= 2) {
            val first = out.first()
            val last = out.last()
            if ((first == '"' && last == '"') || (first == '“' && last == '”')) {
                out = out.substring(1, out.length - 1).trim()
            }
        }
        return out
    }

    /** 模型输出里说明、标签开始的位置；没有就返回 -1。原文里本来就有这个字样时不算。 */
    fun junkIndex(text: String, raw: String = ""): Int {
        var best = -1
        for (mark in EXPLAIN_MARKS) {
            if (raw.contains(mark)) continue
            val index = text.indexOf(mark)
            if (index >= 0 && (best < 0 || index < best)) best = index
        }
        return best
    }

    /**
     * 模型这次输出能不能用。[text] 是清洗后的输出，[raw] 是送进去的原文，[terms] 是这次附上的术语，
     * [references] 是同一段音频其它几路的参考文本。
     * 复读、把术语表抄进输出没法救，返回原因；正常输出返回 null。
     * 相关性要同时对着原文和各路参考看：英文被听成汉字时，原文是乱码、结果跟着参考走。
     */
    fun reject(
        text: String,
        raw: String = "",
        terms: List<String> = emptyList(),
        references: List<String> = emptyList(),
        /** 这一块之前已经写出来的字：输出里把它原样又写了一遍就算复读。 */
        recent: String = "",
    ): String? {
        if (text.isBlank()) return "没有输出"
        if (!repetitive(raw) && repetitive(text)) return "复读"
        if (repeatsRecent(text, raw, recent)) return "复读"
        if (unrelated(text, raw, references)) return "和原文对不上"
        if (stuffedTerms(text, raw, terms, references)) return "把术语表抄进了输出"
        return null
    }

    /**
     * 结果能不能用：空输出、或者长度和哪一路都对不上，说明模型没在处理这一段。
     * 原文和任何一条参考只要有一路对得上就算：离线把英文听成几个汉字时，原文比结果短得多。
     */
    fun plausible(raw: String, opt: String, references: List<String> = emptyList()): Boolean {
        if (opt.isBlank()) return false
        if (raw.isNotEmpty() && fits(raw, opt)) return true
        return references.any { it.isNotBlank() && fits(it, opt) }
    }

    /**
     * 模型越界补进来的字裁掉。这一块是按字数硬切的，模型常把后面（或前面）那一块的字补进来：
     * 结果比原文长，多出来的结尾接得上后面的原文（"分两部"补成"分两部分。"、"这名"补成"这名还有"），
     * 或者干脆是自己往后编的半个词（"这名"补成"这名还"）。
     * 接得上包括开头对开头，也包括多写一个字再接上（"还有"接"有中止可赛"）。
     * 多出来的部分只要不是纯标点、接不上邻块的原文、参考里也没有，就整个裁掉；
     * 纯标点（句末的句号）和参考里原样有的词（路径1 漏掉的术语）留着。
     * 这一块前后都没有原文时不动；裁完比原文还短也不裁。
     */
    fun trimOverreach(
        raw: String,
        text: String,
        before: String,
        after: String,
        references: List<String> = emptyList(),
        /** 和上一块重叠的那一段原文：模型把它的字提前写进这一块也算越界。 */
        beforeOverlap: String = "",
        /** 和下一块重叠的那一段原文：模型把它的字提前写进这一块也算越界。 */
        afterOverlap: String = "",
    ): String {
        if (text.length <= raw.length) return text
        val spans = TextDiff.diff(raw, text)
        // 开头：还没对上原文任何字的新增
        var head = 0
        while (head < spans.size && spans[head].op == DiffOp.INSERT) head++
        // 结尾：最后一个保留之后的新增；末尾是替换（删一个补一个）时不算越界
        var end = spans.size
        while (end > 0 && spans[end - 1].op == DiffOp.INSERT) end--
        if (head >= end) return text
        val extraHead = pick(spans, 0, head, DiffOp.INSERT)
        val extraTail =
            if (spans[end - 1].op == DiffOp.DELETE) "" else pick(spans, end, spans.size, DiffOp.INSERT)
        val cutHead = extraHead.isNotEmpty() &&
            (overreached(extraHead, before, references, raw.length, false) ||
                overreached(extraHead, beforeOverlap, references, raw.length, false, onlyJoined = true))
        val cutTail = extraTail.isNotEmpty() &&
            (overreached(extraTail, after, references, raw.length, true) ||
                overreached(extraTail, afterOverlap, references, raw.length, true, onlyJoined = true))
        if (!cutHead && !cutTail) return text
        val from = if (cutHead) extraHead.length else 0
        val to = if (cutTail) text.length - extraTail.length else text.length
        val trimmed = text.substring(from, to)
        return if (trimmed.length >= raw.length) trimmed else text
    }

    /**
     * 多出来的这截是不是越界。[neighbor] 是这一块后面（[atTail] 为 true）或前面的原文，[span] 是这一块原文的长度：
     * 纯标点不算；接得上邻块原文的是把邻块的字写进来了；
     * 参考里原样有的词是补进来的术语——只有落在这一块自己范围里的才算，落到范围外的是把后面（前面）那一块的字写进来了；
     * 其余的是模型自己编的。
     */
    private fun overreached(
        extra: String,
        neighbor: String,
        references: List<String>,
        span: Int,
        atTail: Boolean,
        /** 只认「接得上」：和邻块重叠的那一段用这个，免得把正常的补字也当成越界。 */
        onlyJoined: Boolean = false,
    ): Boolean {
        if (neighbor.isEmpty()) return false
        val added = content(extra)
        if (added.isEmpty()) return false
        val joined = if (atTail) commonPrefix(added, neighbor) else commonSuffix(added, neighbor)
        if (joined > 0) return true
        // 多写一个字再接上邻块（"还有"接"有中止可赛"）：邻块的字照样重复了
        if (overlap(added, neighbor, atTail) > 0) return true
        if (onlyJoined) return false
        val limit = span + maxOf(SPAN_SLACK, span / 2)
        return !(added.length >= 2 && references.any { reference ->
            val at = content(reference).indexOf(added)
            at >= 0 && at + added.length <= limit
        })
    }

    /**
     * 模型把前面已经写过的字又写了一遍（参考对偏了，或者它自己把上一句补全了）：
     * 开头这一截和前面写出来的 [recent] 里某一截原样重复、而且这一块原文开头没有这截字，
     * 并且这截字是模型自己加的（原文里对不上），就把开头这一截裁掉。
     * 整个输出都是重复的，返回空串。
     */
    fun dropRepeatedHead(text: String, raw: String, recent: String): String {
        if (text.isEmpty() || recent.isEmpty()) return text
        val mine = content(text)
        val before = content(recent)
        if (mine.length < MIN_REPEAT || before.length < MIN_REPEAT) return text
        val head = mine.take(HEAD_SCAN)
        var matched = ""
        var end = 0
        for (len in minOf(before.length, head.length) downTo MIN_REPEAT) {
            val suffix = before.substring(before.length - len)
            val at = head.indexOf(suffix)
            if (at >= 0) {
                matched = suffix
                end = at + len
                break
            }
        }
        if (matched.isEmpty()) return text
        // 原文这一块开头就有这截字：是真的又说了一遍，不是模型补的
        if (content(raw).take(RAW_HEAD_SCAN).contains(matched)) return text
        val index = contentIndex(text)
        var cut = index[end - 1] + 1
        // 后面跟着的标点也带走；公式从 $ 开始留着
        while (cut < text.length && !text[cut].isLetterOrDigit() && text[cut] != '$') cut++
        // 要裁的这截得是模型自己加的：原文里就有这些字，说明它是照着这一块写的，不是从前面抄来的
        if (!invented(raw, text, cut)) return text
        val rest = text.substring(cut)
        return if (content(rest).length >= MIN_REST) rest else ""
    }

    /**
     * 输出开头 [cut] 个字是不是模型自己补进来的：对得上原文的字不到一半才算。
     * 原文里本来就有这些字（照着这一块写的），不能当重复裁掉。
     */
    private fun invented(raw: String, text: String, cut: Int): Boolean {
        var pos = 0
        var kept = 0
        var total = 0
        for (span in TextDiff.diff(raw, text)) {
            // 删除的片段只有原文有，不占输出的位置
            if (span.op == DiffOp.DELETE) continue
            if (pos >= cut) break
            val len = minOf(span.text.length, cut - pos)
            if (span.op == DiffOp.KEEP) kept += len
            total += len
            pos += span.text.length
        }
        return total == 0 || kept * 2 <= total
    }

    /** 和 [content] 一样只留字母、数字和汉字，另外记下每个字在原文里的位置。 */
    private fun contentIndex(text: String): IntArray {
        val out = ArrayList<Int>(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\') {
                var j = i + 1
                while (j < text.length && (text[j] in 'a'..'z' || text[j] in 'A'..'Z')) j++
                if (j > i + 1) {
                    i = j
                    continue
                }
            }
            if (c.isLetterOrDigit()) out.add(i)
            i++
        }
        return out.toIntArray()
    }

    private fun fits(raw: String, opt: String): Boolean {
        if (opt.length < raw.length * MIN_RATIO) return false
        return opt.length <= raw.length * MAX_RATIO + RATIO_SLACK
    }

    private fun pick(spans: List<DiffSpan>, from: Int, to: Int, op: DiffOp): String {
        val out = StringBuilder()
        for (i in from until to) if (spans[i].op == op) out.append(spans[i].text)
        return out.toString()
    }

    /**
     * 多出来的这截和邻块原文重叠了几个字。[atTail] 时拿它的结尾对邻块的开头，
     * 否则拿它的开头对邻块的结尾：模型多写了一个字、再把邻块的字带进来。
     */
    private fun overlap(added: String, neighbor: String, atTail: Boolean): Int {
        val limit = minOf(added.length, neighbor.length)
        var k = 0
        while (k < limit) {
            val mine = if (atTail) added[added.length - 1 - k] else added[k]
            val theirs = if (atTail) neighbor[k] else neighbor[neighbor.length - 1 - k]
            if (mine != theirs) break
            k++
        }
        return k
    }

    private fun commonPrefix(a: String, b: String): Int {
        val limit = minOf(a.length, b.length)
        var i = 0
        while (i < limit && a[i] == b[i]) i++
        return i
    }

    private fun commonSuffix(a: String, b: String): Int {
        val limit = minOf(a.length, b.length)
        var i = 0
        while (i < limit && a[a.length - 1 - i] == b[b.length - 1 - i]) i++
        return i
    }

    /** 同一段话反复出现：模型卡住时的典型症状。 */
    private fun repetitive(text: String): Boolean {
        val n = text.length
        if (n < 48) return false
        val maxPeriod = minOf(24, n / 2)
        for (period in 1..maxPeriod) {
            var run = 0
            var best = 0
            for (i in 0 until n - period) {
                if (text[i] == text[i + period]) {
                    run++
                    if (run > best) best = run
                } else {
                    run = 0
                }
            }
            if (best >= 48 && best >= period * 3) return true
        }
        return false
    }

    /**
     * 输出里有没有把前面写过的长句子原样又写了一遍（这一块原文里本来没有这截字）。
     * 块和块之间有重叠，模型看到上文之后容易把上一句再写一遍；[repetitive] 只认很长的周期重复，
     * 短句重复靠这一条。
     */
    private fun repeatsRecent(text: String, raw: String, recent: String): Boolean {
        if (text.isEmpty() || recent.isEmpty()) return false
        val mine = content(text)
        val before = content(recent)
        if (mine.length < MIN_RUN || before.length < MIN_RUN) return false
        val plain = content(raw)
        val top = minOf(before.length, mine.length, RECENT_SCAN)
        for (len in top downTo MIN_RUN) {
            val suffix = before.substring(before.length - len)
            if (!mine.contains(suffix)) continue
            // 原文里本来就有这截字：是真的又说了一遍，不算复读
            return !plain.contains(suffix)
        }
        return false
    }

    /**
     * 输出和原文、和每一条参考都没有共同的四字片段：模型没在处理这一段，多半是在背提示词里的示例。
     * 比较前先去掉标点、空格和 LaTeX 命令：模型加一个逗号、写一条公式命令就会打断四字片段。
     */
    private fun unrelated(text: String, raw: String, references: List<String>): Boolean {
        val a = content(text)
        if (a.length < 20) return false
        if (related(a, content(raw))) return false
        return references.none { related(a, content(it)) }
    }

    /** 两段文字是不是在讲同一件事：有一方太短（不到 20 字）时判断不了，算对得上。 */
    private fun related(a: String, b: String): Boolean {
        if (b.length < 20) return true
        val grams = HashSet<String>(b.length)
        for (i in 0..b.length - 4) grams.add(b.substring(i, i + 4))
        var hit = 0
        var total = 0
        for (i in 0..a.length - 4) {
            total++
            if (grams.contains(a.substring(i, i + 4))) hit++
        }
        return total == 0 || hit.toFloat() / total.toFloat() >= 0.15f
    }

    /** 只留字母、数字和汉字，LaTeX 命令名不算。别的类（按内容对齐参考）也用它。 */
    fun content(text: String): String {
        val stripped = LATEX_COMMAND.replace(text, "")
        val out = StringBuilder(stripped.length)
        for (c in stripped) if (c.isLetterOrDigit()) out.append(c)
        return out.toString()
    }

    /** 原文和各路参考里都没有的术语，输出里挨着出现了两个以上：模型把术语表整个抄了进来。 */
    private fun stuffedTerms(
        text: String,
        raw: String,
        terms: List<String>,
        references: List<String>,
    ): Boolean {
        if (terms.size < 2) return false
        val extra = ArrayList<String>()
        for (term in terms) {
            if (term.length < 2 || raw.contains(term) || !text.contains(term)) continue
            if (references.any { it.contains(term) }) continue
            extra.add(term)
            if (extra.size >= MAX_EXTRA_TERMS) break
        }
        if (extra.size < 2) return false
        for (a in extra) {
            for (b in extra) {
                if (a === b) continue
                for (join in TERM_JOINS) {
                    if (text.contains(a + join + b)) return true
                }
            }
        }
        return false
    }

    /** 转写文本是一整段：换行去掉，中文之间不补空格。 */
    private fun joinLines(text: String): String {
        val builder = StringBuilder(text.length)
        for (i in text.indices) {
            val c = text[i]
            if (c == '\r') continue
            if (c != '\n') {
                builder.append(c)
                continue
            }
            val before = builder.lastOrNull()
            val after = text.getOrNull(i + 1)
            if (before != null && after != null && isCjk(before) && isCjk(after)) continue
            builder.append(' ')
        }
        return builder.toString()
    }

    /** 汉字和中文标点：换行落在它们中间时直接接上，不补空格。 */
    private fun isCjk(c: Char): Boolean =
        c.code in 0x4E00..0x9FFF ||
            c.code in 0x3000..0x303F ||
            c.code in 0xFF00..0xFFEF ||
            c.code in 0x2000..0x206F
}
