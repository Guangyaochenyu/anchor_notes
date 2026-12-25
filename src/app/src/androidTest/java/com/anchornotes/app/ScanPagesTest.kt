package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 拍照扫板书/幻灯片的纯逻辑测试：页码、排序、删除、移动、正文拼接、导出清单、猜标题。
 */
@RunWith(AndroidJUnit4::class)
class ScanPagesTest {

    /** 造一页，省得每个用例都写全四个字段。 */
    private fun page(index: Int, title: String, text: String, imageName: String = ""): ScanPages.Page =
        ScanPages.Page(index, title, text, imageName)

    /** 三页样例：编号故意乱，好看出排序有没有偷偷重排。 */
    private fun sample(): List<ScanPages.Page> = listOf(
        page(7, "第一章", "第一页正文", "p1.jpg"),
        page(9, "第二章", "第二页正文", "p2.jpg"),
        page(11, "第三章", "第三页正文", "p3.jpg"),
    )

    /** 页名就是「第几页」。 */
    @Test
    fun 页名就是第几页() {
        assertEquals("页名格式不对", "第 3 页", ScanPages.pageLabel(3))
    }

    /** 两位数的页码也要拼得对。 */
    @Test
    fun 两位数的页码也拼得对() {
        assertEquals("两位数页码拼错了", "第 12 页", ScanPages.pageLabel(12))
    }

    /** 第一页的页名是「第 1 页」。 */
    @Test
    fun 第一页的页名是第1页() {
        assertEquals("首页页名不对", "第 1 页", ScanPages.pageLabel(1))
    }

    /** 排好序以后页码从 1 开始连着排。 */
    @Test
    fun 排好序以后页码连着排() {
        val ordered = ScanPages.order(sample())
        assertTrue("页码必须从 1 开始连着排", ordered.map { it.index } == listOf(1, 2, 3))
    }

    /** 排序只改编号，不改拍照的先后。 */
    @Test
    fun 排序不改变拍照的先后() {
        val ordered = ScanPages.order(sample())
        assertEquals(
            "拍照顺序不能被打乱",
            listOf("第一章", "第二章", "第三章"),
            ordered.map { it.title },
        )
    }

    /** 重新编号以后文字和图片都还得在。 */
    @Test
    fun 重新编号以后文字和图片都还在() {
        val ordered = ScanPages.order(sample())
        assertEquals("正文丢了", "第一页正文", ordered[0].text)
        assertEquals("图片文件名丢了", "p1.jpg", ordered[0].imageName)
        assertEquals("第三页正文丢了", "第三页正文", ordered[2].text)
    }

    /** 文字还是空的页（OCR 还没回来）也要留着占位。 */
    @Test
    fun 空文字的页也照样留着() {
        val pages = listOf(page(1, "第一章", ""), page(2, "第二章", "正文"))
        val ordered = ScanPages.order(pages)
        assertEquals("空页不该被丢掉", 2, ordered.size)
        assertEquals("空页的编号照样给", 2, ordered[1].index)
    }

    /** 一页都没有时排序完还是空的。 */
    @Test
    fun 空列表排序完还是空的() {
        assertTrue("空列表不该排出页来", ScanPages.order(emptyList()).isEmpty())
    }

    /** 删掉中间一页，剩下的重新连着编号。 */
    @Test
    fun 删掉中间一页剩下重新编号() {
        val left = ScanPages.removeAt(sample(), 1)
        assertEquals("删完应该剩两页", 2, left.size)
        assertEquals("剩下的要重新编号", listOf(1, 2), left.map { it.index })
        assertEquals("留下的第一页是原来的第一章", "第一章", left[0].title)
        assertEquals("留下的第二页是原来的第三章", "第三章", left[1].title)
    }

    /** 删掉最后一页，剩下的重新连着编号。 */
    @Test
    fun 删掉最后一页剩下重新编号() {
        val left = ScanPages.removeAt(sample(), 2)
        assertEquals("删完应该剩两页", 2, left.size)
        assertEquals("剩下的要重新编号", listOf(1, 2), left.map { it.index })
        assertFalse("不该把第一章也删掉", left.map { it.title }.contains("第三章"))
    }

    /** 删越界的页原样返回，不能崩。 */
    @Test
    fun 删越界的页原样返回() {
        val pages = sample()
        val left = ScanPages.removeAt(pages, 9)
        assertEquals("越界删除不该少页", 3, left.size)
        assertEquals("越界删除不该动内容", pages.map { it.title }, left.map { it.title })
    }

    /** 删负数的页也原样返回。 */
    @Test
    fun 删负数的页原样返回() {
        val pages = sample()
        val left = ScanPages.removeAt(pages, -1)
        assertEquals("负数下标不该删页", 3, left.size)
        assertEquals("负数下标不该动内容", pages.map { it.title }, left.map { it.title })
    }

    /** 把最后一页挪到最前面。 */
    @Test
    fun 挪到最前面() {
        val moved = ScanPages.moveTo(sample(), 2, 0)
        assertEquals(
            "挪到最前之后顺序要变成第三章、第一章、第二章",
            listOf("第三章", "第一章", "第二章"),
            moved.map { it.title },
        )
    }

    /** 把第一页挪到最后面。 */
    @Test
    fun 挪到最后面() {
        val moved = ScanPages.moveTo(sample(), 0, 2)
        assertEquals(
            "挪到最后之后顺序要变成第二章、第三章、第一章",
            listOf("第二章", "第三章", "第一章"),
            moved.map { it.title },
        )
    }

    /** 挪到自己原来的位置，结果还是原样。 */
    @Test
    fun 挪到自己原来的位置还是原样() {
        val moved = ScanPages.moveTo(sample(), 1, 1)
        assertEquals(
            "原地不动顺序不该变",
            listOf("第一章", "第二章", "第三章"),
            moved.map { it.title },
        )
    }

    /** 挪完以后页码重新连着排。 */
    @Test
    fun 挪完以后页码连着排() {
        val moved = ScanPages.moveTo(sample(), 2, 0)
        assertTrue("挪完页码要连着排", moved.map { it.index } == listOf(1, 2, 3))
    }

    /** 来源页越界就原样返回，不能崩。 */
    @Test
    fun 来源页越界原样返回() {
        val pages = sample()
        val moved = ScanPages.moveTo(pages, 5, 0)
        assertEquals("来源越界不该动页数", 3, moved.size)
        assertEquals("来源越界不该动内容", pages.map { it.title }, moved.map { it.title })
    }

    /** 目标页越界就原样返回。 */
    @Test
    fun 目标页越界原样返回() {
        val pages = sample()
        val tooBig = ScanPages.moveTo(pages, 0, 9)
        assertEquals("目标越界不该动页数", 3, tooBig.size)
        assertEquals("目标越界不该动内容", pages.map { it.title }, tooBig.map { it.title })
        val negative = ScanPages.moveTo(pages, 0, -1)
        assertEquals("目标负数不该动页数", 3, negative.size)
        assertEquals("目标负数不该动内容", pages.map { it.title }, negative.map { it.title })
    }

    /** 笔记正文：每页一段，段首是标题行，下面是这一页的文字。 */
    @Test
    fun 笔记正文每页一段带标题() {
        val note = ScanPages.toNote(sample())
        assertEquals(
            "笔记格式不对",
            "## 第 7 页 第一章\n第一页正文\n\n## 第 9 页 第二章\n第二页正文\n\n## 第 11 页 第三章\n第三页正文",
            note,
        )
    }

    /** 文字为空的页只留标题行，不写空正文。 */
    @Test
    fun 空文字的页只留标题行() {
        val pages = listOf(page(1, "第一章", "正文"), page(2, "第二章", "   "))
        val note = ScanPages.toNote(pages)
        assertEquals(
            "空页不该多出正文行",
            "## 第 1 页 第一章\n正文\n\n## 第 2 页 第二章",
            note,
        )
    }

    /** 一页都没有时正文是空串。 */
    @Test
    fun 没有页的时候笔记是空串() {
        assertEquals("空笔记该是空串", "", ScanPages.toNote(emptyList()))
    }

    /** 笔记里的页码用页自己的编号。 */
    @Test
    fun 笔记里的页码用页自己的编号() {
        val note = ScanPages.toNote(listOf(page(7, "第七章", "正文")))
        assertEquals("页码该用页自己的编号", "## 第 7 页 第七章\n正文", note)
    }

    /** 排好序以后不该凭空多出页来。 */
    @Test
    fun 排好序以后不多出页() {
        val ordered = ScanPages.order(sample())
        val missing = ordered.firstOrNull { it.title == "根本没拍过的标题" }
        assertNull("不该凭空多出这一页", missing)
    }

    /** 导出清单：一页对一页，字段一一对上。 */
    @Test
    fun 导出清单一页对一页() {
        val pdf = ScanPages.toPdfPages(sample())
        assertEquals("导出页数该跟页数一样", 3, pdf.size)
        assertEquals("标题对不上", "第一章", pdf[0].title)
        assertEquals("文字对不上", "第一页正文", pdf[0].text)
        assertEquals("图片文件名对不上", "p1.jpg", pdf[0].imageName)
        assertEquals("末页标题对不上", "第三章", pdf[2].title)
    }

    /** 导出清单保持原来的顺序。 */
    @Test
    fun 导出清单保持原顺序() {
        val pdf = ScanPages.toPdfPages(sample())
        assertEquals(
            "导出顺序不能变",
            listOf("第一章", "第二章", "第三章"),
            pdf.map { it.title },
        )
    }

    /** 没有页时导出清单是空的。 */
    @Test
    fun 空列表导出清单是空的() {
        assertTrue("空页不该导出成页", ScanPages.toPdfPages(emptyList()).isEmpty())
    }

    /** 导出页大小是 A4（595 x 842 点）。 */
    @Test
    fun 导出页大小是a4() {
        assertEquals("PDF 页宽该是 595 点", 595, ScanPages.pdfPageWidth())
        assertEquals("PDF 页高该是 842 点", 842, ScanPages.pdfPageHeight())
    }

    /** 短的第一行就是标题。 */
    @Test
    fun 短的第一行就是标题() {
        val text = "第三章 光合作用\n光合作用把光能变成化学能\n别的内容"
        assertEquals("第一行该当标题", "第三章 光合作用", ScanPages.guessTitle(text))
    }

    /** 超过 30 个字就截前 30 个字加省略号。 */
    @Test
    fun 太长的一行截断加省略号() {
        val long = "字".repeat(31)
        val expected = "字".repeat(30) + "…"
        assertEquals("超长的标题该被截断", expected, ScanPages.guessTitle(long))
    }

    /** 正好 30 个字不截断。 */
    @Test
    fun 正好三十个字不截断() {
        val exact = "字".repeat(30)
        assertEquals("正好 30 个字不该被截", exact, ScanPages.guessTitle(exact))
    }

    /** 空文本猜不出标题。 */
    @Test
    fun 空文本猜不出标题() {
        assertEquals("空文本该猜不出标题", "", ScanPages.guessTitle(""))
        assertEquals("全是空白该猜不出标题", "", ScanPages.guessTitle("   \n\t  "))
    }

    /** 开头有空行也能猜到标题。 */
    @Test
    fun 开头有空行也能猜到标题() {
        assertEquals("开头有空行也该猜得到", "第三章 光合作用", ScanPages.guessTitle("\n\n第三章 光合作用"))
    }
}
