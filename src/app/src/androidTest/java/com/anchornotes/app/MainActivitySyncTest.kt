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
 * 同步课库：导出的包里有笔记，导回来的包能落到本地。
 */
@RunWith(AndroidJUnit4::class)
class MainActivitySyncTest {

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

    /** 课库里的笔记能打成一段 JSON。 */
    @Test
    fun 课库能导出成同步包() {
        val act = activity!!
        NoteStore.save(context, "同步测试-链接", "同步测试课", "## 正文\n第一行")
        val text = act.exportSyncPackageText()
        assertTrue("导不出内容", text.isNotEmpty())
        assertTrue("包里没有标题", text.contains("同步测试课"))
        assertTrue("包里没有链接", text.contains("同步测试-链接"))
    }

    /** 别的机器发来的包，导进来就落到本地。 */
    @Test
    fun 同步包能导回来() {
        val act = activity!!
        val link = "导入测试-" + System.currentTimeMillis()
        val pack = SyncPackage.pack(
            listOf(SyncPackage.Entry(link, "导入测试课", "导进来的正文", System.currentTimeMillis())),
            System.currentTimeMillis(),
        )
        val n = act.importSyncPackage(pack)
        assertTrue("一份都没导进来", n > 0)
        assertTrue("笔记没存下来", NoteStore.has(context, link))
        val body = NoteStore.load(context, link)
        assertTrue("正文不对", body.contains("导进来的正文"))
    }

    /** 不是同步包的东西，导不进来，也不该崩。 */
    @Test
    fun 不是同步包导不进来() {
        val act = activity!!
        assertEquals("不该导入", -1, act.importSyncPackage("这不是 JSON"))
    }

    /** 本地已经有的那份不该被覆盖成旧的。 */
    @Test
    fun 旧的包不改新笔记() {
        val act = activity!!
        val link = "新旧对比-" + System.currentTimeMillis()
        NoteStore.save(context, link, "新标题", "新正文")
        val old = SyncPackage.pack(
            listOf(SyncPackage.Entry(link, "旧标题", "旧正文", 1L)),
            1L,
        )
        act.importSyncPackage(old)
        val body = NoteStore.load(context, link)
        assertTrue("新正文被旧包盖掉了", body.contains("新正文"))
    }
}
