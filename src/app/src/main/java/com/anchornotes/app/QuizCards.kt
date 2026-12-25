package com.anchornotes.app

import java.util.Locale
import kotlin.math.abs

/**
 * 主动回忆：把笔记变成问答卡，答错能跳回视频的那一刻。
 *
 * 复习只读笔记是「再看一遍」，看过的东西留不住；
 * 主动回忆是「先自己答，再看答案」，答不上来的时候反而记得牢。
 * 所以这里把笔记拆成问答：每个关键点配一张卡，卡上带着它来自视频的哪一刻，
 * 答错了就跳回那一刻去听原话——这是这一版最主要的东西。
 *
 * 抽卡按规则做，不调用模型：笔记已经写好了，规则认得出的就是定义、公式、要点，
 * 认不出来的当作回顾。调模型抽卡慢、贵，还不稳定；
 * 规则抽出来的卡每次都一样（同一份笔记同一个 id），存的复习进度才对得上。
 */
object QuizCards {

    /** 一张问答卡。 */
    class Card(
        /** 这张卡的记号：同一份笔记每次生成都是它。 */
        val id: String,
        /** 问什么。 */
        val question: String,
        /** 答什么。 */
        val answer: String,
        /** 答错的时候跳回视频的哪一刻（毫秒）。 */
        val atMs: Long,
        /** 那一刻到哪儿结束（毫秒）。 */
        val endMs: Long,
        /** 卡的类型：定义 / 公式 / 要点 / 回顾。 */
        val kind: String,
    )

    /** 一道选择题。 */
    class Quiz(
        /** 这道题问的是哪张卡。 */
        val card: Card,
        /** 选项：头一个是这张卡的答案，后头是干扰项。 */
        val options: List<String>,
    )

    /**
     * 从带时间戳的笔记里抽卡。
     *
     * 没有时间戳的行不抽：跳不回去的卡没有意义，
     * 答错了也只能干看着。
     */
    fun cards(markdown: String): List<Card> {
        if (markdown.isBlank()) return emptyList()
        val out = ArrayList<Card>()
        for (line in markdown.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            // 标题、分隔线、表格的分隔行是排版，不是内容
            if (trimmed.startsWith("#")) continue
            if (trimmed.startsWith("---") || trimmed.startsWith("***")) continue
            if (TABLE_SEP.matches(trimmed)) continue
            val stamp = stampOf(line) ?: continue
            val body = clean(line)
            if (body.isEmpty()) continue
            val kind = kindOf(trimmed, body)
            val question = when (kind) {
                KIND_DEFINE -> defineQuestion(body)
                KIND_FORMULA -> formulaQuestion(body)
                KIND_POINT -> pointQuestion(body)
                else -> reviewQuestion(body)
            }
            out += Card(idOf(question, stamp.first), question, body, stamp.first, stamp.second, kind)
        }
        return out
    }

    /**
     * 给每张卡配干扰项，做成选择题。
     *
     * 干扰项取同一份笔记里别的卡的答案，挨得近的先取：
     * 同一段视频里的话本来就长得像，选起来才有迷惑性。
     *
     * 正确答案放在头一个；界面要打乱顺序的话自己打乱。
     */
    fun quiz(cards: List<Card>): List<Quiz> {
        val out = ArrayList<Quiz>()
        for (card in cards) {
            val near = cards
                .filter { it.id != card.id }
                .sortedBy { abs(it.atMs - card.atMs) }
            val options = ArrayList<String>()
            options += card.answer
            for (other in near) {
                if (options.size >= MAX_OPTIONS) break
                // 干扰项不能跟正确答案一样：一样就没有干扰了
                if (options.any { sameText(it, other.answer) }) continue
                options += other.answer
            }
            // 只剩一张卡、没别的答案可当干扰项时：也得给一个能选错的
            if (options.size < MIN_OPTIONS) options += FALLBACK_OPTION
            out += Quiz(card, options)
        }
        return out
    }

    /**
     * 判分：宽松一点，能答到点上就算对。
     *
     * 复习的人手打，常常只写一个词。卡住他只会让人不想继续，
     * 所以大小写、空格、标点都不算，答案里的关键词出现就算对。
     */
    fun isCorrect(card: Card, answer: String): Boolean {
        val want = normalize(card.answer)
        val got = normalize(answer)
        if (want.isEmpty() || got.isEmpty()) return false
        // 作答里带着答案：答长了也算对
        if (got.contains(want)) return true
        for (key in keywords(card.answer)) {
            val k = normalize(key)
            if (k.length >= 2 && got.contains(k)) return true
        }
        return false
    }

    /**
     * 答错的卡：这几张就是「跳回那一刻」的清单。
     *
     * 没作答的卡不在里面：没答说明还没轮到它，
     * 一股脑全算答错会把清单淹掉。
     */
    fun wrongOf(cards: List<Card>, answers: Map<String, String>): List<Card> {
        val out = ArrayList<Card>()
        for (card in cards) {
            val given = answers[card.id] ?: continue
            if (isCorrect(card, given)) continue
            out += card
        }
        return out
    }

    /**
     * 导出成问答表：能直接贴进别的软件里背。
     */
    fun export(cards: List<Card>): String {
        val sb = StringBuilder()
        for (card in cards) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append("- **Q**: ").append(oneLine(card.question)).append('\n')
            sb.append("  - A: ").append(oneLine(card.answer))
            sb.append("  [").append(clock(card.atMs)).append(']')
        }
        return sb.toString()
    }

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

    /** 数字：2024、3.14 这种。 */
    private val NUMBER = Regex("[0-9]+(?:\\.[0-9]+)*")

    /** 中文：连着的一段汉字。 */
    private val CHINESE = Regex("[\\u4e00-\\u9fff]+")

    /** 定义的说法：认到这些词就当它是在下定义。 */
    private val DEFINE_MARKS = listOf("是指", "定义为", "叫做", "即")

    /** 这些字打头说明主语没认出来：是代词，不是主语。 */
    private val PRONOUNS = setOf("这", "那", "它", "他", "她", "此", "该", "其", "我", "你")

    private val COLONS = charArrayOf('：', ':')

    /** 尾巴上这些是标点，主语后面带着它们算多余。 */
    private val TRAIL = charArrayOf(
        '，', ',', '、', '；', ';', '：', ':', '。', '.',
        '！', '!', '？', '?', '（', '(', '【', '[', ' ', '\t',
    )

    /** 这些字之后算断句，主题取断句之前那半句。 */
    private val HEAD_BREAKS = charArrayOf('，', ',', '。', '；', ';', '、', '：', ':', '！', '!', '？', '?', ' ')

    /** 句号一类的收尾。 */
    private val SENTENCE_END = charArrayOf('。', '！', '!', '？', '?')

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

    /** 这一行是哪一类的卡。 */
    private fun kindOf(raw: String, body: String): String {
        if (definitionSubject(body) != null) return KIND_DEFINE
        if (body.contains("=") && (body.contains("公式") || body.contains("等于"))) return KIND_FORMULA
        if (isListItem(raw) && body.length <= MAX_POINT_LEN) return KIND_POINT
        return KIND_REVIEW
    }

    /** 是不是列表项。 */
    private fun isListItem(raw: String): Boolean =
        raw.startsWith("- ") || raw.startsWith("* ") || raw.startsWith("+ ")

    /**
     * 定义的主语：定义词前面的那半句。
     *
     * 认不到主语就当它不是定义：「即时」「即位」里的「即」也是这个字，
     * 拿它当定义词，主语是空的，这种行宁可归成别的类型。
     */
    private fun definitionSubject(body: String): String? {
        var best: String? = null
        var bestAt = Int.MAX_VALUE
        for (mark in DEFINE_MARKS) {
            val at = body.indexOf(mark)
            if (at < 0 || at >= bestAt) continue
            val subject = tidySubject(body.substring(0, at))
            if (subject.isEmpty() || PRONOUNS.contains(subject)) continue
            best = subject
            bestAt = at
        }
        return best
    }

    /** 把主语收拾干净：小标题取冒号后面那半句，尾巴上的标点去掉。 */
    private fun tidySubject(raw: String): String {
        var s = raw.trim()
        val colon = s.lastIndexOfAny(COLONS)
        if (colon >= 0 && colon < s.length - 1) s = s.substring(colon + 1)
        return s.trim().trimEnd(*TRAIL).trim()
    }

    /** 公式的主语：等号前面那半句。 */
    private fun formulaSubject(body: String): String? {
        val eq = body.indexOf('=')
        if (eq < 0) return null
        var s = body.substring(0, eq).trim()
        // "加速度公式：a = ..." 取的是小标题那一半，不是变量名
        val colon = s.indexOfAny(COLONS, 1)
        if (colon > 0) s = s.substring(0, colon).trim()
        s = s.trimEnd(*TRAIL).trim()
        return if (s.isEmpty()) null else s
    }

    /** 主题：这一条讲的是哪件事。 */
    private fun topicOf(body: String): String {
        val colon = body.indexOfAny(COLONS, 1)
        var topic = ""
        if (colon > 0) topic = body.substring(0, colon).trim()
        if (topic.isEmpty() || topic.length > MAX_TOPIC_LEN) topic = head(body, MAX_TOPIC_LEN)
        return topic
    }

    /** 开头那几个字：主语认不出来时拿它顶。 */
    private fun head(body: String, limit: Int): String {
        val cut = body.indexOfAny(HEAD_BREAKS, 1)
        val piece = if (cut > 0) body.substring(0, cut) else body
        return if (piece.length > limit) piece.substring(0, limit) else piece
    }

    /** 定义卡的问题。 */
    private fun defineQuestion(body: String): String {
        val subject = definitionSubject(body) ?: head(body, DEFAULT_SUBJECT_LEN)
        return subject + " 是什么？"
    }

    /** 公式卡的问题。 */
    private fun formulaQuestion(body: String): String {
        val subject = formulaSubject(body) ?: head(body, DEFAULT_SUBJECT_LEN)
        return subject + " 的公式是什么？"
    }

    /** 要点卡的问题。 */
    private fun pointQuestion(body: String): String {
        return "笔记里关于 " + topicOf(body) + " 说了什么？"
    }

    /** 回顾卡的问题：正文的第一句。 */
    private fun reviewQuestion(body: String): String {
        val cut = body.indexOfAny(SENTENCE_END, 1)
        if (cut > 0 && cut < MAX_QUESTION_LEN) return body.substring(0, cut + 1)
        if (body.length <= MAX_QUESTION_LEN) return body
        return body.substring(0, MAX_QUESTION_LEN) + "…"
    }

    /** 答案里的关键词：数字和中文词。 */
    private fun keywords(answer: String): List<String> {
        val out = ArrayList<String>()
        for (match in NUMBER.findAll(answer)) {
            if (match.value.length >= 2) out += match.value
        }
        for (match in CHINESE.findAll(answer)) {
            val run = match.value
            if (run.length < 2) continue
            // 短句整句算一个词；长句拆成相邻两字，答到一处就认
            if (run.length <= MAX_KEYWORD) out += run
            for (i in 0 until run.length - 1) out += run.substring(i, i + 2)
        }
        return out
    }

    /** 只留下字和数字：大小写、空格、标点都不算。 */
    private fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        for (c in text) {
            if (c.isLetterOrDigit()) sb.append(c.lowercaseChar())
        }
        return sb.toString()
    }

    /** 两段话是不是同一句话。 */
    private fun sameText(a: String, b: String): Boolean = normalize(a) == normalize(b)

    /**
     * 卡的记号：问题文字加上起始时刻的短哈希。
     *
     * 用内容算，不用序号：笔记中间插一行，序号全变了，
     * 存下来的复习进度就对不上号。
     */
    private fun idOf(question: String, atMs: Long): String {
        val basis = question + "@" + atMs
        var h = FNV_OFFSET
        for (b in basis.toByteArray(Charsets.UTF_8)) {
            h = h xor (b.toLong() and 0xffL)
            h = (h * FNV_PRIME) and 0xffffffffL
        }
        return h.toString(16).padStart(8, '0')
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

    // 常量就放在这个 object 里：Kotlin 不允许 object 里面再套 companion object
    /** 定义卡。 */
        const val KIND_DEFINE = "定义"

        /** 公式卡。 */
        const val KIND_FORMULA = "公式"

        /** 要点卡。 */
        const val KIND_POINT = "要点"

        /** 回顾卡：兜底的类型。 */
        const val KIND_REVIEW = "回顾"

        /** 一道选择题几个选项：正确答案加三个干扰项。 */
        const val MAX_OPTIONS = 4

        /** 至少两个选项，不然没法选。 */
        const val MIN_OPTIONS = 2

        /** 没有别的答案可当干扰项时用这个。 */
        const val FALLBACK_OPTION = "以上都不对"

        /** 列表项太长就不当要点：太长的话什么都是重点。 */
        private const val MAX_POINT_LEN = 60

        /** 主题最多这么长：再长就看不明白在问什么。 */
        private const val MAX_TOPIC_LEN = 12

        /** 问题最多这么长。 */
        private const val MAX_QUESTION_LEN = 40

        /** 主语认不出来时取开头这么多字。 */
        private const val DEFAULT_SUBJECT_LEN = 12

        /** 关键词最长这么长：再长就拆成相邻两字。 */
        private const val MAX_KEYWORD = 6

        /** FNV-1a 的起始值：算 id 用的短哈希。 */
        private const val FNV_OFFSET = 0x811c9dc5L

        /** FNV-1a 的质数。 */
        private const val FNV_PRIME = 0x01000193L
}
