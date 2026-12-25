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
 * 导出到 Obsidian：课库能列成笔记，也能打成一个 zip。
 */
@RunWith(AndroidJUnit4::class)
class MainActivityVaultTest {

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

    /** 课库里存一节课。 */
    private fun saveCourse(title: String): String {
        val link = "vault-test-" + System.currentTimeMillis() + "-" + title.length
        NoteStore.save(context, link, title, "这节课的正文。")
        return link
    }

    /** 课库能列成导出要的样子。 */
    @Test
    fun 课库能列成笔记() {
        val act = activity!!
        saveCourse("课程甲")
        val notes = act.vaultNotes()
        assertTrue("课库是空的", notes.isNotEmpty())
        assertTrue("没有课程甲", notes.any { it.title == "课程甲" })
    }

    /** 每条笔记都带着链接和正文，导出来才是完整的。 */
    @Test
    fun 笔记带链接和正文() {
        val act = activity!!
        saveCourse("课程乙")
        val note = act.vaultNotes().first { it.title == "课程乙" }
        assertTrue("没链接", note.link.isNotBlank())
        assertTrue("没正文", note.markdown.contains("正文"))
    }

    /** 导出的 zip 真的有东西。 */
    @Test
    fun 导出的zip有内容() {
        val act = activity!!
        saveCourse("课程丙")
        val bytes = VaultExport.zip(act.vaultNotes())
        assertTrue("zip 是空的", bytes.size > 100)
    }

    /** 空课库也不该崩。 */
    @Test
    fun 课库空着也不崩() {
        val act = activity!!
        val bytes = VaultExport.zip(act.vaultNotes())
        assertTrue("不该崩", bytes.size > 0)
    }
}
