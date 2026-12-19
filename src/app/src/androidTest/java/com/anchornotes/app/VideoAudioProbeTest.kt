package com.anchornotes.app

import android.media.MediaCodec
import android.media.MediaCodec.BufferInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.sqrt

/**
 * 两个与视频音轨有关的回归检查：
 * 1. 多个线程各自打开一份 fd、同时创建 MediaExtractor，全部都能读到音视频轨道
 *    （共用一个 fd 时会有线程拿到空轨道列表，转写线程会静默地一个字都不出）。
 * 2. a.mp4 开头几分钟确实有声音，排除"片头静音导致不出字"。
 */
@RunWith(AndroidJUnit4::class)
class VideoAudioProbeTest {

    @Test
    fun independentExtractors() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val results = arrayOfNulls<String>(THREADS)
        val trackCounts = IntArray(THREADS)
        val threads = (0 until THREADS).map { i ->
            Thread {
                try {
                    val source = assets.openFd(VIDEO_ASSET)
                    val extractor = MediaExtractor()
                    extractor.setDataSource(source.fileDescriptor, source.startOffset, source.length)
                    trackCounts[i] = extractor.trackCount
                    val tracks = (0 until extractor.trackCount).map {
                        extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)
                    }
                    results[i] = "ok tracks=$tracks"
                    extractor.release()
                    source.close()
                } catch (t: Throwable) {
                    results[i] = "FAIL ${t.javaClass.simpleName}: ${t.message}"
                }
            }.apply {
                name = "probe-extractor-$i"
                start()
            }
        }
        threads.forEach { it.join() }
        results.forEachIndexed { i, r -> Log.i(TAG, "extractor[$i] = $r") }
        for (i in 0 until THREADS) {
            assertEquals("第 $i 个 extractor 没有读到音视频轨道", 2, trackCounts[i])
        }
    }

    @Test
    fun audioEnergy() {
        val assets = InstrumentationRegistry.getInstrumentation().targetContext.assets
        val source = assets.openFd(VIDEO_ASSET)
        val extractor = MediaExtractor()
        extractor.setDataSource(source.fileDescriptor, source.startOffset, source.length)
        val track = (0 until extractor.trackCount).first {
            (extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")
        }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val mime = format.getString(MediaFormat.KEY_MIME)!!
        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(format, null, null, 0)
        codec.start()

        val energy = DoubleArray(SECONDS)
        val counts = IntArray(SECONDS)
        val info = BufferInfo()
        var inputDone = false
        var outputDone = false
        while (!outputDone) {
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(CODEC_TIMEOUT_US)
                if (inIndex >= 0) {
                    val buffer = codec.getInputBuffer(inIndex)
                    val size = if (buffer == null) -1 else extractor.readSampleData(buffer, 0)
                    if (size < 0) {
                        codec.queueInputBuffer(inIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    } else {
                        codec.queueInputBuffer(inIndex, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val outIndex = codec.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
            if (outIndex >= 0) {
                if (info.size > 0) {
                    val buffer = codec.getOutputBuffer(outIndex)
                    if (buffer != null) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val shorts = buffer.asShortBuffer()
                        val second = (info.presentationTimeUs / 1_000_000L).toInt()
                        if (second in 0 until SECONDS) {
                            var sum = 0.0
                            val n = shorts.remaining()
                            for (i in 0 until n) {
                                val v = shorts.get(i).toDouble()
                                sum += v * v
                            }
                            energy[second] += sum
                            counts[second] += n
                        }
                    }
                }
                codec.releaseOutputBuffer(outIndex, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
            }
        }
        codec.stop()
        codec.release()
        extractor.release()
        source.close()

        val rms = IntArray(SECONDS) { i ->
            if (counts[i] == 0) -1 else sqrt(energy[i] / counts[i]).toInt()
        }
        for (start in 0 until SECONDS step 20) {
            val line = (start until minOf(start + 20, SECONDS)).joinToString(" ") { "%5d".format(rms[it]) }
            Log.i(TAG, "rms[$start..] $line")
        }
        val loud = (0 until SECONDS).filter { rms[it] > LOUD_THRESHOLD }
        Log.i(TAG, "有声秒数=${loud.size}/$SECONDS 首段=${loud.take(12)}")
        assertTrue("前 $SECONDS 秒几乎都是静音", loud.size > SECONDS / 2)
    }

    private companion object {
        const val TAG = "VideoProbe"
        const val THREADS = 6
        const val SECONDS = 240
        const val LOUD_THRESHOLD = 500
        const val CODEC_TIMEOUT_US = 10_000L
    }
}
