package com.anchornotes.app

import kotlin.math.exp
import kotlin.math.ln

/**
 * 字级置信度账本。
 *
 * 基准是第一路（贪心解码）的全文——界面上显示的那份原文就是它。
 * 每个字存一个对数几率（log-odds），先验固定；每来一条证据就往上加一次，
 * 最后用 sigmoid 换算回 0..1 的可信度：
 *
 *     后验 = 先验 × 似然比 / (先验 × 似然比 + (1 - 先验) × (1 - 似然比))
 *
 * 写成对数形式就是：后验的对数几率 = 先验的对数几率 + 证据的对数似然比。
 * 这就是贝叶斯更新：证据越多越接近 1，证据互相矛盾时会掉回 0.5 附近，不会硬撑着。
 *
 * 证据有三类：
 *   1. 多路判定：其它几路（束搜索 4、束搜索 10、少删字、云端）对同一个字的看法；
 *   2. 术语库：这段话里出现了词库里的词，说明这几个字八成没错；
 *   3. 模型判定：M4 看完这一段之后保留还是改掉了这个字。
 *
 * 各路用的是同一个模型、同一段音频，出错是相关的，所以似然比取得比独立假设保守：
 * 全部一致才接近确定，全都相反才判它不可信。
 */
class ConfidenceLedger {

    private val lock = Object()

    /** 基准文本（第一路全文）。 */
    private var base = ""

    /** 每个字的对数几率。 */
    private var scores = FloatArray(0)

    /** 模型判过的位置：判过的不再重复送检。 */
    private var checked = BooleanArray(0)

    /** 已经按违禁词压过分的位置：同一个字不重复压。 */
    private var penalized = BooleanArray(0)

    /** 基准文本。 */
    fun baseText(): String = synchronized(lock) { base }

    /** 基准文本的长度。 */
    fun baseLength(): Int = synchronized(lock) { base.length }

    /** 换了一轮识别：全部清空。 */
    fun reset() {
        synchronized(lock) {
            base = ""
            scores = FloatArray(0)
            checked = BooleanArray(0)
            penalized = BooleanArray(0)
        }
    }

    /**
     * 基准文本变了：只是往后长就保留原来的分；前面的字被改写了，就截断到没被改到的地方，
     * 后面的按先验重给。
     */
    fun setBase(text: String) {
        synchronized(lock) {
            if (text == base) return
            if (text.startsWith(base)) {
                grow(text.length)
                base = text
                return
            }
            val common = commonPrefix(base, text)
            val oldScores = scores
            val oldChecked = checked
            val oldPenalized = penalized
            base = text
            scores = FloatArray(text.length) { priorLogOdds }
            checked = BooleanArray(text.length)
            penalized = BooleanArray(text.length)
            val keep = minOf(common, oldScores.size)
            System.arraycopy(oldScores, 0, scores, 0, keep)
            System.arraycopy(oldChecked, 0, checked, 0, keep)
            System.arraycopy(oldPenalized, 0, penalized, 0, keep)
        }
    }

    /** 这个字现在有多可信：0..1。 */
    fun posterior(index: Int): Float {
        synchronized(lock) {
            val score = if (index in scores.indices) scores[index] else priorLogOdds
            return 1f / (1f + exp(-score))
        }
    }

    /** 这一段每个字的可信度：一次加锁取完，免得渲染时逐字去拿。 */
    fun posteriors(from: Int, count: Int): FloatArray {
        synchronized(lock) {
            val out = FloatArray(count)
            for (i in 0 until count) {
                val score = if (from + i in scores.indices) scores[from + i] else priorLogOdds
                out[i] = 1f / (1f + exp(-score))
            }
            return out
        }
    }

    /**
     * 这一段里可信度最低、还没被模型判过的位置（每隔 [step] 个字看一个）。
     * 没有合适的就返回 -1。
     */
    fun lowestUnchecked(from: Int, to: Int, step: Int): Int {
        synchronized(lock) {
            var worst = -1
            var worstScore = Float.MAX_VALUE
            var i = maxOf(0, from)
            val end = minOf(to, scores.size)
            while (i < end) {
                if (!checked[i] && scores[i] < worstScore) {
                    worstScore = scores[i]
                    worst = i
                }
                i += maxOf(1, step)
            }
            return worst
        }
    }

    /** 这个字是不是已经被模型判过了。 */
    fun isChecked(index: Int): Boolean = synchronized(lock) {
        index in checked.indices && checked[index]
    }

    /** 标记成模型已经判过。 */
    fun markChecked(from: Int, to: Int) {
        synchronized(lock) {
            for (i in maxOf(0, from) until minOf(to, checked.size)) checked[i] = true
        }
    }

    /** 别的路和基准一致：这一路支持这个字；不一致：这一路不认这个字。 */
    fun addVote(index: Int, agree: Boolean) {
        add(index, if (agree) VOTE_AGREE else VOTE_DISAGREE)
    }

    /**
     * 另一个模型（比如云端语音识别）的意见：它和离线那几路不是一个模型，
     * 出错也是各错各的，所以这一票比离线几路合起来的那一票更重。
     */
    fun addStrongVote(index: Int, agree: Boolean) {
        add(index, if (agree) STRONG_AGREE else STRONG_DISAGREE)
    }

    /** 模型保留了这个字，还是把它改掉了。 */
    fun addVerdict(index: Int, keep: Boolean) {
        add(index, if (keep) VERDICT_KEEP else VERDICT_DROP)
    }

    /** 这个字是词库里的词的一部分：弱正向证据。 */
    fun addTermHit(index: Int) {
        add(index, TERM_HIT)
    }

    /**
     * 违禁词：这一段的可信度要压下去。
     * 压低了它就成了最不可信的那一段，低置信度检查线程会先把它送去重新判定。
     * 同一个字只压一次，不重复累加。
     */
    fun addBannedPenalty(from: Int, to: Int): Boolean {
        var changed = false
        synchronized(lock) {
            for (i in maxOf(0, from) until minOf(to, scores.size)) {
                if (penalized[i]) continue
                penalized[i] = true
                scores[i] += BANNED_PENALTY
                changed = true
            }
        }
        return changed
    }

    private fun add(index: Int, delta: Float) {
        synchronized(lock) {
            if (index < 0 || index >= scores.size) return
            scores[index] += delta
        }
    }

    private fun grow(size: Int) {
        if (scores.size >= size) return
        val grown = scores.copyOf(size)
        for (i in scores.size until size) grown[i] = priorLogOdds
        scores = grown
        checked = checked.copyOf(size)
        penalized = penalized.copyOf(size)
    }

    private fun commonPrefix(a: String, b: String): Int {
        val limit = minOf(a.length, b.length)
        var i = 0
        while (i < limit && a[i] == b[i]) i++
        return i
    }

    companion object {
        /** 先验：一路说了算的时候给 0.75。 */
        const val PRIOR = 0.75f

        /** 别的路和基准一致：似然比 3。 */
        const val VOTE_AGREE = 1.0986f

        /** 别的路和基准不一致：似然比 0.4。 */
        const val VOTE_DISAGREE = -0.9163f

        /** 另一个模型说一致：似然比 5。 */
        const val STRONG_AGREE = 1.6094f

        /** 另一个模型说不一致：似然比 0.25。 */
        const val STRONG_DISAGREE = -1.3863f

        /** 模型保留了这个字：似然比 6。 */
        const val VERDICT_KEEP = 1.7918f

        /** 模型把这个字改掉了：似然比 0.25。 */
        const val VERDICT_DROP = -1.3863f

        /** 术语库命中：似然比 1.5，弱证据。 */
        const val TERM_HIT = 0.4055f

        /** 违禁词：把可信度压下去，让它进复核队列。 */
        const val BANNED_PENALTY = -3.0f

        private val priorLogOdds = ln(PRIOR / (1f - PRIOR))
    }
}

/** 一路对基准里某个字的态度。 */
data class PathVote(val baseIndex: Int, val agree: Boolean)

/**
 * 把一路识别的结果增量地对到基准文本上。
 *
 * 各路的解码方式不同，同一段音频出来的字数也不一样（有漏字有多字）。
 * 这里用最长公共子序列把这一路对齐到基准上：对上的字是两边都认的，
 * 只在基准出现的字就是这一路漏掉的或者听成了别的。
 *
 * 只处理新增的那一段：识别引擎偶尔会改写尾部，所以每次往回退一点重新对齐。
 * 这一路还没识别到的地方不算它不认——等它跟上来再说。
 */
class PathAligner {

    /** 已经对到基准的哪个位置。 */
    private var basePos = 0

    /** 已经对到这一路的哪个位置。 */
    private var otherPos = 0

    /** 对齐用的表：每次复用，避免反复分配。 */
    private var table = IntArray(0)

    /** 这一路一直没跟上来：再等等就跳过这一段，免得卡住后面的。 */
    private var stalled = 0

    /** 已经表过态到哪儿了：同一个字不重复表态，免得分越加越离谱。 */
    private var votedUntil = 0

    /**
     * 对齐新的一段。[base] 是基准全文，[other] 是这一路的全文。
     * [votes] 是这一段里每个基准位置的态度；[advanced] 表示这次有没有往前对。
     */
    fun align(base: String, other: String): Alignment {
        if (base.length <= basePos) return Alignment(emptyList(), false)
        val back = minOf(REWIND, basePos, otherPos)
        val b = basePos - back
        var o = otherPos - back
        // 用基准上的一段字在这一路里定位：这一路可能比基准多字少字，光靠下标对不上
        val aLen = minOf(WINDOW, base.length - b)
        val at = locate(base, other, b, o)
        if (at >= 0) {
            o = at
            stalled = 0
        } else if (other.length - o < aLen * 3 / 4) {
            // 这一路还没识别到这一段：等它跟上来，别急着判它不认
            stalled++
            if (stalled < STALL_LIMIT) return Alignment(emptyList(), false)
            // 一直跟不上：跳过这一段，别把后面全卡住
            stalled = 0
            basePos = minOf(base.length, b + WINDOW)
            otherPos = o
            return Alignment(emptyList(), true)
        } else {
            // 找不到锚但这一路已经跟上来：说明这一段内容本身就不一样，按原位置对
            stalled = 0
        }
        val bLen = minOf(other.length - o, aLen * 2 + SLACK)
        if (bLen <= 0) {
            basePos = b
            otherPos = o
            return Alignment(emptyList(), false)
        }
        val pairs = lcs(base, b, aLen, other, o, bLen)
        val votes = ArrayList<PathVote>()
        val matched = pairs.size / 2
        if (matched >= aLen * MIN_MATCH_RATIO) {
            // 相邻两对之间空着的地方：基准有、这一路没有对应的字
            var ai = b
            var k = 0
            while (k + 1 < pairs.size) {
                val baseIndex = pairs[k]
                val gapA = baseIndex - ai
                // 空得太长说明两边根本不是同一段，别把它算成这一路不认
                if (gapA > 0 && gapA <= MAX_GAP) {
                    for (x in 0 until gapA) {
                        if (ai + x >= votedUntil) votes.add(PathVote(ai + x, false))
                    }
                }
                ai = baseIndex + 1
                k += 2
            }
            // 这一段表态过了：往后回退重对齐时不再重复表态
            // 本次表态的范围：上次表态过的地方之后，到这一段结束
            val from = maxOf(votedUntil, b)
            val to = b + aLen
            votedUntil = to
            basePos = to
            otherPos = o + bLen
            return Alignment(votes, true, from, to)
        }
        // 对上的太少：这一路还没跟上来，不表态
        basePos = b + aLen
        otherPos = o + bLen
        return Alignment(votes, true)
    }

    /**
     * 基准被改写了：所有位置都变了，这条对齐进度作废，重新开始。
     */
    fun reset() {
        basePos = 0
        otherPos = 0
        table = IntArray(0)
        stalled = 0
        votedUntil = 0
    }

    /**
     * 基准上从 [b] 开始的一段字，在这一路的哪个位置。找不到返回 -1。
     *
     * 锚从窗口开头往后挪几格再找：开头那几个字正好是两边不一样的地方时，
     * 死盯着开头就永远找不到锚。锚越短，能挪的范围就越小，免得认错地方。
     */
    private fun locate(base: String, other: String, b: Int, o: Int): Int {
        val from = maxOf(0, o - ANCHOR_BACK)
        for (shift in 0 until ANCHOR_SHIFTS) {
            val start = b + shift
            if (start >= base.length) break
            val maxLen = minOf(ANCHOR, base.length - start)
            for (len in maxLen downTo ANCHOR_MIN) {
                val anchor = base.substring(start, start + len)
                val at = other.indexOf(anchor, from)
                val reach = when {
                    len >= ANCHOR_LONG -> ANCHOR_AHEAD
                    len >= ANCHOR_MID -> ANCHOR_AHEAD / 2
                    else -> ANCHOR_BACK
                }
                if (at >= 0 && at <= o + reach) return at - shift
            }
        }
        return -1
    }

    /** 最长公共子序列：返回 (基准位置, 这一路位置) 的配对。 */
    private fun lcs(base: String, bStart: Int, aLen: Int, other: String, oStart: Int, bLen: Int): IntArray {
        val cols = bLen + 1
        // 多留一行：比对到头的时候要从空的那一行读
        val need = (aLen + 2) * cols
        if (table.size < need) table = IntArray(need)
        // 越界的那一行必须是空的：表是复用的，里面还留着上一次的数
        val extra = (aLen + 1) * cols
        for (j in 0..bLen) table[extra + j] = 0
        // dp[i][j]：基准剩下的前缀和这一路剩下的前缀的最长公共子序列长度
        for (i in aLen downTo 0) {
            for (j in bLen downTo 0) {
                var value = 0
                if (i < aLen && j < bLen && base[bStart + i] == other[oStart + j]) {
                    value = table[(i + 1) * cols + (j + 1)] + 1
                } else {
                    val down = table[(i + 1) * cols + j]
                    val right = table[i * cols + (j + 1)]
                    value = if (down >= right) down else right
                }
                table[i * cols + j] = value
            }
        }
        val pairs = ArrayList<Int>()
        var i = 0
        var j = 0
        while (i < aLen && j < bLen) {
            if (base[bStart + i] == other[oStart + j] &&
                table[i * cols + j] == table[(i + 1) * cols + (j + 1)] + 1
            ) {
                pairs.add(bStart + i)
                pairs.add(oStart + j)
                i++
                j++
            } else if (table[(i + 1) * cols + j] >= table[i * cols + (j + 1)]) {
                i++
            } else {
                j++
            }
        }
        return pairs.toIntArray()
    }

    companion object {
        /** 一次对齐多少个基准字。 */
        const val WINDOW = 96

        /** 这一路可以比基准多出的字数。 */
        const val SLACK = 32

        /** 往回退多少字重新对齐：识别引擎会改写尾部。 */
        const val REWIND = 16

        /** 定位用的锚：先试长的，太长找不到再试短的。 */
        const val ANCHOR = 16
        const val ANCHOR_MIN = 3

        /** 锚往后再挪几格去找。 */
        const val ANCHOR_SHIFTS = 4

        /** 多长的锚才算长（能找得远）/ 中等。 */
        const val ANCHOR_LONG = 8
        const val ANCHOR_MID = 5

        /** 锚在附近的范围：太远了多半不是同一段。 */
        const val ANCHOR_BACK = 24
        const val ANCHOR_AHEAD = 64

        /** 这一路连续这么多次跟不上，就跳过这一段继续往后。 */
        const val STALL_LIMIT = 20

        /** 对上的字至少要占这么多，否则这一路还没跟上来，不表态。 */
        const val MIN_MATCH_RATIO = 0.5f

        /** 空出来这么多个字以内才算这一路不认；再多就是两边对不上了。 */
        const val MAX_GAP = 4
    }
}

/**
 * 一次对齐的结果。
 *
 * [votes] 是这一路明确表示"不认"的位置；[from]/[to] 是这一轮表态覆盖的基准区间，
 * 区间里除 [votes] 之外的位置都是这一路认的。没有表态时 [from] 是 -1。
 */
class Alignment(
    val votes: List<PathVote>,
    val advanced: Boolean,
    val from: Int = -1,
    val to: Int = -1,
)

/** 合完的一票：这个字可信（[agree] 为真）还是不可信。 */
data class MergedVote(val index: Int, val agree: Boolean)

/**
 * 同一模型的几路识别合起来算一票。
 *
 * 离线那几路用的是同一个声学模型，只是解码参数不同：它们同时听错一个字的时候，
 * 错的概率很高，几路一致不代表对。所以这几路的意见先攒在一起，等凑够了路数再合成一票：
 *   - 凑不够 [minVoters] 路表态：先不作数，等后面的路跟上；
 *   - 凑够了：认同的严格过半才算这一票认同，否则算不认同。
 *
 * 一个字合过一次就不再来第二票，免得同一段反复表态把分越加越离谱。
 */
class VoteTally(private val minVoters: Int = DEFAULT_MIN_VOTERS) {

    /** 位置 → [认同的路数, 不认同的路数]。 */
    private val cells = HashMap<Int, IntArray>()

    /** 已经合过票的位置。 */
    private val decided = HashSet<Int>()

    /**
     * 某一路对某个字表态。已经合过票的位置忽略后面的表态。
     */
    fun cast(index: Int, agree: Boolean) {
        if (index < 0 || decided.contains(index)) return
        val cell = cells.getOrPut(index) { IntArray(2) }
        if (agree) cell[0]++ else cell[1]++
    }

    /** 这个字合过票了没有。 */
    fun isDecided(index: Int): Boolean = decided.contains(index)

    /**
     * 合票：把攒够了的字合成一票，返回这次定下来的票。
     * [limit] 是基准的长度，超出基准的旧票丢掉。
     */
    fun resolve(limit: Int): List<MergedVote> {
        val out = ArrayList<MergedVote>()
        val iterator = cells.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val index = entry.key
            if (index >= limit) {
                // 基准被改短了：这个位置已经不存在了
                iterator.remove()
                continue
            }
            val cell = entry.value
            val total = cell[0] + cell[1]
            if (total < minVoters) continue
            out.add(MergedVote(index, cell[0] * 2 > total))
            decided.add(index)
            iterator.remove()
        }
        return out
    }

    /** 换了一轮识别：全部清空。 */
    fun reset() {
        cells.clear()
        decided.clear()
    }

    companion object {
        /** 至少这么多路表态才作数。 */
        const val DEFAULT_MIN_VOTERS = 2
    }
}