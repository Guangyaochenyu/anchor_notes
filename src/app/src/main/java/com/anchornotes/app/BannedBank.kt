package com.anchornotes.app

import android.content.res.AssetManager
import android.util.Log

/**
 * 违禁词表：识别出来的文字里出现这些词，就不让他原样显示。
 *
 * 匹配按字面：逐字稿里出现就算命中，不管前后是什么。
 * 命中以后有两种处理：
 *   - 这一段置信度不高：说明可能只是识别错了，把它的可信度压下去送去重新判定；
 *   - 置信度高：确实说了违禁词，显示的时候换成 ***。
 */
class BannedBank private constructor(private val words: List<String>) {

    /** 按长度从长到短排：先匹配长的，"我是你爹"要盖过"你爹"。 */
    private val sorted = words.sortedByDescending { it.length }

    /** 词表里有多少条。 */
    fun size(): Int = sorted.size

    /** 全部词。 */
    fun all(): List<String> = sorted

    /**
     * 文字里出现的违禁词：在原文里的区间（按起点排，互相不重叠）。
     */
    fun hits(text: String): List<IntRange> {
        if (sorted.isEmpty() || text.isEmpty()) return emptyList()
        val found = ArrayList<IntRange>()
        for (word in sorted) {
            var at = text.indexOf(word)
            while (at >= 0) {
                found.add(at until at + word.length)
                at = text.indexOf(word, at + 1)
            }
        }
        found.sortBy { it.first }
        val kept = ArrayList<IntRange>()
        var lastEnd = -1
        for (range in found) {
            // 盖住别人的不算：长的已经先匹配过了
            if (range.first >= lastEnd) {
                kept.add(range)
                lastEnd = range.last + 1
            }
        }
        return kept
    }

    companion object {
        private const val TAG = "AnchorNotes"

        /** 词表在 assets 里的文件名。 */
        const val BANNED_ASSET = "banned.txt"

        /** 从 assets 读词表；读失败就是空表，不影响转写。 */
        fun load(assets: AssetManager): BannedBank {
            val words = ArrayList<String>()
            val seen = HashSet<String>()
            try {
                assets.open(BANNED_ASSET).bufferedReader(Charsets.UTF_8).forEachLine { line ->
                    val text = line.trim()
                    if (text.isEmpty() || text.startsWith("#")) return@forEachLine
                    if (seen.add(text)) words.add(text)
                }
                Log.i(TAG, "违禁词表就绪：" + words.size + " 条")
            } catch (t: Throwable) {
                Log.w(TAG, "违禁词表加载失败：" + t.message)
            }
            return BannedBank(words)
        }

        /** 给测试用。 */
        internal fun of(words: List<String>): BannedBank = BannedBank(words)
    }
}