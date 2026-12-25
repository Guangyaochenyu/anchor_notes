package com.anchornotes.app

import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * B 站视频：从链接变成一个能播的文件。
 *
 * 步骤：
 * 1. 先要一个 buvid3（第一次访问给的），不然接口回 412，说你像机器人；
 * 2. 用 bvid 查视频信息：标题、时长、cid；
 * 3. 用 cid 换真正的播放地址（带签名的 CDN 链接，过期就没了）；
 * 4. 把那个地址下载到本地，播放器能播，识别也能读它的音轨。
 *
 * 视频不止内置那一个：链接可以随时换，换完重新下一次就好。
 */
object BilibiliVideo {

    /** 默认的课。链接就摆在视频那一栏里。 */
    const val DEFAULT_LINK = "https://www.bilibili.com/video/BV1GB8j6jEXR"

    /** 想要的清晰度：64 是 720P，32 是 360P。板书要看清，用 720P。 */
    const val QUALITY_720 = 64

    private const val TAG = "AnchorNotes"
    private const val UA =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Chrome/120.0.0.0 Mobile Safari/537.36"
    private const val REFERER = "https://www.bilibili.com/"

    /** 接口要带的身份：第一次访问给的 buvid3，忘了就会被拦。 */
    @Volatile
    private var buvid = ""

    /** 视频本身的信息。 */
    class Video(
        /** 查视频用的查询串：bvid=... 或 aid=...。 */
        val query: String,
        val bvid: String,
        val title: String,
        /** 分 P 的编号：换播放地址要用。 */
        val cid: Long,
        /** 时长（秒）。 */
        val durationSec: Int,
        /** 现在放的是第几 P（从 1 开始）。 */
        val page: Int = 1,
        /** 合集里的每一集：换集时用得上。 */
        val pages: List<Page> = emptyList(),
    )

    /** 合集里的一集。 */
    class Page(
        /** 第几 P（从 1 开始）。 */
        val page: Int,
        /** 这一集自己的 cid：换播放地址要用。 */
        val cid: Long,
        /** 这一集的标题。 */
        val title: String,
        /** 这一集的时长（秒）。 */
        val durationSec: Int,
    )

    /** 能下载的流。 */
    class Stream(
        /** 每一段的地址，顺着下就行。 */
        val urls: List<String>,
        /** 一共多大（字节）。 */
        val sizeBytes: Long,
        /** 清晰度编号。 */
        val quality: Int,
    )

    /**
     * 从链接里认出是哪个视频。
     *
     * 完整网址、BV 号、av 号都认；认不出来就返回空串。
     */
    fun queryOf(link: String): String {
        val s = link.trim()
        val bv = Regex("BV[0-9A-Za-z]{10}").find(s)
        if (bv != null) return "bvid=" + bv.value
        val av = Regex("av(\\d+)", RegexOption.IGNORE_CASE).find(s)
        if (av != null) return "aid=" + av.groupValues[1]
        return ""
    }

    /** 链接里那个 BV 号：显示用。 */
    fun bvidOf(link: String): String {
        val m = Regex("BV[0-9A-Za-z]{10}").find(link.trim())
        return m?.value ?: ""
    }

    /**
     * 从一段分享文字里找出 B 站链接。
     *
     * B 站分享出来的东西大概是这样：
     * 【睡前听完一本书《博弈论】】 https://b23.tv/AbCdEf 复制打开哔哩哔哩客户端立即观看
     * 里面还可能混着别的链接，所以只挑 B 站自己的。
     */
    fun linkOf(text: String): String {
        val links = URL_REGEX.findAll(text)
            .map { it.value.trimEnd('.', ',', ';', ':', ')', '）', '】', '」') }
            .toList()
        for (u in links) {
            if (u.contains("bilibili.com", true) || u.contains("b23.tv", true)) return u
        }
        for (u in links) {
            if (bvidOf(u).isNotEmpty()) return u
        }
        return links.firstOrNull() ?: ""
    }

    /**
     * 短链还原：B 站 App 分享出来的是 b23.tv 短链，跟一次跳转才是真的地址。
     *
     * 跳不动就返回原来的：后面照样能试着解析。
     */
    fun resolveShortLink(link: String): String {
        if (link.isEmpty()) return link
        var current = link
        for (hop in 0 until 5) {
            // 已经是完整地址了就不用再跳；短链一律先跟一次，还原成规范地址
            if (current.contains("bilibili.com", true) && bvidOf(current).isNotEmpty()) return current
            val next = try {
                val conn = URL(current).openConnection() as HttpURLConnection
                conn.instanceFollowRedirects = false
                conn.connectTimeout = 10000
                conn.readTimeout = 10000
                conn.setRequestProperty("User-Agent", UA)
                conn.setRequestProperty("Referer", REFERER)
                val code = conn.responseCode
                val location = conn.getHeaderField("Location")
                conn.disconnect()
                if (code in 300..399 && !location.isNullOrEmpty()) absolute(current, location) else ""
            } catch (t: Throwable) {
                Log.w(TAG, "短链跳转失败：" + t.message)
                ""
            }
            if (next.isEmpty()) break
            current = next
        }
        return current
    }

    /** 跳转地址可能是相对的，补成完整的。 */
    private fun absolute(from: String, location: String): String {
        if (location.startsWith("http://") || location.startsWith("https://")) return location
        return try {
            val base = URL(from)
            base.protocol + "://" + base.host +
                (if (location.startsWith("/")) location else "/" + location)
        } catch (t: Throwable) {
            location
        }
    }

    /** 链接到空白或中文标点为止。 */
    private val URL_REGEX = Regex("https?://[^\\s，。！？、）】」]+")

    /** 缓存文件的名字：按视频、分 P 和清晰度分。 */
    fun cacheNameOf(link: String): String {
        val bvid = bvidOf(link)
        if (bvid.isEmpty()) return ""
        // 每一集各下各的：合集课一集一个文件，不带 p 会拿上一集的缓存来放
        return bvid + "-p" + PartIndex.partOf(link).page + "-" + QUALITY_720 + ".mp4"
    }

    /** 查视频信息：标题、时长、cid。 */
    fun resolve(link: String): Video? {
        val query = queryOf(link)
        if (query.isEmpty()) return null
        val json = get("https://api.bilibili.com/x/web-interface/view?" + query, false)
        return parseView(json, query, PartIndex.partOf(link).page)
    }

    /** 换播放地址。 */
    fun stream(video: Video, quality: Int = QUALITY_720): Stream? {
        val url = "https://api.bilibili.com/x/player/playurl?" + video.query +
            "&cid=" + video.cid + "&qn=" + quality +
            "&fnval=0&platform=html5&otype=json"
        val json = get(url, false)
        return parseStream(json)
    }

    /**
     * 下载到本地。
     *
     * [onProgress] 报已经下了多少、一共多少：界面上要显示进度。
     * 先写 .part 文件，下完再改名，中途退出不会留下半个文件。
     */
    fun download(
        stream: Stream,
        target: File,
        onProgress: (Long, Long) -> Unit,
        /** 换视频的时候要能叫停。 */
        isCancelled: () -> Boolean = { false },
    ): Boolean {
        val part = File(target.parentFile, target.name + ".part")
        var done = 0L
        try {
            target.parentFile?.mkdirs()
            for (u in stream.urls) {
                val conn = open(u)
                try {
                    conn.inputStream.use { input ->
                        FileOutputStream(part, done > 0L).use { out ->
                            val buf = ByteArray(128 * 1024)
                            while (true) {
                                if (isCancelled()) {
                                    Log.w(TAG, "下载被叫停")
                                    return false
                                }
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                done += n
                                onProgress(done, stream.sizeBytes)
                            }
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            }
            if (part.exists() && part.length() > 0L) {
                if (target.exists()) target.delete()
                if (!part.renameTo(target)) {
                    Log.w(TAG, "改名失败")
                    return false
                }
            }
            return target.exists()
        } catch (t: Throwable) {
            Log.w(TAG, "下载失败：" + t.message)
            try {
                if (part.exists()) part.delete()
            } catch (_: Throwable) {
            }
            return false
        }
    }

    /** 从 view 接口的返回里读视频信息。 */
    internal fun parseView(json: String?, query: String, page: Int = 1): Video? {
        if (json.isNullOrBlank()) return null
        return try {
            val root = JSONObject(json)
            if (root.optInt("code") != 0) {
                Log.w(TAG, "查视频失败：" + root.optString("message"))
                return null
            }
            val data = root.optJSONObject("data") ?: return null
            // 合集里的每一集都带着自己的 cid：按 p 号挑那一集
            val pages = ArrayList<Page>()
            val arr = data.optJSONArray("pages")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val one = arr.optJSONObject(i) ?: continue
                    val pageCid = one.optLong("cid")
                    if (pageCid <= 0L) continue
                    pages += Page(
                        page = one.optInt("page", pages.size + 1),
                        cid = pageCid,
                        title = one.optString("part"),
                        durationSec = one.optInt("duration"),
                    )
                }
            }
            val target = pages.firstOrNull { it.page == page }
            val cid = target?.cid ?: data.optLong("cid")
            if (cid <= 0L) return null
            Video(
                query = query,
                bvid = data.optString("bvid"),
                title = target?.title?.takeIf { it.isNotBlank() } ?: data.optString("title"),
                cid = cid,
                durationSec = target?.durationSec?.takeIf { it > 0 } ?: data.optInt("duration"),
                page = page,
                pages = pages,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "视频信息读不出来：" + t.message)
            null
        }
    }

    /** 从 playurl 接口的返回里读下载地址。 */
    internal fun parseStream(json: String?): Stream? {
        if (json.isNullOrBlank()) return null
        return try {
            val root = JSONObject(json)
            if (root.optInt("code") != 0) {
                Log.w(TAG, "换播放地址失败：" + root.optString("message"))
                return null
            }
            val data = root.optJSONObject("data") ?: return null
            val durl = data.optJSONArray("durl") ?: return null
            val urls = ArrayList<String>()
            var size = 0L
            for (i in 0 until durl.length()) {
                val one = durl.optJSONObject(i) ?: continue
                val u = one.optString("url")
                if (u.isEmpty()) continue
                urls += u
                size += one.optLong("size")
            }
            if (urls.isEmpty()) return null
            Stream(urls, size, data.optInt("quality"))
        } catch (t: Throwable) {
            Log.w(TAG, "播放地址读不出来：" + t.message)
            null
        }
    }

    /** 读一个接口的返回。 */
    private fun get(url: String, needCookie: Boolean): String? {
        val headers = HashMap<String, String>()
        headers["Referer"] = REFERER
        if (needCookie) {
            val b = ensureBuvid()
            if (b.isNotEmpty()) headers["Cookie"] = "buvid3=" + b
        }
        val conn = open(url, headers)
        return try {
            val code = conn.responseCode
            if (code != 200) {
                Log.w(TAG, "接口返回 " + code + "：" + url)
                return null
            }
            conn.inputStream.bufferedReader().use { it.readText() }
        } catch (t: Throwable) {
            Log.w(TAG, "接口出错：" + t.message)
            null
        } finally {
            conn.disconnect()
        }
    }

    /** 第一次访问给的设备号：没有它接口会回 412。 */
    private fun ensureBuvid(): String {
        buvid.ifEmpty {
            val conn = open("https://api.bilibili.com/x/frontend/finger/spi", HashMap())
            try {
                val text = conn.inputStream.bufferedReader().use { it.readText() }
                val data = JSONObject(text).optJSONObject("data")
                buvid = data?.optString("b_3") ?: ""
            } catch (t: Throwable) {
                Log.w(TAG, "拿不到设备号：" + t.message)
            } finally {
                conn.disconnect()
            }
        }
        return buvid
    }

    /** 打开一个连接：带上浏览器该有的头。 */
    private fun open(url: String, headers: Map<String, String> = emptyMap()): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 20000
        conn.readTimeout = 30000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Referer", REFERER)
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        return conn
    }
}
