package com.anchornotes.app

/**
 * 课堂素材的时间线。
 *
 * 每个最小单位都记着它来自视频的哪一刻：逐字稿的一句、板书上的一个词、截下来的一张图。
 *
 * 逐字稿是边播边出来的：每次渲染的时候，视频差不多正播到那儿，
 * 于是记一笔「已经写了多少字、播到多少毫秒」，字的位置就能换算成时间。
 * 板书、画面文字和截图都是某一帧上的东西，记的是抓帧那一刻。
 *
 * 重新播放时逐字稿会从头再来一遍，这时上一轮的原文留档，
 * 已经写进笔记的旧内容照样找得到它的时间。
 *
 * 时间内部一律记毫秒，显示的时候再换算成秒。
 */
class NoteTimeline {

    /** 素材的种类。 */
    enum class Kind { 逐字稿, 板书, 画面, 图片 }

    /** 一段素材：它是什么、说了什么、来自视频的哪一段时间。 */
    class Unit(
        val kind: Kind,
        /** 这一段的话；图片没有话。 */
        val text: String,
        /** 在全文里的起点；图片没有字，起点是 -1。 */
        val offset: Int,
        /** 来自视频的哪一段时间：板书和截图是一个点。 */
        val startMs: Long,
        val endMs: Long,
        /** 图片的地址。 */
        val url: String = "",
    )

    /** 逐字稿的一个记号：写到第几个字时，视频播到第几毫秒。 */
    private class Anchor(val chars: Int, val ms: Long)

    /** 一轮逐字稿：这一轮说了什么、每个记号对应哪一刻。 */
    private class Segment(val text: String, val anchors: List<Anchor>)

    private val lock = Object()
    private val done = ArrayList<Segment>()
    private var text = ""
    private val anchors = ArrayList<Anchor>()
    private val extras = ArrayList<Unit>()
    private val seenOcr = HashSet<String>()

    /**
     * 逐字稿又长了一截：[text] 是现在的全文，[ms] 是视频播到的位置。
     *
     * 字数没变就不记：同一段字对应的是同一段时间。
     */
    fun recordTranscript(text: String, ms: Long) {
        synchronized(lock) {
            // 重新播放时逐字稿会从头再来：短得太多了就是换了一轮，上一轮留档
            if (this.text.isNotEmpty() && text.length < this.text.length / 2) {
                done += Segment(this.text, ArrayList(anchors))
                this.text = ""
                anchors.clear()
            }
            this.text = text
            val last = anchors.lastOrNull()
            if (last == null || last.chars != text.length) {
                anchors += Anchor(text.length, ms)
            }
        }
    }

    /** 板书或画面上的字：某一帧认出来的，记的是那一帧的时间。 */
    fun recordOcr(text: String, ms: Long, board: Boolean) {
        if (text.isBlank()) return
        val kind = if (board) Kind.板书 else Kind.画面
        synchronized(lock) {
            // 同一个词反复认出来时只留第一次：找位置时重复的字会互相干扰
            if (!seenOcr.add(text)) return
            extras += Unit(kind, text, -1, ms, ms)
        }
    }

    /** 截下来的图：记的是截它的那一刻。 */
    fun recordImage(url: String, ms: Long) {
        if (url.isBlank()) return
        synchronized(lock) { extras += Unit(Kind.图片, "", -1, ms, ms, url) }
    }

    /** 现在还没有记过东西：这一节课刚开始。 */
    val isEmpty: Boolean
        get() = synchronized(lock) { done.isEmpty() && text.isEmpty() && extras.isEmpty() }
    /** 全部清空：换一节课从头开始。 */
    fun reset(startMs: Long) {
        synchronized(lock) {
            done.clear()
            text = ""
            anchors.clear()
            anchors += Anchor(0, startMs)
            extras.clear()
            seenOcr.clear()
        }
    }

    /** 一次快照：匹配用的全文和单元表。 */
    class Snapshot(
        /** 所有有字的素材拼起来的全文。 */
        val text: String,
        val units: List<Unit>,
        /** 每个字属于哪个单元；图片没有字，不在里面。 */
        val unitOfChar: IntArray,
        /** 图片按地址查。 */
        val images: Map<String, Unit>,
    ) {
        /** 第 [pos] 个字对应视频里的哪一刻（毫秒）。 */
        fun timeAt(pos: Int): Long {
            if (pos < 0 || unitOfChar.isEmpty()) return 0L
            val at = if (pos >= unitOfChar.size) unitOfChar.size - 1 else pos
            val index = unitOfChar[at]
            if (index < 0) return 0L
            val unit = units[index]
            val len = unit.text.length
            if (len <= 1) return unit.startMs
            // 一段话里的字按长度摊在它那段时间里
            val frac = (at - unit.offset).toFloat() / len
            return unit.startMs + ((unit.endMs - unit.startMs) * frac).toLong()
        }
    }

    companion object {
        /**
         * 只留下字词：空格和西文标点都不算。
         *
         * 匹配时两边要用同一套字：老师说的话和模型写的笔记在标点上不一样，
         * 不统一的话，一句话会被标点切成好几段，接不上了。
         */
        fun plain(s: String): String {
            val sb = StringBuilder(s.length)
            for (c in s) {
                if (c.isLetterOrDigit() || c in "，。、；：？！（）「」《》…—·") sb.append(c)
            }
            return sb.toString()
        }
    }

    /** 取一份快照：现在能用来对时间的内容。 */
    fun snapshot(): Snapshot {
        synchronized(lock) {
            val units = ArrayList<Unit>()
            val out = StringBuilder()
            // 逐字稿：按记号切成一段一段，每段占它写出来的那段时间
            val segments = done + Segment(text, ArrayList(anchors))
            for (segment in segments) {
                var from = 0
                var fromMs = segment.anchors.firstOrNull()?.ms ?: 0L
                for (i in 1 until segment.anchors.size) {
                    val anchor = segment.anchors[i]
                    val end = minOf(anchor.chars, segment.text.length)
                    if (end > from) {
                        val piece = plain(segment.text.substring(from, end))
                        units += Unit(Kind.逐字稿, piece, out.length, fromMs, maxOf(anchor.ms, fromMs))
                        out.append(piece)
                        from = end
                        fromMs = anchor.ms
                    }
                }
                // 尾巴：写到现在还没记过的那几个字
                if (from < segment.text.length) {
                    val piece = plain(segment.text.substring(from))
                    val lastMs = segment.anchors.lastOrNull()?.ms ?: fromMs
                    units += Unit(Kind.逐字稿, piece, out.length, fromMs, maxOf(lastMs, fromMs))
                    out.append(piece)
                }
            }
            // 板书和画面上的字接在后面：笔记里也会写它们，一并拿来对时间
            val images = HashMap<String, Unit>()
            for (unit in extras) {
                if (unit.kind == Kind.图片) {
                    images[unit.url] = unit
                } else {
                    val piece = plain(unit.text)
                    units += Unit(unit.kind, piece, out.length, unit.startMs, unit.endMs)
                    out.append(piece)
                }
            }
            val unitOfChar = IntArray(out.length) { -1 }
            for ((index, unit) in units.withIndex()) {
                if (unit.offset < 0) continue
                val end = minOf(unit.offset + unit.text.length, out.length)
                for (i in unit.offset until end) unitOfChar[i] = index
            }
            return Snapshot(out.toString(), units, unitOfChar, images)
        }
    }
}
