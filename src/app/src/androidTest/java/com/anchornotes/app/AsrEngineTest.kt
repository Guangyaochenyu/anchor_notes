package com.anchornotes.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.k2fsa.sherpa.onnx.WaveReader
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 模拟器没有可注入的麦克风音频，这里用测试 APK 里的音频直接喂给识别引擎，
 * 验证离线模型能从 assets 加载并转写。
 */
@RunWith(AndroidJUnit4::class)
class AsrEngineTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val modelAssets = instrumentation.targetContext.assets
    private val testAssets = instrumentation.context.assets

    private fun recognize(wavName: String): String {
        val wave = WaveReader.readWaveFromAsset(testAssets, wavName)
        check(wave.sampleRate == SAMPLE_RATE) { "测试音频应为 16 kHz，实际 " + wave.sampleRate }
        val engine = AsrEngines.create(ModelCatalog.chinese, modelAssets)
        return try {
            val chunk = SAMPLE_RATE / 10
            var offset = 0
            while (offset < wave.samples.size) {
                val end = minOf(offset + chunk, wave.samples.size)
                engine.accept(wave.samples.copyOfRange(offset, end))
                offset = end
            }
            engine.finish()
        } finally {
            engine.release()
        }
    }

    @Test
    fun chineseModelOnChineseAudio() {
        val text = recognize("zh.wav")
        Log.i(TAG, "[" + ModelCatalog.chinese.label + "] zh.wav -> " + text)
        assertTrue("对 zh.wav 没有识别出内容", text.isNotBlank())
    }

    private companion object {
        const val TAG = "AsrEngineTest"
    }
}
