package com.anchornotes.app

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
     * 其它各路里和第一路已定稿部分之后对应的文本，按路号排好（第二路起）。
     * [committedChars] 是第一路已经定稿的字数；传 0 就是各路全文。
     * 某一路还没识别到这段时返回空串。
     */
    fun references(committedChars: Int): List<String> = synchronized(lock) {
        val out = ArrayList<String>(maxOf(0, count - 1))
        if (count <= 1) return out
        // 第一路在哪个分片时全文还没超过定稿字数
        var cut = -1
        if (committedChars > 0) {
            val primary = lengths[0]
            val primarySize = sizes[0]
            var chunk = 0
            while (chunk < primarySize && primary[chunk] <= committedChars) {
                cut = chunk
                chunk++
            }
        }
        for (path in 1 until count) {
            val text = texts[path]
            val size = sizes[path]
            val from = when {
                cut < 0 || size == 0 -> 0
                else -> lengths[path][minOf(cut, size - 1)].coerceIn(0, text.length)
            }
            out.add(text.substring(from))
        }
        return out
    }

    private companion object {
        const val INITIAL_CHUNKS = 4096
    }
}
