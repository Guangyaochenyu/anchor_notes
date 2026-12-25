package com.anchornotes.app

import java.util.Locale

/**
 * 说话人分离：把一段逐字稿按「谁在说」分开。
 *
 * 对标的是通义听悟、钉钉闪记里的「发言人识别」：一份会议记录，
 * 每个人的话分开列出来，看的时候知道哪句是老师说的、哪句是同学问的。
 *
 * 这一版只用规则，不调模型也不做声纹：手机上跑不起声纹模型，
 * 硬凑一个出来，认错人比不分人更糟。所以把话说在前面——
 * 这里分出来的说话人是按停顿和话的长短推出来的「像」，不是真的认出了谁。
 *
 * 文件里不碰 Android 的任何东西：切分、编号、拼文本都能单独测。
 */
object Speakers {

    /** 一句话：什么时候谁说了什么。 */
    class Utterance(
        /** 这句话从哪一刻开始（毫秒）。 */
        val startMs: Long,
        /** 到哪一刻结束（毫秒）。 */
        val endMs: Long,
        /** 这句话说了什么。 */
        val text: String,
    )

    /** 一个发言人说的连续一段：同一个人连着说的话并成一段。 */
    class SpeakerTurn(
        /** 说话人编号：说话人 1、说话人 2…… */
        val speaker: String,
        /** 这一段从哪一刻开始（毫秒）。 */
        val startMs: Long,
        /** 到哪一刻结束（毫秒）。 */
        val endMs: Long,
        /** 这一段说了什么。 */
        val text: String,
    )

    /** 说话人编号的前缀。 */
    private const val SPEAKER_PREFIX = "说话人 "

    /** 两个句子中间空超过这么久，一定是换了人。 */
    const val DEFAULT_GAP_MS = 1200L

    /** 连续发言不足这么久，多半是别人插话。 */
    const val DEFAULT_MIN_TURN_MS = 4000L

    /** 时间戳标签里的起止时刻。 */
    private val STAMP = Regex("data-t0=\"(\\d+)\"[^>]*data-t1=\"(\\d+)\"")

    /** 时间戳和截图锚点的外壳：拆掉之后只剩话。 */
    private val TAG = Regex("<span class=\"(?:ts|shot)\"[^>]*>.*?</span>")

    /** 行首的列表记号。 */
    private val LIST_PREFIX = Regex("^(?:[-*+] |\\d+[.)] )")

    /**
     * 从时间线里取出逐字稿：每一段算一句话。
     *
     * 只取逐字稿：板书、画面上的字和图片不是人说的，
     * 混进来会把「谁在说」搅乱。空文本的段直接丢掉：
     * 识别偶尔会吐出一段空白，留着只是占位。
     */
    fun utterances(units: List<NoteTimeline.Unit>): List<Utterance> {
        val out = ArrayList<Utterance>()
        for (unit in units) {
            if (unit.kind != NoteTimeline.Kind.逐字稿) continue
            val text = unit.text.trim()
            if (text.isEmpty()) continue
            out.add(Utterance(unit.startMs, unit.endMs, text))
        }
        // 时间线的单元本来就是按时间长的，但排一次更保险：说话人分离看的是时间
        out.sortBy { it.startMs }
        return out
    }

    /**
     * 按说话人把逐字稿分开。
     *
     * 规则只有两条，都是从时间上看出来的：
     *
     * 一、两句中间空超过 [gapMs]：一定换了人。说话之前的那点沉默
     *    是最靠得住的信号——同一个人接着说，中间不会空那么久。
     *
     * 二、空得不多，但上一段话还没说够 [minTurnMs]、这一句又特别短：
     *    多半是别人插话，把它标成另一个人，后面的话再回到原来那个人。
     *    这里用的是「交替」：主说话人和插话的人轮流出现，一次只判一句，
     *    不会把整段话都拆成不同的人。
     *
     * 编号按出现的先后给：说话人 1、说话人 2……
     * 同一个人连着说的一段并成一段，不拆开。
     */
    fun diarize(
        utterances: List<Utterance>,
        gapMs: Long = DEFAULT_GAP_MS,
        minTurnMs: Long = DEFAULT_MIN_TURN_MS,
    ): List<SpeakerTurn> {
        if (utterances.isEmpty()) return emptyList()
        val sorted = utterances.sortedBy { it.startMs }
        val turns = ArrayList<SpeakerTurn>()
        var speakerCount = 0

        /** 新来一个说话人：编号按出现的先后往后排。 */
        fun newSpeaker(): String {
            speakerCount += 1
            return SPEAKER_PREFIX + speakerCount
        }

        // 当前正在攒的这一段
        var runSpeaker = newSpeaker()
        var runStart = sorted[0].startMs
        var runEnd = sorted[0].endMs
        val runText = StringBuilder(sorted[0].text)

        // 两个大停顿之间那一段的主说话人，和这一段里的插话者
        var mainSpeaker = runSpeaker
        var otherSpeaker: String? = null
        var mainStart = sorted[0].startMs
        var mainEnd = sorted[0].endMs

        // 上一句是谁说的、到哪一刻结束
        var prevSpeaker = runSpeaker
        var prevEnd = sorted[0].endMs

        /** 把攒好的这一段收进结果里。 */
        fun flush() {
            turns.add(SpeakerTurn(runSpeaker, runStart, runEnd, runText.toString()))
        }

        for (i in 1 until sorted.size) {
            val u = sorted[i]
            val gap = u.startMs - prevEnd
            if (gap > gapMs) {
                // 规则一：空得太久，一定换了人；新的一段从这个人开始
                flush()
                mainSpeaker = newSpeaker()
                otherSpeaker = null
                runSpeaker = mainSpeaker
                runStart = u.startMs
                runEnd = u.endMs
                runText.setLength(0)
                runText.append(u.text)
                mainStart = u.startMs
                mainEnd = u.endMs
            } else if (prevSpeaker == mainSpeaker &&
                (mainEnd - mainStart) < minTurnMs &&
                (u.endMs - u.startMs) < minTurnMs
            ) {
                // 规则二：主说话人还没说够长，这一句又短——当作别人插话
                flush()
                val other = otherSpeaker ?: newSpeaker().also { otherSpeaker = it }
                runSpeaker = other
                runStart = u.startMs
                runEnd = u.endMs
                runText.setLength(0)
                runText.append(u.text)
            } else if (prevSpeaker != mainSpeaker) {
                // 插话过去了，主说话人接着说
                flush()
                runSpeaker = mainSpeaker
                runStart = u.startMs
                runEnd = u.endMs
                runText.setLength(0)
                runText.append(u.text)
                mainEnd = maxOf(mainEnd, u.endMs)
            } else {
                // 同一个人接着说，并进当前这一段
                runEnd = maxOf(runEnd, u.endMs)
                appendText(runText, u.text)
                mainEnd = maxOf(mainEnd, u.endMs)
            }
            prevEnd = u.endMs
            prevSpeaker = runSpeaker
        }
        flush()
        return turns
    }

    /**
     * 备用入口：从带时间戳的笔记里直接解析出分好人的逐字稿。
     *
     * 笔记每行的末尾都带着时间戳（`<span class="ts" data-t0="..." data-t1="...">`），
     * 这里自己拆标签取时刻，不去动 NoteReplays：那边的拆法是给复习用的，
     * 两处口径不一样会互相影响。
     */
    fun turnsOf(
        markdown: String,
        gapMs: Long = DEFAULT_GAP_MS,
        minTurnMs: Long = DEFAULT_MIN_TURN_MS,
    ): List<SpeakerTurn> = diarize(utterancesOf(markdown), gapMs, minTurnMs)

    /** 从带时间戳的笔记里取出逐字稿的句子。 */
    private fun utterancesOf(markdown: String): List<Utterance> {
        if (markdown.isBlank()) return emptyList()
        val out = ArrayList<Utterance>()
        for (line in markdown.lines()) {
            val match = STAMP.find(line) ?: continue
            val t0 = match.groupValues[1].toLongOrNull() ?: continue
            val t1 = match.groupValues[2].toLongOrNull() ?: continue
            val text = cleanText(line)
            if (text.isEmpty()) continue
            out.add(Utterance(t0, maxOf(t0, t1), text))
        }
        return out
    }

    /** 一行笔记去掉时间戳标签和 markdown 记号之后的正文。 */
    private fun cleanText(line: String): String {
        var s = TAG.replace(line, "")
        s = LIST_PREFIX.replace(s, "")
        s = s.replace("**", "")
        return s.trim()
    }

    /**
     * 显示用的标签：形如「说话人 1 [00:12-00:45]」。
     */
    fun label(turn: SpeakerTurn): String =
        turn.speaker + " [" + clock(turn.startMs) + "-" + clock(turn.endMs) + "]"

    /**
     * 把分好人的逐字稿拼成一段能读的话：每人一段。
     */
    fun transcriptOf(turns: List<SpeakerTurn>): String =
        turns.joinToString("\n") { turn -> turn.speaker + "：" + turn.text }

    /**
     * 导出的 Markdown：每段一行，形如 `- **说话人 1** [00:12] 说的话`。
     */
    fun export(turns: List<SpeakerTurn>): String =
        turns.joinToString("\n") { turn ->
            "- **" + turn.speaker + "** [" + clock(turn.startMs) + "] " + turn.text
        }

    /** 两段话接在一起：上一句没有标点就补个逗号，有标点就直接接上。 */
    private fun appendText(sb: StringBuilder, text: String) {
        if (sb.isEmpty()) {
            sb.append(text)
            return
        }
        val tail = sb[sb.length - 1]
        if (tail in "，。、；：？！（）「」《》…—·.!?;,") {
            sb.append(text)
        } else {
            sb.append('，').append(text)
        }
    }

    /** 毫秒换算成 mm:ss：跟笔记里的时间戳一个写法，看的人不用换脑子。 */
    private fun clock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
    }
}
