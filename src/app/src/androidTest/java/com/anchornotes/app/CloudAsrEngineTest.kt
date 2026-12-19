package com.anchornotes.app

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * 云端语音识别的测试：WAV 打包、请求体、分段上传、失败收尾都用假连接验，真实网络只能在真机上验。
 */
@RunWith(AndroidJUnit4::class)
class CloudAsrEngineTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun wavHeaderIsWellFormed() {
        val wav = WavPacker.pack(FloatArray(SAMPLE_RATE) { 0.5f })
        assertEquals(WavPacker.HEADER_BYTES + SAMPLE_RATE * 2, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(wav, 12, 4, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        val view = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(16, view.getInt(16)) // fmt 块长度
        assertEquals(1, view.getShort(20).toInt()) // PCM
        assertEquals(1, view.getShort(22).toInt()) // 单声道
        assertEquals(SAMPLE_RATE, view.getInt(24))
        assertEquals(SAMPLE_RATE * 2, view.getInt(28)) // 字节率
        assertEquals(2, view.getShort(32).toInt()) // 块对齐
        assertEquals(16, view.getShort(34).toInt()) // 位深
        assertEquals(SAMPLE_RATE * 2, view.getInt(40)) // 数据长度
        assertEquals((0.5f * 32767f).roundToInt(), view.getShort(WavPacker.HEADER_BYTES).toInt())
    }

    @Test
    fun parsesTextAndRejectsErrors() {
        assertEquals("你好，世界。", CloudAsrProtocol.parse("""{"text":"你好，世界。","duration":1.5}"""))
        assertNull(CloudAsrProtocol.parse("""{"type":"error","error":{"message":"bad"}}"""))
        assertNull(CloudAsrProtocol.parse("""{"text":"   "}"""))
        assertNull(CloudAsrProtocol.parse("不是 JSON"))
    }

    @Test
    fun segmentsAreUploadedAndJoined() {
        val connections = java.util.Collections.synchronizedList(ArrayList<FakeConnection>())
        val engine = CloudAsrEngine(context, ENDPOINT, "test-key", "asr-1.0") {
            FakeConnection(200, """{"text":"第""" + connections.size + """段","duration":10}""")
                .also { connections.add(it) }
        }
        try {
            feed(engine, 25)
            // 10 秒一段、相邻重叠 2 秒：0-10、8-18、16-25，最后一段只有 9 秒
            assertEquals("25 秒应该切成 10+10+9 三段", "第0段第1段第2段", engine.finish())
            assertEquals(3, connections.size)
            val first = connections[0]
            assertEquals("Bearer test-key", first.header("Authorization"))
            assertTrue(first.header("Content-Type").orEmpty().startsWith("multipart/form-data; boundary="))
            val body = String(first.requestBody, Charsets.ISO_8859_1)
            assertTrue(body.contains("name=\"model\""))
            assertTrue(body.contains("asr-1.0"))
            assertTrue(body.contains("name=\"response_format\""))
            assertTrue(body.contains("name=\"stream\""))
            assertTrue(body.contains("name=\"file\"; filename=\"audio.wav\""))
            assertTrue(body.contains("Content-Type: audio/wav"))
            // 一段正好 10 秒：WAV 头 44 字节加 160000 个采样
            assertTrue(body.contains("RIFF"))
            assertEquals(
                WavPacker.HEADER_BYTES + 10 * SAMPLE_RATE * 2,
                first.wavBytes(10 * SAMPLE_RATE).size,
            )
            assertEquals(
                WavPacker.HEADER_BYTES + 9 * SAMPLE_RATE * 2,
                connections[2].wavBytes(9 * SAMPLE_RATE).size,
            )
        } finally {
            engine.release()
        }
    }

    @Test
    fun failuresStopUploading() {
        var count = 0
        val engine = CloudAsrEngine(context, ENDPOINT, "test-key", "asr-1.0") {
            count++
            FakeConnection(500, """{"type":"error"}""")
        }
        try {
            feed(engine, 45)
            assertEquals("失败的这几段没有文字", "", engine.finish())
            assertEquals("连续失败三次后不再上传", 3, count)
        } finally {
            engine.release()
        }
    }

    @Test
    fun unconfiguredNeverUploads() {
        var count = 0
        val engine = CloudAsrEngine(context, ENDPOINT, "", "asr-1.0") {
            count++
            FakeConnection(200, "{}")
        }
        try {
            assertFalse(engine.configured())
            assertFalse(engine.available())
            feed(engine, 12)
            assertEquals("", engine.finish())
            assertEquals("没配密钥不该发请求", 0, count)
        } finally {
            engine.release()
        }
    }

    @Test
    fun resetClearsText() {
        val engine = CloudAsrEngine(context, ENDPOINT, "test-key", "asr-1.0") {
            FakeConnection(200, """{"text":"第一轮"}""")
        }
        try {
            feed(engine, 1)
            assertEquals("第一轮", engine.finish())
            engine.reset()
            assertEquals("换一轮后不该留着上一轮的文字", "", engine.finish())
        } finally {
            engine.release()
        }
    }

    @Test
    fun overlapIsRemovedWhenJoining() {
        val engine = scripted("今天我们讲微分中值定理", "微分中值定理的证明")
        try {
            feed(engine, 18)
            // 第二段开头重复的那几个字只留一份
            assertEquals("今天我们讲微分中值定理的证明", engine.finish())
        } finally {
            engine.release()
        }
    }

    @Test
    fun longSegmentStillJoinsAtItsHead() {
        val overlap = "拉格朗日中值定理"
        val fresh = "在闭区间上连续，在开区间上可导，那么至少存在一点使得导数等于零。"
        val engine = scripted("我们先看" + overlap, overlap + fresh + fresh)
        try {
            feed(engine, 18)
            // 新的一段比拼接时看的开头还长：重复的部分照样只留一份
            assertEquals("我们先看" + overlap + fresh + fresh, engine.finish())
        } finally {
            engine.release()
        }
    }

    @Test
    fun segmentsThatDoNotOverlapAreJustConcatenated() {
        val engine = scripted("第一段讲完了", "第二段另起一个话题")
        try {
            feed(engine, 18)
            assertEquals("第一段讲完了第二段另起一个话题", engine.finish())
        } finally {
            engine.release()
        }
    }

    @Test
    fun onSegmentReportsEachNewSegment() {
        val engine = scripted("第一段内容", "第一段内容第二段内容")
        val seen = java.util.Collections.synchronizedList(ArrayList<String>())
        engine.onSegment = { seen.add(it) }
        try {
            feed(engine, 18)
            assertEquals("第一段内容第二段内容", engine.finish())
            // 回调在识别线程里发：等它把最后一段也报上来
            awaitCondition { seen.size == 2 }
            assertEquals(listOf("第一段内容", "第二段内容"), seen.toList())
        } finally {
            engine.release()
        }
    }

    @Test
    fun pureOverlapTailIsNotSent() {
        val responses = arrayOf("第一段讲完了", "第一段讲完了还有一点")
        val next = AtomicInteger(0)
        val connections = java.util.Collections.synchronizedList(ArrayList<FakeConnection>())
        val engine = CloudAsrEngine(context, ENDPOINT, "test-key", "asr-1.0") {
            val text = responses[minOf(next.getAndIncrement(), responses.size - 1)]
            FakeConnection(200, """{"text":"$text"}""").also { connections.add(it) }
        }
        try {
            // 正好 18 秒：第二段发完，缓冲里只剩 2 秒重叠，再发一遍只会重复
            feed(engine, 18)
            assertEquals("第一段讲完了还有一点", engine.finish())
            assertEquals("只剩重叠的尾巴不该再发", 2, connections.size)
        } finally {
            engine.release()
        }
    }

    /** 每次请求按顺序回一句话；用完了就回最后一句。 */
    private fun scripted(vararg texts: String): CloudAsrEngine {
        val next = AtomicInteger(0)
        return CloudAsrEngine(context, ENDPOINT, "test-key", "asr-1.0") {
            val text = texts[minOf(next.getAndIncrement(), texts.size - 1)]
            FakeConnection(200, """{"text":"$text"}""")
        }
    }

    /** 最多等两秒，直到条件成立。 */
    private fun awaitCondition(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 2_000L
        while (!condition() && SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(20)
        }
    }

    /** 按 0.1 秒一块喂 [seconds] 秒的静音。 */
    private fun feed(engine: AsrEngine, seconds: Int) {
        val chunk = FloatArray(SAMPLE_RATE / 10) { 0.1f }
        repeat(seconds * 10) { engine.accept(chunk) }
    }

    /** 顶替真实连接：记下请求头和请求体，按预设的状态码回一个响应。 */
    private class FakeConnection(
        private val status: Int,
        private val response: String,
    ) : HttpURLConnection(URL(ENDPOINT)) {

        private val body = ByteArrayOutputStream()
        private val headers = LinkedHashMap<String, String>()

        val requestBody: ByteArray get() = body.toByteArray()

        fun header(name: String): String? = headers[name]

        /** 请求体里跟在这个标记后面的 WAV 数据：[samples] 个采样。 */
        fun wavBytes(samples: Int): ByteArray {
            val all = requestBody
            val marker = "Content-Type: audio/wav\r\n\r\n".toByteArray(Charsets.US_ASCII)
            var start = -1
            for (i in 0..all.size - marker.size) {
                if (all.copyOfRange(i, i + marker.size).contentEquals(marker)) {
                    start = i + marker.size
                    break
                }
            }
            check(start >= 0) { "请求体里没有音频文件" }
            return all.copyOfRange(start, start + WavPacker.HEADER_BYTES + samples * 2)
        }

        override fun connect() {
            connected = true
        }

        override fun disconnect() {
            connected = false
        }

        override fun usingProxy(): Boolean = false

        override fun setRequestProperty(key: String, value: String) {
            headers[key] = value
        }

        override fun getOutputStream(): OutputStream = body

        override fun getResponseCode(): Int = status

        override fun getInputStream(): InputStream = response.byteInputStream(Charsets.UTF_8)

        override fun getErrorStream(): InputStream = response.byteInputStream(Charsets.UTF_8)
    }

    private companion object {
        const val ENDPOINT = "https://cloud.test/v1/speech_to_text"
    }
}
