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

/**
 * 学习报告：数字从课库和卡片里来，报告得说得像人话。
 */
@RunWith(AndroidJUnit4::class)
class MainActivityStudyTest {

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

    /** 没课的时候报告也是报告。 */
    @Test
    fun 没课也有报告() {
        val report = activity!!.currentStudyReport()
        assertTrue("课数不该是负的", report.courses >= 0)
        assertTrue("不该有负的复习", report.reviews >= 0)
    }

    /** 存了课就有课数和字数。 */
    @Test
    fun 存了课有数字() {
        val act = activity!!
        NoteStore.save(context, "study-test-" + System.currentTimeMillis(), "统计课", "一二三四五")
        val report = act.currentStudyReport()
        assertTrue("课数不对：" + report.courses, report.courses >= 1)
        assertTrue("字数不对：" + report.chars, report.chars >= 5)
    }

    /** 报告里有一句人话。 */
    @Test
    fun 报告说人话() {
        val text = activity!!.currentStudyReport().summary()
        assertTrue("太空了：" + text, text.isNotBlank())
        assertTrue("没提课：" + text, text.contains("节课"))
    }

    /** 最近这些天摆得出来。 */
    @Test
    fun 最近几天摆得出来() {
        val report = activity!!.currentStudyReport()
        assertEquals("天数不对", 14, report.days.size)
    }
}
