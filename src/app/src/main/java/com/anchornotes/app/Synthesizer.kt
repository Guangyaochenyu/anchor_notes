package com.anchornotes.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.net.HttpURLConnection
import java.net.URL

/**
 * 综合调度：每个文本框一个 [SynthSession]，共用一条请求线程和一条渲染线程。
 *
 * 请求线程只发 MiniMax M4，一次只发一条；渲染线程把会话最新的对比结果算出来交给界面，
 * 主线程只管贴上去。失败或超时就跳过，并冷却一段时间，免得每一步都去撞一次超时。
 */
class Synthesizer(
    context: Context,
    private val endpoint: String = CloudConfig.endpoint,
    private val apiKey: String = CloudConfig.apiKey,
    private val model: String = CloudConfig.model,
    /** 怎么开连接；测试用它顶替真实网络。 */
    private val openConnection: (String) -> HttpURLConnection = {
        URL(it).openConnection() as HttpURLConnection
    },
) {

    private val appContext = context.applicationContext
    private val lock = Object()
    private val queue = ArrayDeque<SynthSession>()
    private val sessions = ArrayList<SynthSession>()

    /** 渲染队列：同一个会话只留一条，渲染线程永远画最新的内容。 */
    private val renderLock = Object()
    private val renderQueue = ArrayDeque<SynthSession>()

    /** 术语表：按读音给每一步找出可能用到的专业名词。 */
    @Volatile
    private var terms: TermBank? = null

    @Volatile
    private var running = false

    @Volatile
    private var renderRunning = true

    @Volatile
    private var cooldownUntil = 0L

    private var worker: Thread? = null
    private var renderer: Thread? = null

    fun newSession(paths: PathTexts, onRender: (List<DiffSpan>) -> Unit): SynthSession {
        val session = SynthSession(this, paths, onRender)
        synchronized(lock) { sessions.add(session) }
        return session
    }

    /** 词库就绪后调用：开始处理各会话排队的请求。 */
    fun start(terms: TermBank) {
        useTerms(terms)
        if (running) return
        running = true
        worker = Thread { loop() }.apply {
            isDaemon = true
            name = "synth"
            start()
        }
    }

    /** 停止请求线程和渲染线程。 */
    fun stop() {
        running = false
        renderRunning = false
        synchronized(lock) { lock.notifyAll() }
        synchronized(renderLock) { renderLock.notifyAll() }
        val thread = worker
        worker = null
        thread?.join(1500)
        val renderThread = renderer
        renderer = null
        renderThread?.join(1500)
    }

    /** 只换词库，不启动请求线程（测试用）。 */
    internal fun useTerms(terms: TermBank) {
        this.terms = terms
    }

    /** 配了密钥和地址才会真的发请求。 */
    fun configured(): Boolean = apiKey.isNotEmpty() && endpoint.isNotEmpty()

    /** 当前有没有能用的网络。 */
    fun online(): Boolean {
        val manager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun available(): Boolean =
        configured() && online() && SystemClock.uptimeMillis() >= cooldownUntil

    internal fun request(session: SynthSession) {
        synchronized(lock) {
            if (!queue.contains(session)) queue.addLast(session)
            lock.notifyAll()
        }
    }

    /** 请求重新渲染一个会话：交给渲染线程，不占调用线程。 */
    internal fun requestRender(session: SynthSession) {
        if (!renderRunning) return
        synchronized(renderLock) {
            if (!renderQueue.contains(session)) renderQueue.addLast(session)
            if (renderer == null) {
                renderer = Thread { renderLoop() }.apply {
                    isDaemon = true
                    name = "render-prep"
                    start()
                }
            }
            renderLock.notifyAll()
        }
    }

    internal fun drop(session: SynthSession) {
        synchronized(lock) { queue.remove(session) }
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        while (running) {
            val session = synchronized(lock) {
                if (queue.isEmpty()) {
                    lock.wait(TICK_MS)
                    null
                } else {
                    queue.removeFirst()
                }
            }
            if (session == null) {
                tickIdle()
                continue
            }
            val request = session.nextRequest() ?: continue
            run(request)
        }
    }

    /**
     * 发一次请求并把结果交给会话。
     * [skipNetworkCheck] 只给测试用：模拟器没有外网，测的是协议而不是连通性。
     */
    internal fun run(request: SynthRequest, skipNetworkCheck: Boolean = false) {
        if (!skipNetworkCheck && !available()) {
            // 没配密钥、没联网或刚失败过：这一段先按原文留着（灰色），等下一步再试
            request.session.onFailure(request)
            return
        }
        val started = SystemClock.uptimeMillis()
        val result = try {
            call(request)
        } catch (t: Throwable) {
            // 只打异常本身：请求头里的密钥不会出现在这里
            Log.w(TAG, "综合调用失败", t)
            null
        }
        if (result == null) {
            cooldownUntil = SystemClock.uptimeMillis() + COOLDOWN_MS
            request.session.onFailure(request)
        } else {
            cooldownUntil = 0L
            Log.i(TAG, "综合完成，耗时 " + (SystemClock.uptimeMillis() - started) + " ms")
            request.session.onResult(request, result)
        }
    }

    /** 队列空了：看看有没有会话在等"停顿"触发。 */
    private fun tickIdle() {
        val now = SystemClock.uptimeMillis()
        val snapshot = synchronized(lock) { ArrayList(sessions) }
        for (session in snapshot) {
            if (session.wantsIdleRun(now)) request(session)
        }
    }

    /** 渲染线程：把会话最新的对比结果算出来交给界面，主线程只管贴上去。 */
    private fun renderLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
        while (renderRunning) {
            val session = synchronized(renderLock) {
                if (renderQueue.isEmpty()) {
                    renderLock.wait(TICK_MS)
                    null
                } else {
                    renderQueue.removeFirst()
                }
            } ?: continue
            try {
                session.emitRender()
            } catch (t: Throwable) {
                Log.w(TAG, "渲染准备失败：" + t.message)
            }
        }
    }

    /**
     * 发一次请求并取回结果；HTTP 出错、接口报错、没有正文或正文拆不出内容都返回 null。
     *
     * 词库：这一轮第一次发请求上传全部词库，之后只上传模型判断出的那个领域里、
     * 按读音和这段文字对得上的候选词；领域还没判断出来就继续上传全部。
     */
    private fun call(request: SynthRequest): SynthResult? {
        if (!configured()) return null
        val bank = terms
        val domain = request.domain
        val chosen = if (request.first || domain == null) {
            bank?.all().orEmpty()
        } else {
            bank?.candidates(request.base, CANDIDATE_LIMIT, domain).orEmpty()
        }
        request.terms = chosen
        val payload = SynthProtocol.body(request.base, request.references, chosen, model)
            .toByteArray(Charsets.UTF_8)
        val connection = openConnection(endpoint).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            useCaches = false
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Authorization", "Bearer " + apiKey)
        }
        try {
            connection.setFixedLengthStreamingMode(payload.size)
            connection.outputStream.use { it.write(payload) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                Log.w(TAG, "综合接口返回 HTTP " + code)
                return null
            }
            val content = SynthProtocol.content(response) ?: return null
            return SynthProtocol.split(content)
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TAG = "AnchorNotes"
        const val TICK_MS = 300L
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 60_000
        const val COOLDOWN_MS = 30_000L

        /** 判断出领域之后，每次最多附多少个按读音对得上的候选词。 */
        const val CANDIDATE_LIMIT = 40
    }
}
