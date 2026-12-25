package com.anchornotes.app

import android.content.Intent
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Audio Overview：笔记能变成一集播客的稿子。
 */
@RunWith(AndroidJUnit4::class)
class MainActivityPodcastTest {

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

    /**
     * 一段笔记：正文后面跟着时间戳标记。
     *
     * 跟真实转写出来的笔记一个样子——时间戳是标在行尾的，不包着正文。
     */
    private fun noteText(): String {
        val first = """Transformer 用自注意力处理序列。 <span class="ts" data-t0="0" data-t1="5000">[00:00-00:05]</span>"""
        val second = """位置编码让模型知道顺序。 <span class="ts" data-t0="5000" data-t1="10000">[00:05-00:10]</span>"""
        return first + "\n" + second
    }

    /** 稿子写得出来，而且用的是笔记里的内容。 */
    @Test
    fun 稿子写得出来() {
        val act = activity!!
        setNote(act, noteText())
        val script = act.podcastScriptText()
        assertTrue("稿子是空的", script.isNotEmpty())
        assertTrue("稿子里没有笔记里的内容", script.contains("Transformer"))
        assertTrue("稿子太短了", script.length > 40)
    }

    /** 稿子能切成一段一段喂给语音合成器。 */
    @Test
    fun 稿子能切段念() {
        val act = activity!!
        setNote(act, noteText())
        val script = act.podcastScriptText()
        val chunks = PodcastScript.chunkForTts(script, 60)
        assertTrue("切不出段来", chunks.isNotEmpty())
        for (chunk in chunks) {
            assertTrue("有一段太长", chunk.length <= 60)
        }
    }
}
