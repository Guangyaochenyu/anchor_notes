package com.anchornotes.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL

/**
 * 一次模型调用的结果。[text] 为 null 表示这次没拿到能用的结果，原因在 [failure] 里；
 * [raw] 是接口返回的原文（没拿到就是空串）。
 * 每次调用各带各的结果：几个请求并行时互不干扰。
 */
class SynthCall(
    val text: String?,
    val raw: String,
    val failure: String,
    /** 这次失败值不值得原样再试一次：思考用光了预算、格式不对这类，再试也是白试。 */
    val retryable: Boolean,
)

/**
 * MiniMax 文本模型的调用：一次请求做完文本处理（按读音改错字、断句加标点）和公式提取
 * （读出来的数学式换成行内 LaTeX）。
 *
 * 每次调用都是一次全新的会话：只带这一段文字，不带任何历史；几个线程可以同时调用。
 * 用哪个模型可以随时换：[useModel] 之后的下一次请求就用新模型。
 * 默认是 MiniMax-M3 且关掉思考：实测每块 1–1.7 秒，不会再有"思考用光了预算"。
 * 连接不上或者被限流时冷却一小段时间，免得每个请求都去撞一次。
 */
class M4Client(
    context: Context,
    /** 地址覆盖：留空就按模型规格里的地址。 */
    private val endpoint: String = CloudConfig.endpoint,
    private val apiKey: String = CloudConfig.apiKey,
    model: String = CloudConfig.model,
    /** 怎么开连接；测试用它顶替真实网络。 */
    private val openConnection: (String) -> HttpURLConnection = {
        URL(it).openConnection() as HttpURLConnection
    },
) {

    private val appContext = context.applicationContext

    /** 当前用的模型规格：可以在 M3、M4、M2.5 之间切换。 */
    @Volatile
    private var spec = SynthModels.of(model, endpoint)

    @Volatile
    private var cooldownUntil = 0L

    /** 换成另一个模型。 */
    fun useModel(name: String) {
        spec = SynthModels.of(name, endpoint)
    }

    /** 现在用的是哪个模型。 */
    fun modelName(): String = spec.name

    /** 配了密钥和地址才会真的发请求。 */
    fun configured(): Boolean = apiKey.isNotEmpty() && spec.endpoint.isNotEmpty()

    /** 当前有没有能用的网络。 */
    fun online(): Boolean {
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /** 现在能不能发请求：配了密钥、有网络、不在冷却里。 */
    fun available(): Boolean =
        configured() && online() && SystemClock.uptimeMillis() >= cooldownUntil

    /**
     * 文本处理：把这块原文按读音改对、断句加标点，数学式写成行内 LaTeX。
     * [references] 是同一段音频其它几路的文本，[terms] 是按读音对上的候选词。
     */
    fun refine(
        base: String,
        references: List<String>,
        terms: List<String>,
        ocr: OcrRefs = OcrRefs.EMPTY,
    ): SynthCall {
        val current = spec
        val post = post(SynthProtocol.body(base, references, terms, current, ocr), current.endpoint)
        val body = post.body ?: return SynthCall(null, "", post.failure, post.retryable)
        val problem = SynthProtocol.problem(body)
        if (problem != null) {
            if (problem.startsWith("1002")) coolDown()
            return SynthCall(null, "", "接口报错：" + problem, true)
        }
        val content = SynthProtocol.content(body).orEmpty()
        if (SynthProtocol.finishReason(body) == "length") {
            val note = if (current.thinkingOff) "正文被截断" else "思考用光了预算，正文被截断"
            return SynthCall(null, content, note, false)
        }
        if (content.isBlank()) return SynthCall(null, "", "没有正文", false)
        val text = SynthProtocol.text(content)
            ?: return SynthCall(null, content, "模型没按格式输出", false)
        return SynthCall(text, content, "", false)
    }

    /**
     * 课堂笔记：在已有笔记的基础上，按新讲出来的这段话和板书，补充并修正出一份新笔记。
     *
     * 笔记是增量的：每次都带着已有的笔记回去，让模型在上面改，而不是从头写。
     */
    fun note(previous: String, addition: String, ocr: OcrRefs): SynthCall {
        val current = spec
        val post = post(NoteProtocol.body(previous, addition, ocr, current), current.endpoint)
        val body = post.body ?: return SynthCall(null, "", post.failure, post.retryable)
        val problem = SynthProtocol.problem(body)
        if (problem != null) {
            if (problem.startsWith("1002")) coolDown()
            return SynthCall(null, "", "接口报错：" + problem, true)
        }
        val content = SynthProtocol.content(body).orEmpty()
        if (SynthProtocol.finishReason(body) == "length") {
            return SynthCall(null, content, "正文被截断", false)
        }
        if (content.isBlank()) return SynthCall(null, "", "没有正文", false)
        val text = SynthProtocol.text(content)
            ?: return SynthCall(null, content, "模型没按格式输出", false)
        return SynthCall(text, content, "", false)
    }

    /**
     * 低置信度复核：用最强的模型、默认思考强度，判断这一段哪些字没把握，并给出修正。
     * 不影响正在用的模型：复核有自己的规格（[SynthModels.strongest]）。
     */
    fun verify(
        base: String,
        references: List<String>,
        terms: List<String>,
        ocr: OcrRefs = OcrRefs.EMPTY,
    ): SynthCall {
        val model = SynthModels.strongest(endpoint)
        val post = post(SynthProtocol.verifyBody(base, references, terms, model, ocr), model.endpoint)
        val body = post.body ?: return SynthCall(null, "", post.failure, post.retryable)
        val problem = SynthProtocol.problem(body)
        if (problem != null) {
            if (problem.startsWith("1002")) coolDown()
            return SynthCall(null, "", "接口报错：" + problem, true)
        }
        val content = SynthProtocol.content(body).orEmpty()
        if (SynthProtocol.finishReason(body) == "length") {
            return SynthCall(null, content, "思考用光了预算，正文被截断", false)
        }
        if (content.isBlank()) return SynthCall(null, "", "没有正文", false)
        val text = SynthProtocol.text(content)
            ?: return SynthCall(null, content, "模型没按格式输出", false)
        return SynthCall(text, content, "", false)
    }

    /**
     * 超长整理：把一整批已经按短句校对过的文字交给模型，收拾跨短句的语义混乱。
     * 每次调用也是一次全新的会话：只带这一批文字，不带任何历史。
     */
    fun reorganize(shown: String): SynthCall {
        val current = spec
        val post = post(LongProtocol.body(shown, current), current.endpoint)
        val body = post.body ?: return SynthCall(null, "", post.failure, post.retryable)
        val problem = SynthProtocol.problem(body)
        if (problem != null) {
            if (problem.startsWith("1002")) coolDown()
            return SynthCall(null, "", "接口报错：" + problem, true)
        }
        val content = SynthProtocol.content(body).orEmpty()
        if (SynthProtocol.finishReason(body) == "length") {
            val note = if (current.thinkingOff) "正文被截断" else "思考用光了预算，正文被截断"
            return SynthCall(null, content, note, false)
        }
        if (content.isBlank()) return SynthCall(null, "", "没有正文", false)
        val text = SynthProtocol.text(content)
            ?: return SynthCall(null, content, "模型没按格式输出", false)
        return SynthCall(text, content, "", false)
    }

    /**
     * 追问：这节课的笔记加一个问题，让模型只根据笔记回答。
     *
     * 走的是当前这个模型，不动别处的配置：问课不需要最强的模型，
     * 但也不能用弱的——答错了用户没法分辨。
     */
    fun ask(question: String, context: String): SynthCall {
        val current = spec
        val post = post(SynthProtocol.askBody(question, context, current), current.endpoint)
        val body = post.body ?: return SynthCall(null, "", post.failure, post.retryable)
        val problem = SynthProtocol.problem(body)
        if (problem != null) {
            if (problem.startsWith("1002")) coolDown()
            return SynthCall(null, "", "接口报错：" + problem, true)
        }
        val content = SynthProtocol.content(body).orEmpty()
        if (content.isBlank()) return SynthCall(null, "", "没有正文", false)
        if (SynthProtocol.finishReason(body) == "length") {
            return SynthCall(content, content, "回答被截断了", false)
        }
        return SynthCall(SynthProtocol.text(content) ?: content, content, "", false)
    }

    /**
     * 翻译：请求文本已经拼好了（见 Translate.translateRequest），这里只负责发出去。
     */
    fun translate(request: String): SynthCall {
        val current = spec
        val post = post(SynthProtocol.translateBody(request, current), current.endpoint)
        val body = post.body ?: return SynthCall(null, "", post.failure, post.retryable)
        val problem = SynthProtocol.problem(body)
        if (problem != null) {
            if (problem.startsWith("1002")) coolDown()
            return SynthCall(null, "", "接口报错：" + problem, true)
        }
        val content = SynthProtocol.content(body).orEmpty()
        if (content.isBlank()) return SynthCall(null, "", "没有正文", false)
        return SynthCall(content, content, "", false)
    }

    /** 一次请求拿到的响应体、失败原因，以及原样再试一次值不值得。 */
    private class Post(val body: String?, val failure: String, val retryable: Boolean)

    /** 发一次请求并取回响应体；网络出错、接口报错都拿不到，原因留给调用方。 */
    private fun post(payload: String, url: String): Post {
        val bytes = payload.toByteArray(Charsets.UTF_8)
        val connection = try {
            openConnection(url).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                doOutput = true
                useCaches = false
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Authorization", "Bearer " + apiKey)
            }
        } catch (t: Throwable) {
            // 只打异常本身：请求头里的密钥不会出现在这里
            Log.w(TAG, "模型连接失败：" + t.message)
            coolDown()
            return Post(null, "连接失败：" + t.message, true)
        }
        try {
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                Log.w(TAG, "模型接口返回 HTTP " + code)
                if (code == 429) coolDown()
                return Post(null, "接口返回 HTTP " + code, code == 429 || code >= 500)
            }
            return Post(response, "", false)
        } catch (t: Throwable) {
            // 单次请求超时不算网络坏了：别的请求照常发
            Log.w(TAG, "模型调用失败：" + t.message)
            return Post(null, "调用失败：" + t.message, false)
        } finally {
            connection.disconnect()
        }
    }

    private fun coolDown() {
        val until = SystemClock.uptimeMillis() + COOLDOWN_MS
        if (until > cooldownUntil) cooldownUntil = until
    }

    companion object {
        private const val TAG = "AnchorNotes"
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 60_000

        /** 连接不上或者被限流后冷却多久再试。 */
        private const val COOLDOWN_MS = 10_000L
    }
}
