package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.PI
import kotlin.math.sin

/** 验证音轨重采样：输出采样率、频率、幅度，以及输出奈奎斯特频率以上的成分被滤掉。 */
@RunWith(AndroidJUnit4::class)
class AudioResamplerTest {

    private fun tone(rate: Int, channels: Int, seconds: Int, hz: Double, amplitude: Double): ShortArray {
        val frames = rate * seconds
        return ShortArray(frames * channels) {
            val t = (it / channels).toDouble() / rate
            (sin(2 * PI * hz * t) * amplitude * 32767).toInt().toShort()
        }
    }

    private fun resample(rate: Int, channels: Int, pcm: ShortArray): FloatArray {
        val resampler = AudioResampler(rate, channels)
        return resampler.process(pcm, pcm.size) + resampler.finish()
    }

    private fun zeroCrossings(samples: FloatArray): Int {
        var count = 0
        for (i in 1 until samples.size) {
            if ((samples[i - 1] < 0f) != (samples[i] < 0f)) count++
        }
        return count
    }

    @Test
    fun sineAt44100Stereo() {
        val out = resample(44100, 2, tone(44100, 2, 2, 1000.0, 0.5))
        assertEquals(SAMPLE_RATE * 2.0, out.size.toDouble(), 24.0)
        assertEquals(4000.0, zeroCrossings(out).toDouble(), 30.0)
        assertEquals(0.5f, out.maxOrNull() ?: 0f, 0.03f)
    }

    @Test
    fun sineAt48000Mono() {
        val out = resample(48000, 1, tone(48000, 1, 2, 1000.0, 0.5))
        assertEquals(SAMPLE_RATE * 2.0, out.size.toDouble(), 4.0)
        assertEquals(4000.0, zeroCrossings(out).toDouble(), 20.0)
        assertEquals(0.5f, out.maxOrNull() ?: 0f, 0.03f)
    }

    @Test
    fun keepsDcLevel() {
        val pcm = ShortArray(44100 * 2) { (0.25 * 32767).toInt().toShort() }
        val out = resample(44100, 2, pcm)
        out.copyOfRange(out.size / 4, out.size * 3 / 4).forEach {
            assertEquals(0.25f, it, 0.01f)
        }
    }

    @Test
    fun rejectsAboveNyquist() {
        // 12 kHz 在 16 kHz 输出里会混叠到 4 kHz，必须在重采样时被滤掉
        val out = resample(44100, 2, tone(44100, 2, 2, 12000.0, 0.5))
        // 开头结尾是信号突然出现和消失的瞬态，只看中间一段
        val middle = out.copyOfRange(out.size / 20, out.size * 19 / 20)
        val peak = middle.maxOrNull() ?: 0f
        assertTrue("12 kHz 残留过大：$peak", peak < 0.03f)
    }

    @Test
    fun silenceStaysSilent() {
        val out = resample(44100, 2, ShortArray(44100 * 2))
        assertEquals(SAMPLE_RATE.toDouble(), out.size.toDouble(), 24.0)
        out.forEach { assertEquals(0f, it, 1e-6f) }
    }
}
