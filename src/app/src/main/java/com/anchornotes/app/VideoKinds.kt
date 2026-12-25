package com.anchornotes.app

import java.io.File

/**
 * 视频来源的辨认：给一段链接或者一个本机路径，认出它是哪来的、id 是多少、缓存该叫什么名。
 *
 * 对标 HoverNotes 的「多平台视频源」：除了 B 站，还要认 YouTube，
 * 也要认用户自己从手机里挑出来的视频文件。
 *
 * 这个文件只放纯逻辑，不碰 Android 的任何东西，也不联网：
 * 认来源、提 id、算缓存记号都能单独测。
 * 真正的下载和播放由 MainActivity 按来源分发，不用改这里。
 */
object VideoKinds {

    /**
     * 视频的来源种类。
     *
     * 中文名跟界面用词一致。
     *
     * 中文名放在 label 上、不叫 name：Enum 自带一个 name，
     * 枚举里再声明一个 name 编译不过（Translate.Lang 里踩过同一个坑）。
     * 条目名本身就是中文，所以 Kind.B站.name 拿到的也是「B站」，两处都对得上界面。
     */
    enum class Kind(val label: String) {
        /** B 站的视频。 */
        B站("B站"),

        /** YouTube 的视频。 */
        YouTube("YouTube"),

        /** 手机本机上的视频文件。 */
        本地文件("本地文件"),

        /** 认不出来的来源。 */
        未知("未知"),
    }

    /** 现在支持哪几种：认不出来的先不支持，界面上别给假希望。 */
    fun isSupported(kind: Kind): Boolean = kind != Kind.未知

    /**
     * 认出这段链接或者路径是哪来的。
     *
     * 判断顺序不能反：先看域名，再看链接里有没有 id，最后才看是不是本机文件。
     * 要是先找 id，「/storage/.../av123.mp4」这种本机文件
     * 会被里面的 av 号当成 B 站视频。
     */
    fun kindOf(link: String): Kind {
        val s = link.trim()
        if (s.isEmpty()) return Kind.未知
        val host = hostOf(s)
        if (isYoutubeHost(host)) return Kind.YouTube
        if (isBilibiliHost(host)) return Kind.B站
        if (isRemote(s)) {
            // 别的网站：只有链接里带着 B 站 id 才算 B 站
            return if (bilibiliIdOf(s) != null) Kind.B站 else Kind.未知
        }
        if (isLocal(s)) return Kind.本地文件
        if (bilibiliIdOf(s) != null) return Kind.B站
        return Kind.未知
    }

    /**
     * B 站的 id：BV 号或者 av 号，认不出返回空。
     *
     * 两种 id 都原样带着前缀（BV1GB8j6jEXR / av12345），
     * 缓存记号里一眼能看出是哪家的哪种 id。
     */
    fun bilibiliIdOf(link: String): String? {
        val s = link.trim()
        if (s.isEmpty()) return null
        val bv = BV_REGEX.find(s)
        if (bv != null) return bv.value
        val av = AV_REGEX.find(s)
        if (av != null) return "av" + av.groupValues[1]
        return null
    }

    /**
     * YouTube 的视频 id：11 位，认不出返回空。
     *
     * 认得出来的写法：watch?v=xxx、youtu.be/xxx、/embed/xxx，
     * 另外 /shorts/ 和 /live/ 也是同一套 id。
     */
    fun youtubeIdOf(link: String): String? {
        val s = link.trim()
        if (s.isEmpty()) return null
        if (!isYoutubeHost(hostOf(s))) return null
        // 最常见的一种：watch?v=xxx
        val byQuery = YT_QUERY_ID.find(s)
        if (byQuery != null) return byQuery.groupValues[1]
        // 另一种：路径里直接带着 id
        val parts = pathOf(s).split('/').filter { it.isNotEmpty() }
        for (i in parts.indices) {
            val seg = parts[i]
            if (seg.equals("embed", true) || seg.equals("shorts", true) ||
                seg.equals("live", true) || seg.equals("v", true)
            ) {
                val id = parts.getOrNull(i + 1) ?: return null
                if (YT_ID_REGEX.matches(id)) return id
            }
        }
        // 短链：youtu.be/xxx，id 就跟在域名后面
        if (hostOf(s) == "youtu.be" || hostOf(s).endsWith(".youtu.be")) {
            val id = parts.firstOrNull() ?: return null
            if (YT_ID_REGEX.matches(id)) return id
        }
        return null
    }

    /**
     * 这段东西是不是本机上的视频文件。
     *
     * 认的两个信号：路径里带分隔符（说明是路径不是一句话），
     * 扩展名是常见的视频格式（说明是视频不是别的文件）。
     * http/https 的地址永远不算本机文件，那是网络视频。
     */
    fun isLocal(link: String): Boolean {
        val s = link.trim()
        if (s.isEmpty()) return false
        if (isRemote(s)) return false
        val p = localPathOf(s)
        if (!p.contains('/') && !p.contains('\\')) return false
        return VIDEO_EXTS.contains(extensionOf(p))
    }

    /**
     * 本机文件的安全名字：去掉目录、去掉不能进文件名的字符。
     *
     * 缓存记号要当文件名用，路径分隔符和这些符号都不能留。
     */
    fun localFileName(path: String): String {
        var name = localPathOf(path)
        name = name.substringAfterLast('/').substringAfterLast('\\')
        val sb = StringBuilder(name.length)
        for (c in name) {
            sb.append(if (isIllegalNameChar(c)) '_' else c)
        }
        val out = sb.toString().trim()
        return if (out.isEmpty()) "video" else out
    }

    /**
     * 缓存记号：同一个来源、同一个视频，每次算出来都一样。
     *
     * 不同来源各带各的前缀（bili- / yt- / local- / unknown-），
     * 所以绝不会撞名：B 站和 YouTube 都可能有一段 id 长得一样，
     * 没有前缀的话缓存就串了。
     */
    fun cacheKeyOf(link: String): String {
        val s = link.trim()
        return when (kindOf(s)) {
            Kind.B站 -> "bili-" + (bilibiliIdOf(s) ?: "0")
            Kind.YouTube -> "yt-" + (youtubeIdOf(s) ?: "0")
            Kind.本地文件 -> "local-" + localFileName(s) + "-" + localFingerprint(s)
            Kind.未知 -> "unknown-" + shortHash(s)
        }
    }

    /**
     * 猜一个标题：本地文件用文件名，别的用 id。
     *
     * 认不出来就把链接本身当标题：总比空着强，界面上至少有个东西显示。
     */
    fun titleGuessOf(link: String): String {
        val s = link.trim()
        return when (kindOf(s)) {
            Kind.本地文件 -> localFileName(s)
            Kind.B站 -> bilibiliIdOf(s) ?: ""
            Kind.YouTube -> youtubeIdOf(s) ?: ""
            Kind.未知 -> s
        }
    }

    /** 常见的视频扩展名：认本机文件靠它。 */
    private val VIDEO_EXTS = setOf(
        "mp4", "mkv", "mov", "avi", "webm", "m4v", "flv", "wmv",
        "3gp", "ts", "mts", "m2ts", "mpg", "mpeg", "ogv", "f4v",
    )

    /** B 站的 BV 号：BV 后面 10 位。 */
    private val BV_REGEX = Regex("BV[0-9A-Za-z]{10}")

    /**
     * B 站的 av 号。
     *
     * 前后都要卡词边界：不然「aV12345678」这种 YouTube id
     * 会被里面的 av 加上数字当成 B 站视频。
     */
    private val AV_REGEX = Regex("\\bav(\\d+)\\b", RegexOption.IGNORE_CASE)

    /** watch?v= 后面那个 11 位 id。 */
    private val YT_QUERY_ID = Regex("[?&]v=([0-9A-Za-z_-]{11})(?![0-9A-Za-z_-])")

    /** YouTube 的 id 本身：11 位字母数字和下划线连字符。 */
    private val YT_ID_REGEX = Regex("[0-9A-Za-z_-]{11}")

    /** 是不是网络地址：http/https 开头。 */
    private fun isRemote(link: String): Boolean {
        val s = link.trim()
        return s.startsWith("http://", ignoreCase = true) ||
            s.startsWith("https://", ignoreCase = true)
    }

    /** 链接里的主机名（小写）；不是网址就返回空串。 */
    private fun hostOf(link: String): String {
        val s = link.trim()
        val rest = if (s.contains("://")) s.substring(s.indexOf("://") + 3) else s
        val host = rest.substringBefore('/').substringBefore('?').substringBefore('#')
        return host.substringBefore(':').lowercase()
    }

    /** 链接里的路径：主机名后面那一段，不含查询串。 */
    private fun pathOf(link: String): String {
        val s = link.trim()
        val rest = if (s.contains("://")) s.substring(s.indexOf("://") + 3) else s
        val slash = rest.indexOf('/')
        val path = if (slash < 0) "" else rest.substring(slash)
        return path.substringBefore('?').substringBefore('#')
    }

    /** YouTube 的域名。 */
    private fun isYoutubeHost(host: String): Boolean =
        host == "youtu.be" || host.endsWith(".youtu.be") ||
            host == "youtube.com" || host.endsWith(".youtube.com") ||
            host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com")

    /** B 站的域名：b23.tv 是它 App 的短链。 */
    private fun isBilibiliHost(host: String): Boolean =
        host == "bilibili.com" || host.endsWith(".bilibili.com") ||
            host == "b23.tv" || host.endsWith(".b23.tv")

    /** 去掉 file:// 前缀，剩下本机路径。 */
    fun localPathOf(link: String): String {
        val s = link.trim()
        return if (s.startsWith("file://", ignoreCase = true)) s.substring(7) else s
    }

    /** 文件的扩展名（小写）；没有就是空串。 */
    private fun extensionOf(path: String): String {
        val name = path.substringAfterLast('/').substringAfterLast('\\')
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return ""
        return name.substring(dot + 1).lowercase()
    }

    /** 这些字符不能进文件名：路径分隔符和各种系统的保留符号。 */
    private fun isIllegalNameChar(c: Char): Boolean =
        c == '/' || c == '\\' || c == ':' || c == '*' || c == '?' ||
            c == '"' || c == '<' || c == '>' || c == '|' ||
            c == ' ' ||
            c.code < 32 || c.code == 127

    /**
     * 本机文件的指纹：路径加文件长度。
     *
     * 路径一定要算进去：两个目录下同名同长的文件不是同一个文件，
     * 记号撞了就会拿错缓存。文件读不到就只按路径算，一样稳定。
     */
    private fun localFingerprint(link: String): String {
        val p = localPathOf(link)
        val size = try {
            val f = File(p)
            if (f.isFile) f.length() else -1L
        } catch (_: Throwable) {
            -1L
        }
        return shortHash(p + "|" + size)
    }

    /**
     * 短哈希：同样的字串永远得到同样的记号。
     *
     * 自己算 FNV-1a，不依赖平台的 hashCode：
     * 同一个链接在任何设备上都得同一个记号，缓存才对得上。
     */
    private fun shortHash(text: String): String {
        var h = -3750763034362895579L // FNV-1a 64 位的起始值
        for (b in text.toByteArray(Charsets.UTF_8)) {
            h = h xor (b.toLong() and 0xffL)
            h *= 1099511628211L // FNV-1a 的质数
        }
        return hexOf(h)
    }

    /** 64 位数写成十六进制：位数固定，好比较。 */
    private fun hexOf(value: Long): String {
        val digits = "0123456789abcdef"
        val sb = StringBuilder(16)
        for (i in 0 until 16) {
            val shift = 60 - i * 4
            sb.append(digits[((value ushr shift) and 0xfL).toInt()])
        }
        return sb.toString()
    }
}
