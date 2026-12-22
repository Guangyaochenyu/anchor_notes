package com.anchornotes.app

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodec.BufferInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * 把视频里的音轨解码出来，按播放进度喂给一个识别引擎。
 * 每个模型一个实例、各自一个线程，一个模型卡住不会拖累另外两个。
 *
 * [playbackMs] 返回视频当前的播放位置；线程只在播放位置追上音频时间后才喂数据，
 * 这样转写和画面基本同步。调用 [stop] 后线程退出：drain=true 时先把剩余音频全部喂完
 * （视频播完时用），否则直接收尾。
 *
 * [source] 由本类独占，并在 [run] 结束时关闭。三个线程必须各开一份：
 * 共用同一个 fd 时，MediaExtractor 创建时会互相踩文件偏移，实测有线程直接打不开、
 * 或者打开后轨道列表是空的。
 *
 * 边下边播的时候数据是一段一段来的：读到当前末尾不算完，
 * 只要视频还在下，就等它下一点、换个解码器接着读。
 */
class VideoTranscriber(
    private val source: VideoSource.Handle,
    private val engine: AsrEngine,
    private val startUs: Long,
    private val playbackMs: () -> Long,
    private val onText: (String) -> Unit,
    private val onDone: () -> Unit = {},
    /** 每喂完一个 0.1 秒分片回调一次：第几个分片、喂完后的全文。用来对齐各路的文本。 */
    private val onChunk: (Int, String) -> Unit = { _, _ -> },
) {

    private enum class Mode { RUNNING, DRAIN, STOPPED }

    @Volatile
    private var mode = Mode.RUNNING

    fun stop(drain: Boolean = false) {
        mode = if (drain) Mode.DRAIN else Mode.STOPPED
    }

    /** 在当前线程里跑完解码与转写。 */
    fun run() {
        // 识别要跟上播放：优先级高于千问的推理线程
        Process.setThreadPriority(Process.THREAD_PRIORITY_DISPLAY)
        var extractor: MediaExtractor? = null
        var codec: MediaCodec? = null
        var text = ""
        try {
            extractor = openExtractor()
            if (extractor == null) {
                Log.w(TAG, "视频音轨打开失败")
                return
            }
            val track = findAudioTrack(extractor)
            if (track < 0) {
                Log.w(TAG, "视频里没有音轨")
                return
            }
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val mime = format.getString(MediaFormat.KEY_MIME)
            if (mime == null) {
                Log.w(TAG, "音轨没有 MIME 类型")
                return
            }
            try {
                format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            } catch (_: Throwable) {
            }
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            engine.reset()
            var chunkIndex = 0
            val info = BufferInfo()
            var resampler: AudioResampler? = null
            var pending = FloatArray(CHUNK_SAMPLES * 2)
            var pendingSize = 0
            var pendingTimeUs = -1L
            var inputDone = false
            var outputDone = false
            // 最后一次喂进去的样本时间：数据读完了要靠它接着读
            var lastTimeUs = -1L

            while (mode != Mode.STOPPED && !outputDone) {
                val ex = extractor ?: break
                val cd = codec ?: break
                if (!inputDone) {
                    val inIndex = cd.dequeueInputBuffer(CODEC_TIMEOUT_US)
                    if (inIndex >= 0) {
                        val buffer = cd.getInputBuffer(inIndex)
                        val size = if (buffer == null) -1 else ex.readSampleData(buffer, 0)
                        if (size < 0) {
                            // 读到当前末尾了。视频还在下的话：等它下一点，换个解码器接着读。
                            val resumed = reopen(ex, cd, lastTimeUs)
                            if (resumed != null) {
                                // 旧解码器已经扔了，这个 buffer 还不还回去都无所谓
                                try {
                                    cd.queueInputBuffer(inIndex, 0, 0, 0, 0)
                                } catch (_: Throwable) {
                                }
                                extractor = resumed.first
                                codec = resumed.second
                                continue
                            }
                            cd.queueInputBuffer(
                                inIndex,
                                0,
                                0,
                                0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            lastTimeUs = ex.sampleTime
                            cd.queueInputBuffer(inIndex, 0, size, lastTimeUs, 0)
                            ex.advance()
                        }
                    }
                }

                val outIndex = cd.dequeueOutputBuffer(info, CODEC_TIMEOUT_US)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val out = cd.outputFormat
                        val rate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        val channels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        resampler = AudioResampler(rate, channels)
                        Log.i(TAG, "音轨：$rate Hz，$channels 声道")
                    }

                    outIndex >= 0 -> {
                        if (info.size > 0 && resampler != null) {
                            val buffer = cd.getOutputBuffer(outIndex)
                            if (buffer != null) {
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val shorts = buffer.asShortBuffer()
                                val count = shorts.remaining()
                                val pcm = ShortArray(count)
                                shorts.get(pcm)
                                val samples = resampler.process(pcm, count)
                                if (samples.isNotEmpty() && pendingTimeUs < 0L) {
                                    pendingTimeUs = info.presentationTimeUs
                                }
                                pending = append(pending, pendingSize, samples)
                                pendingSize += samples.size
                            }
                        }
                        cd.releaseOutputBuffer(outIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            outputDone = true
                        }
                    }
                }

                // 攒够 0.1 秒、等播放位置追上后再喂给引擎
                if (pendingSize >= CHUNK_SAMPLES) {
                    if (!awaitPlayback(pendingTimeUs)) break
                    val updated = feed(pending, pendingSize)
                    pendingSize = 0
                    pendingTimeUs = -1L
                    onChunk(chunkIndex++, updated)
                    if (updated != text) {
                        text = updated
                        onText(text)
                    }
                }
            }

            // 视频播完时把剩下的音频喂完，再取回尾部还没定稿的内容
            if (mode == Mode.DRAIN && pendingSize > 0) {
                val updated = feed(pending, pendingSize)
                onChunk(chunkIndex++, updated)
                if (updated != text) {
                    text = updated
                    onText(text)
                }
            }
            val tail = try {
                engine.finish()
            } catch (t: Throwable) {
                text
            }
            if (tail != text) {
                onText(tail)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "视频转写中断：${t.message}")
        } finally {
            try {
                codec?.stop()
            } catch (_: Throwable) {
            }
            try {
                codec?.release()
            } catch (_: Throwable) {
            }
            try {
                extractor?.release()
            } catch (_: Throwable) {
            }
            try {
                source.close()
            } catch (_: Throwable) {
            }
            // 线程结束：调用方据此把尾部文本定稿
            onDone()
        }
    }

    /**
     * 数据暂时读完了，但视频还在下：等一会儿，重新打开音轨接着读。
     *
     * 返回新的 extractor 和 codec；不等了或者打不开就返回 null（旧的还能用）。
     */
    private fun reopen(
        oldExtractor: MediaExtractor,
        oldCodec: MediaCodec,
        atUs: Long,
    ): Pair<MediaExtractor, MediaCodec>? {
        // 视频还在下才等
        if (!source.hasMore()) return null
        var waited = 0L
        while (waited < MORE_WAIT_MS) {
            if (mode == Mode.STOPPED) return null
            SystemClock.sleep(MORE_POLL_MS)
            waited += MORE_POLL_MS
            if (!source.hasMore()) return null
        }
        // 等到了：新开一份音轨
        val ex = openExtractor() ?: return null
        val track = findAudioTrack(ex)
        if (track < 0) {
            releaseQuietly(ex)
            return null
        }
        ex.selectTrack(track)
        val format = ex.getTrackFormat(track)
        val mime = format.getString(MediaFormat.KEY_MIME)
        if (mime == null) {
            releaseQuietly(ex)
            return null
        }
        try {
            format.setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
        } catch (_: Throwable) {
        }
        try {
            ex.seekTo(atUs.coerceAtLeast(0L), MediaExtractor.SEEK_TO_CLOSEST_SYNC)
        } catch (_: Throwable) {
        }
        val decoder = try {
            MediaCodec.createDecoderByType(mime)
        } catch (t: Throwable) {
            releaseQuietly(ex)
            return null
        }
        try {
            decoder.configure(format, null, null, 0)
            decoder.start()
        } catch (t: Throwable) {
            try {
                decoder.release()
            } catch (_: Throwable) {
            }
            releaseQuietly(ex)
            return null
        }
        // 新的起来了，旧的才扔
        try {
            oldCodec.stop()
        } catch (_: Throwable) {
        }
        try {
            oldCodec.release()
        } catch (_: Throwable) {
        }
        releaseQuietly(oldExtractor)
        Log.i(TAG, "接着读：从 " + atUs / 1000L + " ms 继续")
        return Pair(ex, decoder)
    }

    private fun releaseQuietly(extractor: MediaExtractor?) {
        try {
            extractor?.release()
        } catch (_: Throwable) {
        }
    }

    /**
     * 打开音轨。创建过程串行化，失败或读不到音频流就重试几次。
     * 返回的 extractor 已经确认里面有音频流。
     */
    private fun openExtractor(): MediaExtractor? {
        for (attempt in 1..OPEN_ATTEMPTS) {
            val extractor = try {
                synchronized(EXTRACTOR_LOCK) {
                    val created = MediaExtractor()
                    source.applyTo(created)
                    created
                }
            } catch (t: Throwable) {
                Log.w(TAG, "第 $attempt 次打开音轨失败：${t.message}")
                null
            }
            if (extractor != null) {
                if (findAudioTrack(extractor) >= 0) return extractor
                Log.w(TAG, "第 $attempt 次打开的音轨里没有音频流")
                releaseQuietly(extractor)
            }
            if (attempt < OPEN_ATTEMPTS) SystemClock.sleep(RETRY_SLEEP_MS)
        }
        return null
    }

    /** 等播放位置追上 [timeUs]；被停止时返回 false，被要求 drain 时立即返回 true。 */
    private fun awaitPlayback(timeUs: Long): Boolean {
        val target = timeUs / 1000L
        while (mode == Mode.RUNNING) {
            if (playbackMs() + LEAD_MS >= target) return true
            SystemClock.sleep(PACE_SLEEP_MS)
        }
        return mode == Mode.DRAIN
    }

    private fun feed(buffer: FloatArray, size: Int): String = try {
        engine.accept(buffer.copyOf(size))
    } catch (t: Throwable) {
        ""
    }

    private fun append(buffer: FloatArray, size: Int, samples: FloatArray): FloatArray {
        val needed = size + samples.size
        if (needed <= buffer.size) {
            System.arraycopy(samples, 0, buffer, size, samples.size)
            return buffer
        }
        val grown = buffer.copyOf(needed)
        System.arraycopy(samples, 0, grown, size, samples.size)
        return grown
    }

    private fun findAudioTrack(extractor: MediaExtractor): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return -1
    }

    private companion object {
        const val TAG = "AnchorNotes"
        const val CHUNK_SAMPLES = SAMPLE_RATE / 10 // 0.1 秒
        const val CODEC_TIMEOUT_US = 10_000L
        const val LEAD_MS = 300L
        const val PACE_SLEEP_MS = 20L
        const val OPEN_ATTEMPTS = 3
        const val RETRY_SLEEP_MS = 200L
        /** 数据读完了但还在下：最多等这么久。 */
        const val MORE_WAIT_MS = 10_000L
        const val MORE_POLL_MS = 500L

        /** MediaExtractor 的创建要一个一个来。 */
        val EXTRACTOR_LOCK = Any()
    }
}
