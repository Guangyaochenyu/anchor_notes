package com.anchornotes.app

/**
 * 一个文本模型该怎么调用：地址和请求体的写法。
 *
 * 实测只有 MiniMax-M3 在 /v1/chat/completions 上带 thinking 才真正关得掉思考
 * （0 思考 token，每块 1–1.7 秒）；M4 不接受这个写法，M2.5 关了还在想、正文里还会带 think 标签。
 * 所以那两个走 chatcompletion_v2，只把思考等级调到 low。
 */
internal class SynthModel(
    val name: String,
    val endpoint: String,
    /** 请求里带 thinking 关掉思考。 */
    val thinkingOff: Boolean,
) {
    /** 请求体按 chat/completions 的写法（max_tokens），还是 chatcompletion_v2 的写法（max_completion_tokens）。 */
    val chat: Boolean get() = endpoint.trimEnd('/').endsWith("/chat/completions")
}

internal object SynthModels {

    const val CHAT = "https://api.minimax.cn/v1/chat/completions"
    const val V2 = "https://api.minimax.cn/v1/text/chatcompletion_v2"

    /** 点标题在这几个模型里轮换；第一个是默认。 */
    val CHOICES = listOf(
        SynthModel("MiniMax-M3", CHAT, true),
        SynthModel("MiniMax-M4", V2, false),
        SynthModel("MiniMax-M2.5", V2, false),
    )

    /**
     * [name] 怎么调用。[endpointOverride] 不为空时用它当地址（比如走自己的代理）；
     * 请求体的写法按地址决定：/chat/completions 用 max_tokens，别的用 chatcompletion_v2 那套。
     * M4 不接受关思考的写法，换了地址也一样不关。
     */
    fun of(name: String, endpointOverride: String = ""): SynthModel {
        val known = CHOICES.firstOrNull { it.name == name }
        val endpoint = endpointOverride.ifEmpty { known?.endpoint ?: CloudConfig.DEFAULT_ENDPOINT }
        val chat = endpoint.trimEnd('/').endsWith("/chat/completions")
        return SynthModel(name, endpoint, chat && name != "MiniMax-M4")
    }

    /** 点标题换模型：轮换到下一个。 */
    fun next(current: String): String {
        val index = CHOICES.indexOfFirst { it.name == current }
        return CHOICES[(index + 1) % CHOICES.size].name
    }
}
