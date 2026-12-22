package com.anchornotes.app

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * 小型图片服务器。
 *
 * 截下来的画面存在这里，笔记里写一条 http 地址就能显示出来。
 * 只监听本机回环地址，不对外网开放。
 *
 * 端口固定在 8765 起步：端口一变，笔记里已经写下的地址就失效了。
 */
class ImageServer(private val dir: File) {

    companion object {
        const val HOST = "127.0.0.1"
        const val PORT_FIRST = 8765
        const val PORT_LAST = 8785
        private const val TAG = "AnchorNotes"

        /** 图片放在哪：应用私有目录，别的应用看不到。 */
        fun defaultDir(context: Context): File = File(context.filesDir, "img")
    }

    private var server: ServerSocket? = null
    private var worker: Thread? = null

    @Volatile
    private var running = false

    /** 绑定的端口。 */
    @Volatile
    var port: Int = 0
        private set

    /** 启动服务器。返回是否成功。 */
    fun start(): Boolean {
        if (running) return true
        if (!dir.exists() && !dir.mkdirs()) {
            Log.w(TAG, "图片目录建不出来：" + dir.path)
            return false
        }
        for (p in PORT_FIRST..PORT_LAST) {
            try {
                val socket = ServerSocket(p, 16, InetAddress.getByName(HOST))
                server = socket
                port = p
                break
            } catch (e: IOException) {
                continue
            }
        }
        val listener = server ?: return false
        running = true
        worker = Thread {
            while (running) {
                try {
                    val client = listener.accept()
                    Thread { serve(client) }.apply { isDaemon = true; start() }
                } catch (e: IOException) {
                    if (running) Log.w(TAG, "图片服务器出错：" + e.message)
                }
            }
        }.apply {
            isDaemon = true
            name = "image-server"
            start()
        }
        Log.i(TAG, "图片服务器起来了：" + baseUrl())
        return true
    }

    fun stop() {
        running = false
        try { server?.close() } catch (_: IOException) {
        }
        server = null
        worker = null
    }

    /** 服务器的根地址。 */
    fun baseUrl(): String = "http://$HOST:$port"

    /** 图片的地址。 */
    fun urlOf(name: String): String = "${baseUrl()}/img/$name"

    /**
     * 存一张图，返回它的地址。
     *
     * 名字带序号和时间，不会互相覆盖。
     */
    fun save(bitmap: Bitmap, prefix: String): String {
        val name = "$prefix-${System.currentTimeMillis()}-${counter.incrementAndGet()}.png"
        val file = File(dir, name)
        return try {
            file.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            urlOf(name)
        } catch (e: IOException) {
            Log.w(TAG, "存图失败：" + e.message)
            ""
        }
    }

    /** 从 assets 里拷一张图进来（比如测试用的 logo）。 */
    fun copyAsset(context: Context, assetPath: String, name: String): String {
        val file = File(dir, name)
        if (!file.exists()) {
            try {
                context.assets.open(assetPath).use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                }
            } catch (e: IOException) {
                Log.w(TAG, "拷素材失败：" + e.message)
                return ""
            }
        }
        return urlOf(name)
    }

    /** 已经存了哪些图。 */

    /** 按名字取图片文件：网页里要显示图的时候直接从这里读。 */
    fun fileOf(name: String): File = File(dir, LocalImages.decode(name))
    fun list(): List<String> {
        val files = dir.listFiles() ?: return emptyList()
        return files.filter { it.isFile }.map { it.name }.sorted()
    }

    /** 处理一个请求。 */
    private fun serve(client: Socket) {
        try {
            client.use {
                val input = it.getInputStream()
                val request = input.bufferedReader().readLine() ?: return
                val path = request.split(" ").getOrNull(1) ?: return
                Log.i(TAG, "图片请求：" + path)
                if (path == "/" || path.startsWith("/?")) {
                    writeIndex(it)
                    return
                }
                val name = path.substringAfter("/img/").substringBefore("?")
                if (name.isEmpty() || name.contains("..")) {
                    writeText(it, "404 没有这张图")
                    return
                }
                val file = File(dir, name)
                if (!file.exists()) {
                    Log.w(TAG, "图片没有：" + name)
                    writeText(it, "404 没有这张图")
                    return
                }
                val body = file.readBytes()
                val head = StringBuilder()
                head.append("HTTP/1.1 200 OK\r\n")
                head.append("Content-Type: image/png\r\n")
                head.append("Content-Length: ").append(body.size).append("\r\n")
                head.append("Cache-Control: no-cache\r\n\r\n")
                val out = BufferedOutputStream(it.getOutputStream())
                out.write(head.toString().toByteArray())
                out.write(body)
                out.flush()
            }
        } catch (e: IOException) {
            Log.w(TAG, "回图片出错：" + e.message)
        }
    }

    /**
     * 索引页：列出现在存了哪些图。
     *
     * 浏览器打开 http://127.0.0.1:端口 就能看到。
     */
    private fun writeIndex(client: Socket) {
        val names = list()
        val items = StringBuilder()
        for (name in names) {
            items.append("<a href=\"/img/").append(name).append("\"><img src=\"/img/")
                .append(name).append("\" width=\"240\"></a><br>")
        }
        val html = "<html><head><meta charset=\"utf-8\"><title>锚点笔记的图片</title></head>" +
            "<body><h3>锚点笔记的图片（" + names.size + " 张）</h3>" + items.toString() +
            "</body></html>"
        val body = html.toByteArray()
        val head = StringBuilder()
        head.append("HTTP/1.1 200 OK\r\n")
        head.append("Content-Type: text/html; charset=utf-8\r\n")
        head.append("Content-Length: ").append(body.size).append("\r\n\r\n")
        val out = BufferedOutputStream(client.getOutputStream())
        out.write(head.toString().toByteArray())
        out.write(body)
        out.flush()
    }

    /** 回一段文字（出错时用）。 */
    private fun writeText(client: Socket, text: String) {
        val body = text.toByteArray()
        val head = StringBuilder()
        head.append("HTTP/1.1 404 Not Found\r\n")
        head.append("Content-Type: text/plain; charset=utf-8\r\n")
        head.append("Content-Length: ").append(body.size).append("\r\n\r\n")
        val out = BufferedOutputStream(client.getOutputStream())
        out.write(head.toString().toByteArray())
        out.write(body)
        out.flush()
    }

    private val counter = java.util.concurrent.atomic.AtomicInteger(0)
}
