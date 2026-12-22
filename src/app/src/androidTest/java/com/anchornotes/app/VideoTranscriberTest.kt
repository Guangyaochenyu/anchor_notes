package com.anchornotes.app

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 用真实的 a.mp4 验证"解码音轨 → 重采样 → 喂模型"这条链路：
 * 两个离线模型同时加载、同时转写，直到都出字为止。
 */
@RunWith(AndroidJUnit4::class)
class VideoTranscriberTest {

    @Test
    fun twoModelsTranscribeVideoAudio() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        // 视频放在测试包里：应用包不再内置视频
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val started = SystemClock.uptimeMillis()
        val specs = ModelCatalog.offline
        val texts = arrayOfNulls<String>(specs.size)
        val engines = specs.map { AsrEngines.create(it, assets) }
        val transcribers = engines.indices.map { i ->
            VideoTranscriber(
                VideoSource(testContext, null, VIDEO_ASSET).open(), // 每个转写器独占一份
                engines[i],
                START_US,
                { SystemClock.uptimeMillis() - started },
                { text -> texts[i] = text },
            )
        }
        val threads = transcribers.mapIndexed { i, transcriber ->
            Thread { transcriber.run() }.apply {
                name = "video-asr-test-$i"
                start()
            }
        }
        try {
            var waited = 0L
            while (waited < MAX_RUN_MS && texts.any { it.isNullOrBlank() }) {
                Thread.sleep(1000)
                waited += 1000
            }
            transcribers.forEach { it.stop(drain = false) }
            threads.forEach { it.join(JOIN_TIMEOUT_MS) }
        } finally {
            transcribers.forEach { it.stop(drain = false) }
            engines.forEach { it.release() }
        }
        for (i in texts.indices) {
            val text = texts[i].orEmpty()
            Log.i(TAG, "[${specs[i].label}] -> $text")
            assertTrue("${specs[i].label} 没有转写出内容", text.isNotBlank())
        }
    }

    private companion object {
        const val TAG = "VideoTranscriberTest"
        const val START_US = 0L
        const val MAX_RUN_MS = 90_000L
        const val JOIN_TIMEOUT_MS = 30_000L
    }
}
