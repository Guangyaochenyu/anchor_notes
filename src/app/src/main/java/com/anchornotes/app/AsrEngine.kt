package com.anchornotes.app

import android.content.Context
import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig

/** 录音与识别统一用 16 kHz 单声道。 */
const val SAMPLE_RATE = 16000

private const val FEATURE_DIM = 80

/** 八路识别各自只用一个线程：八条线程抢四个核，再多就互相拖慢。 */
private const val PATH_THREADS = 1

/** 一个语音模型。 */
data class ModelSpec(
    val label: String,
    val assetDir: String,
    /** 打包进 APK 的体积，界面上跟在模型名后面。 */
    val sizeText: String,
    /** 云端模型：音频上传到 MiniMax 识别，不占 APK 体积。 */
    val cloud: Boolean = false,
)

/**
 * 一路识别：哪个模型、用哪种解码方式。
 * 同一个模型换解码方式，结果会有出入；八路并行的目的就是让这些出入互相印证。
 */
data class PathSpec(
    val index: Int,
    val label: String,
    val assetDir: String,
    val decodingMethod: String,
    val maxActivePaths: Int,
    /** 惩罚空白的力度：越大越不爱删字。 */
    val blankPenalty: Float = 0.0f,
    /** 传给解码器的热词（要配合束搜索）。 */
    val hotwords: String = "",
)

object ModelCatalog {

    const val BILINGUAL_DIR = "sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20"
    const val CHINESE_DIR = "sherpa-onnx-streaming-zipformer-zh-14M-2023-02-23"

    val bilingual = ModelSpec("Zipformer 中英 · 流式", BILINGUAL_DIR, "190 MB")
    val chinese = ModelSpec("Zipformer 中文 · 小模型", CHINESE_DIR, "30 MB")
    val cloud = ModelSpec("MiniMax 语音识别", "", "云端", cloud = true)

    /** 打包进 APK 的两个离线模型。 */
    val offline: List<ModelSpec> = listOf(bilingual, chinese)

    /**
     * 一个模型的八种解码配置：同一个模型换解码方式，结果会有出入，
     * 八次并行识别的目的就是让这些出入互相印证。
     *
     * 第一路是贪心解码，文本框里灰色的原文显示的就是它。
     * 在线转导只认 greedy_search 和 modified_beam_search：fast_beam_search 会让原生层直接 abort。
     * 能带来差异的维度有两个：束宽（越大越不容易漏）和惩罚空白（越大越不爱删字）。
     */
    fun eightPaths(model: ModelSpec): List<PathSpec> = listOf(
        PathSpec(0, model.label + " · 贪心", model.assetDir, "greedy_search", 4),
        PathSpec(1, model.label + " · 束搜索 2", model.assetDir, "modified_beam_search", 2),
        PathSpec(2, model.label + " · 束搜索 4", model.assetDir, "modified_beam_search", 4),
        PathSpec(3, model.label + " · 束搜索 8", model.assetDir, "modified_beam_search", 8),
        PathSpec(4, model.label + " · 束搜索 16", model.assetDir, "modified_beam_search", 16),
        PathSpec(5, model.label + " · 束搜索 4 · 少删字 0.5", model.assetDir, "modified_beam_search", 4, 0.5f),
        PathSpec(6, model.label + " · 束搜索 4 · 少删字 1.0", model.assetDir, "modified_beam_search", 4, 1.0f),
        PathSpec(7, model.label + " · 束搜索 10 · 少删字 0.5", model.assetDir, "modified_beam_search", 10, 0.5f),
    )
}

interface AsrEngine {
    /** 送入一段 16 kHz 单声道 PCM（-1..1），返回"已定稿 + 进行中"的完整文本。 */
    fun accept(samples: FloatArray): String

    /** 音频结束时调用，取回尾部还没定稿的内容。 */
    fun finish(): String

    /** 开始新一轮录音前调用，清空内部累计。 */
    fun reset()

    fun release()
}

object AsrEngines {

    /** [context] 只有云端模型用得上（判断联网）；本地模型不需要，测试里可以不给。 */
    fun create(spec: ModelSpec, assetManager: AssetManager, context: Context? = null): AsrEngine =
        if (spec.cloud) {
            CloudAsrEngine(context)
        } else {
            StreamingEngine(assetManager, spec.assetDir, "greedy_search", 4)
        }

    /** 按 [path] 指定的解码方式建一路识别。 */
    fun create(path: PathSpec, assetManager: AssetManager): AsrEngine =
        StreamingEngine(
            assetManager,
            path.assetDir,
            path.decodingMethod,
            path.maxActivePaths,
            path.blankPenalty,
            path.hotwords,
        )
}

/** 流式 Zipformer：边说边出字，停顿处定稿。 */
class StreamingEngine(
    assetManager: AssetManager,
    modelDir: String,
    decodingMethod: String = "greedy_search",
    maxActivePaths: Int = 4,
    /** 惩罚空白的力度：越大越不爱删字。 */
    blankPenalty: Float = 0.0f,
    /** 传给解码器的热词（要配合束搜索）：解码时偏向这些词。 */
    private val hotwords: String = "",
) : AsrEngine {

    private val recognizer: OnlineRecognizer = OnlineRecognizer(
        assetManager = assetManager,
        config = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = FEATURE_DIM),
            modelConfig = OnlineModelConfig(
                transducer = OnlineTransducerModelConfig(
                    encoder = "$modelDir/encoder-epoch-99-avg-1.int8.onnx",
                    decoder = "$modelDir/decoder-epoch-99-avg-1.onnx",
                    joiner = "$modelDir/joiner-epoch-99-avg-1.int8.onnx",
                ),
                tokens = "$modelDir/tokens.txt",
                modelType = "zipformer",
                numThreads = PATH_THREADS,
                debug = false,
                provider = "cpu",
            ),
            endpointConfig = EndpointConfig(
                rule1 = EndpointRule(false, 2.4f, 0.0f),
                rule2 = EndpointRule(true, 1.4f, 0.0f),
                rule3 = EndpointRule(false, 0.0f, 20.0f),
            ),
            enableEndpoint = true,
            decodingMethod = decodingMethod,
            maxActivePaths = maxActivePaths,
            blankPenalty = blankPenalty,
        ),
    )

    @Volatile
    private var stream = recognizer.createStream(hotwords)
    private val finalized = StringBuilder()

    override fun accept(samples: FloatArray): String {
        val current = stream
        current.acceptWaveform(samples, SAMPLE_RATE)
        while (recognizer.isReady(current)) {
            recognizer.decode(current)
        }
        val partial = cleanSilenceMark(recognizer.getResult(current).text)
        if (recognizer.isEndpoint(current)) {
            appendSegment(finalized, partial)
            recognizer.reset(current)
            return finalized.toString()
        }
        return buildString {
            append(finalized)
            appendSegment(this, partial)
        }
    }

    override fun finish(): String {
        val current = stream
        current.inputFinished()
        while (recognizer.isReady(current)) {
            recognizer.decode(current)
        }
        appendSegment(finalized, cleanSilenceMark(recognizer.getResult(current).text))
        val text = finalized.toString()
        renewStream()
        return text
    }

    override fun reset() {
        renewStream()
        finalized.setLength(0)
    }

    /**
     * 换一条全新的 stream。finish() 之后旧 stream 的输入已经结束，
     * 原生层再收到 acceptWaveform 会抛 C++ 异常并直接 abort 整个进程，
     * 而 recognizer.reset(stream) 清不掉这个状态。
     */
    private fun renewStream() {
        val previous = stream
        stream = recognizer.createStream(hotwords)
        previous.release()
    }

    override fun release() {
        stream.release()
        recognizer.release()
    }
}

/** 中文之间不加空格；英文单词或英文标点之后补一个空格。 */
private fun appendSegment(target: StringBuilder, text: String) {
    if (text.isBlank()) return
    if (target.isNotEmpty() && !text.startsWith(" ")) {
        val prev = target.last()
        val next = text.first()
        if (next.isAsciiWordChar() && (prev.isAsciiWordChar() || prev in ASCII_PUNCTUATION)) {
            target.append(' ')
        }
    }
    target.append(text)
}

private const val ASCII_PUNCTUATION = ".,!?;:"

/** 双语流式模型会把停顿解码成 SIL 标记，连同它前面的空格一起去掉，免得混进文本框。 */
private val SILENCE_MARK = Regex("(?<![A-Za-z]) *SIL(?![A-Za-z])")

private fun cleanSilenceMark(text: String): String = SILENCE_MARK.replace(text, "")

private fun Char.isAsciiWordChar(): Boolean =
    this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'
