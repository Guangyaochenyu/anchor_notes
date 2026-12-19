package com.anchornotes.app

import kotlin.math.abs

/**
 * 八路识别的文本。
 *
 * 每一路记两样东西：当前全文，以及"喂完第几个音频分片时全文有多长"。
 * 会话把第一路的开头定稿之后，要拿其它七路里同一段音频对应的文本当参考，
 * 就靠这份记录对齐：先在第一路的记录里找到全文还没超过定稿字数的那一刻，
 * 再取那一刻各路的全文长度，从那里往后的部分就是各路对应的参考文本。
 */
class PathTexts(val count: Int) {

    private val lock = Object()
    private val texts = Array(count) { "" }
    private val lengths = Array(count) { IntArray(INITIAL_CHUNKS) }
    private val sizes = IntArray(count)

    /** 换一轮识别：全部清空。 */
    fun reset() {
        synchronized(lock) {
            for (i in 0 until count) {
                texts[i] = ""
                sizes[i] = 0
            }
        }
    }

    /** 第 [path] 路喂完第 [chunk] 个音频分片后的全文。 */
    fun recordChunk(path: Int, chunk: Int, text: String) {
        if (path < 0 || path >= count || chunk < 0) return
        synchronized(lock) {
            texts[path] = text
            var buffer = lengths[path]
            if (chunk >= buffer.size) {
                buffer = buffer.copyOf(maxOf(chunk + 1, buffer.size * 2))
                lengths[path] = buffer
            }
            buffer[chunk] = text.length
            if (chunk + 1 > sizes[path]) sizes[path] = chunk + 1
        }
    }

    /** 收尾时全文可能再变一次（尾部定稿）：只更新文本，不动分片记录。 */
    fun recordText(path: Int, text: String) {
        if (path < 0 || path >= count) return
        synchronized(lock) { texts[path] = text }
    }

    fun text(path: Int): String = synchronized(lock) {
        if (path < 0 || path >= count) "" else texts[path]
    }

    /**
     * 其它各路里和第一路 [fromChars] 个字之后对应的文本，按路号排好（第二路起）。
     * [fromChars] 是第一路全文里从哪儿开始要：已经定稿的字数，或者某一块的起点；传 0 就是各路全文。
     * 每路最多取 [limit] 个字：按块处理时只带这一块对应的参考。
     * [anchor] 是这一块前后带上一点的第一路原文：给了就按内容把参考的起点对到这一块上（见 [align]），
     * [anchorOffset] 是这一块在 [anchor] 里的起点。对不上就还用按时间对出来的位置。
     * 某一路还没识别到这段时返回空串。
     */
    fun references(
        fromChars: Int,
        limit: Int = Int.MAX_VALUE,
        anchor: String = "",
        anchorOffset: Int = 0,
    ): List<String> = synchronized(lock) {
            val out = ArrayList<String>(maxOf(0, count - 1))
            if (count <= 1) return out
            // 第一路在哪个分片时全文还没超过定稿字数
            var cut = -1
            if (fromChars > 0) {
                val primary = lengths[0]
                val primarySize = sizes[0]
                var chunk = 0
                while (chunk < primarySize && primary[chunk] <= fromChars) {
                    cut = chunk
                    chunk++
                }
            }
            for (path in 1 until count) {
                val text = texts[path]
                val size = sizes[path]
                val timed = if (cut < 0 || size == 0) 0 else lengths[path][minOf(cut, size - 1)]
                // 那一刻这一路还没有字（结果晚到）：按时间比例估它现在写到哪儿
                val predicted =
                    (if (timed <= 0 && cut > 0) estimate(text, lengths[path], size, cut) else timed)
                        .coerceIn(0, text.length)
                // 按内容对上了就从对上的地方取；没对上就还用时间上对出来的位置
                val matched = align(text, predicted, anchor)
                val start = (if (matched >= 0) matched + anchorOffset else predicted).coerceIn(0, text.length)
                out.add(text.substring(start).take(limit))
            }
            return out
        }

    /**
     * 这一路在 [cut] 时刻一个字都还没有、现在才有了字：结果晚到，不知道它的哪个字对应那一刻，
     * 按时间比例估一个位置——它的字是 [last] 时刻前后一起到的，那之前的 [cut] 时刻大约在全文的 [cut]/[last] 处。
     */
    private fun estimate(text: String, lengths: IntArray, size: Int, cut: Int): Int {
        if (text.isEmpty() || size <= 0) return 0
        var last = size - 1
        while (last > 0 && lengths[last] <= 0) last--
        if (lengths[last] <= 0) return 0
        return ((text.length.toLong() * cut + last / 2) / last).toInt().coerceIn(0, text.length)
    }

    /**
     * 按内容把参考的起点对到这一块上。按时间对出来的位置总有偏差（别的路的结果晚到，或者它比第一路字多字少），
     * 偏得多了模型就会把上一块的字再写一遍。拿前后带一点的第一路原文 [anchor] 在预测位置前后逐字比对，
     * 找对得最多的那个位置：对得上足够多的字就返回它；对不上（两种语言、或者两边都太乱）返回 -1。
     */
    private fun align(text: String, predicted: Int, anchor: String): Int {
        val mine = SynthText.content(anchor)
        if (mine.length < ALIGN_MIN_CHARS) return -1
        val grams = HashSet<String>(mine.length)
        for (i in 0..mine.length - 2) grams.add(mine.substring(i, i + 2))
        val need = maxOf(ALIGN_FEW_SCORE, mine.length / 3)
        var best = predicted
        var bestScore = 0
        val low = maxOf(0, predicted - ALIGN_BACK)
        val high = minOf(text.length - 1, predicted + ALIGN_AHEAD)
        for (start in low..high) {
            val window = SynthText.content(text.substring(start, minOf(text.length, start + mine.length)))
            var score = 0
            // 逐字对上的（错别字少的地方）和相邻两个字对上的（中间漏字、多字的地方）都算
            for (i in 0 until minOf(mine.length, window.length)) if (mine[i] == window[i]) score++
            for (gram in grams) if (window.contains(gram)) score++
            val closer = abs(start - predicted) < abs(best - predicted)
            if (score > bestScore || (score == bestScore && score > 0 && closer)) {
                bestScore = score
                best = start
            }
        }
        return if (bestScore >= need) best else -1
    }

    private companion object {
        const val INITIAL_CHUNKS = 4096

        /** 按内容对齐：往前找几个字、往后找几个字。 */
        const val ALIGN_BACK = 12
        const val ALIGN_AHEAD = 48

        /** 这一块原文太短就不对齐了。 */
        const val ALIGN_MIN_CHARS = 6

        /** 至少要有几个字（逐个对上或者相邻对上）才算对齐。 */
        const val ALIGN_FEW_SCORE = 5
    }
}
