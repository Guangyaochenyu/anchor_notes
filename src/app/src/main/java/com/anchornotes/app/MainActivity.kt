package com.anchornotes.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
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
import android.view.Surface
import android.graphics.SurfaceTexture
import android.view.TextureView
import android.view.View
import org.json.JSONObject
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt

/** 测试用的视频：放在测试包里，应用包不再内置视频。 */
internal const val VIDEO_ASSET = "a.mp4"

/** 要播的视频链接记在哪。 */
internal const val KEY_VIDEO_LINK = "video_link"

/** 上次用的播放速度。 */
internal const val KEY_SPEED = "playback_speed"

/** 送去问模型的笔记正文，最多这么多字：再多模型也读不完，还慢。 */
internal const val ASK_CONTEXT_CHARS = 6000

/** 课件画面上的文字最多带多少条进校对请求：太多会淹没提示词。 */
internal const val SCENE_REF_LIMIT = 30

/** 自动识别画面的间隔：隔这么久抓一帧做 OCR。 */
internal const val AUTO_OCR_INTERVAL_MS = 15_000L

/** 挑本机视频文件时用的请求号。 */
private const val REQ_LOCAL_FILE = 4321

/** 拍照用的请求号。 */
private const val REQ_SCAN_PHOTO = 4322

/** 挑同步包文件时用的请求号。 */
private const val REQ_SYNC_PACKAGE = 4323

/** 导出课库时挑保存位置的请求号。 */
private const val REQ_VAULT_EXPORT = 4324

/** WebDAV 同步的服务器配置：只存在这台设备上。 */
private const val KEY_WEBDAV_URL = "webdav_url"
private const val KEY_WEBDAV_USER = "webdav_user"
private const val KEY_WEBDAV_PASS = "webdav_pass"

/** 一次渲染出来的两份内容：上面带对比标注的、下面只留修改后文字的。 */
internal class Rendered(val marked: CharSequence, val plain: CharSequence)

class MainActivity : Activity() {

    private lateinit var rootLayout: VideoColumnLayout
    private lateinit var videoView: TextureView
    /** 视频那一块：播放器加上盖在上面的链接和进度。 */
    private lateinit var videoBox: FrameLayout
    /** 没下好时盖在视频上的那块。 */
    private lateinit var videoPanel: View
    /** 视频标题。 */
    private lateinit var videoTitle: TextView
    /** 下载状态。 */
    private lateinit var videoStatus: TextView
    /** 右上角那个链接：点了去 B 站，长按换链接。 */
    private lateinit var videoBadge: TextView
    private lateinit var videoBar: View
    private lateinit var videoBarText: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var statusPanel: StatusPanelView
    private lateinit var box: TextView
    private lateinit var modelNameView: TextView
    private lateinit var synthBox: TextView

    /** 课堂笔记那页：Markdown 排版后的网页，表格是真表格。 */
    private lateinit var noteWeb: WebView

    /** 笔记进度曲线：视频进度条下面那条。 */
    private lateinit var noteCurve: NoteCurveView

    /** 课堂素材的时间线：每段内容来自视频的哪一刻。 */
    private val timeline = NoteTimeline()

    /** 笔记区的标题行：显示笔记的更新状态。 */
    private lateinit var noteHeader: TextView

    /** 复习按钮：开始或停下片段回放。 */
    private lateinit var replayButton: TextView

    /** 重听按钮：只反复播这一段。 */
    private lateinit var repeatButton: TextView

    /** 书签按钮：记下此刻，或翻出以前记过的。 */
    private lateinit var markButton: TextView

    /** 自测按钮：从笔记抽问答卡，答错能跳回那一刻。 */
    private lateinit var quizButton: TextView

    /** 这一轮自测的卡片。 */
    private var quizCards: List<QuizCards.Card> = emptyList()

    /** 自测答到第几题。 */
    private var quizIndex = 0

    /** 这一轮自测的作答：卡号对作答。 */
    private val quizAnswers = HashMap<String, String>()

    /** 认出过的画面：一帧一次，攒起来能归并成一页一页。 */
    private val slideFrames = java.util.Collections.synchronizedList(ArrayList<SlidePages.Frame>())

    /** 自测卡片的状态：每张卡记得多牢、下次什么时候该复习。 */
    private var quizState = QuizState.Cards()

    /** 译按钮：把这节课的笔记翻成另一种语言。 */
    private lateinit var translateButton: TextView

    /** 扫按钮：拍黑板、拍幻灯片，认出来的字变成笔记。 */
    private lateinit var scanButton: TextView

    /** 问按钮：把这节课的笔记拿去问模型。 */
    private lateinit var askButton: TextView

    /** 结构按钮：把这节课的几种整理放在一起选。 */
    private lateinit var structureButton: TextView

    /** 章节按钮：按时间把笔记分成几章。 */
    private lateinit var chapterButton: TextView

    /** 导出按钮：把笔记存成文件并分享。 */
    private lateinit var exportButton: TextView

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

    /** 笔记页上现在摆的是排版示例（还没开始听课）。 */
    private var noteShowsSample = false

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
    private val ocrEngine by lazy { OcrEngine.shared(this) }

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
    private var prepareStarted = false
    private var prepared = false
    private var isPlaying = false
    private var pendingPlay = false
    private var completed = false
    private var durationMs = 0

    /** 播放速度：0.5x 到 4x。记着，下次接着用。 */
    private var playbackSpeed = PlaybackSpeed.DEFAULT

    /** 倍速按钮：点一下变快，长按变慢。 */
    private lateinit var speedButton: android.widget.TextView

    /** 视频当前播放位置（毫秒）。主线程每 0.1 秒更新一次，转写线程按它控制节奏。 */
    @Volatile
    private var playbackMs = 0L
    private var userDragging = false
    private var transcribers: List<VideoTranscriber> = emptyList()
    private var videoThread: Thread? = null

    /** 视频文件：B 站下载下来的。 */
    private var videoFile: File? = null

    /** 视频的信息：标题、时长。 */
    private var videoInfo: BilibiliVideo.Video? = null

    /** 要播的视频链接。随时能换。 */
    private var videoLink = BilibiliVideo.DEFAULT_LINK

    /** 本机视频：从手机里挑过来的，已经复制进自己的目录了。 */
    private var localVideo: File? = null

    /** 本机音频：导入进来的音频，转写读的就是它。 */
    private var audioFile: File? = null

    /** 扫描页：拍下来的板书、幻灯片，一页一张。 */
    private val scanPages = ArrayList<ScanPages.Page>()

    /** 扫描页的照片：跟 scanPages 挨着，顺序一样。 */
    private val scanImages = ArrayList<File>()

    /** 播客播放器：放合成好的音频。 */
    private var podcastPlayer: MediaPlayer? = null

    /** 正在拍的那张照片：拍完才知道写到哪儿了。 */
    private var pendingScanFile: File? = null

    /** 专注模式：现在的版面和笔记区露哪几块。 */
    private var focusState: FocusMode.State = FocusMode.initialState()

    /** 专注模式改过的版面参数：退出来时要还原。 */
    private var focusBoxParams: LinearLayout.LayoutParams? = null
    private var focusAreaParams: LinearLayout.LayoutParams? = null

    /** 导入进来的文档（PDF、幻灯片、图片）：认出来的字就是这节课的笔记。 */
    private var importedPages: List<String> = emptyList()

    // ---------- 复习 ----------
    /** 复习要播的片段：笔记覆盖了视频的哪几段。 */
    private var replaySegments: List<NoteReplays.Segment> = emptyList()

    /** 现在在第几段。 */
    private var replayIndex = -1

    /** 复习模式开着吗。 */
    private var replaying = false

    /** 循环重听：只反复播这一段，不往下走。 */
    private var loopMode = false

    /** 复习状态：上次看到哪、打了哪些书签。 */
    private var reviewState = ReviewState.State()

    /** 笔记一共分成几段：按钮上要显示「第几段/共几段」。 */
    private var segmentCount = 0

    /** 现在这份笔记分成的片段：复习、重听都按它走。 */
    private var noteSegments: List<NoteReplays.Segment> = emptyList()

    /** 笔记页标题行现在显示的状态。 */
    private var noteStatusText = ""

    /** 上一次高亮到哪一秒：不到一秒不重复刷。 */
    private var highlightAt = -1L

    /** 文字区现在显示第几页。 */
    private var currentPage = 0

    /** 正在下载。 */
    @Volatile
    private var downloading = false

    /** 下载线程。 */
    private var downloadThread: Thread? = null

    /** 这个视频多大。 */
    private var videoSize = 0L

    /** 正在边下边播的视频文件名：还没下完，播放器走本机服务器。 */
    private var streamingName: String? = null

    /** 分享过来的视频：解析完直接开始下、开始播。 */
    @Volatile
    private var autoStart = false

    /** 查到的播放地址：省得再查一遍。 */
    private var videoStream: BilibiliVideo.Stream? = null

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
        videoBox = findViewById(R.id.video_box)
        videoPanel = findViewById(R.id.video_panel)
        videoTitle = findViewById(R.id.video_title)
        videoStatus = findViewById(R.id.video_status)
        videoBadge = findViewById(R.id.video_badge)
        speedButton = findViewById(R.id.speed_button)
        videoBar = findViewById(R.id.video_bar)
        videoBarText = findViewById(R.id.video_bar_text)
        seekBar = findViewById(R.id.video_seek)
        statusPanel = findViewById(R.id.status_panel)
        box = findViewById(R.id.transcript)
        modelNameView = findViewById(R.id.model_name)
        synthBox = findViewById(R.id.synth_result)
        noteWeb = findViewById(R.id.note_web)
        noteCurve = findViewById(R.id.note_curve)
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
        // 笔记页右上角：复习（只播有笔记的片段）、重听、书签、导出
        replayButton = findViewById(R.id.note_replay)
        repeatButton = findViewById(R.id.note_repeat)
        markButton = findViewById(R.id.note_marks)
        chapterButton = findViewById(R.id.note_chapters)
        structureButton = findViewById(R.id.note_structure)
        askButton = findViewById(R.id.note_ask)
        translateButton = findViewById(R.id.note_translate)
        scanButton = findViewById(R.id.note_scan)
        quizButton = findViewById(R.id.note_quiz)
        exportButton = findViewById(R.id.note_export)
        replayButton.setOnClickListener {
            if (replaying) stopReplay() else startReplay()
        }
        repeatButton.setOnClickListener { toggleRepeat() }
        markButton.setOnClickListener { showMarks() }
        chapterButton.setOnClickListener { showChapters() }
        structureButton.setOnClickListener { showStructure() }
        askButton.setOnClickListener { askQuestion() }
        translateButton.setOnClickListener { askTranslate() }
        scanButton.setOnClickListener { showScans() }
        quizButton.setOnClickListener { startQuiz() }
        exportButton.setOnClickListener { exportNote() }
        showPage(0)

        // 只读文本框：内容可以滚动查看，但点它不会弹输入法
        box.movementMethod = ScrollingMovementMethod()
        synthBox.movementMethod = ScrollingMovementMethod()
        // 图片服务器：截下来的板书存在这里，笔记里写个地址就能显示
        val imageDir = ImageServer.defaultDir(this)
        imageServer = ImageServer(imageDir, videoDir())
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
            onNote = { markdown -> mainHandler.post { renderNote(markdown); saveNote(markdown) } },
            onStatus = { status -> mainHandler.post { setNoteStatus(status) } },
            timeline = timeline,
            onDensity = { density -> mainHandler.post { noteCurve.setDensity(density) } },
            shots = { imageServer.shots() },
        )
        // 一开 app 先摆一份全格式示例，用来检验各种排版。
        // 只是显示用，不进笔记：它不是课堂内容，不能当成已有笔记送进模型。
        val sample = loadSampleNote()
        if (sample.isNotBlank()) {
            renderNote(sample)
            noteShowsSample = true
        }
        // 点标题随时能再看一遍示例
        noteHeader.setOnClickListener { showSampleNote() }
        setNoteStatus("")
        noteTask.start()
        // 画面每隔一会儿自动识别一次，不用手动点
        mainHandler.postDelayed(autoOcrTask, AUTO_OCR_INTERVAL_MS)
        subtitleService.start()

        rootLayout.videoView = videoBox
        rootLayout.fillView = findViewById(R.id.transcript_area)
        setupVideo()
        // 冷启动就是从分享过来的：这里接住
        handleSharedText(intent)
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

    /** 应用已经在前台时又收到一次分享：走这里。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSharedText(intent)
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
        // 定时回调逐个撤：不能一把全撤——引擎加载完的通知也在这个队列里，
        // 撤了就没人去释放那份模型，原生内存就漏了
        mainHandler.removeCallbacks(progressUpdater)
        mainHandler.removeCallbacks(networkWatcher)
        mainHandler.removeCallbacks(captureWatchdog)
        // WebView 不销毁就占着原生内存：开一次课一个，跑几十次就撑爆
        try {
            if (::noteWeb.isInitialized) {
                noteWeb.stopLoading()
                noteWeb.loadUrl("about:blank")
                noteWeb.destroy()
            }
        } catch (_: Throwable) {
        }
        try {
            if (::ocrWeb.isInitialized) {
                ocrWeb.stopLoading()
                ocrWeb.loadUrl("about:blank")
                ocrWeb.destroy()
            }
        } catch (_: Throwable) {
        }
        subtitleService.stop()
        // 图片服务器要停：不停就占着一个端口，跑久了端口就不够用了
        try {
            if (::imageServer.isInitialized) imageServer.stop()
        } catch (_: Throwable) {
        }
        try {
            player.setSurface(null)
        } catch (_: Throwable) {
        }
        try {
            player.release()
        } catch (_: Throwable) {
        }
        downloadThread = null
        VideoLoader.removeProgressWatcher(progressWatcher)
        if (VideoLoader.callback === loaderCallback) VideoLoader.callback = null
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
        currentPage = index
        // 专注模式里只留笔记那一页：来回切页签会把分屏弄乱
        if (focusState.on && focusState.layout != FocusMode.Layout.普通) {
            val note = pages.indexOfFirst { it.id == R.id.page_note }
            if (note >= 0) {
                for (page in pages) page.visibility = View.GONE
                pages[note].visibility = View.VISIBLE
                return
            }
        }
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
                    val url = imageServer.save(crop.bitmap, "board", crop.text)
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
                    // 板书和画面上的字也记一笔：笔记里若写了它们，能对上时间
                    val stampMs = playbackMs
                    for (line in result.lines) {
                        timeline.recordOcr(line.text, stampMs, line.board)
                    }
                    // 画面内容：一次识别算一帧，一页 PPT 的几行要合成一帧，
                    // 拆成几行会让这一页被切成好几页
                    val boardText = result.lines.filter { it.board }.joinToString(" ") { it.text }
                    val sceneText = result.lines.filter { !it.board }.joinToString(" ") { it.text }
                    if (boardText.isNotBlank()) {
                        slideFrames.add(SlidePages.Frame(stampMs, boardText, true))
                    }
                    if (sceneText.isNotBlank()) {
                        slideFrames.add(SlidePages.Frame(stampMs, sceneText, false))
                    }
                    for (url in imageUrls) {
                        timeline.recordImage(url, stampMs)
                    }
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

    /**
     * 播放器搭好，视频从 B 站来。
     *
     * 应用包里不再带视频：这里只放一个链接，
     * 点了才去下载，下载好了才接上播放器。
     */
    private fun setupVideo() {
        // 先按常见的比例顶着：真视频下好了再按它自己的比例改
        rootLayout.videoAspect = DEFAULT_ASPECT
        player = MediaPlayer()
        player.setOnPreparedListener { onPlayerPrepared(it) }
        player.setOnCompletionListener { onPlaybackCompleted() }
        player.setOnErrorListener { _, what, extra ->
            Log.w(TAG, "MediaPlayer 错误 what=" + what + " extra=" + extra)
            true
        }
        // 用 TextureView 而不是 SurfaceView：它就在这一层画面里，
        // 上面的浮层（标题、进度条）才盖得住它，不会被它挡住。
        videoView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                try {
                    player.setSurface(Surface(surface))
                } catch (t: Throwable) {
                    // 页面已经收走了，播放器可能放掉了
                    Log.w(TAG, "接播放器失败：" + t.message)
                    return
                }
                preparePlayer()
            }

            override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {}

            override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                try {
                    player.setSurface(null)
                } catch (_: Throwable) {
                }
                return true
            }

            override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
        }
        videoView.setOnClickListener { onVideoTapped() }
        videoPanel.setOnClickListener { onVideoTapped() }
        seekBar.setOnSeekBarChangeListener(seekListener)
        // 要播哪个视频：上次选的记着
        videoLink = prefs().getString(KEY_VIDEO_LINK, BilibiliVideo.DEFAULT_LINK)
            ?: BilibiliVideo.DEFAULT_LINK
        // 上次用的是本机视频：文件还在就接着用
        if (VideoKinds.kindOf(videoLink) == VideoKinds.Kind.本地文件) {
            val restored = File(videoLink)
            if (restored.exists() && restored.length() > 0L) localVideo = restored
        }
        videoBadge.text = shortLink(videoLink)
        // 这个视频以前听过：把存的笔记拿回来
        loadSavedNote()
        // 上次复习到哪、打过什么书签
        loadReviewState()
        videoBadge.setOnClickListener { openLinkInBrowser() }
        videoBadge.setOnLongClickListener { askForLink(); true }
        // 倍速：点一下变快，长按变慢；上次的速度记着
        playbackSpeed = SpeedMemory.load(prefs().getString(KEY_SPEED, null))
        updateSpeedLabel()
        speedButton.setOnClickListener { applySpeed(PlaybackSpeed.next(playbackSpeed)) }
        speedButton.setOnLongClickListener { applySpeed(PlaybackSpeed.prev(playbackSpeed)); true }
        // 下载那边有事时通知这边
        VideoLoader.callback = loaderCallback
        VideoLoader.addProgressWatcher(progressWatcher)
        // 之前下的还在下吗？页面被系统重建过就接着来
        val loading = VideoLoader.currentName()
        if (loading != null) {
            streamingName = loading
            val info = VideoLoader.video
            if (info != null) {
                videoInfo = info
                videoTitle.text = info.title
            }
            showPanel("正在下载…")
            preparePlayer()
            return
        }
        // 缓存里有的直接用；没有就先查一下这个视频
        val cached = cachedVideo()
        if (cached != null) {
            onVideoReady(cached)
        } else {
            showPanel("正在查视频信息…")
            Thread { resolveVideo() }.apply {
                isDaemon = true
                name = "video-resolve"
                start()
            }
        }
    }

    /** 点视频：没下过就下，下着就能播。 */
    private fun onVideoTapped() {
        if (prepared) {
            togglePlayback()
            return
        }
        if (videoFile != null) {
            preparePlayer()
            return
        }
        if (downloading) {
            // 正在下：准备好了就播
            pendingPlay = true
            showPanel("正在下载，好了就播")
            return
        }
        startDownload()
    }

    /**
     * 接住别的应用分享过来的文字：从里面挑出 B 站链接。
     *
     * B 站的分享菜单里选「锚点笔记」就会走到这里。
     */
    private fun handleSharedText(intent: Intent?) {
        if (intent == null) return
        if (intent.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val link = BilibiliVideo.linkOf(text)
        if (link.isEmpty()) {
            toast("分享里没找到链接")
            return
        }
        if (link.contains("b23.tv", true) || BilibiliVideo.bvidOf(link).isEmpty()) {
            // 短链：先跟一次跳转拿到真的地址
            showPanel("正在打开分享的链接…")
            Thread {
                val real = BilibiliVideo.resolveShortLink(link)
                mainHandler.post {
                    if (isDestroyed) return@post
                    applySharedLink(if (real.isEmpty()) link else real)
                }
            }.apply {
                isDaemon = true
                name = "share-resolve"
                start()
            }
            return
        }
        applySharedLink(link)
    }

    /** 用分享来的链接换视频，然后直接开始下、直接开始播。 */
    private fun applySharedLink(link: String) {
        if (link.isEmpty() || isDestroyed) return
        setVideoLink(link)
        videoBadge.text = shortLink(videoLink)
        toast("已接住分享的链接")
        autoStart = true
        restartVideo()
    }

    /** 查视频信息：标题、时长、多大。 */
    private fun resolveVideo() {
        // 本机视频不用查：文件就在手里
        val local = localVideo
        if (local != null && local.exists() && local.length() > 0L) return
        val link = videoLink
        val video = BilibiliVideo.resolve(link)
        // 查的工夫里链接可能已经换了：这个结果不要了
        if (link != videoLink) return
        if (video == null) {
            mainHandler.post {
                if (link != videoLink) return@post
                showPanel("这个链接认不出来，或者网络不通", error = true)
            }
            return
        }
        mainHandler.post {
            if (link != videoLink) return@post
            videoInfo = video
            videoTitle.text = video.title
            if (autoStart) {
                // 分享过来的：直接开始下、直接开始播
                autoStart = false
                startDownload()
                return@post
            }
            showPanel("点视频下载并播放（" + formatClock(video.durationSec) + "）")
        }
        val stream = BilibiliVideo.stream(video)
        mainHandler.post {
            if (link != videoLink) return@post
            videoStream = stream
            videoSize = stream?.sizeBytes ?: 0L
            if (autoStart) return@post
            val size = if (videoSize > 0L) "，" + formatSize(videoSize) else ""
            showPanel("点视频下载并播放（" + formatClock(video.durationSec) + size + "）")
        }
    }

    /**
     * 下载：拿到地址，存到本地。
     *
     * 下着就能播：文件刚摆出来就让播放器接上本机服务器，
     * 服务器那边下多少给多少，播放那边就播多少。
     */
    private fun startDownload() {
        if (downloading) return
        downloading = true
        showPanel("正在准备…")
        val link = videoLink
        val thread = Thread {
            val video = videoInfo ?: BilibiliVideo.resolve(link)
            if (video == null) {
                mainHandler.post {
                    downloading = false
                    showPanel("查不到这个视频，检查一下链接", error = true)
                }
                return@Thread
            }
            val stream = videoStream ?: BilibiliVideo.stream(video)
            if (link != videoLink) return@Thread
            if (stream == null) {
                mainHandler.post {
                    downloading = false
                    showPanel("拿不到播放地址，过一会儿再试", error = true)
                }
                return@Thread
            }
            val ok = VideoLoader.start(video, stream, videoDir())
            mainHandler.post {
                downloading = false
                if (!ok) {
                    showPanel("这个链接不是 B 站视频，换一个试试", error = true)
                    return@post
                }
                videoInfo = video
                videoSize = stream.sizeBytes
                streamingName = VideoLoader.name
                showPanel("开始下载…")
                // 用户点了就是要看：接上播放器，放好了自己开播
                pendingPlay = true
                // 不等下完：立刻接上播放器
                preparePlayer()
            }
        }.apply {
            isDaemon = true
            name = "video-download"
        }
        downloadThread = thread
        thread.start()
    }

    /** 下载进度：下载那边在后台线程报过来，这里切回主线程再显示。 */
    private val progressWatcher: (Long, Long) -> Unit = { done, total ->
        mainHandler.post {
            if (isDestroyed) return@post
            val text = if (total <= 0L) {
                "已下载 " + formatSize(done)
            } else {
                val percent = (done * 100 / total).toInt()
                "下载中 " + percent + "%（" + formatSize(done) + " / " + formatSize(total) + "）"
            }
            if (isPlaying) {
                // 已经在播了：进度压到底部那一条，别挡住画面
                showBar(text)
            } else {
                showPanel(text)
            }
        }
    }

    /** 下载那边告诉这边的：下完了、下失败了。 */
    private val loaderCallback = object : VideoLoader.Callback {
        override fun onProgress(done: Long, total: Long) {
            // 进度由 watcher 管
        }

        override fun onReady(file: File) {
            mainHandler.post {
                if (isDestroyed) return@post
                onVideoReady(file)
            }
        }

        override fun onFailed(message: String) {
            mainHandler.post {
                if (isDestroyed) return@post
                streamingName = null
                showPanel(message, error = true)
            }
        }
    }

    /** 视频好了：比例按真的改，面板收起来。 */
    private fun onVideoReady(file: File) {
        videoFile = file
        videoPanel.visibility = View.GONE
        videoBar.visibility = View.GONE
        // 下完了才知道真实的比例，这时再改
        rootLayout.videoAspect = readVideoAspect(file)
        rootLayout.requestLayout()
        if (!prepareStarted) preparePlayer()
    }

    /**
     * 播放器准备。
     *
     * 有下好的文件就读文件；还在下就走本机服务器，
     * 服务器下多少给多少，播放器收到多少播多少。
     */
    private fun preparePlayer() {
        if (prepareStarted) return
        val file = videoFile
        val name = streamingName
        if (file == null && name == null) return
        prepareStarted = true
        try {
            if (file != null && file.exists() && file.length() > 0L) {
                player.setDataSource(file.absolutePath)
            } else {
                // 边下边播：走本机小服务器
                player.setDataSource(imageServer.videoUrlOf(name!!))
            }
            player.prepareAsync()
        } catch (t: Throwable) {
            Log.e(TAG, "视频打开失败：" + t.message)
            toast("视频打开失败")
        }
    }

    /**
     * 转写用的视频源。
     *
     * 下完了就读本地文件（seek 快）；还在下就走本机服务器，边下边读。
     */
    private fun videoSourceForTranscription(): VideoSource {
        // 导入进来的音频：转写读它
        val audio = audioFile
        if (audio != null && audio.exists() && audio.length() > 0L) {
            return VideoSource(this, audio, null)
        }
        val file = videoFile
        if (file != null && file.exists() && file.length() > 0L) {
            return VideoSource(this, file, null)
        }
        val name = streamingName
        if (name != null) {
            return VideoSource(this, null, null, imageServer.videoUrlOf(name)) {
                VideoLoader.isGrowing()
            }
        }
        return VideoSource(this, file, null)
    }

    /** 视频那一块上盖着的那层：标题和状态。 */
    private fun showPanel(text: String, error: Boolean = false) {
        videoStatus.text = text
        videoStatus.setTextColor(if (error) Color.parseColor("#D32F2F") else Color.parseColor("#5F6368"))
        videoPanel.visibility = View.VISIBLE
        videoBar.visibility = View.GONE
    }

    /** 播放时贴在底部的那一条：下载进度，不挡画面。 */
    private fun showBar(text: String) {
        videoBarText.text = text
        videoBar.visibility = View.VISIBLE
        videoPanel.visibility = View.GONE
    }

    /** 缓存里下过的视频：下过就不用再下。 */
    private fun cachedVideo(): File? {
        // 本机视频自己就是文件：先看它
        val local = localVideo
        if (local != null && local.exists() && local.length() > 0L) return local
        val name = cacheName(videoLink)
        if (name.isEmpty()) return null
        val file = File(videoDir(), name)
        return if (file.exists() && file.length() > 0L) file else null
    }

    /** 缓存文件的名字：按视频和清晰度分。 */
    private fun cacheName(link: String): String = BilibiliVideo.cacheNameOf(link)

    /** 视频存在哪儿。 */
    private fun videoDir(): File = File(filesDir, "videos")

    /** 链接写成什么样：只留 BV 号那一段。 */
    private fun shortLink(link: String): String {
        val local = localVideo
        if (local != null && link == local.absolutePath) return local.name
        val bvid = BilibiliVideo.bvidOf(link)
        return if (bvid.isEmpty()) link else "bilibili.com/video/" + bvid
    }

    /** 在浏览器里打开这个视频。 */
    private fun openLinkInBrowser() {
        val link = videoLink
        if (!link.startsWith("http")) {
            askForLink()
            return
        }
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link)))
        } catch (t: Throwable) {
            toast("打不开浏览器")
        }
    }

    /**
     * 换一个视频：贴链接、贴路径，或者从手机里挑一个文件。
     */
    private fun askForLink() {
        val input = EditText(this)
        input.setText(videoLink)
        input.setSingleLine(true)
        AlertDialog.Builder(this)
            .setTitle("换一个来源")
            .setMessage("贴 B 站链接或者 BV 号；也可以贴本机文件的路径（视频、音频、PDF、幻灯片）")
            .setView(input)
            .setPositiveButton("换") { _, _ ->
                val raw = input.text.toString().trim()
                if (raw.isEmpty()) return@setPositiveButton
                applyVideoInput(raw)
            }
            .setNeutralButton("选文件") { _, _ -> pickLocalFile() }
            .setNegativeButton("取消", null)
            .show()
    }

    /**
     * 用户给了一段东西：先认出来源，再决定怎么办。
     *
     * B 站走原来的路；本机文件复制进来直接播；
     * 认得出来但这版做不了的（比如 YouTube），说清楚为什么，不装懂。
     *
     * 返回一个词，给测试看走了哪条路：bili / local / youtube / unknown。
     */
    internal fun applyVideoInput(raw: String): String {
        // 本机文件：先按扩展名认，视频之外还有音频、PDF、幻灯片
        val trimmed = raw.trim()
        val remote = trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)
        if (!remote && LocalImport.planOf(trimmed) != null) {
            importLocalFile(File(VideoKinds.localPathOf(trimmed)))
            return "local"
        }
        return when (VideoKinds.kindOf(raw)) {
            VideoKinds.Kind.B站 -> {
                localVideo = null
                setVideoLink(raw)
                restartVideo()
                "bili"
            }
            VideoKinds.Kind.YouTube -> {
                toast("这版还不支持 YouTube 链接：把视频存到手机，再用「选文件」导入")
                "youtube"
            }
            VideoKinds.Kind.本地文件 -> {
                importLocalFile(File(VideoKinds.localPathOf(raw)))
                "local"
            }
            VideoKinds.Kind.未知 -> {
                toast("认不出这个来源：只认 B 站链接和本机视频文件")
                "unknown"
            }
        }
    }

    /**
     * 从手机里挑一个文件：视频、音频、PDF、幻灯片都收。
     *
     * 一次挑齐：文件管理器按类型过滤，用户不用自己在里面翻。
     */
    private fun pickLocalFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        intent.putExtra(
            Intent.EXTRA_MIME_TYPES,
            arrayOf(
                "video/*",
                "audio/*",
                "application/pdf",
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "application/vnd.ms-powerpoint",
            )
        )
        try {
            startActivityForResult(intent, REQ_LOCAL_FILE)
        } catch (_: Throwable) {
            toast("打不开文件管理器")
        }
    }

    /** 挑完文件：把它复制进来。 */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SCAN_PHOTO) {
            onScanCaptured()
            return
        }
        if (requestCode == REQ_SYNC_PACKAGE) {
            val uri = data?.data ?: return
            importSyncUri(uri)
            return
        }
        if (requestCode == REQ_VAULT_EXPORT) {
            val uri = data?.data ?: return
            writeVaultZip(uri)
            return
        }
        if (requestCode != REQ_LOCAL_FILE) return
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        importLocalUri(uri)
    }

    /**
     * 导入本机文件：按类型分头处理。
     *
     * 视频照旧播；音频直接转写；PDF、幻灯片、图片走 OCR，认出多少写多少。
     */
    private fun importLocalFile(source: File) {
        val plan = LocalImport.planOf(source.name)
        if (plan == null) {
            toast("认不出这个文件")
            return
        }
        if (!source.isFile) {
            toast("找不到这个文件")
            return
        }
        copyThenUse(source, plan)
    }

    /** 复制进自己的目录，再按类型分头处理。 */
    private fun copyThenUse(source: File, plan: LocalImport.Plan) {
        showPanel("正在导入…")
        Thread {
            val target = importLocalNow(source)
            mainHandler.post {
                if (isDestroyed) return@post
                if (target == null) {
                    showPanel("这个文件导不进来", error = true)
                    return@post
                }
                useLocalFile(target, plan)
            }
        }.apply {
            isDaemon = true
            name = "local-import"
            start()
        }
    }

    /** 复制好的本机文件：视频播、音频转写、文档认字。 */
    private fun useLocalFile(target: File, plan: LocalImport.Plan) {
        when (plan.kind) {
            LocalImport.Kind.视频 -> useLocalVideo(target)
            LocalImport.Kind.音频 -> useLocalAudio(target)
            LocalImport.Kind.PDF,
            LocalImport.Kind.PPT,
            LocalImport.Kind.图片 -> importLocalDocument(target, plan)
            LocalImport.Kind.未知 -> toast("认不出这个文件")
        }
    }

    /**
     * 本机音频接上：记住它，然后开始转写。
     *
     * 音频没有画面，只有声音：转写出来的文字就是这节课的笔记。
     */
    private fun useLocalAudio(target: File) {
        localVideo = null
        audioFile = target
        setVideoLink(target.absolutePath)
        videoBadge.text = target.name
        videoTitle.text = target.name
        showPanel("音频：" + target.name)
        toast("已导入，正在转写…")
        startTranscription(0L)
    }

    /**
     * 导入文档：PDF、幻灯片、图片。
     *
     * 一页一页认字，认出来的就是这节课的笔记；
     * 认不出的页留个空页，页码不会错位。
     */
    private fun importLocalDocument(target: File, plan: LocalImport.Plan) {
        showPanel("正在认字…")
        Thread {
            val pages = ArrayList<Bitmap>()
            when (plan.kind) {
                LocalImport.Kind.PDF -> LocalFiles.renderPdf(target) { pages.add(it) }
                LocalImport.Kind.PPT -> pages.addAll(LocalFiles.slideImages(target))
                LocalImport.Kind.图片 -> {
                    val bitmap = LocalFiles.decodeImage(target)
                    if (bitmap != null) pages.add(bitmap)
                }
                else -> {
                }
            }
            val texts = ArrayList<String>()
            for (page in pages) {
                texts.add(recognizePage(page))
                page.recycle()
            }
            mainHandler.post {
                if (isDestroyed) return@post
                setVideoLink(target.absolutePath)
                videoBadge.text = target.name
                videoTitle.text = target.name
                applyImportedNote(target.name, texts)
            }
        }.apply {
            isDaemon = true
            name = "local-ocr"
            start()
        }
    }

    /** 一页图认成文字：认不出来就是空串。 */
    private fun recognizePage(page: Bitmap): String {
        return try {
            if (!ocrEngine.ensureLoaded()) return ""
            val result = ocrEngine.recognize(page)
            result.lines.joinToString("\n") { it.text }.trim()
        } catch (t: Throwable) {
            Log.w(TAG, "认字失败：" + t.message)
            ""
        }
    }

    /**
     * 扫描页：拍一张、删一张、导成 PDF 都在这儿。
     *
     * 对标 Notelec 的「拍照记板书」：把黑板和幻灯片一页页拍下来，
     * 认出来的字就是笔记，最后能导成一份 PDF 发出去。
     */
    private fun showScans() {
        if (scanPages.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("扫描板书")
                .setMessage("把黑板、幻灯片一页页拍下来，认出来的字会变成笔记，最后能导成 PDF。")
                .setPositiveButton("拍一张") { _, _ -> takeScanPhoto() }
                .setNegativeButton("知道了", null)
                .show()
            return
        }
        val labels = ArrayList<String>()
        for (page in ScanPages.order(scanPages)) {
            labels.add(ScanPages.pageLabel(page.index) + "　" + page.title)
        }
        AlertDialog.Builder(this)
            .setTitle("扫描页（" + scanPages.size + " 页）")
            .setItems(labels.toTypedArray()) { _, _ -> }
            .setPositiveButton("拍一张") { _, _ -> takeScanPhoto() }
            .setNeutralButton("导 PDF") { _, _ -> exportScans() }
            .setNegativeButton("关闭", null)
            .show()
    }

    /** 拍一张：照片先写进自己的目录，拍完再认字。 */
    private fun takeScanPhoto() {
        val dir = scanDir()
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "scan-" + System.currentTimeMillis() + ".jpg")
        val uri = Uri.Builder()
            .scheme("content")
            .authority("com.anchornotes.app.scans")
            .appendPath(file.name)
            .build()
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        intent.putExtra(MediaStore.EXTRA_OUTPUT, uri)
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        intent.clipData = android.content.ClipData.newRawUri("scan", uri)
        pendingScanFile = file
        try {
            startActivityForResult(intent, REQ_SCAN_PHOTO)
        } catch (_: Throwable) {
            pendingScanFile = null
            toast("这台设备上没有相机")
        }
    }

    /** 拍完了：认字，成为新的一页。 */
    private fun onScanCaptured() {
        val file = pendingScanFile
        pendingScanFile = null
        if (file == null || !file.exists() || file.length() <= 0L) {
            toast("没拍成")
            return
        }
        Thread {
            val bitmap = LocalFiles.decodeImage(file)
            val text = if (bitmap == null) {
                ""
            } else {
                val recognized = recognizePage(bitmap)
                bitmap.recycle()
                recognized
            }
            mainHandler.post {
                if (isDestroyed) return@post
                scanImages.add(file)
                scanPages.add(
                    ScanPages.Page(
                        scanPages.size + 1,
                        ScanPages.guessTitle(text),
                        text,
                        file.name,
                    )
                )
                toast("已扫第 " + scanPages.size + " 页")
            }
        }.apply {
            isDaemon = true
            name = "scan-ocr"
            start()
        }
    }

    /**
     * 塞一张扫描页进去：照片 + 认出来的字。
     *
     * 相机拍完走的是同一条路，这里是给测试用的那条。
     */
    internal fun addScanPage(image: File, text: String) {
        scanImages.add(image)
        scanPages.add(
            ScanPages.Page(
                scanPages.size + 1,
                ScanPages.guessTitle(text),
                text,
                image.name,
            )
        )
    }

    /** 扫描页的照片放在哪儿。 */
    private fun scanDir(): File = File(filesDir, "scans")

    /** 把扫描页导成 PDF：每页一张照片，照片底下写认出来的字。 */
    private fun exportScans() {
        if (scanPages.isEmpty()) {
            toast("还没扫")
            return
        }
        val dir = File(filesDir, "exports").apply { mkdirs() }
        val file = File(dir, exportFileName("扫描件", "pdf"))
        if (!exportScanPdf(file)) {
            toast("导出失败")
            return
        }
        toast("已导出 " + file.name)
        val send = Intent(Intent.ACTION_SEND)
        send.type = "text/plain"
        send.putExtra(Intent.EXTRA_SUBJECT, "扫描件")
        send.putExtra(Intent.EXTRA_TEXT, "扫描件已导出：" + file.name)
        startActivity(Intent.createChooser(send, getString(R.string.note_export)))
    }

    /**
     * 扫描页写成 PDF：一页一张图，图下写认出来的字。
     *
     * 照片按页自己的文件名找，不按顺序猜：删掉一页、重排一下也不会张冠李戴。
     */
    internal fun exportScanPdf(target: File): Boolean {
        if (scanPages.isEmpty()) return false
        return try {
            val doc = PdfDocument()
            val width = ScanPages.pdfPageWidth()
            val height = ScanPages.pdfPageHeight()
            val paint = Paint()
            paint.textSize = 16f
            val ordered = ScanPages.order(scanPages)
            for ((index, page) in ordered.withIndex()) {
                val info = PdfDocument.PageInfo.Builder(width, height, index + 1).create()
                val pdfPage = doc.startPage(info)
                val canvas = pdfPage.canvas
                canvas.drawColor(Color.WHITE)
                var y = 30f
                if (page.imageName.isNotEmpty()) {
                    val bitmap = LocalFiles.decodeImage(File(scanDir(), page.imageName))
                    if (bitmap != null) {
                        val scale = minOf(
                            (width - 40f) / bitmap.width.toFloat(),
                            (height * 0.65f) / bitmap.height.toFloat(),
                        )
                        val w = bitmap.width * scale
                        val h = bitmap.height * scale
                        canvas.drawBitmap(bitmap, null, RectF(20f, 30f, 20f + w, 30f + h), null)
                        bitmap.recycle()
                        y = 30f + h + 24f
                    }
                }
                for (line in page.text.split("\n")) {
                    if (y > height - 30f) break
                    canvas.drawText(line, 24f, y, paint)
                    y += 22f
                }
                doc.finishPage(pdfPage)
            }
            target.parentFile?.mkdirs()
            FileOutputStream(target).use { doc.writeTo(it) }
            doc.close()
            true
        } catch (t: Throwable) {
            Log.w(TAG, "扫描件导出失败：" + t.message)
            false
        }
    }

    /**
     * 专注模式：挑一种版面。
     *
     * 上下：视频在上、笔记在下；左右：视频在左、笔记在右；纯笔记：只留笔记。
     * 退出去就回到原来的页签。
     */
    private fun showFocusMenu() {
        val options = arrayOf("上下分屏", "左右分屏", "纯笔记", "退出专注")
        AlertDialog.Builder(this)
            .setTitle("专注模式")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> setFocusLayout(FocusMode.Layout.上下)
                    1 -> setFocusLayout(FocusMode.Layout.左右)
                    2 -> setFocusLayout(FocusMode.Layout.纯笔记)
                    else -> setFocusLayout(FocusMode.Layout.普通)
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 切一种版面：状态记下来，界面照着摆。 */
    internal fun setFocusLayout(layout: FocusMode.Layout) {
        focusState = FocusMode.State(
            on = layout != FocusMode.Layout.普通,
            layout = layout,
            blocks = focusState.blocks,
        )
        // 视图只能在主线程上动：别的线程调进来就转一手，免得踩 CalledFromWrongThread
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyFocusLayout(layout)
        } else {
            mainHandler.post { if (!isDestroyed) applyFocusLayout(layout) }
        }
    }

    /** 现在的专注版面：给界面用。 */
    internal fun focusLayout(): FocusMode.Layout = focusState.layout

    /** 专注模式摆界面：视频和笔记一屏，别的都收起来。 */
    private fun applyFocusLayout(layout: FocusMode.Layout) {
        val box = findViewById<View>(R.id.video_box)
        val area = findViewById<View>(R.id.transcript_area)
        val boxParams = box.layoutParams as? LinearLayout.LayoutParams
        val areaParams = area.layoutParams as? LinearLayout.LayoutParams
        if (focusBoxParams == null && boxParams != null) focusBoxParams = boxParams
        if (focusAreaParams == null && areaParams != null) focusAreaParams = areaParams
        when (layout) {
            FocusMode.Layout.左右 -> {
                rootLayout.orientation = LinearLayout.HORIZONTAL
                hideFocusExtras(true)
                if (boxParams != null) {
                    boxParams.width = 0
                    boxParams.height = LinearLayout.LayoutParams.MATCH_PARENT
                    boxParams.weight = 1f
                    box.layoutParams = boxParams
                }
                if (areaParams != null) {
                    areaParams.width = 0
                    areaParams.height = LinearLayout.LayoutParams.MATCH_PARENT
                    areaParams.weight = 1f
                    area.layoutParams = areaParams
                }
            }
            FocusMode.Layout.纯笔记 -> {
                rootLayout.orientation = LinearLayout.VERTICAL
                hideFocusExtras(false)
                restoreFocusSize()
                box.visibility = View.GONE
                area.visibility = View.VISIBLE
            }
            FocusMode.Layout.上下 -> {
                rootLayout.orientation = LinearLayout.VERTICAL
                hideFocusExtras(false)
                restoreFocusSize()
                box.visibility = View.VISIBLE
                area.visibility = View.VISIBLE
            }
            FocusMode.Layout.普通 -> {
                rootLayout.orientation = LinearLayout.VERTICAL
                hideFocusExtras(false)
                restoreFocusSize()
                box.visibility = View.VISIBLE
                area.visibility = View.VISIBLE
            }
        }
        // 专注的时候只留笔记那一页
        if (layout != FocusMode.Layout.普通) {
            for (page in pages) page.visibility = View.GONE
            val note = pages.indexOfFirst { it.id == R.id.page_note }
            if (note >= 0) pages[note].visibility = View.VISIBLE
        } else {
            showPage(currentPage)
        }
        rootLayout.requestLayout()
    }

    /** 左右分屏的时候，视频那一栏以外的东西都收起来。 */
    private fun hideFocusExtras(hidden: Boolean) {
        val ids = intArrayOf(R.id.top_spacer, R.id.video_seek, R.id.note_curve)
        for (id in ids) {
            val view = findViewById<View>(id) ?: continue
            view.visibility = if (hidden) View.GONE else View.VISIBLE
        }
    }

    /** 还原视频和文字区原来的大小。 */
    private fun restoreFocusSize() {
        val box = findViewById<View>(R.id.video_box)
        val area = findViewById<View>(R.id.transcript_area)
        focusBoxParams?.let { box.layoutParams = it }
        focusAreaParams?.let { area.layoutParams = it }
    }

    /**
     * 课库里存过的所有笔记：同步和搜索都要用。
     */
    internal fun libraryNotes(): List<SyncPackage.Entry> {
        val out = ArrayList<SyncPackage.Entry>()
        for (entry in NoteStore.list(this)) {
            if (entry.link.isBlank()) continue
            out.add(
                SyncPackage.Entry(
                    entry.link,
                    entry.title,
                    NoteStore.load(this, entry.link),
                    entry.updatedAt,
                )
            )
        }
        return out
    }

    /**
     * 同步课库：导出、导入。
     *
     * 现在还没有服务器，所以同步包是「自己带着走」的那一种：
     * 导出一段 JSON 发出去，换台手机导进来，课库就齐了。
     */
    private fun showSyncMenu() {
        AlertDialog.Builder(this)
            .setTitle("同步课库")
            .setItems(arrayOf("导出同步包", "导入同步包")) { _, which ->
                if (which == 0) exportSyncPackage() else pickSyncPackage()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 导出同步包：整个课库打成一段 JSON。 */
    internal fun exportSyncPackageText(): String {
        val entries = libraryNotes()
        if (entries.isEmpty()) return ""
        return SyncPackage.pack(entries, System.currentTimeMillis())
    }

    /** 导出同步包：存一份，也把内容发出去。 */
    private fun exportSyncPackage() {
        val text = exportSyncPackageText()
        if (text.isEmpty()) {
            toast("课库还是空的")
            return
        }
        val file = File(File(filesDir, "exports"), "课库同步-" + System.currentTimeMillis() + ".json")
        try {
            file.parentFile?.mkdirs()
            file.writeText(text)
        } catch (t: Throwable) {
            toast("导出失败：" + t.message)
            return
        }
        toast("已导出 " + file.name)
        val send = Intent(Intent.ACTION_SEND)
        send.type = "application/json"
        send.putExtra(Intent.EXTRA_SUBJECT, "课库同步包")
        send.putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, getString(R.string.note_export)))
    }

    /** 导入同步包：挑一个文件。 */
    private fun pickSyncPackage() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "*/*"
        intent.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
        try {
            startActivityForResult(intent, REQ_SYNC_PACKAGE)
        } catch (_: Throwable) {
            toast("打不开文件管理器")
        }
    }

    /** 同步包读进来了：比本地新的写进去。 */
    internal fun importSyncPackage(text: String): Int {
        val pack = SyncPackage.unpack(text) ?: return -1
        val local = libraryNotes()
        var n = 0
        for (entry in SyncPackage.toDownload(local, pack.entries)) {
            NoteStore.save(this, entry.link, entry.title, entry.markdown)
            n++
        }
        return n
    }

    /** 从系统给的 Uri 里把同步包读进来。 */
    private fun importSyncUri(uri: Uri) {
        Thread {
            val text = try {
                contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            } catch (_: Throwable) {
                ""
            }
            val n = importSyncPackage(text)
            mainHandler.post {
                if (isDestroyed) return@post
                if (n < 0) toast("这不是同步包") else toast("更新了 " + n + " 份笔记")
            }
        }.apply {
            isDaemon = true
            name = "sync-import"
            start()
        }
    }

    /**
     * AI 托管：到点了就自己干两件事——存一份快照，再把笔记整理一遍。
     *
     * 托管不是替用户做主：它只做「不会丢」和「省力气」这两件事，
     * 整理出来的东西单独存着，不动原来的笔记。
     */
    internal fun runAutoTidy(now: Long = System.currentTimeMillis()): Int {
        val text = noteTask.current()
        if (text.isBlank()) return 0
        val last = prefs().getLong(KEY_AUTO_TIDY_AT, 0L)
        if (!AutoTidy.shouldRun(last, now, AUTO_TIDY_INTERVAL_MIN)) return 0
        val stats = AutoTidy.NoteStats(
            textLength = text.length,
            segments = countStampLines(text),
            quizCards = quizState.list.size,
            dueCards = todayPlan().cards.size,
            minutesSinceTidy = ((now - last) / 60_000L).toInt(),
        )
        var done = 0
        for (step in AutoTidy.planFor(stats)) {
            when (step.action) {
                AutoTidy.Action.快照 -> {
                    saveAutoSnapshot(text, now)
                    done++
                }
                AutoTidy.Action.整理 -> {
                    saveAutoTidy(text, now)
                    done++
                }
                else -> {
                }
            }
        }
        prefs().edit().putLong(KEY_AUTO_TIDY_AT, now).apply()
        return done
    }

    /** 正文里带时间戳的段落有几段。 */
    private fun countStampLines(text: String): Int {
        var n = 0
        for (line in text.lines()) {
            if (line.contains("data-t0")) n++
        }
        return n
    }

    /** 托管的快照存到哪儿。 */
    private fun autoDir(name: String): File = File(filesDir, name).apply { mkdirs() }

    /** 存一份快照：手机崩了、App 被杀了，笔记还在。 */
    private fun saveAutoSnapshot(text: String, now: Long) {
        try {
            val file = File(autoDir("snapshots"), "note-" + now + ".md")
            file.writeText(text)
        } catch (_: Throwable) {
        }
    }

    /** 自动整理：分好的段落单独存一份，原笔记不动。 */
    private fun saveAutoTidy(text: String, now: Long) {
        try {
            val sections = AutoTidy.tidy(text)
            if (sections.isEmpty()) return
            val sb = StringBuilder()
            for (section in sections) {
                sb.append(section).append("\n\n")
            }
            File(autoDir("tidy"), "note-" + now + ".md").writeText(sb.toString())
        } catch (_: Throwable) {
        }
    }

    /** 托管的菜单：看状态，也能马上干一遍。 */
    private fun showAutoTidyMenu() {
        val last = prefs().getLong(KEY_AUTO_TIDY_AT, 0L)
        val text = noteTask.current()
        val status = if (text.isBlank()) {
            "还没有笔记，托管没什么可管的"
        } else {
            "上次托管：" + (if (last <= 0L) "还没跑过" else stampClock(last))
        }
        AlertDialog.Builder(this)
            .setTitle("AI 托管")
            .setMessage(status + "\n托管会定时存快照、整理笔记，原笔记不会被改。")
            .setPositiveButton("现在跑一遍") { _, _ ->
                val n = runAutoTidy()
                toast(if (n > 0) "托管干了 " + n + " 件事" else "现在没什么要干的")
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Audio Overview：把这节课的笔记写成一集播客。
     *
     * 对标 Notelec 的「AI 播客」：老师讲、学生听，两个人把这节课的重点过一遍。
     * 稿子先写出来，再交给系统语音合成器念，念完能直接播。
     */
    internal fun podcastScriptText(): String {
        val note = noteTask.current()
        if (note.isBlank()) return ""
        val title = videoTitle.text.toString().ifBlank { "这节课" }
        return PodcastScript.toPlainText(PodcastScript.scriptOf(note, title))
    }

    /** 生成播客：写稿、合成、开始播。 */
    private fun startPodcast() {
        val script = podcastScriptText()
        if (script.isBlank()) {
            toast("还没有笔记")
            return
        }
        showPanel("正在写稿…")
        Thread {
            val file = File(filesDir, "podcast.mp3")
            val ok = synthesizePodcast(script, file)
            mainHandler.post {
                if (isDestroyed) return@post
                if (!ok) {
                    showPanel("这台设备上没法合成语音", error = true)
                    return@post
                }
                playPodcast(file)
            }
        }.apply {
            isDaemon = true
            name = "podcast"
            start()
        }
    }

    /**
     * 把稿子合成一段音频。
     *
     * 用系统的语音合成器：不用自己接服务，离线也能念。
     * 没装语音引擎的设备上会失败，这时老老实实说一声，不假装成功。
     */
    private fun synthesizePodcast(text: String, target: File): Boolean {
        var tts: TextToSpeech? = null
        val ready = CountDownLatch(1)
        try {
            val engine = TextToSpeech(this) { status ->
                ready.countDown()
                if (status != TextToSpeech.SUCCESS) {
                    Log.w(TAG, "语音合成器没起来")
                }
            }
            tts = engine
            ready.await(10L, TimeUnit.SECONDS)
            val bundle = Bundle()
            bundle.putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, "podcast")
            val code = engine.synthesizeToFile(text, bundle, target, "podcast")
            return code == TextToSpeech.SUCCESS && target.exists() && target.length() > 0L
        } catch (t: Throwable) {
            Log.w(TAG, "播客合成失败：" + t.message)
            return false
        } finally {
            try {
                tts?.shutdown()
            } catch (_: Throwable) {
            }
        }
    }

    /** 播客开播。 */
    private fun playPodcast(file: File) {
        try {
            if (podcastPlayer != null) {
                podcastPlayer?.release()
                podcastPlayer = null
            }
            val mp = MediaPlayer()
            podcastPlayer = mp
            mp.setDataSource(file.absolutePath)
            mp.setOnPreparedListener { it.start() }
            mp.setOnCompletionListener {
                showPanel("播客放完了")
            }
            mp.prepareAsync()
            showPanel("正在播播客")
        } catch (t: Throwable) {
            Log.w(TAG, "播客播放失败：" + t.message)
            showPanel("播客放不出来", error = true)
        }
    }

    /**
     * 课库：所有笔记摆在一起，跨课搜。
     *
     * 对标 Notelec 的「知识库」：不用一节课一节课点开，
     * 直接搜「Transformer」，哪节课讲过就跳哪节课。
     */
    private fun showLibrary() {
        val input = EditText(this)
        input.hint = "找哪节课讲的"
        input.setSingleLine(true)
        AlertDialog.Builder(this)
            .setTitle("课库搜索")
            .setView(input)
            .setPositiveButton("找") { _, _ -> searchLibrary(input.text.toString()) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 跨课搜索：命中的按得分排。 */
    internal fun searchLibraryHits(query: String): List<LibraryIndex.Hit> {
        val notes = ArrayList<LibraryIndex.Note>()
        for (entry in libraryNotes()) {
            notes.add(LibraryIndex.Note(entry.link, entry.title, entry.markdown, entry.updatedAt))
        }
        return LibraryIndex.search(LibraryIndex.build(notes), query, 20)
    }

    /** 搜索结果摆出来：点一下跳到那节课。 */
    private fun searchLibrary(query: String) {
        val hits = searchLibraryHits(query)
        if (hits.isEmpty()) {
            toast("没找到")
            return
        }
        val labels = hits.map { it.title + "　" + it.snippet }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("找到 " + hits.size + " 条")
            .setItems(labels) { _, which -> openLibraryNote(hits[which].link) }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /** 打开搜索结果里的那节课：切链接、恢复笔记、翻到笔记页。 */
    private fun openLibraryNote(link: String) {
        if (link.isBlank()) return
        setVideoLink(link)
        loadSavedNote()
        val note = pages.indexOfFirst { it.id == R.id.page_note }
        if (note >= 0) showPage(note)
    }

    /**
     * 口语书面化：把口语稿改成读得下去的书面语。
     *
     * 原文先备份再改：改坏了还能找回来。
     */
    private fun showPolishMenu() {
        val raw = noteTask.current()
        if (raw.isBlank()) {
            toast("还没有笔记")
            return
        }
        val stats = SpokenPolish.analyze(raw)
        val message = if (stats.summary() == "没改出东西来") {
            "这节课的笔记已经很规整了，没什么好改的。"
        } else {
            stats.summary() + "。\n\n改写前会先把原文备份到 backup/，改坏了还能找回来。"
        }
        AlertDialog.Builder(this)
            .setTitle("口语书面化")
            .setMessage(message)
            .setPositiveButton("改写") { _, _ -> applyPolish() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 现在的笔记书面化之后是什么样：给界面用。 */
    internal fun polishPreview(): String {
        val raw = noteTask.current()
        if (raw.isBlank()) return ""
        return SpokenPolish.polish(raw)
    }

    /**
     * 真的改写：先备份，再落到笔记里。改成了返回 true。
     */
    internal fun applyPolish(): Boolean {
        val raw = noteTask.current()
        if (raw.isBlank()) return false
        val polished = SpokenPolish.polish(raw)
        if (polished == raw) {
            toast("没改出东西来")
            return false
        }
        // 笔记页是 WebView，只能在主线程上动：别的线程调进来就转一手
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { if (!isDestroyed) applyPolishOnMain(raw, polished) }
            return true
        }
        applyPolishOnMain(raw, polished)
        return true
    }

    /** 改写落进笔记：先备份，再改正文、重画页面。 */
    private fun applyPolishOnMain(raw: String, polished: String) {
        try {
            val dir = File(filesDir, "backup").apply { mkdirs() }
            File(dir, "note-" + System.currentTimeMillis() + ".md").writeText(raw)
        } catch (t: Throwable) {
            Log.w(TAG, "备份失败：" + t.message)
        }
        if (videoLink.isNotBlank()) {
            NoteStore.save(this, videoLink, videoTitle.text.toString(), polished)
        }
        noteTask.restore(polished)
        renderNote(polished)
        toast("已改成书面语，原文备份在 backup/")
    }

    /**
     * 导出到 Obsidian 仓库：把整个课库打成一个 zip，解压就能用。
     *
     * 这是我们「数据归自己」最实在的一步：导出的东西别的工具也认，
     * 不管我们以后做不做这个 App，笔记都还能接着用。
     */
    private fun showVaultExport() {
        val notes = vaultNotes()
        if (notes.isEmpty()) {
            toast("课库还是空的")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("导出到 Obsidian")
            .setMessage("每节课一个 md 文件，带 front-matter、点得回视频的时间戳链接、相关课程双链；笔记里的图一起打包。解压到 Obsidian 仓库根目录就能接着用。")
            .setPositiveButton("导出") { _, _ -> pickVaultTarget() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 课库里的笔记，换成导出要的样子。 */
    internal fun vaultNotes(): List<VaultExport.Note> {
        val out = ArrayList<VaultExport.Note>()
        for (entry in libraryNotes()) {
            out.add(
                VaultExport.Note(
                    entry.title,
                    entry.link,
                    entry.markdown,
                    entry.updatedAt,
                )
            )
        }
        return out
    }

    /** 导出：让用户挑一个地方存。 */
    private fun pickVaultTarget() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT)
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.type = "application/zip"
        intent.putExtra(Intent.EXTRA_TITLE, "课程库.zip")
        try {
            startActivityForResult(intent, REQ_VAULT_EXPORT)
        } catch (_: Throwable) {
            toast("打不开文件管理器")
        }
    }

    /** 把 zip 写到用户选的地方。 */
    private fun writeVaultZip(uri: Uri) {
        val notes = vaultNotes()
        if (notes.isEmpty()) {
            toast("课库还是空的")
            return
        }
        Thread {
            var ok = false
            try {
                val bytes = VaultExport.zip(notes, VaultExport.DEFAULT_FOLDER, imageFetcher())
                contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                ok = true
            } catch (t: Throwable) {
                Log.w(TAG, "导出失败：" + t.message)
            }
            mainHandler.post {
                if (isDestroyed) return@post
                toast(if (ok) "已导出课程库" else "导出失败")
            }
        }.apply {
            isDaemon = true
            name = "vault-export"
            start()
        }
    }

    /** 图片从本地取：纯逻辑层不碰磁盘，这里把地址换成本地文件。 */
    private fun imageFetcher(): VaultExport.ImageFetcher {
        return VaultExport.ImageFetcher { url ->
            val name = LocalImages.fileName(url) ?: return@ImageFetcher null
            try {
                val file = imageServer.fileOf(name)
                if (!file.exists()) return@ImageFetcher null
                VaultExport.Image(file.name, file.readBytes())
            } catch (_: Throwable) {
                null
            }
        }
    }

    /**
     * WebDAV 同步：借用户的网盘（坚果云、Nextcloud、群晖）做多端同步。
     *
     * 0.4.4 的同步包要手动导出导入；这里是真的自己对上：
     * 手机和电脑指向同一个网盘目录，改了哪边，下次同步就都看见了。
     */
    private fun showWebDavMenu() {
        val saved = webDavConfig()
        val urlInput = EditText(this).apply {
            hint = "https://dav.example.com/dav"
            setText(saved?.baseUrl ?: "")
            setSingleLine(true)
        }
        val userInput = EditText(this).apply {
            hint = "账号"
            setText(saved?.user ?: "")
            setSingleLine(true)
        }
        val passInput = EditText(this).apply {
            hint = "密码"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
        }
        val hint = TextView(this).apply {
            text = "坚果云、Nextcloud、群晖都支持。密码只存在这台设备上，不上传。"
            textSize = 12f
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(56, 24, 56, 0)
            addView(urlInput)
            addView(userInput)
            addView(passInput)
            addView(hint)
        }
        AlertDialog.Builder(this)
            .setTitle("WebDAV 同步")
            .setView(box)
            .setPositiveButton("同步") { _, _ ->
                val config = WebDavSync.Config(
                    urlInput.text.toString().trim(),
                    userInput.text.toString().trim(),
                    passInput.text.toString(),
                )
                val problem = WebDavSync.validate(config)
                if (problem.isNotBlank()) {
                    toast(problem)
                    return@setPositiveButton
                }
                saveWebDavConfig(config)
                runWebDavSync(config)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 存着的服务器配置：没配过就 null。 */
    internal fun webDavConfig(): WebDavSync.Config? {
        val p = prefs()
        val url = p.getString(KEY_WEBDAV_URL, "") ?: ""
        if (url.isBlank()) return null
        return WebDavSync.Config(
            url,
            p.getString(KEY_WEBDAV_USER, "") ?: "",
            p.getString(KEY_WEBDAV_PASS, "") ?: "",
        )
    }

    /** 把配置存下来：只在这台设备上。 */
    internal fun saveWebDavConfig(config: WebDavSync.Config) {
        prefs().edit()
            .putString(KEY_WEBDAV_URL, config.baseUrl.trim())
            .putString(KEY_WEBDAV_USER, config.user.trim())
            .putString(KEY_WEBDAV_PASS, config.password)
            .apply()
    }

    /** 本地笔记，换成同步要的样子：正文用 Obsidian 那种格式，远端也认。 */
    internal fun syncLocalNotes(): List<WebDavSync.LocalNote> {
        val out = ArrayList<WebDavSync.LocalNote>()
        for (entry in libraryNotes()) {
            val note = VaultExport.Note(entry.title, entry.link, entry.markdown, entry.updatedAt)
            out.add(WebDavSync.LocalNote(entry.link, VaultExport.build(note).content, entry.updatedAt))
        }
        return out
    }

    /**
     * 一轮同步的账：传上去几份、拿回来几份、收进来几份。
     */
    class SyncResult(
        /** 传上去几份。 */
        val uploaded: Int,
        /** 拿回来几份（远端比本地新的）。 */
        val downloaded: Int,
        /** 收进来几份（远端有、本地没有的，在别的设备上写的）。 */
        val imported: Int,
    )

    /**
     * 跑一轮同步：先列远端，再传该传的、拿该拿的、把远端多出来的收进来。
     *
     * 编排在这儿，网络请求都在 WebDavClient 里。
     * 拆成能直接调的方法，是为了能单独测这一段——不然就只能点菜单看 toast。
     */
    internal fun syncOnce(config: WebDavSync.Config): SyncResult {
        WebDavClient.ensureFolder(config)
        val remote = WebDavClient.list(config)
        val plan = WebDavSync.plan(config, syncLocalNotes(), remote)
        var uploaded = 0
        for (u in plan.uploads) {
            if (WebDavClient.put(config, u.path, u.body)) uploaded++
        }
        var downloaded = 0
        for (d in plan.downloads) {
            if (saveRemote(config, d.path)) downloaded++
        }
        var imported = 0
        for (r in plan.remoteOnly) {
            if (saveRemote(config, r.path)) imported++
        }
        return SyncResult(uploaded, downloaded, imported)
    }

    /**
     * 把远端一份文件读回来存进本地。
     *
     * 认得出是哪节课才存：正文里 front-matter 的 source 认不出来，
     * 说明这文件不是本 App 写的（也许是用户自己放进去的），别乱认。
     */
    private fun saveRemote(config: WebDavSync.Config, path: String): Boolean {
        val r = WebDavClient.get(config, path)
        if (!r.ok()) return false
        val link = WebDavSync.linkOf(r.body)
        if (link.isBlank()) return false
        val title = WebDavSync.titleOf(r.body)
        NoteStore.save(applicationContext, link, title, WebDavSync.bodyOf(r.body))
        return true
    }

    /** 跑一轮同步：先列远端，再传该传的、拿该拿的。 */
    private fun runWebDavSync(config: WebDavSync.Config) {
        showPanel("正在同步…")
        Thread {
            var message = "同步失败"
            try {
                val r = syncOnce(config)
                message = "上传 " + r.uploaded + " 份，下载 " + r.downloaded + " 份，收进 " + r.imported + " 份"
            } catch (t: Throwable) {
                message = "同步失败：" + t.message
            }
            mainHandler.post {
                if (isDestroyed) return@post
                toast(message)
            }
        }.apply {
            isDaemon = true
            name = "webdav-sync"
            start()
        }
    }

    /**
     * 学习报告：学过多少、复习了多少、有没有坚持下来。
     *
     * 对标 Readwise Mastery：坚持本身是有价值的，
     * 所以这里不只给数字，还给最近这些天每天复习了几张。
     */
    private fun showStudyReport() {
        val report = currentStudyReport()
        val text = TextView(this)
        val now = System.currentTimeMillis()
        val sb = StringBuilder()
        sb.append(report.summary()).append("\n").append("\n")
        sb.append("新卡 ").append(report.fresh).append(" 张，在学 ").append(report.learning)
            .append(" 张，掌握 ").append(report.mastered).append(" 张")
        sb.append("（掌握度 ").append(report.masteredRatio()).append("%）").append("\n").append("\n")
        sb.append("最近 ").append(report.days.size).append(" 天：").append("\n")
        val bars = StudyStats.bars(report.days)
        for (i in bars.indices) {
            sb.append(StudyStats.dayLabel(report.days[i].dayStart, now)).append("  ")
            sb.append(bars[i]).append("  ").append(report.days[i].reviewed).append("\n")
        }
        text.text = sb.toString()
        text.setPadding(56, 40, 56, 24)
        AlertDialog.Builder(this)
            .setTitle("学习报告")
            .setView(text)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /** 现在的学习报告：给界面和测试用。 */
    internal fun currentStudyReport(): StudyStats.Report {
        val entries = NoteStore.list(this)
        var chars = 0
        val cards = ArrayList<SrsScheduler.Card>()
        for (e in entries) {
            chars += e.chars
            if (e.link.isBlank()) continue
            cards.addAll(QuizState.load(this, e.link).list)
        }
        return StudyStats.report(entries.size, chars, cards, System.currentTimeMillis())
    }

    /**
     * 分享卡片：把这一节课的笔记变成图片发出去。
     *
     * 对标 B 站笔记公开：整理好的笔记发出去，别人看得到、也能收藏。
     * 发的是结构化笔记：标题、要点、来源都在里面，不是截图。
     */
    private fun shareCard() {
        val markdown = noteTask.current()
        if (markdown.isBlank()) {
            toast("还没有笔记")
            return
        }
        val title = VideoLoader.title.ifBlank { videoInfo?.title ?: "" }.ifBlank { "课堂笔记" }
        val cards = currentShareCards()
        if (cards.isEmpty()) {
            toast("还没有可分享的内容")
            return
        }
        toast("正在画卡片…")
        Thread {
            val dir = File(filesDir, "share").apply { mkdirs() }
            val files = ArrayList<File>()
            for (card in cards) {
                val file = File(dir, ShareCard.fileName(title, card.index, card.total))
                if (ShareCardImage.render(card, file)) files.add(file)
            }
            mainHandler.post {
                if (isDestroyed) return@post
                if (files.isEmpty()) {
                    toast("卡片生成失败")
                    return@post
                }
                startShareCards(title, files)
            }
        }.apply {
            isDaemon = true
            name = "share-card"
            start()
        }
    }

    /** 把画好的卡片发出去：好几张就一起发。 */
    private fun startShareCards(title: String, files: List<File>) {
        val send = Intent(Intent.ACTION_SEND)
        send.type = "image/png"
        send.putExtra(Intent.EXTRA_SUBJECT, title)
        val uris = ArrayList<Uri>()
        for (file in files) {
            uris.add(ShareFileProvider.uriFor(this, file.name))
        }
        send.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "分享卡片"))
    }

    /** 现在的分享卡片：给界面和测试用。 */
    internal fun currentShareCards(): List<ShareCard.Card> {
        val markdown = noteTask.current()
        if (markdown.isBlank()) return emptyList()
        val title = VideoLoader.title.ifBlank { videoInfo?.title ?: "" }.ifBlank { "课堂笔记" }
        val footer = ShareCard.footerOf(title, videoLink)
        return ShareCard.paginate(title, markdown, footer)
    }

    /** 导入出来的文字当这节课的笔记：存下来、显示出来。 */
    private fun applyImportedNote(title: String, pages: List<String>) {
        if (pages.isEmpty()) {
            showPanel("这个文件里没认出字", error = true)
            return
        }
        val sb = StringBuilder()
        for ((index, text) in pages.withIndex()) {
            if (sb.isNotEmpty()) sb.append("\n\n")
            sb.append("## 第 ").append(index + 1).append(" 页\n\n")
            if (text.isNotBlank()) sb.append(text)
        }
        val markdown = sb.toString()
        importedPages = pages
        NoteStore.save(this, videoLink, title, markdown)
        noteShowsSample = false
        noteTask.restore(markdown)
        renderNote(markdown)
        setNoteStatus("已导入：" + title)
        showPanel(title + "：认出 " + pages.size + " 页")
    }

    /**
     * 把本机视频复制进自己的目录：复制成了返回那个文件。
     *
     * 复制而不是直接用原路径：手机里的视频随时会被删掉或者挪走，
     * 复制一份在自己的目录里，这节课的笔记才不会跟着丢。
     */
    internal fun importLocalNow(source: File): File? {
        if (!source.isFile) return null
        val dir = videoDir()
        if (!dir.exists()) dir.mkdirs()
        val target = File(dir, "local-" + VideoKinds.localFileName(source.absolutePath))
        return if (copyInto(source, target)) target else null
    }

    /** 本机视频接上：记住它、显示它、开始播。 */
    private fun useLocalVideo(target: File) {
        localVideo = target
        audioFile = null
        setVideoLink(target.absolutePath)
        videoBadge.text = target.name
        videoTitle.text = target.name
        onVideoReady(target)
        toast("已导入：" + target.name)
    }

    /** 从系统给的 Uri 里把文件搬进来。 */
    private fun importLocalUri(uri: Uri) {
        // 局部变量别叫 name：它会把 Thread.name 遮住，apply 里就赋不成了
        val fileName = displayNameOf(uri)
        val plan = LocalImport.planOf(fileName)
        if (plan == null) {
            toast("认不出这个文件")
            return
        }
        showPanel("正在导入…")
        Thread {
            val dir = videoDir()
            if (!dir.exists()) dir.mkdirs()
            val target = File(dir, "local-" + VideoKinds.localFileName(fileName))
            val ok = copyUriInto(uri, target)
            mainHandler.post {
                if (isDestroyed) return@post
                if (!ok) {
                    showPanel("这个文件导不进来", error = true)
                    return@post
                }
                useLocalFile(target, plan)
            }
        }.apply {
            isDaemon = true
            name = "local-import"
            start()
        }
    }

    /** 把一个文件复制到另一个地方：复制成了返回 true。 */
    private fun copyInto(source: File, target: File): Boolean {
        return try {
            source.inputStream().use { input ->
                target.outputStream().use { output ->
                    input.copyTo(output, 1024 * 1024)
                }
            }
            target.length() > 0L
        } catch (_: Throwable) {
            false
        }
    }

    /** 从系统给的 Uri 里把文件搬到自己的目录。 */
    private fun copyUriInto(uri: Uri, target: File): Boolean {
        return try {
            val input = contentResolver.openInputStream(uri) ?: return false
            input.use { ins ->
                target.outputStream().use { out ->
                    ins.copyTo(out, 1024 * 1024)
                }
            }
            target.length() > 0L
        } catch (_: Throwable) {
            false
        }
    }

    /** 系统给的文件叫什么名。 */
    private fun displayNameOf(uri: Uri): String {
        var name: String? = null
        try {
            contentResolver.query(
                uri,
                arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) name = cursor.getString(0)
            }
        } catch (_: Throwable) {
        }
        if (!name.isNullOrBlank()) return name!!
        return uri.lastPathSegment ?: "video.mp4"
    }

    /** 换视频了：重新查、重新下。 */
    private fun restartVideo() {
        // 上一个视频要是还在下，先停掉
        VideoLoader.stop()
        videoFile = null
        videoInfo = null
        videoStream = null
        videoSize = 0L
        streamingName = null
        prepared = false
        prepareStarted = false
        completed = false
        pendingPlay = false
        try {
            player.reset()
        } catch (_: Throwable) {
        }
        videoTitle.text = ""
        videoBadge.text = shortLink(videoLink)
        // 本机视频不用查：文件就在手里
        val local = localVideo
        if (local != null && local.exists() && local.length() > 0L) {
            onVideoReady(local)
            return
        }
        showPanel("正在查视频信息…")
        Thread { resolveVideo() }.apply {
            isDaemon = true
            name = "video-resolve"
            start()
        }
    }

    /** 设置：记住换成哪个视频了。 */
    private fun prefs(): SharedPreferences = getSharedPreferences("anchor_notes", MODE_PRIVATE)

    /** 时长写成几分几秒。 */
    private fun formatClock(sec: Int): String {
        val m = sec / 60
        val s = sec % 60
        return "$m 分 $s 秒"
    }

    /** 大小写成多少 MB。 */
    private fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return ""
        val mb = bytes / (1024 * 1024)
        return if (mb >= 1L) "$mb MB" else "${bytes / 1024} KB"
    }

    private fun readVideoAspect(file: File): Float {
        return try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(file.absolutePath)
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
        if (durationMs <= 0 && videoInfo != null) {
            // 边下边播时播放器读不到总时长：用查到的那个
            durationMs = videoInfo!!.durationSec * 1000
        }
        seekBar.max = durationMs
        // 曲线的横轴范围：视频有多长
        noteCurve.setDuration(durationMs.toLong())
        // 播放器好了才谈得上倍速：有的设备只认固定几个速度，设在别处会抛异常
        applySpeed(playbackSpeed)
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

    /**
     * 开始播放。
     *
     * [transcribe] 是要不要顺手把这一段转写出来：
     * 复习和跳时间戳只是回看，认一遍字太慢，所以不转写。
     */
    private fun startPlayback(transcribe: Boolean = true) {
        pendingPlay = false
        if (videoFile == null && streamingName == null) {
            toast("视频还没开始下载，点视频先下载")
            return
        }
        if (!loadFinished) {
            toast("模型加载中…")
            pendingPlay = true // 模型好了再播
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
        if (transcribe) startTranscription(startMs)
        // 只留一个进度回调：不然跳段、高亮都会被重复执行
        mainHandler.removeCallbacks(progressUpdater)
        mainHandler.post(progressUpdater)
    }

    private fun stopPlayback(drain: Boolean) {
        pendingPlay = false
        // 进度回调先撤：不在这里撤的话，没在播放的时候撤不掉，
        // 下一轮播放就多一个回调跟着转
        mainHandler.removeCallbacks(progressUpdater)
        if (!isPlaying) return
        isPlaying = false
        try {
            player.pause()
        } catch (_: Throwable) {
        }
        stopTranscription(drain)
    }

    /**
     * 改播放速度。
     *
     * 有的设备只认固定几个速度，硬设会抛异常：退到最接近的一档，再不行就按正常速度走。
     */
    private fun applySpeed(want: Float) {
        val target = PlaybackSpeed.normalize(want)
        if (!prepared) {
            playbackSpeed = target
            updateSpeedLabel()
            return
        }
        val wasPlaying = player.isPlaying
        var applied = target
        try {
            player.setPlaybackParams(android.media.PlaybackParams().setSpeed(applied).setPitch(1.0f))
        } catch (t: Throwable) {
            applied = PlaybackSpeed.nearest(PlaybackSpeed.PRESETS, target)
            try {
                player.setPlaybackParams(android.media.PlaybackParams().setSpeed(applied))
            } catch (t2: Throwable) {
                applied = PlaybackSpeed.DEFAULT
            }
        }
        playbackSpeed = applied
        prefs().edit().putString(KEY_SPEED, SpeedMemory.store(applied)).apply()
        updateSpeedLabel()
        // 设速度会把播放器切进播放状态：原来停着的要停回去
        if (!wasPlaying && player.isPlaying) {
            try {
                player.pause()
            } catch (_: Throwable) {
            }
        }
    }

    /** 倍速按钮上的字：1.0x、1.5x 这样。 */
    private fun updateSpeedLabel() {
        speedButton.text = speedText(playbackSpeed)
    }

    private fun speedText(speed: Float): String {
        val value = PlaybackSpeed.normalize(speed)
        val text = if (value == Math.round(value.toDouble()).toFloat()) {
            value.toInt().toString() + ".0"
        } else {
            String.format(java.util.Locale.US, "%.2f", value)
        }
        return text + "x"
    }

    private fun seekTo(ms: Int) {
        if (!prepared) return
        playbackMs = ms.toLong()
        // 一跳过去就让笔记重新对一次位置：跳到哪一行，就该亮哪一行
        highlightAt = -1L
        noteCurve.setPosition(playbackMs)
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
            // 曲线上的当前位置跟着走
            noteCurve.setPosition(position)
            if (!userDragging) {
                seekBar.progress = position.toInt()
            }
            // 复习模式：这一段放完了就跳到下一段，中间没笔记的地方不看
            if (replaying) {
                val segment = replaySegments.getOrNull(replayIndex)
                if (segment != null && position >= segment.endMs) {
                    if (loopMode) {
                        // 重听：这一段再来一遍
                        seekTo(segment.startMs.toInt())
                    } else {
                        val next = replayIndex + 1
                        if (next < replaySegments.size) {
                            replayIndex = next
                            seekTo(replaySegments[next].startMs.toInt())
                            updateReplayButton()
                            saveReplayProgress()
                        } else {
                            stopReplay()
                            // 复习完了：进度清掉，下次从头再来
                            reviewState = ReviewState.saveProgress(this@MainActivity, videoLink, 0L, 0)
                            updateReplayButton()
                        }
                    }
                }
            }
            // 笔记跟着视频走：现在讲到哪一条，那一条就亮起来
            // 用绝对值：往回看也得跟上，不然跳回前面以后就卡在旧的那一行不动了
            if (currentPage == 1 && (highlightAt < 0 || Math.abs(position - highlightAt) > 400)) {
                highlightAt = position
                noteWeb.evaluateJavascript("highlight(" + position + ")", null)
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
        // 第一轮：时间线从这次开始的地方记起
        if (timeline.isEmpty) timeline.reset(startMs)
        val engines = captureEngines()
        if (engines.isEmpty()) {
            toast("模型加载中…")
            return
        }
        val source = videoSourceForTranscription().open()
        if (!source.ok) {
            Log.e(TAG, "视频还没下好，转写不了")
            return
        }
        // 确认要开始转写了：排版示例让位给真正的笔记
        dropSampleNote()
        // 这一轮转写从头开始：已读位置要归零，不然笔记以为没有新内容
        noteTask.resetProgress()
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
        val source = videoSourceForTranscription().open()
        if (!source.ok) {
            Log.e(TAG, "视频还没下好，云端转写不了")
            return
        }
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
                // 记一笔「写到多少字、播到多少毫秒」：字的位置就能换算成时间
                timeline.recordTranscript(latestPlain.toString(), playbackMs)
            }
        }
    }

    /**
     * 把 Markdown 笔记贴上去：先按 Markdown 排版，再把 $...$ 里的公式渲染出来。
     */
    private fun renderNote(markdown: String) {
        pendingNoteHtml = HtmlRender.html(markdown)
        // 笔记一改，能分成几段也跟着变：按钮上要显示这个数
        noteSegments = NoteReplays.segments(markdown)
        segmentCount = noteSegments.size
        updateReplayButton()
        flushNote()
    }

    /**
     * 笔记页的标题行：显示更新状态，顺带提醒这里点一下能看排版示例。
     */
    private fun setNoteStatus(status: String) {
        noteStatusText = status
        updateNoteHeader()
    }

    /**
     * 标题行上摆什么。
     *
     * 有状态就摆状态，没状态才摆「点此看排版示例」：
     * 这一行右边挤着四个按钮，标题太长会被截掉。
     */
    private fun updateNoteHeader() {
        val hint = getString(R.string.note_header_hint)
        noteHeader.text = if (noteStatusText.isBlank()) hint else noteStatusText
    }

    /**
     * 笔记页：把内容塞进网页。
     *
     * 用脚本换内容而不是整页重载，滚动条才不会被拽来拽去。
     */
    private fun flushNote() {
        val html = pendingNoteHtml ?: return
        if (!noteWebReady) return
        // 页面已经走了就别再往里塞内容：WebView 销毁后再调用会抛
        if (isDestroyed) return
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
        // 页面已经走了就别再往里塞内容：WebView 销毁后再调用会抛
        if (isDestroyed) return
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
                // 笔记里的时间戳：点一下跳到视频的对应位置
                val stamp = NoteReplays.targetOf(url)
                if (stamp != null) {
                    jumpToStamp(stamp)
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
                // 截图：记下截它的那一刻
                timeline.recordImage(url, playbackMs)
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
     * 撤掉排版示例。
     *
     * 示例只在没听课的时候摆着看排版；一旦开始转写，它就该让位给真正的笔记。
     */
    private fun dropSampleNote() {
        if (!noteShowsSample) return
        noteShowsSample = false
        noteTask.clear()
        setNoteStatus("正在听…")
    }

    // ---------- 复习 ----------

    /**
     * 点笔记里的时间戳：跳到视频的对应位置，接着往下播。
     */
    private fun jumpToStamp(ms: Long) {
        if (!prepared) {
            toast("视频还没准备好")
            return
        }
        val target = ms.toInt().coerceIn(0, durationMs)
        seekTo(target)
        if (!isPlaying) startPlayback(transcribe = false)
    }

    /**
     * 开始复习：只播笔记覆盖的那些片段。
     *
     * 笔记每条都带着时间戳，把它们排成一段一段；
     * 中间没笔记的地方直接跳过去，只留下真正讲过的内容。
     */
    private fun startReplay() {
        val segments = noteSegments
        if (segments.isEmpty()) {
            toast("笔记里还没有时间戳，先听一会儿")
            return
        }
        replaySegments = segments
        segmentCount = segments.size
        loopMode = false
        // 上次看到的那一刻，就从那儿接着看
        replayIndex = NoteReplays.segmentAt(segments, reviewState.progressMs)
        replaying = true
        seekTo(segments[replayIndex].startMs.toInt())
        startPlayback(transcribe = false)
        updateReplayButton()
    }

    /** 停下复习：回到正常播放。 */
    private fun stopReplay() {
        // 先把看到哪儿记下来，再清状态
        saveReplayProgress()
        replaying = false
        loopMode = false
        replayIndex = -1
        updateReplayButton()
    }

    /**
     * 复习、重听、书签这三个按钮上的字。
     *
     * 这一行右边挤着四个按钮，字不能长：
     * 复习说清在第几段，重听说清开没开，书签说清打了几个。
     */
    private fun updateReplayButton() {
        if (replaying) {
            val segment = replaySegments.getOrNull(replayIndex)
            val clock = if (segment == null) "" else " " + stampClock(segment.startMs)
            replayButton.text = if (loopMode) {
                // 重听的时候，两个按钮不能都写「停重听」：用户分不清谁是谁
                "重听中"
            } else {
                "停下 " + (replayIndex + 1) + "/" + replaySegments.size + clock
            }
        } else if (reviewState.progressMs > 0 && segmentCount > 0) {
            // 按时间算第几段：笔记一更新，段数就变了，段号靠不住
            val index = NoteReplays.segmentAt(noteSegments, reviewState.progressMs)
            replayButton.text = "继续 " + (index + 1) + "/" + segmentCount
        } else {
            replayButton.text = getString(R.string.note_replay)
        }
        repeatButton.text = getString(if (loopMode) R.string.note_repeat_stop else R.string.note_repeat)
        markButton.text = if (reviewState.marks.isEmpty()) {
            getString(R.string.note_marks)
        } else {
            getString(R.string.note_marks) + " " + reviewState.marks.size
        }
    }

    /**
     * 重听：只反复播这一段，不往下走。
     *
     * 正在复习时重听当前那段；没在复习，就重听此刻笔记对应的那一段。
     */
    private fun toggleRepeat() {
        if (loopMode) {
            loopMode = false
            replaying = false
            replayIndex = -1
            updateReplayButton()
            return
        }
        val segments = noteSegments
        if (segments.isEmpty()) {
            toast("笔记里还没有时间戳，先听一会儿")
            return
        }
        // 找现在讲的是哪一段
        var index = -1
        if (replaying && replayIndex in segments.indices) {
            index = replayIndex
        } else {
            for (i in segments.indices) {
                if (segments[i].startMs <= playbackMs) index = i
            }
        }
        if (index < 0) {
            toast("先听一会儿，笔记里有了时间戳才能重听")
            return
        }
        val segment = segments[index]
        replaySegments = listOf(segment)
        replayIndex = 0
        loopMode = true
        replaying = true
        seekTo(segment.startMs.toInt())
        startPlayback(transcribe = false)
        updateReplayButton()
    }

    /**
     * 书签：翻出以前记过的，也可以顺手记下此刻。
     */
    private fun showMarks() {
        val marks = reviewState.marks
        val builder = AlertDialog.Builder(this)
        builder.setTitle(R.string.note_marks)
        if (marks.isEmpty()) {
            builder.setMessage("还没有书签。\n播放的时候点「记下当前」，就把这一刻存下来。")
            builder.setPositiveButton(R.string.note_mark_now) { _, _ -> markCurrent() }
            builder.setNegativeButton(android.R.string.cancel, null)
        } else {
            val labels = marks.map { stampClock(it.ms) + "  " + it.text }.toTypedArray()
            builder.setItems(labels) { _, which -> jumpToStamp(marks[which].ms) }
            builder.setPositiveButton(R.string.note_mark_now) { _, _ -> markCurrent() }
            builder.setNegativeButton(android.R.string.cancel, null)
        }
        builder.show()
    }

    /**
     * 自测：从笔记里抽出问答卡，一题一题问过去。
     *
     * 答错了不是就完了：错题清单里每一条都带着那一刻，
     * 点一下就跳回视频里那一段，回忆不起来就看一眼。
     */
    internal fun startQuiz() {
        val cards = QuizCards.cards(noteTask.current())
        if (cards.isEmpty()) {
            toast("这节课还没抽得出题目")
            return
        }
        quizCards = cards
        quizIndex = 0
        quizAnswers.clear()
        // 这节课练过什么：记着，才能算下次该什么时候再见它
        quizState = QuizState.load(this, videoLink)
        askQuizCard()
    }

    /**
     * 记下这一题的评分：答对就往后推，答错就早点再见。
     */
    private fun recordQuizRating(card: QuizCards.Card, rating: Int) {
        val now = System.currentTimeMillis()
        val old = QuizState.find(quizState, card.id)
        val base = old ?: SrsScheduler.fromQuiz(card, now)
        quizState = QuizState.put(this, videoLink, SrsScheduler.schedule(base, rating, now))
    }

    /** 今天该复习的卡：到期的按先后排。 */
    internal fun dueQuizCards(): List<SrsScheduler.Card> {
        quizState = QuizState.load(this, videoLink)
        return SrsScheduler.due(quizState.list, System.currentTimeMillis())
    }

    /** 自测现在问的是哪张卡：界面和测试都要看它。 */
    internal fun currentQuizCard(): QuizCards.Card? = quizCards.getOrNull(quizIndex)

    /** 答一题：记下作答和评分，界面和测试共用。 */
    internal fun answerQuizCard(text: String) {
        val card = quizCards.getOrNull(quizIndex) ?: return
        quizAnswers[card.id] = text
        if (QuizCards.isCorrect(card, text)) {
            recordQuizRating(card, SrsScheduler.GOOD)
        } else {
            recordQuizRating(card, SrsScheduler.AGAIN)
        }
    }

    /** 问一题。 */
    private fun askQuizCard() {
        val card = quizCards.getOrNull(quizIndex)
        if (card == null) {
            finishQuiz()
            return
        }
        val input = android.widget.EditText(this)
        val builder = AlertDialog.Builder(this)
            .setTitle("第 " + (quizIndex + 1) + " / " + quizCards.size + " 题")
            .setMessage(card.question + "\n\n（" + card.kind + "）")
            .setView(input)
            .setPositiveButton("作答") { _, _ ->
                val text = input.text.toString()
                if (QuizCards.isCorrect(card, text)) {
                    toast("答对了")
                } else {
                    toast("答错了：回头能跳回那一刻")
                }
                answerQuizCard(text)
                quizIndex++
                // 对话框还没关完，不能马上弹下一个
                mainHandler.post { askQuizCard() }
            }
            .setNeutralButton("看原文") { _, _ ->
                val quote = ContextLink.contextOf(card, noteTask.current())
                if (quote.isBlank()) {
                    toast("找不到对应的原文")
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("原文")
                        .setMessage(quote)
                        .setPositiveButton(android.R.string.ok, null)
                        .show()
                }
            }
            .setNegativeButton("跳过") { _, _ ->
                quizIndex++
                mainHandler.post { askQuizCard() }
            }
            .setCancelable(false)
        builder.show()
    }

    /** 自测结束：错的题列出来，点一下跳回那一刻。 */
    private fun finishQuiz() {
        val wrong = QuizCards.wrongOf(quizCards, quizAnswers)
        if (wrong.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("自测结束")
                .setMessage("没有错的题。")
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        // 错题后面带上它的原文：答不上来时看一眼就知道当时讲的是什么
        val quoteMd = noteTask.current()
        val labels = wrong.map {
            stampClock(it.atMs) + "  " + it.question + "｜" + (ContextLink.quoteOf(it, quoteMd) ?: "")
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("错的题（点一下跳回那一刻）")
            .setItems(labels) { _, which -> jumpToStamp(wrong[which].atMs) }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /**
     * 翻成别的语言：先选语种，再把整篇笔记送过去翻。
     */
    private fun askTranslate() {
        val markdown = noteTask.current()
        if (markdown.isBlank()) {
            toast("还没有笔记")
            return
        }
        val langs = Translate.supported()
        if (langs.isEmpty()) {
            toast("没有能翻的语言")
            return
        }
        val labels = langs.map { it.label }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("翻成什么语言")
            .setItems(labels) { _, which -> translateAsync(markdown, langs[which]) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 后台翻译，完了存下来并显示对照。 */
    private fun translateAsync(markdown: String, to: Translate.Lang) {
        toast("正在翻…")
        Thread {
            val rows = Translate.lines(markdown)
            if (rows.isEmpty()) {
                mainHandler.post { toast("没有能翻的内容") }
                return@Thread
            }
            val original = rows.joinToString("\n") { it.second }
            val from = Translate.detect(original)
            val request = Translate.translateRequest(original, from, to, Translate.glossary(original))
            if (request.isBlank()) {
                mainHandler.post { toast("不用翻：原文已经是这种语言了") }
                return@Thread
            }
            val call = m4Client.translate(request)
            val translated = call.text.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }
            // 模型是一段对一段翻的：按行号对回去
            val map = HashMap<String, String>()
            for ((index, row) in rows.withIndex()) {
                val line = translated.getOrNull(index) ?: break
                map[row.first] = line
            }
            if (map.isEmpty()) {
                mainHandler.post { toast("没翻出结果：" + call.failure) }
                return@Thread
            }
            val saved = TranslationStore.save(this, videoLink, TranslationStore.Saved(to.code, map))
            mainHandler.post { showTranslation(saved) }
        }.apply {
            isDaemon = true
            name = "translate-note"
            start()
        }
    }

    /** 显示原文和译文的对照。 */
    private fun showTranslation(saved: TranslationStore.Saved) {
        val rows = Translate.lines(noteTask.current())
        val text = rows.mapNotNull { row ->
            val line = saved.lines[row.first] ?: return@mapNotNull null
            row.second + "  ⇒  " + line
        }.joinToString("\n")
        if (text.isBlank()) {
            toast("没有译文")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("译文")
            .setMessage(text)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /**
     * 问一句：把这节课的笔记和问题一起给模型，让它只根据笔记回答。
     */
    private fun askQuestion() {
        val markdown = noteTask.current()
        if (markdown.isBlank()) {
            toast("还没有笔记")
            return
        }
        val input = android.widget.EditText(this)
        input.hint = "想问什么"
        AlertDialog.Builder(this)
            .setTitle("问这节课")
            .setView(input)
            .setPositiveButton("问") { _, _ ->
                val question = input.text.toString().trim()
                if (question.isEmpty()) return@setPositiveButton
                askAsync(question, markdown)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 后台问模型，完了回主线程显示。 */
    private fun askAsync(question: String, markdown: String) {
        toast("正在想…")
        Thread {
            // 送进去的是干净的正文：标签和标记对模型没用，还占地方
            val context = NoteReplays.plain(markdown).take(ASK_CONTEXT_CHARS)
            val call = m4Client.ask(question, context)
            mainHandler.post {
                val text = call.text
                if (text.isNullOrBlank()) {
                    toast("没问出结果：" + call.failure)
                    return@post
                }
                AlertDialog.Builder(this)
                    .setTitle("回答")
                    .setMessage(text)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }.apply {
            isDaemon = true
            name = "ask-note"
            start()
        }
    }

    /**
     * 结构：把这节课的几种整理放在一起选。
     *
     * 章节、画面页、思维导图、说话人——四样都是「同一节课的另一种看法」，
     * 各占一个按钮会把工具栏挤扁，所以合成一个入口。
     */
    private fun showStructure() {
        val options = arrayOf("章节速览", "画面页", "思维导图", "说话人", "今日复习", "要点清单", "此刻的题", "专注模式", "同步课库", "AI 托管", "播客", "课库搜索", "书面化", "导出到 Obsidian", "WebDAV 同步", "学习报告", "分享卡片")
        AlertDialog.Builder(this)
            .setTitle(R.string.note_structure)
            .setItems(options) { _, which ->
                when (which) {
                    1 -> showSlidePages()
                    2 -> showMindMap()
                    3 -> showSpeakers()
                    4 -> showDueQuiz()
                    5 -> showKeyPoints()
                    6 -> showCardsHere()
                    7 -> showFocusMenu()
                    8 -> showSyncMenu()
                    9 -> showAutoTidyMenu()
                    10 -> startPodcast()
                    11 -> showLibrary()
                    12 -> showPolishMenu()
                    13 -> showVaultExport()
                    14 -> showWebDavMenu()
                    15 -> showStudyReport()
                    16 -> shareCard()
                    else -> showChapterOutline()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * 此刻的题：视频正在讲的这一段，被问过哪些题。
     *
     * 这是双向链接的反过来那头：从原文找题。
     */
    private fun showCardsHere() {
        val cards = ContextLink.cardsAt(noteTask.current(), playbackMs)
        if (cards.isEmpty()) {
            toast("这一刻还没有对应的题")
            return
        }
        val labels = cards.map { stampClock(it.atMs) + "  " + it.question }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("此刻的题")
            .setItems(labels) { _, which -> jumpToStamp(cards[which].atMs) }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /** 要点清单：关键词、待办、重点都在这儿，点一下跳到那一刻。 */
    private fun showKeyPoints() {
        val items = currentKeyPoints()
        if (items.isEmpty()) {
            toast("还没挑出要点")
            return
        }
        val labels = items.map { item ->
            val kind = when (item.kind) {
                KeyPoints.Kind.关键词 -> "词"
                KeyPoints.Kind.待办 -> "待办"
                KeyPoints.Kind.重点 -> "重点"
            }
            stampClock(item.atMs) + "  [" + kind + "] " + item.text
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("要点清单")
            .setItems(labels) { _, which -> jumpToStamp(items[which].atMs) }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /**
     * 今天该复习的：欠着的优先，新卡最多占一半。
     *
     * 每天只推几张：一次推二十张等于没推。
     */
    internal fun todayPlan(): DailyReview.Plan {
        quizState = QuizState.load(this, videoLink)
        return DailyReview.plan(quizState.list, System.currentTimeMillis())
    }

    /** 今日复习：今天该过的那几张，点一下跳回那一刻。 */
    private fun showDueQuiz() {
        val plan = todayPlan()
        if (plan.cards.isEmpty()) {
            toast(DailyReview.reminder(plan))
            return
        }
        val labels = plan.cards.map { stampClock(it.atMs) + "  " + it.question }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(DailyReview.summary(plan, System.currentTimeMillis()))
            .setItems(labels) { _, which -> jumpToStamp(plan.cards[which].atMs) }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /** 画面页：PPT 和板书一页一页的样子，点一下跳到那一页。 */
    private fun showSlidePages() {
        val pages = currentSlidePages()
        if (pages.isEmpty()) {
            toast("还没有认出画面")
            return
        }
        val labels = pages.map { stampClock(it.startMs) + "  " + SlidePages.summary(it) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("画面页")
            .setItems(labels) { _, which -> jumpToStamp(pages[which].startMs) }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /** 思维导图：笔记的骨架。 */
    private fun showMindMap() {
        val text = MindMap.indent(currentMindMap())
        if (text.isBlank()) {
            toast("还没有能画的骨架")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("思维导图")
            .setMessage(text)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /** 说话人：这一课谁在讲。 */
    private fun showSpeakers() {
        val turns = currentSpeakers()
        if (turns.isEmpty()) {
            toast("还没分出说话人")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("说话人")
            .setMessage(Speakers.transcriptOf(turns))
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /**
     * 章节：按时间把笔记切成几章，点一下跳到那一章的开头。
     */
    internal fun showChapters() {
        val chapters = currentChapters()
        if (chapters.isEmpty()) {
            toast("这节课还没分出章节")
            return
        }
        val labels = chapters.map { stampClock(it.startMs) + "  " + it.title }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.note_chapters)
            .setItems(labels) { _, which -> jumpToStamp(chapters[which].startMs) }
            .setPositiveButton(R.string.note_chapters_outline) { _, _ -> showChapterOutline() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 这一课的章节：界面和测试都要看它。 */
    internal fun currentChapters(): List<ChapterIndex.Chapter> =
        ChapterIndex.chapters(noteTask.current())

    /** 这一课的画面页：一次识别一帧，归并成一页一页。 */
    internal fun currentSlidePages(): List<SlidePages.Page> = SlidePages.pages(slideFrames)

    /** 这一课的思维导图：笔记的骨架。 */
    internal fun currentMindMap(): MindMap.Node = MindMap.tree(noteTask.current())

    /** 这一课谁在讲：按停顿和交替推出来的。 */
    internal fun currentSpeakers(): List<Speakers.SpeakerTurn> =
        Speakers.diarize(Speakers.utterances(timeline.snapshot().units))

    /** 这一课的关键词、待办、重点：最该记的三样东西。 */
    internal fun currentKeyPoints(): List<KeyPoints.Item> = KeyPoints.items(noteTask.current())

    /** 章节速览：每章一句话，扫一眼就知道这节课讲了什么。 */
    private fun showChapterOutline() {
        val outline = ChapterIndex.outline(noteTask.current())
        if (outline.isBlank()) {
            toast("这节课还没分出章节")
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.note_chapters_outline)
            .setMessage(outline)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /** 记下这一刻：视频的位置，加上这一刻讲的笔记。 */
    private fun markCurrent() {
        if (playbackMs <= 0) {
            toast("视频还没开始播")
            return
        }
        val point = NoteReplays.currentAt(noteTask.current(), playbackMs)
        val text = point?.text ?: "第 " + stampClock(playbackMs)
        reviewState = ReviewState.addMark(this, videoLink, playbackMs, text)
        toast("已记下 " + stampClock(playbackMs))
        updateReplayButton()
    }

    /** 记下复习到哪儿了：下次接着看。 */
    private fun saveReplayProgress() {
        val index = replayIndex
        if (index < 0 || index >= replaySegments.size) return
        val segment = replaySegments[index]
        reviewState = ReviewState.saveProgress(this, videoLink, segment.startMs, index)
        updateNoteHeader()
    }

    /** 把这个视频上次复习到哪、有哪些书签，读出来。 */
    private fun loadReviewState() {
        reviewState = ReviewState.load(this, videoLink)
        updateReplayButton()
        updateNoteHeader()
    }

    /** 毫秒写成 mm:ss。 */
    private fun stampClock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return String.format(java.util.Locale.US, "%02d:%02d", total / 60, total % 60)
    }

    /** 笔记存到本地：换个视频再回来还在。 */
    private fun saveNote(markdown: String) {
        if (markdown.isBlank()) return
        val link = videoLink
        val title = VideoLoader.title.ifBlank { videoInfo?.title ?: "" }
        Thread {
            NoteStore.save(applicationContext, link, title, markdown)
        }.apply {
            isDaemon = true
            name = "note-save"
            start()
        }
    }

    /** 把这个视频以前存的笔记拿出来接着用。 */
    private fun loadSavedNote() {
        val saved = NoteStore.load(this, videoLink)
        if (saved.isBlank()) return
        // 有真笔记了，排版示例就该让位
        noteShowsSample = false
        noteTask.restore(saved)
        renderNote(saved)
        setNoteStatus("接着上次")
    }

    /** 导出：选一种格式，写成文件并分享出去。 */
    private fun exportNote() {
        val markdown = noteTask.current()
        if (markdown.isBlank()) {
            toast("还没有笔记")
            return
        }
        val title = VideoLoader.title.ifBlank { videoInfo?.title ?: "" }.ifBlank { "课堂笔记" }
        val formats = arrayOf("Markdown (.md)", "网页 (.html)", "Word (.docx)", "PDF (.pdf)")
        AlertDialog.Builder(this)
            .setTitle(R.string.note_export)
            .setItems(formats) { _, which -> exportAs(title, markdown, which) }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** 按选中的格式导出。 */
    internal fun exportAs(title: String, markdown: String, which: Int) {
        val dir = File(filesDir, "exports").apply { mkdirs() }
        when (which) {
            1 -> {
                val html = ExportFormats.html(title, videoLink, markdown)
                shareExport(title, "text/html", File(dir, exportFileName(title, "html")), html)
            }
            2 -> {
                val doc = ExportFormats.docx(title, videoLink, markdown)
                val file = File(dir, exportFileName(title, "docx"))
                writeDocx(file, doc)
                shareExport(
                    title, "text/plain", file,
                    title + "（Word 文档已导出：" + file.name + "）",
                    writeText = false,
                )
            }
            3 -> {
                val file = File(dir, exportFileName(title, "pdf"))
                writePdf(title, markdown, file)
                shareExport(
                    title, "text/plain", file,
                    title + "（PDF 已导出：" + file.name + "）",
                    writeText = false,
                )
            }
            else -> {
                val text = exportText(title, markdown)
                shareExport(title, "text/markdown", File(dir, exportFileName(title, "md")), text)
            }
        }
    }

    /** 导出文件的名字：标题 + 视频记号（记号里还带着分 P）。 */
    private fun exportFileName(title: String, ext: String): String =
        safeFileName(title) + "-" + PartIndex.keyOf(videoLink) + "." + ext

    /**
     * 写好文件，把内容分享出去。
     *
     * [writeText] 为假时文件已经写好了（Word 和 PDF 是自己写的），
     * 这时只分享，不能再写一遍——会把二进制文件弄坏。
     */
    private fun shareExport(
        title: String,
        mime: String,
        file: File,
        text: String,
        writeText: Boolean = true,
    ) {
        if (writeText) {
            try {
                file.writeText(text)
            } catch (t: Throwable) {
                toast("导出失败：" + t.message)
                return
            }
        }
        if (!file.exists()) {
            toast("导出失败")
            return
        }
        toast("已导出 " + file.name)
        val send = Intent(Intent.ACTION_SEND)
        send.type = mime
        send.putExtra(Intent.EXTRA_SUBJECT, title)
        send.putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, getString(R.string.note_export)))
    }

    /** Word 包：一个 zip，里面是 OOXML 的几个部件。 */
    private fun writeDocx(file: File, doc: ExportFormats.Docx) {
        try {
            java.util.zip.ZipOutputStream(file.outputStream()).use { zip ->
                putEntry(zip, "[Content_Types].xml", doc.contentTypes)
                putEntry(zip, "_rels/.rels", ExportFormats.rootRels())
                putEntry(zip, "word/document.xml", doc.documentXml)
                putEntry(zip, "word/_rels/document.xml.rels", doc.rels)
                putEntry(zip, "word/styles.xml", ExportFormats.stylesXml())
            }
        } catch (t: Throwable) {
            toast("导出失败：" + t.message)
        }
    }

    private fun putEntry(zip: java.util.zip.ZipOutputStream, name: String, text: String) {
        zip.putNextEntry(java.util.zip.ZipEntry(name))
        zip.write(text.toByteArray(Charsets.UTF_8))
        zip.closeEntry()
    }

    /** PDF：把折好行的正文逐行画到页面上。 */
    private fun writePdf(title: String, markdown: String, file: File) {
        val lines = ArrayList<String>()
        lines.add(title)
        lines.add("")
        lines.addAll(ExportFormats.pdfLines(markdown, 40))
        try {
            val pdf = android.graphics.pdf.PdfDocument()
            val paint = android.graphics.Paint().apply {
                textSize = 12f
                isAntiAlias = true
            }
            val margin = 48f
            val lineHeight = 18f
            val perPage = ((842f - margin * 2f) / lineHeight).toInt()
            var page = pdf.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, 1).create())
            var y = margin + 12f
            for (i in lines.indices) {
                if (i > 0 && i % perPage == 0) {
                    pdf.finishPage(page)
                    page = pdf.startPage(
                        android.graphics.pdf.PdfDocument.PageInfo.Builder(595, 842, i / perPage + 1).create(),
                    )
                    y = margin + 12f
                }
                val line = lines[i]
                if (line.isNotEmpty()) page.canvas.drawText(line, margin, y, paint)
                y += lineHeight
            }
            pdf.finishPage(page)
            java.io.FileOutputStream(file).use { pdf.writeTo(it) }
            pdf.close()
        } catch (t: Throwable) {
            toast("导出失败：" + t.message)
        }
    }

    /**
     * 导出的正文：标题、来源、笔记，再加一张「时间点」对照表。
     *
     * 应用里的笔记带着时间戳标签，导出给别人时要去掉，不然微信里显示成一串代码；
     * 顺手把每条笔记对应的时刻列出来，复习时对着表翻就行。
     */
    private fun exportText(title: String, markdown: String): String {
        val body = NoteReplays.plain(markdown).trim()
        val points = NoteReplays.timeline(markdown)
        val out = StringBuilder()
        out.append("# ").append(title).append("\n\n")
        out.append("> 来源：").append(videoLink).append("\n\n")
        out.append(body).append("\n")
        if (points.isNotEmpty()) {
            out.append("\n---\n\n## 时间点\n\n")
            for (point in points) {
                out.append("- ").append(stampClock(point.startMs))
                    .append("  ").append(point.text).append("\n")
            }
        }
        // 截图锚点：哪一刻留了哪张图，导出去也要看得见
        val shots = ShotAnchor.table(markdown)
        if (shots.isNotBlank()) {
            out.append("\n---\n\n## 截图\n\n").append(shots)
        }
        // 章节速览：复习时先扫一眼，知道自己讲到哪了
        val outline = ChapterIndex.outline(markdown)
        if (outline.isNotBlank()) {
            out.append("\n---\n\n## 章节速览\n\n").append(outline)
        }
        // 自测问答表：拿来自己考自己，每张卡带上它的原文
        val cards = QuizCards.cards(markdown)
        if (cards.isNotEmpty()) {
            out.append("\n---\n\n## 自测\n\n").append(ContextLink.export(cards, markdown))
        }
        // 画面页：PPT 和板书一页一页的样子
        val pages = currentSlidePages()
        if (pages.isNotEmpty()) {
            out.append("\n---\n\n## 画面页\n\n").append(SlidePages.export(pages))
        }
        // 思维导图：笔记的骨架
        val map = MindMap.export(currentMindMap())
        if (map.isNotBlank()) {
            out.append("\n---\n\n## 思维导图\n\n").append(map)
        }
        // 说话人：这一课谁在讲
        val turns = currentSpeakers()
        if (turns.isNotEmpty()) {
            out.append("\n---\n\n## 说话人\n\n").append(Speakers.export(turns))
        }
        // 关键词、待办、重点：这一节课最该记的三样东西
        val keyPoints = currentKeyPoints()
        if (keyPoints.isNotEmpty()) {
            out.append("\n---\n\n").append(KeyPoints.export(keyPoints))
        }
        // 译文：翻过的那些，挨着原文列出来
        val saved = TranslationStore.load(this, videoLink)
        if (saved.lines.isNotEmpty()) {
            val rows = Translate.lines(markdown)
            out.append("\n---\n\n## 译文\n\n").append(Translate.export(rows, saved.lines))
        }
        return out.toString()
    }

    /** 文件名里不能有的字符换成下划线。 */
    private fun safeFileName(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\\\"<>|]"), "_").trim()
        return if (cleaned.isBlank()) "note" else cleaned.take(60)
    }
    /**
     * 换视频：链接变了就把旧笔记清掉，新的一节课跟旧的对不上。
     */
    private fun setVideoLink(link: String) {
        // 分 P 的链接统一成带 p 的样子：不带 p 和 p=1 是同一集，
        // 存成两份笔记就等于同一节课有两份，复习时对不上
        // 本机视频是路径：路径后面拼上 ?p=1 文件就找不到了
        val normalized = if (VideoKinds.kindOf(link) == VideoKinds.Kind.本地文件) {
            link
        } else {
            PartIndex.withPart(link, PartIndex.partOf(link).page)
        }
        if (normalized == videoLink) return
        videoLink = normalized
        prefs().edit().putString(KEY_VIDEO_LINK, normalized).apply()
        noteTask.clear()
        noteShowsSample = false
        // 这个视频以前听过：把存的笔记拿回来接着用
        loadSavedNote()
        // 换了一节课，复习进度和书签也跟着换
        loadReviewState()
    }

    /**
     * 换到合集里的另一集。
     *
     * 链接一变，这一集就是另一节课：笔记、复习进度、书签都跟着换。
     */
    fun switchToPart(page: Int) {
        if (page <= 0) return
        val link = PartIndex.withPart(videoLink, page)
        if (link == videoLink) return
        setVideoLink(link)
        videoBadge.text = shortLink(videoLink)
        restartVideo()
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
        // 之前等着播的，现在能播了
        if (pendingPlay) startPlayback()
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

        /** 托管上次干活的时刻：隔多久再干一轮。 */
        const val KEY_AUTO_TIDY_AT = "auto_tidy_at"

        /** 托管的间隔：半小时一轮，够勤也不打扰。 */
        private const val AUTO_TIDY_INTERVAL_MIN = 30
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

