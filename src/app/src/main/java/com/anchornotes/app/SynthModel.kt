package com.anchornotes.app

/**
 * 一个文本模型该怎么调用：地址和请求体的写法。
 *
 * 实测出来的情况：
 * - MiniMax-M3 在 /v1/chat/completions 上带 thinking 才真正关得掉思考
 *   （0 思考 token，每块 1–1.7 秒）。
 * - MiniMax-M3.1-Flash 关不掉：那样写接口直接回 400，说它要 adaptive thinking，
 *   只能把思考等级调低。好处是它自己会按题目的难易决定想多少，
 *   预算给够就不会再出现"思考用光预算、正文被截断"。
 * - M4 不接受关思考的写法，M2.5 关了还在想、正文里还会带 think 标签，
 *   所以那两个走 chatcompletion_v2，只把思考等级调到 low。
 */
internal class SynthModel(
    val name: String,
    val endpoint: String,
    /** 请求里带 thinking 关掉思考：只有 M3 认这个写法。 */
    val thinkingOff: Boolean = false,
    /**
     * 思考等级：low（省，快）等等。
     * 空串表示不传这个参数——那就是用模型自己的默认思考强度
     * （接口只认 low/medium/high/xhigh/max，不认 default）。
     */
    val reasoningEffort: String = "low",
) {
    /** 请求体按 chat/completions 的写法（max_tokens），还是 chatcompletion_v2 的写法（max_completion_tokens）。 */
    val chat: Boolean get() = endpoint.trimEnd('/').endsWith("/chat/completions")
}

internal object SynthModels {

    const val CHAT = "https://api.minimax.cn/v1/chat/completions"
    const val V2 = "https://api.minimax.cn/v1/text/chatcompletion_v2"

    /** 点标题在这几个模型里轮换；第一个是默认。 */
    val CHOICES = listOf(
        SynthModel("MiniMax-M3", CHAT, thinkingOff = true),
        SynthModel("MiniMax-M3.1-Flash", CHAT),
        SynthModel("MiniMax-M4", V2),
        SynthModel("MiniMax-M2.5", V2),
    )

    /**
     * [name] 怎么调用。[endpointOverride] 不为空时用它当地址（比如走自己的代理）；
     * 请求体的写法按地址决定：/chat/completions 用 max_tokens，别的用 chatcompletion_v2 那套。
     *
     * 只有表里明确标了 thinkingOff 的模型才会带 thinking 去关思考：
     * M3.1-Flash 那样写会被接口拒掉，所以它只能调思考等级。
     */
    fun of(name: String, endpointOverride: String = "", reasoningEffort: String = ""): SynthModel {
        val known = CHOICES.firstOrNull { it.name == name }
        val endpoint = endpointOverride.ifEmpty { known?.endpoint ?: CloudConfig.DEFAULT_ENDPOINT }
        val chat = endpoint.trimEnd('/').endsWith("/chat/completions")
        val effort = reasoningEffort.ifEmpty { known?.reasoningEffort ?: "low" }
        val off = known?.thinkingOff == true && chat
        return SynthModel(name, endpoint, off, effort)
    }

    /**
     * 最强的一路：低置信度复核用它。
     *
     * 原来是 M4、思考等级 medium：它的思考经常把输出预算吃光，正文被截断。
     * 换成 M3.1-Flash：思考是自适应的，预算给够就够用，截断的毛病没有了。
     */
    fun strongest(endpointOverride: String = ""): SynthModel =
        of("MiniMax-M3.1-Flash", endpointOverride, "low")

    /** 点标题换模型：轮换到下一个。 */
    fun next(current: String): String {
        val index = CHOICES.indexOfFirst { it.name == current }
        return CHOICES[(index + 1) % CHOICES.size].name
    }
}
