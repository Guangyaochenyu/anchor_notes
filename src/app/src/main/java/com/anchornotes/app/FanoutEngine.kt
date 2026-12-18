package com.anchornotes.app

/**
 * 把 [EngineFanout] 包装成一个识别引擎，交给只管解码的转写器用。
 *
 * 视频里的音轨只解码一次，再由分发器喂给八路各自去识别。
 * 之前每路各开一个转写器，等于同一个视频解码八遍：八路都在抢 CPU，
 * 束搜索宽的那几路会明显掉队。
 *
 * 文本不走这个类的返回值：分发器按路回调，[accept] 和 [finish] 都返回空串。
 */
class FanoutEngine(private val fanout: EngineFanout) : AsrEngine {

    /** 一个分片交给分发器，识别在八路各自的线程里进行。 */
    override fun accept(samples: FloatArray): String {
        fanout.feed(samples)
        return ""
    }

    /** 音频结束：等各路把队列吃空并取回尾部，尾部文本由分发器按路回调。 */
    override fun finish(): String {
        fanout.finish()
        return ""
    }

    /** 开始新一轮：启动各路线程并清空上一轮的内容。 */
    override fun reset() {
        fanout.start()
    }

    /** 直接停下，不取尾部。 */
    override fun release() {
        fanout.stop()
    }
}
