package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 字幕服务：增量实时上屏、任务提交的修改怎么落地、窗口怎么保持有界。
 * 服务本身是单线程的，这里用 processPending() 同步处理，不需要起线程。
 */
@RunWith(AndroidJUnit4::class)
class SubtitleServiceTest {

    private fun service(): SubtitleService = SubtitleService(IntArray(4) { 0 }) { _, _ -> }

    @Test
    fun appendShowsGreyRightAway() {
        val service = service()
        service.append("今天天汽很好")
        service.processPending()
        assertEquals(listOf(DiffSpan(DiffOp.PENDING, "今天天汽很好")), service.spans())
        val snap = service.snapshot()
        assertEquals("今天天汽很好", snap.tail)
        assertEquals(0, snap.refinedFrom)
        assertEquals("今天天汽很好", snap.unrefined)
        assertEquals("还没处理过一个字", 0, snap.processedChars)
    }

    @Test
    fun patchTurnsGreyIntoDiff() {
        val service = service()
        service.append("今天天汽很好")
        service.processPending()
        val snap = service.snapshot()
        service.submit(
            SubtitlePatch(snap.version, 0, "今天天汽很好", "今天天气很好。", snap.epoch),
        )
        service.processPending()
        val ops = service.spans().map { it.op }
        assertTrue("保留的确认过", ops.contains(DiffOp.KEEP))
        assertTrue("错字标红", ops.contains(DiffOp.DELETE))
        assertTrue("改对的新字标绿", ops.contains(DiffOp.INSERT))
        assertEquals("这一段已经处理完", 0, service.snapshot().unrefined.length)
        assertEquals("进度：这一段算处理过", 6, service.snapshot().processedChars)
    }

    @Test
    fun stalePatchKeepsOnlyWhatStillMatches() {
        val service = service()
        service.append("今天天汽很好我们")
        service.processPending()
        val snap = service.snapshot()
        // 识别引擎把结尾改写了，任务才把修改交回来
        service.append("今天天汽很好你们")
        service.processPending()
        service.submit(
            SubtitlePatch(snap.version, 0, "今天天汽很好我们", "今天天气很好。我们", snap.epoch),
        )
        service.processPending()
        val spans = service.spans()
        assertTrue("没被改到的前缀照样应用", spans.any { it.op == DiffOp.INSERT && it.text == "气" })
        assertTrue("被改写的那部分还是灰色", spans.any { it.op == DiffOp.PENDING && it.text == "你们" })
    }

    @Test
    fun patchStillDiffsAgainstRawText() {
        val service = service()
        service.append("设函数f x在区间上连续")
        service.processPending()
        val first = service.snapshot()
        service.submit(
            SubtitlePatch(first.version, 0, first.tail, "设函数 \$f(x)\$ 在区间上连续。", first.epoch),
        )
        service.processPending()
        val text = service.spans().joinToString("") { it.text }
        assertTrue("对比基准还是原文", text.contains("设函数") && text.contains("连续"))
        assertEquals("公式也标好了：这一段处理完", 0, service.snapshot().unrefined.length)
    }

    @Test
    fun longTailCommitsTheOldestPart() {
        val service = service()
        service.append("一二三四五六七八九十".repeat(300))
        service.processPending()
        val snap = service.snapshot()
        assertTrue(
            "尾部有界：" + snap.tail.length,
            snap.tail.length <= SubtitleService.HARD_CAP_CHARS,
        )
        assertTrue("定稿的部分照样显示", service.spans().isNotEmpty())
        assertTrue("超出上限的部分已经定稿", snap.committedChars > 0)
    }

    @Test
    fun heldTextStaysInTheWindow() {
        val service = service()
        val text = "一二三四五六七八九十".repeat(6)
        service.append(text)
        service.processPending()
        val snap = service.snapshot()
        // 任务报告：0 之后还有工作没做完
        service.holdAt(0)
        service.submit(SubtitlePatch(snap.version, 0, snap.tail, snap.tail + "。", snap.epoch))
        service.processPending()
        assertEquals("任务还没做完：留在窗口里", 0, service.snapshot().committedChars)
        // 任务做完了：这一段定稿
        service.holdAt(Int.MAX_VALUE)
        service.finish(text)
        service.processPending()
        val after = service.snapshot()
        assertEquals("做完的部分定稿", text.length - SubtitleService.SAFE_TAIL_CHARS, after.committedChars)
        assertEquals(SubtitleService.SAFE_TAIL_CHARS, after.tail.length)
    }

    @Test
    fun undispatchedTextIsNotCommitted() {
        val service = service()
        val text = "一二三四五六七八九十".repeat(10)
        service.append(text)
        service.processPending()
        val snap = service.snapshot()
        val head = snap.tail.substring(0, 60)
        service.holdAt(60)
        service.submit(SubtitlePatch(snap.version, 0, head, head + "。", snap.epoch))
        service.processPending()
        val moved = service.snapshot()
        assertEquals("前 60 字处理完，已经定稿", 60, moved.committedChars)
        assertEquals(40, moved.tail.length)
        // 任务在窗口移动之前就取好了文字：按绝对位置交回来
        val rest = text.substring(60)
        service.submit(SubtitlePatch(snap.version, 60, rest, rest + "。", snap.epoch))
        service.processPending()
        assertEquals("后面的修改照样落地", 0, service.snapshot().unrefined.length)
    }

    @Test
    fun overlongTailIsStillBoundedWhileHeld() {
        val service = service()
        service.holdAt(0)
        service.append("一二三四五六七八九十".repeat(300))
        service.processPending()
        val snap = service.snapshot()
        assertTrue(
            "任务一直不报进度，窗口照样有界：" + snap.tail.length,
            snap.tail.length <= SubtitleService.HARD_CAP_CHARS,
        )
        assertTrue("超出上限的部分已经定稿", snap.committedChars > 0)
    }

    @Test
    fun patchFromAnOldEpochIsDropped() {
        val service = service()
        service.append("今天天汽很好")
        service.processPending()
        val snap = service.snapshot()
        service.submit(
            SubtitlePatch(snap.version, 0, snap.tail, "今天天气很好。", snap.epoch + 1),
        )
        service.processPending()
        assertEquals("对不上版本的修改不落地", 6, service.snapshot().unrefined.length)
    }

    @Test
    fun resetDropsPatchesFromTheLastRound() {
        val service = service()
        service.append("今天天汽很好")
        service.processPending()
        val snap = service.snapshot()
        service.reset()
        service.processPending()
        // 新的一轮识别出了同样的文字；上一轮还在路上的修改不能落到它上面
        service.append("今天天汽很好")
        service.processPending()
        service.submit(
            SubtitlePatch(snap.version, 0, snap.tail, "今天天气很好。", snap.epoch),
        )
        service.processPending()
        assertEquals("上一轮的修改不落地", 6, service.snapshot().unrefined.length)
    }

    @Test
    fun textBeforeGivesWhatWasAlreadyWritten() {
        val snap = SubtitleSnapshot(
            version = 3,
            tail = "今天天汽很好我们一起出去走走吧",
            refinedFrom = 15,
            committedChars = 40,
            final = false,
            pieces = listOf(SubtitlePiece(0, 15, "今天天汽很好，我们一起出去走走吧。")),
            committedText = "前面说过的话。",
        )
        // 块起点在窗口中间：定稿的结尾 + 这一段里块之前的那一半
        assertEquals("前面说过的话。今天天汽很好，我们", snap.textBefore(8))
        // 整段都在块之前
        assertEquals("前面说过的话。今天天汽很好，我们一起出去走走吧。", snap.textBefore(15))
        // 最多往前看 limit 个字
        assertEquals("好，我们一起出去走走吧。", snap.textBefore(15, 12))
        // 块从窗口最开头开始：只有定稿的结尾
        assertEquals("前面说过的话。", snap.textBefore(0))
        // 窗口里前面的字还没处理过：按原文算
        val plain = SubtitleSnapshot(1, "今天天汽很好", 0, 0, false)
        assertEquals("今天天汽", plain.textBefore(4))
    }

    @Test
    fun snapshotCarriesWhatWasAlreadyWritten() {
        val service = service()
        val text = "今天天汽很好我们一起出去走走吧一二三四五六七八九十甲乙丙丁戊己庚辛壬癸子丑寅卯辰巳午未申酉戌"
        service.append(text)
        service.processPending()
        val snap = service.snapshot()
        service.submit(SubtitlePatch(snap.version, 0, "今天天汽很好", "今天天气很好。", snap.epoch))
        service.holdAt(Int.MAX_VALUE)
        service.processPending()
        val after = service.snapshot()
        assertEquals("做完的部分定稿", 6, after.committedChars)
        assertEquals("改对的留着，删掉的错字不带进来", "今天天气很好。", after.committedText)
    }

    @Test
    fun overlapIsSettledByTheLaterChunk() {
        val service = service()
        val text = "一二三四五六七八九十".repeat(8)
        service.append(text)
        service.processPending()
        val snap = service.snapshot()
        // 第二块先到（起点更晚，带着上文）
        service.submit(
            SubtitlePatch(snap.version, 48, text.substring(48), text.substring(48) + "。", snap.epoch),
        )
        service.processPending()
        // 第一块后到：重叠的部分以第二块为准
        service.submit(
            SubtitlePatch(snap.version, 0, text.substring(0, 64), text.substring(0, 64) + "！", snap.epoch),
        )
        service.processPending()
        val shown = service.snapshot().shown(0, 80)
        assertTrue("第一块只落地到第二块的起点：" + shown, shown.startsWith(text.substring(0, 48)))
        assertTrue("第二块的结果原样留着：" + shown, shown.contains(text.substring(48) + "。"))
        assertFalse("第一块多写的标点没有落地", shown.contains("！"))
    }

    @Test
    fun deepResultIsNotOverwrittenByAShallowOne() {
        val service = service()
        val text = "一二三四五六七八九十".repeat(8)
        service.append(text)
        service.processPending()
        val snap = service.snapshot()
        // 超长整理先落地
        service.submit(SubtitlePatch(snap.version, 0, text, "整理过的全文。", snap.epoch, deep = true))
        service.processPending()
        // 短句校对晚到：整段都不覆盖
        service.submit(
            SubtitlePatch(snap.version, 0, text.substring(0, 64), text.substring(0, 64) + "！", snap.epoch),
        )
        service.processPending()
        assertEquals("整理过的全文。", service.snapshot().shown(0, 80))
    }

    @Test
    fun holdsFromSeveralTasksTakeTheFrontOne() {
        val service = service()
        val text = "一二三四五六七八九十".repeat(8)
        service.append(text)
        service.processPending()
        // 超长整理还在处理前 20 个字，短句校对已经做到 60
        service.holdAt(20, "long")
        service.holdAt(60, "short")
        service.processPending()
        assertEquals("定稿不超过最靠前的那个任务", 20, service.snapshot().committedChars)
        // 超长整理做完了：短句校对还在 60
        service.holdAt(Int.MAX_VALUE, "long")
        service.processPending()
        assertEquals("另一个任务还在：定稿到它报的位置，离结尾 40 字以内的不定稿", 40, service.snapshot().committedChars)
    }

    @Test
    fun shownGivesWhatIsWrittenInTheWindow() {
        val service = service()
        service.append("今天天汽很好我们一起出去走走吧")
        service.processPending()
        val snap = service.snapshot()
        service.submit(SubtitlePatch(snap.version, 0, "今天天汽很好", "今天天气很好。", snap.epoch))
        service.processPending()
        val after = service.snapshot()
        assertEquals("处理过的按结果，没处理过的按原文", "今天天气很好。我们一起出去走走吧", after.shown(0, 15))
        assertEquals("只看其中一段", "一起出去", after.shown(8, 12))
        assertEquals("只看处理过的那一段", "今天天气很好。", after.shown(0, 6))
    }

    @Test
    fun resetClearsEverything() {
        val service = service()
        service.append("今天天汽很好")
        service.processPending()
        service.reset()
        service.processPending()
        assertEquals(emptyList<DiffSpan>(), service.spans())
        assertEquals("", service.snapshot().tail)
    }
}
