package com.anchornotes.app

import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * 置信度线程。
 *
 * 三件事：
 * 1. 把各路识别的结果和基准（第一路全文）对齐，一致就加分、不一致就减分——
 *    分是对数几率，累加起来就是"证据越多越可信"；
 * 2. 挑出当前最不可信的那一段，送去让模型（M4，默认思考强度）判定并修正；
 * 3. 盯住违禁词：命中就把那一段的可信度压下去送去重新判定，
 *    显示的时候把违禁词换成三个星号。
 *
 * 票怎么算（这是最容易算错的地方）：
 *   - 离线那几路用的是同一个声学模型，只是解码参数不同。它们同时听错一个字的时候，
 *     错的概率很高，几路一致并不代表对——所以这几路的意见先攒在一起，合成一票，
 *     而且认同要严格过半才算认同。这样"大家一起错"的幻觉拿不到高分。
 *   - 云端语音识别是另一个模型，出错是各错各的，所以它单独算一票，而且这一票更重。
 *
 * 送检的规矩：
 *   - 同一时刻只发一个请求，上一个回来了、处理完了才发下一个；
 *   - 每秒最多三个请求；
 *   - 闲着的时候等一秒——识别还在继续，等原文稳一点再问。
 */
class ConfidenceTask(
    private val service: SubtitleService,
    private val paths: PathTexts,
    private val terms: TermBank,
    private val banned: BannedBank,
    private val client: M4Client,
    /** 云端语音识别是哪一路：它用的是另一个模型，单独算一票。 */
    private val cloudPath: Int,
    private val onReport: (String) -> Unit = {},
) {

    /** 每一路一个对齐器：把这一路逐段对到基准上。 */
    private val aligners = Array(paths.count) { PathAligner() }

    /** 离线几路合起来的一票。 */
    private val offlineTally = VoteTally(MIN_VOTERS)

    /** 词库里的术语：字面出现就是一条弱证据。 */
    private val termSet = HashSet<String>(terms.all())

    @Volatile
    private var running = false
    private var thread: Thread? = null

    /** 最近几次请求的开始时间：用来限频。 */
    private val sent = ArrayDeque<Long>()

    /** 上一次请求是什么时候发的。 */
    private var lastSendAt = 0L

    /** 上一次是不是刚处理完一个响应：刚处理完就接着发下一个。 */
    private var justFinished = false

    /** 上次看到的基准原文：用来发现基准被改写（位置全变，票要作废）。 */
    private var lastBase = ""

    /** 术语扫到哪儿了：只扫新出现的字。 */
    private var termScanned = 0

    /** 已经送检了几段：给日志看。 */
    private var checkedCount = 0

    /** 这一轮命中的违禁词区间（基准坐标）。 */
    private val bannedRanges = ArrayList<IntRange>()

    /** 上次报统计是什么时候：别刷屏。 */
    private var lastReportAt = 0L

    fun start() {
        if (running) return
        running = true
        // 第一次请求也等一秒：模型刚加载好，别一上来就撞上去
        lastSendAt = SystemClock.uptimeMillis()
        thread = Thread { loop() }.apply {
            isDaemon = true
            name = "confidence-task"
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
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        while (running) {
            try {
                sweep()
                check()
            } catch (t: Throwable) {
                Log.w(TAG, "置信度任务出错：" + t.message)
            }
            SystemClock.sleep(TICK_MS)
        }
    }

    /** 把各路结果和基准对齐，把一致和不一致记进账本。 */
    private fun sweep() {
        val base = service.confidence.baseText()
        if (base.isEmpty()) return
        if (base != lastBase) {
            if (!base.startsWith(lastBase)) {
                // 基准被改写了：位置全变，之前攒的票和对齐进度都作废
                offlineTally.reset()
                for (aligner in aligners) aligner.reset()
                termScanned = 0
            }
            lastBase = base
        }
        var changed = false
        if (offlineVotes(base)) changed = true
        if (cloudVote(base)) changed = true
        if (termEvidence(base)) changed = true
        if (bannedEvidence(base)) changed = true
        if (changed) {
            service.refresh()
            reportStats()
        }
    }

    /**
     * 离线几路：同一个模型，合成一票。
     *
     * 每一路先把自己的意见报上来（认同还是不认同），攒够路数再合成一票。
     * 凑不够就先不作数——等后面的路跟上，别拿一路的意见当多数。
     */
    private fun offlineVotes(base: String): Boolean {
        var changed = false
        for (path in 1 until paths.count) {
            if (path == cloudPath) continue
            val other = paths.text(path)
            if (other.isEmpty()) continue
            val aligner = aligners[path]
            var result = aligner.align(base, other)
            while (result.advanced) {
                if (result.from >= 0) {
                    val disagree = HashSet<Int>()
                    for (vote in result.votes) {
                        if (!vote.agree) disagree.add(vote.baseIndex)
                    }
                    for (i in result.from until result.to) {
                        offlineTally.cast(i, !disagree.contains(i))
                    }
                }
                result = aligner.align(base, other)
            }
        }
        for (vote in offlineTally.resolve(base.length)) {
            service.confidence.addVote(vote.index, vote.agree)
            changed = true
        }
        return changed
    }

    /**
     * 云端语音识别：另一个模型，单独算一票，这一票更重。
     */
    private fun cloudVote(base: String): Boolean {
        if (cloudPath <= 0 || cloudPath >= paths.count) return false
        val other = paths.text(cloudPath)
        if (other.isEmpty()) return false
        val aligner = aligners[cloudPath]
        var changed = false
        var result = aligner.align(base, other)
        while (result.advanced) {
            if (result.from >= 0) {
                val disagree = HashSet<Int>()
                for (vote in result.votes) {
                    if (!vote.agree) disagree.add(vote.baseIndex)
                }
                for (i in result.from until result.to) {
                    service.confidence.addStrongVote(i, !disagree.contains(i))
                }
                changed = true
            }
            result = aligner.align(base, other)
        }
        return changed
    }

    /**
     * 术语库证据：新出现的字里有没有词库里的词（字面完全一样）。
     * 字面一样说明这几个字八成没错——词库里都是专业词，随口说的可能性小。
     */
    private fun termEvidence(base: String): Boolean {
        val from = minOf(termScanned, base.length)
        if (from >= base.length) return false
        val window = base.substring(from)
        termScanned = base.length
        var changed = false
        var i = 0
        while (i < window.length) {
            var matched = 0
            for (len in 2..MAX_TERM_LEN) {
                if (i + len > window.length) break
                if (termSet.contains(window.substring(i, i + len))) {
                    matched = len
                    break
                }
            }
            if (matched == 0) {
                i++
                continue
            }
            for (k in i until i + matched) service.confidence.addTermHit(from + k)
            changed = true
            i += matched
        }
        return changed
    }

    /**
     * 违禁词：命中的那一段可信度压下去。
     *
     * 压低之后它就成了整段里最不可信的地方，复核线程会先把它送去让模型重新判定：
     * 真的说了就换成星号显示，只是识别错了就让模型改掉。
     */
    private fun bannedEvidence(base: String): Boolean {
        val hits = banned.hits(base)
        var changed = false
        if (hits != bannedRanges) {
            bannedRanges.clear()
            bannedRanges.addAll(hits)
            // 显示端按当前基准重算命中，这里只是告诉它词表到了
            service.setBannedBank(banned)
            changed = true
        }
        for (range in hits) {
            if (service.confidence.addBannedPenalty(range.first, range.last + 1)) changed = true
        }
        return changed
    }

    /** 挑最不可信的一段送去判定。 */
    private fun check() {
        if (!client.available()) return
        val now = SystemClock.uptimeMillis()
        if (!canSend(now)) return
        val base = service.confidence.baseText()
        if (base.isEmpty()) return
        val snap = service.snapshot()
        val limit = base.length - TAIL_MARGIN
        if (limit <= 0) return
        // 违禁词优先：命中而且还没判过的，先送去复核
        val target = bannedTarget(limit)
        val worst = target ?: service.confidence.lowestUnchecked(0, limit, SCAN_STEP)
        if (worst < 0) return
        val from = maxOf(0, worst - CHECK_BEFORE)
        val to = minOf(limit, from + CHECK_CHARS)
        if (to - from < MIN_CHECK_CHARS) return
        val raw = base.substring(from, to)
        val lead = minOf(ANCHOR_CHARS, from)
        val anchor = base.substring(from - lead, minOf(base.length, to + ANCHOR_CHARS))
        val references = paths.references(from, raw.length * 3 + REFERENCE_SLACK, anchor, lead)
        val chosen = terms.candidates(raw, CANDIDATE_LIMIT)
        lastSendAt = now
        sent.addLast(now)
        justFinished = false
        val call = client.verify(raw, references, chosen, service.ocrRefs)
        val after = service.confidence.baseText()
        // 请求回来的时候原文可能已经被改写了：对不上就作废，位置全变了
        if (after.length >= to && after.substring(from, to) == raw) {
            applyVerdict(from, raw, call, snap, references, chosen)
        }
        justFinished = true
        checkedCount++
    }

    /** 命中的违禁词里还有没判过的：返回它的起点。 */
    private fun bannedTarget(limit: Int): Int? {
        for (range in bannedRanges) {
            if (range.first >= limit) continue
            val to = minOf(range.last + 1, limit)
            for (i in range.first until to) {
                if (!service.confidence.isChecked(i)) return i
            }
        }
        return null
    }

    /** 报一下现在的置信度：平均多少、最低多少。 */
    private fun reportStats() {
        val now = SystemClock.uptimeMillis()
        if (now - lastReportAt < REPORT_INTERVAL_MS) return
        lastReportAt = now
        val base = service.confidence.baseText()
        if (base.isEmpty()) return
        val values = service.confidence.posteriors(0, base.length)
        var sum = 0f
        var lowest = 1f
        for (value in values) {
            sum += value
            if (value < lowest) lowest = value
        }
        val average = sum / maxOf(1, values.size)
        Log.i(
            TAG,
            "置信度：平均 " + fmt(average) + " 最低 " + fmt(lowest) +
                " 已复核 " + checkedCount + " 段 违禁词 " + bannedRanges.size + " 处",
        )
    }

    private fun fmt(value: Float): String = String.format("%.2f", value)

    /**
     * 能不能发请求：每秒最多三个；
     * 刚处理完一个响应就接着发下一个（间隔只要过了每秒三个的上限就行），
     * 否则等一秒再发。
     */
    private fun canSend(now: Long): Boolean {
        while (sent.isNotEmpty() && now - sent.first() >= 1000) sent.removeFirst()
        if (sent.size >= MAX_PER_SECOND) return false
        val gap = if (justFinished) RATE_GAP_MS else IDLE_WAIT_MS
        return now - lastSendAt >= gap
    }

    /** 模型的判定记进账本：保留的字加分，改掉的字减分。 */
    private fun applyVerdict(
        from: Int,
        raw: String,
        call: SynthCall,
        snap: SubtitleSnapshot,
        references: List<String>,
        chosen: List<String>,
    ) {
        val ledger = service.confidence
        if (call.text == null) {
            // 没拿到结果：这一段还是判过了，别拿它反复撞接口；可信度维持原样
            ledger.markChecked(from, from + raw.length)
            onReport("复核失败：" + call.failure)
            return
        }
        val cleaned = SynthText.clean(call.text, raw)
        val reason = SynthText.reject(cleaned, raw, chosen, references)
            ?: if (SynthText.plausible(raw, cleaned, references)) null else "长度对不上"
        if (reason != null) {
            Log.w(TAG, "复核结果不可用：" + reason)
            onReport("复核结果不可用：" + reason)
            ledger.markChecked(from, from + raw.length)
            return
        }
        var pos = from
        for (span in TextDiff.diff(raw, cleaned)) {
            when (span.op) {
                DiffOp.KEEP -> {
                    for (i in span.text.indices) ledger.addVerdict(pos + i, true)
                    pos += span.text.length
                }
                DiffOp.DELETE -> {
                    for (i in span.text.indices) ledger.addVerdict(pos + i, false)
                    pos += span.text.length
                }
                // 模型在这里补了字：说明原来这地方缺东西
                DiffOp.INSERT -> ledger.addVerdict(pos, false)
                DiffOp.PENDING -> {
                }
            }
        }
        ledger.markChecked(from, from + raw.length)
        // 这段还没有别的结果时才把修正显示出来：免得和短句校对抢同一段
        if (cleaned != raw && untouched(snap, from, from + raw.length)) {
            service.submit(SubtitlePatch(snap.version, from, raw, cleaned, snap.epoch))
        }
        Log.i(TAG, "复核 " + from + ".." + (from + raw.length) + "：" + raw + " -> " + cleaned)
        service.refresh()
    }

    /** 这段是不是还没有别的结果。 */
    private fun untouched(snap: SubtitleSnapshot, from: Int, to: Int): Boolean {
        val base = snap.committedChars
        for (piece in snap.pieces) {
            if (base + piece.start < to && base + piece.end > from) return false
        }
        return true
    }

    companion object {
        private const val TAG = "AnchorNotes"

        /** 一轮隔多久：多路对齐和送检都在这一轮里做。 */
        const val TICK_MS = 300L

        /** 一秒最多几个请求。 */
        const val MAX_PER_SECOND = 3

        /** 两个请求之间至少隔这么久（每秒三个的上限）。 */
        const val RATE_GAP_MS = 340L

        /** 闲着的时候等这么久：等原文稳下来再问。 */
        const val IDLE_WAIT_MS = 1_000L

        /** 一次复核看多少字。 */
        const val CHECK_CHARS = 48

        /** 最不可信的字前后各带多少字。 */
        const val CHECK_BEFORE = 12

        /** 少于这么多字就不问了。 */
        const val MIN_CHECK_CHARS = 12

        /** 离结尾这么多字以内不问：识别引擎还在改写那里。 */
        const val TAIL_MARGIN = 32

        /** 挑最不可信的字时每隔几个字看一个。 */
        const val SCAN_STEP = 3

        /** 对齐用的锚：前后各多带几个字。 */
        const val ANCHOR_CHARS = 16

        /** 其它各路的参考比这一段多带几个字。 */
        const val REFERENCE_SLACK = 12

        /** 每次附多少条候选词。 */
        const val CANDIDATE_LIMIT = 40

        /** 术语最长多少字。 */
        const val MAX_TERM_LEN = 8

        /** 离线几路至少凑够几路表态才合成一票。 */
        const val MIN_VOTERS = 2

        /** 多久报一次置信度统计。 */
        const val REPORT_INTERVAL_MS = 5_000L
    }
}