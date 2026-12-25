package com.anchornotes.app

import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 导出到 Obsidian / Logseq 这样的本地仓库。
 *
 * 竞品里 HoverNotes 的笔记是直接落到你选的文件夹（Obsidian/Logseq 仓库）的，
 * 而且它的「本地优先」是它最值钱的地方。我们既然主打数据归自己，
 * 就得给出一种别人也能接着用的格式，而不是只有我们自己认的格式。
 *
 * 导出成什么样：
 * 一、目录：课程/每节课一个 .md，文件名就是课程名，非法字符换成下划线；
 * 二、front-matter：标题、来源链接、更新时间、时长、标签，Obsidian 直接认；
 * 三、时间戳变成能点的链接：[00:12-00:35](视频链接?t=12)，
 *    在 Obsidian 里点一下就跳回视频那一刻——这是我们最该带走的东西；
 * 四、相关课程写成 [[双链]]，Obsidian 里点一下就跳过去。
 *
 * 只放纯逻辑，不碰 Android 的东西：拼路径、拼 YAML、拼正文都能单独测。
 */
object VaultExport {

    /** 一节课的笔记。 */
    class Note(
        /** 课程名。 */
        val title: String,
        /** 这节课的链接（B 站地址、本机文件记号都行）。 */
        val link: String,
        /** 笔记正文（Markdown，可能带时间戳标签）。 */
        val markdown: String,
        /** 最后修改时间：毫秒。 */
        val updatedAt: Long,
        /** 这节课有多长：毫秒，0 表示不知道。 */
        val durationMs: Long = 0L,
        /** 标签：写进 front-matter 的 tags。 */
        val tags: List<String> = emptyList(),
    )

    /** 导出的一个文件：仓库里的相对路径 + 文件内容。 */
    class File(
        /** 仓库里的相对路径，用 / 分隔。 */
        val path: String,
        /** 文件内容。 */
        val content: String,
    )

    /**
     * 文件名里不能用的字符：跟 Windows 一样，省得换台设备就存不下。
     *
     * 34 是双引号，92 是反斜杠——写成数字是为了少一层转义，少一层出错。
     */
    private val ILLEGAL = charArrayOf('/', ':', '*', '?', 34.toChar(), '<', '>', '|', 92.toChar())

    /** 时间戳标签：连着里面的时刻一起认出来。 */
    private val TS_SPAN = Regex("""<span[^>]*class="ts"[^>]*>.*?</span>""")

    /** 时间戳里的起始毫秒。 */
    private val T0 = Regex("""data-t0="([0-9]+)"""")

    /** 标签里的时刻文字。 */
    private val INNER = Regex("""^<span[^>]*>(.*)</span>$""")

    /** 导出到哪儿：默认放在仓库的「课程」目录下。 */
    const val DEFAULT_FOLDER = "课程"

    /** 图片在仓库里放哪儿。 */
    const val MEDIA_DIR = "media"

    /** 仓库里那份说明：告诉用户这些文件是什么、怎么用。 */
    const val README_NAME = "说明.txt"

    /**
     * 文件名：去掉不能用的字符，留一个能用的默认名。
     *
     * 太长的名字截一下：有的文件系统单文件名不超过 255 字节，
     * 课程名里又常带「（第 3 讲）」「[高清]」这种长尾巴。
     */
    fun fileName(title: String): String {
        var hasReal = false
        val sb = StringBuilder()
        for (ch in title.trim()) {
            if (ILLEGAL.contains(ch)) {
                sb.append('_')
            } else {
                if (!ch.isWhitespace()) hasReal = true
                sb.append(ch)
            }
        }
        var s = sb.toString().trim()
        // 一个正经字都没剩（名字全是不能用的符号）：给个能用的
        if (!hasReal || s.isBlank()) return "未命名"
        if (s.length > 80) {
            s = s.substring(0, 80).trim()
            if (s.isBlank()) return "未命名"
        }
        return s
    }

    /** 目录名：跟文件名一套规矩。 */
    fun dirName(name: String): String = fileName(name)

    /** 目录路径：空的表示直接放仓库根下。 */
    fun folderPath(folder: String): String {
        if (folder.isBlank()) return ""
        return dirName(folder) + "/"
    }

    /**
     * front-matter：Obsidian / Logseq 都认这一段。
     *
     * 值里有冒号、引号、井号的要用单引号裹起来，不然 YAML 解析会散架。
     * 单引号里的单引号写成两个，这是 YAML 的规矩。
     */
    fun frontMatter(note: Note): String {
        val sb = StringBuilder()
        sb.append("---\n")
        sb.append("title: ").append(yamlValue(note.title)).append("\n")
        if (note.link.isNotBlank()) sb.append("source: ").append(yamlValue(note.link)).append("\n")
        sb.append("updated: ").append(dateOf(note.updatedAt)).append("\n")
        if (note.durationMs > 0L) sb.append("duration: ").append(note.durationMs / 1000L).append("\n")
        if (note.tags.isNotEmpty()) {
            sb.append("tags: [")
            sb.append(note.tags.joinToString(", ") { yamlValue(it) })
            sb.append("]\n")
        }
        sb.append("---\n")
        return sb.toString()
    }

    /** YAML 里的一个值：该加引号就加。 */
    private fun yamlValue(text: String): String {
        val t = text.trim()
        if (t.isEmpty()) return "''"
        // YAML 里只有「半角冒号加空格」和开头的井号才会让值散架；
        // URL 里的冒号没事，全角冒号也没事
        val risky = t.contains(": ") || t.startsWith("#") || t.contains('"') || t.contains('\n')
        if (!risky) return t
        return "'" + t.replace("'", "''") + "'"
    }

    /** 毫秒变成「2026-12-25」这样的日期。 */
    fun dateOf(ms: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return fmt.format(Date(ms))
    }

    /**
     * 正文里的时间戳变成能点的链接。
     *
     * [00:12-00:35](链接?t=12) —— 在 Obsidian 里点一下就跳回视频那一刻。
     * 没有来源链接就原样留着标签，别把格式改坏了。
     */
    fun toLinks(markdown: String, source: String): String {
        if (source.isBlank()) return markdown
        val out = StringBuilder()
        var last = 0
        for (m in TS_SPAN.findAll(markdown)) {
            out.append(markdown, last, m.range.first)
            val tag = m.value
            val millis = T0.find(tag)?.groupValues?.get(1)
            // span 里装的是「[00:12-00:35]」，方括号是标签自己的，链接里再加一次就重了
            val label = (INNER.find(tag)?.groupValues?.get(1) ?: "").trim().trim('[', ']')
            if (millis == null || label.isBlank()) {
                out.append(tag)
            } else {
                val seconds = millis.toLong() / 1000L
                val sep = if (source.contains("?")) "&" else "?"
                out.append("[").append(label).append("](").append(source).append(sep).append("t=").append(seconds).append(")")
            }
            last = m.range.last + 1
        }
        out.append(markdown, last, markdown.length)
        return out.toString()
    }

    /**
     * 相关课程写成双链：Obsidian 里点一下就跳过去。
     */
    fun relatedSection(related: List<Note>): String {
        if (related.isEmpty()) return ""
        val sb = StringBuilder()
        sb.append("\n## 相关\n\n")
        for (n in related) {
            sb.append("- [[").append(fileName(n.title)).append("]]")
            if (n.link.isNotBlank()) sb.append(" — ").append(n.link)
            sb.append("\n")
        }
        return sb.toString()
    }

    /**
     * 导出一个文件：front-matter + 正文 + 相关双链。
     */
    fun build(note: Note, related: List<Note> = emptyList(), folder: String = DEFAULT_FOLDER): File {
        val sb = StringBuilder()
        sb.append(frontMatter(note))
        sb.append("\n")
        sb.append(toLinks(note.markdown, note.link))
        sb.append(relatedSection(related))
        return File(folderPath(folder) + fileName(note.title) + ".md", sb.toString())
    }

    /**
     * 一次导出一批：每节课一个文件。
     */
    fun buildAll(notes: List<Note>, folder: String = DEFAULT_FOLDER): List<File> {
        val out = ArrayList<File>()
        val used = HashSet<String>()
        for (note in notes) {
            val file = build(note, relatedTo(note, notes), folder)
            var path = file.path
            var n = 2
            // 两节课同名是常事：后面那个加个序号，别把前一个盖掉
            while (!used.add(path)) {
                val dot = path.lastIndexOf(".md")
                path = if (dot > 0) {
                    path.substring(0, dot) + " (" + n + ").md"
                } else {
                    path + " (" + n + ")"
                }
                n++
            }
            out.add(File(path, file.content))
        }
        return out
    }

    /**
     * 哪些课跟它相关：标题里用词重叠多的算相关。
     *
     * 同一个系列（「深度学习导论 第 1 讲」「第 2 讲」）自然就相关了。
     */
    fun relatedTo(note: Note, others: List<Note>, limit: Int = 5): List<Note> {
        val mine = LibraryIndex.tokenize(note.title)
        if (mine.isEmpty()) return emptyList()
        val scored = ArrayList<Pair<Note, Int>>()
        for (other in others) {
            if (other.title == note.title) continue
            val overlap = overlapOf(mine, LibraryIndex.tokenize(other.title))
            if (overlap > 0) scored.add(Pair(other, overlap))
        }
        scored.sortByDescending { it.second }
        val out = ArrayList<Note>()
        for (i in 0 until minOf(limit, scored.size)) {
            out.add(scored[i].first)
        }
        return out
    }

    /** 两组词重叠了几个。 */
    private fun overlapOf(a: List<String>, b: List<String>): Int {
        var n = 0
        for (word in a) {
            if (b.contains(word)) n++
        }
        return n
    }

    /** 一张图片：名字加内容。 */
    class Image(
        /** 在仓库里的文件名。 */
        val name: String,
        /** 图片的字节。 */
        val bytes: ByteArray,
    )

    /**
     * 图片从哪儿取：由外面给。
     *
     * 这一层只管拼 zip，不碰磁盘：谁去读文件、怎么找，由 App 那边决定。
     */
    fun interface ImageFetcher {
        /** 按笔记里的地址取图片；取不到就返回 null。 */
        fun fetch(url: String): Image?
    }

    /** 笔记正文里的图片地址。 */
    private val IMG_LINK = Regex("""!\[[^\]]*\]\(([^)]+)\)""")

    /** 正文里引用了哪些图片。 */
    fun imageUrls(markdown: String): List<String> {
        val out = ArrayList<String>()
        for (m in IMG_LINK.findAll(markdown)) {
            val url = m.groupValues[1]
            if (url.isNotBlank()) out.add(url)
        }
        return out
    }

    /**
     * 把正文里的图片地址换成仓库里的相对路径。
     *
     * 换不了的原样留着：图丢了也不能让笔记看着像坏了。
     */
    fun rewriteImages(markdown: String, paths: Map<String, String>): String {
        if (paths.isEmpty()) return markdown
        return IMG_LINK.replace(markdown) { m ->
            val url = m.groupValues[1]
            val path = paths[url]
            if (path == null) m.value else "![图片](" + path + ")"
        }
    }

    /**
     * 整个课库打成一个 zip：解压到 Obsidian 仓库就能接着用。
     *
     * 里面每节课一个 .md（带 front-matter、时间戳链接、双链），
     * 图片放进 media/ 目录，正文里的地址也跟着改成相对路径。
     */
    fun zip(notes: List<Note>, folder: String = DEFAULT_FOLDER, images: ImageFetcher? = null): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zip ->
            val paths = HashMap<String, String>()
            if (images != null) {
                for (note in notes) {
                    for (url in imageUrls(note.markdown)) {
                        if (paths.containsKey(url)) continue
                        val image = images.fetch(url) ?: continue
                        val path = MEDIA_DIR + "/" + image.name
                        zip.putNextEntry(ZipEntry(path))
                        zip.write(image.bytes)
                        zip.closeEntry()
                        paths[url] = path
                    }
                }
            }
            for (file in buildAll(notes, folder)) {
                val content = rewriteImages(file.content, paths)
                zip.putNextEntry(ZipEntry(file.path))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            zip.putNextEntry(ZipEntry(README_NAME))
            zip.write(readme().toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return bos.toByteArray()
    }

    /**
     * 仓库里那份说明：放进来的人不用猜这些文件该怎么用。
     */
    fun readme(): String {
        val sb = StringBuilder()
        sb.append("这是锚点笔记导出的课库。\n")
        sb.append("\n")
        sb.append("怎么用：\n")
        sb.append("1. 解压到你 Obsidian 仓库的根目录；\n")
        sb.append("2. 课程/ 目录里每个 .md 是一节课；\n")
        sb.append("3. 笔记里的 [00:12-00:35](链接) 点一下就跳回视频那一刻；\n")
        sb.append("4. 文末的 [[双链]] 点一下就跳到相关课程；\n")
        sb.append("5. media/ 里是笔记里用到的图。\n")
        sb.append("\n")
        sb.append("front-matter 里的 source 是这节课的原视频地址，updated 是最后修改时间。\n")
        return sb.toString()
    }
}
