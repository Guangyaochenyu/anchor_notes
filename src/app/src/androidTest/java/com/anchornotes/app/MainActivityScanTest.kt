package com.anchornotes.app

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileOutputStream

/**
 * 拍照扫板书：照片存得下来，扫描页导得出 PDF。
 */
@RunWith(AndroidJUnit4::class)
class MainActivityScanTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private var activity: MainActivity? = null

    @Before
    fun setUp() {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity = instrumentation.startActivitySync(intent) as MainActivity
        instrumentation.waitForIdleSync()
    }

    @After
    fun tearDown() {
        val act = activity
        activity = null
        act?.finish()
        instrumentation.waitForIdleSync()
        SystemClock.sleep(500L)
    }

    /** 造一张照片放进扫描目录。 */
    private fun fakePhoto(name: String): File {
        val dir = File(context.filesDir, "scans")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, name)
        val bitmap = Bitmap.createBitmap(320, 240, Bitmap.Config.ARGB_8888)
        Canvas(bitmap).drawColor(Color.WHITE)
        Canvas(bitmap).drawText("板书", 40f, 120f, Paint())
        FileOutputStream(file).use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        bitmap.recycle()
        return file
    }

    /** 相机写照片的地址：能打开就说明这条路通。 */
    @Test
    fun 相机能通过这个地址写照片() {
        val uri = Uri.parse("content://com.anchornotes.app.scans/测试照片.jpg")
        val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
        assertNotNull("打不开这个地址", pfd)
        pfd!!.close()
    }

    /** 扫描页导成 PDF：文件在、不是空的、确实是 PDF。 */
    @Test
    fun 扫描页导成PDF() {
        val act = activity!!
        val photo = fakePhoto("测试扫描页.jpg")
        act.addScanPage(photo, "板书第一行\n板书第二行")
        val out = File(context.cacheDir, "扫描件.pdf")
        assertTrue("导不出来", act.exportScanPdf(out))
        assertTrue("文件不在：" + out.absolutePath, out.exists())
        assertTrue("文件是空的", out.length() > 1000L)
        val head = out.readBytes().copyOfRange(0, 4).toString(Charsets.US_ASCII)
        assertEquals("不是 PDF", "%PDF", head)
    }

    /** 一页都没有：导不出来，也不该崩。 */
    @Test
    fun 没有扫描页导不出来() {
        val act = activity!!
        val out = File(context.cacheDir, "空的.pdf")
        assertFalse(act.exportScanPdf(out))
    }

    /** 扫了两页：PDF 里就是两页。 */
    @Test
    fun 扫了两页就是两页() {
        val act = activity!!
        act.addScanPage(fakePhoto("第一页.jpg"), "第一页的字")
        act.addScanPage(fakePhoto("第二页.jpg"), "第二页的字")
        val out = File(context.cacheDir, "两页.pdf")
        assertTrue(act.exportScanPdf(out))
        val text = out.readBytes().toString(Charsets.ISO_8859_1)
        assertTrue("页数不对", text.contains("/Count 2"))
    }
}