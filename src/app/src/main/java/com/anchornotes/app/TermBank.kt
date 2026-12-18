package com.anchornotes.app

import android.content.res.AssetManager
import android.util.Log

/**
 * 术语参考：按读音在词库里找"读起来和这段文字一样"的术语，交给 MiniMax 当参考，
 * 免得它把专业名词改错。
 *
 * 识别结果里的错字基本都是同音字（"微分中值"被听成"微分终止"），所以匹配的是读音，
 * 不是字面：先把文字逐字换成拼音，再去拼音索引里查。口音造成的平卷舌、前后鼻音、
 * n/l 不分也按"模糊读音"再查一遍。字面相同的字越多，越可能是想说的那个词。
 *
 * 每个术语带一个领域标签（数学、物理……）。模型判断出这一轮在讲什么之后，
 * 候选词只在这个领域里找；词库没打标签时所有词都算。
 */
class TermBank private constructor(
    private val readings: Map<Char, String>,
    private val index: Map<String, List<Entry>>,
    private val ordered: List<Entry>,
) {

    private data class Entry(val term: String, val domain: String)

    /**
     * 这段文字里可能用到的术语：需要改的（读音对得上、字面不完全一样）排在前面。
     * [domain] 不为空时只看这个领域的词。
     */
    fun candidates(text: String, limit: Int = DEFAULT_LIMIT, domain: String? = null): List<String> {
        if (index.isEmpty() || text.isEmpty()) return emptyList()
        val hits = LinkedHashMap<String, Int>()
        var i = 0
        while (i < text.length) {
            if (!readings.containsKey(text[i])) {
                i++
                continue
            }
            // 从 i 开始逐字加长，拼音串去索引里查
            val exact = StringBuilder()
            val fuzzy = StringBuilder()
            var j = i
            while (j < text.length && j - i < MAX_TERM) {
                val reading = readings[text[j]] ?: break
                if (exact.isNotEmpty()) {
                    exact.append(' ')
                    fuzzy.append(' ')
                }
                exact.append(reading)
                fuzzy.append(fuzzyOf(reading))
                j++
                if (j - i < MIN_TERM) continue
                collect(hits, exact.toString(), text, i, domain)
                collect(hits, fuzzy.toString(), text, i, domain)
            }
            i++
        }
        if (hits.isEmpty()) return emptyList()
        return hits.entries
            // 至少一半的字面要对得上，否则只是读音撞车（"因为"撞上"音位"），纯属噪声
            .filter { it.value * 2 >= it.key.length }
            .sortedWith(
                // 先排"字面不完全一样"（这些才需要改），再按字面重合度、长度排
                compareBy({ it.value >= it.key.length }, { -it.value }, { -it.key.length }),
            )
            .take(limit)
            .map { it.key }
    }

    /** 全部术语，按词库里的顺序：这一轮第一次发请求时整份上传。 */
    fun all(): List<String> = ordered.map { it.term }

    fun size(): Int = ordered.size

    /** 词库里有哪些领域；没打标签时为空。 */
    fun domains(): Set<String> {
        val out = LinkedHashSet<String>()
        for (entry in ordered) if (entry.domain.isNotEmpty()) out.add(entry.domain)
        return out
    }

    private fun collect(
        hits: MutableMap<String, Int>,
        key: String,
        text: String,
        start: Int,
        domain: String?,
    ) {
        val matched = index[key] ?: return
        for (entry in matched) {
            if (domain != null && entry.domain.isNotEmpty() && entry.domain != domain) continue
            val same = countSame(text, start, entry.term)
            val previous = hits[entry.term]
            if (previous == null || same > previous) hits[entry.term] = same
        }
    }

    /** 原文窗口里有多少个字和术语的字面完全一样。 */
    private fun countSame(text: String, start: Int, term: String): Int {
        var same = 0
        for (k in term.indices) {
            if (start + k < text.length && text[start + k] == term[k]) same++
        }
        return same
    }

    companion object {
        private const val TAG = "AnchorNotes"
        const val TERMS_ASSET = "terms.txt"
        const val TERMS_EXTRA_ASSET = "terms_extra.txt"

        /** 带领域标签的词库：每行"领域<TAB>术语"。有这个文件就只用它。 */
        const val TERMS_DOMAIN_ASSET = "terms_domain.txt"
        const val PINYIN_ASSET = "pinyin.txt"
        private const val MIN_TERM = 2
        private const val MAX_TERM = 10
        private const val DEFAULT_LIMIT = 6

        /** 从 assets 读拼音表和词库；任何一个读失败都返回空词库，不影响转写。 */
        fun load(assets: AssetManager): TermBank {
            return try {
                val readings = HashMap<Char, String>(12000)
                assets.open(PINYIN_ASSET).use { input ->
                    input.bufferedReader(Charsets.UTF_8).forEachLine { line ->
                        val space = line.indexOf(' ')
                        if (space > 0) {
                            readings[line[0]] = line.substring(space + 1).substringBefore(',')
                        }
                    }
                }
                val entries = readEntries(assets)
                val index = HashMap<String, MutableList<Entry>>()
                var skipped = 0
                for (entry in entries) {
                    val key = keyOf(entry.term, readings)
                    if (key == null) {
                        skipped++
                    } else {
                        put(index, key, entry)
                        val loose = fuzzyKeyOf(entry.term, readings)
                        if (loose != null && loose != key) put(index, loose, entry)
                    }
                }
                val bank = TermBank(readings, index, entries)
                Log.i(
                    TAG,
                    "术语表就绪：" + bank.size() + " 条，领域 " + bank.domains().size +
                        " 个，拼音 " + readings.size + " 字，跳过 " + skipped + " 条",
                )
                bank
            } catch (t: Throwable) {
                Log.w(TAG, "术语表加载失败：" + t.message)
                TermBank(emptyMap(), emptyMap(), emptyList())
            }
        }

        /** 给测试和自定义词库用：没有领域标签。 */
        internal fun of(readings: Map<Char, String>, terms: List<String>): TermBank =
            ofDomains(readings, terms.map { it to "" })

        /** 给测试用：每个术语带一个领域标签。 */
        internal fun ofDomains(readings: Map<Char, String>, entries: List<Pair<String, String>>): TermBank {
            val ordered = entries.map { Entry(it.first, it.second) }
            val index = HashMap<String, MutableList<Entry>>()
            for (entry in ordered) {
                val key = keyOf(entry.term, readings) ?: continue
                put(index, key, entry)
                val loose = fuzzyKeyOf(entry.term, readings)
                if (loose != null && loose != key) put(index, loose, entry)
            }
            return TermBank(readings, index, ordered)
        }

        /** 先读带领域标签的词库；没有就退回原来那两个没标签的文件（领域留空）。 */
        private fun readEntries(assets: AssetManager): List<Entry> {
            val out = ArrayList<Entry>()
            val seen = HashSet<String>()
            for (line in readLines(assets, TERMS_DOMAIN_ASSET)) {
                val tab = line.indexOf('\t')
                if (tab <= 0) continue
                val domain = line.substring(0, tab).trim()
                val term = line.substring(tab + 1).trim()
                if (term.isEmpty() || !seen.add(term)) continue
                out.add(Entry(term, domain))
            }
            if (out.isNotEmpty()) return out
            for (name in listOf(TERMS_ASSET, TERMS_EXTRA_ASSET)) {
                for (line in readLines(assets, name)) {
                    if (!seen.add(line)) continue
                    out.add(Entry(line, ""))
                }
            }
            return out
        }

        private fun readLines(assets: AssetManager, name: String): List<String> {
            return try {
                assets.open(name).use { input ->
                    input.bufferedReader(Charsets.UTF_8).readLines()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && !it.startsWith('#') }
                }
            } catch (t: Throwable) {
                emptyList()
            }
        }

        private fun put(index: MutableMap<String, MutableList<Entry>>, key: String, entry: Entry) {
            val bucket = index.getOrPut(key) { ArrayList() }
            if (!bucket.contains(entry)) bucket.add(entry)
        }

        /** 术语的拼音串；只要有一个字查不到读音，这个术语就用不了。 */
        private fun keyOf(term: String, readings: Map<Char, String>): String? {
            val builder = StringBuilder()
            for (c in term) {
                val reading = readings[c] ?: return null
                if (builder.isNotEmpty()) builder.append(' ')
                builder.append(reading)
            }
            return builder.toString()
        }

        private fun fuzzyKeyOf(term: String, readings: Map<Char, String>): String? {
            val builder = StringBuilder()
            for (c in term) {
                val reading = readings[c] ?: return null
                if (builder.isNotEmpty()) builder.append(' ')
                builder.append(fuzzyOf(reading))
            }
            return builder.toString()
        }

        /** 口音里常见的读音混淆：平卷舌（zh/z、ch/c、sh/s）、前后鼻音（ng/n）、n 和 l。 */
        private fun fuzzyOf(reading: String): String {
            var s = reading
            s = when {
                s.startsWith("zh") -> "z" + s.substring(2)
                s.startsWith("ch") -> "c" + s.substring(2)
                s.startsWith("sh") -> "s" + s.substring(2)
                else -> s
            }
            s = s.replace("ng", "n")
            return s.replace('l', 'n')
        }
    }
}
