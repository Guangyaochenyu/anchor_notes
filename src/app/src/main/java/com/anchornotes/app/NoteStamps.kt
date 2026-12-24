package com.anchornotes.app

import java.util.Locale
import kotlin.math.abs

/**
 * 给笔记里的内容标上它来自视频的哪一刻。
 *
 * 模型写出来的笔记已经和课堂原话不一样了（它会合并、改写），所以标记是回头找回去的：
 * 拿笔记里的每一段去素材里找最像的那一块，找到哪一块，就用那一块的时间。
 *
 * 找法用相邻两个字：把两个字的组合在素材里出现的位置都记下来，
 * 笔记里的每个组合去投一票，位置一致的那些票属于同一处候选。
 * 再量一量每一处能原样连上多长，连得最长的那处就是答案。
 *
 * 一条笔记往往同时用到好几样素材：老师说的话、板书、画面上的字、截下来的图。
 * 每样素材各自带一个时间，合起来就是这一条笔记的来处。
 */
object NoteStamps {

    /** 打标的结果。 */
    class Result(
        /** 标好时间戳的笔记。 */
        val markdown: String,
        /** 每秒有多少条笔记用到了这一秒的素材。 */
        val density: IntArray,
    )

    /** 一处素材：它覆盖视频里的哪一段时间（毫秒）。 */
    private class Span(val t0: Long, val t1: Long)

    /** 一行标好的结果：这行字、它用到的素材、它在素材里的位置。 */
    private class Marked(val line: String, val spans: List<Span>, val offset: Int)

    private const val SPAN_CLOSE = "</span>"

    private val IMAGE = Regex("!\\[[^\\]]*\\]\\(([^)\\s]+)\\)")
    private val LIST_PREFIX = Regex("^(?:[-*+] |\\d+[.)] )")
    private val TABLE_SEP = Regex("^\\|?[\\s:|-]+\\|?$")

    /**
     * 给一份笔记标上时间。
     *
     * 标不出来的行原样留着：宁可没有时间，也不要安一个错的时间。
     *
     * 每秒的密度是这样算的：一秒从 0 起步，
     * 一条笔记用到了哪一秒的素材，那一秒就 +1。
     * 同一条笔记的素材落在同一秒上只算一次。
     */
    fun stamp(markdown: String, snap: NoteTimeline.Snapshot): Result {
        if (markdown.isBlank()) return Result(markdown, IntArray(0))
        val index = BigramIndex(snap.text)
        val counts = HashMap<Int, Int>()
        val out = StringBuilder()
        var hint = 0
        val lines = markdown.split("\n")
        for ((i, line) in lines.withIndex()) {
            if (i > 0) out.append("\n")
            val marked = markLine(line, snap, index, hint)
            out.append(marked.line)
            // 这一条用到的所有素材摊到秒上：同一秒只算一次
            val seconds = HashSet<Int>()
            for (span in marked.spans) {
                val a = (span.t0 / 1000).toInt()
                val b = (span.t1 / 1000).toInt()
                for (s in a..b) if (s >= 0) seconds += s
            }
            for (s in seconds) counts[s] = (counts[s] ?: 0) + 1
            hint = marked.offset
        }
        val last = counts.keys.maxOrNull() ?: -1
        val density = IntArray(last + 1)
        for ((s, c) in counts) density[s] = c
        return Result(out.toString(), density)
    }

    /** 标一行。 */
    private fun markLine(
        line: String,
        snap: NoteTimeline.Snapshot,
        index: BigramIndex,
        hint: Int,
    ): Marked {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return Marked(line, emptyList(), hint)
        // 标题是结构，分隔线和表格的分隔行也不是内容
        if (trimmed.startsWith("#")) return Marked(line, emptyList(), hint)
        if (trimmed.startsWith("---") || trimmed.startsWith("***")) return Marked(line, emptyList(), hint)
        if (TABLE_SEP.matches(trimmed)) return Marked(line, emptyList(), hint)
        // 图片按地址找：它来自哪一帧是确定的
        val image = IMAGE.find(trimmed)
        if (image != null) {
            val unit = snap.images[image.groupValues[1]]
            if (unit == null) return Marked(line, emptyList(), hint)
            val t = unit.startMs
            return Marked(append(line, t, t), listOf(Span(t, t)), hint)
        }
        val text = plain(trimmed)
        if (text.length < 2) return Marked(line, emptyList(), hint)
        val hits = index.matchAll(text, hint)
        if (hits.isEmpty()) return Marked(line, emptyList(), hint)
        val spans = ArrayList<Span>()
        for (hit in hits) {
            spans += Span(snap.timeAt(hit.first), snap.timeAt(hit.last))
        }
        // 行尾的标记用最像的那一处：宁可保守，也不要安错
        val best = spans[0]
        return Marked(append(line, best.t0, best.t1), spans, hits[0].first)
    }

    /** 在行尾补上时间标记。 */
    private fun append(line: String, t0: Long, t1: Long): String {
        // 时间戳带着起止时刻：页面靠它跳视频，也靠它跟着视频高亮
        val mark = "<span class=\"ts\" data-t0=\"" + t0 + "\" data-t1=\"" + t1 + "\">" +
            format(t0, t1) + SPAN_CLOSE
        val body = line.trimEnd()
        // 表格行：标记塞进最后一格，别把表格撑出一列来
        if (body.startsWith("|") && body.endsWith("|")) {
            return body.dropLast(1).trimEnd() + " " + mark + " |"
        }
        return body + " " + mark
    }

    /** 一个时间点写成一个时刻，一段时间写成一段。 */
    private fun format(t0: Long, t1: Long): String {
        val a = clock(t0)
        if (t1 - t0 < 1000) return "[$a]"
        return "[$a-${clock(t1)}]"
    }

    /** 毫秒换算成时分秒。 */
    private fun clock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
    }

    /** 把行里的排版符号去掉，只留下话本身。 */
    private fun plain(line: String): String {
        var s = line.trim()
        s = LIST_PREFIX.replace(s, "")
        s = s.replace("**", "").replace("__", "")
        s = s.replace("`", "").replace("*", "").replace("_", "")
        if (s.startsWith("|")) s = s.trim('|').replace("|", " ")
        return NoteTimeline.plain(s)
    }

    /**
     * 相邻两字的索引：找出 needle 在原文里最像的几处。
     *
     * 原文可能很长，但每个组合出现的位置是有限的，投票的量很小。
     */
    private class BigramIndex(val text: String) {

        /** 每个两字组合在原文里出现过的位置（升序）。 */
        private val grams = HashMap<String, IntArray>()

        init {
            val tmp = HashMap<String, ArrayList<Int>>()
            for (i in 0 until text.length - 1) {
                tmp.getOrPut(text.substring(i, i + 2)) { ArrayList() }.add(i)
            }
            for ((k, v) in tmp) grams[k] = v.toIntArray()
        }

        /** 这个两字组合在原文的 [pos] 处出现过吗。 */
        private fun at(bigram: String, pos: Int): Boolean {
            val arr = grams[bigram] ?: return false
            return arr.binarySearch(pos) >= 0
        }

        /**
         * 找出 needle 在原文里最像的几处。
         *
         * 模型写的笔记是改写过的，整行原样对上不容易。所以先投票：
         * 每个两字组合去原文里找它出现的位置，位置一致的那些票属于同一处候选。
         * 再看每一处候选能原样连上多长，连得最长的那处最像。
         */
        fun matchAll(needle: String, hint: Int): List<IntRange> {
            if (needle.length < 2) return emptyList()
            val votes = HashMap<Int, Int>()
            for (i in 0 until needle.length - 1) {
                val positions = grams[needle.substring(i, i + 2)] ?: continue
                for (p in positions) {
                    val offset = p - i
                    votes[offset] = (votes[offset] ?: 0) + 1
                }
            }
            if (votes.isEmpty()) return emptyList()
            val found = ArrayList<Pair<IntRange, Int>>()
            for (entry in votes) {
                val offset = entry.key
                if (entry.value < MIN_VOTES) continue
                val span = runAt(needle, offset) ?: continue
                // 对到原文外面去的不要：那不是它说的话
                if (span.first < 0 || span.last >= text.length) continue
                val len = span.last - span.first + 1
                // 短句要整句都对上才认；长句有五六个字原样出现就够了
                val need = if (needle.length <= SHORT_LINE) needle.length else MIN_RUN
                if (len < need) continue
                // 整行对上的最可信，其次是对上得长的，再次是离上一段近的
                var score = len * 10
                if (len >= needle.length) score += 10000
                if (abs(offset - hint) <= NEAR) score += 1
                found += span to score
            }
            found.sortByDescending { it.second }
            return found.take(MAX_MATCHES).map { it.first }
        }

        /**
         * 这个位置上能原样连上多长：返回原文里的位置区间。
         *
         * 连不上返回空。
         */
        private fun runAt(needle: String, offset: Int): IntRange? {
            val n = needle.length
            var bestFirst = -1
            var bestLen = 0
            var i = 0
            while (i < n - 1) {
                if (!at(needle.substring(i, i + 2), offset + i)) {
                    i++
                    continue
                }
                // 这一段连着的二字组合有多长
                var j = i
                while (j < n - 1 && at(needle.substring(j, j + 2), offset + j)) j++
                val len = j - i + 1
                if (len > bestLen) {
                    bestLen = len
                    bestFirst = i
                }
                i = j
            }
            if (bestFirst < 0) return null
            return (offset + bestFirst)..(offset + bestFirst + bestLen - 1)
        }

        companion object {
            /** 票数差不多时，离上一段这么近的位置算更近。 */
            const val NEAR = 400

            /** 至少要有这么多票才算一处候选。 */
            const val MIN_VOTES = 2

            /** 长句要原样对上这么多字才算数。 */
            const val MIN_RUN = 5

            /** 这么短的句子要整句对上。 */
            const val SHORT_LINE = 6

            /** 一条笔记最多认这么多处素材。 */
            const val MAX_MATCHES = 4
        }
    }
}
