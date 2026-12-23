package com.anchornotes.app

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import java.io.BufferedOutputStream
import java.io.BufferedReader
import java.io.FileInputStream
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
class ImageServer(private val dir: File, private val videoDir: File = dir) {

    companion object {
        const val HOST = "127.0.0.1"
        const val PORT_FIRST = 8765
        const val PORT_LAST = 8785

        /** 图片目录最多留多少张。 */
        const val KEEP_PNG = 200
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
     * 视频的地址：给播放器用。
     *
     * 文件还在下的时候这个地址照样能播：下多少给多少。
     */
    fun videoUrlOf(name: String): String = "${baseUrl()}/video/$name"

    /** 这个视频还在下吗：下到哪儿了问 VideoLoader。 */
    private fun isVideoGrowing(name: String): Boolean = VideoLoader.isGrowing()

    /** 这个视频一共多大。 */
    private fun totalOf(name: String): Long = VideoLoader.totalOf()

    /**
     * 存一张图，返回它的地址。
     *
     * 名字带序号和时间，不会互相覆盖。
     *
     * 图上写着什么另存一份：模型把地址写坏时，靠这个把图认回来。
     */
    fun save(bitmap: Bitmap, prefix: String, note: String = ""): String {
        val name = "$prefix-${System.currentTimeMillis()}-${counter.incrementAndGet()}.png"
        val file = File(dir, name)
        return try {
            file.outputStream().use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            if (note.isNotBlank()) {
                try {
                    File(dir, name + ".txt").writeText(note)
                } catch (e: IOException) {
                    Log.w(TAG, "写图注失败：" + e.message)
                }
            }
            prune(KEEP_PNG)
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

    /**
     * 现在存着的图：文件名、地址，还有图上写着什么。
     *
     * 图注存在同名的一个 txt 里，所以重开应用也还在。
     */
    fun shots(): List<ImageServer.Shot> {
        val files = dir.listFiles() ?: return emptyList()
        val out = ArrayList<ImageServer.Shot>()
        for (file in files) {
            if (!file.isFile || !file.name.endsWith(".png")) continue
            val side = File(dir, file.name + ".txt")
            val note = if (side.exists()) {
                try {
                    side.readText().trim()
                } catch (e: Throwable) {
                    ""
                }
            } else {
                ""
            }
            out.add(ImageServer.Shot(file.name, urlOf(file.name), note))
        }
        return out
    }

    /** 图目录里的一张图。 */
    data class Shot(val name: String, val url: String, val note: String)

    /**
     * 图太多会占地方：只留最近这些张。
     *
     * 一节课截不了这么多，留够用的就行。
     */
    fun prune(keep: Int) {
        val files = dir.listFiles()?.filter { it.isFile && it.name.endsWith(".png") } ?: return
        if (files.size <= keep) return
        val drop = files.sortedBy { it.lastModified() }.take(files.size - keep)
        for (file in drop) {
            try {
                file.delete()
                File(dir, file.name + ".txt").delete()
            } catch (e: Throwable) {
                Log.w(TAG, "删旧图失败：" + e.message)
            }
        }
    }

    fun list(): List<String> {
        val files = dir.listFiles() ?: return emptyList()
        return files.filter { it.isFile && it.name.endsWith(".png") }.map { it.name }.sorted()
    }

    /** 处理一个请求。 */
    private fun serve(client: Socket) {
        try {
            client.use {
                val reader = it.getInputStream().bufferedReader()
                val request = reader.readLine() ?: return
                val headers = readHeaders(reader)
                val path = request.split(" ").getOrNull(1) ?: return
                Log.i(TAG, "图片请求：" + path)
                if (path == "/" || path.startsWith("/?")) {
                    writeIndex(it)
                    return
                }
                // 视频：文件还在下的时候也照样给
                if (path.startsWith("/video/")) {
                    serveVideo(it, path.substringAfter("/video/").substringBefore("?"), headers)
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

    /** 把请求头读完：视频那边要看出播放器从哪儿开始读。 */
    private fun readHeaders(reader: BufferedReader): Map<String, String> {
        val headers = HashMap<String, String>()
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            val i = line.indexOf(':')
            if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        return headers
    }

    /**
     * 回一个视频。
     *
     * 播放器会带 Range 来问「从第几个字节开始」。
     * 文件还在下的时候，读到末尾要等着：下多了再接着给，
     * 不然播放器会以为视频放完了。
     */
    private fun serveVideo(client: Socket, name: String, headers: Map<String, String>) {
        if (name.isEmpty() || name.contains("..")) {
            writeText(client, "404 没有这个视频")
            return
        }
        if (!videoFile(name).exists() && VideoLoader.isGrowing()) {
            // 文件刚摆出来播放器就连上来了：等它出现
            var waited = 0
            while (waited < 10000 && !videoFile(name).exists()) {
                try {
                    Thread.sleep(200)
                } catch (_: InterruptedException) {
                    break
                }
                waited += 200
            }
        }
        if (!videoFile(name).exists()) {
            Log.w(TAG, "视频没有：" + name)
            writeText(client, "404 没有这个视频")
            return
        }
        val total = totalOf(name)
        val size = if (total > 0L) total else videoFile(name).length()
        var start = 0L
        val range = headers["range"] ?: ""
        if (range.startsWith("bytes=")) {
            val spec = range.removePrefix("bytes=").substringBefore('-').trim()
            start = spec.toLongOrNull() ?: 0L
        }
        val head = StringBuilder()
        if (start > 0L) {
            head.append("HTTP/1.1 206 Partial Content\r\n")
            head.append("Content-Range: bytes ").append(start).append('-')
                .append((size - 1).coerceAtLeast(start)).append('/').append(size).append("\r\n")
        } else {
            head.append("HTTP/1.1 200 OK\r\n")
        }
        head.append("Content-Type: video/mp4\r\n")
        head.append("Content-Length: ").append((size - start).coerceAtLeast(0L)).append("\r\n")
        head.append("Accept-Ranges: bytes\r\n")
        head.append("Cache-Control: no-cache\r\n\r\n")
        val out = BufferedOutputStream(client.getOutputStream())
        out.write(head.toString().toByteArray())
        out.flush()
        var offset = start
        while (offset < size) {
            val file = videoFile(name)
            if (!file.exists()) break
            val available = file.length()
            if (offset >= available) {
                // 到了现在下到的位置：还在下就等着
                if (!isVideoGrowing(name)) break
                try {
                    Thread.sleep(300)
                } catch (_: InterruptedException) {
                    break
                }
                continue
            }
            FileInputStream(file).use { input ->
                input.skip(offset)
                val buf = ByteArray(128 * 1024)
                while (offset < size) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    val len = minOf(n.toLong(), size - offset).toInt()
                    out.write(buf, 0, len)
                    offset += len
                }
            }
            out.flush()
            if (!isVideoGrowing(name) && offset >= videoFile(name).length()) break
        }
        out.flush()
    }

    /** 视频文件：下到一半的是 .part，下完了改了名。 */
    private fun videoFile(name: String): File {
        val part = File(videoDir, name + ".part")
        return if (part.exists()) part else File(videoDir, name)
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
