package com.anchornotes.app

/**
 * 笔记里的图片地址。
 *
 * 模型写图片地址靠不住：长地址经常被它丢掉，只留下图上的字，
 * 页面上就成了一张张破图。
 *
 * 这里按「图上写着什么」把地址认回来：OCR 记下的图和它的说明是一一对应的，
 * 模型多半会把说明原样写进 alt 文本，用它去找最准。
 */
object NoteImages {

    /** 笔记里的图片写法。 */
    private val PATTERN = Regex("!\\[([^\\]]*)\\]\\(([^)]*)\\)")

    /**
     * 把笔记里写坏的图片地址认回来。
     *
     * @param markdown 笔记原文
     * @param shots 现成的图
     * @return 修好后的笔记；地址本来就是好的就不动
     */
    fun fix(markdown: String, shots: List<ImageServer.Shot>): String {
        if (markdown.isBlank() || shots.isEmpty()) return markdown
        val names = HashSet<String>()
        for (shot in shots) names.add(shot.name)
        return PATTERN.replace(markdown) { m ->
            val alt = m.groupValues[1].trim()
            val url = m.groupValues[2].trim()
            // 地址指的是现成的图，就别动它
            val name = fileNameOf(url)
            if (name != null && names.contains(name)) return@replace m.value
            // 地址坏了：按 alt 里的说明找回原来那张
            val hit = shots.firstOrNull {
                it.note.isNotBlank() && alt.isNotBlank() && alt.contains(it.note.trim())
            }
            if (hit == null) return@replace m.value
            "![" + m.groupValues[1] + "](" + hit.url + ")"
        }
    }

    /** 笔记里有几张图。 */
    fun count(markdown: String): Int = PATTERN.findAll(markdown).count()

    /** 地址里的图片文件名。取不出来返回空。 */
    private fun fileNameOf(url: String): String? {
        val index = url.indexOf("/img/")
        if (index < 0) return null
        val name = url.substring(index + 5).substringBefore("?").substringBefore("#")
        return if (name.isEmpty()) null else name
    }
}