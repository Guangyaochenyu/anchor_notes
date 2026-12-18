package com.anchornotes.app

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout

/**
 * 纵向百分比布局：除视频外的各行按屏高的百分比分配；
 * 视频行宽等于屏宽、高保持原始比例，权重在 onMeasure 里按实际宽高算出来，
 * 文本区拿走剩下的部分，这样各行比例不随视频高度变化。
 */
class VideoColumnLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : LinearLayout(context, attrs) {

    /** 视频视图。 */
    var videoView: View? = null

    /** 占满剩余空间的视图（文本区）。 */
    var fillView: View? = null

    /** 视频宽高比（宽 / 高）；0 表示还没读到。 */
    var videoAspect = 0f

    private var fillBaseWeight = -1f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val video = videoView
        val fill = fillView
        if (video != null && fill != null && width > 0 && height > 0 && videoAspect > 0f) {
            if (fillBaseWeight < 0f) {
                fillBaseWeight = (fill.layoutParams as LayoutParams).weight
            }
            // 视频高 = 宽 / 宽高比；换成与其它行同一套权重（总权重 100 对应整个屏高）
            val videoWeight = width / videoAspect * 100f / height
            setWeight(video, videoWeight)
            setWeight(fill, (fillBaseWeight - videoWeight).coerceAtLeast(0f))
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun setWeight(view: View, weight: Float) {
        val lp = view.layoutParams as LayoutParams
        if (lp.weight != weight) {
            lp.weight = weight
        }
    }
}
