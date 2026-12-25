package com.anchornotes.app

/**
 * 口语书面化：把转写出来的口语稿改成读得下去的书面语。
 *
 * 转写出来的是「人话」，不是「文章」：一堆「嗯、那个、就是说」，
 * 重复的字，还有一整段没有标点。这些不影响内容，却很影响回头看。
 *
 * 这一版只做三件事，都是文字上的事，不联网、不碰模型：
 * 一、删掉口头禅；
 * 二、压掉重复的字；
 * 三、给长句补上句号。
 *
 * 时间戳标签原样留着：那是「点一下跳回那一刻」的命根子，动了笔记就废了。
 */
object SpokenPolish {

    /** 时间戳标签：认出来是为了把它从正文里摘出来，单独处理。 */
    private val TS_SPAN = Regex("<span[^>]*class=\"ts\"[^>]*>.*?</span>")

    /**
     * 一定要删的口头禅：这些字本身不带意思，删了不影响意思。
     *
     * 只收「删了不会改意思」的。像「我觉得」「大概」「可能」这种虽然也是口头禅，
     * 但它带着说话人的态度，删了意思就变了，不在这里头。
     */
    val SAFE_FILLERS = listOf(
        "你知道吗",
        "怎么说呢",
        "就是说",
        "然后呢",
        "对吧",
        "嗯哼",
        "嗯",
        "呃",
        "哦",
        "诶",
    )

    /**
     * 可能是在指东西的词：默认留着，用户点头了才删。
     *
     * 「这个方案」里的「这个」是指那个方案，删了就变成「方案」，意思变了；
     * 所以这类词不当成口头禅，要删得由用户自己决定。
     */
    val PRONOUN_FILLERS = listOf(
        "这个",
        "那个",
        "那么",
        "这样",
    )

    /**
     * 会重复的字词：同一个词紧挨着说两遍，听着像卡壳。
 *
     * 按长度从长到短排：先认「我们我们」，再认「我我」；
     * 反过来的话「我们我们」会先被拆成「我我们」。
     */
    private val DUP_WORDS = listOf(
        "我们", "你们", "他们", "觉得", "一个", "一点", "非常", "真的",
        "我", "你", "他", "她", "它", "这", "那", "是", "的", "了", "不",
        "很", "就", "都", "也", "在", "和", "跟", "把", "被", "会", "能",
        "要", "说", "看", "想", "个",
    ).sortedByDescending { it.length }

    /** 紧挨着重复的同一个词：正则一次吃掉连续的那几个。 */
    private val DUP_RE = Regex("(" + DUP_WORDS.joinToString("|") + ")\\1+")

    /** 句末标点：行里已经有这些，就别再给它加句号了。 */
    private val SENT_END = Regex("[。！？!?…]$")

    /** 逗号、顿号：长句断在逗号后面比硬切好看。 */
    private val SOFT_BREAK = Regex("[，,、]")

    /** 中文标点：它们前后不该有空格。 */
    private val CJK_PUNCT = listOf("，", "。", "！", "？", "；", "：", "、", "）", "】", "」", "』", "》")

    /** 连着的一片空白。 */
    private val SPACES = Regex("[ \\t\\u3000]+")

    /** 删过口头禅以后留下的空标点。 */
    private val DUP_PUNCT = Regex("([，、；：])\\1+")

    /** 行首的逗号顿号：删掉口头禅后常剩下这么个逗号。 */
    private val LEAD_PUNCT = Regex("^[，、；：]")

    /**
     * 一次改完一整篇。
     *
     * 按行来：每一行是转写出来的一段，单独处理，时间戳标签不动。
     */
    fun polish(text: String, removePronouns: Boolean = false, maxChars: Int = 40): String {
        val out = ArrayList<String>()
        for (line in text.split('\n')) {
            out.add(polishLine(line, removePronouns, maxChars))
        }
        return out.joinToString("\n")
    }

    /**
     * 改一行：时间戳标签摘出来单独放回去，标签里面的内容一个字不动。
     */
    fun polishLine(line: String, removePronouns: Boolean = false, maxChars: Int = 40): String {
        val mark = TS_SPAN.find(line)
        if (mark == null) return tidyBody(line, removePronouns, maxChars)
        val body = line.substring(0, mark.range.first)
        val tag = mark.value
        val out = tidyBody(body, removePronouns, maxChars)
        if (out.isBlank()) return tag
        return out + " " + tag
    }

    /** 正文那一段：删口头禅、压重复、补句号、收拾空白。 */
    private fun tidyBody(body: String, removePronouns: Boolean, maxChars: Int): String {
        var s = body
        s = stripFillers(s, removePronouns)
        s = dedupe(s)
        s = punctuate(s, maxChars)
        s = squeeze(s)
        // 删口头禅常常在行首留下一个逗号：删完「嗯，那个方法」剩下「，那个方法」
        s = LEAD_PUNCT.replace(s, "")
        return s.trim()
    }

    /**
     * 删口头禅。
 *
     * 「那个」「这个」这类可能指着东西的词，只有明确点头才删。
     */
    fun stripFillers(text: String, removePronouns: Boolean = false): String {
        var s = text
        val words = ArrayList(SAFE_FILLERS)
        if (removePronouns) words.addAll(PRONOUN_FILLERS)
        // 长的先删：先认「你知道吗」，再认「嗯」
        for (word in words.sortedByDescending { it.length }) {
            s = s.replace(word, "")
        }
        s = DUP_PUNCT.replace(s) { it.groupValues[1] }
        return s
    }

    /** 压掉紧挨着重复的词：「我我觉得」变回「我觉得」。 */
    fun dedupe(text: String): String = DUP_RE.replace(text) { it.groupValues[1] }

    /**
     * 给没标点的长句补句号。
     *
     * 已有标号的行不动；标题、表格、图片、引用行也不动——那些不是句子。
     * 一句话太长就切开，切口尽量落在逗号后面。
     */
    fun punctuate(text: String, maxChars: Int = 40): String {
        val out = ArrayList<String>()
        for (line in text.split('\n')) {
            out.add(punctuateLine(line, maxChars))
        }
        return out.joinToString("\n")
    }

    /** 一行的标点。 */
    private fun punctuateLine(line: String, maxChars: Int): String {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return line
        // 标题、列表、表格、引用不是句子，不动
        if (trimmed.startsWith("#") || trimmed.startsWith("|") || trimmed.startsWith(">")) return line
        if (trimmed.startsWith("- ") || trimmed.startsWith("* ") || trimmed.startsWith("+")) return line
        // 图片和链接：中间有地址，动了会坏
        if (trimmed.contains("](")) return line
        // 已经有句末标点了
        if (SENT_END.containsMatchIn(trimmed)) return line
        val limit = if (maxChars <= 0) 40 else maxChars
        val pieces = ArrayList<String>()
        var buf = StringBuilder()
        for (ch in trimmed) {
            buf.append(ch)
            if (buf.length >= limit) {
                val cut = cutAt(buf.toString())
                pieces.add(buf.substring(0, cut))
                buf = StringBuilder(buf.substring(cut))
            }
        }
        if (buf.isNotEmpty()) pieces.add(buf.toString())
        val out = StringBuilder()
        for (piece in pieces) {
            val p = piece.trim()
            if (p.isEmpty()) continue
            out.append(p)
            if (!SENT_END.containsMatchIn(p)) out.append('。')
        }
        if (out.isEmpty()) return line
        return out.toString()
    }

    /** 切口：优先落在逗号后面，最多往回找十二个字。 */
    private fun cutAt(s: String): Int {
        val from = maxOf(0, s.length - 12)
        for (i in s.length - 1 downTo from) {
            if (SOFT_BREAK.containsMatchIn(s[i].toString())) return i + 1
        }
        return s.length
    }

    /** 收拾空白：连续空格压成一格，中文标点前后不留空格。 */
    fun squeeze(text: String): String {
        var s = SPACES.replace(text, " ")
        for (p in CJK_PUNCT) {
            s = s.replace(" " + p, p)
            s = s.replace(p + " ", p)
        }
        return s
    }

    /**
     * 改之前先看看会改成什么样：删了几个口头禅、压了几处重复、补了几个句号。
     */
    class Stats(
        /** 删掉的口头禅个数。 */
        val fillersRemoved: Int,
        /** 压掉的重复字数。 */
        val duplicatesRemoved: Int,
        /** 补上的句号个数。 */
        val punctuationAdded: Int,
    ) {
        /** 一句话说明这次改了什么。 */
        fun summary(): String {
            val sb = StringBuilder()
            if (fillersRemoved > 0) sb.append("删了 ").append(fillersRemoved).append(" 个口头禅")
            if (duplicatesRemoved > 0) {
                if (sb.isNotEmpty()) sb.append("，")
                sb.append("压掉 ").append(duplicatesRemoved).append(" 字重复")
            }
            if (punctuationAdded > 0) {
                if (sb.isNotEmpty()) sb.append("，")
                sb.append("补了 ").append(punctuationAdded).append(" 个句号")
            }
            if (sb.isEmpty()) return "没改出东西来"
            return sb.toString()
        }
    }

    /** 改之前先算一算。 */
    fun analyze(text: String, removePronouns: Boolean = false, maxChars: Int = 40): Stats {
        val afterFill = stripFillers(text, removePronouns)
        val afterDup = dedupe(afterFill)
        val afterPunct = punctuate(afterDup, maxChars)
        return Stats(
            fillersRemoved = countFillers(text, removePronouns),
            duplicatesRemoved = afterFill.length - afterDup.length,
            punctuationAdded = afterPunct.count { it == '。' } - afterDup.count { it == '。' },
        )
    }

    /** 原文里有几个口头禅。 */
    private fun countFillers(text: String, removePronouns: Boolean): Int {
        val words = ArrayList(SAFE_FILLERS)
        if (removePronouns) words.addAll(PRONOUN_FILLERS)
        var n = 0
        for (word in words.sortedByDescending { it.length }) {
            n += Regex(Regex.escape(word)).findAll(text).count()
        }
        return n
    }
}
