package com.anchornotes.app

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.AssetFileDescriptor
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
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
import android.text.Html
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.method.ScrollingMovementMethod
import android.util.Log
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import org.json.JSONObject
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/** 打包进 APK 的视频。 */
internal const val VIDEO_ASSET = "a.mp4"

/** 课件画面上的文字最多带多少条进校对请求：太多会淹没提示词。 */
internal const val SCENE_REF_LIMIT = 30

/** 自动识别画面的间隔：隔这么久抓一帧做 OCR。 */
internal const val AUTO_OCR_INTERVAL_MS = 15_000L

/** 一次渲染出来的两份内容：上面带对比标注的、下面只留修改后文字的。 */
internal class Rendered(val marked: CharSequence, val plain: CharSequence)

class MainActivity : Activity() {

    private lateinit var rootLayout: VideoColumnLayout
    private lateinit var videoView: SurfaceView
    private lateinit var seekBar: SeekBar
    private lateinit var statusPanel: StatusPanelView
    private lateinit var box: TextView
    private lateinit var modelNameView: TextView
    private lateinit var synthBox: TextView

    /** 课堂笔记那页：Markdown 排版后的网页，表格是真表格。 */
    private lateinit var noteWeb: WebView

    /** 笔记区的标题行：显示笔记的更新状态。 */
    private lateinit var noteHeader: TextView

    /** 课堂笔记：随着课堂进行增量更新。 */
    private lateinit var noteTask: NoteTask

    /** 小型图片服务器：截下来的图存在这里，笔记里写个地址就能显示。 */
    private lateinit var imageServer: ImageServer

    /** 手动截取画面的按钮。 */
    private lateinit var captureButton: TextView

    /** 正在截取，别连着点。 */
    @Volatile
    private var captureBusy = false

    /** 最新的逐字稿（校对后的全文）：笔记从这儿取料。 */
    @Volatile
    private var latestPlain: CharSequence = ""
    private lateinit var micBar: View
    private lateinit var micButton: View
    private lateinit var micIcon: ImageView

    private val mainHandler = Handler(Looper.getMainLooper())

    // ---------- 识别：离线四路常驻内存；云端一路，联网时自动加入 ----------

    private val paths = ModelCatalog.fourPaths(ModelCatalog.chinese)
    private val offlineEngines = arrayOfNulls<AsrEngine>(paths.size)

    @Volatile
    private var cloudEngine: AsrEngine? = null

    /** 各路文本：路 0 到 3 是离线四路，最后一路是云端。 */
    private val pathTexts = PathTexts(paths.size + 1)
    private val cloudPath = paths.size

    /** 这一轮云端语音识别是否已经在转写。 */
    private var cloudActive = false

    /** 模型加载完了才让播放或录音。 */
    @Volatile
    private var loadFinished = false

    // ---------- MiniMax M4 优化 ----------

    /** 构造时要用 applicationContext：Activity 还没 attach 时建不出来，所以放到 onCreate 里。 */
    private lateinit var m4Client: M4Client
    private lateinit var subtitleService: SubtitleService
    private var refineTask: RefineTask? = null
    private var longTask: LongTask? = null

    /** 低置信度检查：单独一条线程，挑最不可信的片段送去复核。 */
    private var confidenceTask: ConfidenceTask? = null

    /** 截帧 OCR 的按钮。 */
    private lateinit var ocrButton: View

    /** 画面文字那页：认出来的文字按画面里的位置摆。 */
    private lateinit var ocrWeb: WebView

    /** 笔记页还没加载好时，先把要显示的内容存这儿。 */
    private var pendingNoteHtml: String? = null

    /** OCR 页还没加载好时，先把要显示的内容存这儿。 */
    private var pendingOcrHtml: String? = null

    /** 笔记页网页加载好了没有。 */
    private var noteWebReady = false

    /** OCR 页网页加载好了没有。 */
    private var ocrWebReady = false

    /** 这一帧截下来的板书图，按画面里的位置摆。 */
    private var ocrShots: List<OcrHtml.Shot> = emptyList()

    /** 四个页面：原稿、笔记、译文、画面文字。 */
    private lateinit var pages: List<View>

    /** 四个页签按钮：当前页是灰的，其余是低饱和品红。 */
    private lateinit var tabs: List<TextView>

    /** 自动识别画面：每隔一会儿抓一帧做 OCR。 */
    private val autoOcrTask = object : Runnable {
        override fun run() {
            mainHandler.postDelayed(this, AUTO_OCR_INTERVAL_MS)
            runOcr(auto = true)
        }
    }

    /** OCR 引擎：模型在 assets 里，第一次用才加载。 */
    private val ocrEngine by lazy { OcrEngine(assets) }

    /** 抓当前画面的一帧。以后接摄像头也走这一层。 */
    private val frameGrabber = FrameGrabber()

    /** 正忙着识别：别让用户连点。 */
    @Volatile
    private var ocrBusy = false

    /** 最新一次渲染好的两份内容：主线程只贴最新的，中间的版本直接跳过。 */
    private val pendingRender by lazy { AtomicReference<Rendered?>(null) }
    private val renderPosted by lazy { AtomicInteger(0) }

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
    private var videoThread: Thread? = null

    /** 这一轮云端转写器；联网时才起。 */
    private var cloudTranscriber: VideoTranscriber? = null

    /** 每一轮转写一个编号；换一轮就加一，旧消息直接丢弃。 */
    @Volatile
    private var roundId = 0

    /** 第一路最近一次的识别原文，线程收尾时用它定稿。 */
    @Volatile
    private var lastRaw = ""

    // ---------- 按住录音 ----------

    private var held = false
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
        m4Client = M4Client(this)

        rootLayout = findViewById(R.id.root)
        videoView = findViewById(R.id.video_view)
        seekBar = findViewById(R.id.video_seek)
        statusPanel = findViewById(R.id.status_panel)
        box = findViewById(R.id.transcript)
        modelNameView = findViewById(R.id.model_name)
        synthBox = findViewById(R.id.synth_result)
        noteWeb = findViewById(R.id.note_web)
        noteHeader = findViewById(R.id.note_header)
        micBar = findViewById(R.id.mic_bar)
        micButton = findViewById(R.id.mic_button)
        micIcon = findViewById(R.id.mic_icon)
        ocrButton = findViewById(R.id.ocr_button)
        captureButton = findViewById(R.id.capture_button)
        ocrWeb = findViewById(R.id.ocr_web)
        pages = listOf(
            findViewById(R.id.page_transcript),
            findViewById(R.id.page_note),
            findViewById(R.id.page_synth),
            findViewById(R.id.page_ocr),
        )
        tabs = listOf(
            findViewById(R.id.tab_transcript),
            findViewById(R.id.tab_note),
            findViewById(R.id.tab_synth),
            findViewById(R.id.tab_ocr),
        )
        for ((index, tab) in tabs.withIndex()) {
            tab.setOnClickListener { showPage(index) }
        }
        showPage(0)

        // 只读文本框：内容可以滚动查看，但点它不会弹输入法
        box.movementMethod = ScrollingMovementMethod()
        synthBox.movementMethod = ScrollingMovementMethod()
        // 图片服务器：截下来的板书存在这里，笔记里写个地址就能显示
        val imageDir = ImageServer.defaultDir(this)
        imageServer = ImageServer(imageDir)
        imageServer.start()
        // 取图先看本机文件，不用绕网络
        ImageLoader.useDir(imageDir)
        imageServer.copyAsset(this, "sample/baidu_logo.png", "baidu_logo.png")
        // 笔记页和 OCR 页都用网页显示：表格是真表格，位置能还原
        setupWeb(noteWeb) {
            noteWebReady = true
            flushNote()
        }
        setupWeb(ocrWeb) {
            ocrWebReady = true
            flushOcr()
        }
        noteWeb.loadDataWithBaseURL(baseUrl(), WebPage.note(""), "text/html", "utf-8", null)
        ocrWeb.loadDataWithBaseURL(baseUrl(), WebPage.ocr(""), "text/html", "utf-8", null)
        subtitleService = SubtitleService(subtitleColors()) { marked, plain -> onSubtitle(marked, plain) }
        // 课堂笔记：讲着讲着自己长出来
        noteTask = NoteTask(
            client = m4Client,
            transcript = { latestPlain.toString() },
            ocr = { subtitleService.ocrRefs },
            onNote = { markdown -> mainHandler.post { renderNote(markdown) } },
            onStatus = { status -> mainHandler.post { setNoteStatus(status) } },
        )
        // 一开 app 先摆一份全格式示例，用来检验各种排版
        val sample = loadSampleNote()
        if (sample.isNotBlank()) noteTask.setInitial(sample)
        // 点标题随时能再看一遍示例
        noteHeader.setOnClickListener { showSampleNote() }
        setNoteStatus("")
        noteTask.start()
        // 画面每隔一会儿自动识别一次，不用手动点
        mainHandler.postDelayed(autoOcrTask, AUTO_OCR_INTERVAL_MS)
        subtitleService.start()

        rootLayout.videoView = videoView
        rootLayout.fillView = findViewById(R.id.transcript_area)
        setupVideo()
        excludeMicBarFromGestures()
        micButton.setOnTouchListener { _, event -> onMicButtonTouch(event) }
        // 截帧 OCR：抓当前这一帧，离线识别板书
        ocrButton.setOnClickListener { onOcrClick() }
        // 手动截取一块画面放进笔记
        captureButton.setOnClickListener { onCaptureClick() }
        // 点标题换文本处理用的模型
        modelNameView.setOnClickListener { switchModel() }

        updateLabels()
        updateButtonAppearance()
        updateOcrAppearance()
        if (!hasMicPermission()) {
            requestMicPermission()
        }
        loadModels()
        loadTerms()
        // OCR 模型在后台预热：第一次点按钮就不用等加载
        Thread {
            ocrEngine.ensureLoaded()
        }.apply {
            isDaemon = true
            name = "ocr-loader"
            start()
        }
    }

    override fun onResume() {
        super.onResume()
        updateLabels()
        updateButtonAppearance()
        startMonitor()
    }

    override fun onPause() {
        if (held) {
            onRelease()
        }
        stopPlayback(drain = false)
        stopMonitor()
        super.onPause()
    }

    override fun onDestroy() {
        if (held) {
            onRelease()
        }
        stopMicCapture(discard = true)
        stopPlayback(drain = false)
        stopMonitor()
        refineTask?.stop()
        longTask?.stop()
        confidenceTask?.stop()
        noteTask.stop()
        mainHandler.removeCallbacks(autoOcrTask)
        subtitleService.stop()
        try {
            player.release()
        } catch (_: Throwable) {
        }
        try {
            videoSource?.close()
        } catch (_: Throwable) {
        }
        // 等用引擎的线程都退出后再释放模型；放到后台线程，别卡主线程
        (cloudEngine as? CloudAsrEngine)?.onSegment = null
        val engines = offlineEngines.filterNotNull() + listOfNotNull(cloudEngine)
        val busy = videoThread
        offlineEngines.fill(null)
        cloudEngine = null
        Thread {
            try {
                busy?.join()
            } catch (_: InterruptedException) {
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

    // ---------- 联网状态：决定跑几路，标题上写清楚 ----------

    /** 云端语音识别能不能用：配了密钥、有网络。 */
    private fun cloudReady(): Boolean {
        val engine = cloudEngine as? CloudAsrEngine ?: return false
        return engine.available()
    }

    /**
     * 这一次用哪些引擎：离线只跑第一路；联网时四路全跑，云端语音识别自动加进来。
     * 引擎在列表里的位置就是它的路号：前四路离线，最后一路云端。
     */
    private fun captureEngines(): List<AsrEngine> {
        val out = ArrayList<AsrEngine>(paths.size + 1)
        val online = cloudReady()
        if (online) {
            for (engine in offlineEngines) engine?.let { out.add(it) }
            cloudEngine?.let { out.add(it) }
        } else {
            offlineEngines[0]?.let { out.add(it) }
        }
        return out
    }

    private fun updateLabels() {
        val online = cloudReady() && m4Client.online()
        modelNameView.text = if (online) {
            "Zipformer 中文 · 识别四次 + MiniMax 语音识别 + " + m4Client.modelName() + " 优化（点此换模型）"
        } else {
            "Zipformer 中文 · 离线：只识别一次"
        }
        findViewById<TextView>(R.id.model_title).text = "按住录音"
        findViewById<TextView>(R.id.model_sub).text = if (online) "四次识别 + 云端 + 优化" else "离线：一次识别"
    }

    /**
     * 截帧 OCR：抓当前画面这一帧，离线识别板书上的文字，结果放进第三栏。
     *
     * 第三栏只保留最新一次：再点一次就整栏换掉。
     */
    private fun onOcrClick() {
        runOcr(auto = false)
    }

    /**
     * 切换文字区显示哪一页。
     *
     * 当前页的页签是灰的，其余是低饱和的品红。
     */
    private fun showPage(index: Int) {
        for (i in pages.indices) {
            val current = i == index
            pages[i].visibility = if (current) View.VISIBLE else View.GONE
            tabs[i].setBackgroundColor(
                getColor(if (current) R.color.tab_active else R.color.tab_inactive)
            )
            tabs[i].setTextColor(
                getColor(if (current) R.color.tab_active_text else R.color.tab_inactive_text)
            )
        }
    }

    /**
     * 抓当前画面这一帧做离线 OCR，结果放进「画面文字」那页。
     *
     * [auto] 是自动触发的：自动的时候不改按钮的样子，只占住识别，免得和手动撞车。
     */
    private fun runOcr(auto: Boolean) {
        if (ocrBusy) {
            if (!auto) toast("正在识别，稍等")
            return
        }
        ocrBusy = true
        if (!auto) updateOcrAppearance()
        frameGrabber.grab(this, videoView) { frame ->
            if (frame == null) {
                runOnUiThread {
                    ocrBusy = false
                    if (!auto) {
                        updateOcrAppearance()
                        clearOcrWeb()
                        toast("抓帧失败：画面还不可用")
                    }
                }
                return@grab
            }
            val worker = Thread {
                val started = SystemClock.uptimeMillis()
                val result = try {
                    ocrEngine.recognize(frame)
                } catch (t: Throwable) {
                    Log.w(TAG, "OCR 失败：" + t.message)
                    null
                }
                // 值得留的板书和圈画，裁成图存进图片服务器：
                // 这些地方信息密度最高，比一整屏课件有用。
                val crops = if (result == null) {
                    emptyList()
                } else {
                    FrameCrops.fromBoardLines(frame, result.lines)
                }
                val imageUrls = ArrayList<String>()
                val imageNotes = ArrayList<String>()
                val shots = ArrayList<OcrHtml.Shot>()
                for (crop in crops) {
                    val shotWidth = crop.bitmap.width
                    val shotHeight = crop.bitmap.height
                    val url = imageServer.save(crop.bitmap, "board")
                    crop.bitmap.recycle()
                    if (url.isNotEmpty()) {
                        imageUrls.add(url)
                        imageNotes.add(crop.text)
                        shots.add(OcrHtml.Shot(url, crop.left, crop.top, shotWidth, shotHeight))
                    }
                }
                frame.recycle()
                val cost = SystemClock.uptimeMillis() - started
                runOnUiThread {
                    ocrBusy = false
                    if (!auto) updateOcrAppearance()
                    if (result == null) {
                        if (!auto) {
                            clearOcrWeb()
                            toast("识别失败")
                        }
                        return@runOnUiThread
                    }
                    ocrShots = shots
                    // 文字按画面里的位置摆，板书用另一种颜色标出来
                    updateOcrWeb(
                        result.lines,
                        result.frameWidth,
                        result.frameHeight,
                        result.strokes.size,
                    )
                    // 把这次认出来的字存下来：后面校对语音稿时当视觉证据用，
                    // 板书的权重最高。
                    val board = result.lines.filter { it.board }.map { it.text }
                    val scene = result.lines.filter { !it.board }
                        .map { it.text }
                        .filter { it.length >= 2 }
                        .take(SCENE_REF_LIMIT)
                    subtitleService.setOcrRefs(
                        OcrRefs(board, scene, SystemClock.uptimeMillis(), imageUrls, imageNotes)
                    )
                    Log.i(
                        TAG,
                        "OCR 认出 " + result.lines.size + " 行，批注 " +
                            result.strokes.size + " 处，耗时 " + cost + " ms"
                    )
                    if (result.lines.isEmpty() && !auto) toast("这一帧没认出文字")
                }
            }
            worker.name = "ocr-task"
            worker.start()
        }
    }

    /** OCR 按钮的样子：忙着的时候换个颜色，副标题说清楚在干什么。 */
    private fun updateOcrAppearance() {
        val base = if (ocrBusy) getColor(R.color.ocr_button_busy) else getColor(R.color.ocr_button_enabled)
        ocrButton.setBackgroundColor(base)
        findViewById<ImageView>(R.id.ocr_icon).setColorFilter(lighten(base))
        findViewById<TextView>(R.id.ocr_sub).text = if (ocrBusy) "识别中…" else "识别板书"
    }

    /**
     * 文本处理用哪个模型：点一下标题就换下一个，界面上的标题跟着变。
     * 默认是 MiniMax-M3 且关掉思考（最快）；M4、M2.5 走另一个接口，只把思考等级调到 low。
     */
    private fun switchModel() {
        val next = SynthModels.next(m4Client.modelName())
        m4Client.useModel(next)
        updateLabels()
        toast("文本处理模型：" + next)
    }

    // ---------- 按钮外观 ----------

    /** 没权限时灰色；按住时绿色；其余蓝色。 */
    private fun updateButtonAppearance() {
        val base = when {
            !hasMicPermission() -> getColor(R.color.mic_button_disabled)
            held -> getColor(R.color.mic_button_pressed)
            else -> getColor(R.color.mic_button_enabled)
        }
        micButton.setBackgroundColor(base)
        micIcon.setColorFilter(lighten(base))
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
        if (held) {
            onRelease()
            stopMicCapture(discard = true)
        }
        val fromStart = completed
        if (fromStart) {
            completed = false
            seekTo(0)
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

    // ---------- 转写 ----------

    /**
     * 开始转写：从 [startMs] 处解码音轨，音轨只解码一次，再分发给各路去识别。
     * 离线只跑第一路；联网时四路全跑，云端语音识别也加进来。
     * 只有第一路的文本进会话，文本框显示的是会话渲染出来的对比结果。
     */
    private fun startTranscription(startMs: Long) {
        val round = ++roundId
        pathTexts.reset()
        clearText()
        val engines = captureEngines()
        if (engines.isEmpty()) {
            toast("模型加载中…")
            return
        }
        val source = try {
            assets.openFd(VIDEO_ASSET)
        } catch (t: Throwable) {
            Log.e(TAG, "打不开视频资源：" + t.message)
            null
        } ?: return
        cloudActive = engines.size > paths.size
        val fanout = EngineFanout(
            engines,
            { path, chunk, text -> if (round == roundId) pathTexts.recordChunk(path, chunk, text) },
            { path, text -> onPathText(round, path, text) },
            { if (round == roundId) subtitleService.finish(lastRaw) },
        )
        val transcriber = VideoTranscriber(
            source,
            FanoutEngine(fanout),
            startMs * 1000L,
            { playbackMs },
            // 文本由分发器按路回调
            { _ -> },
        )
        val previous = videoThread
        val thread = Thread {
            try {
                previous?.join()
            } catch (_: InterruptedException) {
            }
            transcriber.run()
        }.apply {
            isDaemon = true
            name = "video-asr"
        }
        videoThread = thread
        thread.start()
        transcribers = listOf(transcriber)
        // 播放中盯着网络：中途联网了就把云端语音识别加进来
        mainHandler.postDelayed(networkWatcher, NETWORK_CHECK_MS)
    }

    private fun stopTranscription(drain: Boolean) {
        mainHandler.removeCallbacks(networkWatcher)
        transcribers.forEach { it.stop(drain) }
        transcribers = emptyList()
        cloudTranscriber?.stop(drain)
        cloudTranscriber = null
        cloudActive = false
    }

    /** 播放中每两秒看一眼网络：联网了就把云端语音识别加进来，断网就停掉。 */
    private val networkWatcher = object : Runnable {
        override fun run() {
            if (!isPlaying) return
            val ready = cloudReady()
            if (ready && !cloudActive) {
                startCloudTranscription(roundId, playbackMs)
            } else if (!ready && cloudActive) {
                cloudTranscriber?.stop(drain = false)
                cloudTranscriber = null
                cloudActive = false
                Log.i(TAG, "网络断开：云端语音识别停掉")
            }
            updateLabels()
            mainHandler.postDelayed(this, NETWORK_CHECK_MS)
        }
    }

    /** 中途联网：从当前播放位置起，单独起一路云端语音识别。 */
    private fun startCloudTranscription(round: Int, startMs: Long) {
        val cloud = cloudEngine ?: return
        val source = try {
            assets.openFd(VIDEO_ASSET)
        } catch (t: Throwable) {
            Log.e(TAG, "打不开视频资源：" + t.message)
            null
        } ?: return
        val transcriber = VideoTranscriber(
            source,
            cloud,
            startMs * 1000L,
            { playbackMs },
            { text -> if (round == roundId) pathTexts.recordText(cloudPath, text) },
            { },
            { chunk, text -> if (round == roundId) pathTexts.recordChunk(cloudPath, chunk, text) },
        )
        cloudTranscriber = transcriber
        cloudActive = true
        Thread { transcriber.run() }.apply {
            isDaemon = true
            name = "video-asr-cloud"
            start()
        }
        Log.i(TAG, "已联网：云端语音识别自动加入")
    }

    /** 某一路的文本更新了（在转写线程里调用）：只有第一路要进会话。 */
    private fun onPathText(round: Int, path: Int, text: String) {
        if (round != roundId) return
        pathTexts.recordText(path, text)
        if (path != 0) return
        lastRaw = text
        // 第一路的增量直接进字幕服务：这条路上没有网络，也没有模型排队
        subtitleService.append(text)
    }

    // ---------- 文本框 ----------

    /** 字幕四种状态的颜色：确认过、没看过、新增、删除。 */
    private fun subtitleColors(): IntArray = intArrayOf(
        getColor(R.color.diff_confirmed),
        getColor(R.color.diff_pending),
        getColor(R.color.diff_insert),
        getColor(R.color.diff_delete),
    )

    /** 换一轮识别：清空文本框和会话。 */
    private fun clearText() {
        lastRaw = ""
        subtitleService.reset()
    }

    /** 模型每次调用返回了什么、用了多久、有没有用上：只记日志，界面上不再显示。 */
    private fun onSynthReport(report: SynthReport) {
        val note = if (report.note.isEmpty()) "" else "（没用上：" + report.note + "）"
        Log.i(TAG, "模型返回 " + report.tookMs + " ms" + note)
    }


    /**
     * 字幕服务渲染好了新内容（在服务线程里调用）：投递给主线程贴上去。
     * [marked] 是带对比标注的那一份，贴在上半部分；[plain] 是只留修改后文字的那一份，贴在下半部分。
     * 同一时刻只排一个渲染任务，中间的版本直接跳过——任务堆起来会拖慢界面和视频播放。
     */
    private fun onSubtitle(marked: CharSequence, plain: CharSequence) {
        // 两份内容绑在一起取：分两次取的话，中间可能插进新的一版，上下两半就对不上了
        pendingRender.set(Rendered(marked, plain))
        if (renderPosted.compareAndSet(0, 1)) {
            mainHandler.post {
                renderPosted.set(0)
                val latest = pendingRender.getAndSet(null) ?: return@post
                applyText(box, latest.marked)
                applyText(synthBox, latest.plain)
                // 笔记从逐字稿里取料：留一份最新的给它
                latestPlain = latest.plain
            }
        }
    }

    /**
     * 把 Markdown 笔记贴上去：先按 Markdown 排版，再把 $...$ 里的公式渲染出来。
     */
    private fun renderNote(markdown: String) {
        pendingNoteHtml = HtmlRender.html(markdown)
        flushNote()
    }

    /**
     * 笔记页的标题行：显示更新状态，顺带提醒这里点一下能看排版示例。
     */
    private fun setNoteStatus(status: String) {
        val hint = getString(R.string.note_header_hint)
        noteHeader.text = if (status.isBlank()) hint else status + " · " + hint
    }

    /**
     * 笔记页：把内容塞进网页。
     *
     * 用脚本换内容而不是整页重载，滚动条才不会被拽来拽去。
     */
    private fun flushNote() {
        val html = pendingNoteHtml ?: return
        if (!noteWebReady) return
        pendingNoteHtml = null
        noteWeb.evaluateJavascript("setContent(" + JSONObject.quote(html) + ")", null)
        reportImages(noteWeb, 1500)
    }

    /** OCR 页：把内容塞进网页。 */
    private fun updateOcrWeb(
        lines: List<OcrEngine.Line>,
        frameWidth: Int,
        frameHeight: Int,
        strokes: Int,
    ) {
        pendingOcrHtml = OcrHtml.body(lines, frameWidth, frameHeight, strokes, ocrShots)
        flushOcr()
    }

    /** OCR 页还没加载好就先等等。 */
    private fun flushOcr() {
        val html = pendingOcrHtml ?: return
        if (!ocrWebReady) return
        pendingOcrHtml = null
        ocrWeb.evaluateJavascript("setContent(" + JSONObject.quote(html) + ")", null)
        reportImages(ocrWeb, 1500)
    }

    /** 清空 OCR 页。 */
    private fun clearOcrWeb() {
        pendingOcrHtml = ""
        flushOcr()
    }

    /**
     * 网页里的图片直接从本地文件里给，不走网络。
     *
     * 内部地址是假域名，永远解析不出来；这里把它换成本机图片服务器存下来的那个文件。
     * 走网络的话会被系统的明文流量策略拦掉，图片就成了一块破图。
     */
    private fun serveImage(url: String): WebResourceResponse? {
        val name = LocalImages.fileName(url) ?: return null
        val file = imageServer.fileOf(name)
        if (!file.exists()) return null
        return try {
            WebResourceResponse("image/png", "utf-8", file.inputStream())
        } catch (e: Throwable) {
            Log.w(TAG, "读图片失败：" + name)
            null
        }
    }

    /**
     * 网页初始化：能滚、能点图、点链接交给外面。
     */
    private fun setupWeb(web: WebView, onReady: () -> Unit) {

        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.loadWithOverviewMode = false
        web.settings.useWideViewPort = false
        // 滚动条常驻：用户能拖着它上下翻
        web.isVerticalScrollBarEnabled = true
        // View.SCROLL_BARS_INSIDE：滚动条一直占着位置，不会滚一下就淡出
        web.scrollBarStyle = 16
        web.setBackgroundColor(0xFFFFFFFF.toInt())
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                onReady()
                reportImages(view, 1200)
            }

            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest,
            ): WebResourceResponse? = serveImage(request.url.toString())

            override fun shouldOverrideUrlLoading(
                view: WebView,
                request: WebResourceRequest,
            ): Boolean {
                val url = request.url.toString()
                val zoom = zoomTargetOf(url)
                if (zoom != null) {
                    showImageBig(zoom)
                    return true
                }
                if (url.startsWith("http://") || url.startsWith("https://")) {
                    openLink(url)
                    return true
                }
                return true
            }
        }
    }

    /**
     * 报一下页面里的图片有没有加载成功。
     *
     * 加载失败的图片在页面上只是一块空白，光看截图很难发现是哪个地址出了问题。
     */
    private fun reportImages(web: WebView, delayMs: Long) {
        web.postDelayed({
            val js = """(function(){var i=document.getElementsByTagName('img');var bad=0;var u=[];""" +
                """for(var k=0;k<i.length;k++){if(!i[k].complete||i[k].naturalWidth===0){bad++;u.push(i[k].src);}}""" +
                """return i.length+' imgs, '+bad+' failed'+(bad?(': '+u.join(' ')):'');})()"""
            web.evaluateJavascript(js) { result ->
                val text = result?.trim()?.trim('"') ?: return@evaluateJavascript
                if (text.isNotEmpty()) Log.i(TAG, "网页图片：" + text)
            }
        }, delayMs)
    }

    /**
     * 这个地址是不是要放大看。
     *
     * 图片放大用相对地址（zoom?u=...），网页的基准地址就是图片服务器，
     * 所以点图片一定在应用里放大，不会跳到浏览器。
     */
    private fun zoomTargetOf(url: String): String? {
        val marker = "/zoom?u="
        val index = url.indexOf(marker)
        if (index < 0) return null
        val encoded = url.substring(index + marker.length)
        if (encoded.isEmpty()) return null
        return try {
            java.net.URLDecoder.decode(encoded, "UTF-8")
        } catch (e: Throwable) {
            null
        }
    }

    /**
     * 手动截取一块画面，放进笔记。
     *
     * 自动那套已经把板书截好了；这个是补充：
     * 画面上还有哪一块值得留，自己框一下。
     */
    private fun onCaptureClick() {
        if (captureBusy) {
            toast("正在截取，稍等")
            return
        }
        captureBusy = true
        frameGrabber.grab(this, videoView) { frame ->
            runOnUiThread {
                if (frame == null) {
                    captureBusy = false
                    toast("抓帧失败：画面还不可用")
                    return@runOnUiThread
                }
                showCaptureDialog(frame)
            }
        }
    }

    /** 选区对话框：框一块出来，放进笔记。 */
    private fun showCaptureDialog(frame: Bitmap) {
        val dialog = Dialog(this)
        dialog.setContentView(R.layout.dialog_capture)
        val image = dialog.findViewById<ImageView>(R.id.capture_image)
        val selector = dialog.findViewById<SelectRectView>(R.id.capture_rect)
        image.setImageBitmap(frame)
        dialog.findViewById<TextView>(R.id.capture_cancel).setOnClickListener {
            dialog.dismiss()
        }
        dialog.findViewById<TextView>(R.id.capture_ok).setOnClickListener {
            if (!selector.hasRect) {
                toast("先在图上拖出一个框")
                return@setOnClickListener
            }
            val crop = cropFromRect(frame, selector.rect, image)
            if (crop == null) {
                toast("这块取不出来")
                return@setOnClickListener
            }
            val url = imageServer.save(crop, "shot")
            crop.recycle()
            if (url.isEmpty()) {
                toast("存图失败")
            } else {
                noteTask.append("\n\n![截取的画面](" + url + ")\n")
                toast("已放进笔记")
            }
            dialog.dismiss()
        }
        dialog.setOnDismissListener { captureBusy = false }
        dialog.show()
        dialog.window?.setLayout(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        )
    }

    /**
     * 按框选的区域，从原帧里裁出那一块。
     *
     * 图片是等比居中显示的，先算出它实际占的地方再换算回原帧坐标。
     */
    private fun cropFromRect(frame: Bitmap, rect: RectF, image: ImageView): Bitmap? {
        val viewW = image.width.toFloat()
        val viewH = image.height.toFloat()
        if (viewW <= 0f || viewH <= 0f || frame.width <= 0 || frame.height <= 0) return null
        val scale = minOf(viewW / frame.width, viewH / frame.height)
        val drawW = frame.width * scale
        val drawH = frame.height * scale
        val offsetX = (viewW - drawW) / 2f
        val offsetY = (viewH - drawH) / 2f
        val left = ((rect.left - offsetX) / scale).toInt().coerceIn(0, frame.width - 1)
        val top = ((rect.top - offsetY) / scale).toInt().coerceIn(0, frame.height - 1)
        val right = ((rect.right - offsetX) / scale).toInt().coerceIn(1, frame.width)
        val bottom = ((rect.bottom - offsetY) / scale).toInt().coerceIn(1, frame.height)
        val w = right - left
        val h = bottom - top
        if (w <= 1 || h <= 1) return null
        return Bitmap.createBitmap(frame, left, top, w, h).copy(Bitmap.Config.ARGB_8888, false)
    }

    /**
     * 点缩略图：放大看。
     */
    private fun showImageBig(url: String) {
        val frame = FrameLayout(this)
        frame.setBackgroundColor(0xFF101010.toInt())
        val image = ImageView(this)
        image.adjustViewBounds = true
        image.scaleType = ImageView.ScaleType.FIT_CENTER
        frame.addView(
            image,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        // 提示怎么关掉
        val hint = TextView(this)
        hint.text = "点击空白处关闭"
        hint.setTextColor(0xFFBDBDBD.toInt())
        hint.setPadding(28, 24, 28, 12)
        frame.addView(
            hint,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.TOP or android.view.Gravity.START,
            ),
        )
        val dialog = Dialog(this)
        dialog.setContentView(frame)
        // 关掉要看手指按下和抬起是不是都在这张图上：
        // 对话框是被这次点击弹起来的，系统会把同一个手势的抬起事件也送进来，
        // 不挡一下的话，图刚打开就被自己关掉了。
        var pressed = false
        frame.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> pressed = true
                MotionEvent.ACTION_UP -> {
                    if (pressed) dialog.dismiss()
                    pressed = false
                }
                MotionEvent.ACTION_CANCEL -> pressed = false
            }
            true
        }
        dialog.window?.setBackgroundDrawable(ColorDrawable(0xFF101010.toInt()))
        dialog.show()
        dialog.window?.setLayout(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        )
        ImageLoader.load(url) {
            val bitmap = ImageLoader.cached(url)
            runOnUiThread { if (bitmap != null) image.setImageBitmap(bitmap) }
        }
    }

    /** 网页的基准地址：图片服务器的本机地址。 */
    private fun baseUrl(): String = LocalImages.BASE + "/"

    /** 点链接：用系统浏览器打开。 */
    private fun openLink(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (t: Throwable) {
            toast("打不开这个链接")
        }
    }

    /**
     * 点标题：看看各种格式排出来是什么样子。
     */
    private fun showSampleNote() {
        val sample = loadSampleNote()
        if (sample.isBlank()) {
            toast("没有示例文件")
            return
        }
        val dialog = Dialog(this)
        dialog.setContentView(R.layout.dialog_sample)
        val web = dialog.findViewById<WebView>(R.id.sample_web)
        // 和笔记页用同一套设置：能滚、能点图放大
        setupWeb(web) {}
        web.loadDataWithBaseURL(
            baseUrl(),
            WebPage.note(HtmlRender.html(sample)),
            "text/html",
            "utf-8",
            null,
        )
        dialog.findViewById<TextView>(R.id.sample_close).setOnClickListener {
            dialog.dismiss()
        }
        dialog.show()
        dialog.window?.setLayout(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT,
        )
    }

    /**
     * 读示例文件：把里面的图片地址换成图片服务器的实际地址。
     */
    private fun loadSampleNote(): String = try {
        val text = assets.open("sample/markdown_sample.md").bufferedReader().use { it.readText() }
        text.replace("{{IMG_BASE}}", imageServer.baseUrl())
    } catch (t: Throwable) {
        Log.w(TAG, "读示例文件失败：" + t.message)
        ""
    }

    /**
     * 把拼好的内容贴进文本框。文本框原本在底部就跟着滚到底，新内容出来时不会被顶出可视区域。
     */
    private fun applyText(view: TextView, text: CharSequence) {
        val layout = view.layout
        val range = if (layout == null) {
            0
        } else {
            layout.height + view.paddingTop + view.paddingBottom - view.height
        }
        val follow = view.scrollY >= range - 1
        view.setText(text, TextView.BufferType.SPANNABLE)
        if (follow) {
            view.post {
                val updated = view.layout ?: return@post
                val bottom =
                    updated.height + view.paddingTop + view.paddingBottom - view.height
                view.scrollTo(0, bottom.coerceAtLeast(0))
            }
        }
    }

    // ---------- 按钮：按住用麦克风录音，松开停止 ----------

    private fun onMicButtonTouch(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> onPress()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> onRelease()
        }
        return true
    }

    private fun onPress() {
        if (held) return
        if (!hasMicPermission()) {
            requestMicPermission()
            return
        }
        if (!loadFinished) {
            toast("模型加载中…")
            return
        }
        val engines = captureEngines()
        if (engines.isEmpty()) {
            toast("模型加载中…")
            return
        }
        held = true
        captureStarted = false
        clearText()
        updateButtonAppearance()
        // 视频转写和麦克风录音不同时进行
        stopPlayback(drain = false)
        startMicCapture(engines)
    }

    private fun onRelease() {
        if (!held) return
        held = false
        captureStarted = false
        stopMicCapture(discard = false)
        updateButtonAppearance()
    }

    private fun startMicCapture(engines: List<AsrEngine>): Boolean {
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
            toast("麦克风启动失败")
            return false
        }

        val round = ++roundId
        pathTexts.reset()
        cloudActive = engines.size > paths.size
        val previous = micFanout
        val fanout = EngineFanout(
            engines,
            { path, chunk, text -> if (round == roundId) pathTexts.recordChunk(path, chunk, text) },
            { path, text -> onPathText(round, path, text) },
            { if (round == roundId) subtitleService.finish(lastRaw) },
        )
        val started = MicSession(fanout, record)
        micSession = started
        micFanout = fanout
        val previousVideo = videoThread
        Thread {
            // 上一轮（比如视频转写）可能还在收尾，等它退出再动模型
            try {
                previous?.joinAll(JOIN_MS)
                previousVideo?.join()
            } catch (_: InterruptedException) {
            }
            captureLoop(started)
        }.apply {
            isDaemon = true
            name = "mic-capture"
        }.start()

        captureStarted = true
        mainHandler.postDelayed(captureWatchdog, WATCHDOG_INTERVAL_MS)
        return true
    }

    private fun captureLoop(target: MicSession) {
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

    /** 离线四路加云端语音识别全部加载并常驻内存。 */
    private fun loadModels() {
        Thread {
            for (i in paths.indices) {
                if (isFinishing || isDestroyed) return@Thread
                var created: AsrEngine? = null
                var failure: Throwable? = null
                try {
                    created = AsrEngines.create(paths[i], assets)
                } catch (t: Throwable) {
                    failure = t
                }
                mainHandler.post { onEngineLoaded(i, created, failure) }
            }
            var cloud: AsrEngine? = null
            var cloudFailure: Throwable? = null
            try {
                cloud = AsrEngines.create(ModelCatalog.cloud, assets, this)
            } catch (t: Throwable) {
                cloudFailure = t
            }
            mainHandler.post { onCloudEngineLoaded(cloud, cloudFailure) }
            mainHandler.post { onAllModelsLoaded() }
        }.apply {
            isDaemon = true
            name = "asr-loader"
            start()
        }
    }

    private fun onEngineLoaded(index: Int, created: AsrEngine?, failure: Throwable?) {
        if (isFinishing || isDestroyed) {
            created?.release()
            return
        }
        if (created == null) {
            // 某一路建不起来（内存不够、这种解码方式不支持）就少一路，其余照常
            Log.w(TAG, "第 " + index + " 路加载失败：" + (failure?.message ?: "未知原因"))
            return
        }
        offlineEngines[index] = created
        Log.i(TAG, "第 " + index + " 路就绪：" + paths[index].label)
    }

    private fun onCloudEngineLoaded(created: AsrEngine?, failure: Throwable?) {
        if (isFinishing || isDestroyed) {
            created?.release()
            return
        }
        if (created == null) {
            Log.w(TAG, "云端语音识别加载失败：" + (failure?.message ?: "未知原因"))
        } else {
            cloudEngine = created
        }
    }

    private fun onAllModelsLoaded() {
        if (isFinishing || isDestroyed) return
        loadFinished = true
        val ready = offlineEngines.count { it != null }
        val cloud = if (cloudReady()) "，云端语音识别已联网" else "，云端未联网"
        // 启动时不再弹提示：加载到哪一步只记日志
        Log.i(TAG, "识别模型就绪：离线 " + ready + " 路" + cloud)
        updateLabels()
        updateButtonAppearance()
    }

    /** 术语表：按读音给优化提供候选词；读好之后优化线程才开始发请求。 */
    private fun loadTerms() {
        Thread {
            val terms = TermBank.load(assets)
            val banned = BannedBank.load(assets)
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                val refine = RefineTask(
                    subtitleService,
                    m4Client,
                    terms,
                    pathTexts,
                    onReport = { report -> onSynthReport(report) },
                )
                refineTask = refine
                refine.start()
                // 超长整理：攒够一整批才发，一次只发一个，和短句校对并行
                val long = LongTask(
                    subtitleService,
                    m4Client,
                    onReport = { report -> onSynthReport(report) },
                )
                longTask = long
                long.start()
                // 违禁词表：命中就压低置信度送复核，显示的时候换成星号
                subtitleService.setBannedBank(banned)
                // 低置信度检查：和上面两个任务各走各的，不共用线程
                val confidence = ConfidenceTask(
                    subtitleService,
                    pathTexts,
                    terms,
                    banned,
                    m4Client,
                    cloudPath,
                    onReport = { note -> Log.i(TAG, note) },
                )
                confidenceTask = confidence
                confidence.start()
                // 启动时不再弹提示：文本处理的状态只记日志
                val state = when {
                    !m4Client.configured() -> "未配置 MiniMax 密钥：只显示识别结果"
                    !m4Client.online() -> "未联网：只显示识别结果，不做文本处理"
                    else -> "文本处理就绪（" + m4Client.modelName() + "），词库 " + terms.size() +
                        " 条，违禁词 " + banned.size() + " 条"
                }
                Log.i(TAG, state)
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

        /** 播放中多久看一眼网络。 */
        const val NETWORK_CHECK_MS = 2000L

        /** 等上一轮的分发线程退出，最多等这么久。 */
        const val JOIN_MS = 3_000L

    }
}

