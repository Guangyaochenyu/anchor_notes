package com.anchornotes.app

/**
 * WebDAV 同步：自己没有服务器，就借用户的网盘。
 *
 * 坚果云、Nextcloud、群晖都提供 WebDAV：用户把地址和账号填进来，
 * 笔记就能在这台设备和那台设备之间自己对上，不用手动传文件。
 *
 * 而且服务器上放的就是 Obsidian 仓库那种文件：front-matter + 正文 +
 * 时间戳链接。用户用别的工具改了，下次同步也带得回来。
 *
 * 这一版只管「该传哪些、该拿哪些、传到哪儿、地址怎么拼」这些能定的事，
 * 真正的网络请求在外面做：这一层不联网，能单独测。
 */
object WebDavSync {

    /** 同步服务器的配置。 */
    class Config(
        /** 服务器地址，例如 https://dav.jianguoyun.com/dav/ */
        val baseUrl: String,
        /** 账号。 */
        val user: String,
        /** 密码或应用密码。 */
        val password: String,
        /** 在服务器上的文件夹名。 */
        val folder: String = DEFAULT_FOLDER,
    )

    /** 本地一份笔记。 */
    class LocalNote(
        /** 这节课的键：跟笔记存盘用的键一样。 */
        val link: String,
        /** 正文。 */
        val markdown: String,
        /** 最后修改时间：毫秒。 */
        val updatedAt: Long,
    )

    /** 远端的一个文件。 */
    class RemoteFile(
        /** 相对路径，例如「锚点笔记/某节课.md」。 */
        val path: String,
        /** 修改时间：毫秒。 */
        val modifiedAt: Long,
        /** 文件大小：字节。 */
        val size: Long,
    )

    /** 要上传的：正文加远端路径。 */
    class Upload(
        /** 远端相对路径。 */
        val path: String,
        /** 要写进去的正文。 */
        val body: String,
        /** 本地这份笔记的修改时间。 */
        val modifiedAt: Long,
    )

    /** 要下载的。 */
    class Download(
        /** 远端相对路径。 */
        val path: String,
        /** 远端修改时间：毫秒。 */
        val modifiedAt: Long,
    )

    /** 默认放在服务器上的哪个文件夹。 */
    const val DEFAULT_FOLDER = "锚点笔记"

    /** front-matter 里放来源链接的那一行：下载后靠它认回这节课。 */
    const val SOURCE_KEY = "source:"

    /** 文件名里不能用的字符：34 是双引号，92 是反斜杠。 */
    private val ILLEGAL = charArrayOf('/', 92.toChar(), ':', '*', '?', 34.toChar(), '<', '>', '|')

    /**
     * 远端路径：同一个 link 永远对应同一个文件。
     *
     * 文件名用 link 算出来的，不含时间戳：文件名变了，两边就对不上了。
     */
    fun remotePath(config: Config, link: String): String {
        val name = fileNameOf(link)
        val folder = config.folder.trim().trim('/')
        return if (folder.isBlank()) name else folder + "/" + name
    }

    /** 文件名：跟本地笔记对得上，两边不会认错。 */
    fun fileNameOf(link: String): String {
        val sb = StringBuilder()
        for (ch in link.trim()) {
            if (ILLEGAL.contains(ch)) sb.append('_') else sb.append(ch)
        }
        var s = sb.toString().trim()
        if (s.isBlank()) s = "note"
        if (s.length > 120) s = s.substring(0, 120).trim()
        return s + ".md"
    }

    /** 完整地址：服务器地址加路径。 */
    fun url(config: Config, path: String): String {
        var base = config.baseUrl.trim()
        if (base.isBlank()) return ""
        if (!base.endsWith("/")) base += "/"
        return base + path.trimStart('/')
    }

    /**
     * 服务器地址自己带的那一段路径：https://dav.jianguoyun.com/dav/ → dav/。
     *
     * 服务器回给我们的地址是完整的一段，像 /dav/锚点笔记/课甲.md，
     * 前面那截 /dav/ 是服务器的落脚点；本地记的是相对路径（锚点笔记/课甲.md），
     * 两边要能对上，就得把这一截去掉。
     */
    fun basePathOf(baseUrl: String): String {
        val s = baseUrl.trim()
        if (s.isBlank()) return ""
        // 去掉协议头和主机名，剩下的才是路径
        val afterHost = if (s.contains("://")) s.substringAfter("://") else s
        val slash = afterHost.indexOf('/')
        if (slash < 0) return ""
        var p = afterHost.substring(slash + 1).trim()
        if (p.isEmpty()) return ""
        if (!p.endsWith("/")) p += "/"
        return p
    }

    /**
     * 服务器回的地址变成本地用的相对路径。
     *
     * 带了服务器那一截就剥掉；没带就原样留着——
     * 有些服务器回的地址就是相对的，不能一律乱切。
     */
    fun relativeToBase(baseUrl: String, path: String): String {
        var p = path.trim()
        while (p.startsWith("/")) p = p.substring(1)
        val prefix = basePathOf(baseUrl)
        if (prefix.isNotEmpty() && p.startsWith(prefix)) {
            p = p.substring(prefix.length)
        }
        return p
    }

    /** 配置有没有问题：返回空串表示没问题，否则是一句人话。 */
    fun validate(config: Config): String {
        val base = config.baseUrl.trim()
        if (base.isBlank()) return "没填服务器地址"
        if (!base.startsWith("http://") && !base.startsWith("https://")) return "地址要写成 http:// 或 https:// 开头"
        if (config.user.trim().isBlank()) return "没填账号"
        return ""
    }

    /** 远端文件跟本地笔记对上：按路径找。 */
    private fun remoteOf(remote: List<RemoteFile>, path: String): RemoteFile? {
        for (r in remote) {
            if (r.path.trimStart('/') == path.trimStart('/')) return r
        }
        return null
    }

    /** 该上传的：本地比远端新的，或者远端根本没有。 */
    fun toUpload(config: Config, local: List<LocalNote>, remote: List<RemoteFile>): List<Upload> {
        val out = ArrayList<Upload>()
        for (note in local) {
            val path = remotePath(config, note.link)
            val r = remoteOf(remote, path)
            if (r == null || note.updatedAt > r.modifiedAt) {
                out.add(Upload(path, note.markdown, note.updatedAt))
            }
        }
        return out
    }

    /** 该下载的：远端比本地新的，或者本地根本没有。 */
    fun toDownload(config: Config, local: List<LocalNote>, remote: List<RemoteFile>): List<Download> {
        val out = ArrayList<Download>()
        for (note in local) {
            val path = remotePath(config, note.link)
            val r = remoteOf(remote, path)
            if (r == null || r.modifiedAt > note.updatedAt) {
                out.add(Download(path, r?.modifiedAt ?: 0L))
            }
        }
        return out
    }

    /**
     * 远端有、本地没有的：按路径从远端列表里找。
     *
     * 路径里的文件夹名要去掉，剩下的才是文件名。
     */
    fun remoteOnly(config: Config, local: List<LocalNote>, remote: List<RemoteFile>): List<RemoteFile> {
        val out = ArrayList<RemoteFile>()
        val folder = config.folder.trim().trim('/')
        for (r in remote) {
            val path = r.path.trimStart('/')
            val name = if (folder.isNotBlank() && path.startsWith(folder + "/")) {
                path.substring(folder.length + 1)
            } else {
                path
            }
            var known = false
            for (note in local) {
                if (remotePath(config, note.link) == path) known = true
            }
            if (!known) out.add(RemoteFile(path, r.modifiedAt, r.size))
        }
        return out
    }

    /**
     * 从远端正文里认回这节课的 link：front-matter 里的 source。
     *
     * 服务器上的文件是给别的工具也看得懂的，所以 link 写在 front-matter 里，
     * 下载时照着它认回是哪一节课。
     */
    fun linkOf(body: String): String {
        var inFront = false
        for (line in body.split('\n')) {
            val t = line.trim()
            if (t == "---") {
                if (inFront) break
                inFront = true
                continue
            }
            if (!inFront) continue
            if (t.startsWith(SOURCE_KEY)) {
                return t.substring(SOURCE_KEY.length).trim().trim('\'').trim('"')
            }
        }
        return ""
    }

    /**
     * 从远端正文里剥掉 front-matter：本地只留正文。
     *
     * 远端文件是给别的工具也看得懂的，所以前面有一段 front-matter；
     * 存回本地时这一段不要，否则笔记里会冒出一堆横杠和字段名。
     */
    fun bodyOf(body: String): String {
        val lines = body.split('\n')
        if (lines.isEmpty() || lines[0].trim() != "---") return body
        var i = 1
        while (i < lines.size && lines[i].trim() != "---") i++
        if (i >= lines.size) return body
        return lines.drop(i + 1).joinToString("\n").trimStart('\n')
    }

    /** 从远端正文里认回课程名。 */
    fun titleOf(body: String): String {
        var inFront = false
        for (line in body.split('\n')) {
            val t = line.trim()
            if (t == "---") {
                if (inFront) break
                inFront = true
                continue
            }
            if (!inFront) continue
            if (t.startsWith("title:")) {
                return t.substring("title:".length).trim().trim('\'').trim('"')
            }
        }
        return ""
    }

    /**
     * 一轮同步的结论：传什么、拿什么、拿回来的正文放哪。
     */
    class Plan(
        /** 要上传的。 */
        val uploads: List<Upload>,
        /** 要下载的。 */
        val downloads: List<Download>,
        /** 远端有本地没有的。 */
        val remoteOnly: List<RemoteFile>,
    ) {
        /** 一句话说明这轮要干什么。 */
        fun summary(): String {
            if (uploads.isEmpty() && downloads.isEmpty() && remoteOnly.isEmpty()) return "两边已经齐了"
            val sb = StringBuilder()
            if (uploads.isNotEmpty()) {
                sb.append("上传 ").append(uploads.size).append(" 份")
            }
            if (downloads.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append("，")
                sb.append("下载 ").append(downloads.size).append(" 份")
            }
            if (remoteOnly.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append("，")
                sb.append("收进 ").append(remoteOnly.size).append(" 份新笔记")
            }
            return sb.toString()
        }
    }

    /** 算一算这轮同步该干什么。 */
    fun plan(config: Config, local: List<LocalNote>, remote: List<RemoteFile>): Plan {
        return Plan(
            uploads = toUpload(config, local, remote),
            downloads = toDownload(config, local, remote),
            remoteOnly = remoteOnly(config, local, remote),
        )
    }
}
