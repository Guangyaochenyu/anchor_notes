package com.anchornotes.app

import android.os.SystemClock
import android.util.Log

/**
 * 课堂笔记：随着课堂进行，增量地长出来。
 *
 * 每隔一会儿看一次逐字稿：
 * - 新讲出来的字攒够一批，就让模型在已有笔记上补充和修正；
 * - 板书更新了也送一次（板书是老师强调的重点，最该进笔记）。
 *
 * 同一时刻只发一个请求：上一个回来了、处理完了才发下一个。
 */
class NoteTask(
    private val client: M4Client,
    /** 最新的逐字稿（校对后的全文）。 */
    private val transcript: () -> String,
    /** 最新的板书和课件画面。 */
    private val ocr: () -> OcrRefs,
    /** 笔记更新了。 */
    private val onNote: (String) -> Unit,
    /** 状态变化（给界面上的标题行用）。 */
    private val onStatus: (String) -> Unit = {},
    /** 给笔记标时间用的时间线。 */
    private val timeline: NoteTimeline? = null,
    /** 每一秒有多少条笔记用到了它：密度曲线靠它画。 */
    private val onDensity: (IntArray) -> Unit = {},
    /** 现成的图：用来把笔记里写坏的图片地址认回来。 */
    private val shots: () -> List<ImageServer.Shot> = { emptyList() },
) {

    @Volatile
    private var running = false
    private var thread: Thread? = null

    /** 已经吃进笔记的逐字稿长度。 */
    private var notedUpTo = 0

    /** 上一次用过的板书版本。 */
    private var lastStamp = 0L

    /** 上次生成笔记的时间。 */
    private var lastAt = 0L

    /**
     * 换回来以前存的笔记。
     *
     * 存下来的那份已经打好时间戳了，别再打一遍。
     */
    fun restore(markdown: String) {
        if (markdown.isBlank()) return
        // 给模型看的是干净的那份：别把时间戳标签喂给模型
        this.markdown = NoteReplays.plain(markdown)
        this.stamped = markdown
        onNote(this.stamped)
    }

    /**
     * 手动往笔记里加东西（比如截下来的画面）。
     *
     * 追加在最后一段下面；下次增量更新会把它当成已有笔记的一部分带上去。
     */
    fun append(markdown: String) {
        if (markdown.isBlank()) return
        val joined = this.markdown.trimEnd() + "\n\n" + markdown.trim() + "\n"
        this.markdown = joined.trimStart()
        publish()
    }

    /**
     * 清空：换了一节课，从头来。
     *
     * 旧笔记跟新视频对不上，留着只会把模型带偏。
     */
    fun clear() {
        markdown = ""
        stamped = ""
        resetProgress()
        onNote("")
    }

    /**
     * 重置进度：这一轮转写是从头开始的。
     *
     * 已经吃进笔记的逐字稿长度要归零，不然新文本比旧的短，
     * 增量更新会以为「没有新内容」，笔记就再也不更新了。
     */
    fun resetProgress() {
        notedUpTo = 0
        lastStamp = 0L
        lastAt = 0L
    }

    /** 现在这份笔记（干净的）：给模型看的那份，不带时间戳标签。 */
    @Volatile
    private var markdown = ""

    /** 现在这份笔记（打好时间戳的）：给页面看、给复习用。 */
    @Volatile
    private var stamped = ""

    /**
     * 现在这份笔记。
     *
     * 拿的是打好时间戳的那份：复习、书签、导出都靠它抽片段。
     */
    fun current(): String = stamped

    /**
     * 把笔记发出去：每一段标上它来自视频的哪一刻，顺带报一下用到了哪些时间段。
     */
    private fun publish() {
        val line = timeline
        if (line == null) {
            stamped = markdown
            onNote(stamped)
            return
        }
        val snap = line.snapshot()
        val result = NoteStamps.stamp(markdown, snap)
        // 图也要接上时间：点图跳回那一刻，和点时间戳是同一条路
        val shotTimes = HashMap<String, Long>()
        for ((url, unit) in snap.images) shotTimes[url] = unit.startMs
        // 打好时间戳的那份才是现在这份笔记：
        // 页面显示它、存盘存它，复习和书签也从它抽片段。
        stamped = ShotAnchor.attach(result.markdown, shotTimes)
        onNote(stamped)
        onDensity(result.density)
    }

    fun start() {
        if (running) return
        running = true
        thread = Thread { loop() }.apply {
            isDaemon = true
            name = "note-task"
            start()
        }
    }

    fun stop() {
        running = false
        val worker = thread
        thread = null
        try {
            worker?.join(1500)
        } catch (_: InterruptedException) {
        }
    }

    private fun loop() {
        while (running) {
            try {
                tick()
            } catch (t: Throwable) {
                Log.w(TAG, "笔记任务出错：" + t.message)
            }
            SystemClock.sleep(TICK_MS)
        }
    }

    private fun tick() {
        if (!client.available()) return
        val text = transcript()
        val refs = ocr()
        val added = text.length - notedUpTo
        val boardChanged = refs.stamp != lastStamp && refs.stamp > 0L
        val now = SystemClock.uptimeMillis()
        val enough = added >= MIN_CHARS
        val waited = now - lastAt >= MAX_INTERVAL_MS
        val boardReady = boardChanged && now - lastAt >= BOARD_MIN_INTERVAL_MS
        if (added <= 0 && !boardChanged) return
        if (!enough && !waited && !boardReady) return
        // 只带了新增的那一段：模型在已有笔记上改
        val addition = if (added > 0) text.substring(notedUpTo.coerceIn(0, text.length)) else ""
        val started = now
        val call = client.note(markdown, addition, refs)
        if (call.text == null) {
            onStatus("笔记没更新：" + call.failure)
            return
        }
        markdown = fixImages(NoteTidy.strip(call.text))
        notedUpTo = text.length
        lastStamp = refs.stamp
        lastAt = SystemClock.uptimeMillis()
        publish()
        Log.i(TAG, "课堂笔记已更新：" + markdown.length + " 字，耗时 " + (lastAt - started) + " ms")
        onStatus("课堂笔记 · 刚更新（" + (lastAt - started) + " ms）")
    }

    /**
     * 把模型写坏的图片地址认回来。
     *
     * 模型写长地址经常丢，只留下图上的字；认回来之后页面才不会是一张张破图。
     */
    private fun fixImages(text: String): String {
        for (line in text.lines()) {
            if (line.contains("![")) Log.i(TAG, "笔记里的图：" + line.trim().take(120))
        }
        // 这一轮根本没提到图，就不用去翻图目录了
        if (!text.contains("![")) return text
        val list = try {
            shots()
        } catch (t: Throwable) {
            emptyList<ImageServer.Shot>()
        }
        if (list.isEmpty()) return text
        val fixed = NoteImages.fix(text, list)
        if (fixed != text) {
            Log.i(TAG, "笔记里有图地址写坏了，已经按图上的字认回来")
            for (line in fixed.lines()) {
                if (line.contains("![")) Log.i(TAG, "认回来的图：" + line.trim().take(120))
            }
        }
        return fixed
    }

    private companion object {
        private const val TAG = "AnchorNotes"

        /** 隔多久看一次。 */
        const val TICK_MS = 3000L

        /** 新讲出来的字攒够这么多就更新一次。 */
        const val MIN_CHARS = 150

        /** 最多隔这么久就该更新一次，别让笔记落后太多。 */
        const val MAX_INTERVAL_MS = 45_000L

        /** 板书变了以后，等这么久再更新，免得连着点几次 OCR 就连发几轮。 */
        const val BOARD_MIN_INTERVAL_MS = 8000L
    }
}
