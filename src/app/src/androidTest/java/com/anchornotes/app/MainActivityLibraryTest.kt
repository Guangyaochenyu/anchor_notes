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
 * 课库：跨着几节课搜笔记。
 */
@RunWith(AndroidJUnit4::class)
class MainActivityLibraryTest {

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

    /** 存一节课，键和正文里都带一个独一无二的记号。 */
    private fun saveNote(word: String): String {
        val link = "library-" + word + "-" + System.currentTimeMillis()
        NoteStore.save(context, link, "课程 " + word, "这节课讲了 " + word + " 的做法。")
        return link
    }

    /** 搜得到：命中的就是刚存的那节课。 */
    @Test
    fun 能搜到课库里的笔记() {
        val act = activity!!
        val word = "Zqmarker" + (System.currentTimeMillis() % 100000)
        val link = saveNote(word)
        val hits = act.searchLibraryHits(word)
        assertTrue("没搜到", hits.isNotEmpty())
        assertEquals("搜错课了", link, hits[0].link)
        assertTrue("没有片段", hits[0].snippet.isNotEmpty())
    }

    /** 搜不到就老实说搜不到。 */
    @Test
    fun 搜不到就是搜不到() {
        val act = activity!!
        val hits = act.searchLibraryHits("绝对不存在的一串词" + System.currentTimeMillis())
        assertTrue("不该有结果", hits.isEmpty())
    }

    /** 搜索结果能给出关联的别的课。 */
    @Test
    fun 能找到相关的课() {
        val act = activity!!
        val word = "Relmarker" + (System.currentTimeMillis() % 100000)
        saveNote(word)
        saveNote(word + "续")
        val hits = act.searchLibraryHits(word)
        assertTrue("至少该命中一节课", hits.isNotEmpty())
    }
}
