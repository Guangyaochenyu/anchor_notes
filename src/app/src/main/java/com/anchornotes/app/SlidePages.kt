package com.anchornotes.app

import java.util.Locale

/**
 * 画面内容抽取：把一连串 OCR 帧归并成「一页一页的画面」，每页给出起止时刻和上面的字。
 *
 * 要对标的竞品「PPT 抽取」是三样东西：逐页、每页的起止时间点、每页上的内容。
 * 这三样这里都用规则做，不去调模型：同一页 PPT 在视频里会被反复拍到很多帧，
 * 这些帧上的字几乎一样，靠「字像不像」和「隔得久不久」就能把它们归成一页。
 * 走规则的好处是同样的输入永远切出同样的页，不会因为模型今天这样明天那样而让结果漂移。
 *
 * 这个文件只放纯逻辑，不碰 Android 的任何东西：切页、说明、速览、导出都能单独测。
 */
object SlidePages {

    /** 一次 OCR 认到的一帧画面。 */
    class Frame(
        /** 这一帧是视频的哪一刻（毫秒）。 */
        val atMs: Long,
        /** 这一帧上认出来的字。 */
        val text: String,
        /** 是不是板书（老师当场写的）；板书和课件画面算不同的页。 */
        val board: Boolean,
    )

    /** 一页画面：起止时刻和这一页上的字。 */
    class Page(
        /** 第几页，从 1 开始。 */
        val index: Int,
        /** 这一页从哪一刻开始（毫秒）。 */
        val startMs: Long,
        /** 这一页到哪一刻结束（毫秒）。 */
        val endMs: Long,
        /** 这一页上认出来的字。 */
        val text: String,
        /** 这一页是不是板书。 */
        val board: Boolean,
    )

    /** 相邻两帧之间空这么久，就当中间已经换页了。 */
    const val DEFAULT_GAP_MS = 3_000L

    /** 文字相似度低于这个值，就当不是同一页。 */
    const val DEFAULT_SIMILAR = 0.8

    /** 超过这个长度的文字不做逐字对齐，改按字频比：太长的文字逐字对齐太慢。 */
    private const val MAX_ALIGN_CHARS = 2_000

    /**
     * 把一连串帧归并成若干页。
     *
     * 切页看三件事，任意一条不满足就另起一页：
     * 1. 板书和课件画面不是一回事，分开算页；
     * 2. 上一帧到现在空过了 [gapMs]：中间多半已经翻页，或者画面里一直没有字；
     * 3. 这一帧的字和这一页第一帧的字差太多（相似度低于 [similar]）：不是同一页。
     *
     * 每页的起止时刻：
     * - 起点是这一页第一次被认出来的时刻；
     * - 终点是这一页最后一次被认出来的时刻；
     * - 若下一页紧接着出现（中间没空过 [gapMs]），这一页其实一直挂到下一张为止，
     *   终点用下一页的起点兜底；中间空太久时那段空白不算在页面上，
     *   终点仍旧取这一页最后一帧的时刻。
     *
     * 帧里没认出字的会被丢掉：一页空页没有内容，写出来也没话说。
     */
    fun pages(
        frames: List<Frame>,
        gapMs: Long = DEFAULT_GAP_MS,
        similar: Double = DEFAULT_SIMILAR,
    ): List<Page> {
        // 时间线的顺序不一定就是讲的顺序，切页前先按时刻排
        val sorted = frames.filter { it.text.isNotBlank() }.sortedBy { it.atMs }
        if (sorted.isEmpty()) return emptyList()

        // 先把帧按页分组
        val groups = ArrayList<ArrayList<Frame>>()
        for (frame in sorted) {
            val group = groups.lastOrNull()
            val prev = group?.lastOrNull()
            val same = group != null && prev != null &&
                samePage(group[0], prev, frame, gapMs, similar)
            if (!same) groups.add(ArrayList())
            groups[groups.size - 1].add(frame)
        }

        // 再把每一组算成一页
        val out = ArrayList<Page>()
        for (i in groups.indices) {
            val group = groups[i]
            val first = group[0]
            val last = group[group.size - 1]
            var end = last.atMs
            // 下一张紧挨着出现：这一页一直显示到那一刻，终点用下一段的起点兜底
            val next = groups.getOrNull(i + 1)?.get(0)
            if (next != null && next.atMs - end <= gapMs) end = next.atMs
            // 时刻倒退的脏数据不能让终点跑到起点前面
            if (end < first.atMs) end = first.atMs
            // 同一页认了多次：一模一样的只留一份，不一样的按认出来的先后摆着
            val text = group.map { it.text.trim() }.distinct().joinToString(" ")
            out.add(Page(i + 1, first.atMs, end, text, first.board))
        }
        return out
    }

    /**
     * 这一帧算不算上一页的延续。
     *
     * 拿这一页的第一帧做对比，而不是拿上一帧：链着一帧一帧比，
     * OCR 每回差一个字就会一路漂下去，页会越切越碎。
     */
    private fun samePage(
        first: Frame,
        prev: Frame,
        frame: Frame,
        gapMs: Long,
        similar: Double,
    ): Boolean {
        // 板书和课件画面不是一回事：分开算页
        if (frame.board != prev.board) return false
        // 中间空了很久：多半已经翻页，或者画面里一直没有字
        if (frame.atMs - prev.atMs > gapMs) return false
        // 字差太多：不是同一页
        if (similarity(first.text, frame.text) < similar) return false
        return true
    }

    /**
     * 两段字的相似度：0..1，1 表示是同一段话。
     *
     * 口径：先把标点和空格去掉（OCR 每次认出来的标点都不一样，比字靠谱得多），
     * 再看较短的那一段有多少字被较长的那一段盖住——量的是最长公共子序列的长度。
     * 不按较长串算比例，是因为同一页 PPT 被认两次时，一次多认出几个字、
     * 一次少认出几个字都是常事，只要内容还是那些就该算同一页。
     *
     * 相似度正好等于阈值时算同一页：切页的条件是「低于」阈值。
     */
    fun similarity(a: String, b: String): Double {
        val x = plain(a)
        val y = plain(b)
        if (x.isEmpty() && y.isEmpty()) return 1.0
        if (x.isEmpty() || y.isEmpty()) return 0.0
        if (x.length > MAX_ALIGN_CHARS || y.length > MAX_ALIGN_CHARS) return dice(x, y)
        return lcsLength(x, y).toDouble() / minOf(x.length, y.length)
    }

    /**
     * 从时间线的单元里取出能算页的那些：板书和课件画面。
     *
     * 逐字稿不算：那是老师说的话，一直在变，摊到画面页上没有意义；
     * 截图也不算：图片本身不是一页画面。
     */
    fun framesOf(units: List<NoteTimeline.Unit>): List<Frame> {
        val out = ArrayList<Frame>()
        for (unit in units) {
            if (unit.kind != NoteTimeline.Kind.板书 && unit.kind != NoteTimeline.Kind.画面) continue
            out.add(Frame(unit.startMs, unit.text, unit.kind == NoteTimeline.Kind.板书))
        }
        // 时间线的顺序不一定就是讲的顺序，排一遍再交给切页
        out.sortBy { it.atMs }
        return out
    }

    /** 一页的说明：板书写「板书：xxx」，课件画面写「画面：xxx」。 */
    fun summary(page: Page): String {
        val label = if (page.board) "板书" else "画面"
        val text = page.text.trim()
        if (text.isEmpty()) return label + "：未识别到文字"
        return label + "：" + text
    }

    /**
     * 整段速览：每页一行，形如 `## 第 1 页 [00:12-00:45]`。
     *
     * 时刻用 mm:ss，和笔记里的时间戳一个写法，看的人不用换脑子。
     */
    fun outline(pages: List<Page>): String {
        if (pages.isEmpty()) return ""
        return pages.joinToString("\n") { page ->
            "## 第 " + page.index + " 页 [" + clock(page.startMs) + "-" + clock(page.endMs) + "]"
        }
    }

    /** 导出的 Markdown：每页一段，标题行带起止时刻，下面是这一页上的字。 */
    fun export(pages: List<Page>): String {
        if (pages.isEmpty()) return ""
        val sb = StringBuilder()
        for (page in pages) {
            if (sb.isNotEmpty()) sb.append("\n\n")
            sb.append("## 第 ").append(page.index).append(" 页 [")
                .append(clock(page.startMs)).append("-").append(clock(page.endMs)).append("]\n")
                .append(summary(page))
        }
        return sb.toString()
    }

    /** 毫秒换算成 mm:ss。 */
    private fun clock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
    }

    /** 只留下字和数字：标点、空格不算，比字之前先滤掉它们。 */
    private fun plain(s: String): String {
        val sb = StringBuilder(s.length)
        for (c in s) if (c.isLetterOrDigit()) sb.append(c)
        return sb.toString()
    }

    /** 最长公共子序列的长度：一维滚动数组，省地方。 */
    private fun lcsLength(a: String, b: String): Int {
        val dp = IntArray(b.length + 1)
        for (i in a.indices) {
            // diag 记着左上方那个值
            var diag = 0
            for (j in 1..b.length) {
                val up = dp[j]
                dp[j] = if (a[i] == b[j - 1]) diag + 1 else maxOf(dp[j], dp[j - 1])
                diag = up
            }
        }
        return dp[b.length]
    }

    /** 字频口径的相似度：文字太长、不做逐字对齐时用它兜底。 */
    private fun dice(a: String, b: String): Double {
        val left = HashMap<Char, Int>()
        for (c in a) left[c] = (left[c] ?: 0) + 1
        var hit = 0
        for (c in b) {
            val n = left[c] ?: 0
            if (n > 0) {
                hit++
                left[c] = n - 1
            }
        }
        return 2.0 * hit / (a.length + b.length)
    }
}
