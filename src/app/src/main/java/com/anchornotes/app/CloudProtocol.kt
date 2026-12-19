package com.anchornotes.app

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToInt

/** 云端接口的地址、模型和密钥。密钥只写在 local.properties，编译进 BuildConfig，源码里不出现。 */
internal object CloudConfig {

    /** 没指定模型时用的地址和模型：M3 在这个地址上关得掉思考。 */
    const val DEFAULT_ENDPOINT = SynthModels.CHAT
    const val DEFAULT_MODEL = "MiniMax-M3"
    const val DEFAULT_ASR_ENDPOINT = "https://api.minimax.cn/v1/speech_to_text"
    const val DEFAULT_ASR_MODEL = "asr-1.0"

    val apiKey: String get() = BuildConfig.MINIMAX_API_KEY.trim()
    /** 文本模型地址的覆盖：留空就按模型规格里的地址。 */
    val endpoint: String get() = BuildConfig.MINIMAX_ENDPOINT.trim()
    val model: String get() = BuildConfig.MINIMAX_MODEL.trim().ifEmpty { DEFAULT_MODEL }
    val asrEndpoint: String get() = BuildConfig.MINIMAX_ASR_ENDPOINT.trim().ifEmpty { DEFAULT_ASR_ENDPOINT }
    val asrModel: String get() = BuildConfig.MINIMAX_ASR_MODEL.trim().ifEmpty { DEFAULT_ASR_MODEL }
}

/** 语音识别接口的响应解析。成功时返回识别出的文字，接口报错或没有文字时返回 null。 */
internal object CloudAsrProtocol {

    fun parse(response: String): String? {
        val root = try {
            JSONObject(response)
        } catch (t: Throwable) {
            return null
        }
        // 出错时是 OpenAI 风格的信封：{"type":"error","error":{...}}
        if (root.optString("type", "") == "error") return null
        val text = root.optString("text", "")
        return if (text.isBlank()) null else text
    }
}

/**
 * 把 16 kHz 单声道 PCM 包成 WAV。接口不收没有容器的裸 PCM。
 * 采样值是 -1..1 的浮点数，这里量化成 16 位小端。
 */
internal object WavPacker {

    const val HEADER_BYTES = 44

    fun pack(samples: FloatArray, sampleRate: Int = SAMPLE_RATE): ByteArray {
        val dataBytes = samples.size * 2
        val out = ByteArray(HEADER_BYTES + dataBytes)
        val view = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        view.put("RIFF".toByteArray(Charsets.US_ASCII))
        view.putInt(36 + dataBytes)
        view.put("WAVE".toByteArray(Charsets.US_ASCII))
        view.put("fmt ".toByteArray(Charsets.US_ASCII))
        view.putInt(16) // fmt 块长度
        view.putShort(1) // PCM
        view.putShort(1) // 单声道
        view.putInt(sampleRate)
        view.putInt(sampleRate * 2) // 字节率
        view.putShort(2) // 块对齐
        view.putShort(16) // 位深
        view.put("data".toByteArray(Charsets.US_ASCII))
        view.putInt(dataBytes)
        for (sample in samples) {
            val value = (sample * 32767f).roundToInt().coerceIn(-32768, 32767)
            view.putShort(value.toShort())
        }
        return out
    }
}

/** 拼 multipart/form-data 请求体：三个普通字段加一个音频文件。 */
internal object Multipart {

    fun build(
        boundary: String,
        model: String,
        fileName: String,
        file: ByteArray,
    ): ByteArray {
        val head = StringBuilder()
        head.append(field(boundary, "model", model))
        head.append(field(boundary, "response_format", "json"))
        head.append(field(boundary, "stream", "false"))
        head.append("--").append(boundary).append("\r\n")
        head.append("Content-Disposition: form-data; name=\"file\"; filename=\"")
            .append(fileName).append("\"\r\n")
        head.append("Content-Type: audio/wav\r\n\r\n")
        val headBytes = head.toString().toByteArray(Charsets.UTF_8)
        val tailBytes = ("\r\n--" + boundary + "--\r\n").toByteArray(Charsets.UTF_8)
        val out = ByteArray(headBytes.size + file.size + tailBytes.size)
        System.arraycopy(headBytes, 0, out, 0, headBytes.size)
        System.arraycopy(file, 0, out, headBytes.size, file.size)
        System.arraycopy(tailBytes, 0, out, headBytes.size + file.size, tailBytes.size)
        return out
    }

    private fun field(boundary: String, name: String, value: String): String =
        "--" + boundary + "\r\n" +
            "Content-Disposition: form-data; name=\"" + name + "\"\r\n\r\n" +
            value + "\r\n"
}
