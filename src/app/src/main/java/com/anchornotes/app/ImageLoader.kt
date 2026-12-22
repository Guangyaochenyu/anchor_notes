package com.anchornotes.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * 按地址取图。
 *
 * 截图存在本机的小型服务器上，这里把它取回来变成位图。
 * 取过的图留在内存里，下次渲染直接用；没取到就等后台取，取好了再通知重画。
 */
object ImageLoader {

    private const val TAG = "AnchorNotes"

    /** 取过的图：最多留这么多张，旧的丢出去，别把内存吃满。 */
    private const val CACHE_MAX = 32

    /** 取过的图。 */
    private val cache: MutableMap<String, Bitmap> =
        java.util.Collections.synchronizedMap(
            object : LinkedHashMap<String, Bitmap>(CACHE_MAX, 0.75f, true) {
                override fun removeEldestEntry(
                    eldest: MutableMap.MutableEntry<String, Bitmap>?,
                ): Boolean = size > CACHE_MAX
            },
        )

    /** 等同一张图的人。 */
    private val waiting = ConcurrentHashMap<String, MutableList<() -> Unit>>()

    private val pool = Executors.newFixedThreadPool(2) { runnable ->
        Thread(runnable, "image-loader").apply { isDaemon = true }
    }

    /** 已经取到的图。 */
    fun cached(url: String): Bitmap? = cache[url]

    /**
     * 取一张图。取到了回调一次，取好了也会回调一次。
     */
    fun load(url: String, done: () -> Unit) {
        if (cache.containsKey(url)) {
            done()
            return
        }
        val list = waiting.getOrPut(url) { ArrayList() }
        synchronized(list) { list.add(done) }
        pool.submit {
            val bitmap = fetch(url)
            if (bitmap != null) {
                cache[url] = bitmap
            } else {
                Log.w(TAG, "取图失败：" + url)
            }
            val pending = waiting.remove(url)
            if (pending != null) {
                synchronized(pending) { pending.forEach { it() } }
            }
        }
    }

    /** 真的去取。 */
    /** 图片目录：取图时先看本机有没有。 */
    @Volatile
    private var dir: File? = null

    /** 告诉取图器图片存在哪。 */
    fun useDir(directory: File) {
        dir = directory
    }

    /**
     * 真的去取。
     *
     * 笔记里的图地址是图片服务器给的，先看本机有没有这个文件：
     * 直接读文件比绕一圈网络快，也不会被明文流量策略拦掉。
     */
    private fun fetch(url: String): Bitmap? {
        val name = LocalImages.fileName(url)
        val local = dir?.let { d -> if (name != null) File(d, LocalImages.decode(name)) else null }
        if (local != null && local.exists()) {
            try {
                val bytes = local.readBytes()
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bitmap != null) return bitmap
            } catch (e: Throwable) {
                Log.w(TAG, "读本机图片失败：" + name)
            }
        }
        return try {
            val connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = 8000
            connection.readTimeout = 8000
            connection.inputStream.use { input ->
                val bytes = input.readBytes()
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        } catch (e: Throwable) {
            null
        }
    }
}
