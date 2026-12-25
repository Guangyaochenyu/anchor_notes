package com.anchornotes.app

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * AI 托管：到点了自己存快照、整理笔记，原笔记不动。
 */
@RunWith(AndroidJUnit4::class)
class MainActivityTidyTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private val context = instrumentation.targetContext

    private var activity: MainActivity? = null

    @Before
    fun setUp() {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity = instrumentation.startActivitySync(intent) as MainActivity
        instrumentation.waitForIdleSync()
        // 托管的「上次干活时间」是留着跨次运行的，先清掉，测试才有干净的起点
        context.getSharedPreferences("anchor_notes", Context.MODE_PRIVATE)
            .edit().remove("auto_tidy_at").commit()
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

    /**
     * 一段够长的笔记：托管要正文长到一定分量才肯整理。
     *
     * 每行都带时间戳，跟真实转写出来的笔记一个样子。
     */
    private fun noteText(word: String): String {
        val sb = StringBuilder()
        for (i in 1..20) {
            sb.append("<span class=\"ts\" data-t0=\"").append((i - 1) * 5000)
                .append("\" data-t1=\"").append(i * 5000).append("\">")
                .append("第").append(i).append("段讲的是").append(word)
                .append("的第").append(i).append("个要点，这里再补几句让正文长到够分量。")
                .append("</span>")
            if (i < 20) sb.append("\n")
        }
        return sb.toString()
    }

    /** 托管干了活：快照存下来了。 */
    @Test
    fun 托管会存快照() {
        val act = activity!!
        setNote(act, noteText("注意力机制"))
        val n = act.runAutoTidy()
        assertTrue("什么也没干", n > 0)
        val snaps = File(context.filesDir, "snapshots")
        val files = snaps.listFiles()
        assertTrue("快照没存下来：" + snaps.absolutePath, files != null && files.isNotEmpty())
    }

    /** 到点才再干一遍：刚干完不该马上重来。 */
    @Test
    fun 托管到点才再干() {
        val act = activity!!
        setNote(act, noteText("注意力机制"))
        val first = act.runAutoTidy()
        assertTrue("第一次没干活", first > 0)
        val second = act.runAutoTidy()
        assertEquals("不该马上再干一遍", 0, second)
    }

    /** 托管只管存和整理，不改原来的笔记。 */
    @Test
    fun 托管不改原笔记() {
        val act = activity!!
        setNote(act, noteText("注意力机制"))
        val before = act.currentKeyPoints().size
        act.runAutoTidy()
        assertEquals("要点变了", before, act.currentKeyPoints().size)
    }
}
