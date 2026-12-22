package com.anchornotes.app

import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 一个模型识别四次：用视频的一个片段同时喂给四种解码配置，音轨只解码一次。
 * 每一路都要出字，而且各路之间要有出入——没有出入就说明"四次"没有意义。
 */
@RunWith(AndroidJUnit4::class)
class EightPathAsrTest {

    @Test
    fun fourPathsTranscribeVideoSegment() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val started = SystemClock.uptimeMillis()
        val specs = ModelCatalog.fourPaths(ModelCatalog.chinese)
        assertTrue("要凑够四路", specs.size == 4)
        val texts = arrayOfNulls<String>(specs.size)
        val chunks = IntArray(specs.size)
        val engines = specs.map { AsrEngines.create(it, assets) }
        val fanout = EngineFanout(
            engines,
            { path, chunk, _ -> chunks[path] = chunk + 1 },
            { path, text -> texts[path] = text },
        )
        val transcriber = VideoTranscriber(
            source = VideoSource(InstrumentationRegistry.getInstrumentation().context, null, VIDEO_ASSET).open(),
            engine = FanoutEngine(fanout),
            startUs = START_US,
            playbackMs = { SystemClock.uptimeMillis() - started },
            onText = { _ -> }, // 文本由分发器按路回调
        )
        val thread = Thread { transcriber.run() }.apply {
            name = "video-asr-test"
            start()
        }
        try {
            var waited = 0L
            // 四路都出字不代表四路有出入：开头一两句很短，四种解码配置常常写出同一段文字。
            // 所以至少播满 MIN_RUN_MS，给差异出现的机会。
            while (waited < MAX_RUN_MS && (waited < MIN_RUN_MS || texts.any { it.isNullOrBlank() })) {
                Thread.sleep(1000)
                waited += 1000
            }
        } finally {
            transcriber.stop(drain = false)
            thread.join(JOIN_TIMEOUT_MS)
            engines.forEach { it.release() }
        }
        for (i in texts.indices) {
            val text = texts[i].orEmpty()
            Log.i(TAG, "[" + specs[i].label + "] 分片 " + chunks[i] + " -> " + text)
            assertTrue(specs[i].label + " 没有转写出内容", text.isNotBlank())
        }
        val distinct = texts.toSet()
        assertTrue("四路结果完全一样，解码配置没有带来差别", distinct.size >= 2)
    }

    private companion object {
        const val TAG = "EightPathAsrTest"
        const val START_US = 0L
        /** 至少播这么久再收手：太短了四路会写出同一段文字，测不出解码配置的差别。 */
        const val MIN_RUN_MS = 20_000L
        const val MAX_RUN_MS = 120_000L
        const val JOIN_TIMEOUT_MS = 60_000L
    }
}
