package com.anchornotes.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * 超长整理的提示词和请求体。单独放一个对象里，测试不用联网就能验。
 *
 * 短句校对一次只看一块，块和块之间接不上的毛病它看不见：同一个词前后写法不一致、
 * 指代不清、断句错位、重复的半句话。超长整理一次看一整批，专门收拾这些。
 */
internal object LongProtocol {

    private val RULES = listOf(
        "你是语音转写的整理员。输入是一段已经按短句校对过的文字，每一句单独看是通的，" +
            "连起来读可能有跨句的毛病：同一个词前后写法不一致、指代不清、断句错位、重复的半句话。\n" +
        "只输出整理后的全文，规则按顺序：\n" +
        "一、统一写法：同一个词在全文里前后不一致的，统一成通顺的那一种。\n" +
        "二、收拾跨句的毛病：前后矛盾的指代、明显读不通的衔接、重复的半句话，按上下文改通顺。\n" +
        "三、调整断句：句号、逗号放错位置导致语义混乱的，按整段的意思重新断。\n" +
        "四、其余内容逐字保留：不换同义词、不改人称和语气、不分段、不列清单、不加解释、不补写没有的内容。\n" +
        "五、行内 LaTeX 公式原样保留，不要拆开或改写。\n" +
        "边界：这段文字可能从句子中间开始、也在句子中间结束。输出只能包含这一段，不要补全句子。\n" +
        "直接输出整理后的文字，不要输出任何别的内容。"
    ).joinToString("")

    private val SYSTEM = RULES

    fun system(): String = SYSTEM

    /** 一次请求最多生成多少 token：正文之外留出思考的余量。 */
    fun maxTokens(shown: String, thinking: Boolean): Int =
        shown.length * 4 + if (thinking) SynthProtocol.THINK_BUDGET else SynthProtocol.PLAIN_BUDGET

    fun body(shown: String, spec: SynthModel): String {
        val user = StringBuilder().append("【原文】\n").append(shown).append('\n')
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", SYSTEM))
            .put(JSONObject().put("role", "user").put("content", user.toString()))
        val root = JSONObject()
            .put("model", spec.name)
            .put("messages", messages)
            .put("stream", false)
        if (spec.chat) {
            root.put("max_tokens", maxTokens(shown, !spec.thinkingOff))
            if (spec.thinkingOff) root.put("thinking", JSONObject().put("type", "disabled"))
        } else {
            root.put("max_completion_tokens", maxTokens(shown, true))
            root.put("reasoning_effort", "low")
        }
        return root.toString()
    }
}
