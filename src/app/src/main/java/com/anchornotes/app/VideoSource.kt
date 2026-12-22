package com.anchornotes.app

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.media.MediaExtractor
import android.util.Log
import java.io.Closeable
import java.io.File

/**
 * 视频从哪儿来。
 *
 * 三种：本地下载好的文件（B 站来的）、内置资源、本机小服务器上的地址（边下边播时用）。
 * 打开方式不一样，但用起来一样：解码器拿到的都是一个能读的句柄。
 */
class VideoSource(
    private val context: Context,
    /** 下载好的本地文件；有它就用它。 */
    val file: File? = null,
    /** 内置资源的文件名；没有本地文件时才用它。 */
    val assetName: String? = null,
    /** 本机小服务器上的视频地址：边下边播时用它。 */
    val url: String? = null,
    /**
     * 数据暂时读完了，后面还有没有数据。
     *
     * 边下边播时数据是一段一段来的，读到当前末尾不算完；
     * 这个函数返回 true 表示等一会儿还有，返回 false 才是真的到底了。
     */
    val moreAvailable: (() -> Boolean)? = null,
) {

    /**
     * 开一份独立的句柄。
     *
     * 解码器之间不能共用一个 fd：共用时文件偏移会互相踩，
     * 实测有线程打不开、或者打开后轨道列表是空的。所以每个线程自己开一份。
     */
    fun open(): Handle {
        val u = url
        if (!u.isNullOrEmpty()) return Handle(null, null, u, moreAvailable)
        val f = file
        if (f != null && f.exists() && f.length() > 0L) return Handle(f, null, null, moreAvailable)
        val name = assetName ?: return Handle(null, null, null, moreAvailable)
        val fd = try {
            context.assets.openFd(name)
        } catch (t: Throwable) {
            Log.w("AnchorNotes", "打不开视频资源：" + t.message)
            null
        }
        return Handle(null, fd, null, moreAvailable)
    }

    /** 一份句柄：用完要关。 */
    class Handle(
        val file: File?,
        private val fd: AssetFileDescriptor?,
        /** 本机服务器上的地址；用它时走网络。 */
        val url: String? = null,
        private val more: (() -> Boolean)? = null,
    ) : Closeable {

        /** 这个视频在不在。 */
        val ok: Boolean
            get() = url != null || (file != null && file.exists() && file.length() > 0L) || fd != null

        /** 把视频接到解码器上。 */
        fun applyTo(extractor: MediaExtractor) {
            val u = url
            if (u != null) {
                extractor.setDataSource(u)
                return
            }
            val f = file
            if (f != null) {
                extractor.setDataSource(f.absolutePath)
                return
            }
            val d = fd ?: return
            extractor.setDataSource(d.fileDescriptor, d.startOffset, d.length)
        }

        /** 暂时没数据了：后面还有数据在来的话返回 true。 */
        fun hasMore(): Boolean = try {
            more?.invoke() == true
        } catch (t: Throwable) {
            false
        }

        override fun close() {
            try {
                fd?.close()
            } catch (_: Throwable) {
            }
        }
    }
}
