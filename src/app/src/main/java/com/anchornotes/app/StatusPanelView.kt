package com.anchornotes.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View

/** 设备状态条：5 个并排的白底带边框的框，每框一条实时曲线，框内下沿写名称和数值。 */
class StatusPanelView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val history = Array(SLOTS) { FloatArray(CAPACITY) }
    private val head = IntArray(SLOTS)
    private val filled = IntArray(SLOTS)
    private var labels = Array(SLOTS) { "" }

    private val density = resources.displayMetrics.density
    private val gap = 2f * density
    private val padding = 4f * density

    private val boxPaint = Paint().apply { color = Color.parseColor("#FFFFFF") }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9E9E9E")
        style = Paint.Style.STROKE
        strokeWidth = density
    }
    private val linePaints = LINE_COLORS.map { color ->
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = 1.5f * density
        }
    }
    private val fillPaints = LINE_COLORS.map { color ->
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            alpha = 56
        }
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#212121")
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            10f,
            resources.displayMetrics,
        )
    }

    private val box = RectF()
    private val linePath = Path()
    private val fillPath = Path()

    /** 追加一帧采样并重绘。 */
    fun push(values: FloatArray, labels: Array<String>) {
        for (i in 0 until SLOTS) {
            history[i][head[i]] = values[i].coerceIn(0f, 1f)
            head[i] = (head[i] + 1) % CAPACITY
            if (filled[i] < CAPACITY) filled[i]++
        }
        this.labels = labels
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val slotWidth = w / SLOTS
        val textArea = textPaint.textSize + padding

        for (i in 0 until SLOTS) {
            box.set(i * slotWidth + gap, gap, (i + 1) * slotWidth - gap, h - gap)
            canvas.drawRect(box, boxPaint)

            val count = filled[i]
            if (count > 1) {
                val top = box.top + padding / 2f
                val bottom = box.bottom - textArea
                val usable = (bottom - top).coerceAtLeast(1f)
                linePath.reset()
                fillPath.reset()
                var lastX = box.left
                for (k in 0 until count) {
                    val index = (head[i] - count + k + CAPACITY) % CAPACITY
                    val x = box.left + box.width() * (CAPACITY - count + k) / (CAPACITY - 1).toFloat()
                    val y = bottom - usable * history[i][index]
                    if (k == 0) {
                        linePath.moveTo(x, y)
                        fillPath.moveTo(x, bottom)
                        fillPath.lineTo(x, y)
                    } else {
                        linePath.lineTo(x, y)
                        fillPath.lineTo(x, y)
                    }
                    lastX = x
                }
                fillPath.lineTo(lastX, bottom)
                fillPath.close()
                canvas.drawPath(fillPath, fillPaints[i])
                canvas.drawPath(linePath, linePaints[i])
            }

            canvas.drawRect(box, borderPaint)
            canvas.drawText(labels[i], box.left + padding, box.bottom - padding, textPaint)
        }
    }

    private companion object {
        const val SLOTS = 5
        const val CAPACITY = 100
        // 白底上用深一档的颜色，曲线才看得清
        val LINE_COLORS = intArrayOf(
            Color.parseColor("#E53935"), // CPU
            Color.parseColor("#8E24AA"), // GPU
            Color.parseColor("#2E7D32"), // MEM
            Color.parseColor("#F57F17"), // DISK
            Color.parseColor("#0288D1"), // NET
        )
    }
}
