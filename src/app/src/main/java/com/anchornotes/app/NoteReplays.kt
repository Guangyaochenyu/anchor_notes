package com.anchornotes.app

/**
 * 复习用的片段：笔记覆盖了视频的哪几段。
 *
 * 笔记每一行末尾都带着一个时间戳（打了标记的那份 Markdown 里是
 * `<span class="ts" data-t0="..." data-t1="...">`），这里把它们挑出来，
 * 排成一段一段：复习时只播这些段，中间没笔记的地方直接跳过去。
 *
 * 一条笔记只标了一个时刻时，它覆盖到哪里算到哪里：要么到它自己说的那段结束，
 * 要么到下一条笔记开始。
 */
object NoteReplays {

    /** 一段：视频里的哪一段时间。 */
    class Segment(
        /** 从这里开始。 */
        val startMs: Long,
        /** 到这里结束。 */
        val endMs: Long,
    )

    /** 打了标记的时间戳。 */
    private val STAMP = Regex("data-t0=\"(\\d+)\"[^>]*data-t1=\"(\\d+)\"")

    /**
     * 从笔记里取出片段，按时间排好。
     *
     * 同一时刻只留一段；单点的时间戳接到下一段起点，
     * 这样复习时不会在两段之间空出缝隙。
     */
    fun segments(markdown: String): List<Segment> {
        if (markdown.isBlank()) return emptyList()
        val raw = ArrayList<Pair<Long, Long>>()
        for (match in STAMP.findAll(markdown)) {
            val t0 = match.groupValues[1].toLongOrNull() ?: continue
            val t1 = match.groupValues[2].toLongOrNull() ?: continue
            raw += t0 to t1
        }
        if (raw.isEmpty()) return emptyList()
        raw.sortBy { it.first }
        val unique = ArrayList<Pair<Long, Long>>()
        for (pair in raw) {
            if (unique.isNotEmpty() && unique.last().first == pair.first) continue
            unique += pair
        }
        val out = ArrayList<Segment>()
        for (i in unique.indices) {
            val start = unique[i].first
            var end = unique[i].second
            if (end <= start) {
                // 只标了一个时刻：接到下一条笔记，或者按一段话的长度兜底
                end = if (i + 1 < unique.size) unique[i + 1].first else start + DEFAULT_SPAN_MS
            }
            out += Segment(start, end)
        }
        return out
    }

    /**
     * 看到 [ms] 这一刻，落在第几段。
     *
     * 按时间找，不按段号：笔记每更新一次，分段就可能变，
     * 段号对不上，「接着上次」就会指错地方。
     */
    fun segmentAt(segments: List<Segment>, ms: Long): Int {
        if (ms <= 0 || segments.isEmpty()) return 0
        var index = 0
        for (i in segments.indices) {
            if (segments[i].startMs <= ms) index = i
        }
        return index
    }

    /** 一个单点的时间戳默认按这么长算。 */
    private const val DEFAULT_SPAN_MS = 8_000L

    /** 一条笔记和它对应的那一刻。 */
    class Point(
        /** 笔记正文，不带时间戳。 */
        val text: String,
        /** 从这里开始。 */
        val startMs: Long,
        /** 到这里结束。 */
        val endMs: Long,
    )

    /** 时间戳那个标签：<span class="ts" data-t0="..." data-t1="...">[00:12]</span> */
    // 时间戳和截图锚点的外壳都要拆掉：里面的东西留着
    private val TAG = Regex("<span class=\"(?:ts|shot)\"[^>]*>(.*?)</span>")

    /**
     * 把笔记里的时间戳标签洗掉，留下人能看的文字。
     *
     * 应用里的笔记带着这个标签，点一下能跳到视频的对应位置；
     * 导出给别人时不能带着标签：微信、备忘录里会显示成一串代码。
     */
    fun plain(markdown: String): String = TAG.replace(markdown) { it.groupValues[1] }

    /**
     * 笔记和时刻的对照表：第几条笔记对应视频的哪一刻。
     *
     * 复习的时候对着这张表看，比在长长的笔记里翻要快。
     */
    fun timeline(markdown: String): List<Point> {
        val out = ArrayList<Point>()
        for (line in markdown.lines()) {
            val match = STAMP.find(line) ?: continue
            val t0 = match.groupValues[1].toLongOrNull() ?: continue
            val t1 = match.groupValues[2].toLongOrNull() ?: continue
            val text = cleanText(line)
            if (text.isBlank()) continue
            out += Point(text, t0, t1)
        }
        return out
    }

    /** 一行笔记去掉时间戳标签和 markdown 记号之后的正文。 */
    private fun cleanText(line: String): String =
        TAG.replace(line, "")
            .replace("**", "")
            .trim()
            .trimStart('-', '*', ' ')
            .trim()

    /**
     * 这个地址是笔记里的时间戳吗：是就返回那一刻的毫秒。
     *
     * 网页点一下时间戳，地址会变成 stamp?ms=12000 这样；
     * 这里把它还原成毫秒，不是时间戳就返回空。
     */
    fun targetOf(url: String): Long? {
        val marker = "stamp?ms="
        val index = url.indexOf(marker)
        if (index < 0) return null
        val value = url.substring(index + marker.length).substringBefore("&")
        return value.toLongOrNull()
    }

    /**
     * 视频到这一刻，该看的是哪一条笔记。
     *
     * 找开始时刻不超过这一刻的最后一条：
     * 播放跟着笔记走、书签记下当时讲的是什么，都靠它。
     */
    fun currentAt(markdown: String, ms: Long): Point? {
        var best: Point? = null
        for (point in timeline(markdown)) {
            if (point.startMs > ms) continue
            if (best == null || point.startMs >= best.startMs) best = point
        }
        return best
    }
}
