package com.anchornotes.app

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan

/**
 * 把对比结果拼成带样式的文本：确认过的黑色、没看过的灰色、新增绿色、删除红色加删除线。
 * 在字幕服务的线程里做，界面只管把结果贴上去。
 *
 * 字的可信度不另起颜色，而是叠在颜色的透明度上：越可信的字越凝实，越不可信的越透明。
 * 透明度按 [ConfidenceLedger] 算出来的可信度换算，和颜色互不干扰：
 * 红色删除线还是红色，只是半透明；绿色新增还是绿色。
 */
object SubtitleRender {

    /** 最低的不透明度：完全看不见也不行，得让人知道这儿有个字。 */
    const val MIN_ALPHA = 72

    /**
     * [colors] 依次是：确认过、没看过、新增、删除。
     * [confidence] 是逐字的可信度（0..1），和 spans 里的文字一一对应；没有就当全都可信。
     */
    fun build(
        spans: List<DiffSpan>,
        colors: IntArray,
        confidence: FloatArray? = null,
    ): SpannableStringBuilder {
        val builder = SpannableStringBuilder()
        // 公式要跨片段找：模型常常只插入两头的 $，中间是保留的原文，甚至还有被删掉的字，
        // 所以所有片段先拼成一整段再找公式，删掉的字照样红色加删除线显示。
        val runText = StringBuilder()
        val runOps = ArrayList<DiffOp>()
        val runConf = ArrayList<Float>()
        for (span in spans) {
            val at = runConf.size
            runText.append(span.text)
            repeat(span.text.length) { runOps.add(span.op) }
            if (confidence != null) {
                for (i in span.text.indices) {
                    val index = at + i
                    runConf.add(if (index < confidence.size) confidence[index] else 1f)
                }
            } else {
                repeat(span.text.length) { runConf.add(1f) }
            }
        }
        flushRun(builder, runText, runOps, runConf, colors)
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
        runConf: MutableList<Float>,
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
                    val confidence = average(runConf, ranged.start, ranged.end)
                    paint(builder, majority(runOps, ranged.start, ranged.end), start, end, colors, confidence)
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
                val alpha = alphaOf(runConf[i])
                var j = i + 1
                while (j < ranged.end && runOps[j] == op && alphaOf(runConf[j]) == alpha) j++
                val to = (from + (j - i)).coerceAtMost(end)
                paint(builder, op, from, to, colors, runConf[i])
                from = to
                i = j
            }
        }
        runText.setLength(0)
        runOps.clear()
        runConf.clear()
    }

    /** 一段里的平均可信度：公式整段上色时用。 */
    private fun average(conf: List<Float>, start: Int, end: Int): Float {
        if (end <= start) return 1f
        var sum = 0f
        for (i in start until end.coerceAtMost(conf.size)) sum += conf[i]
        return sum / (end - start)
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
        confidence: Float,
    ) {
        if (end <= start) return
        val color = when (op) {
            DiffOp.KEEP -> colors[0]
            DiffOp.PENDING -> colors[1]
            DiffOp.INSERT -> colors[2]
            DiffOp.DELETE -> colors[3]
        }
        builder.setSpan(
            ForegroundColorSpan(withAlpha(color, alphaOf(confidence))),
            start,
            end,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        if (op == DiffOp.DELETE) {
            builder.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    /** 可信度换算成不透明度：越可信越不透明。 */
    private fun alphaOf(confidence: Float): Int {
        val value = confidence.coerceIn(0f, 1f)
        return (MIN_ALPHA + (255 - MIN_ALPHA) * value).toInt().coerceIn(MIN_ALPHA, 255)
    }

    /** 给颜色套一个不透明度：颜色本身不变，只改透明。 */
    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or (alpha shl 24)
}