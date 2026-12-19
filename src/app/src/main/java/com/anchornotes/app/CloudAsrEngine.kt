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
 * 相邻两段重叠 [OVERLAP_SECONDS] 秒：切口处的字两边各识别一次，拼接时把重复的去掉，不会漏字。
 * 攒够一段就丢给工作线程去发，[accept] 不等网络：转写线程和录音线程都不会被网络往返卡住。
 * 连续失败 [MAX_FAILURES] 次就停止上传，免得每段都去撞一次超时。
 */
class CloudAsrEngine(
    context: Context?,
    private val endpoint: String = CloudConfig.asrEndpoint,
    private val apiKey: String = CloudConfig.apiKey,
    private val model: String = CloudConfig.asrModel,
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

    /** 每识别完一段就回调一次：这一段新增的文字（去重之后）。界面拿它显示最新一行。 */
    @Volatile
    var onSegment: ((String) -> Unit)? = null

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
                    // 留最后一段重叠：下一段从它接着攒，切口处的字两边都能识别到
                    System.arraycopy(buffer, buffer.size - OVERLAP_SAMPLES, buffer, 0, OVERLAP_SAMPLES)
                    buffered = OVERLAP_SAMPLES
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
            if (failures < MAX_FAILURES && buffered > 0 && shouldSendTailLocked()) {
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

    /**
     * 尾巴要不要发：只剩重叠那么长的尾巴时，它整段都是上一段已经识别过的内容，再发只会重复。
     * 但一段都没发过的话（音频本来就短），再短也要发。
     */
    private fun shouldSendTailLocked(): Boolean =
        buffered > OVERLAP_SAMPLES || (text.isEmpty() && queue.isEmpty() && inFlight == 0)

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
            var added = ""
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
                        val merged = join(text.toString(), recognized)
                        added = merged.substring(text.length)
                        text.setLength(0)
                        text.append(merged)
                    }
                }
                lock.notifyAll()
            }
            if (added.isNotEmpty()) onSegment?.invoke(added)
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

    /**
     * 把新一段接到已有文本后面，去掉重叠部分重复的字。
     *
     * 两段识别出来的标点、个别字常常不一样，所以只比字和数字，也不要求整段对上：
     * 只要交界处有一段够长的公共文字，就把后一段到那里为止的部分去掉。
     */
    private fun join(prev: String, cur: String): String {
        if (prev.isEmpty()) return cur
        val a = letters(prev.takeLast(JOIN_LIMIT))
        // 只看新一段的开头：重叠只可能出现在交界处，这样算出来的下标也正好是原串里的位置
        val b = letters(cur.take(JOIN_LIMIT))
        val block = longestCommonBlock(a.first, b.first)
        val aStart = block.first
        val bStart = block.second
        val size = block.third
        if (size < MIN_OVERLAP_CHARS) return prev + cur
        if (aStart + size < a.first.size - EDGE_SLACK) return prev + cur
        if (bStart > EDGE_SLACK) return prev + cur
        val cut = b.second[bStart + size - 1] + 1
        return prev + cur.substring(cut)
    }

    /** 只留字和数字：返回字符，以及它们在原串里的位置。 */
    private fun letters(s: String): Pair<MutableList<Char>, MutableList<Int>> {
        val chars = ArrayList<Char>()
        val index = ArrayList<Int>()
        for (i in s.indices) {
            if (s[i].isLetterOrDigit()) {
                chars.add(s[i])
                index.add(i)
            }
        }
        return chars to index
    }

    /** 最长公共块：它在 a 里的起点、在 b 里的起点、长度。 */
    private fun longestCommonBlock(a: List<Char>, b: List<Char>): Triple<Int, Int, Int> {
        if (a.isEmpty() || b.isEmpty()) return Triple(0, 0, 0)
        val dp = Array(a.size + 1) { IntArray(b.size + 1) }
        var best = 0
        var bestA = 0
        var bestB = 0
        for (i in a.indices.reversed()) {
            for (j in b.indices.reversed()) {
                if (a[i] != b[j]) continue
                val size = dp[i + 1][j + 1] + 1
                dp[i][j] = size
                if (size > best) {
                    best = size
                    bestA = i
                    bestB = j
                }
            }
        }
        return Triple(bestA, bestB, best)
    }

    private companion object {
        const val TAG = "AnchorNotes"

        /** 一段多长：太短请求太密、太长出字慢，10 秒是个折中。 */
        const val SEGMENT_SECONDS = 10
        const val SEGMENT_SAMPLES = SAMPLE_RATE * SEGMENT_SECONDS

        /** 相邻两段重叠这么多：切口处的字两边各识别一次，拼接时去重。 */
        const val OVERLAP_SECONDS = 2
        const val OVERLAP_SAMPLES = SAMPLE_RATE * OVERLAP_SECONDS

        /** 拼接时前后各看这么多字。 */
        const val JOIN_LIMIT = 60

        /** 交界处的公共文字至少这么长，才认为是同一段话重叠。 */
        const val MIN_OVERLAP_CHARS = 3

        /** 公共块离交界处最多允许多少个字。 */
        const val EDGE_SLACK = 3

        const val MAX_FAILURES = 3
        const val TICK_MS = 200L
        const val CONNECT_TIMEOUT_MS = 8_000
        const val READ_TIMEOUT_MS = 30_000
        const val FINISH_WAIT_MS = 40_000L
    }
}
