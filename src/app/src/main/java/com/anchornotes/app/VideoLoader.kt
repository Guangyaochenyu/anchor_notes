package com.anchornotes.app

import android.util.Log
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 下载中的视频。
 *
 * 放在单例里：手机内存紧的时候，系统会把这个页面重建一遍（进程还在）。
 * 重建之后下载线程照样在跑，这边得记得下到哪儿了，页面才能接着显示、接着播。
 */
object VideoLoader {

    private const val TAG = "AnchorNotes"

    /** 正在下的文件名（放在视频目录里）。 */
    @Volatile
    var name: String? = null
        private set

    /** 正在下的文件。 */
    @Volatile
    var file: File? = null
        private set

    /** 已经下了多少字节。 */
    @Volatile
    var downloaded = 0L
        private set

    /** 一共多大字节。 */
    @Volatile
    var total = 0L
        private set

    /** 还在下吗。 */
    @Volatile
    var growing = false
        private set

    /** 下完了（文件已经改了名）。 */
    @Volatile
    var done = false
        private set

    /** 视频信息。 */
    @Volatile
    var video: BilibiliVideo.Video? = null
        private set

    /** 视频标题。 */
    @Volatile
    var title = ""
        private set

    /** 视频时长（秒）。 */
    @Volatile
    var durationSec = 0
        private set

    /** 页面那边要知道的。 */
    interface Callback {
        /** 下载进度。 */
        fun onProgress(done: Long, total: Long)

        /** 下完了。 */
        fun onReady(file: File)

        /** 失败了。 */
        fun onFailed(message: String)
    }

    /** 叫停这次下载。 */
    @Volatile
    private var cancelled = false

    /** 现在管这件事的页面。 */
    @Volatile
    var callback: Callback? = null

    private val progressWatchers = CopyOnWriteArrayList<(Long, Long) -> Unit>()

    /** 谁要看进度。 */
    fun addProgressWatcher(watcher: (Long, Long) -> Unit) {
        progressWatchers += watcher
    }

    fun removeProgressWatcher(watcher: (Long, Long) -> Unit) {
        progressWatchers -= watcher
    }

    /** 这个视频还在下吗（图片服务器问的）。 */
    fun isGrowing(): Boolean = growing

    /** 这个视频一共多大（图片服务器问的）。 */
    fun totalOf(): Long = total

    /**
     * 开始下载。
     *
     * 文件刚摆出来就让服务器知道它还在长：读的人要等着，下多少给多少。
     * 返回 false 表示一开始就失败了。
     */
    fun start(video: BilibiliVideo.Video, stream: BilibiliVideo.Stream, dir: File): Boolean {
        val target = File(dir, BilibiliVideo.cacheNameOf(video.query))
        if (target.name.isEmpty()) return false
        try {
            dir.mkdirs()
            val part = File(dir, target.name + ".part")
            if (!part.exists()) part.createNewFile()
        } catch (t: Throwable) {
            Log.w(TAG, "建视频文件失败：" + t.message)
            return false
        }
        cancelled = false
        name = target.name
        file = target
        total = stream.sizeBytes
        downloaded = 0L
        growing = true
        done = false
        this.video = video
        title = video.title
        durationSec = video.durationSec
        Thread {
            val ok = BilibiliVideo.download(
                stream,
                target,
                onProgress = { got, all ->
                    downloaded = got
                    total = all
                    for (w in progressWatchers) {
                        try {
                            w(got, all)
                        } catch (_: Throwable) {
                        }
                    }
                },
                isCancelled = { cancelled },
            )
            growing = false
            done = ok
            if (ok && target.exists()) total = target.length()
            if (ok) {
                val cb = callback
                if (cb != null) {
                    try {
                        cb.onReady(target)
                    } catch (t: Throwable) {
                        Log.w(TAG, "通知下载完成失败：" + t.message)
                    }
                }
            } else if (!cancelled) {
                val cb = callback
                if (cb != null) {
                    try {
                        cb.onFailed("下载失败，点视频重试")
                    } catch (_: Throwable) {
                    }
                }
            }
        }.apply {
            isDaemon = true
            name = "video-download"
            start()
        }
        return true
    }

    /** 停下当前下载（比如换了视频）。 */
    fun stop() {
        cancelled = true
        growing = false
        done = false
        name = null
        file = null
        downloaded = 0L
        total = 0L
        video = null
        title = ""
        durationSec = 0
    }

    /** 页面重建后，把之前下的接着用。 */
    fun currentName(): String? = if (growing || done) name else null
}
