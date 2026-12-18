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
 * MiniMax 语音识别：把音频切成段上传到云端，识别结果按顺序拼起来。
 *
 * 接口不收音频流，也不收没有容器的裸 PCM，所以这里自己攒够 [SEGMENT_SECONDS] 秒、包成 WAV 再上传。
 * 攒够一段就丢给工作线程去发，[accept] 不等网络：转写线程和录音线程都不会被网络往返卡住。
 * 连续失败 [MAX_FAILURES] 次就停止上传，免得每段都去撞一次超时。
 */
class CloudAsrEngine(
    context: Context?,
    private val endpoint: String = CloudConfig.asrEndpoint,
    private val apiKey: String = CloudConfig.apiKey,
    private val model: String = CloudConfig.asrModel,
    /** 怎么开连接；测试用它顶替真实网络。 */
    private val openConnection: (String) -> HttpURLConnection = {
        URL(it).openConnection() as HttpURLConnection
    },
) : AsrEngine {

    private val appContext = context?.applicationContext
    private val lock = Object()
    private val queue = ArrayDeque<FloatArray>()
    private val buffer = FloatArray(SEGMENT_SAMPLES)
    private val text = StringBuilder()

    /** 缓冲里已经攒了多少采样。 */
    private var buffered = 0

    /** 正在上传的段数：[finish] 要等它归零。 */
    private var inFlight = 0

    /** 连续失败次数。 */
    private var failures = 0

    /** 换一轮识别就加一，旧请求的结果全部作废。 */
    private var generation = 0

    @Volatile
    private var running = true

    private var worker: Thread? = null

    /** 配了密钥和地址才会真的发请求。 */
    fun configured(): Boolean = apiKey.isNotEmpty() && endpoint.isNotEmpty()

    /** 当前有没有能用的网络。没有上下文时（测试）不做判断。 */
    fun online(): Boolean {
        val manager = appContext?.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    fun available(): Boolean = configured() && online()

    override fun accept(samples: FloatArray): String {
        synchronized(lock) {
            if (failures >= MAX_FAILURES) return text.toString()
            var offset = 0
            while (offset < samples.size) {
                val take = minOf(buffer.size - buffered, samples.size - offset)
                System.arraycopy(samples, offset, buffer, buffered, take)
                buffered += take
                offset += take
                if (buffered == buffer.size) {
                    queue.addLast(buffer.copyOf())
                    buffered = 0
                }
            }
            startWorkerLocked()
            lock.notifyAll()
            return text.toString()
        }
    }

    /** 音频结束：把缓冲里剩下的也发出去，等在飞的请求都回来再返回完整文本。 */
    override fun finish(): String {
        synchronized(lock) {
            if (failures < MAX_FAILURES && buffered > 0) {
                queue.addLast(buffer.copyOf(buffered))
                buffered = 0
            }
            startWorkerLocked()
            lock.notifyAll()
            val deadline = SystemClock.uptimeMillis() + FINISH_WAIT_MS
            while ((queue.isNotEmpty() || inFlight > 0) && SystemClock.uptimeMillis() < deadline) {
                lock.wait(50)
            }
            return text.toString()
        }
    }

    override fun reset() {
        synchronized(lock) {
            generation++
            queue.clear()
            buffered = 0
            text.setLength(0)
            failures = 0
        }
    }

    override fun release() {
        running = false
        synchronized(lock) {
            queue.clear()
            lock.notifyAll()
        }
        val thread = worker
        worker = null
        thread?.join(1500)
    }

    private fun startWorkerLocked() {
        if (!running || worker != null) return
        worker = Thread { loop() }.apply {
            isDaemon = true
            name = "cloud-asr"
            start()
        }
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
        while (running) {
            var generation = 0
            val segment = synchronized(lock) {
                if (queue.isEmpty()) {
                    lock.wait(TICK_MS)
                    null
                } else {
                    inFlight++
                    generation = this.generation
                    queue.removeFirst()
                }
            } ?: continue
            val recognized = try {
                upload(segment)
            } catch (t: Throwable) {
                // 只打异常本身：请求头里的密钥不会出现在这里
                Log.w(TAG, "云端语音识别失败", t)
                null
            }
            synchronized(lock) {
                inFlight--
                if (generation == this.generation) {
                    if (recognized == null) {
                        failures++
                        if (failures >= MAX_FAILURES) {
                            Log.w(TAG, "连续失败 " + failures + " 次，停止上传")
                            queue.clear()
                        }
                    } else {
                        failures = 0
                        text.append(recognized)
                    }
                }
                lock.notifyAll()
            }
        }
    }

    /** 把一段音频包成 WAV 上传，取回识别出的文字；没配密钥、HTTP 出错、接口报错或没有文字都返回 null。 */
    private fun upload(samples: FloatArray): String? {
        if (!configured()) return null
        val boundary = "AnchorNotes" + SystemClock.uptimeMillis()
        val body = Multipart.build(boundary, model, "audio.wav", WavPacker.pack(samples))
        val connection = openConnection(endpoint).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            useCaches = false
            setRequestProperty("Authorization", "Bearer " + apiKey)
            setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary)
        }
        try {
            connection.setFixedLengthStreamingMode(body.size)
            connection.outputStream.use { it.write(body) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                Log.w(TAG, "语音识别接口返回 HTTP " + code)
                return null
            }
            return CloudAsrProtocol.parse(response)
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val TAG = "AnchorNotes"

        /** 一段多长：太短请求太密、太长出字慢，10 秒是个折中。 */
        const val SEGMENT_SECONDS = 10
        const val SEGMENT_SAMPLES = SAMPLE_RATE * SEGMENT_SECONDS

        const val MAX_FAILURES = 3
        const val TICK_MS = 200L
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 30_000
        const val FINISH_WAIT_MS = 40_000L
    }
}
