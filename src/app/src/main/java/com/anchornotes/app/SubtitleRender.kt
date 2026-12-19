package com.anchornotes.app

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan

/**
 * 把对比结果拼成带样式的文本：确认过的黑色、没看过的灰色、新增绿色、删除红色加删除线。
 * 在字幕服务的线程里做，界面只管把结果贴上去。
 */
object SubtitleRender {

    /** [colors] 依次是：确认过、没看过、新增、删除。 */
    fun build(spans: List<DiffSpan>, colors: IntArray): SpannableStringBuilder {
        val builder = SpannableStringBuilder()
        // 公式要跨片段找：模型常常只插入两头的 $，中间是保留的原文，甚至还有被删掉的字，
        // 所以所有片段先拼成一整段再找公式，删掉的字照样红色加删除线显示。
        val runText = StringBuilder()
        val runOps = ArrayList<DiffOp>()
        for (span in spans) {
            runText.append(span.text)
            repeat(span.text.length) { runOps.add(span.op) }
        }
        flushRun(builder, runText, runOps, colors)
        return builder
    }

    /**
     * 只留修改后的文字：删掉的字不显示，其余都是同一个颜色，公式照样渲染。
     */
    fun buildPlain(spans: List<DiffSpan>, color: Int): SpannableStringBuilder {
        val text = StringBuilder()
        for (span in spans) {
            if (span.op != DiffOp.DELETE) text.append(span.text)
        }
        val builder = SpannableStringBuilder()
        if (text.isEmpty()) return builder
        LatexInline.append(builder, text.toString())
        builder.setSpan(ForegroundColorSpan(color), 0, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return builder
    }

    /** 把攒下来的一段文本渲染进去：公式在整段上找，颜色按原文位置逐段上。 */
    private fun flushRun(
        builder: SpannableStringBuilder,
        runText: StringBuilder,
        runOps: MutableList<DiffOp>,
        colors: IntArray,
    ) {
        if (runText.isEmpty()) return
        val text = runText.toString()
        for (ranged in LatexInline.splitRanged(text)) {
            val start = builder.length
            if (ranged.segment is LatexInline.Segment.Math) {
                // 公式里被模型删掉的字不能显示出来：先把它们去掉，再按剩下的源码渲染
                val kept = StringBuilder()
                for (i in ranged.start until ranged.end) {
                    if (runOps[i] != DiffOp.DELETE) kept.append(text[i])
                }
                LatexInline.append(builder, kept.toString())
                val end = builder.length
                if (end > start) {
                    paint(builder, majority(runOps, ranged.start, ranged.end), start, end, colors)
                }
                continue
            }
            LatexInline.appendSegment(builder, ranged.segment)
            val end = builder.length
            if (end == start) continue
            var from = start
            var i = ranged.start
            while (i < ranged.end && from < end) {
                val op = runOps[i]
                var j = i + 1
                while (j < ranged.end && runOps[j] == op) j++
                val to = (from + (j - i)).coerceAtMost(end)
                paint(builder, op, from, to, colors)
                from = to
                i = j
            }
        }
        runText.setLength(0)
        runOps.clear()
    }

    /** 一段原文里占多数的状态（删掉的字不算）：公式整段上色时用。 */
    private fun majority(ops: List<DiffOp>, start: Int, end: Int): DiffOp {
        val counts = HashMap<DiffOp, Int>()
        for (i in start until end.coerceAtMost(ops.size)) {
            if (ops[i] == DiffOp.DELETE) continue
            counts[ops[i]] = (counts[ops[i]] ?: 0) + 1
        }
        var best = DiffOp.KEEP
        var bestCount = -1
        for ((op, count) in counts) {
            if (count > bestCount) {
                best = op
                bestCount = count
            }
        }
        return best
    }

    private fun paint(
        builder: SpannableStringBuilder,
        op: DiffOp,
        start: Int,
        end: Int,
        colors: IntArray,
    ) {
        if (end <= start) return
        val color = when (op) {
            DiffOp.KEEP -> colors[0]
            DiffOp.PENDING -> colors[1]
            DiffOp.INSERT -> colors[2]
            DiffOp.DELETE -> colors[3]
        }
        builder.setSpan(ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (op == DiffOp.DELETE) {
            builder.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
