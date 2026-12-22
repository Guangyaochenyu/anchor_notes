package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 笔记任务的状态：追加、清空、进度归零。
 *
 * 排版示例不进笔记（它不是课堂内容），开始听课、换视频时才清空。
 */
@RunWith(AndroidJUnit4::class)
class NoteTaskStateTest {

    @Test
    fun 追加的内容清空后就没了() {
        val seen = mutableListOf<String>()
        val task = newTask(seen)
        task.append("- 手写的一条")
        assertTrue("追加要留下：" + task.current(), task.current().contains("手写的一条"))
        task.clear()
        assertEquals("", task.current())
        assertEquals("清空要通知页面", "", seen.last())
    }

    @Test
    fun 重置进度不影响已有笔记() {
        val seen = mutableListOf<String>()
        val task = newTask(seen)
        task.append("- 手写的一条")
        task.resetProgress()
        assertTrue(
            "重置进度不该清掉笔记：" + task.current(),
            task.current().contains("手写的一条"),
        )
    }

    private fun newTask(seen: MutableList<String>): NoteTask {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return NoteTask(
            client = M4Client(context, "", "", "MiniMax-M3"),
            transcript = { "" },
            ocr = { OcrRefs.EMPTY },
            onNote = { seen += it },
        )
    }
}
