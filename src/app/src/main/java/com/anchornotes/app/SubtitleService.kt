package com.anchornotes.app

import android.os.Process
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * 任务提交的一条修改：把第一路全文里 [start, start + raw.length) 这段原文换成 [text]。
 *
 * [start] 是这段原文在第一路全文里的绝对位置（已经定稿的字数也算在内）。任务取快照之后，
 * 窗口可能又往前定稿了一段，服务收到时按当时的定稿字数换算回尾部的位置。
 * [raw] 是任务从 [SubtitleSnapshot] 里拿到的那段文字；服务收到时原文可能已经变了，
 * 对不上的部分会被丢掉，只应用还匹配的前缀。
 * [epoch] 是任务取快照时的字幕版本：换了一轮识别，或者已经定稿的原文被识别引擎改写了，
 * 位置就全变了，这种修改直接丢弃。
 */
class SubtitlePatch(
    val version: Int,
    val start: Int,
    val raw: String,
    val text: String,
    val epoch: Int = 0,
    /** 这条修改来自超长整理：短句校对的结果不覆盖它。 */
    val deep: Boolean = false,
)

/** 尾部里一段处理过的文字：原文区间 [start, end)，处理后的文字是 [text]；[deep] 是超长整理的结果。 */
data class SubtitlePiece(val start: Int, val end: Int, val text: String, val deep: Boolean = false)

/**
 * 任务看到的当前字幕：任务从这里取要处理的文字，算出修改再提交回去。
 *
 * [tail] 是第一路还没定稿的尾部原文，[refinedFrom] 之前的部分已经处理过。
 * [committedChars] 是已经定稿的字数：任务拿它把尾部的位置换算成第一路全文里的绝对位置，
 * 也用它去对齐其它各路的参考文本。
 * [processedChars] 是已经有结果或者已经定稿的字数（绝对位置）：进度条用它算完成了多少。
 * [pieces] 是尾部里已经处理过的各段。
 * [epoch] 变了说明位置全变了（换了一轮识别、定稿的原文被改写），任务要重新开始。
 */
class SubtitleSnapshot(
    val version: Int,
    val tail: String,
    val refinedFrom: Int,
    val committedChars: Int,
    val final: Boolean,
    val epoch: Int = 0,
    val pieces: List<SubtitlePiece> = emptyList(),
    val processedChars: Int = 0,
    /** 已经定稿的那部分最后写出来的字（没处理过的按原文算），最多 [RECENT_CHARS] 个。 */
    val committedText: String = "",
) {
    /** 还没处理过的部分。 */
    val unrefined: String get() = tail.substring(refinedFrom.coerceIn(0, tail.length))

    /**
     * 窗口里 [from, to) 这一段现在写出来的字（位置相对窗口开头）：处理过的按结果，没处理过的按原文。
     * 超长整理拿它当输入：短句校对的结果已经在里面了。
     */
    fun shown(from: Int, to: Int): String {
        val builder = StringBuilder()
        val stop = to.coerceIn(0, tail.length)
        var pos = from.coerceIn(0, stop)
        for (piece in pieces) {
            if (piece.start >= stop) break
            if (piece.end <= pos) continue
            if (piece.start > pos) builder.append(tail, pos, minOf(piece.start, stop))
            if (piece.end <= stop) {
                builder.append(piece.text)
                pos = piece.end
            } else {
                // 这一段跨过了终点：只取终点之前的那一半
                val raw = tail.substring(piece.start, piece.end)
                builder.append(TextDiff.splitAt(raw, piece.text, stop - piece.start).optHead)
                pos = stop
                break
            }
        }
        if (pos < stop) builder.append(tail, pos, stop)
        return builder.toString()
    }

    /**
     * 尾部里 [position] 之前已经写出来的文字：定稿的结尾，加上窗口里这一块之前的各段（没处理过的按原文算），
     * 最多 [limit] 个字。任务用它判断模型是不是把前面的字又写了一遍。
     */
    fun textBefore(position: Int, limit: Int = RECENT_CHARS): String {
        val builder = StringBuilder(committedText)
        val stop = position.coerceIn(0, tail.length)
        var pos = 0
        for (piece in pieces) {
            if (piece.start >= stop) break
            if (piece.start > pos) builder.append(tail, pos, minOf(piece.start, stop))
            if (piece.end <= stop) {
                builder.append(piece.text)
                pos = piece.end
            } else {
                // 这一段跨过了块的起点：只取块之前的那一半
                val raw = tail.substring(piece.start, piece.end)
                builder.append(TextDiff.splitAt(raw, piece.text, stop - piece.start).optHead)
                pos = stop
                break
            }
        }
        if (pos < stop) builder.append(tail, pos, stop)
        val text = builder.toString()
        return if (text.length <= limit) text else text.substring(text.length - limit)
    }

    companion object {
        /** 往前看多少个字：判断模型是不是把前面的字又写了一遍。 */
        const val RECENT_CHARS = 96
    }
}

/**
 * 字幕服务：字幕的状态只有它有，所有改动都走消息队列，由它一个线程串行处理。
 *
 * 两条路进来：
 * 1. 识别引擎每出一个分片就把第一路的全文发过来（[append]），服务算出增量，
 *    立刻把没处理过的部分按灰色渲染出去——这条路上没有网络、没有模型排队，实时性靠它保证；
 * 2. 文本处理任务用 [snapshot] 取当前字幕，算出修改后用 [submit] 提交，
 *    服务自己把修改落到字幕上并重新渲染。修改慢一点没关系，排队不会挡住第一路。
 *
 * 字幕分三部分：已经定稿的、带着处理结果的区间、还没看过的灰色尾部。
 * 窗口有界：任务用 [holdAt] 报告自己还有工作在哪儿之后没做完，那之前的文字会定稿；
 * 尾部超过 [HARD_CAP_CHARS] 时，就算还有请求在路上，也把最早的那一段定稿——
 * 那段文字按灰色留下，结果回来已经落不下了。
 */
class SubtitleService(
    /** 依次是：确认过、没看过、新增、删除。 */
    private val colors: IntArray,
    /** 两个都渲染好了：带对比标注的那一份，和只留修改后文字的那一份。 */
    private val onRender: (CharSequence, CharSequence) -> Unit,
) {

    /**
     * 字级置信度账本：多路判定、术语库、模型判定都往这里加证据，
     * 渲染时按它给每个字算透明度。基准是第一路的全文，和这里的原文是同一份。
     */
    val confidence = ConfidenceLedger()

    private sealed class Msg {
        class Append(val text: String) : Msg()
        class Finish(val text: String) : Msg()
        class Patch(val patch: SubtitlePatch) : Msg()
        object Hold : Msg()
        class Refresh : Msg()

        /** 置信度线程带来了违禁词表：显示的时候把命中的词换成星号。 */
        class Banned(val bank: BannedBank) : Msg()

        object Reset : Msg()
        object Stop : Msg()
    }

    private val queue = LinkedBlockingQueue<Msg>()

    @Volatile
    private var running = false
    private var thread: Thread? = null

    /** 最新一份快照：任务线程直接读，不用等锁。 */
    @Volatile
    private var latest = SubtitleSnapshot(0, "", 0, 0, false)

    /** 各任务报告的「还有工作在哪儿之后没做完」：定稿不超过其中最靠前的那个。 */
    private val holds = ConcurrentHashMap<String, Int>()

    // 下面这些只在服务线程里改
    private var fullRaw = ""
    private var committedRaw = ""
    private val committedSpans = ArrayList<DiffSpan>()
    private var tail = ""
    private val results = ArrayList<SubtitlePiece>()
    private var final = false
    private var version = 0
    private var epoch = 0
    private var dirty = false

    /** 违禁词表：命中的词显示成三个星号。 */
    private var bannedBank: BannedBank? = null

    /** 违禁词表本身：模型新加的字不在基准里，只能按字面找。 */
    private var bannedWords: List<String> = emptyList()

    /** 这一轮命中的违禁词区间（基准坐标）。 */
    private val bannedRanges = ArrayList<IntRange>()

    /** 每个字所属违禁词的末尾（0 表示不属于）。 */
    private var bannedEnd = IntArray(0)

    /** 这个字是不是某个违禁词的头。 */
    private var bannedStart = BooleanArray(0)

    /** 启动服务线程。 */
    fun start() {
        if (running) return
        running = true
        thread = Thread { loop() }.apply {
            isDaemon = true
            name = "subtitle-service"
            start()
        }
    }

    /** 停掉服务线程：排队中的消息不再处理。 */
    fun stop() {
        running = false
        queue.offer(Msg.Stop)
        val worker = thread
        thread = null
        try {
            worker?.join(1500)
        } catch (_: InterruptedException) {
        }
    }

    /** 换一轮识别：清空字幕。 */
    fun reset() {
        queue.offer(Msg.Reset)
    }

    /** 第一路识别出了新全文：实时增量走这里。 */
    fun append(text: String) {
        queue.offer(Msg.Append(text))
    }

    /** 这一轮识别结束：把剩下的部分也交给任务处理。 */
    fun finish(text: String) {
        queue.offer(Msg.Finish(text))
    }

    /** 任务提交一条修改。 */
    fun submit(patch: SubtitlePatch) {
        queue.offer(Msg.Patch(patch))
    }

    /** 当前字幕：任务从这里取要处理的文字。 */
    fun snapshot(): SubtitleSnapshot = latest

    /**
     * 任务报告：自己在第一路全文里 [position] 之后还有工作没做完（排队等名额的、在途的块），
     * 定稿不要超过它；手头没有工作了就把位置报得足够靠后。任务每看一轮字幕就报一次。
     */
    fun holdAt(position: Int, task: String = "") {
        holds[task] = position
        // 让服务线程按新的进度重新看一眼窗口：任务做完的块该定稿了
        queue.offer(Msg.Hold)
    }

    /** 置信度之类的外部状态变了：重新渲染一次。 */
    fun refresh() {
        queue.offer(Msg.Refresh())
    }

    /**
     * 置信度线程带来了违禁词表：显示的时候把命中的词换成星号。
     * 命中是按当前基准实时算的：识别引擎改写了原文，命中也跟着变。
     */
    /**
     * 画面上认出来的文字：老师写的板书和课件画面。
     *
     * 拿来修正语音稿：板书是视觉证据，比同一段音频的其它识别结果可靠。
     * OCR 完一帧就更新一次，之后的校对自动带上。
     */
    @Volatile
    var ocrRefs: OcrRefs = OcrRefs.EMPTY
        private set

    /** 记下最近一次 OCR 的结果。 */
    fun setOcrRefs(refs: OcrRefs) {
        ocrRefs = refs
    }

    fun setBannedBank(bank: BannedBank) {
        queue.offer(Msg.Banned(bank))
    }

    /** 在当前线程里把排队的消息处理完（测试用：不用起线程）。 */
    internal fun processPending() {
        while (true) {
            val msg = queue.poll() ?: break
            if (!handle(msg)) break
        }
        if (dirty) {
            dirty = false
            render()
        }
    }

    private fun loop() {
        // 增量要马上上屏：优先级和识别线程一样高
        Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
        while (running) {
            val msg = try {
                queue.poll(POLL_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                break
            } ?: continue
            val keepGoing = try {
                handle(msg)
            } catch (t: Throwable) {
                Log.w(TAG, "字幕处理失败：" + t.message)
                true
            }
            if (!keepGoing) break
            if (dirty) {
                dirty = false
                render()
            }
        }
    }

    /** 处理一条消息；返回 false 表示服务要停了。 */
    private fun handle(msg: Msg): Boolean = when (msg) {
        is Msg.Append -> {
            onAppend(msg.text)
            true
        }

        is Msg.Finish -> {
            onAppend(msg.text)
            final = true
            capWindow()
            publish()
            true
        }

        is Msg.Patch -> {
            onPatch(msg.patch)
            true
        }

        is Msg.Hold -> {
            capWindow()
            publish()
            true
        }

        is Msg.Refresh -> {
            dirty = true
            true
        }

        is Msg.Banned -> {
            bannedBank = msg.bank
            bannedWords = msg.bank.all()
            dirty = true
            true
        }

        is Msg.Reset -> {
            fullRaw = ""
            committedRaw = ""
            committedSpans.clear()
            tail = ""
            results.clear()
            final = false
            version++
            epoch++
            holds.clear()
            confidence.reset()
            publish()
            dirty = true
            true
        }

        is Msg.Stop -> false
    }

    /** 第一路出了新全文：算出增量，没被改写的处理结果留着，其余按灰色渲染。 */
    private fun onAppend(text: String) {
        if (text == fullRaw) return
        // 识别引擎改写了已经定稿的部分：只保留没被改到的前缀
        if (!text.startsWith(committedRaw)) {
            truncateCommitted(commonPrefix(committedRaw, text))
        }
        val newTail = text.substring(committedRaw.length)
        val keep = commonPrefix(tail, newTail)
        val kept = ArrayList<SubtitlePiece>()
        for (r in results) {
            if (r.end <= keep) {
                kept += r
                continue
            }
            if (r.start < keep) {
                // 这段结果有一部分被改写了：没被改到的那部分结果照样留着
                val raw = tail.substring(r.start, r.end)
                val split = TextDiff.splitAt(raw, r.text, keep - r.start)
                if (split.rawHead.isNotEmpty()) kept += SubtitlePiece(r.start, keep, split.optHead, r.deep)
            }
            break
        }
        results.clear()
        results.addAll(kept)
        tail = newTail
        fullRaw = text
        // 基准变了：账本跟着走（只往后长就保留原来的分，被改写了就截断）
        confidence.setBase(text)
        version++
        capWindow()
        publish()
        dirty = true
    }

    /**
     * 任务提交了一条修改：只应用还匹配的前缀，被覆盖的旧结果清掉。
     *
     * 块和块之间有重叠，同一段文字会被两条修改先后写到：起点更晚的那一块带着上文，
     * 重叠的部分以它为准。超长整理的结果同理，不让短句校对覆盖。
     */
    private fun onPatch(patch: SubtitlePatch) {
        if (patch.epoch != epoch) {
            Log.w(TAG, "修改来自旧的一轮，丢弃")
            return
        }
        if (patch.raw.isEmpty()) return
        // 绝对位置换算回尾部的位置；有一段已经定稿了就只改还在窗口里的部分
        var start = patch.start - committedRaw.length
        var raw = patch.raw
        var text = patch.text
        if (start < 0) {
            val cut = -start
            if (cut >= raw.length) return
            text = TextDiff.splitAt(raw, text, cut).optTail
            raw = raw.substring(cut)
            start = 0
        }
        if (start > tail.length) return
        val matched = commonPrefix(tail.substring(start), raw)
        if (matched <= 0) {
            Log.w(TAG, "修改对不上原文，丢弃")
            return
        }
        val end = start + matched
        val open = openSpans(start, end, patch.deep)
        val kept = ArrayList<SubtitlePiece>()
        // 旧结果里没被这条修改覆盖的部分原样留着
        for (r in results) {
            var from = r.start
            for (span in open) {
                if (span.last < from) continue
                if (span.first >= r.end) break
                if (span.first > from) kept += cutPiece(r, from, minOf(span.first, r.end))
                from = maxOf(from, span.last + 1)
                if (from >= r.end) break
            }
            if (from < r.end) kept += cutPiece(r, from, r.end)
        }
        // 这条修改落在没被挡住的区间上
        for (span in open) {
            val from = span.first
            val to = span.last + 1
            val head = if (from > start) TextDiff.splitAt(raw, text, from - start).optTail else text
            val piece = if (to < end) {
                TextDiff.splitAt(raw.substring(from - start), head, to - from).optHead
            } else {
                head
            }
            kept += SubtitlePiece(from, to, piece, patch.deep)
        }
        kept.sortBy { it.start }
        results.clear()
        results.addAll(kept)
        version++
        capWindow()
        publish()
        dirty = true
    }

    /**
     * 这条修改能落到 [start, end) 里的哪些区间：起点比它更晚的旧结果、
     * 以及超长整理过的旧结果不让它覆盖。
     */
    private fun openSpans(start: Int, end: Int, deep: Boolean): List<IntRange> {
        val blocked = ArrayList<IntRange>()
        for (r in results) {
            val from = maxOf(r.start, start)
            val to = minOf(r.end, end)
            if (from >= to) continue
            if (r.start > start || (r.deep && !deep)) blocked += from until to
        }
        if (blocked.isEmpty()) return listOf(start until end)
        blocked.sortBy { it.first }
        val out = ArrayList<IntRange>()
        var cursor = start
        for (span in blocked) {
            if (span.first > cursor) out += cursor until span.first
            cursor = maxOf(cursor, span.last + 1)
        }
        if (cursor < end) out += cursor until end
        return out
    }

    /** 旧结果里 [from, to) 这一截：按对齐关系从结果文字里切出来。 */
    private fun cutPiece(r: SubtitlePiece, from: Int, to: Int): SubtitlePiece {
        val raw = tail.substring(r.start, r.end)
        val head = if (from > r.start) TextDiff.splitAt(raw, r.text, from - r.start).optTail else r.text
        val text = if (to < r.end) {
            TextDiff.splitAt(raw.substring(from - r.start), head, to - from).optHead
        } else {
            head
        }
        return SubtitlePiece(from, to, text, r.deep)
    }

    /** 窗口有界：任务没做完的部分留在窗口里；尾部太长就把最早的一段硬定稿。 */
    private fun capWindow() {
        val safe = tail.length - SAFE_TAIL_CHARS
        if (safe <= 0) return
        if (tail.length > HARD_CAP_CHARS) {
            // 请求一直回不来：最早的那一段按灰色定稿，结果回来已经落不下了
            commit(tail.length - HARD_CAP_CHARS)
            return
        }
        // 任务还在处理的文字不能定稿
        val hold = holds.values.minOrNull() ?: 0
        val n = minOf(safe, hold - committedRaw.length)
        if (n > 0) commit(n)
    }

    /** 把尾部前 [n] 个字定稿：处理过的按结果渲染，没处理过的按灰色定稿。 */
    private fun commit(n: Int) {
        if (n <= 0 || n > tail.length) return
        val spans = ArrayList<DiffSpan>()
        val kept = ArrayList<SubtitlePiece>()
        var pos = 0
        for (r in results) {
            if (r.start >= n) {
                kept += SubtitlePiece(r.start - n, r.end - n, r.text, r.deep)
                continue
            }
            if (r.start > pos) spans += DiffSpan(DiffOp.PENDING, tail.substring(pos, r.start))
            val raw = tail.substring(r.start, r.end)
            if (r.end <= n) {
                spans += TextDiff.diff(raw, r.text)
                pos = r.end
            } else {
                val split = TextDiff.splitAt(raw, r.text, n - r.start)
                spans += TextDiff.diff(raw.substring(0, n - r.start), split.optHead)
                if (split.rawTail.isNotEmpty()) kept += SubtitlePiece(0, r.end - n, split.optTail, r.deep)
                pos = n
            }
        }
        if (pos < n) spans += DiffSpan(DiffOp.PENDING, tail.substring(pos, n))
        committedSpans += spans
        committedRaw += tail.substring(0, n)
        tail = tail.substring(n)
        results.clear()
        results.addAll(kept)
        version++
        dirty = true
    }

    /** 定稿的原文被识别引擎改写了：截断到没被改到的地方。位置全变了，在途的修改要作废。 */
    private fun truncateCommitted(keep: Int) {
        if (keep >= committedRaw.length) return
        val trimmed = TextDiff.truncateSpans(committedSpans, keep)
        committedSpans.clear()
        committedSpans.addAll(trimmed)
        committedRaw = committedRaw.substring(0, keep)
        epoch++
        holds.clear()
    }

    /** 发布最新快照：任务从快照里取要处理的文字。 */
    private fun publish() {
        var refinedFrom = 0
        var covered = 0
        for (r in results) {
            if (r.start > refinedFrom) break
            refinedFrom = r.end
        }
        for (r in results) covered += r.end - r.start
        // 定稿部分最后写出来的字：任务拿来判断模型是不是把前面的字又写了一遍
        val recent = StringBuilder()
        var index = committedSpans.size - 1
        while (index >= 0 && recent.length < SubtitleSnapshot.RECENT_CHARS) {
            val span = committedSpans[index]
            if (span.op != DiffOp.DELETE) recent.insert(0, span.text)
            index--
        }
        latest = SubtitleSnapshot(
            version,
            tail,
            refinedFrom,
            committedRaw.length,
            final,
            epoch,
            ArrayList(results),
            committedRaw.length + covered,
            recent.toString(),
        )
    }

    /** 当前要显示的内容：定稿的 + 带结果的区间 + 灰色的尾部。 */
    internal fun spans(): List<DiffSpan> = buildSpans().first

    /**
     * 当前要显示的内容，以及每个字的可信度。
     * 两个数组一一对应：[confidence] 的第 i 个是 spans 里第 i 个字的可信度。
     *
     * 位置换算：定稿的原文就是基准的开头，尾部接在它后面；
     * 模型新增的字不在基准里，它沿用插入处那个位置的可信度。
     */
    internal fun buildSpans(): Pair<List<DiffSpan>, FloatArray> {
        // 违禁词按当前基准实时算：识别引擎改写了原文，命中的位置也跟着变
        rebuildBannedMask()
        val out = ArrayList<DiffSpan>(committedSpans.size + results.size + 2)
        val conf = ArrayList<Float>()
        // 定稿的部分：按原文顺序走一遍就知道每个字在基准里的位置
        var rawOffset = 0
        for (span in committedSpans) {
            val text = StringBuilder()
            mask(span, rawOffset, text, conf)
            out += DiffSpan(span.op, text.toString())
            if (span.op != DiffOp.INSERT) rawOffset += span.text.length
        }
        var pos = 0
        for (r in results) {
            if (r.start > pos) {
                val span = DiffSpan(DiffOp.PENDING, tail.substring(pos, r.start))
                val text = StringBuilder()
                mask(span, committedRaw.length + pos, text, conf)
                out += DiffSpan(span.op, text.toString())
            }
            val raw = tail.substring(r.start, r.end)
            var offset = 0
            for (span in TextDiff.diff(raw, r.text)) {
                val text = StringBuilder()
                mask(span, committedRaw.length + r.start + offset, text, conf)
                out += DiffSpan(span.op, text.toString())
                if (span.op != DiffOp.INSERT) offset += span.text.length
            }
            pos = r.end
        }
        if (pos < tail.length) {
            val span = DiffSpan(DiffOp.PENDING, tail.substring(pos))
            val text = StringBuilder()
            mask(span, committedRaw.length + pos, text, conf)
            out += DiffSpan(span.op, text.toString())
        }
        return out to conf.toFloatArray()
    }

    /**
     * 一段显示出来该是什么样：违禁词换成三个星号，其余照旧。
     * 显示的文字写进 [text]，每个显示字的置信度写进 [conf]。
     *
     * [rawStart] 是这一段在基准（第一路全文）里的起点。
     */
    private fun mask(span: DiffSpan, rawStart: Int, text: StringBuilder, conf: MutableList<Float>) {
        val source = span.text
        if (bannedEnd.isEmpty() && bannedWords.isEmpty()) {
            text.append(source)
            for (value in confidence.posteriors(rawStart, source.length)) conf.add(value)
            return
        }
        if (span.op == DiffOp.INSERT) {
            // 模型新增的字不在基准里：只能按字面找违禁词
            var i = 0
            while (i < source.length) {
                val word = bannedWords.firstOrNull { source.startsWith(it, i) }
                if (word != null) {
                    val value = confidence.posterior(rawStart)
                    text.append(MASK)
                    repeat(MASK.length) { conf.add(value) }
                    i += word.length
                    continue
                }
                text.append(source[i])
                conf.add(confidence.posterior(rawStart))
                i++
            }
            return
        }
        // 原文里的字：整个违禁词换成三个星号
        var i = 0
        while (i < source.length) {
            val pos = rawStart + i
            val end = if (pos < bannedEnd.size) bannedEnd[pos] else 0
            if (end > pos) {
                if (bannedStart[pos]) {
                    var lowest = 1f
                    for (k in pos until minOf(end, confidence.baseLength())) {
                        lowest = minOf(lowest, confidence.posterior(k))
                    }
                    text.append(MASK)
                    repeat(MASK.length) { conf.add(lowest) }
                }
                i++
                continue
            }
            text.append(source[i])
            conf.add(confidence.posterior(pos))
            i++
        }
    }

    /**
     * 把违禁词区间摊到每个字上：这个字属于哪个词、是不是词的头。
     * 区间按当前的基准全文重算，模型把原文改掉之后命中就跟着消失。
     */
    private fun rebuildBannedMask() {
        val bank = bannedBank
        val base = fullRaw
        bannedRanges.clear()
        if (bank != null && base.isNotEmpty()) {
            bannedRanges.addAll(bank.hits(base))
        }
        val size = base.length
        bannedEnd = IntArray(size)
        bannedStart = BooleanArray(size)
        for (range in bannedRanges) {
            for (i in range) {
                if (i < 0 || i >= size) continue
                bannedEnd[i] = range.last + 1
                if (i == range.first) bannedStart[i] = true
            }
        }
    }

    private fun render() {
        val (current, confidence) = buildSpans()
        val marked = try {
            SubtitleRender.build(current, colors, confidence)
        } catch (t: Throwable) {
            Log.w(TAG, "渲染失败：" + t.message)
            return
        }
        val plain = try {
            SubtitleRender.buildPlain(current, colors[0])
        } catch (t: Throwable) {
            Log.w(TAG, "渲染失败：" + t.message)
            return
        }
        onRender(marked, plain)
    }

    private fun commonPrefix(a: String, b: String): Int {
        val limit = minOf(a.length, b.length)
        var i = 0
        while (i < limit && a[i] == b[i]) i++
        return i
    }

    companion object {
        private const val TAG = "AnchorNotes"
        private const val POLL_MS = 200L

        /**
         * 尾部最多留这么多字：超过就把最早的一段定稿，保证窗口不会无限增长。
         * 平时只定稿任务已经做完的部分：窗口里要留够在途的块（短句校对十二路并发，每块 64 字）
         * 和超长整理还没处理的那一批（640 字），所以这个上限比它们都大得多；
         * 只有请求一直回不来时才会撞到它。
         */
        const val HARD_CAP_CHARS = 2400

        /** 离结尾不到这么多字的部分绝不定稿：识别引擎还会改写最后几个字。 */
        const val SAFE_TAIL_CHARS = 40

        /** 违禁词显示成的样子：三个星号。 */
        const val MASK = "***"
    }
}
