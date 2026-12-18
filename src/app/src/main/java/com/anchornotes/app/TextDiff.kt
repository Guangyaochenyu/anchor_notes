package com.anchornotes.app

/**
 * 一段文字的来源：两边都有（模型确认过）、只有优化结果（新增）、只有原文（删除）、
 * 模型还没看过的原文（刚识别出来、还没轮到优化）。
 */
enum class DiffOp { KEEP, INSERT, DELETE, PENDING }

data class DiffSpan(val op: DiffOp, val text: String)

/** 按对齐关系把（原文，优化结果）在原文第 [splitRaw] 个字符处切成两半。 */
data class DiffSplit(
    val rawHead: String,
    val optHead: String,
    val rawTail: String,
    val optTail: String,
)

/**
 * 原文与优化结果的逐字对比。界面按结果上色：新增绿色、删除红色加删除线。
 */
object TextDiff {

    /** 超过这个长度就不做逐字对齐了，直接当成整段替换。 */
    internal const val MAX_LCS = 600

    fun diff(raw: String, opt: String): List<DiffSpan> {
        if (raw == opt) {
            return if (raw.isEmpty()) emptyList() else listOf(DiffSpan(DiffOp.KEEP, raw))
        }
        // 公共前后缀先摘掉，中间的部分才需要真正对齐
        var start = 0
        val limit = minOf(raw.length, opt.length)
        while (start < limit && raw[start] == opt[start]) start++
        var rawEnd = raw.length
        var optEnd = opt.length
        while (rawEnd > start && optEnd > start && raw[rawEnd - 1] == opt[optEnd - 1]) {
            rawEnd--
            optEnd--
        }
        val spans = ArrayList<DiffSpan>()
        if (start > 0) spans += DiffSpan(DiffOp.KEEP, raw.substring(0, start))
        spans += middle(raw.substring(start, rawEnd), opt.substring(start, optEnd))
        if (rawEnd < raw.length) spans += DiffSpan(DiffOp.KEEP, raw.substring(rawEnd))
        return merge(spans)
    }

    /**
     * 把（原文，优化结果）切成"前一半已定稿、后一半继续等"两段。
     * 切点按对齐关系落在优化结果上，所以前一半的两边仍然严格对应。
     */
    fun splitAt(raw: String, opt: String, splitRaw: Int): DiffSplit {
        if (splitRaw <= 0) return DiffSplit("", "", raw, opt)
        if (splitRaw >= raw.length) return DiffSplit(raw, opt, "", "")
        val headRaw = StringBuilder()
        val headOpt = StringBuilder()
        val tailRaw = StringBuilder()
        val tailOpt = StringBuilder()
        var rawPos = 0
        for (span in diff(raw, opt)) {
            val rawLen = if (span.op == DiffOp.INSERT) 0 else span.text.length
            if (rawPos + rawLen <= splitRaw) {
                if (span.op != DiffOp.INSERT) headRaw.append(span.text)
                if (span.op != DiffOp.DELETE) headOpt.append(span.text)
            } else if (rawPos >= splitRaw) {
                if (span.op != DiffOp.INSERT) tailRaw.append(span.text)
                if (span.op != DiffOp.DELETE) tailOpt.append(span.text)
            } else {
                // 跨过切点的只可能是保留或删除；新增不占原文长度
                val take = splitRaw - rawPos
                headRaw.append(span.text, 0, take)
                tailRaw.append(span.text, take, span.text.length)
                if (span.op == DiffOp.KEEP) {
                    headOpt.append(span.text, 0, take)
                    tailOpt.append(span.text, take, span.text.length)
                }
            }
            rawPos += rawLen
        }
        return DiffSplit(
            headRaw.toString(),
            headOpt.toString(),
            tailRaw.toString(),
            tailOpt.toString(),
        )
    }

    /**
     * 只保留原文前 [rawIndex] 个字对应的片段。定稿的原文被识别引擎改写时，
     * 用它把已定稿的部分截断到没被改到的地方。
     */
    fun truncateSpans(spans: List<DiffSpan>, rawIndex: Int): List<DiffSpan> {
        if (rawIndex <= 0) return emptyList()
        val out = ArrayList<DiffSpan>()
        var rawPos = 0
        for (span in spans) {
            if (rawPos >= rawIndex) break
            if (span.op == DiffOp.INSERT) {
                // 新增不占原文长度：落在保留区里就留着
                out += span
                continue
            }
            val take = minOf(span.text.length, rawIndex - rawPos)
            if (take > 0) out += DiffSpan(span.op, span.text.substring(0, take))
            rawPos += span.text.length
            if (take < span.text.length) break
        }
        return merge(out)
    }

    private fun middle(a: String, b: String): List<DiffSpan> {
        if (a.isEmpty() && b.isEmpty()) return emptyList()
        if (a.isEmpty()) return listOf(DiffSpan(DiffOp.INSERT, b))
        if (b.isEmpty()) return listOf(DiffSpan(DiffOp.DELETE, a))
        if (a.length > MAX_LCS || b.length > MAX_LCS) {
            return listOf(DiffSpan(DiffOp.DELETE, a), DiffSpan(DiffOp.INSERT, b))
        }
        val n = a.length
        val m = b.length
        val dp = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) {
            for (j in m - 1 downTo 0) {
                dp[i][j] = if (a[i] == b[j]) {
                    dp[i + 1][j + 1] + 1
                } else {
                    maxOf(dp[i + 1][j], dp[i][j + 1])
                }
            }
        }
        val spans = ArrayList<DiffSpan>()
        var i = 0
        var j = 0
        while (i < n && j < m) {
            when {
                a[i] == b[j] -> {
                    spans += DiffSpan(DiffOp.KEEP, a[i].toString())
                    i++
                    j++
                }
                // 先删后增：界面上一段红色删除线后面紧跟绿色更正
                dp[i + 1][j] >= dp[i][j + 1] -> {
                    spans += DiffSpan(DiffOp.DELETE, a[i].toString())
                    i++
                }
                else -> {
                    spans += DiffSpan(DiffOp.INSERT, b[j].toString())
                    j++
                }
            }
        }
        while (i < n) {
            spans += DiffSpan(DiffOp.DELETE, a[i].toString())
            i++
        }
        while (j < m) {
            spans += DiffSpan(DiffOp.INSERT, b[j].toString())
            j++
        }
        return spans
    }

    /** 合并相邻的同类片段，界面上少一些无意义的 span。 */
    private fun merge(spans: List<DiffSpan>): List<DiffSpan> {
        val out = ArrayList<DiffSpan>()
        for (span in spans) {
            if (span.text.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && last.op == span.op) {
                out[out.size - 1] = DiffSpan(last.op, last.text + span.text)
            } else {
                out += span
            }
        }
        return out
    }
}
