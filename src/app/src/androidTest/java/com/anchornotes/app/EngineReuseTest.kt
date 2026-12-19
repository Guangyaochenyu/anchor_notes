package com.anchornotes.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.k2fsa.sherpa.onnx.WaveReader
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 回归测试：同一个引擎连着跑两轮（第一轮 finish()，第二轮 reset() 后再喂音频）。
 *
 * 流式模型的 stream 在 finish() 之后输入已经结束，原生层再收到 acceptWaveform
 * 会抛 C++ 异常并 abort 整个进程；视频每播一次就换一轮转写，必然走到这条路。
 */
@RunWith(AndroidJUnit4::class)
class EngineReuseTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val modelAssets = instrumentation.targetContext.assets
    private val testAssets = instrumentation.context.assets

    @Test
    fun everyEngineSurvivesSecondRound() {
        val wave = WaveReader.readWaveFromAsset(testAssets, "zh.wav")
        check(wave.sampleRate == SAMPLE_RATE) { "测试音频应为 16 kHz，实际 ${wave.sampleRate}" }
        for (spec in ModelCatalog.offline) {
            val engine = AsrEngines.create(spec, modelAssets)
            try {
                val first = runRound(engine, wave.samples)
                engine.reset()
                val second = runRound(engine, wave.samples)
                Log.i(TAG, "[${spec.label}] 第一轮 -> $first")
                Log.i(TAG, "[${spec.label}] 第二轮 -> $second")
                assertTrue("${spec.label} 第一轮没有识别出内容", first.isNotBlank())
                assertTrue("${spec.label} 第二轮没有识别出内容", second.isNotBlank())
            } finally {
                engine.release()
            }
        }
    }

    private fun runRound(engine: AsrEngine, samples: FloatArray): String {
        val chunk = SAMPLE_RATE / 10
        var offset = 0
        while (offset < samples.size) {
            val end = minOf(offset + chunk, samples.size)
            engine.accept(samples.copyOfRange(offset, end))
            offset = end
        }
        return engine.finish()
    }

    private companion object {
        const val TAG = "EngineReuseTest"
    }
}
