package com.anchornotes.app

import kotlin.math.ceil

/**
 * 播客稿：把一份笔记写成一集能听的播客脚本。
 *
 * 对标的是竞品里 Notelec 的「AI 播客」和通义听悟的「总结」那一档：
 * 一节课的笔记不是拿来读的，是拿来听的。这里做的事就是把一份笔记变成
 * 一集「老师讲、学生听」的口播稿——老师把重点讲一遍，学生复述或追问，
 * 一节课的重点就这么听完了。
 *
 * 全部用规则做，不调模型：跟抽问答卡、摘关键词一个口径，
 * 同一份笔记每次生成出来的稿子一模一样，存档、对比、重新生成才有意义。
 *
 * 这个文件只放纯逻辑：不碰 Android 的任何东西，也不联网。
 */
object PodcastScript {

    /** 播客里的一段：一句话加一点停顿。 */
    class Segment(
        /** 第几段，从 1 开始。 */
        val index: Int,
        /** 谁在说：老师 / 学生。 */
        val speaker: String,
        /** 说的话。 */
        val text: String,
        /** 说完停多久（毫秒）。 */
        val pauseMs: Long,
    )

    /** 老师：讲重点的那一方。 */
    const val TEACHER = "老师"

    /** 学生：复述、追问的那一方。 */
    const val STUDENT = "学生"

    /** 开场白之后停多久：让听众缓一下，知道正文要开始了。 */
    const val PAUSE_OPENING_MS = 800L

    /** 老师讲完停多久：给学生接话的时间，停久一点才像在对话。 */
    const val PAUSE_TEACHER_MS = 600L

    /** 学生讲完停多久：老师接着往下讲，停短一点，节奏才不拖。 */
    const val PAUSE_STUDENT_MS = 300L

    /** 结尾说完就停：这一集到此为止，后头没有下一集了。 */
    const val PAUSE_CLOSING_MS = 0L

    /** 切段时一段最多多少字：调用方不给就按这个来。 */
    const val DEFAULT_MAX_CHARS = 200

    /** 估时长时默认每分钟念多少字：中文播客大概这个速度。 */
    const val DEFAULT_CHARS_PER_MINUTE = 300

    /**
     * 学生说话的开头：轮着来，免得每句都是一个调子。
     *
     * 之所以加这一层：稿子要是老师一句、学生一句地念同一段文字，
     * 听起来像两个人在读课文；先来一句复述的引子，才像在讲。
     */
    val STUDENT_LEADINS = listOf("我复述一下，", "也就是说，", "换个说法，")

    // ---------- 正则 ----------
    // 都放在这个 object 里当私有常量：Kotlin 不允许 object 里面再套 companion object

    /** 时间戳标签的头：只有它出现，这一行才算讲过的东西。 */
    private val TS_TAG = Regex("<span[^>]*class=\"ts\"[^>]*>")

    /** 时间戳标签的整个外壳：拆掉之后里面只剩话。 */
    private val TS_SPAN = Regex("<span[^>]*class=\"ts\"[^>]*>.*?</span>")

    /** 截图锚点的外壳：里面是图，没有字可念。 */
    private val SHOT_SPAN = Regex("<span[^>]*class=\"shot\"[^>]*>.*?</span>")

    /** 剩下的 html 标签。 */
    private val HTML_TAG = Regex("<[^>]+>")

    /** 时间戳里那点时刻文字：标签没闭合时它会漏在外面。 */
    private val TIMESTAMP_TEXT = Regex("\\[\\d{1,2}:\\d{2}(?:-\\d{1,2}:\\d{2})?\\]")

    /** 图片：图没有话。 */
    private val IMAGE = Regex("!\\[[^\\]]*\\]\\([^)]*\\)")

    /** 链接：留字，去地址。 */
    private val LINK = Regex("\\[([^\\]]*)\\]\\([^)]*\\)")

    /** 列表符号。 */
    private val LIST_PREFIX = Regex("^(?:[-*+] |\\d+[.)] )")

    /** 引用符号。 */
    private val BLOCKQUOTE = Regex("^>\\s*")

    /** 表格的分隔行：排版，不是内容。 */
    private val TABLE_SEP = Regex("^\\|?[\\s:|-]+\\|?$")

    /** 行内代码：反引号不好写在源码里，用转义。 */
    private val CODE_SPAN = Regex("\u0060([^\u0060]+)\u0060")

    /** 连着的一片空白。 */
    private val WHITESPACE = Regex("\\s+")

    /**
     * 开场白。
     *
     * 标题为空时说「这节课」：没有标题的笔记也常见，
     * 硬留个空书名号，听着像出错了。
     */
    fun opening(title: String): String {
        val name = title.trim()
        val shown = if (name.isEmpty()) "这节课" else name
        return "欢迎收听《" + shown + "》这一节。我们用几分钟把这节课的重点过一遍。"
    }

    /** 结尾：说完这一集就完了，顺便提醒人回去看笔记。 */
    fun closing(): String = "好，这节课的重点就到这里。复习的时候记得回看笔记。"

    /**
     * 把一份笔记写成一集播客的稿子。
     *
     * 笔记是 Markdown：一行一条，可能带时间戳标签和 markdown 记号，
     * 这些都不该念出来——先剥掉，只留话本身。
     *
     * 没有时间戳的行不收：跟抽问答卡、摘关键词一个口径，
     * 只讲讲过的内容，不讲后来自己补上去的话。
     */
    fun scriptOf(note: String, title: String): List<Segment> {
        val out = ArrayList<Segment>()
        out.add(Segment(1, TEACHER, opening(title), PAUSE_OPENING_MS))
        var index = 2
        var turn = 0
        var studentCount = 0
        for (line in note.lines()) {
            val body = bodyOf(line) ?: continue
            // 轮流：老师讲重点，学生复述或追问
            val isStudent = turn % 2 == 1
            val text: String
            if (isStudent) {
                val lead = STUDENT_LEADINS[studentCount % STUDENT_LEADINS.size]
                studentCount++
                text = lead + body
            } else {
                text = body
            }
            val speaker = if (isStudent) STUDENT else TEACHER
            val pause = if (isStudent) PAUSE_STUDENT_MS else PAUSE_TEACHER_MS
            out.add(Segment(index, speaker, text, pause))
            index++
            turn++
        }
        out.add(Segment(index, TEACHER, closing(), PAUSE_CLOSING_MS))
        return out
    }

    /**
     * 给 TTS 切段：每段不超过 [maxChars] 个字。
     *
     * 先按句子断开（句号、问号、感叹号、换行），短句再拼到一块儿，
     * 拼到快超过上限才另起一段：TTS 一次请求有开销，
     * 一句话发一次太碎，几百字一次又太长。
     * 一句话本身太长，只能按上限硬切。
     *
     * 上限给 0 或者负数就按 [DEFAULT_MAX_CHARS] 来：切段总得有个上限，
     * 不然一段能长到把合成器噎住。
     */
    fun chunkForTts(text: String, maxChars: Int): List<String> {
        if (text.isBlank()) return emptyList()
        val limit = if (maxChars <= 0) DEFAULT_MAX_CHARS else maxChars
        val out = ArrayList<String>()
        val buf = StringBuilder()
        for (raw in sentences(text)) {
            val s = raw.trim()
            if (s.isEmpty()) continue
            if (s.length > limit) {
                // 攒着的先放出去：别跟这句挤在同一段里
                flush(buf, out)
                // 太长的句子只能硬切，念的人中间也该喘口气
                var i = 0
                while (i < s.length) {
                    val end = if (i + limit >= s.length) s.length else i + limit
                    out.add(s.substring(i, end))
                    i = end
                }
                continue
            }
            if (buf.isNotEmpty() && buf.length + s.length > limit) flush(buf, out)
            buf.append(s)
        }
        flush(buf, out)
        return out
    }

    /**
     * 这一集大概要念多久（秒）。
     *
     * 说话的时间按字数算，再把段落之间的停顿加上去；
     * 停顿不足一秒的按一秒算：宁可估长一点，也不要让人等半天还没完。
     */
    fun estimateSeconds(segments: List<Segment>, charsPerMinute: Int): Int {
        val rate = if (charsPerMinute <= 0) DEFAULT_CHARS_PER_MINUTE else charsPerMinute
        var chars = 0L
        var pause = 0L
        for (s in segments) {
            chars += s.text.length.toLong()
            pause += s.pauseMs
        }
        // 说话：字数除以每分钟字数，乘 60，向上取整
        val speaking = ceil(chars * 60.0 / rate.toDouble()).toLong()
        // 停顿：毫秒换算成秒，不够一秒的也算一秒
        val pausing = (pause + 999L) / 1000L
        val total = speaking + pausing
        return if (total < 1L) 1 else total.toInt()
    }

    /** 整集稿子拼成一段纯文本：给存档用。 */
    fun toPlainText(segments: List<Segment>): String {
        val sb = StringBuilder()
        for (s in segments) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append(s.speaker).append('：').append(s.text)
        }
        return sb.toString()
    }

    /**
     * 一行笔记里能念出来的话；这行不该收就返回 null。
     */
    private fun bodyOf(line: String): String? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null
        // 标题、分隔线是排版不是内容，念出来只会莫名其妙
        if (trimmed.startsWith("#")) return null
        if (trimmed.startsWith("---") || trimmed.startsWith("***")) return null
        if (TABLE_SEP.matches(trimmed)) return null
        // 没有时间戳的行不收
        if (!TS_TAG.containsMatchIn(trimmed)) return null
        val text = clean(trimmed)
        // 只有标签没有内容的行撑不起一段话
        if (text.isEmpty()) return null
        return text
    }

    /**
     * 一行笔记去掉时间戳标签、图片和 markdown 记号之后的话。
     *
     * 顺序有讲究：先把整块的外壳（截图锚点、时间戳）拆掉，
     * 再拆剩下的 html 标签；反过来会把标签拆碎，外壳就配不上了。
     */
    private fun clean(line: String): String {
        var s = line
        // 截图锚点整块去掉：里面是图，没有字可念
        s = SHOT_SPAN.replace(s, "")
        // 时间戳整块去掉：连里面 [00:12] 那几个字也不该念
        s = TS_SPAN.replace(s, "")
        // 标签没闭合的时候，时刻文字会漏在外面
        s = TIMESTAMP_TEXT.replace(s, "")
        // 剩下的 html 标签
        s = HTML_TAG.replace(s, "")
        // 图片：没有话
        s = IMAGE.replace(s, "")
        // 链接留字去地址
        s = LINK.replace(s, "\$1")
        // 行内代码留内容
        s = CODE_SPAN.replace(s, "\$1")
        // markdown 记号：粗体、斜体
        s = s.replace("**", "").replace("__", "").replace("*", "")
        // 行内公式的美元号、代码的反引号
        s = s.replace("\u0060", "").replace("\$", "")
        // 列表符号、引用符号
        s = LIST_PREFIX.replace(s, "")
        s = BLOCKQUOTE.replace(s, "")
        // 表格：一格一格念成顿开
        if (s.trim().startsWith("|")) {
            val cells = s.trim().trim('|').split('|').map { it.trim() }.filter { it.isNotEmpty() }
            s = cells.joinToString("，")
        }
        // 空白压成一格
        s = WHITESPACE.replace(s, " ").trim()
        return s
    }

    /**
     * 按句子断开：句号、问号、感叹号、换行都算断句的地方。
     *
     * 英文的句点不在里面：小数点（3.14）会被从句子里切开。
     */
    private fun sentences(text: String): List<String> {
        val out = ArrayList<String>()
        val buf = StringBuilder()
        for (ch in text) {
            buf.append(ch)
            if (ch == '。' || ch == '！' || ch == '？' || ch == '!' || ch == '?' || ch == '\n') {
                out.add(buf.toString())
                buf.setLength(0)
            }
        }
        if (buf.isNotEmpty()) out.add(buf.toString())
        return out
    }

    /** 把攒着的半段放出去；攒的是空白就算了。 */
    private fun flush(buf: StringBuilder, out: ArrayList<String>) {
        if (buf.isEmpty()) return
        val text = buf.toString().trim()
        buf.setLength(0)
        if (text.isNotEmpty()) out.add(text)
    }
}
