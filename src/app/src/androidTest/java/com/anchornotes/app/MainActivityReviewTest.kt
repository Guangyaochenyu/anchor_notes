package com.anchornotes.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.webkit.WebView
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.io.File

/**
 * 复习闭环在真界面上的行为：笔记页右上角那几个按钮。
 *
 * 这些事用户在真机上天天点，值得在模拟器上跑一遍：
 * 每次改动都能立刻知道有没有弄坏，不用等真机。
 */
@RunWith(AndroidJUnit4::class)
class MainActivityReviewTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    private var activity: MainActivity? = null

    /** 当前存着的视频链接：笔记要按它存，界面才会把笔记恢复出来。 */
    private val link: String by lazy {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_VIDEO_LINK, BilibiliVideo.DEFAULT_LINK) ?: BilibiliVideo.DEFAULT_LINK
    }

    /** 一份带时间戳的笔记：三条，分别在 0 秒、1 秒、3 秒。 */
    private val note = listOf(
        "- 甲 <span class=\"ts\" data-t0=\"0\" data-t1=\"0\">[00:00]</span>",
        "- 乙 <span class=\"ts\" data-t0=\"1000\" data-t1=\"2000\">[00:01]</span>",
        "- 丙 <span class=\"ts\" data-t0=\"3000\" data-t1=\"4000\">[00:03]</span>",
    ).joinToString("\n")

    @Before
    fun setUp() {
        try {
            instrumentation.uiAutomation.grantRuntimePermission(
                context.packageName,
                Manifest.permission.RECORD_AUDIO,
            )
        } catch (_: Throwable) {
            // 已经授过权或者系统不让授：不影响这个测试
        }
        // 先把笔记放好：界面一启动就会把它恢复出来
        NoteStore.save(context, link, "测试课", note)
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        activity = instrumentation.startActivitySync(intent) as MainActivity
        instrumentation.waitForIdleSync()
        // 切到笔记页
        click(activity!!.findViewById(R.id.tab_note))
    }

    @After
    fun tearDown() {
        val act = activity
        activity = null
        act?.finish()
        instrumentation.waitForIdleSync()
        // 释放是异步的：等它跑完，别和后面的测试抢内存
        SystemClock.sleep(2_000L)
    }

    /** 笔记页右上角：复习、重听、书签、自测、章节、导出，一个都不能少。 */
    @Test
    fun 笔记页的六个按钮都在() {
        val act = activity!!
        assertNotNull("缺复习按钮", act.findViewById<TextView>(R.id.note_replay))
        assertNotNull("缺重听按钮", act.findViewById<TextView>(R.id.note_repeat))
        assertNotNull("缺书签按钮", act.findViewById<TextView>(R.id.note_marks))
        assertNotNull("缺自测按钮", act.findViewById<TextView>(R.id.note_quiz))
        assertNotNull("缺章节按钮", act.findViewById<TextView>(R.id.note_chapters))
        assertNotNull("缺导出按钮", act.findViewById<TextView>(R.id.note_export))
    }

    /** 笔记恢复了：那几条时间戳都得在。 */
    @Test
    fun 恢复的笔记带着时间戳() {
        val act = activity!!
        val html = htmlOf(act)
        assertTrue("页面上要有时间戳：" + html, html.contains("data-t0"))
    }

    /** 点复习：按钮要说出现在第几段。 */
    @Test
    fun 点复习按钮会变成停下第几段() {
        val act = activity!!
        val button = act.findViewById<TextView>(R.id.note_replay)
        assertEquals("复习", button.text.toString())
        click(button)
        val text = button.text.toString()
        assertTrue("要变成停下第几段：" + text, text.startsWith("停下"))
        assertTrue("要说出第几段：" + text, text.contains("/"))
    }

    /** 点重听：只反复播这一段，按钮变成停重听。 */
    @Test
    fun 点重听按钮会变成停重听() {
        val act = activity!!
        val button = act.findViewById<TextView>(R.id.note_repeat)
        assertEquals("重听", button.text.toString())
        click(button)
        assertEquals("停重听", button.text.toString())
        // 复习按钮不能也写成「停重听」：两个按钮一样，用户分不清谁是谁
        val replay = act.findViewById<TextView>(R.id.note_replay)
        assertEquals("重听中", replay.text.toString())
    }

    /** 点书签：弹出书签清单。 */
    @Test
    fun 点书签按钮会弹出清单() {
        val act = activity!!
        click(act.findViewById(R.id.note_marks))
        SystemClock.sleep(500L)
        val root = instrumentation.uiAutomation.getRootInActiveWindow()
        assertNotNull("书签清单要弹出来", root)
        val found = root!!.findAccessibilityNodeInfosByText("书签")
        assertTrue("书签清单要弹出来", found.isNotEmpty())
    }

    /**
     * 点导出：真的写出一个文件，而且写出来的是能直接看的笔记。
     *
     * 不看分享面板：面板是系统的东西，这里要验的是 App 自己那一份。
     */
    @Test
    fun 点导出会写出能直接看的笔记() {
        val act = activity!!
        val dir = File(context.filesDir, "exports")
        if (dir.exists()) dir.listFiles()?.forEach { it.delete() }
        // 导出先问格式：这里直接走 Markdown 那一路
        instrumentation.runOnMainSync { act.exportAs("测试课", note, 0) }
        SystemClock.sleep(800L)
        closeSystemPanel()
        val files = dir.listFiles()?.filter { it.name.endsWith(".md") } ?: emptyList()
        assertTrue("导出要写出文件", files.isNotEmpty())
        val text = files.first().readText()
        assertTrue("导出的内容要带标题：" + text, text.contains("#"))
        assertTrue("导出的内容不能带标签：" + text, !text.contains("<span"))
        assertTrue("导出的内容要有时间点对照表：" + text, text.contains("## 时间点"))
        // 这几段是这轮加的：章节速览、思维导图、自测表都要在导出里
        assertTrue("导出的内容要有章节速览：" + text, text.contains("## 章节速览"))
        assertTrue("导出的内容要有思维导图：" + text, text.contains("## 思维导图"))
        assertTrue("导出的内容要有自测表：" + text, text.contains("## 自测"))
    }

    /**
     * 导出别的格式：网页和 PDF 也要真的写出来。
     *
     * 文件格式是给外人看的，坏了别人根本看不出来，所以每个都要验一遍。
     */
    @Test
    fun 导出网页和PDF也会写文件() {
        val act = activity!!
        val dir = File(context.filesDir, "exports")
        if (dir.exists()) dir.listFiles()?.forEach { it.delete() }
        instrumentation.runOnMainSync { act.exportAs("测试课", note, 1) }
        SystemClock.sleep(800L)
        closeSystemPanel()
        instrumentation.runOnMainSync { act.exportAs("测试课", note, 3) }
        SystemClock.sleep(1500L)
        closeSystemPanel()
        val files = dir.listFiles()?.map { it.name } ?: emptyList()
        assertTrue("要写出网页：" + files, files.any { it.endsWith(".html") })
        assertTrue("要写出 PDF：" + files, files.any { it.endsWith(".pdf") })
    }

    /** 章节：笔记按时间能分出章来，每章都有起止时刻。 */
    @Test
    fun 章节能按时间分出来() {
        val act = activity!!
        val chapters = act.currentChapters()
        assertTrue("要分得出章节", chapters.isNotEmpty())
        assertTrue("每章都要有起止时刻：" + chapters.size, chapters[0].endMs >= chapters[0].startMs)
    }

    /** 自测：能从笔记里抽出问答题，而且每题都带着那一刻。 */
    @Test
    fun 自测能抽出会答题的卡() {
        val act = activity!!
        instrumentation.runOnMainSync { act.startQuiz() }
        SystemClock.sleep(500L)
        val card = act.currentQuizCard()
        assertNotNull("要抽得出题目", card)
        assertTrue("题目不能空", card!!.question.isNotBlank())
        // 答错能跳回那一刻：卡上必须带着时刻
        assertTrue("卡片要带着时刻", card.atMs >= 0L)
        closeSystemPanel()
    }

    /** 自测答过之后：这张卡的复习时间要往后推，今天不该再出现。 */
    @Test
    fun 自测之后卡会记下复习时间() {
        val act = activity!!
        instrumentation.runOnMainSync { act.startQuiz() }
        SystemClock.sleep(500L)
        val card = act.currentQuizCard()
        assertNotNull("要抽得出题目", card)
        instrumentation.runOnMainSync { act.answerQuizCard(card!!.answer) }
        SystemClock.sleep(300L)
        val due = act.dueQuizCards()
        assertTrue("答对之后不该马上再出现", due.none { it.id == card!!.id })
    }

    /** 在弹窗里点一个条目：按文字找到它，再点它的位置。 */
    private fun pickDialogItem(text: String) {
        val root = instrumentation.uiAutomation.getRootInActiveWindow()
        assertNotNull("弹窗要弹出来", root)
        val items = root!!.findAccessibilityNodeInfosByText(text)
        assertTrue("弹窗里要有「" + text + "」这一项", items.isNotEmpty())
        val bounds = android.graphics.Rect()
        items[0].getBoundsInScreen(bounds)
        tapAt(bounds.centerX(), bounds.centerY())
    }

    /** 关掉系统弹出来的面板（分享面板）：它会挡住后面的操作。 */
    private fun closeSystemPanel() {
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        SystemClock.sleep(300L)
    }

    /** 点一下屏幕上的某个位置：UiAutomation 没有 click，只能自己塞触摸事件。 */
    private fun tapAt(x: Int, y: Int) {
        val now = SystemClock.uptimeMillis()
        val down = android.view.MotionEvent.obtain(
            now, now, android.view.MotionEvent.ACTION_DOWN, x.toFloat(), y.toFloat(), 0,
        )
        val up = android.view.MotionEvent.obtain(
            now, now + 60, android.view.MotionEvent.ACTION_UP, x.toFloat(), y.toFloat(), 0,
        )
        instrumentation.uiAutomation.injectInputEvent(down, true)
        instrumentation.uiAutomation.injectInputEvent(up, true)
        down.recycle()
        up.recycle()
    }

    /**
     * 点笔记里的时间戳：请求要被应用自己接住，不能真的跳到别处去。
     */
    @Test
    fun 点时间戳由应用自己接住() {
        val act = activity!!
        val web = act.findViewById<WebView>(R.id.note_web)
        instrumentation.runOnMainSync {
            web.loadDataWithBaseURL(
                "https://local.anchor/",
                WebPage.note(HtmlRender.html(note)),
                "text/html",
                "utf-8",
                null,
            )
        }
        assertTrue("页面要加载出来", waitForPage(web))

        // 页面自己的 client 是应用设的那个：点时间戳的请求要由应用接住，
        // 不能真的导航到别的地方去
        val before = AtomicReference("")
        val after = AtomicReference("")
        instrumentation.runOnMainSync { before.set(web.url) }
        instrumentation.runOnMainSync {
            web.evaluateJavascript("document.querySelector('.ts').click()", null)
        }
        SystemClock.sleep(2_500L)
        instrumentation.runOnMainSync { after.set(web.url) }
        assertTrue(
            "不该真的跳出去：" + before.get() + " -> " + after.get(),
            before.get() == after.get(),
        )
    }

    /** 在主线程点一下：界面只能在主线程上碰。 */
    private fun click(view: View) {
        instrumentation.runOnMainSync { view.performClick() }
        instrumentation.waitForIdleSync()
    }

    /** 页面上现在的 HTML：用来确认笔记恢复了。 */
    private fun htmlOf(act: MainActivity): String {
        val web = act.findViewById<WebView>(R.id.note_web)
        val value = AtomicReference("")
        val done = CountDownLatch(1)
        instrumentation.runOnMainSync {
            web.evaluateJavascript(
                "(function(){var c=document.getElementById('c');" +
                    "return c ? c.innerHTML : '';})()",
            ) { result ->
                value.set(result ?: "")
                done.countDown()
            }
        }
        done.await(10, TimeUnit.SECONDS)
        return value.get()
    }

    /** 等页面加载完。 */
    private fun waitForPage(web: WebView): Boolean {
        for (i in 0 until 40) {
            val ready = AtomicReference("")
            val done = CountDownLatch(1)
            instrumentation.runOnMainSync {
                web.evaluateJavascript("document.readyState") { value ->
                    ready.set(value ?: "")
                    done.countDown()
                }
            }
            done.await(5, TimeUnit.SECONDS)
            if (ready.get().contains("complete")) return true
            SystemClock.sleep(250L)
        }
        return false
    }

    private companion object {
        const val PREFS = "anchor_notes"
        const val KEY_VIDEO_LINK = "video_link"
    }
}
