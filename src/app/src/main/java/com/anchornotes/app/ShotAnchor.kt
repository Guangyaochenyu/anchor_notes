package com.anchornotes.app

/**
 * 截图锚点：笔记里的图也能当入口。
 *
 * 板书和课件的画面是硬件级的信息：老师写下的公式、PPT 上的图表，
 * 认成文字之后仍然丢掉了大半（谁写在第几行、箭头指向哪里），
 * 重建不出来。所以图要留在笔记里，而且要记得它是哪一刻的。
 *
 * 时间本来就有：截图落盘时记一笔到时间线上（见 NoteTimeline.recordImage），
 * 这里做的是把它接到笔记上——把图包进一个带 data-t0 的标签，
 * 点图就跳回视频的那一刻，和点时间戳是同一条路。
 */
object ShotAnchor {

    /** 一个截图锚点。 */
    class Anchor(
        /** 这张图的记号：同一张图永远同一个。 */
        val id: String,
        /** 图的地址。 */
        val url: String,
        /** 来自视频的哪一刻（毫秒）。 */
        val atMs: Long,
        /** 图旁边的话：模型写的说明，或者图上认出来的字。 */
        val caption: String,
    )

    /** 笔记里的图片写法。 */
    private val IMAGE = Regex("!\\[([^\\]]*)\\]\\(([^)\\s]+)\\)")

    /** 已经包好的截图锚点。 */
    private val SHOT = Regex("<span class=\"shot\" data-shot=\"([^\"]*)\" data-t0=\"(\\d+)\" data-t1=\"(\\d+)\">(.*?)</span>")

    /** 截图锚点的外壳（内容任意，用于拆掉旧的包装）。 */
    private val WRAP = Regex("<span class=\"shot\"[^>]*>(.*?)</span>")

    /** 时间戳那个外壳。 */
    private val STAMP = Regex("<span class=\"ts\"[^>]*>(.*?)</span>")

    /**
     * 把笔记里的图接上时间：包进一个带 data-t0 的标签。
     *
     * 只接有时间的图：没时间的那张就还是一张普通的图，
     * 免得点了跳到一个不对的地方。
     *
     * 可以反复调用：旧的包装先拆掉再包新的，
     * 笔记每次更新都会整篇重来，包装叠三层就没法看了。
     */
    fun attach(markdown: String, times: Map<String, Long>): String {
        if (markdown.isBlank() || times.isEmpty()) return markdown
        // 先把旧的包装拆开：图片留在原地，重新包
        val bare = WRAP.replace(markdown) { it.groupValues[1] }
        return IMAGE.replace(bare) { m ->
            val url = m.groupValues[2]
            val at = times[url] ?: return@replace m.value
            val id = idOf(url)
            "<span class=\"shot\" data-shot=\"" + id + "\" data-t0=\"" + at +
                "\" data-t1=\"" + at + "\">" + m.value + "</span>"
        }
    }

    /** 笔记里有哪些截图锚点。 */
    fun anchors(markdown: String): List<Anchor> {
        if (markdown.isBlank()) return emptyList()
        val out = ArrayList<Anchor>()
        for (match in SHOT.findAll(markdown)) {
            val id = match.groupValues[1]
            val at = match.groupValues[2].toLongOrNull() ?: continue
            val body = match.groupValues[4]
            val url = IMAGE.find(body)?.groupValues?.get(2).orEmpty()
            out += Anchor(id, url, at, captionOf(body))
        }
        return out
    }

    /**
     * 点某张图要跳到哪一刻。
     *
     * 找不到就返回空：调用方别乱跳。
     */
    fun targetOf(markdown: String, shotId: String): Long? {
        if (shotId.isBlank()) return null
        for (match in SHOT.findAll(markdown)) {
            if (match.groupValues[1] != shotId) continue
            return match.groupValues[2].toLongOrNull()
        }
        return null
    }

    /** 笔记里有几张带锚点的图。 */
    fun count(markdown: String): Int = SHOT.findAll(markdown).count()

    /**
     * 导出的截图清单：每一行是「哪一刻 + 图旁边的话」。
     *
     * 只写文字，不把图的地址写进去：
     * 地址是本机的临时服务器，导出给别人之后打不开了，写进去只会让人以为图丢了。
     */
    fun table(markdown: String): String {
        val list = anchors(markdown)
        if (list.isEmpty()) return ""
        val out = StringBuilder()
        for (anchor in list) {
            out.append("- [").append(clock(anchor.atMs)).append("] ")
            val caption = anchor.caption.trim()
            if (caption.isNotEmpty()) out.append(caption) else out.append("截图")
            out.append("\n")
        }
        return out.toString()
    }

    /**
     * 把锚点的外壳去掉，留下图和它旁边的话。
     *
     * 导出和给模型看的那份都要这个：外壳是给页面用的标记，
     * 别的地方看见它只会觉得是乱码。
     */
    fun plain(markdown: String): String = WRAP.replace(markdown) { it.groupValues[1] }

    /**
     * 这张图的记号。
     *
     * 用图的文件名：图片服务器给每张图起了唯一的名字，
     * 同一个名字就是同一张图，记号自然稳定。
     */
    fun idOf(url: String): String {
        val name = url.substringAfterLast('/').substringBefore('?').substringBefore('#')
        val base = if (name.contains('.')) name.substringBeforeLast('.') else name
        val cleaned = base.replace(Regex("[^A-Za-z0-9_-]"), "_")
        if (cleaned.isBlank()) return "s" + Integer.toHexString(url.hashCode())
        return cleaned
    }

    /** 图旁边的话：图片的说明文字。 */
    private fun captionOf(body: String): String {
        val image = IMAGE.find(body) ?: return ""
        return image.groupValues[1].trim()
    }

    /** 毫秒换算成时分秒。 */
    private fun clock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return String.format(java.util.Locale.US, "%02d:%02d", total / 60, total % 60)
    }
}
