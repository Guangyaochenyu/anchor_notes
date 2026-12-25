package com.anchornotes.app

import android.util.Base64
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element

/**
 * WebDAV 的网络请求：这一层才联网。
 *
 * 上一层的 WebDavSync 决定「该传哪些、该拿哪些」，这一层只管把请求发出去。
 * 分开是为了让「什么时候该同步」这件事能单独测，不碰网络。
 *
 * 说的都是 WebDAV 的标准动作：
 * - PROPFIND 列目录，问每个文件什么时候改的、多大；
 * - PUT 写文件，GET 读文件，MKCOL 建文件夹。
 */
object WebDavClient {

    /** 超时：网盘慢一点是常事，别二十秒就放弃。 */
    private const val TIMEOUT_MS = 30000L

    /** 笔记正文都是 Markdown。 */
    private val MEDIA_MD = "text/markdown; charset=utf-8".toMediaType()

    /**
     * HTTP 客户端：整个进程共用一个。
     *
     * 这里没用 HttpURLConnection，原因很实在：
     * 它把方法名限死在 OPTIONS/GET/HEAD/POST/PUT/DELETE/TRACE/PATCH 这一串里，
     * 一设 PROPFIND 就抛 ProtocolException。而 PROPFIND 是 WebDAV 列目录的命根子，
     * 用它整个同步就是废的——本地测不出来，一上真机就露馅。
     * OkHttp 不挑方法，PROPFIND、PROPPATCH 这些照样发得出去。
     */
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .readTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .writeTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
    }

    /** 一次请求的结果。 */
    class Result(
        /** 状态码：2xx 才算成了。 */
        val code: Int,
        /** 正文。 */
        val body: String,
    ) {
        /** 成没成。 */
        fun ok(): Boolean = code in 200..299
    }

    /**
     * 发一个请求。
     *
     * 出了错不抛异常，返回 code = -1：网盘连不上是常事，
     * 不该让整个 App 崩在半路上。
     */
    fun request(
        config: WebDavSync.Config,
        method: String,
        url: String,
        body: String?,
        headers: Map<String, String> = emptyMap(),
    ): Result {
        return try {
            val builder = Request.Builder().url(url)
            builder.header("Authorization", basicAuth(config.user, config.password))
            for ((k, v) in headers) builder.header(k, v)
            if (body == null) {
                builder.method(method, null)
            } else {
                builder.method(method, body.toByteArray(Charsets.UTF_8).toRequestBody(MEDIA_MD))
            }
            client.newCall(builder.build()).execute().use { resp ->
                Result(resp.code, resp.body?.string() ?: "")
            }
        } catch (t: Throwable) {
            Result(-1, t.message ?: "")
        }
    }

    /** Basic 认证：账号密码拼一起，Base64 编码。 */
    fun basicAuth(user: String, password: String): String {
        val raw = (user + ":" + password).toByteArray(Charsets.UTF_8)
        return "Basic " + Base64.encodeToString(raw, Base64.NO_WRAP)
    }

    /** 列目录：PROPFIND。 */
    fun list(config: WebDavSync.Config): List<WebDavSync.RemoteFile> {
        val body = "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
            "<d:propfind xmlns:d=\"DAV:\"><d:prop>" +
            "<d:getlastmodified/><d:getcontentlength/></d:prop></d:propfind>"
        val url = WebDavSync.url(config, config.folder.trim().trim('/'))
        val r = request(config, "PROPFIND", url, body, mapOf("Depth" to "1"))
        if (!r.ok()) return emptyList()
        val out = ArrayList<WebDavSync.RemoteFile>()
        for (f in parseList(r.body)) {
            // 服务器回的地址带着它自己那一段路径（/dav/ 之类），
            // 本地记的是相对路径，这里去掉那一段，两边才对得上。
            out.add(
                WebDavSync.RemoteFile(
                    WebDavSync.relativeToBase(config.baseUrl, f.path),
                    f.modifiedAt,
                    f.size,
                )
            )
        }
        return out
    }

    /** 建文件夹：已经存在就当成了。 */
    fun ensureFolder(config: WebDavSync.Config): Boolean {
        val url = WebDavSync.url(config, config.folder.trim().trim('/'))
        val r = request(config, "MKCOL", url, null)
        // 405 是「方法不允许」，意思就是文件夹已经在了
        return r.ok() || r.code == 405 || r.code == 301
    }

    /** 上传一份。 */
    fun put(config: WebDavSync.Config, path: String, body: String): Boolean {
        val r = request(config, "PUT", WebDavSync.url(config, path), body)
        return r.ok()
    }

    /** 下载一份。 */
    fun get(config: WebDavSync.Config, path: String): Result {
        return request(config, "GET", WebDavSync.url(config, path), null)
    }

    /**
     * 解析 PROPFIND 的回应：拿到每个文件的路径、修改时间、大小。
     *
     * 有些服务器回的 namespace 不标准，所以带前缀的、不带前缀的都找一遍。
     */
    fun parseList(xml: String): List<WebDavSync.RemoteFile> {
        val out = ArrayList<WebDavSync.RemoteFile>()
        try {
            val factory = DocumentBuilderFactory.newInstance()
            factory.isNamespaceAware = true
            val doc = factory.newDocumentBuilder().parse(xml.byteInputStream())
            val nodes = doc.getElementsByTagNameNS("DAV:", "response")
            val count = if (nodes.length > 0) nodes.length else doc.getElementsByTagName("response").length
            for (i in 0 until count) {
                val el = (if (nodes.length > 0) nodes.item(i) else doc.getElementsByTagName("response").item(i)) as? Element ?: continue
                val href = textOf(el, "href") ?: continue
                val last = textOf(el, "getlastmodified") ?: ""
                val len = textOf(el, "getcontentlength") ?: "0"
                val path = decodePath(href)
                // 目录本身不算文件
                if (path.endsWith("/")) continue
                out.add(WebDavSync.RemoteFile(path, parseTime(last), len.toLongOrNull() ?: 0L))
            }
        } catch (_: Throwable) {
        }
        return out
    }

    /** 在某个元素里找一个子节点的值。 */
    private fun textOf(el: Element, name: String): String? {
        val ns = el.getElementsByTagNameNS("DAV:", name)
        if (ns.length > 0) return ns.item(0)?.textContent
        val plain = el.getElementsByTagName(name)
        if (plain.length > 0) return plain.item(0)?.textContent
        return null
    }

    /** 地址里的百分号编码解回来，前面那条斜杠也去掉。 */
    fun decodePath(href: String): String {
        var p = href.trim()
        try {
            p = URLDecoder.decode(p, "UTF-8")
        } catch (_: Throwable) {
        }
        while (p.startsWith("/")) p = p.substring(1)
        return p
    }

    /** HTTP 的日期格式：Wed, 25 Dec 2026 10:00:00 GMT。 */
    fun parseTime(text: String): Long {
        if (text.isBlank()) return 0L
        try {
            val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US)
            fmt.timeZone = TimeZone.getTimeZone("GMT")
            return fmt.parse(text)?.time ?: 0L
        } catch (_: Throwable) {
        }
        return 0L
    }
}
