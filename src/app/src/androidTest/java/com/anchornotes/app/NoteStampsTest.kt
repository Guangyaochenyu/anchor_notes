package com.anchornotes.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 笔记上的时间戳、素材时间线和内容密度曲线。
 */
@RunWith(AndroidJUnit4::class)
class NoteStampsTest {

    /** 造一段逐字稿：分几批出来，每批记一个时间。 */
    private fun timeline(vararg batches: Pair<String, Long>): NoteTimeline {
        val tl = NoteTimeline()
        tl.reset(0L)
        var text = ""
        for ((chunk, ms) in batches) {
            text += chunk
            tl.recordTranscript(text, ms)
        }
        return tl
    }

    @Test
    fun 逐字稿的字能换算成时间() {
        val tl = timeline("今天讲唯物辩证法" to 3000L, "对立统一是根本规律" to 8000L)
        val snap = tl.snapshot()
        assertEquals(2, snap.units.size)
        assertEquals(0L, snap.units[0].startMs)
        assertEquals(3000L, snap.units[0].endMs)
        assertEquals(3000L, snap.units[1].startMs)
        assertEquals(8000L, snap.units[1].endMs)
        assertEquals(0L, snap.timeAt(0))
        assertTrue(snap.timeAt(snap.text.length - 1) in 3000L..8000L)
    }

    @Test
    fun 重新播放的旧内容还找得到时间() {
        val tl = NoteTimeline()
        tl.reset(0L)
        val first = "第一轮讲的内容很长很长很长很长"
        tl.recordTranscript(first, 5000L)
        // 重新播放：逐字稿从头再来，短得太多就是换了一轮
        tl.recordTranscript("第二轮", 60000L)
        val snap = tl.snapshot()
        assertTrue("旧内容要留着：" + snap.text, snap.text.contains("第一轮"))
        assertTrue("新内容也要在：" + snap.text, snap.text.contains("第二轮"))
        val result = NoteStamps.stamp("- " + first, snap)
        assertTrue("旧内容要标上时间：" + result.markdown, result.markdown.contains("]"))
    }

    @Test
    fun 一句话标上它来的时刻() {
        val tl = timeline("甲乙丙" to 500L)
        val result = NoteStamps.stamp("- 甲乙丙", tl.snapshot())
        assertTrue("要标上时刻：" + result.markdown, result.markdown.contains("[00:00]"))
        assertFalse("不能标成区间：" + result.markdown, result.markdown.contains("[00:00-"))
    }

    @Test
    fun 一段话标上它来的区间() {
        val tl = timeline("甲乙丙" to 3000L, "丁戊己" to 9000L)
        val result = NoteStamps.stamp("- 甲乙丙", tl.snapshot())
        assertTrue("要标成区间：" + result.markdown, result.markdown.contains("[00:00-00:02]"))
    }

    @Test
    fun 改写过的句子也能对上时间() {
        val tl = timeline("今天讲唯物辩证法的对立统一规律" to 4000L)
        // 笔记里的句子是模型改写过的，只有中间一段和原话一样
        val result = NoteStamps.stamp("- 这一段主要讲对立统一规律", tl.snapshot())
        assertTrue("要标上时间：" + result.markdown, result.markdown.contains("[00:02-00:03]"))
    }

    @Test
    fun 图片按地址对上时间() {
        val tl = NoteTimeline()
        tl.reset(0L)
        val url = "http://127.0.0.1:8765/img/shot-1.png"
        tl.recordImage(url, 45000L)
        val result = NoteStamps.stamp("![截取的画面](" + url + ")", tl.snapshot())
        assertTrue("图要标上时间：" + result.markdown, result.markdown.contains("[00:45]"))
        assertEquals("图要占一秒", 1, result.density[45])
    }

    @Test
    fun 标题和分隔线不标时间() {
        val tl = timeline("甲乙丙" to 500L)
        val result = NoteStamps.stamp("# 标题\n\n---\n\n甲乙丙", tl.snapshot())
        val out = result.markdown.split("\n")
        assertEquals("# 标题", out[0])
        assertEquals("---", out[2])
        assertTrue("正文要标上：" + result.markdown, result.markdown.contains("[00:00]"))
    }

    @Test
    fun 对不上的行原样留着() {
        val tl = timeline("甲乙丙" to 500L)
        val result = NoteStamps.stamp("- 完全不相干的一句话内容", tl.snapshot())
        assertEquals("- 完全不相干的一句话内容", result.markdown)
        assertEquals("对不上就不计数", 0, result.density.size)
    }

    @Test
    fun 每一秒有多少条笔记用到() {
        val tl = timeline("甲乙丙丁戊己" to 3000L, "己庚辛" to 9000L)
        // 第一条落在 0 到 1 秒，第二条落在 1 到 2 秒
        val result = NoteStamps.stamp("- 甲乙丙\n- 丙丁戊", tl.snapshot())
        assertEquals("只到第 2 秒", 3, result.density.size)
        assertEquals("第 0 秒一条", 1, result.density[0])
        assertEquals("第 1 秒两条", 2, result.density[1])
        assertEquals("第 2 秒一条", 1, result.density[2])
    }

    @Test
    fun 同一条笔记落在同一秒只算一次() {
        val tl = NoteTimeline()
        tl.reset(0L)
        tl.recordTranscript("甲乙丙", 500L)
        // 板书上也有同样的话：还是同一秒，不重复算
        tl.recordOcr("甲乙丙", 500L, true)
        val result = NoteStamps.stamp("- 甲乙丙", tl.snapshot())
        assertEquals("一秒只算一次", 1, result.density.size)
        assertEquals("一秒只算一次", 1, result.density[0])
    }

    @Test
    fun 表格行的时间戳塞进最后一格() {
        val tl = timeline("甲乙丙一段话" to 500L)
        val md = "| 项目 | 说明 |\n|---|---|\n| 甲乙丙 | 一段话 |"
        val result = NoteStamps.stamp(md, tl.snapshot())
        val row = result.markdown.split("\n")[2]
        assertTrue("时间戳要塞进最后一格：" + row, row.startsWith("| 甲乙丙 | 一段话 <span"))
        assertEquals("格子数不能多：" + row, 3, row.count { it == '|' })
    }

    @Test
    fun 打好的标记在网页里留着() {
        val html = HtmlRender.html("正文 <span class=\"ts\">[00:12]</span>")
        assertTrue("标记要留着：" + html, html.contains("<span class=\"ts\">"))
        assertTrue("时间要留着：" + html, html.contains("[00:12]"))
    }

    @Test
    fun 网页样式里有浅灰的时间戳() {
        val page = WebPage.note("")
        assertTrue("要有时间戳样式：" + page, page.contains(".ts {"))
        assertTrue("颜色要浅：" + page, page.contains("#b3b3b3"))
    }

    @Test
    fun 曲线算的是每秒的条数() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val view = NoteCurveView(ctx)
        view.setDuration(60000L)
        view.setDensity(intArrayOf(0, 0, 3, 3, 0, 0, 0))
        assertEquals("第 2 秒三条", 3, view.rawAt(2))
        assertEquals("第 0 秒没有", 0, view.rawAt(0))
        assertEquals("第 5 秒没有", 0, view.rawAt(5))
        assertTrue("附近几秒的平均要大于零：" + view.valueAt(2), view.valueAt(2) > 0f)
    }

    @Test
    fun 最高的点永远到九成高() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val view = NoteCurveView(ctx)
        view.setDuration(60000L)
        view.setDensity(intArrayOf(0, 0, 3, 3, 0, 0, 0))
        assertEquals("最高点要占九成高", 0.9f, view.heightRatio(view.valueAt(2)), 0.001f)
        // 内容很稀的时候也一样：稀不等于看不出来
        view.setDensity(intArrayOf(0, 0, 1, 0, 0))
        assertEquals("最高点要占九成高", 0.9f, view.heightRatio(view.valueAt(2)), 0.001f)
    }

    @Test
    fun 曲线能画出来() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        var inked = false
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val view = NoteCurveView(ctx)
            view.setDuration(60000L)
            view.setDensity(intArrayOf(0, 0, 3, 3, 0, 0, 0))
            view.setPosition(2000L)
            view.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(120, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, 400, 120)
            val bmp = Bitmap.createBitmap(400, 120, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bmp))
            for (x in 0 until 400 step 4) {
                for (y in 0 until 120 step 4) {
                    if (bmp.getPixel(x, y) != 0) inked = true
                }
            }
        }
        assertTrue("曲线上要画出东西来", inked)
    }
}
