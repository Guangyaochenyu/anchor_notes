package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 本地导入：认类型、给方案、挑幻灯片图片、数 PDF 页数。
 *
 * 注意断言的写法：JUnit4 的 assertEquals 把提示语放在第一个参数，
 * assertTrue/assertFalse/assertNull/assertNotNull 也是把提示语放第一个参数。
 */
@RunWith(AndroidJUnit4::class)
class LocalImportTest {

    /** 拼一个最小 PDF：有页树根节点和若干页对象。 */
    private fun pdfBytes(pages: Int): ByteArray {
        val sb = StringBuilder()
        sb.append("%PDF-1.4\n")
        sb.append("1 0 obj << /Type /Pages /Count ").append(pages).append(" >> endobj\n")
        for (i in 0 until pages) {
            sb.append(i + 2).append(" 0 obj << /Type /Page /Parent 1 0 R >> endobj\n")
        }
        sb.append("trailer << /Root 1 0 R >>\n%%EOF\n")
        return sb.toString().toByteArray(Charsets.ISO_8859_1)
    }

    /** 音频的扩展名都认得出来。 */
    @Test
    fun 音频扩展名认得出来() {
        for (ext in listOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus")) {
            assertEquals(
                "扩展名 " + ext + " 应该认出是音频",
                LocalImport.Kind.音频,
                LocalImport.kindOf("录音." + ext),
            )
        }
    }

    /** 视频的扩展名都认得出来。 */
    @Test
    fun 视频扩展名认得出来() {
        for (ext in listOf("mp4", "mkv", "mov", "avi", "webm", "m4v", "flv", "wmv", "3gp", "ts", "mts")) {
            assertEquals(
                "扩展名 " + ext + " 应该认出是视频",
                LocalImport.Kind.视频,
                LocalImport.kindOf("录像." + ext),
            )
        }
    }

    /** PDF 和 PPT 认得出来。 */
    @Test
    fun pdf和ppt认得出来() {
        assertEquals("pdf 该认成 PDF", LocalImport.Kind.PDF, LocalImport.kindOf("讲义.pdf"))
        assertEquals("ppt 该认成 PPT", LocalImport.Kind.PPT, LocalImport.kindOf("幻灯片.ppt"))
        assertEquals("pptx 该认成 PPT", LocalImport.Kind.PPT, LocalImport.kindOf("幻灯片.pptx"))
    }

    /** 图片的扩展名都认得出来。 */
    @Test
    fun 图片扩展名认得出来() {
        for (ext in listOf("png", "jpg", "jpeg", "webp", "bmp")) {
            assertEquals(
                "扩展名 " + ext + " 应该认出是图片",
                LocalImport.Kind.图片,
                LocalImport.kindOf("截图." + ext),
            )
        }
    }

    /** 扩展名大小写不敏感。 */
    @Test
    fun 扩展名大小写不敏感() {
        assertEquals("大写的 MP4 该认成视频", LocalImport.Kind.视频, LocalImport.kindOf("MOVIE.MP4"))
        assertEquals("大写的 PDF 该认成 PDF", LocalImport.Kind.PDF, LocalImport.kindOf("A.PDF"))
        assertEquals("大写的 PPTX 该认成 PPT", LocalImport.Kind.PPT, LocalImport.kindOf("DECK.PPTX"))
    }

    /** 没有扩展名的认不出来。 */
    @Test
    fun 没有扩展名认不出来() {
        assertEquals("光秃秃的名字不该认出类型", LocalImport.Kind.未知, LocalImport.kindOf("录音"))
        assertEquals("空名字也是未知", LocalImport.Kind.未知, LocalImport.kindOf(""))
    }

    /** 不在支持范围里的扩展名认不出来。 */
    @Test
    fun 不认识的扩展名认不出来() {
        assertEquals("txt 不该被认成已知类型", LocalImport.Kind.未知, LocalImport.kindOf("笔记.txt"))
        assertEquals("压缩包也不该被认成已知类型", LocalImport.Kind.未知, LocalImport.kindOf("资料.zip"))
    }

    /** 带目录的路径照样认得出来。 */
    @Test
    fun 带目录的路径认得出来() {
        assertEquals(
            "带目录也要认得出来",
            LocalImport.Kind.视频,
            LocalImport.kindOf("/storage/emulated/0/Download/lecture.mp4"),
        )
        assertEquals(
            "反斜杠也算目录",
            LocalImport.Kind.音频,
            LocalImport.kindOf("C:\\Music\\song.m4a"),
        )
    }

    /** 扩展名取出来是小写、不带点的。 */
    @Test
    fun 扩展名取小写且不含点() {
        assertEquals("扩展名要小写且不带点", "mp4", LocalImport.extensionOf("/a/b/CLIP.MP4"))
        assertEquals("没有扩展名就是空串", "", LocalImport.extensionOf("/a/b/没有扩展名"))
        assertEquals("目录里的点不算扩展名", "", LocalImport.extensionOf("/a.b/c"))
        assertEquals("结尾的点也算没有扩展名", "", LocalImport.extensionOf("clip."))
    }

    /** 音频的方案：走 ASR，不走 OCR，不能直接播。 */
    @Test
    fun 音频的方案要转写() {
        val plan = LocalImport.planOf("录音.m4a")
        assertNotNull("音频应该有方案", plan)
        assertEquals("音频的类型不对", LocalImport.Kind.音频, plan!!.kind)
        assertTrue("音频要走 ASR 转写", plan.needsAsr)
        assertFalse("音频不该走 OCR", plan.needsOcr)
        assertFalse("音频不算能直接播", plan.canPlay)
    }

    /** 视频的方案：能播，也要转写，不走 OCR。 */
    @Test
    fun 视频的方案能播也要转写() {
        val plan = LocalImport.planOf("/sdcard/Movies/讲义.mp4")
        assertNotNull("视频应该有方案", plan)
        assertEquals("视频的类型不对", LocalImport.Kind.视频, plan!!.kind)
        assertTrue("视频要能直接播", plan.canPlay)
        assertTrue("视频也要走 ASR 转写", plan.needsAsr)
        assertFalse("视频不该走 OCR", plan.needsOcr)
    }

    /** PDF、PPT、图片的方案：走 OCR，不转写，不能播。 */
    @Test
    fun 文档和图片的方案要ocr() {
        val pdf = LocalImport.planOf("讲义.pdf")
        assertNotNull("PDF 应该有方案", pdf)
        assertTrue("PDF 要走 OCR", pdf!!.needsOcr)
        assertFalse("PDF 不该转写", pdf.needsAsr)
        assertFalse("PDF 不能直接播", pdf.canPlay)

        val ppt = LocalImport.planOf("幻灯片.pptx")
        assertNotNull("PPT 应该有方案", ppt)
        assertTrue("PPT 要走 OCR", ppt!!.needsOcr)
        assertFalse("PPT 不该转写", ppt.needsAsr)

        val img = LocalImport.planOf("截图.png")
        assertNotNull("图片应该有方案", img)
        assertTrue("图片要走 OCR", img!!.needsOcr)
        assertFalse("图片不该转写", img.needsAsr)
        assertFalse("图片不能直接播", img.canPlay)
    }

    /** 认不出来的文件没有方案。 */
    @Test
    fun 认不出来的文件没有方案() {
        assertNull("txt 不该有方案", LocalImport.planOf("笔记.txt"))
        assertNull("空名字不该有方案", LocalImport.planOf(""))
    }

    /** 方案里的文件名去掉目录。 */
    @Test
    fun 方案里的文件名去掉目录() {
        val plan = LocalImport.planOf("/storage/emulated/0/Download/lecture.mp4")
        assertNotNull("视频应该有方案", plan)
        assertEquals("文件名不该带目录", "lecture.mp4", plan!!.name)
    }

    /** 方案里的文件名把非法字符换成下划线。 */
    @Test
    fun 方案里的文件名把非法字符换成下划线() {
        val plan = LocalImport.planOf("/sdcard/Movies/a:b*c?.mp4")
        assertNotNull("视频应该有方案", plan)
        assertEquals("非法字符该换成下划线", "a_b_c_.mp4", plan!!.name)
    }

    /** 幻灯片图片按 image 后面的数字排序。 */
    @Test
    fun 幻灯片图片按序号排序() {
        val entries = listOf(
            "ppt/media/image10.jpeg",
            "ppt/media/image2.png",
            "ppt/media/image1.jpg",
        )
        assertEquals(
            "该按数字顺序排，image2 要在 image10 前面",
            listOf("ppt/media/image1.jpg", "ppt/media/image2.png", "ppt/media/image10.jpeg"),
            LocalImport.slideImagesOf(entries),
        )
    }

    /** 只收 ppt/media 下的图片。 */
    @Test
    fun 幻灯片图片只收ppt目录下的图片() {
        val entries = listOf(
            "ppt/slides/slide1.xml",
            "ppt/media/image1.png",
            "ppt/embeddings/oleObject1.bin",
            "ppt/media/image2.tiff",
            "docProps/thumbnail.jpeg",
        )
        assertEquals(
            "只该收 ppt/media 下、扩展名在白名单里的图片",
            listOf("ppt/media/image1.png"),
            LocalImport.slideImagesOf(entries),
        )
    }

    /** 矢量图要单独标出来。 */
    @Test
    fun 矢量图要单独标出来() {
        assertTrue("emf 是矢量图", LocalImport.isVectorImage("ppt/media/image1.emf"))
        assertTrue("wmf 是矢量图", LocalImport.isVectorImage("image2.wmf"))
        assertFalse("png 不是矢量图", LocalImport.isVectorImage("image3.png"))
        assertFalse("jpeg 不是矢量图", LocalImport.isVectorImage("image4.jpeg"))
    }

    /** PDF 页数数得出来。 */
    @Test
    fun pdf页数数得出来() {
        assertEquals("一页的 PDF 该数出 1 页", 1, LocalImport.pdfPageCount(pdfBytes(1)))
        assertEquals("两页的 PDF 该数出 2 页", 2, LocalImport.pdfPageCount(pdfBytes(2)))
        assertEquals("三页的 PDF 该数出 3 页", 3, LocalImport.pdfPageCount(pdfBytes(3)))
    }

    /** 页对象的空白写法不一样，也要能数出来。 */
    @Test
    fun pdf页对象空格写法都能认() {
        val bytes = (
            "%PDF-1.4\n" +
                "1 0 obj << /Type/Page >> endobj\n" +
                "2 0 obj << /Type  /Page >> endobj\n" +
                "trailer << /Root 1 0 R >>\n%%EOF\n"
            ).toByteArray(Charsets.ISO_8859_1)
        assertEquals("不同空白写法都要算成一页", 2, LocalImport.pdfPageCount(bytes))
    }

    /** 页树 "/Type /Pages" 不算一页。 */
    @Test
    fun pdf页树不算页() {
        assertEquals("页树不算页", 2, LocalImport.pdfPageCount(pdfBytes(2)))
        val onlyTree = (
            "%PDF-1.4\n" +
                "1 0 obj << /Type /Pages /Count 5 >> endobj\n" +
                "trailer << /Root 1 0 R >>\n%%EOF\n"
            ).toByteArray(Charsets.ISO_8859_1)
        assertEquals("只有页树没有页对象时是 0 页", 0, LocalImport.pdfPageCount(onlyTree))
    }

    /** 数不出页数时返回 0。 */
    @Test
    fun pdf数不出页数时返回零() {
        assertEquals("空字节该是 0 页", 0, LocalImport.pdfPageCount(ByteArray(0)))
        assertEquals("太短的字节该是 0 页", 0, LocalImport.pdfPageCount("abc".toByteArray()))
        val notPdf = ByteArray(200) { 'x'.code.toByte() }
        assertEquals("没有页对象的字节该是 0 页", 0, LocalImport.pdfPageCount(notPdf))
    }
}
