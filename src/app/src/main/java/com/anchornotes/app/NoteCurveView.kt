package com.anchornotes.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View

/**
 * 笔记内容密度：横轴是视频时间，纵轴是那一秒有多少条笔记用到了它的素材。
 *
 * 每个秒都从 0 起步：一条笔记用到了哪一秒的素材，那一秒就 +1。
 * 讲得密的地方，一秒里好几条笔记都用到了，格子就高；
 * 讲得浅的地方几乎不加，格子贴着底。
 *
 * 曲线是抹圆过的：一秒一秒的尖峰连成线，再用贝塞尔把它抹滑。
 * 橙色竖线是当前播放位置，竖线上的点是那一刻的密度。
 */
class NoteCurveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    /** 视频总长（毫秒）。 */
    private var durationMs = 0L

    /** 每秒有多少条笔记用到了这一秒的素材。 */
    private var density = IntArray(0)

    /** 抹圆过的密度：尖峰连成线用。 */
    private var smoothed = FloatArray(0)

    /** 最高能到多少。 */
    private var peak = 1f

    /** 最密的那一秒有几条（纵轴是相对的，个数写在这儿）。 */
    private var peakCount = 0

    /** 当前播放位置（毫秒）。 */
    private var positionMs = 0L

    private val densityScale = resources.displayMetrics.density
    private val padding = 3f * densityScale

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0288D1")
        style = Paint.Style.STROKE
        strokeWidth = 2f * densityScale
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#0288D1")
        alpha = 36
    }
    private val referencePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#BDBDBD")
        style = Paint.Style.STROKE
        strokeWidth = densityScale
        pathEffect = DashPathEffect(floatArrayOf(4f * densityScale, 4f * densityScale), 0f)
    }
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F57F17")
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * densityScale
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F57F17")
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9E9E9E")
        style = Paint.Style.STROKE
        strokeWidth = densityScale
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#37474F")
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            10f,
            resources.displayMetrics,
        )
    }

    private val path = Path()
    private val fill = Path()
    private val points = FloatArray(MAX_POINTS * 2)

    /** 视频有多长：横轴的范围。 */
    fun setDuration(durationMs: Long) {
        if (durationMs == this.durationMs) return
        this.durationMs = durationMs
        rebuild()
        invalidate()
    }

    /** 换一批密度：每一秒有多少条笔记用到了它。 */
    fun setDensity(density: IntArray) {
        this.density = density
        rebuild()
        invalidate()
    }

    /** 当前播放位置：竖线跟着它走。 */
    fun setPosition(ms: Long) {
        if (ms == positionMs) return
        positionMs = ms
        invalidate()
    }

    /** 第 [sec] 秒的原始密度：这一秒有多少条笔记用到了它。 */
    fun rawAt(sec: Int): Int {
        if (sec < 0 || sec >= density.size) return 0
        return density[sec]
    }

    /**
     * 一个值在图上占多高（相对可用高度）。
     *
     * 最高的一点永远只到九成：不管这一节课的内容多稀或多密，
     * 都能一眼看出哪儿最密。
     */
    fun heightRatio(value: Float): Float {
        if (peak <= 0f) return 0f
        return (value / peak) * PEAK_RATIO
    }

    /** 第 [sec] 秒的密度：附近几秒的平均，尖峰才连得成线。 */
    fun valueAt(sec: Int): Float {
        if (sec < 0 || sec >= smoothed.size) return 0f
        return smoothed[sec]
    }

    /** 抹圆：附近这么多秒算在一起。 */
    private fun windowSeconds(): Int {
        val total = (durationMs / 1000).toInt()
        if (total <= 0) return 1
        return maxOf(1, total / 600)
    }


    /** 密度变了就重新抹一遍。 */
    private fun rebuild() {
        if (density.isEmpty()) {
            smoothed = FloatArray(0)
            peak = 0f
            return
        }
        val w = windowSeconds()
        val out = FloatArray(density.size)
        var top = 0f
        for (s in density.indices) {
            var sum = 0
            var cnt = 0
            for (k in (s - w)..(s + w)) {
                if (k < 0 || k >= density.size) continue
                sum += density[k]
                cnt++
            }
            out[s] = if (cnt == 0) 0f else sum.toFloat() / cnt
            if (out[s] > top) top = out[s]
        }
        smoothed = out
        // 纵轴按最高点定标：不管多稀，最高的地方都能到九成高
        peak = top
        var busiest = 0
        for (v in density) if (v > busiest) busiest = v
        peakCount = busiest
    }

    /** 有内容的那几秒，平均是多少。 */
    private fun averageValue(): Float {
        var sum = 0
        var cnt = 0
        for (v in density) {
            if (v <= 0) continue
            sum += v
            cnt++
        }
        return if (cnt == 0) 0f else sum.toFloat() / cnt
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        canvas.drawRect(padding, padding, w - padding, h - padding, borderPaint)
        val textHeight = textPaint.textSize
        val left = padding * 2
        val right = w - padding * 2
        val top = padding * 2
        val bottom = h - padding * 2 - textHeight
        if (right <= left || bottom <= top) return

        val total = durationMs
        val scale = if (total > 0) (right - left) / total.toFloat() else 0f

        if (total > 0 && density.isNotEmpty()) {
            // 曲线：每秒有多少条笔记用到了它
            // 采样按秒走：短短几秒的尖峰才不会被漏掉
            val seconds = (total / 1000).toInt().coerceAtLeast(1)
            val samples = minOf(MAX_POINTS, seconds + 1).coerceAtLeast(2)
            var count = 0
            for (i in 0 until samples) {
                val t = total * i / (samples - 1)
                val x = left + scale * t
                val v = valueAt((t / 1000).toInt())
                val y = bottom - (bottom - top) * heightRatio(v)
                points[count++] = x
                points[count++] = y
            }
            path.reset()
            fill.reset()
            path.moveTo(points[0], points[1])
            fill.moveTo(points[0], bottom)
            fill.lineTo(points[0], points[1])
            var prevX = points[0]
            var prevY = points[1]
            var i = 2
            while (i + 1 < points.size) {
                val x = points[i]
                val y = points[i + 1]
                val mid = (prevX + x) / 2f
                path.cubicTo(mid, prevY, mid, y, x, y)
                fill.cubicTo(mid, prevY, mid, y, x, y)
                prevX = x
                prevY = y
                i += 2
            }
            fill.lineTo(prevX, bottom)
            fill.close()
            canvas.drawPath(fill, fillPaint)
            canvas.drawPath(path, linePaint)
            // 参照线：进了笔记的内容，平均有多密
            val avg = averageValue()
            if (avg > 0f) {
                val y = bottom - (bottom - top) * heightRatio(avg)
                canvas.drawLine(left, y, right, y, referencePaint)
            }
            // 当前播放位置
            val px = left + scale * positionMs.coerceIn(0L, total)
            val now = valueAt((positionMs / 1000).toInt())
            val py = bottom - (bottom - top) * heightRatio(now)
            canvas.drawLine(px, top, px, bottom, markPaint)
            canvas.drawCircle(px, py, 3.5f * densityScale, dotPaint)
        }

        val label = "此刻 " + rawAt((positionMs / 1000).toInt()) + " 条"
        canvas.drawText(label, left, h - padding * 2, textPaint)
        if (total > 0) {
            val totalLabel = "全长 " + (total / 1000) + " 秒 · 峰值 " + peakCount + " 条"
            val textWidth = textPaint.measureText(totalLabel)
            canvas.drawText(totalLabel, right - textWidth, h - padding * 2, textPaint)
        }
    }

    private companion object {
        /** 曲线最多取多少个点。 */
        const val MAX_POINTS = 600

        /** 最高的一点占可用高度的几成。 */
        const val PEAK_RATIO = 0.9f
    }
}
