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
        if (markdown.isBlank()) return markdown
        val names = HashSet<String>()
        for (shot in shots) names.add(shot.name)
        val out = PATTERN.replace(markdown) { m ->
            val alt = m.groupValues[1].trim()
            val url = m.groupValues[2].trim()
            // 地址和说明都是空的：一定是废图。浏览器会拿页面自己的地址去请求，只显示一块空白
            if (url.isEmpty() && alt.isEmpty()) return@replace ""
            // 没有清单可比对，别的先不动
            if (shots.isEmpty()) return@replace m.value
            // 地址指的是现成的图，就别动它
            val name = fileNameOf(url)
            if (name != null && names.contains(name)) return@replace m.value
            // 地址坏了：按 alt 里的说明找回原来那张
            // alt 也是空的，就没什么可认的了：这条本来就是废图，直接删掉
            if (alt.isBlank()) return@replace ""
            var best: ImageServer.Shot? = null
            var bestScore = 0.0
            for (shot in shots) {
                if (shot.note.isBlank()) continue
                val score = alike(alt, shot.note.trim())
                if (score > bestScore) {
                    bestScore = score
                    best = shot
                }
            }
            // 认不出来就整条删掉：留着就是个破图，还会一轮轮传下去
            if (best == null || bestScore < MATCH_MIN) return@replace ""
            "![" + m.groupValues[1] + "](" + best.url + ")"
        }
        // 删掉图片后可能剩下空条目，一并收拾干净
        return out.lines().filterNot { EMPTY_ITEM.matches(it) }.joinToString("\n")
    }

    /** 删掉图片后剩下的空壳条目。 */
    private val EMPTY_ITEM = Regex("^\\s*[-*]\\s*$")

    /** 笔记里有几张图。 */
    fun count(markdown: String): Int = PATTERN.findAll(markdown).count()

    /** 像到这个程度才认：短串里七成的字对得上。 */
    private const val MATCH_MIN = 0.7

    /**
     * 两个说法像不像：短串里有多大比例的字出现在长串里。
     *
     * 模型抄 OCR 的字常会错一两个（「讲师」写成「进师」），
     * 所以不能只认一模一样。
     */
    private fun alike(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        val longer = if (a.length >= b.length) a else b
        val shorter = if (a.length >= b.length) b else a
        // 长度差太多就不像
        if (shorter.length * 4 < longer.length * 3) return 0.0
        return commonLength(longer, shorter).toDouble() / shorter.length
    }

    /** 最长公共子序列有多长。 */
    private fun commonLength(a: String, b: String): Int {
        var prev = IntArray(b.length + 1)
        var cur = IntArray(b.length + 1)
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                cur[j] = if (a[i - 1] == b[j - 1]) {
                    prev[j - 1] + 1
                } else {
                    maxOf(prev[j], cur[j - 1])
                }
            }
            val t = prev
            prev = cur
            cur = t
        }
        return prev[b.length]
    }

    /** 地址里的图片文件名。取不出来返回空。 */
    private fun fileNameOf(url: String): String? {
        val index = url.indexOf("/img/")
        if (index < 0) return null
        val name = url.substring(index + 5).substringBefore("?").substringBefore("#")
        return if (name.isEmpty()) null else name
    }
}