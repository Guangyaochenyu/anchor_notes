package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 复习的状态：上次看到哪、打了哪些书签。
 */
@RunWith(AndroidJUnit4::class)
class ReviewStateTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** 把这个测试用过的状态清掉。 */
    private fun clean(link: String) {
        val file = File(NoteStore.dir(context), NoteStore.keyOf(link) + ".state")
        if (file.exists()) file.delete()
    }

    /** 没复习过就是空的。 */
    @Test
    fun 没复习过就是空的() {
        val link = "https://test.invalid/review-a"
        clean(link)
        val state = ReviewState.load(context, link)
        assertEquals(0L, state.progressMs)
        assertEquals(0, state.segment)
        assertTrue(state.marks.isEmpty())
    }

    /** 复习到哪儿要记得住。 */
    @Test
    fun 复习进度记得住() {
        val link = "https://test.invalid/review-b"
        clean(link)
        ReviewState.saveProgress(context, link, 12345L, 2)
        val state = ReviewState.load(context, link)
        assertEquals(12345L, state.progressMs)
        assertEquals(2, state.segment)
    }

    /** 书签记得住，新的排最前面。 */
    @Test
    fun 书签记得住新的排最前() {
        val link = "https://test.invalid/review-c"
        clean(link)
        ReviewState.addMark(context, link, 1000L, "第一条")
        val state = ReviewState.addMark(context, link, 2000L, "第二条")
        assertEquals(2, state.marks.size)
        assertEquals(2000L, state.marks[0].ms)
        assertEquals("第二条", state.marks[0].text)
        assertEquals(1000L, state.marks[1].ms)
        // 再读一遍还在
        assertEquals(2, ReviewState.load(context, link).marks.size)
    }

    /** 记进度不能把书签弄丢。 */
    @Test
    fun 存进度不丢书签() {
        val link = "https://test.invalid/review-d"
        clean(link)
        ReviewState.addMark(context, link, 5000L, "留着")
        ReviewState.saveProgress(context, link, 6000L, 1)
        val state = ReviewState.load(context, link)
        assertEquals(6000L, state.progressMs)
        assertEquals(1, state.segment)
        assertEquals(1, state.marks.size)
        assertEquals("留着", state.marks[0].text)
    }
}
