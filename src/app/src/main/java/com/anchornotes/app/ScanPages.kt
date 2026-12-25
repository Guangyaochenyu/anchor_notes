package com.anchornotes.app

/**
 * 拍照扫板书/幻灯片：把一张张拍下来的图和 OCR 出来的文字，整理成有顺序的「页」。
 *
 * 用户的动作很直白：对着黑板、投影幕、白板一页页拍，App 把每张照片认成一段文字，
 * 最后合成一份能分享的 PDF，同时在 App 里当笔记看。
 * 所以这个文件只管一件事：把一堆散的「图 + 文字」排成一本有页码的小册子。
 *
 * 只放纯逻辑，不碰 Android 的任何东西，也不联网：
 * 拍照、OCR、画 PDF 都在外头做，这里只负责编号、排序、拼正文，于是这一层能单独测。
 *
 * 几条约定：
 * - 页码从 1 开始，界面上看到的「第几页」就是它；
 * - 文字为空的页照样留着：用户可能刚拍完还在等 OCR，先把页位占住；
 * - 排序、删除、移动都不抛异常：越界就原样返回，界面上手滑一下不至于崩。
 */
object ScanPages {

    /** 扫出来的一页。 */
    class Page(
        /** 第几页，从 1 开始。 */
        val index: Int,
        /** 这一页的标题：用户可以改，没改就用默认的。 */
        val title: String,
        /** 这一页 OCR 出来的文字。 */
        val text: String,
        /** 这一页对应的图片文件名（私有目录里的），没有就空串。 */
        val imageName: String = "",
    )

    /** 导出 PDF 用的页清单：每页一页，页大小用 A4 比例（宽 595 高 842，点）。 */
    class PdfPage(val title: String, val text: String, val imageName: String)

    /** 页名：第 3 页。 */
    fun pageLabel(index: Int): String = "第 " + index + " 页"

    /**
     * 扫出来的页按拍照顺序排好，编号从 1 重新连着排。
     *
     * 只改编号，不动顺序也不动内容：拍照的先后就是用户心里的顺序，
     * 悄悄替他调序只会让他找不着北。
     * 编号要重新连着排，是因为删过页之后原来的号会留空档（「第 1 页、第 3 页」），
     * 界面上看着别扭，导出 PDF 的目录也对不上。
     * 文字为空的页照样留着：OCR 还没回来的那几页也得占位。
     */
    fun order(pages: List<Page>): List<Page> {
        val out = ArrayList<Page>()
        for (i in pages.indices) {
            val p = pages[i]
            out.add(Page(i + 1, p.title, p.text, p.imageName))
        }
        return out
    }

    /**
     * 删掉一页，剩下的重新编号。
     *
     * 越界就原样返回，不抛异常：删除按钮可能连点两下，或者页号还没刷新，
     * 这时候崩掉最亏——用户只想少一页，不该为此丢掉整本笔记。
     */
    fun removeAt(pages: List<Page>, index: Int): List<Page> {
        if (index < 0 || index >= pages.size) return pages
        val rest = ArrayList<Page>()
        for (i in pages.indices) {
            if (i == index) continue
            rest.add(pages[i])
        }
        return order(rest)
    }

    /**
     * 把一页挪到另一个位置（插到 toIndex 前面）。
     *
     * toIndex 说的是挪完之后的最终位置（从 0 数起），
     * 也就是这一页前面会留 toIndex 页；挪到最后一位就是 pages.size - 1。
     * 只剩一页的时候挪了也等于没挪，结果还是那一页。
     * 越界同样原样返回，不抛异常：拖拽的落点可能算错一次，不该把整本笔记搭进去。
     */
    fun moveTo(pages: List<Page>, fromIndex: Int, toIndex: Int): List<Page> {
        if (fromIndex < 0 || fromIndex >= pages.size) return pages
        if (toIndex < 0 || toIndex >= pages.size) return pages
        val item = pages[fromIndex]
        val others = ArrayList<Page>()
        for (i in pages.indices) {
            if (i == fromIndex) continue
            others.add(pages[i])
        }
        // 挪完的目标位置要在剩下的页里放得下；放不下就贴边，丢不了页
        val pos = toIndex.coerceIn(0, others.size)
        others.add(pos, item)
        return order(others)
    }

    /**
     * 合并所有页的文字，按页码分隔，作为笔记正文。
     *
     * 每页一段：段首是「## 第 N 页 标题」，下一行是这一页的文字；
     * 文字为空的页只留标题行，不写空正文；段与段之间空一行，Markdown 里读着清楚。
     * 页码用页自己的编号（调用方通常先 order 过）；万一是 0 或负数，
     * 就按它在列表里的位置顶上，至少让读者看得出是第几页。
     */
    fun toNote(pages: List<Page>): String {
        if (pages.isEmpty()) return ""
        val blocks = ArrayList<String>()
        for (i in pages.indices) {
            val p = pages[i]
            val no = if (p.index >= 1) p.index else i + 1
            // 标题为空时不留多余空格，段首就是「## 第 N 页」
            val head = "## " + pageLabel(no) + (if (p.title.isBlank()) "" else " " + p.title)
            val body = p.text.trim()
            blocks.add(if (body.isEmpty()) head else head + "\n" + body)
        }
        return blocks.joinToString("\n\n")
    }

    /**
     * 给导出用的页清单。
     *
     * 顺序照原样来：导出那一步会先把页 order 好，这里不再动，免得两处各排一次对不上。
     * 只要标题、文字、图片文件名三样，画 PDF 的时候够用了。
     */
    fun toPdfPages(pages: List<Page>): List<PdfPage> {
        val out = ArrayList<PdfPage>()
        for (p in pages) {
            out.add(PdfPage(p.title, p.text, p.imageName))
        }
        return out
    }

    /** PDF 的页大小：A4 在 72dpi 下的点尺寸。 */
    fun pdfPageWidth(): Int = PDF_WIDTH

    /** PDF 的页大小：A4 在 72dpi 下的点尺寸。 */
    fun pdfPageHeight(): Int = PDF_HEIGHT

    /**
     * 猜标题：第一行太短就当正文，从第一行里截一句当标题。
     *
     * 黑板上的第一行通常就是「第三章 光合作用」这种小标题，拿它当标题最省事；
     * 超过 30 个字的多半是一整句话，截断加省略号，免得标题在 PDF 上占满一整页。
     * 整页空白返回空串，由调用方拿「第 N 页」顶上。
     */
    fun guessTitle(text: String): String {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return ""
        val line = trimmed.lines().firstOrNull { it.isNotBlank() } ?: return ""
        val title = line.trim()
        if (title.isEmpty()) return ""
        if (title.length <= MAX_TITLE_CHARS) return title
        return title.substring(0, MAX_TITLE_CHARS) + "…"
    }

    /** A4 的宽，72dpi 下的点数。 */
    private const val PDF_WIDTH = 595

    /** A4 的高，72dpi 下的点数。 */
    private const val PDF_HEIGHT = 842

    /** 猜出来的标题最多留多少字，超了就截。 */
    private const val MAX_TITLE_CHARS = 30
}
