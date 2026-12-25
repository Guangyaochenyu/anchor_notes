package com.anchornotes.app

/**
 * AI 托管：到点了自动干活。
 *
 * 为什么要有这一块：0.4.5 之前的拾痕全靠人手动点——记完笔记得点「整理」，
 * 想复习得点「复习」，手机崩了或者卸载了，笔记也就没了。
 * 托管做三件事：
 * 一、到点自动存一份快照，笔记不会因为手机出事就没了；
 * 二、笔记攒到一定量自动整理出章节、要点、闪卡；
 * 三、卡到复习的时候自动提醒，不用自己记得去翻。
 *
 * 这一份是纯逻辑：不碰安卓的类，也不联网。
 * 「什么时候该干活」「这一轮该干什么活」「整理出来的东西长什么样」都在这儿，
 * 机器上就能跑测试；真正存盘、调模型、弹通知由 MainActivity 按这里排好的步骤去做。
 *
 * 三个设计取舍，说明白免得以后有人踩：
 * 一、什么时候该跑由间隔说了算，但间隔 <= 0 一律当作「不托管」：
 *    用户要是关了自动托管，传进来 0 就该真的什么都不做，不能当「每分钟都跑」。
 * 二、手机时间会被改：nowMs 比 lastRunAt 还小的时候不是「间隔超大」，是「不知道过了多久」，
 *    这时候不跑。跑错了的后果是拿着坏时间戳去覆盖快照。
 * 三、快照永远排在最后：整理要调模型，可能失败；
 *    快照排在前面一旦整理失败，这轮的整理就白做了，先存一份总不亏。
 */
object AutoTidy {

    /** 托管会干的活儿。 */
    // 中文名放在 label 上、不叫 name：Enum 自带一个 name，同名编译不过（VideoKinds 里踩过）
    enum class Action(val label: String) {
        /** 存一份快照：把现在的笔记原样存下来。 */
        快照("快照"),

        /** 整理笔记：分章节、抽要点、造闪卡。 */
        整理("整理"),

        /** 该复习了：把到期的卡片列出来。 */
        复习("复习"),

        /**
         * 导出：把整理好的笔记导出去。
         *
         * 托管本身不会去导出：导出要用户自己选格式和去处，
         * 放着这个值只是让界面上的「活儿」用同一套说法。
         */
        导出("导出"),
    }

    /** 这一节课现在的情况。 */
    class NoteStats(
        /** 正文有多长（字）。 */
        val textLength: Int,
        /** 正文分成了几段（带时间戳的段落数）。 */
        val segments: Int,
        /** 已经有几张自测卡。 */
        val quizCards: Int,
        /** 有几张卡该复习了。 */
        val dueCards: Int,
        /** 距上一次整理过了多少分钟。 */
        val minutesSinceTidy: Int,
    )

    /** 一次托管要做的事。 */
    class Step(val action: Action, val reason: String)

    /**
     * 到点了没有：距上次跑够间隔了才算数。
     *
     * 间隔 <= 0 视为「不托管」，一律返回 false：
     * 用户关了自动托管，传进来的就是 0，这时候绝不能当成「每分钟都跑一次」。
     *
     * nowMs 比 lastRunAt 还小（手机时间被改回去了）也返回 false：
     * 这时候算出来的「过了多久」是负数，负数看着像「间隔超大」，
     * 可实际上根本不知道过了多久，拿它去覆盖快照只会把快照的时间戳写坏。
     */
    fun shouldRun(lastRunAt: Long, nowMs: Long, intervalMinutes: Int): Boolean {
        if (intervalMinutes <= 0) return false
        if (nowMs < lastRunAt) return false
        val elapsed = nowMs - lastRunAt
        return elapsed >= intervalMinutes.toLong() * 60_000L
    }

    /**
     * 下一轮该干什么：没活干返回 null。
     *
     * 顺序不能换，三条规则依次判断，先命中的先做：
     * 一、有到期的卡就先复习：欠着的东西比新整理的东西急，
     *     背书错过了就白背了。
     * 二、正文长到一定程度、而且离上次整理够久了才整理：
     *     刚整理过又整理一遍是白费模型。
     * 三、正文有内容却一张卡都没有：光有笔记没法复习，
     *     这种必须补上，哪怕刚整理过。
     * 都不命中就是没什么好干的，返回 null，托管这一轮歇着。
     */
    fun nextAction(stats: NoteStats): Action? {
        if (stats.dueCards > 0) return Action.复习
        if (stats.textLength >= TIDY_TEXT_LEN && stats.minutesSinceTidy >= TIDY_MIN_GAP_MIN) {
            return Action.整理
        }
        if (stats.segments > 0 && stats.quizCards == 0) return Action.整理
        return null
    }

    /**
     * 这一轮要做的事，按顺序列好；没活干返回空列表。
     *
     * 快照永远排在最后：整理要调模型，可能失败；
     * 快照排在前面一旦整理失败，这轮的整理就白做了，先存一份总不亏。
     * 反过来，快照排最后即使快照失败，前面整理出来的东西也已经落进盘里了。
     */
    fun planFor(stats: NoteStats): List<Step> {
        val action = nextAction(stats) ?: return emptyList()
        val out = ArrayList<Step>()
        out.add(Step(action, reasonOf(action, stats)))
        out.add(Step(Action.快照, SNAPSHOT_REASON))
        return out
    }

    /**
     * 自动整理：把正文分成几段，段首当小标题。
     *
     * 返回的每一段形如「小标题: 正文」。
     *
     * 规则：
     * 一、按空行分段：空行是作者自己分的节，跟着他分最准。
     * 二、每段第一行当小标题，标题里的 markdown 记号（#、-、**）去掉。
     * 三、剩下的行是正文，压成一行跟在标题后面。
     *
     * 边界：整段只有一行时（作者只写了个小标题）就只返回这个标题，
     * 后面没有正文就不硬凑一个空冒号——「标题: 」看着像坏了。
     */
    fun tidy(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val out = ArrayList<String>()
        var index = 0
        for (block in text.split(PARAGRAPH)) {
            val lines = ArrayList<String>()
            for (raw in block.lines()) {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) continue
                lines.add(trimmed)
            }
            if (lines.isEmpty()) continue
            index++
            val heading = headingText(lines[0])
            val body = StringBuilder()
            for (i in 1 until lines.size) {
                if (body.isNotEmpty()) body.append(' ')
                body.append(LIST_MARK.replace(lines[i], ""))
            }
            if (heading.isEmpty()) {
                // 段首是分隔线之类、整理不出标题的：拿段序号顶上，别让这一段消失
                out.add("第 " + index + " 段: " + body.toString())
                continue
            }
            if (body.isEmpty()) {
                out.add(heading)
                continue
            }
            out.add(heading + ": " + body.toString())
        }
        return out
    }

    /**
     * 从正文里抽要点：每行一条，短的不要。
     *
     * 含「重点」「要点」「注意」「记住」「作业」「考试」这些词的行排在前面：
     * 作者自己写了「重点」「作业」，那一行八成就是要考的东西。
     * 其余的行按原来的先后补在后面。
     *
     * 每行裁到 40 字、最多 10 条：要点清单是给人扫一眼的，
     * 太长看不清，太多也扫不完。
     * 重复的只留一条：同一句话抄两遍也还是一件事。
     */
    fun keyPointsOf(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val strong = ArrayList<String>()
        val weak = ArrayList<String>()
        val seen = HashSet<String>()
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            // 太短的多半是「好的」「嗯」这种应答，不是要点
            if (line.length < MIN_POINT_LEN) continue
            val clipped = clip(line, MAX_POINT_LEN)
            if (!seen.add(clipped)) continue
            if (POINT_MARKS.any { clipped.contains(it) }) {
                strong.add(clipped)
            } else {
                weak.add(clipped)
            }
        }
        val out = ArrayList<String>()
        for (item in strong) {
            if (out.size >= MAX_POINTS) break
            out.add(item)
        }
        for (item in weak) {
            if (out.size >= MAX_POINTS) break
            out.add(item)
        }
        return out
    }

    /**
     * 造闪卡：一句正文配一句挖空。
     *
     * 取正文里的一句话当正面，反面挖掉第一个关键词。
     * 正面是整句（裁到 60 字），反面把关键词换成「____」。
     *
     * 几句是这么挑的：
     * 一、按句号、问号、感叹号、分号和换行断句，一句一卡。
     * 二、太短的句子不选（少于 8 个字）：「好的」「嗯」这种挖了也没东西可挖。
     * 三、关键词优先认英文和数字组成的词（BERT、ResNet-50），
     *     没有就认句子里第一段够长够短的汉字（「梯度下降」这种）。
     *
     * 切词是规则法的天花板：认错了就把那句跳过，总比造一张答非所问的卡强。
     */
    fun makeCards(text: String, maxCards: Int): List<Pair<String, String>> {
        if (maxCards <= 0) return emptyList()
        if (text.isBlank()) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        for (sentence in sentencesOf(text)) {
            if (out.size >= maxCards) break
            if (sentence.length < MIN_CARD_LEN) continue
            val keyword = firstKeyword(sentence) ?: continue
            val front = clip(sentence, MAX_CARD_LEN)
            val back = clip(sentence.replaceFirst(keyword, BLANK), MAX_CARD_LEN)
            // 挖空了跟没挖一样，这张卡没意义：不要
            if (front == back) continue
            out.add(front to back)
        }
        return out
    }

    // ---------- 内部：这一轮为什么干这个活 ----------

    /** 干这个活的理由：给界面显示用，顺带在日志里查得出托管为什么动的手。 */
    private fun reasonOf(action: Action, stats: NoteStats): String = when (action) {
        Action.复习 -> "有 " + stats.dueCards + " 张卡该复习了"
        Action.整理 -> {
            if (stats.textLength >= TIDY_TEXT_LEN && stats.minutesSinceTidy >= TIDY_MIN_GAP_MIN) {
                "正文已经 " + stats.textLength + " 字，离上次整理够久了"
            } else {
                "正文有 " + stats.segments + " 段内容，还没造出自测卡"
            }
        }
        Action.快照 -> SNAPSHOT_REASON
        Action.导出 -> "把整理好的笔记导出去"
    }

    // ---------- 内部：段首怎么变成小标题 ----------

    /** 一行变标题：去掉行首的 markdown 记号和序号，去掉粗体标记。 */
    private fun headingText(line: String): String {
        var s = line.trim()
        // 先去掉行首记号：## 、- 、> 这些
        s = s.trimStart('#', '>', '-', '*', '+', ' ')
        // 再去掉序号：1. 、2) 、3、
        s = NUMBER_PREFIX.replace(s, "")
        // 最后去掉粗体标记
        s = s.replace("**", "").replace("__", "").trim()
        return s
    }

    // ---------- 内部：句子和关键词 ----------

    /** 把正文断成一句话一句的。 */
    private fun sentencesOf(text: String): List<String> {
        val out = ArrayList<String>()
        for (piece in text.split(SENTENCE_SPLIT)) {
            val s = piece.trim()
            if (s.isEmpty()) continue
            out.add(s)
        }
        return out
    }

    /**
     * 这句话里的第一个关键词：挖的就是它。
     *
     * 先认英文和数字组成的词（BERT、ResNet-50）：这种词天生就是术语。
     * 没有就认汉字：按分隔字切开，取第一段长度合适的。
     */
    private fun firstKeyword(sentence: String): String? {
        for (match in TERM.findAll(sentence)) {
            if (match.value.length >= MIN_TERM_LEN) return match.value
        }
        for (run in HAN.findAll(sentence)) {
            for (piece in splitHan(run.value)) {
                if (piece.length in MIN_KEYWORD_LEN..MAX_KEYWORD_LEN) return piece
            }
        }
        return null
    }

    /**
     * 把一段汉字按分隔字切开。
     *
     * 分隔字是虚词和连接词：它们两边是各自独立的词。
     * 「梯度下降是指沿负梯度方向更新参数的方法」在「是」处断开，
     * 第一段「梯度下降」就是关键词。
     */
    private fun splitHan(run: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (c in run) {
            if (c in SEPARATOR_CHARS) {
                if (sb.isNotEmpty()) {
                    out.add(sb.toString())
                    sb.setLength(0)
                }
            } else {
                sb.append(c)
            }
        }
        if (sb.isNotEmpty()) out.add(sb.toString())
        return out
    }

    // ---------- 内部：裁剪 ----------

    /** 裁到这么长为止。 */
    private fun clip(text: String, limit: Int): String =
        if (text.length > limit) text.substring(0, limit) else text

    // ---------- 常量 ----------
    // 常量就放在这个 object 里：Kotlin 不允许 object 里面再套 companion object

    /** 正文长到这个字数才值得整理。 */
    const val TIDY_TEXT_LEN = 800

    /** 离上次整理至少隔这么久才整理：刚整理完别又整理。 */
    const val TIDY_MIN_GAP_MIN = 30

    /** 要点每条最多这么长。 */
    const val MAX_POINT_LEN = 40

    /** 要点最多这么几条。 */
    const val MAX_POINTS = 10

    /** 太短的行不当要点。 */
    const val MIN_POINT_LEN = 4

    /** 一张卡的正面最多这么长。 */
    const val MAX_CARD_LEN = 60

    /** 短于这么多个字的句子不造卡。 */
    const val MIN_CARD_LEN = 8

    /** 关键词最短这么长：一个字的多半是虚词。 */
    const val MIN_KEYWORD_LEN = 3

    /** 关键词最长这么长：再长就是半句话了。 */
    const val MAX_KEYWORD_LEN = 6

    /** 英文词的最小长度：一个字母多半是变量。 */
    const val MIN_TERM_LEN = 2

    /** 挖空的地方：四个下划线。 */
    const val BLANK = "____"

    /** 快照的理由文案。 */
    const val SNAPSHOT_REASON = "把现在的笔记原样存一份，整理失败也不亏"

    /** 段与段之间的空行：一个空行就是一段。 */
    private val PARAGRAPH = Regex("\\n\\s*\\n")

    /** 断句的地方：句号、问号、感叹号、分号、换行。 */
    private val SENTENCE_SPLIT = Regex("[。！？!?；;\n]+")

    /** 行首的列表记号：正文里去掉它，正文才读得下去。 */
    private val LIST_MARK = Regex("^[-*+]\\s+")

    /** 行首的序号：1. 2) 3、 */
    private val NUMBER_PREFIX = Regex("^\\d+[.)、]\\s*")

    /** 字母数字的词：BERT、ResNet-50、16GB。 */
    private val TERM = Regex("[A-Za-z][A-Za-z0-9]*(?:[-._][A-Za-z0-9]+)*")

    /** 汉字串。 */
    private val HAN = Regex("[\\u4e00-\\u9fff]+")

    /** 像要点的词：含这些词的行排前面。 */
    private val POINT_MARKS = listOf("重点", "要点", "注意", "记住", "作业", "考试")

    /**
     * 分隔字：虚词和连接词，两边是各自独立的词。
     *
     * 只收几乎总是虚词的字：「要」「会」「是」这类。
     * 方位词、代词、动词一个字都不收：
     * 「下」在「梯度下降」里，「中」在「注意力机制」里，
     * 把它们当分隔字会把好好的术语切碎（切碎的碎片长度不够，
     * 关键词就找不到了）。宁可少切，也不要切坏词。
     */
    private val SEPARATOR_CHARS: Set<Char> = setOf(
        '的', '了', '着', '过', '是', '在', '和', '与', '就', '都', '很', '又', '还',
        '再', '把', '被', '让', '使', '跟', '给', '对', '为', '以', '于', '之', '者',
        '所', '将', '该', '此', '每', '如', '果', '因', '而', '但', '却', '也',
        '要', '会', '能', '可', '不', '没', '更', '最', '从', '到', '个', '们', '这',
        '那', '其', '等', '或', '即',
    )
}
