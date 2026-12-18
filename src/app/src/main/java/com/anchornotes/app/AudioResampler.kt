package com.anchornotes.app

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 把解码出来的 PCM（16 位、交织、任意采样率和声道数）转成识别引擎要的 16 kHz 单声道 float。
 * 多声道先平均成单声道，再用加窗 sinc 多相滤波器重采样，滤掉输出奈奎斯特频率以上的成分以免混叠。
 */
class AudioResampler(
    private val inputRate: Int,
    private val channels: Int,
    private val outputRate: Int = SAMPLE_RATE,
) {

    private val ratio = inputRate.toDouble() / outputRate
    private val phaseStep = gcd(inputRate, outputRate)
    private val phases = outputRate / phaseStep

    /** kernel[相位][抽头]：每个相位一排，长度 [taps]，各自归一化到和为 1。 */
    private val taps = 2 * ceilToInt(HALF_WIDTH_OUTPUT * ratio) + 1
    private val kernel = FloatArray(phases * taps)

    private var buffer = FloatArray(INITIAL_CAPACITY)
    private var size = 0

    /** buffer[0] 对应的输入绝对下标。 */
    private var baseIndex = 0L

    /** 下一个输出样本的位置 = 输出序号 × inputRate。 */
    private var position = 0L

    init {
        val half = (taps - 1) / 2
        for (p in 0 until phases) {
            val frac = p.toDouble() / phases
            var sum = 0.0
            for (k in 0 until taps) {
                // 输入样本到输出位置的距离，先按输入样本数算，再换算成输出样本数
                val x = (half - k + frac).toDouble()
                val value = sinc(x / ratio) * (0.5 + 0.5 * cos(PI * x / half))
                kernel[p * taps + k] = value.toFloat()
                sum += value
            }
            for (k in 0 until taps) {
                kernel[p * taps + k] /= sum.toFloat()
            }
        }
    }

    /** 追加 [count] 个交织的 16 位样本（count = 帧数 × 声道数），返回本次能重采样出来的样本。 */
    fun process(pcm: ShortArray, count: Int): FloatArray {
        append(downmix(pcm, count))
        return drain(end = false)
    }

    /** 输入结束时调用：把尾部也重采样出来（不足的按 0 补）。调用后不能再 [process]。 */
    fun finish(): FloatArray = drain(end = true)

    private fun downmix(pcm: ShortArray, count: Int): FloatArray {
        val frames = count / channels
        val mono = FloatArray(frames)
        if (channels == 1) {
            for (i in 0 until frames) {
                mono[i] = pcm[i] / 32768f
            }
        } else {
            for (i in 0 until frames) {
                var sum = 0
                for (c in 0 until channels) {
                    sum += pcm[i * channels + c]
                }
                mono[i] = sum / (channels * 32768f)
            }
        }
        return mono
    }

    private fun append(mono: FloatArray) {
        val needed = size + mono.size
        if (needed > buffer.size) {
            buffer = buffer.copyOf(maxOf(needed, buffer.size * 2))
        }
        System.arraycopy(mono, 0, buffer, size, mono.size)
        size += mono.size
    }

    private fun drain(end: Boolean): FloatArray {
        val half = (taps - 1) / 2
        val lastIndex = baseIndex + size - 1
        var out = FloatArray((size / ratio).toInt() + 16)
        var n = 0
        while (true) {
            val center = position / outputRate
            // 没结束时要等窗口右半边的样本到齐；结束时把窗口滑过最后一个样本就停
            if (if (end) center > lastIndex else center + half > lastIndex) break
            if (n == out.size) {
                out = out.copyOf(out.size * 2)
            }
            val phase = ((position % outputRate) / phaseStep).toInt()
            val start = (center - half - baseIndex).toInt()
            val offset = phase * taps
            var acc = 0f
            for (k in 0 until taps) {
                val index = start + k
                if (index in 0 until size) {
                    acc += buffer[index] * kernel[offset + k]
                }
            }
            out[n++] = acc
            position += inputRate
        }
        compact(firstNeededIndex(half))
        return out.copyOf(n)
    }

    /** 丢掉下一个输出样本再也用不到的旧样本。 */
    private fun compact(nextCenter: Long) {
        val drop = (nextCenter - baseIndex).toInt()
        if (drop <= 0) return
        val count = minOf(drop, size)
        if (count <= 0) return
        System.arraycopy(buffer, count, buffer, 0, size - count)
        size -= count
        baseIndex += count
    }

    /** 下一个输出样本用到的第一个输入样本下标。 */
    private fun firstNeededIndex(half: Int): Long = position / outputRate - half + 1

    private companion object {
        /** 滤波器半宽（输出样本数）：通带到约 7 kHz，阻带从约 9 kHz 开始。 */
        const val HALF_WIDTH_OUTPUT = 32.0
        const val INITIAL_CAPACITY = 8192

        fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)

        fun ceilToInt(value: Double): Int {
            val i = value.toInt()
            return if (value > i) i + 1 else i
        }

        fun sinc(x: Double): Double {
            if (x == 0.0) return 1.0
            val t = PI * x
            return sin(t) / t
        }
    }
}
