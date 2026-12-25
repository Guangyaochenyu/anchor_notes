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

    private fun newTask(seen: MutableList<String>, timeline: NoteTimeline? = null): NoteTask {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return NoteTask(
            client = M4Client(context, "", "", "MiniMax-M3"),
            transcript = { "" },
            ocr = { OcrRefs.EMPTY },
            onNote = { seen += it },
            timeline = timeline,
        )
    }

    /**
     * 恢复的笔记要带着时间戳。
     *
     * 复习、重听、书签都靠时间戳抽片段：没有它，这三样全是哑的。
     */
    @Test
    fun 恢复的笔记带着时间戳() {
        val seen = mutableListOf<String>()
        val task = newTask(seen)
        val saved = "- 甲 <span class=\"ts\" data-t0=\"1000\" data-t1=\"2000\">[00:01]</span>"
        task.restore(saved)
        assertTrue("恢复的笔记要带着时间戳：" + task.current(), task.current().contains("data-t0"))
        assertTrue("复习要抽得出片段", NoteReplays.segments(task.current()).isNotEmpty())
    }

    /**
     * 笔记更新之后也要带着时间戳。
     *
     * 页面显示的是打好时间戳的那份，但抽片段用的是另一份：
     * 两份不是一份的话，转写一更新，复习就哑了。
     */
    @Test
    fun 更新之后的笔记带着时间戳() {
        val seen = mutableListOf<String>()
        val timeline = NoteTimeline()
        timeline.recordTranscript("各位老师好", 1000L)
        val task = newTask(seen, timeline)
        task.append("- 各位老师好")
        assertTrue("笔记要带着时间戳：" + task.current(), task.current().contains("data-t0"))
        assertTrue("复习要抽得出片段", NoteReplays.segments(task.current()).isNotEmpty())
    }
}
