package com.anchornotes.app

import android.content.Intent
import android.os.SystemClock
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 专注模式：切版面之后，视频和笔记该在的在、该收的收。
 */
@RunWith(AndroidJUnit4::class)
class MainActivityFocusTest {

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

    /** 切版面：跟用户点按钮一样，得在主线程上动。 */
    private fun setLayout(act: MainActivity, layout: FocusMode.Layout) {
        instrumentation.runOnMainSync { act.setFocusLayout(layout) }
        instrumentation.waitForIdleSync()
    }

    /** 平时是普通版面，进进出出都对得上。 */
    @Test
    fun 专注版面切得动() {
        val act = activity!!
        assertEquals("一开始就该是普通版面", FocusMode.Layout.普通, act.focusLayout())
        setLayout(act, FocusMode.Layout.上下)
        assertEquals("切到上下不对", FocusMode.Layout.上下, act.focusLayout())
        setLayout(act, FocusMode.Layout.左右)
        assertEquals("切到左右不对", FocusMode.Layout.左右, act.focusLayout())
        setLayout(act, FocusMode.Layout.纯笔记)
        assertEquals("切到纯笔记不对", FocusMode.Layout.纯笔记, act.focusLayout())
        setLayout(act, FocusMode.Layout.普通)
        assertEquals("退出来不对", FocusMode.Layout.普通, act.focusLayout())
    }

    /** 左右分屏：视频和笔记得同时在屏幕上。 */
    @Test
    fun 左右分屏视频和笔记都在() {
        val act = activity!!
        setLayout(act, FocusMode.Layout.左右)
        val box = act.findViewById<View>(R.id.video_box)
        val area = act.findViewById<View>(R.id.transcript_area)
        assertEquals("视频不该藏着", View.VISIBLE, box.visibility)
        assertEquals("笔记不该藏着", View.VISIBLE, area.visibility)
    }

    /** 纯笔记：视频收起来，笔记留着。 */
    @Test
    fun 纯笔记把视频收起来() {
        val act = activity!!
        setLayout(act, FocusMode.Layout.纯笔记)
        val box = act.findViewById<View>(R.id.video_box)
        val area = act.findViewById<View>(R.id.transcript_area)
        assertEquals("视频该收起来", View.GONE, box.visibility)
        assertEquals("笔记该留着", View.VISIBLE, area.visibility)
    }

    /** 专注的时候只留笔记那一页，免得来回切页签把分屏弄乱。 */
    @Test
    fun 专注时只露笔记页() {
        val act = activity!!
        setLayout(act, FocusMode.Layout.上下)
        val note = act.findViewById<View>(R.id.page_note)
        assertEquals("笔记页该在", View.VISIBLE, note.visibility)
        val transcript = act.findViewById<View>(R.id.page_transcript)
        assertEquals("字幕页该收起来", View.GONE, transcript.visibility)
    }

    /** 退出专注：版面回到普通，两个区块都还在。 */
    @Test
    fun 退出来恢复原样() {
        val act = activity!!
        setLayout(act, FocusMode.Layout.纯笔记)
        setLayout(act, FocusMode.Layout.普通)
        val box = act.findViewById<View>(R.id.video_box)
        val area = act.findViewById<View>(R.id.transcript_area)
        assertEquals("视频该回来", View.VISIBLE, box.visibility)
        assertEquals("笔记该回来", View.VISIBLE, area.visibility)
    }
}
