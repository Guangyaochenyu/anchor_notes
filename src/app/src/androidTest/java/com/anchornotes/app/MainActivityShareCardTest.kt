package com.anchornotes.app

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
 * 分享卡片：笔记能变成卡片，卡片能画成图片。
 */
@RunWith(AndroidJUnit4::class)
class MainActivityShareCardTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private val context = instrumentation.targetContext

    private var activity: MainActivity? = null

    @Before
    fun setUp() {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity = instrumentation.startActivitySync(intent) as MainActivity
        instrumentation.waitForIdleSync()
        // 笔记先清干净：别的测试存过笔记的话，这一轮就不确定了
        clearNote(activity!!)
    }

    @After
    fun tearDown() {
        val act = activity
        activity = null
        act?.finish()
        instrumentation.waitForIdleSync()
        SystemClock.sleep(300L)
    }

    /** 清空当前笔记：留着上次那点内容，后面的判断就不可靠了。 */
    private fun clearNote(act: MainActivity) {
        val field = MainActivity::class.java.getDeclaredField("noteTask")
        field.isAccessible = true
        val task = field.get(act) as NoteTask
        val stamped = NoteTask::class.java.getDeclaredField("stamped")
        stamped.isAccessible = true
        stamped.set(task, "")
        instrumentation.waitForIdleSync()
    }

    /** 给这节课塞一段笔记。 */
    private fun setNote(act: MainActivity, text: String) {
        val field = MainActivity::class.java.getDeclaredField("noteTask")
        field.isAccessible = true
        val task = field.get(act) as NoteTask
        instrumentation.runOnMainSync { task.restore(text) }
        instrumentation.waitForIdleSync()
    }

    /** 没笔记就没卡片。 */
    @Test
    fun 没笔记没卡片() {
        assertTrue("不该有卡片", activity!!.currentShareCards().isEmpty())
    }

    /** 有笔记就有卡片。 */
    @Test
    fun 有笔记有卡片() {
        val act = activity!!
        setNote(act, "- 第一个要点\n- 第二个要点")
        val cards = act.currentShareCards()
        assertTrue("没有卡片", cards.isNotEmpty())
        assertTrue("卡片是空的", cards[0].lines.isNotEmpty())
        assertTrue("没有标题", cards[0].title.isNotBlank())
    }

    /** 卡片能画成图片。 */
    @Test
    fun 卡片能画成图片() {
        val act = activity!!
        setNote(act, "- 第一个要点\n- 第二个要点")
        val card = act.currentShareCards()[0]
        val file = File(context.cacheDir, "card-test.png")
        assertTrue("画不出来", ShareCardImage.render(card, file))
        assertTrue("文件是空的", file.exists() && file.length() > 1000)
    }

    /** 图片的分享地址对得上。 */
    @Test
    fun 分享地址对得上() {
        val uri = ShareFileProvider.uriFor(context, "abc.png")
        assertEquals("地址不对", "content://com.anchornotes.app.share/abc.png", uri.toString())
    }

    /** 长笔记分成好几张卡。 */
    @Test
    fun 长笔记分卡() {
        val act = activity!!
        val sb = StringBuilder()
        for (i in 1..40) sb.append("- 第").append(i).append("个要点\n")
        setNote(act, sb.toString())
        val cards = act.currentShareCards()
        assertTrue("该分卡：" + cards.size, cards.size >= 2)
        assertEquals("总数不对", cards.size, cards[0].total)
    }
}
