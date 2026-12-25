package com.anchornotes.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.File
import java.util.zip.ZipFile

/**
 * 本机文件里掏东西：PDF 逐页画成图，PPT 把幻灯片图片取出来，音频看看有没有音轨。
 *
 * 这些活儿要真的碰文件和解码器，所以这个文件和 LocalImport 那一类不一样：
 * LocalImport 负责「这是什么文件」，这里负责「把里面的东西取出来」。
 *
 * 取出来的东西一律交给上层：图给 OCR 认字，音轨给转写听内容。
 */
object LocalFiles {

    /** 认字用的图，宽度固定：太窄认不准，太宽白费算力。 */
    private const val PAGE_WIDTH = 1600

    /**
     * PDF 逐页画成图：每页一张，回调给出去。返回画了几页。
     *
     * 一页一页画，画完一页就给一页，不攒着：
     * 几十页的 PDF 全攒在内存里，一次就能把 App 撑死。
     */
    fun renderPdf(file: File, onPage: (Bitmap) -> Unit): Int {
        if (!file.isFile) return 0
        var fd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        return try {
            fd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(fd)
            var count = 0
            for (i in 0 until renderer.pageCount) {
                val page = renderer.openPage(i)
                try {
                    val width = page.width.coerceAtLeast(1)
                    val height = page.height.coerceAtLeast(1)
                    val bitmap = Bitmap.createBitmap(
                        PAGE_WIDTH,
                        (PAGE_WIDTH.toLong() * height / width).toInt().coerceAtLeast(1),
                        Bitmap.Config.ARGB_8888,
                    )
                    // PDF 的底子是透明的：铺白底，认字才认得出黑字
                    bitmap.eraseColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    onPage(bitmap)
                    count++
                } finally {
                    page.close()
                }
            }
            count
        } catch (t: Throwable) {
            Log.w("AnchorNotes", "PDF 画不出来：" + t.message)
            0
        } finally {
            try {
                renderer?.close()
            } catch (_: Throwable) {
            }
            try {
                fd?.close()
            } catch (_: Throwable) {
            }
        }
    }

    /**
     * PPT/PPTX 里的幻灯片图片：按顺序取出来。
     *
     * 幻灯片本身就是一张张图（ppt/media 里的那些），
     * 把它们取出来认字，比解析幻灯片结构靠谱得多：
     * 认字认的是屏幕上真正显示的东西。
     *
     * 矢量图（emf/wmf）认不了，跳过。
     */
    fun slideImages(file: File): List<Bitmap> {
        val out = ArrayList<Bitmap>()
        if (!file.isFile) return out
        var zip: ZipFile? = null
        try {
            zip = ZipFile(file)
            val names = ArrayList<String>()
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!entry.isDirectory) names.add(entry.name)
            }
            for (name in LocalImport.slideImagesOf(names)) {
                if (LocalImport.isVectorImage(name)) continue
                val entry = zip.getEntry(name) ?: continue
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                out.add(bitmap)
            }
        } catch (t: Throwable) {
            Log.w("AnchorNotes", "幻灯片取不出来：" + t.message)
        } finally {
            try {
                zip?.close()
            } catch (_: Throwable) {
            }
        }
        return out
    }

    /** 读一张图：读不出来返回空。 */
    fun decodeImage(file: File): Bitmap? {
        if (!file.isFile) return null
        return try {
            BitmapFactory.decodeFile(file.absolutePath)
        } catch (t: Throwable) {
            Log.w("AnchorNotes", "图片打不开：" + t.message)
            null
        }
    }

    /**
     * 这个文件有没有音频轨：能转写就返回 true。
     *
     * 纯视频文件也有音轨，所以这条不能用来分视频和音频；
     * 它只回答「这份文件里有没有能听的东西」。
     */
    fun hasAudio(file: File): Boolean {
        if (!file.isFile) return false
        var extractor: MediaExtractor? = null
        return try {
            extractor = MediaExtractor()
            extractor.setDataSource(file.absolutePath)
            var found = false
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    found = true
                    break
                }
            }
            found
        } catch (t: Throwable) {
            Log.w("AnchorNotes", "音轨认不出来：" + t.message)
            false
        } finally {
            try {
                extractor?.release()
            } catch (_: Throwable) {
            }
        }
    }
}