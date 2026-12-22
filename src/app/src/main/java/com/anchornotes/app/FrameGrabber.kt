package com.anchornotes.app

import android.app.Activity
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.Surface
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.Window

/**
 * 抓当前画面的一帧。
 *
 * 视频和摄像头都是画在 [SurfaceView] 上的，普通截图拿不到它的内容
 * （SurfaceView 单独占一层合成，普通截图只能拍到它上面盖着的东西）。
 * 所以这里用 [PixelCopy]：它是系统提供的、从合成结果里取像素的接口。
 *
 * 抽出来单独一个类是为了以后接摄像头：摄像头预览可以换成 TextureView，
 * 但这里对外只暴露"给我一帧 Bitmap"这一件事，上层不用改。
 */
class FrameGrabber {

    private val handler = Handler(Looper.getMainLooper())

    /**
     * 抓 [surfaceView] 当前的画面。
     * 结果是异步的：抓好了回调 [onResult]，抓不到回调 null。
     */
    fun grab(
        activity: Activity,
        view: View,
        onResult: (Bitmap?) -> Unit,
    ) {
        if (view is TextureView) {
            // TextureView 的当前帧直接就能拿：不用等合成，也不带上面的浮层
            val frame = try {
                view.getBitmap()
            } catch (t: Throwable) {
                null
            }
            onResult(frame)
            return
        }
        val surfaceView = view as? SurfaceView
        if (surfaceView == null) {
            onResult(null)
            return
        }
        val width = surfaceView.width
        val height = surfaceView.height
        if (width <= 0 || height <= 0) {
            onResult(null)
            return
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val surface = surfaceView.holder?.surface
        if (surface != null && surface.isValid && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // 新系统可以直接从 Surface 拷：只拷视频那一层，别的界面元素不会混进来
            PixelCopy.request(surface, bitmap, { result ->
                onResult(if (result == PixelCopy.SUCCESS) bitmap else null)
            }, handler)
            return
        }
        // 老系统只能从整个窗口拷，再按视频的位置裁
        val rect = android.graphics.Rect(0, 0, width, height)
        PixelCopy.request(activity.window, rect, bitmap, { result ->
            onResult(if (result == PixelCopy.SUCCESS) bitmap else null)
        }, handler)
    }

    /**
     * 抓当前窗口（摄像头预览用 TextureView 的时候走这里）。
     */
    fun grabWindow(activity: Activity, onResult: (Bitmap?) -> Unit) {
        val decor = activity.window?.decorView ?: return onResult(null)
        val width = decor.width
        val height = decor.height
        if (width <= 0 || height <= 0) {
            onResult(null)
            return
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val rect = android.graphics.Rect(0, 0, width, height)
        PixelCopy.request(activity.window, rect, bitmap, { result ->
            onResult(if (result == PixelCopy.SUCCESS) bitmap else null)
        }, handler)
    }

    companion object {
        private const val TAG = "AnchorNotes"

        /** 抓一帧的调试信息。 */
        fun logResult(ok: Boolean) {
            if (!ok) Log.w(TAG, "抓帧失败")
        }
    }
}