package com.anchornotes.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.content.res.AssetFileDescriptor
import android.graphics.Color
import android.graphics.Rect
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.ScrollingMovementMethod
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.util.Log
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/** 打包进 APK 的视频。 */
internal const val VIDEO_ASSET = "a.mp4"

/** 三栏各自是什么：前两栏是离线模型各识别八次再交给 M4 优化，第三栏是云端语音识别再优化。 */
private class Column(val title: String, val sub: String, val name: String)

/**
 * 一栏的识别部分：一组引擎（离线模型八路，云端一路）和各路的文本。
 * 优化部分由这一栏的 [SynthSession] 负责，文本框显示的就是会话渲染出来的对比结果。
 */
private class Lane(val spec: ModelSpec, val paths: List<PathSpec>) {
    val engines = arrayOfNulls<AsrEngine>(paths.size.coerceAtLeast(1))
    val texts = PathTexts(paths.size.coerceAtLeast(1))
    lateinit var session: SynthSession

    /** 视频转写线程：换一轮时要等上一轮退出再动模型。 */
    var videoThread: Thread? = null

    /** 这一轮这一栏是否已经收尾。 */
    var done = false

    /** 建起来了多少路。 */
    fun ready(): Int = engines.count { it != null }
}

class MainActivity : Activity() {

    private lateinit var rootLayout: VideoColumnLayout
    private lateinit var videoView: SurfaceView
    private lateinit var seekBar: SeekBar
    private lateinit var statusPanel: StatusPanelView
    private lateinit var boxes: Array<TextView>
    private lateinit var micBar: View
    private lateinit var micButtons: Array<View>
    private lateinit var micIcons: Array<ImageView>

    private val columns = arrayOf(
        Column("模型 1", "八次识别 + 优化", "Zipformer 中英 · 识别八次 + MiniMax M4 优化"),
        Column("模型 2", "八次识别 + 优化", "Zipformer 中文小模型 · 识别八次 + MiniMax M4 优化"),
        Column("语音识别", "云端 + 优化", "MiniMax 语音识别 + MiniMax M4 优化"),
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    // ---------- 三栏的识别组：两个离线模型各八路，加一个云端，常驻内存 ----------

    private val lanes = arrayOf(
        Lane(ModelCatalog.bilingual, ModelCatalog.eightPaths(ModelCatalog.bilingual)),
        Lane(ModelCatalog.chinese, ModelCatalog.eightPaths(ModelCatalog.chinese)),
        Lane(ModelCatalog.cloud, emptyList()),
    )

    /** 模型加载完了才让播放或录音。 */
    @Volatile
    private var loadFinished = false

    // ---------- MiniMax M4 优化：三栏各一个会话 ----------

    /** 构造时要用 applicationContext：Activity 还没 attach 时建不出来，所以放到 onCreate 里。 */
    private lateinit var synthesizer: Synthesizer

    /** 各栏最新一次渲染好的内容：主线程只贴最新的，中间的版本直接跳过。 */
    private val pendingRender by lazy { Array(columns.size) { AtomicReference<CharSequence?>(null) } }
    private val renderPosted by lazy { Array(columns.size) { AtomicInteger(0) } }

    // ---------- 视频 ----------

    private lateinit var player: MediaPlayer
    private var videoSource: AssetFileDescriptor? = null
    private var prepareStarted = false
    private var prepared = false
    private var isPlaying = false
    private var pendingPlay = false
    private var completed = false
    private var durationMs = 0

    /** 视频当前播放位置（毫秒）。主线程每 0.1 秒更新一次，转写线程按它控制节奏。 */
    @Volatile
    private var playbackMs = 0L
    private var userDragging = false
    private var transcribers: List<VideoTranscriber> = emptyList()

    /** 每一轮转写一个编号；换一轮就加一，旧消息直接丢弃。 */
    @Volatile
    private var roundId = 0


    /** 各栏最近一次的识别原文，线程收尾时用它定稿。 */
    private val lastRaw = Array(columns.size) { "" }

    // ---------- 按住录音 ----------

    private var heldIndex = -1
    private var captureStarted = false
    private var micFanout: EngineFanout? = null

    private class MicSession(
        val fanout: EngineFanout,
        val record: AudioRecord,
    ) {
        @Volatile
        var active = true

        @Volatile
        var discard = false

        @Volatile
        var lastDataMs = SystemClock.uptimeMillis()

        @Volatile
        var warned = false
    }

    @Volatile
    private var micSession: MicSession? = null

    // ---------- 设备状态条 ----------

    private val monitor by lazy { SystemMonitor(this) }

    @Volatile
    private var monitoring = false
    private var monitorThread: Thread? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        synthesizer = Synthesizer(this)

        rootLayout = findViewById(R.id.root)
        videoView = findViewById(R.id.video_view)
        seekBar = findViewById(R.id.video_seek)
        statusPanel = findViewById(R.id.status_panel)
        boxes = arrayOf(
            findViewById(R.id.transcript_1),
            findViewById(R.id.transcript_2),
            findViewById(R.id.transcript_3),
        )
        micBar = findViewById(R.id.mic_bar)
        micButtons = arrayOf(
            findViewById(R.id.mic_button_1),
            findViewById(R.id.mic_button_2),
            findViewById(R.id.mic_button_3),
        )
        micIcons = arrayOf(
            findViewById(R.id.mic_icon_1),
            findViewById(R.id.mic_icon_2),
            findViewById(R.id.mic_icon_3),
        )
        check(boxes.size == columns.size) { "文本框数量与栏数不一致" }

        for (i in lanes.indices) {
            val lane = lanes[i]
            lane.session = synthesizer.newSession(lane.texts) { spans -> onSessionSpans(i, spans) }
        }

        val nameIds = intArrayOf(R.id.model_name_1, R.id.model_name_2, R.id.model_name_3)
        val titleIds = intArrayOf(R.id.model_title_1, R.id.model_title_2, R.id.model_title_3)
        val subIds = intArrayOf(R.id.model_sub_1, R.id.model_sub_2, R.id.model_sub_3)
        for (i in boxes.indices) {
            // 只读文本框：内容可以滚动查看，但点它不会弹输入法
            boxes[i].movementMethod = ScrollingMovementMethod()
            findViewById<TextView>(nameIds[i]).text = columns[i].name
            findViewById<TextView>(titleIds[i]).text = columns[i].title
            findViewById<TextView>(subIds[i]).text = columns[i].sub
            micButtons[i].setOnTouchListener { _, event -> onMicButtonTouch(i, event) }
        }

        rootLayout.videoView = videoView
        rootLayout.fillView = findViewById(R.id.transcript_area)
        setupVideo()
        excludeMicBarFromGestures()

        updateButtonAppearance()
        if (!hasMicPermission()) {
            requestMicPermission()
        }
        loadModels()
        loadTerms()
    }

    override fun onResume() {
        super.onResume()
        updateButtonAppearance()
        startMonitor()
    }

    override fun onPause() {
        if (heldIndex >= 0) {
            onRelease(heldIndex)
        }
        stopPlayback(drain = false)
        stopMonitor()
        super.onPause()
    }

    override fun onDestroy() {
        if (heldIndex >= 0) {
            onRelease(heldIndex)
        }
        stopMicCapture(discard = true)
        stopPlayback(drain = false)
        stopMonitor()
        synthesizer.stop()
        try {
            player.release()
        } catch (_: Throwable) {
        }
        try {
            videoSource?.close()
        } catch (_: Throwable) {
        }
        // 等用引擎的线程都退出后再释放模型；放到后台线程，别卡主线程
        val engines = lanes.flatMap { it.engines.filterNotNull() }
        val busy = lanes.map { it.videoThread }
        for (lane in lanes) lane.engines.fill(null)
        Thread {
            for (thread in busy) {
                try {
                    thread?.join()
                } catch (_: InterruptedException) {
                }
            }
            for (engine in engines) {
                try {
                    engine.release()
                } catch (_: Throwable) {
                }
            }
        }.apply {
            isDaemon = true
            name = "asr-release"
            start()
        }
        super.onDestroy()
    }

    // ---------- 麦克风权限 ----------

    private fun hasMicPermission(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun requestMicPermission() {
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_RECORD_AUDIO)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_RECORD_AUDIO) {
            updateButtonAppearance()
        }
    }

    // ---------- 按钮外观 ----------

    /** 没有权限或这一栏不可用时灰色；按住某个按钮时它绿色、另外两个锁定为灰色；其余情况全部蓝色。 */
    private fun updateButtonAppearance() {
        val granted = hasMicPermission()
        for (i in micButtons.indices) {
            val base = when {
                !granted || !columnUsable(i) -> getColor(R.color.mic_button_disabled)
                heldIndex < 0 -> getColor(R.color.mic_button_enabled)
                heldIndex == i -> getColor(R.color.mic_button_pressed)
                else -> getColor(R.color.mic_button_disabled)
            }
            micButtons[i].setBackgroundColor(base)
            micIcons[i].setColorFilter(lighten(base))
        }
    }

    /** 第三栏要联网；前两栏只要离线模型加载完就能用。 */
    private fun columnUsable(index: Int): Boolean {
        if (index != 2) return true
        val engine = lanes[2].engines[0] as? CloudAsrEngine ?: return true
        return engine.available()
    }

    /** 云端那一栏不可用的原因，直接写进文本框；可用或不是云端时返回 null。 */
    private fun unavailableHint(index: Int): String? {
        if (index != 2) return null
        val engine = lanes[2].engines[0] as? CloudAsrEngine ?: return null
        if (engine.available()) return null
        return if (engine.configured()) "未联网，MiniMax 语音识别不可用" else "未配置 MiniMax 密钥"
    }

    private fun showUnavailableHint(index: Int) {
        val hint = unavailableHint(index) ?: return
        boxes[index].text = hint
    }

    /**
     * 按钮区贴着屏幕底部，不排除系统手势的话，按住按钮可能被系统当成上滑手势，
     * 触摸会被 CANCEL 打断，录音也就跟着断了。
     */
    private fun excludeMicBarFromGestures() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        // 必须等布局完成后再算矩形：onCreate 里 post 的任务执行时按钮区还没有尺寸
        micBar.addOnLayoutChangeListener { view, left, _, right, bottom, _, _, _, _ ->
            if (right - left > 0 && bottom > 0) {
                view.systemGestureExclusionRects = listOf(Rect(0, 0, view.width, view.height))
            }
        }
    }

    /** 按钮色以 ICON_ALPHA 的透明度叠在白底上：比按钮本身亮一档。 */
    private fun lighten(color: Int): Int {
        val mix = 1f - ICON_ALPHA
        return Color.rgb(
            (Color.red(color) * ICON_ALPHA + 255f * mix).roundToInt().coerceIn(0, 255),
            (Color.green(color) * ICON_ALPHA + 255f * mix).roundToInt().coerceIn(0, 255),
            (Color.blue(color) * ICON_ALPHA + 255f * mix).roundToInt().coerceIn(0, 255),
        )
    }

    // ---------- 视频 ----------

    private fun setupVideo() {
        val source = try {
            assets.openFd(VIDEO_ASSET)
        } catch (t: Throwable) {
            Log.e(TAG, "打不开视频资源：" + t.message)
            toast("视频资源不存在")
            null
        }
        videoSource = source
        if (source != null) {
            rootLayout.videoAspect = readVideoAspect(source)
        }

        player = MediaPlayer()
        player.setOnPreparedListener { onPlayerPrepared(it) }
        player.setOnCompletionListener { onPlaybackCompleted() }
        player.setOnErrorListener { _, what, extra ->
            Log.w(TAG, "MediaPlayer 错误 what=" + what + " extra=" + extra)
            true
        }
        if (source != null) {
            try {
                player.setDataSource(source.fileDescriptor, source.startOffset, source.length)
            } catch (t: Throwable) {
                Log.e(TAG, "视频打开失败：" + t.message)
                toast("视频打开失败")
            }
        }
        videoView.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                player.setDisplay(holder)
                if (!prepareStarted && source != null) {
                    prepareStarted = true
                    player.prepareAsync()
                }
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                player.setDisplay(null)
            }
        })
        videoView.setOnClickListener { togglePlayback() }
        seekBar.setOnSeekBarChangeListener(seekListener)
    }

    private fun readVideoAspect(source: AssetFileDescriptor): Float {
        return try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(source.fileDescriptor, source.startOffset, source.length)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                ?.toIntOrNull() ?: 0
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                ?.toIntOrNull() ?: 0
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                ?.toIntOrNull() ?: 0
            retriever.release()
            val rotated = rotation == 90 || rotation == 270
            val width = if (rotated) h else w
            val height = if (rotated) w else h
            if (width > 0 && height > 0) width.toFloat() / height else DEFAULT_ASPECT
        } catch (t: Throwable) {
            Log.w(TAG, "读取视频尺寸失败：" + t.message)
            DEFAULT_ASPECT
        }
    }

    private fun onPlayerPrepared(mp: MediaPlayer) {
        prepared = true
        durationMs = mp.duration.coerceAtLeast(0)
        seekBar.max = durationMs
        if (pendingPlay) {
            startPlayback()
        } else {
            mp.seekTo(1) // 停在第一帧
        }
    }

    private fun onPlaybackCompleted() {
        completed = true
        stopPlayback(drain = true)
        seekBar.progress = durationMs
    }

    /** 点击视频：播放 / 停止。 */
    private fun togglePlayback() {
        if (isPlaying || pendingPlay) {
            stopPlayback(drain = false)
        } else {
            startPlayback()
        }
    }

    private fun startPlayback() {
        pendingPlay = false
        if (videoSource == null) {
            toast("视频资源不存在")
            return
        }
        if (!loadFinished) {
            toast("模型加载中…")
            return
        }
        if (!prepared) {
            pendingPlay = true
            return
        }
        // 麦克风录音和视频转写不同时进行
        if (heldIndex >= 0) {
            onRelease(heldIndex)
            stopMicCapture(discard = true)
        }
        val fromStart = completed
        if (fromStart) {
            completed = false
            seekTo(0)
        }
        // 每次开始播放前清空三栏，重新开始转写
        for (i in boxes.indices) {
            clearText(i)
        }
        val startMs = if (fromStart) 0L else player.currentPosition.toLong()
        playbackMs = startMs
        player.start()
        isPlaying = true
        startTranscription(startMs)
        mainHandler.post(progressUpdater)
    }

    private fun stopPlayback(drain: Boolean) {
        pendingPlay = false
        if (!isPlaying) return
        isPlaying = false
        mainHandler.removeCallbacks(progressUpdater)
        try {
            player.pause()
        } catch (_: Throwable) {
        }
        stopTranscription(drain)
    }

    private fun seekTo(ms: Int) {
        if (!prepared) return
        playbackMs = ms.toLong()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            player.seekTo(ms.toLong(), MediaPlayer.SEEK_CLOSEST)
        } else {
            player.seekTo(ms)
        }
    }

    /** 播放时每 0.1 秒把拖动条同步到视频位置。 */
    private val progressUpdater = object : Runnable {
        override fun run() {
            if (!isPlaying) return
            val position = player.currentPosition.toLong()
            playbackMs = position
            if (!userDragging) {
                seekBar.progress = position.toInt()
            }
            mainHandler.postDelayed(this, PROGRESS_INTERVAL_MS)
        }
    }

    private val seekListener = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
            if (!fromUser) return
            completed = false
            seekTo(progress)
        }

        override fun onStartTrackingTouch(bar: SeekBar) {
            userDragging = true
            // 拖动条一被拖动，视频停止
            stopPlayback(drain = false)
        }

        override fun onStopTrackingTouch(bar: SeekBar) {
            userDragging = false
        }
    }

    /**
     * 三栏同时开始转写：从 [startMs] 处解码音轨。
     * 每一栏的音轨只解码一次，再分发给这一栏的各路去识别：前两栏各八路，第三栏是云端一路。
     * 每一栏只有第一路的文本进会话，文本框显示的是会话渲染出来的对比结果。
     */
    private fun startTranscription(startMs: Long) {
        val round = ++roundId
        val list = ArrayList<VideoTranscriber>()
        for (i in lanes.indices) {
            val lane = lanes[i]
            lane.texts.reset()
            lane.done = false
            val hint = unavailableHint(i)
            if (hint != null) {
                // 云端没联网：这一栏不转写，直接写出原因
                boxes[i].text = hint
                continue
            }
            val engines = lane.engines.filterNotNull()
            if (engines.isEmpty()) {
                toast(columns[i].title + " 的模型还没加载完")
                continue
            }
            val source = try {
                assets.openFd(VIDEO_ASSET)
            } catch (t: Throwable) {
                Log.e(TAG, "打不开视频资源：" + t.message)
                null
            } ?: continue
            val fanout = EngineFanout(
                engines,
                { path, chunk, text -> if (round == roundId) lane.texts.recordChunk(path, chunk, text) },
                { path, text -> onLaneText(i, round, path, text) },
                { onLaneDone(i, round) },
            )
            val transcriber = VideoTranscriber(
                source,
                FanoutEngine(fanout),
                startMs * 1000L,
                { playbackMs },
                // 文本由分发器按路回调
                { _ -> },
            )
            val previous = lane.videoThread
            val thread = Thread {
                try {
                    previous?.join()
                } catch (_: InterruptedException) {
                }
                transcriber.run()
            }.apply {
                isDaemon = true
                name = "video-asr-" + i
            }
            lane.videoThread = thread
            thread.start()
            list.add(transcriber)
        }
        transcribers = list
    }

    private fun stopTranscription(drain: Boolean) {
        transcribers.forEach { it.stop(drain) }
        transcribers = emptyList()
    }

    /** 某一栏某一路的文本更新了（在转写线程里调用）：每一栏只有第一路要进会话。 */
    private fun onLaneText(lane: Int, round: Int, path: Int, text: String) {
        val target = lanes[lane]
        if (round == roundId) target.texts.recordText(path, text)
        mainHandler.post {
            if (round != roundId || path != 0) return@post
            lastRaw[lane] = text
            target.session.update(text, false)
        }
    }

    /** 某一栏收尾了（各路的尾部文本已经取回）：把这一栏的全文交给会话定稿。 */
    private fun onLaneDone(lane: Int, round: Int) {
        mainHandler.post {
            if (round != roundId || lanes[lane].done) return@post
            lanes[lane].done = true
            lanes[lane].session.update(lastRaw[lane], true)
        }
    }

    // ---------- 文本框 ----------

    /** 换一轮识别：清空文本框和这一栏的会话。 */
    private fun clearText(index: Int) {
        lastRaw[index] = ""
        lanes[index].session.reset()
    }

    /**
     * 某一栏的内容更新了（在渲染线程里调用）：把对比结果拼成带样式的文本，再投递给主线程。
     * 同一时刻每一栏只排一个渲染任务，中间的版本直接跳过——任务堆起来会拖慢界面和视频播放。
     */
    private fun onSessionSpans(index: Int, spans: List<DiffSpan>) {
        val built = try {
            buildSpannable(spans)
        } catch (t: Throwable) {
            Log.w(TAG, "渲染准备失败：" + t.message)
            return
        }
        pendingRender[index].set(built)
        if (renderPosted[index].compareAndSet(0, 1)) {
            mainHandler.post {
                renderPosted[index].set(0)
                val latest = pendingRender[index].getAndSet(null) ?: return@post
                applyText(index, latest)
            }
        }
    }

    /**
     * 把拼好的内容贴进文本框：新增绿色、删除红色加删除线。
     * 文本框原本在底部就跟着滚到底，新内容出来时不会被顶出可视区域。
     */
    private fun applyText(index: Int, text: CharSequence) {
        val hint = unavailableHint(index)
        if (hint != null) {
            // 云端那一栏不可用：不显示转写内容，直接写出原因（渲染是异步的，会盖掉先前的提示）
            boxes[index].text = hint
            return
        }
        val box = boxes[index]
        val layout = box.layout
        val range = if (layout == null) {
            0
        } else {
            layout.height + box.paddingTop + box.paddingBottom - box.height
        }
        val follow = box.scrollY >= range - 1
        box.setText(text, TextView.BufferType.SPANNABLE)
        if (follow) {
            box.post {
                val updated = box.layout ?: return@post
                val bottom =
                    updated.height + box.paddingTop + box.paddingBottom - box.height
                box.scrollTo(0, bottom.coerceAtLeast(0))
            }
        }
    }

    private fun buildSpannable(spans: List<DiffSpan>): SpannableStringBuilder {
        val builder = SpannableStringBuilder()
        // 公式要跨片段找：模型常常只插入两头的 $，中间是保留的原文，甚至还有被删掉的字，
        // 所以所有片段先拼成一整段再找公式，删掉的字照样红色加删除线显示。
        val runText = StringBuilder()
        val runOps = ArrayList<DiffOp>()
        for (span in spans) {
            runText.append(span.text)
            repeat(span.text.length) { runOps.add(span.op) }
        }
        flushRun(builder, runText, runOps)
        return builder
    }

    /** 把攒下来的一段文本渲染进文本框：公式在整段上找，颜色按原文位置逐段上。 */
    private fun flushRun(
        builder: SpannableStringBuilder,
        runText: StringBuilder,
        runOps: MutableList<DiffOp>,
    ) {
        if (runText.isEmpty()) return
        val text = runText.toString()
        for (ranged in LatexInline.splitRanged(text)) {
            val start = builder.length
            if (ranged.segment is LatexInline.Segment.Math) {
                // 公式里被模型删掉的字不能显示出来：先把它们去掉，再按剩下的源码渲染
                val kept = StringBuilder()
                for (i in ranged.start until ranged.end) {
                    if (runOps[i] != DiffOp.DELETE) kept.append(text[i])
                }
                LatexInline.append(builder, kept.toString())
                val end = builder.length
                if (end > start) paint(builder, majority(runOps, ranged.start, ranged.end), start, end)
                continue
            }
            LatexInline.appendSegment(builder, ranged.segment)
            val end = builder.length
            if (end == start) continue
            var from = start
            var i = ranged.start
            while (i < ranged.end && from < end) {
                val op = runOps[i]
                var j = i + 1
                while (j < ranged.end && runOps[j] == op) j++
                val to = (from + (j - i)).coerceAtMost(end)
                paint(builder, op, from, to)
                from = to
                i = j
            }
        }
        runText.setLength(0)
        runOps.clear()
    }

    /** 一段原文里占多数的状态（删掉的字不算）：公式整段上色时用。 */
    private fun majority(ops: List<DiffOp>, start: Int, end: Int): DiffOp {
        val counts = HashMap<DiffOp, Int>()
        for (i in start until end.coerceAtMost(ops.size)) {
            if (ops[i] == DiffOp.DELETE) continue
            counts[ops[i]] = (counts[ops[i]] ?: 0) + 1
        }
        var best = DiffOp.KEEP
        var bestCount = -1
        for ((op, count) in counts) {
            if (count > bestCount) {
                best = op
                bestCount = count
            }
        }
        return best
    }

    /** 上色：确认过的黑色、没看过的灰色、新增绿色、删除红色加删除线。 */
    private fun paint(builder: SpannableStringBuilder, op: DiffOp, start: Int, end: Int) {
        if (end <= start) return
        val color = when (op) {
            DiffOp.KEEP -> getColor(R.color.diff_confirmed)
            DiffOp.PENDING -> getColor(R.color.diff_pending)
            DiffOp.INSERT -> getColor(R.color.diff_insert)
            DiffOp.DELETE -> getColor(R.color.diff_delete)
        }
        builder.setSpan(ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (op == DiffOp.DELETE) {
            builder.setSpan(StrikethroughSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    // ---------- 按钮：按住用麦克风录音，松开停止 ----------

    private fun onMicButtonTouch(index: Int, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> onPress(index)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onRelease(index)
        }
        return true
    }

    private fun onPress(index: Int) {
        if (heldIndex >= 0) return // 已经有按钮按着，这个按钮是锁定的
        if (!hasMicPermission()) {
            requestMicPermission()
            return
        }
        if (!loadFinished) {
            toast("模型加载中…")
            return
        }
        val hint = unavailableHint(index)
        if (hint != null) {
            toast(hint)
            boxes[index].text = hint
            return
        }
        val engines = captureEngines(index)
        if (engines.isEmpty()) {
            toast("模型加载中…")
            return
        }
        heldIndex = index
        captureStarted = false
        clearText(index)
        updateButtonAppearance()
        // 视频转写和麦克风录音不同时进行
        stopPlayback(drain = false)
        startMicCapture(index, engines)
    }

    private fun onRelease(index: Int) {
        if (heldIndex != index) return
        heldIndex = -1
        captureStarted = false
        stopMicCapture(discard = false)
        updateButtonAppearance()
    }

    /** 这一栏录音时用哪些引擎：这一栏自己的那一组。 */
    private fun captureEngines(index: Int): List<AsrEngine> = lanes[index].engines.filterNotNull()

    private fun startMicCapture(index: Int, engines: List<AsrEngine>): Boolean {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) {
            toast("麦克风不可用")
            return false
        }

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuffer * 2,
            )
        } catch (t: Throwable) {
            toast("麦克风初始化失败")
            return false
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            toast("麦克风初始化失败")
            return false
        }
        try {
            record.startRecording()
        } catch (t: Throwable) {
            record.release()
            toast("麦克风启动失败")
            return false
        }

        val round = ++roundId
        val lane = lanes[index]
        lane.texts.reset()
        lane.done = false
        val previous = micFanout
        val fanout = EngineFanout(
            engines,
            { path, chunk, text -> if (round == roundId) lane.texts.recordChunk(path, chunk, text) },
            { path, text -> onMicText(round, index, path, text) },
            { mainHandler.post { if (round == roundId) lane.session.update(lastRaw[index], true) } },
        )
        val started = MicSession(fanout, record)
        micSession = started
        micFanout = fanout
        val previousVideos = lanes.map { it.videoThread }
        Thread {
            // 上一轮（比如视频转写）可能还在收尾，等它退出再动模型
            try {
                previous?.joinAll(JOIN_MS)
                for (thread in previousVideos) thread?.join()
            } catch (_: InterruptedException) {
            }
            captureLoop(index, started)
        }.apply {
            isDaemon = true
            name = "mic-capture-" + index
        }.start()

        captureStarted = true
        mainHandler.postDelayed(captureWatchdog, WATCHDOG_INTERVAL_MS)
        return true
    }

    private fun captureLoop(index: Int, target: MicSession) {
        // 采集要实时：优先级高于综合线程
        Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
        val buffer = ShortArray(SAMPLE_RATE / 10) // 100 ms
        var totalSamples = 0L
        try {
            target.fanout.start()
            while (target.active) {
                val read = target.record.read(buffer, 0, buffer.size)
                if (read < 0) {
                    Log.w(TAG, "AudioRecord.read 返回 " + read + "，录音中断")
                    break
                }
                if (read == 0) continue
                target.lastDataMs = SystemClock.uptimeMillis()
                totalSamples += read
                target.fanout.feed(FloatArray(read) { buffer[it] / 32768.0f })
            }
            if (target.discard) target.fanout.stop() else target.fanout.finish()
        } finally {
            Log.i(TAG, "麦克风采集结束：active=" + target.active + " 样本数=" + totalSamples)
            try {
                target.record.stop()
            } catch (_: IllegalStateException) {
            }
            target.record.release()
        }
    }

    /** 录音时某一栏某一路的文本更新了：每一栏只有第一路要进会话。 */
    private fun onMicText(round: Int, column: Int, path: Int, text: String) {
        val lane = lanes[column]
        if (round == roundId) lane.texts.recordText(path, text)
        mainHandler.post {
            if (round != roundId || path != 0) return@post
            lastRaw[column] = text
            lane.session.update(text, false)
        }
    }

    /**
     * 停止当前录音。[discard] 为 true 时丢弃这一轮的结果，
     * 否则采集线程会把尾部文本补进文本框。采集线程自己释放 AudioRecord。
     */
    private fun stopMicCapture(discard: Boolean) {
        val current = micSession ?: return
        current.active = false
        current.discard = discard
        mainHandler.removeCallbacks(captureWatchdog)
        if (discard) {
            micSession = null
        }
        try {
            // 让阻塞在 read() 的采集线程立刻返回
            current.record.stop()
        } catch (_: Throwable) {
        }
    }

    /** 按住期间麦克风超过 MIC_SILENCE_MS 没有数据：打日志并提示一次。 */
    private val captureWatchdog = object : Runnable {
        override fun run() {
            val current = micSession ?: return
            if (!current.active) return
            val gap = SystemClock.uptimeMillis() - current.lastDataMs
            if (gap > MIC_SILENCE_MS && !current.warned) {
                current.warned = true
                Log.w(TAG, "麦克风已 " + gap + " ms 没有数据")
                toast("麦克风没有数据，录音可能已中断")
            }
            mainHandler.postDelayed(this, WATCHDOG_INTERVAL_MS)
        }
    }

    // ---------- 模型加载 ----------

    /**
     * 三栏的识别引擎全部加载并常驻内存：两个离线模型各八路，加一个云端。
     *
     * 调试用：启动时带上 [EXTRA_ONLY_LANE] 可以只加载其中一栏，内存吃紧的设备上用。
     */
    private fun loadModels() {
        val only = intent?.getIntExtra(EXTRA_ONLY_LANE, -1) ?: -1
        toast("正在加载识别模型…")
        Thread {
            for (laneIndex in lanes.indices) {
                if (only in lanes.indices && only != laneIndex) continue
                val lane = lanes[laneIndex]
                for (i in lane.paths.indices) {
                    if (isFinishing || isDestroyed) return@Thread
                    var created: AsrEngine? = null
                    var failure: Throwable? = null
                    try {
                        created = AsrEngines.create(lane.paths[i], assets)
                    } catch (t: Throwable) {
                        failure = t
                    }
                    mainHandler.post { onLaneEngineLoaded(laneIndex, i, created, failure) }
                }
                if (!lane.spec.cloud) continue
                var cloud: AsrEngine? = null
                var cloudFailure: Throwable? = null
                try {
                    cloud = AsrEngines.create(lane.spec, assets, this)
                } catch (t: Throwable) {
                    cloudFailure = t
                }
                mainHandler.post { onCloudEngineLoaded(cloud, cloudFailure) }
            }
            mainHandler.post { onAllModelsLoaded() }
        }.apply {
            isDaemon = true
            name = "asr-loader"
            start()
        }
    }

    private fun onLaneEngineLoaded(laneIndex: Int, index: Int, created: AsrEngine?, failure: Throwable?) {
        if (isFinishing || isDestroyed) {
            created?.release()
            return
        }
        if (created == null) {
            // 某一路建不起来（内存不够、这种解码方式不支持）就少一路，其余照常
            Log.w(TAG, "第 " + laneIndex + " 栏第 " + index + " 路加载失败：" + (failure?.message ?: "未知原因"))
            return
        }
        lanes[laneIndex].engines[index] = created
        Log.i(TAG, "第 " + laneIndex + " 栏第 " + index + " 路就绪：" + lanes[laneIndex].paths[index].label)
    }

    private fun onCloudEngineLoaded(created: AsrEngine?, failure: Throwable?) {
        if (isFinishing || isDestroyed) {
            created?.release()
            return
        }
        if (created == null) {
            Log.w(TAG, "云端语音识别加载失败：" + (failure?.message ?: "未知原因"))
        } else {
            lanes[2].engines[0] = created
        }
    }

    private fun onAllModelsLoaded() {
        if (isFinishing || isDestroyed) return
        loadFinished = true
        toast("语音模型就绪：" + lanes.joinToString(" / ") { it.ready().toString() + " 路" })
        showUnavailableHint(2)
        updateButtonAppearance()
    }

    /** 术语表：按读音给综合提供候选词；读好之后综合线程才开始发请求。 */
    private fun loadTerms() {
        Thread {
            val terms = TermBank.load(assets)
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                synthesizer.start(terms)
                if (!synthesizer.configured()) {
                    toast("未配置 MiniMax 密钥：第二栏只显示识别结果")
                } else if (!synthesizer.online()) {
                    toast("未联网，MiniMax M4 综合不可用：第二栏只显示识别结果")
                } else {
                    toast("MiniMax M4 综合就绪，词库 " + terms.size() + " 条")
                }
            }
        }.apply {
            isDaemon = true
            name = "term-loader"
            start()
        }
    }

    // ---------- 设备状态条：每 0.1 秒采样一次 ----------

    private fun startMonitor() {
        if (monitoring) return
        monitoring = true
        monitorThread = Thread {
            var next = SystemClock.uptimeMillis()
            while (monitoring) {
                val snapshot = try {
                    monitor.sample()
                } catch (t: Throwable) {
                    null
                }
                if (snapshot != null) {
                    mainHandler.post { statusPanel.push(snapshot.values, snapshot.labels) }
                }
                next += MONITOR_INTERVAL_MS
                val delay = next - SystemClock.uptimeMillis()
                if (delay > 0) {
                    SystemClock.sleep(delay)
                } else {
                    next = SystemClock.uptimeMillis()
                }
            }
        }.apply {
            isDaemon = true
            name = "status-monitor"
            start()
        }
    }

    private fun stopMonitor() {
        monitoring = false
        monitorThread = null
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    internal companion object {
        const val TAG = "AnchorNotes"
        const val REQUEST_RECORD_AUDIO = 200
        const val ICON_ALPHA = 0.8f
        const val MONITOR_INTERVAL_MS = 100L
        const val PROGRESS_INTERVAL_MS = 100L
        const val WATCHDOG_INTERVAL_MS = 1000L
        const val MIC_SILENCE_MS = 3000L
        const val DEFAULT_ASPECT = 16f / 9f

        /** 调试用：启动时只加载哪一栏的模型（-1 表示都加载）。 */
        const val EXTRA_ONLY_LANE = "only_lane"

        /** 等上一轮的分发线程退出，最多等这么久。 */
        const val JOIN_MS = 3_000L
    }
}
