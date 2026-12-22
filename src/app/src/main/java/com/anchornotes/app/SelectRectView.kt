package com.anchornotes.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * 选框：在画面上拖出一个矩形。
 *
 * 拖动手指画框，框里的部分就是要塞进笔记的那一块。
 */
class SelectRectView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    private val border = Paint().apply {
        color = 0xFF4DD0E1.toInt()
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }

    private val shade = Paint().apply {
        color = 0x66000000.toInt()
    }

    private var startX = 0f
    private var startY = 0f
    private var dragging = false

    /** 框出来的矩形。 */
    var rect = RectF()
        private set

    /** 有没有框出东西来。 */
    val hasRect: Boolean get() = rect.width() > 4f && rect.height() > 4f

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!hasRect) return
        canvas.drawRect(0f, 0f, width.toFloat(), rect.top, shade)
        canvas.drawRect(0f, rect.bottom, width.toFloat(), height.toFloat(), shade)
        canvas.drawRect(0f, rect.top, rect.left, rect.bottom, shade)
        canvas.drawRect(rect.right, rect.top, width.toFloat(), rect.bottom, shade)
        canvas.drawRect(rect, border)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                startY = event.y
                dragging = true
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) {
                    rect = RectF(
                        min(startX, event.x),
                        min(startY, event.y),
                        max(startX, event.x),
                        max(startY, event.y),
                    )
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
