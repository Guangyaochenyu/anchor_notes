package com.anchornotes.app

import java.util.Locale

/**
 * 章节速览：把一份带时间戳的笔记按时间间隙切成若干章，每章给一个标题和一段摘要。
 *
 * 要对标的竞品「章节速览」是三样东西：切分、标题、摘要。
 * 这里三样都用规则做，不去调模型：笔记里本来就带着时间戳，
 * 拿时间戳之间的空隙当分界最省事，也不会因为模型今天这样明天那样，
 * 让同一份笔记每次切出不一样的结果。
 *
 * 这个文件只放纯逻辑，不碰 Android 的任何东西：切分、标题、摘要都能单独测。
 */
object ChapterIndex {

    /** 一章。 */
    class Chapter(
        /** 第几章，从 1 开始。 */
        val index: Int,
        /** 这一章的标题。 */
        val title: String,
        /** 这一章从哪一刻开始（毫秒）。 */
        val startMs: Long,
        /** 这一章到哪一刻结束（毫秒）。 */
        val endMs: Long,
        /** 这一章各条笔记的正文：没有时间戳标签，也没有 markdown 记号。 */
        val lines: List<String>,
    )

    /** 一条笔记：正文加上它对应的那段时间。 */
    private class Entry(
        /** 笔记正文。 */
        val text: String,
        /** 从这里开始。 */
        val startMs: Long,
        /** 到这里结束。 */
        val endMs: Long,
        /** 在原文里的行号：用来把标题行归到某一章。 */
        val lineNo: Int,
    )

    /** 一个 markdown 标题行。 */
    private class Heading(
        /** 标题的文字。 */
        val text: String,
        /** 在原文里的行号。 */
        val lineNo: Int,
    )

    /** 时间戳标签里的起止时刻。 */
    private val STAMP = Regex("data-t0=\"(\\d+)\"[^>]*data-t1=\"(\\d+)\"")

    /** 时间戳和截图锚点的外壳。 */
    private val TAG = Regex("<span class=\"(?:ts|shot)\"[^>]*>(.*?)</span>")

    /**
     * 把笔记按时间间隙切成若干章。
     *
     * 相邻两条笔记的起点相差超过 [gapMs] 就另起一章：
     * 讲得密的地方算一章，中间停了很久（多半是换了个话题）就分开。
     * 笔记本身没有时间戳时不要瞎切，返回空列表。
     */
    fun chapters(markdown: String, gapMs: Long = DEFAULT_GAP_MS): List<Chapter> {
        if (markdown.isBlank()) return emptyList()
        val entries = ArrayList<Entry>()
        val headings = ArrayList<Heading>()
        for ((i, line) in markdown.lines().withIndex()) {
            val trimmed = line.trim()
            // 标题行是结构不是内容：它只用来给章节起名字，自己不算一条笔记
            if (trimmed.startsWith("#")) {
                val text = headingText(trimmed)
                if (text.isNotEmpty()) headings += Heading(text, i)
                continue
            }
            val match = STAMP.find(line) ?: continue
            val t0 = match.groupValues[1].toLongOrNull() ?: continue
            val t1 = match.groupValues[2].toLongOrNull() ?: continue
            val text = cleanText(line)
            // 只有标签没有内容的行不记：它撑不起一章，写出来也没话说
            if (text.isBlank()) continue
            entries += Entry(text, t0, t1, i)
        }
        if (entries.isEmpty()) return emptyList()

        // 笔记的行序和讲的顺序不一定一致，切章得按时间排
        val sorted = entries.sortedBy { it.startMs }

        val groups = ArrayList<ArrayList<Entry>>()
        val groupOf = HashMap<Entry, Int>()
        for (entry in sorted) {
            // 上一章的末尾离这一条太远，就另起一章
            val last = groups.lastOrNull()
            if (last == null || entry.startMs - last[last.size - 1].startMs > gapMs) {
                groups.add(ArrayList())
            }
            groups[groups.size - 1].add(entry)
            groupOf[entry] = groups.size - 1
        }

        // 标题：这一章里的 markdown 标题行。
        // 标题行自己不带时间戳，按「它后面第一条笔记」来定它归哪一章
        val titles = arrayOfNulls<String>(groups.size)
        for (heading in headings) {
            val owner = entries.firstOrNull { it.lineNo > heading.lineNo } ?: continue
            val group = groupOf[owner] ?: continue
            if (titles[group] == null) titles[group] = heading.text
        }

        val out = ArrayList<Chapter>()
        for (g in groups.indices) {
            val group = groups[g]
            val first = group.first()
            val last = group.last()
            val index = g + 1
            val title = titles[g] ?: "第 " + index + " 章"
            // 结束时刻取本章最后一条笔记的 t1；写坏了的（比开头还早）就拉到开头
            var end = last.endMs
            if (end < first.startMs) end = first.startMs
            out += Chapter(index, title, first.startMs, end, group.map { it.text })
        }
        return out
    }

    /**
     * 生成 Markdown 目录：每行一条，形如 `- [00:12] 标题`。
     *
     * 时刻用 mm:ss，和笔记里的时间戳一个写法，看的人不用换脑子。
     */
    fun toc(markdown: String, gapMs: Long = DEFAULT_GAP_MS): String {
        val list = chapters(markdown, gapMs)
        if (list.isEmpty()) return ""
        return list.joinToString("\n") { "- [" + clock(it.startMs) + "] " + it.title }
    }

    /**
     * 一章的摘要：纯规则抽取，不调模型。
     *
     * 先挑像要点的行（提到关键、注意、因此这类词的），没有这样的行才取开头几行；
     * 两类都按原来的顺序摆好，用中文句号连起来。
     */
    fun summaryOf(chapter: Chapter, maxLines: Int = DEFAULT_SUMMARY_LINES): String {
        if (maxLines <= 0) return ""
        val body = chapter.lines.filter { it.isNotBlank() }
        if (body.isEmpty()) return ""
        val strong = body.filter { line -> KEYWORDS_STRONG.any { line.contains(it) } }
        val picked = if (strong.isNotEmpty()) {
            strong
        } else {
            val weak = body.filter { line -> KEYWORDS_WEAK.any { line.contains(it) } }
            if (weak.isNotEmpty()) weak else body
        }.take(maxLines)
        if (picked.isEmpty()) return ""
        // 句末原有的句号去掉再拼，免得出现两个句号
        return picked.joinToString("。") { it.trim().trimEnd('。') } + "。"
    }

    /**
     * 生成「章节速览」整段 Markdown：每章一段，标题行加一句摘要。
     */
    fun outline(markdown: String, gapMs: Long = DEFAULT_GAP_MS): String {
        val list = chapters(markdown, gapMs)
        if (list.isEmpty()) return ""
        return list.joinToString("\n\n") { chapter ->
            val auto = "第 " + chapter.index + " 章"
            val head = "## " + auto + " " + clock(chapter.startMs) +
                (if (chapter.title == auto) "" else " " + chapter.title)
            val summary = summaryOf(chapter)
            if (summary.isBlank()) head else head + "\n\n" + summary
        }
    }

    /** 一个 markdown 标题行变成标题文字。 */
    private fun headingText(line: String): String =
        line.trimStart('#').trim().trimEnd('#').trim().replace("**", "").trim()

    /**
     * 一行笔记去掉时间戳标签和 markdown 记号之后的正文。
     *
     * 和 NoteReplays 的 cleanText 一个口径：那边是私有的，这里照抄一份，
     * 免得两处的正文长得不一样。
     */
    private fun cleanText(line: String): String =
        TAG.replace(line, "")
            .replace("**", "")
            .trim()
            .trimStart('-', '*', ' ')
            .trim()

    /** 毫秒换算成 mm:ss。 */
    private fun clock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
    }

    /** 相邻两条笔记差这么久就另起一章。 */
    const val DEFAULT_GAP_MS = 30_000L

    /** 摘要最多取几行。 */
    const val DEFAULT_SUMMARY_LINES = 3

    /** 像要点的词：优先取含这些词的行。 */
    private val KEYWORDS_STRONG = listOf("关键", "注意", "因此", "重点", "结论")

    /** 弱一点的提示词：实在没有强的才看这些。 */
    private val KEYWORDS_WEAK = listOf("是", "要")
}
