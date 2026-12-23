package com.anchornotes.app

/**
 * 笔记里的自说自话。
 *
 * 模型偶尔会写「画面中出现了 XX 标记，具体对应……，现有材料无法确认，保留原始标记」
 * 这种话：它在解释自己是怎么处理的，不是课堂内容。留着很奇怪，删掉。
 */
object NoteTidy {

    /** 一看就是在解释自己的说法。 */
    private val META = listOf(
        "现有材料无法确认",
        "保留原始标记",
        "无法确认，保留",
    )

    /** 空壳列表项：只剩一个符号，没有内容。 */
    private val EMPTY_ITEM = Regex("^[-*+]\\s*$")

    /**
     * 把解释自己怎么处理的条目去掉。
     *
     * 整条去掉，不动句子中间：宁可漏掉一句，也不把真内容削掉。
     */
    fun strip(markdown: String): String {
        if (markdown.isBlank()) return markdown
        val kept = ArrayList<String>()
        for (line in markdown.lines()) {
            val trimmed = line.trim()
            // 空壳条目：页面上就是个孤零零的圆点，没有内容就删掉
            if (EMPTY_ITEM.matches(trimmed)) continue
            if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
                val body = trimmed.substring(2)
                if (META.any { body.contains(it) }) continue
            }
            kept.add(line)
        }
        return kept.joinToString("\n")
    }
}