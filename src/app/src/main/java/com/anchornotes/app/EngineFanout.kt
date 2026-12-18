package com.anchornotes.app

import android.os.Process
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.atomic.AtomicIntegerArray

/**
 * 把同一段音频喂给多路识别引擎：每路一条线程、一个有界队列。
 *
 * 麦克风只有一个采集线程，八路各自慢慢吃，互不拖累。某一路跟不上时丢掉它最老的分片：
 * 宁可缺一段，也别让采集线程卡住（卡住就等于所有人都丢音频）。
 * 第一路是界面要显示的那一路，线程优先级更高。
 */
class EngineFanout(
    private val engines: List<AsrEngine>,
    /** 每喂完一个分片回调一次：第几路、第几个分片、这一路的全文。 */
    private val onChunk: (Int, Int, String) -> Unit = { _, _, _ -> },
    /** 全文变了才回调：第几路、这一路的全文。 */
    private val onText: (Int, String) -> Unit = { _, _ -> },
    /** [finish] 收尾完成（各路尾部都取回来了）时回调一次。 */
    private val onDone: () -> Unit = {},
) {

    private class Chunk(val index: Int, val samples: FloatArray)

    private val lock = Object()
    private val queues = Array(engines.size) { ArrayDeque<Chunk>() }
    private val dropped = IntArray(engines.size)
    private val finished = AtomicIntegerArray(engines.size)
    private val workers = arrayOfNulls<Thread>(engines.size)
    private var nextIndex = 0

    @Volatile
    private var feeding = false

    @Volatile
    private var stopping = false

    /** 启动各路线程并清空引擎里上一轮的内容。 */
    fun start() {
        feeding = true
        stopping = false
        for (i in engines.indices) {
            try {
                engines[i].reset()
            } catch (t: Throwable) {
                Log.w(TAG, "第 " + i + " 路重置失败：" + t.message)
            }
            val thread = Thread { loop(i) }.apply {
                isDaemon = true
                name = "fanout-asr-" + i
                start()
            }
            workers[i] = thread
        }
    }

    /** 把一个分片放进每一路的队列。[samples] 会被复制一份，调用方之后可以随便改。 */
    fun feed(samples: FloatArray) {
        if (!feeding) return
        val chunk = Chunk(nextIndex++, samples.copyOf())
        synchronized(lock) {
            for (i in queues.indices) {
                val queue = queues[i]
                if (queue.size >= MAX_QUEUE) {
                    queue.removeFirst()
                    dropped[i]++
                }
                queue.addLast(chunk)
            }
            lock.notifyAll()
        }
    }

    /**
     * 音频结束：等各路把队列吃空，再取回尾部还没定稿的内容。
     * 最多等 [timeoutMs]；没吃空的那些路不再取尾部，保留现有文本。
     */
    fun finish(timeoutMs: Long = FINISH_WAIT_MS) {
        synchronized(lock) {
            feeding = false
            lock.notifyAll()
        }
        joinAll(timeoutMs)
        for (i in engines.indices) {
            if (finished.get(i) == 0) {
                Log.w(TAG, "第 " + i + " 路没跟上，丢掉 " + dropped[i] + " 个分片，尾部不再取回")
                continue
            }
            val tail = try {
                engines[i].finish()
            } catch (t: Throwable) {
                Log.w(TAG, "第 " + i + " 路收尾失败：" + t.message)
                ""
            }
            if (tail.isNotEmpty()) onText(i, tail)
        }
        onDone()
    }

    /** 直接停下：不取尾部，也不回调 [onDone]。 */
    fun stop(timeoutMs: Long = STOP_WAIT_MS) {
        stopping = true
        synchronized(lock) {
            feeding = false
            for (queue in queues) queue.clear()
            lock.notifyAll()
        }
        joinAll(timeoutMs)
    }

    /** 等各路线程退出；[timeoutMs] 是每一路最多等的时间。 */
    fun joinAll(timeoutMs: Long) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        for (i in workers.indices) {
            val thread = workers[i] ?: continue
            val remaining = deadline - SystemClock.uptimeMillis()
            if (remaining <= 0) return
            try {
                thread.join(remaining)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private fun loop(index: Int) {
        Process.setThreadPriority(
            if (index == 0) Process.THREAD_PRIORITY_DISPLAY else Process.THREAD_PRIORITY_DEFAULT,
        )
        val engine = engines[index]
        var last = ""
        while (!stopping) {
            val chunk = synchronized(lock) {
                while (queues[index].isEmpty()) {
                    if (!feeding) return@synchronized null
                    lock.wait(TICK_MS)
                }
                queues[index].removeFirst()
            } ?: break
            val text = try {
                engine.accept(chunk.samples)
            } catch (t: Throwable) {
                Log.w(TAG, "第 " + index + " 路识别失败：" + t.message)
                ""
            }
            onChunk(index, chunk.index, text)
            if (text != last) {
                last = text
                onText(index, text)
            }
        }
        finished.set(index, 1)
    }

    private companion object {
        const val TAG = "AnchorNotes"
        const val TICK_MS = 200L

        /** 每路最多攒多少个分片（0.1 秒一个）：攒满 30 秒还没吃完就开始丢最老的。 */
        const val MAX_QUEUE = 300
        const val FINISH_WAIT_MS = 8_000L
        const val STOP_WAIT_MS = 3_000L
    }
}
