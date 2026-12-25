package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * 自测卡片的状态：练过几遍、什么时候该再见它，得记着。
 */
@RunWith(AndroidJUnit4::class)
class QuizStateTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private val link = "https://www.bilibili.com/video/BV1xx411c7mD?p=1"

    private fun clean() {
        val file = File(NoteStore.dir(context), NoteStore.keyOf(link) + ".srs")
        if (file.exists()) file.delete()
    }

    private fun card(id: String, reps: Int = 0, dueAt: Long = 0L): SrsScheduler.Card =
        SrsScheduler.Card(
            id = id,
            question = "问题 " + id,
            answer = "答案 " + id,
            atMs = 1000L,
            stability = 2.5,
            difficulty = 4.5,
            dueAt = dueAt,
            lastAt = 2000L,
            reps = reps,
            lapses = 0,
        )

    @Test
    fun 没有就是空的() {
        clean()
        val cards = QuizState.load(context, link)
        assertTrue("没有状态就是空的", cards.list.isEmpty())
    }

    @Test
    fun 存一张卡读得回来() {
        clean()
        QuizState.save(context, link, QuizState.Cards(listOf(card("a", 3, 99999L))))
        val back = QuizState.load(context, link)
        assertEquals(1, back.list.size)
        assertEquals("a", back.list[0].id)
        assertEquals(3, back.list[0].reps)
        assertEquals(99999L, back.list[0].dueAt)
    }

    @Test
    fun 多张卡都在() {
        clean()
        QuizState.save(context, link, QuizState.Cards(listOf(card("a"), card("b"), card("c"))))
        assertEquals(3, QuizState.load(context, link).list.size)
    }

    @Test
    fun 同编号的覆盖不重复() {
        clean()
        QuizState.put(context, link, card("a", reps = 1))
        QuizState.put(context, link, card("a", reps = 5))
        val cards = QuizState.load(context, link)
        assertEquals("同编号只留一张", 1, cards.list.size)
        assertEquals(5, cards.list[0].reps)
    }

    @Test
    fun 新编号追加在后面() {
        clean()
        QuizState.put(context, link, card("a"))
        QuizState.put(context, link, card("b"))
        val cards = QuizState.load(context, link)
        assertEquals(2, cards.list.size)
        assertEquals("b", cards.list[1].id)
    }

    @Test
    fun 文件坏了读成空的() {
        clean()
        val file = File(NoteStore.dir(context), NoteStore.keyOf(link) + ".srs")
        file.parentFile?.mkdirs()
        file.writeText("这不是 json")
        assertTrue("坏文件要读成空的", QuizState.load(context, link).list.isEmpty())
    }

    @Test
    fun 能按编号找到卡() {
        clean()
        val cards = QuizState.Cards(listOf(card("a"), card("b")))
        assertNotNull(QuizState.find(cards, "b"))
        assertNull(QuizState.find(cards, "z"))
    }
}
