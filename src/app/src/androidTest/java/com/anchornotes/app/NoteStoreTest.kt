package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 笔记存到本地：一个视频一份，换回来还在。
 */
@RunWith(AndroidJUnit4::class)
class NoteStoreTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun 存了能取回来() {
        val link = "https://www.bilibili.com/video/BV1storeA"
        NoteStore.save(context, link, "唯物辩证法", "- 一条笔记")
        assertEquals("- 一条笔记", NoteStore.load(context, link))
        assertTrue(NoteStore.has(context, link))
    }

    @Test
    fun 一个视频一份笔记() {
        val a = "https://www.bilibili.com/video/BV1storeAA"
        val b = "https://www.bilibili.com/video/BV1storeBB"
        NoteStore.save(context, a, "第一节", "- 甲")
        NoteStore.save(context, b, "第二节", "- 乙")
        assertEquals("- 甲", NoteStore.load(context, a))
        assertEquals("- 乙", NoteStore.load(context, b))
    }

    @Test
    fun 没存过就是空的() {
        val link = "https://www.bilibili.com/video/BV1neverStored"
        assertEquals("", NoteStore.load(context, link))
        assertFalse(NoteStore.has(context, link))
    }

    @Test
    fun 存过的能列出来() {
        val link = "https://www.bilibili.com/video/BV1storeList" + System.currentTimeMillis()
        NoteStore.save(context, link, "第三节", "- 丙")
        val list = NoteStore.list(context)
        val entry = list.firstOrNull { it.link == link }
        assertTrue("要能列出来：" + list.size, entry != null)
        assertEquals("第三节", entry!!.title)
        assertTrue(entry.updatedAt > 0L)
    }
}
