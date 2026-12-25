package com.anchornotes.app

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 口语书面化：界面点一下，笔记真的变干净了，原文也留了备份。
 */
@RunWith(AndroidJUnit4::class)
class MainActivityPolishTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private val context = instrumentation.targetContext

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
        SystemClock.sleep(300L)
    }

    /** 给这节课塞一段笔记。 */
    private fun setNote(act: MainActivity, text: String) {
        val field = MainActivity::class.java.getDeclaredField("noteTask")
        field.isAccessible = true
        val task = field.get(act) as NoteTask
        instrumentation.runOnMainSync { task.restore(text) }
        instrumentation.waitForIdleSync()
    }

    /** 现在屏幕上的笔记正文。 */
    private fun currentNote(act: MainActivity): String {
        val field = MainActivity::class.java.getDeclaredField("noteTask")
        field.isAccessible = true
        val task = field.get(act) as NoteTask
        return task.current()
    }

    /** 改写：跟用户点按钮一样，得在主线程上动。 */
    private fun applyPolish(act: MainActivity): Boolean {
        var ok = false
        instrumentation.runOnMainSync { ok = act.applyPolish() }
        instrumentation.waitForIdleSync()
        return ok
    }

    /** 预览：书面化之后长什么样。 */
    @Test
    fun 预览是干净的() {
        val act = activity!!
        setNote(act, "嗯，呃，就是说这个方法很好")
        val preview = act.polishPreview()
        assertTrue("预览是空的", preview.isNotEmpty())
        assertFalse("口头禅还在", preview.contains("嗯"))
        assertFalse("口头禅还在", preview.contains("就是说"))
    }

    /** 改写：真的落进笔记里。 */
    @Test
    fun 改写落进笔记() {
        val act = activity!!
        setNote(act, "嗯这个方法很好")
        assertTrue("没改成", applyPolish(act))
        val after = currentNote(act)
        assertFalse("口头禅还在", after.contains("嗯"))
        assertTrue("正文丢了", after.contains("这个方法很好"))
    }

    /** 原文备份：改坏了还能找回来。 */
    @Test
    fun 原文有备份() {
        val act = activity!!
        val raw = "嗯这个方法很好"
        setNote(act, raw)
        assertTrue("没改成", applyPolish(act))
        val dir = File(context.filesDir, "backup")
        val files = dir.listFiles()
        assertTrue("没备份", files != null && files.isNotEmpty())
        var found = false
        for (file in files!!) {
            if (file.readText().contains(raw)) found = true
        }
        assertTrue("备份里不是原文", found)
    }

    /** 时间戳标签改写后还在：跳回那一刻的本事不能丢。 */
    @Test
    fun 时间戳还在() {
        val act = activity!!
        val tag = "<span class=\"ts\" data-t0=\"0\" data-t1=\"5000\">[00:00-00:05]</span>"
        setNote(act, "嗯这个方法很好 " + tag)
        assertTrue("没改成", applyPolish(act))
        val after = currentNote(act)
        assertTrue("时间戳丢了", after.contains(tag))
        assertTrue("时刻丢了", after.contains("[00:00-00:05]"))
    }

    /** 已经规整的笔记不动：没必要改就别改。 */
    @Test
    fun 规整的笔记不动() {
        val act = activity!!
        val raw = "今天讲了三个要点。"
        setNote(act, raw)
        assertFalse("不该改却改了", applyPolish(act))
        assertTrue("正文变了", currentNote(act).contains(raw))
    }
}
