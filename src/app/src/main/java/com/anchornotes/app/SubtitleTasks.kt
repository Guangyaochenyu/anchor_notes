package com.anchornotes.app

import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** 任务共用的节奏：多久看一次字幕。 */
private const val TICK_MS = 300L

/**
 * 一块要处理的文字：第一路全文里的绝对区间 [start, end)，[attempt] 是第几次尝试，
 * [epoch] 是取文字时的字幕版本（换了一轮识别之后，位置全变了，这种块不能再发）。
 */
internal class Chunk(val start: Int, val end: Int, val attempt: Int, val epoch: Int)

/**
 * 一次模型调用看到了什么：模型返回的原文、用了多久、结果有没有用上。
 * [note] 为空表示结果已经提交给字幕服务；否则是没用上的原因。任务每调用一次就报一次。
 */
class SynthReport(
    val text: String,
    val tookMs: Long,
    val note: String,
)

/**
 * 文本处理的进度：做到哪儿了、还有多少在路上、估算还要多久。
 * [doneChars] 是已经有结果或者已经定稿的字数，[totalChars] 是第一路全文的字数；
 * [avgMs] 是平均每块耗时，[etaMs] 是估算的剩余时间（还不知道时为 -1）。
 */
data class SynthProgress(
    val doneChars: Int,
    val totalChars: Int,
    val inFlight: Int,
    val queued: Int,
    val avgMs: Long,
    val etaMs: Long,
)

/**
 * 按块派发的任务：把要处理的文字按绝对位置切成互不重叠的块，交给固定大小的线程池并行发请求。
 *
 * 一块慢只占一个名额，别的块照常派发、照常回来；没拿到结果的块放回队列再试一次。
 * 块的位置用第一路全文里的绝对位置记：派发之后窗口往前定稿了，回来照样落得下。
 * 每看一轮字幕就把还没做完的工作报给字幕服务（[SubtitleService.holdAt]）：还没派发的文字和
 * 还在排队的、在途的块都不会被定稿；做完的块不管成没成，都不再挡着后面的文字。
 */
abstract class ChunkTask(
    protected val service: SubtitleService,
    private val onReport: (SynthReport) -> Unit,
    private val onProgress: (SynthProgress) -> Unit,
    private val ready: () -> Boolean,
    private val name: String,
    private val parallel: Int,
    private val chunkChars: Int,
) {

    private val pool: ExecutorService = Executors.newFixedThreadPool(parallel) { runnable ->
        Thread(runnable, name + "-call").apply { isDaemon = true }
    }

    /** 正在路上的请求数。 */
    private val inFlight = AtomicInteger(0)

    /** 排着队等名额的块。 */
    private val waiting = ConcurrentLinkedQueue<Chunk>()

    /** 还没做完的块按起点记数：排队的和在途的都算。 */
    private val pending = ConcurrentHashMap<Int, Int>()

    /** 已经做完的调用次数和总耗时：算平均每块要多久。 */
    private val finished = AtomicInteger(0)
    private val spentMs = AtomicLong(0)

    @Volatile
    private var running = false
    private var thread: Thread? = null

    /** 字幕的版本：换了一轮识别，或者定稿的原文被改写，就跟着变。 */
    @Volatile
    protected var epoch = -1

    fun start() {
        if (running) return
        running = true
        thread = Thread { loop() }.apply {
            isDaemon = true
            name = this@ChunkTask.name
            start()
        }
    }

    fun stop() {
        running = false
        waiting.clear()
        pending.clear()
        val worker = thread
        thread = null
        try {
            worker?.join(1500)
        } catch (_: InterruptedException) {
        }
        pool.shutdownNow()
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        while (running) {
            try {
                tick()
            } catch (t: Throwable) {
                Log.w(TAG, name + "任务出错：" + t.message)
            }
            SystemClock.sleep(TICK_MS)
        }
    }

    /** 跑一轮：把够条件的块排进队列，再把队列里的块派发出去。返回这一轮派发了多少块。 */
    internal fun tick(): Int {
        val snap = service.snapshot()
        if (snap.epoch != epoch) {
            epoch = snap.epoch
            waiting.clear()
            pending.clear()
            onNewEpoch()
        }
        enqueue(snap)
        val sent = drain()
        // 还没派发的文字不能定稿；没做完的块里最靠前的那个起点之前才能定稿
        val dispatched = dispatchedEnd(snap)
        val oldest = pending.keys.minOrNull()
        service.holdAt(if (oldest == null) dispatched else minOf(oldest, dispatched), name)
        reportProgress(snap, dispatched)
        return sent
    }

    /** 派发队列里的块，直到名额用完，或者现在不能发请求。 */
    private fun drain(): Int {
        var sent = 0
        while (inFlight.get() < parallel && ready()) {
            val chunk = waiting.poll() ?: break
            launch(chunk)
            sent++
        }
        return sent
    }

    private fun launch(chunk: Chunk) {
        inFlight.incrementAndGet()
        try {
            pool.execute {
                val started = SystemClock.uptimeMillis()
                try {
                    handle(chunk)
                } catch (t: Throwable) {
                    Log.w(TAG, name + "任务出错：" + t.message)
                } finally {
                    settle(chunk)
                    finished.incrementAndGet()
                    spentMs.addAndGet(SystemClock.uptimeMillis() - started)
                }
            }
        } catch (t: Throwable) {
            // 线程池已经关了
            settle(chunk)
        }
    }

    /** 一块做完了：名额空出来，起点上不再记着它（中途放回队列重试的会重新记上）。 */
    private fun settle(chunk: Chunk) {
        inFlight.decrementAndGet()
        pending.computeIfPresent(chunk.start) { _, count -> if (count <= 1) null else count - 1 }
    }

    private fun reportProgress(snap: SubtitleSnapshot, dispatched: Int) {
        val total = snap.committedChars + snap.tail.length
        val done = snap.processedChars.coerceIn(0, total)
        val count = finished.get()
        val avg = if (count > 0) spentMs.get() / count else 0L
        val flying = inFlight.get()
        val queued = waiting.size
        val left = ceilDiv(maxOf(0, total - dispatched), chunkChars) + queued + flying
        val eta = when {
            left == 0 -> 0L
            avg <= 0L -> -1L
            else -> ceilDiv(left, parallel).toLong() * avg
        }
        onProgress(SynthProgress(done, total, flying, queued, avg, eta))
    }

    private fun ceilDiv(a: Int, b: Int): Int = if (a <= 0) 0 else (a + b - 1) / b

    /** 等已经派发的请求都结束（测试用）。返回是否在超时之前结束。 */
    internal fun awaitIdle(timeoutMs: Long): Boolean {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (inFlight.get() > 0 && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(10)
        }
        return inFlight.get() == 0
    }

    /** 排一块进队列。 */
    internal fun offer(chunk: Chunk) {
        if (chunk.epoch != epoch) return
        waiting.offer(chunk)
        pending.merge(chunk.start, 1) { a, b -> a + b }
    }

    /** 这次调用有了结果就报一次。 */
    protected fun report(text: String, tookMs: Long, note: String) {
        onReport(SynthReport(text, tookMs, note))
    }

    /** 没拿到结果的块再试一次：超过次数就放弃，这段文字按灰色留下。 */
    internal fun retry(chunk: Chunk) {
        if (chunk.epoch != epoch) return
        if (chunk.attempt < MAX_ATTEMPTS) offer(Chunk(chunk.start, chunk.end, chunk.attempt + 1, chunk.epoch))
    }

    /** 换了一轮识别：子类把位置记号清回开头。 */
    internal abstract fun onNewEpoch()

    /** 看看现在有哪些块够条件，排进队列。 */
    internal abstract fun enqueue(snap: SubtitleSnapshot)

    /** 发一次请求：取文字、调用、把关、提交。跑在线程池里。 */
    internal abstract fun handle(chunk: Chunk)

    /** 已经排进队列的文字到第一路全文的哪儿为止：没派发的文字不会定稿。 */
    internal abstract fun dispatchedEnd(snap: SubtitleSnapshot): Int

    internal companion object {
        const val TAG = "AnchorNotes"

        /** 一块最多试几次。 */
        const val MAX_ATTEMPTS = 2
    }
}

/**
 * 文本处理任务：盯着字幕服务，把还没处理过的文字按绝对位置切成块，一块一块并行交给模型。
 *
 * 每一块都是一次全新的会话：只带这一块的第一路原文、同一段音频其它几路的参考文本
 * （按块长裁剪）和按读音对上的候选词，不带前文，也不带历史。
 * 一次请求同时做完文本处理和公式标注。
 */
class RefineTask(
    service: SubtitleService,
    private val client: M4Client,
    private val terms: TermBank,
    private val paths: PathTexts,
    onReport: (SynthReport) -> Unit = {},
    onProgress: (SynthProgress) -> Unit = {},
    /** 现在能不能发请求；测试用它顶替网络判断。放在最后：测试直接写尾随 lambda 就行。 */
    ready: () -> Boolean = { client.available() },
) : ChunkTask(service, onReport, onProgress, ready, "subtitle-refine", REFINE_PARALLEL, CHUNK_CHARS) {

    /** 下一块从哪儿开始：按第一路全文的绝对位置往后排，块和块留一点重叠。 */
    private var nextStart = 0

    /** 已经派出去的块覆盖到哪儿：后面没有新字就不再发。 */
    private var covered = 0
    private var lastVersion = -1
    private var lastChangeMs = 0L

    override fun onNewEpoch() {
        nextStart = 0
        covered = 0
        lastVersion = -1
    }

    override fun dispatchedEnd(snap: SubtitleSnapshot): Int = covered

    override fun enqueue(snap: SubtitleSnapshot) {
        // 已经处理过的字不用再发
        val refined = snap.committedChars + snap.refinedFrom
        if (nextStart < refined) nextStart = refined
        if (covered < refined) covered = refined
        val now = SystemClock.uptimeMillis()
        if (snap.version != lastVersion) {
            lastVersion = snap.version
            lastChangeMs = now
        }
        // 识别引擎还会改写最后几个字：那一截先不发；这一轮结束了、或者说话停了一会儿，就都可以发
        val settled = snap.final || now - lastChangeMs >= IDLE_MS
        val end = snap.committedChars + snap.tail.length
        val limit = if (settled) end else end - DISPATCH_MARGIN
        while (covered < limit) {
            var stop = minOf(nextStart + CHUNK_CHARS, limit)
            // 剩下的不够一块：并进这一块，免得发一个很短的请求
            if (limit - stop in 1 until MIN_CHUNK_CHARS) stop = limit
            if (!settled && stop - nextStart < MIN_CHUNK_CHARS) break
            offer(Chunk(nextStart, stop, 1, snap.epoch))
            covered = stop
            // 下一块往前挪一步，留出重叠：后一块带着上文，重叠的部分以它为准
            nextStart = stop - OVERLAP_CHARS
        }
    }

    override fun handle(chunk: Chunk) {
        val snap = service.snapshot()
        if (snap.epoch != epoch) return
        val from = chunk.start - snap.committedChars
        if (from < 0 || from >= snap.tail.length) return
        val to = minOf(chunk.end - snap.committedChars, snap.tail.length)
        val base = snap.tail.substring(from, to)
        if (base.isBlank()) return
        val chosen = terms.candidates(base, CANDIDATE_LIMIT)
        // 参考按这一块的长度带：同一段音频在别的路上字数不一样（英文比汉字长两三倍），带全了才认得出
        // 对齐时前后各多带几个字的原文：这一块太短、错字太多时，靠前后文才找得到它在别的路上的位置
        val lead = minOf(ANCHOR_CHARS, from)
        val anchor = snap.tail.substring(from - lead, minOf(snap.tail.length, to + ANCHOR_CHARS))
        val references = paths.references(chunk.start, base.length * 3 + REFERENCE_SLACK, anchor, lead)
        val before = snap.tail.substring(maxOf(0, from - NEIGHBOR_CHARS), from)
        val after = snap.tail.substring(to, minOf(snap.tail.length, to + NEIGHBOR_CHARS))
        // 和邻块重叠的那两段：模型把重叠区的字提前写进这一块，同样当越界裁掉
        val overlap = minOf(OVERLAP_CHARS, base.length / 2)
        val beforeOverlap = snap.tail.substring(from, minOf(snap.tail.length, from + overlap))
        val afterOverlap = snap.tail.substring(maxOf(0, to - overlap), to)
        val started = SystemClock.uptimeMillis()
        val call = client.refine(base, references, chosen, service.ocrRefs)
        val took = SystemClock.uptimeMillis() - started
        if (call.text == null) {
            report(call.raw, took, call.failure)
            if (call.retryable) retry(chunk)
            return
        }
        val cleaned = SynthText.trimOverreach(
            base,
            SynthText.clean(call.text, base),
            before,
            after,
            references,
            beforeOverlap,
            afterOverlap,
        )
        // 前面已经写出来的字，模型又写了一遍：裁掉
        val recent = snap.textBefore(from)
        val deduped = SynthText.dropRepeatedHead(cleaned, base, recent)
        val reason = SynthText.reject(deduped, base, chosen, references, recent)
            ?: if (SynthText.plausible(base, deduped, references)) null else "长度对不上"
        if (reason != null) {
            Log.w(TAG, "文本处理结果不可用：" + reason)
            report(call.text, took, reason)
            retry(chunk)
            return
        }
        service.submit(SubtitlePatch(snap.version, chunk.start, base, deduped, snap.epoch))
        report(call.text, took, "")
    }

    private companion object {
        /** 一块多少字。实测这个接口上 64 字以内思考量很小、几秒就回，再长思考量暴涨。 */
        const val CHUNK_CHARS = 64

        /** 相邻两块重叠多少字：后一块带着上文，重叠的部分以它为准。 */
        const val OVERLAP_CHARS = 16

        /** 还没凑够这么长的块先不发，等后面的字。 */
        const val MIN_CHUNK_CHARS = 8

        /** 离结尾不到这么多字的部分先不发：识别引擎还会改写最后几个字。 */
        const val DISPATCH_MARGIN = 24

        /** 字幕这么久没变（说话停顿）就把剩下的也发出去。 */
        const val IDLE_MS = 2_500L

        /** 同时最多发几路请求：原来三路的四倍。运行久了模型优化跟不上离线识别，靠并发补上。 */
        const val REFINE_PARALLEL = 12

        /** 每次最多附多少条候选词。 */
        const val CANDIDATE_LIMIT = 40

        /** 其它各路的参考文本比一块多带几个字。 */
        const val REFERENCE_SLACK = 12

        /** 裁越界补字时，前后各看几个字的原文。 */
        const val NEIGHBOR_CHARS = 8

        /** 按内容对齐参考时，前后各多带几个字的原文。 */
        const val ANCHOR_CHARS = 16
    }
}

/**
 * 超长整理任务：攒够一整批已经写出来的文字，交给模型收拾跨短句的语义混乱。
 *
 * 和短句校对并行跑，但它自己一次只发一个请求：每一批都要等上一批回来再发下一批。
 * 步长是短句校对原来一块的十六倍，每一批和上一批重叠两成。
 * 输入是窗口里已经写出来的文字（短句校对的结果已经在里面），输出替换这一整段；
 * 短句校对晚到的结果不会覆盖它。
 */
class LongTask(
    service: SubtitleService,
    private val client: M4Client,
    onReport: (SynthReport) -> Unit = {},
    onProgress: (SynthProgress) -> Unit = {},
    /** 现在能不能发请求；测试用它顶替网络判断。放在最后：测试直接写尾随 lambda 就行。 */
    ready: () -> Boolean = { client.available() },
) : ChunkTask(service, onReport, onProgress, ready, "subtitle-long", 1, CHUNK_CHARS) {

    /** 下一批从哪儿开始：按第一路全文的绝对位置往后排，每批和上一批留两成重叠。 */
    private var nextStart = 0

    /** 已经派出去的批覆盖到哪儿：后面没有新字就不再发。 */
    private var covered = 0

    override fun onNewEpoch() {
        nextStart = 0
        covered = 0
    }

    override fun dispatchedEnd(snap: SubtitleSnapshot): Int = covered

    override fun enqueue(snap: SubtitleSnapshot) {
        val refined = snap.committedChars + snap.refinedFrom
        if (nextStart < refined) nextStart = refined
        if (covered < refined) covered = refined
        val end = snap.committedChars + snap.tail.length
        // 攒够一整批才发；这一轮结束了，剩下的也发
        val limit = if (snap.final) end else end - TAIL_MARGIN
        while (covered < limit) {
            var stop = minOf(nextStart + CHUNK_CHARS, limit)
            if (snap.final && limit - stop in 1 until MIN_CHUNK_CHARS) stop = limit
            // 攒够一整批才发；这一轮结束了，剩下的也发
            if (stop - nextStart < if (snap.final) MIN_CHUNK_CHARS else CHUNK_CHARS) break
            offer(Chunk(nextStart, stop, 1, snap.epoch))
            covered = stop
            nextStart = stop - OVERLAP_CHARS
        }
    }

    override fun handle(chunk: Chunk) {
        val snap = service.snapshot()
        if (snap.epoch != epoch) return
        val from = chunk.start - snap.committedChars
        if (from < 0 || from >= snap.tail.length) return
        val to = minOf(chunk.end - snap.committedChars, snap.tail.length)
        val base = snap.tail.substring(from, to)
        if (base.isBlank()) return
        val shown = snap.shown(from, to)
        val started = SystemClock.uptimeMillis()
        val call = client.reorganize(shown)
        val took = SystemClock.uptimeMillis() - started
        if (call.text == null) {
            report(call.raw, took, call.failure)
            if (call.retryable) retry(chunk)
            return
        }
        val cleaned = SynthText.clean(call.text, base)
        val reason = SynthText.reject(cleaned, shown)
            ?: if (SynthText.plausible(shown, cleaned)) null else "长度对不上"
        if (reason != null) {
            Log.w(TAG, "超长整理结果不可用：" + reason)
            report(call.text, took, reason)
            retry(chunk)
            return
        }
        service.submit(SubtitlePatch(snap.version, chunk.start, base, cleaned, snap.epoch, deep = true))
        report(call.text, took, "")
    }

    private companion object {
        /** 步长：短句校对原来一块的十六倍。 */
        const val STEP_CHARS = 32 * 16

        /** 每一批和上一批重叠两成。 */
        const val OVERLAP_CHARS = STEP_CHARS / 4

        /** 一批多少字：步长加上重叠。 */
        const val CHUNK_CHARS = STEP_CHARS + OVERLAP_CHARS

        /** 太短的一截并进这一批。 */
        const val MIN_CHUNK_CHARS = 64

        /** 离结尾不到这么多字的部分先不发：识别引擎还会改写最后几个字。 */
        const val TAIL_MARGIN = 40
    }
}
