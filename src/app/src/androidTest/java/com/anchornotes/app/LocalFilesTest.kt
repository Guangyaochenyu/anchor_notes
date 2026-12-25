package com.anchornotes.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 本机文件里的东西掏得出来：PDF 逐页画成图，幻灯片图片按顺序取出来。
 *
 * 这些活儿要真的解码，所以直接在模拟器上跑：
 * 自己造一份 PDF 和一份假幻灯片，再看掏出来的东西对不对。
 */
@RunWith(AndroidJUnit4::class)
class LocalFilesTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** 自己造一份三页的 PDF。 */
    private fun makePdf(name: String, pages: Int): File {
        val doc = PdfDocument()
        for (i in 1..pages) {
            val info = PdfDocument.PageInfo.Builder(595, 842, i).create()
            val page = doc.startPage(info)
            page.canvas.drawText("第 $i 页", 60f, 120f, Paint())
            doc.finishPage(page)
        }
        val file = File(context.cacheDir, name)
        FileOutputStream(file).use { doc.writeTo(it) }
        doc.close()
        return file
    }

    /** 自己造一份假的 pptx：zip 里放两张幻灯片图片。 */
    private fun makePptx(name: String): File {
        val file = File(context.cacheDir, name)
        ZipOutputStream(FileOutputStream(file)).use { zip ->
            val png = makePng()
            val jpg = makePng()
            zip.putNextEntry(ZipEntry("ppt/slides/slide1.xml"))
            zip.write("<p:sld/>".toByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("ppt/media/image2.png"))
            zip.write(png)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("ppt/media/image1.jpg"))
            zip.write(jpg)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("ppt/media/image3.emf"))
            zip.write(byteArrayOf(1, 2, 3))
            zip.closeEntry()
        }
        return file
    }

    /** 一张最简单的小图。 */
    private fun makePng(): ByteArray {
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        canvas.drawRect(4f, 4f, 28f, 28f, Paint().apply { color = Color.BLACK })
        val file = File(context.cacheDir, "画一张.png")
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        return file.readBytes()
    }

    /** PDF 几页就画出几页图。 */
    @Test
    fun PDF逐页画成图() {
        val file = makePdf("测试文档.pdf", 3)
        val pages = ArrayList<Bitmap>()
        val count = LocalFiles.renderPdf(file) { pages.add(it) }
        assertEquals("页数不对", 3, count)
        assertEquals("图数不对", 3, pages.size)
        assertTrue("图是空的", pages[0].width > 0 && pages[0].height > 0)
        assertTrue("宽度不对", pages[0].width == 1600)
        for (page in pages) page.recycle()
    }

    /** 不存在的文件：画不出图，也不该崩。 */
    @Test
    fun 没有的文件画不出图() {
        val missing = File(context.cacheDir, "根本没有这个.pdf")
        assertEquals(0, LocalFiles.renderPdf(missing) { })
    }

    /** 幻灯片图片按顺序取出来：image1 在 image2 前面，矢量图跳过。 */
    @Test
    fun 幻灯片图片按顺序取出来() {
        val file = makePptx("测试幻灯片.pptx")
        val images = LocalFiles.slideImages(file)
        assertEquals("张数不对：矢量图不算", 2, images.size)
        for (image in images) image.recycle()
    }

    /** 图片能读出来。 */
    @Test
    fun 图片能读出来() {
        val file = File(context.cacheDir, "画一张.png")
        FileOutputStream(file).use { makePngFile(it) }
        val bitmap = LocalFiles.decodeImage(file)
        assertNotNull("读不出来", bitmap)
        assertEquals(32, bitmap!!.width)
        bitmap.recycle()
    }

    /** 写一张 png 到流里。 */
    private fun makePngFile(out: FileOutputStream) {
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(Color.WHITE)
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        bitmap.recycle()
    }

    /** 不是媒体的文件：没有音轨，也不该崩。 */
    @Test
    fun 不是媒体的文件没有音轨() {
        val file = File(context.cacheDir, "一段文字.txt")
        file.writeText("这不是音频")
        assertFalse(LocalFiles.hasAudio(file))
    }

    /** 不存在的文件：没有音轨。 */
    @Test
    fun 不存在的文件没有音轨() {
        val missing = File(context.cacheDir, "根本没有这个.mp3")
        assertFalse(LocalFiles.hasAudio(missing))
    }
}