package com.anchornotes.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * 文本处理的提示词、请求体和响应解析。单独放一个对象里，测试不用联网就能验。
 *
 * 一次请求把两件事一起做完：按读音改错字、断句加标点，以及把读出来的数学式写成行内 LaTeX。
 * 提示词是实测出来的版本（规则加三个示例）：英文被听成汉字时直接采用参考，公式标得出来，
 * 正常的块一两秒就回。
 *
 * 采样参数（temperature、top_p）一律不传。关掉思考的写法用 max_tokens；
 * 还在思考的模型（chatcompletion_v2）思考会占掉一部分输出预算，用 max_completion_tokens 留足余量。
 */
internal object SynthProtocol {

    private const val RULES =
        "你是语音转写的校对员。输入是同一段音频的几路识别结果：【路径1】是主结果，界面显示的就是它；" +
            "【参考】是同一段音频用别的解码方式或云端语音识别得到的文本，只作参考。\n" +
            "只输出【路径1】这一段的校对结果，规则按顺序：\n" +
            "一、【路径1】整段是乱码、而某条【参考】是通顺的句子（常见于英文被听成了汉字）：直接采用那条参考。\n" +
            "二、否则以【路径1】为准，按读音纠正错别字：【术语表】里的词按表里的写法写；平卷舌、前后鼻音、" +
            "n 和 l 不分都要还原；几条参考里多数一致的写法优先；【路径1】漏掉、参考里同一位置有的术语要补进来。\n" +
            "三、断句加标点：句中用逗号或顿号，句末用句号、问号或感叹号；删掉明显重复的字词和杂音。\n" +
            "四、读出来的数学式写成行内 LaTeX，用 \$...\$ 包住（如 \$f(x)\$、\$x^2\$、\$f'(x)\$、\$\\frac{a}{b}\$、\$\\xi\$）；" +
            "单个字母不包，拿不准是不是公式的按原样保留。\n" +
            "五、其余内容逐字保留：不换同义词、不改人称和语气、不分段、不列清单、不加解释。\n" +
            "六、还要看画面：【板书】是老师当场写在画面上的板书，【画面】是课件画面上的印刷文字。\n" +
            "证据从强到弱是：板书 > 画面 > 参考 > 路径1自己的读音。\n" +
            "语音稿里和【板书】读音相同或相近的词，一律按板书上的写法；和板书对不上、但和【画面】对得上的，按画面的写法；\n" +
            "板书是手写的，机器也可能认错字，所以只在读音对得上时才采用板书的写法，对不上就按读音最接近的写法改。\n" +
            "边界：这段文字可能从句子中间开始、也在句子中间结束。输出只能包含这一段：" +
            "不要补全句子，不要把参考里这一段之外的字写进来，也不要只输出一部分。\n" +
            "拿不准的词按读音最接近的写法改，改不了就按原样保留。\n" +
            "直接输出校对后的文字，不要输出任何别的内容。"

    private const val EXAMPLES =
        "\n示例一（句子没说完就停，不补全）：\n" +
            "【路径1】今天我们来讲第四讲微分终止经理和导术\n" +
            "【参考】今天我们来讲第四讲微风中车经理和导术的应用分两部分\n" +
            "输出：今天我们来讲第四讲微分中值定理和导数\n" +
            "示例二（路径1 是乱码，参考里是通顺的外语）：\n" +
            "【路径1】好点我的我肯爱谁\n" +
            "【参考】Hello, world, what can I say?\n" +
            "输出：Hello, world, what can I say?\n" +
            "示例三（公式写成行内 LaTeX）：\n" +
            "【路径1】设函数f x在区间上连续则存在一点使得导数等于零\n" +
            "输出：设函数 \$f(x)\$ 在区间上连续，则存在一点使得导数等于零。"

    private const val SYSTEM = RULES + EXAMPLES

    /**
     * 追问用的提示词：只许根据笔记答，不许拿自己的知识补。
     */
    private const val ASK_SYSTEM =
        "你是这节课的助教。用户会问这节课里的问题，材料只有【课堂笔记】。\n" +
            "只根据笔记回答：笔记里写了的就照笔记说，并指出它在笔记的哪一条；" +
            "笔记里没写的就直说「笔记里没提到」，不要用自己的知识补。\n" +
            "回答简短：先给结论，再补一两句依据。\n" +
            "直接输出回答，不要输出任何别的内容。"

    /**
     * 翻译用的提示词：只输出译文，一段对一段。
     */
    private const val TRANSLATE_SYSTEM =
        "你是翻译。把给出的原文翻成要求的目标语言。\n" +
            "一段对一段，顺序不变，不要编号，不要解释，不要加别的内容。\n" +
            "专业术语（术语表里列出的）保持原样不翻；公式、代码、型号也保持原样。"

    /**
     * 复核用的提示词：比校对更强调逐字判断，因为送来的都是没把握的字。
     */
    private const val VERIFY_SYSTEM =
        "你是语音转写的复核员。输入是同一段音频的几路识别结果：【路径1】是第一路，界面显示的就是它；" +
            "【参考】是同一段音频用别的解码方式或云端语音识别得到的文本；【术语表】是可以用的专业词。\n" +
            "这一段里有些字识别得没有把握，你要逐字判断，并给出修正后的整段文字：\n" +
            "一、逐字看【路径1】：读音对得上、几条参考里多数一致的字保留；同音错字、口语里的省略、明显是噪声的字，改成对的写法。\n" +
            "二、【路径1】漏掉、参考里同一位置有的字要补进来。\n" +
            "三、【术语表】里的词按表里的写法写。\n" +
            "四、还要看画面：【板书】是老师当场写的板书，【画面】是课件上的印刷文字。\n" +
            "证据从强到弱是：板书 > 画面 > 参考 > 路径1自己的读音；语音稿里和板书读音对得上的，按板书写法。\n" +
            "五、其余内容逐字保留：不换同义词、不改人称和语气、不分段、不列清单、不加解释。\n" +
            "边界：这段文字可能从句子中间开始、也在句子中间结束。只输出这一段：不要补全句子，不要写解释。\n" +
            "直接输出修正后的文字，不要输出任何别的内容。"

    fun system(): String = SYSTEM

    fun verifySystem(): String = VERIFY_SYSTEM

    /**
     * 正文之外给思考留多少 token。
     * 实测正常的块思考只用一两百到四五百 token；乱码的块会一直想到把预算用光、最后没有正文。
     */
    const val THINK_BUDGET = 1536

    /** 关掉思考之后不用留思考的余量，留一点给标点和 LaTeX。 */
    const val PLAIN_BUDGET = 1024

    /** 复核用的思考预算：让模型多想一会儿再下判断。 */
    const val VERIFY_THINK_BUDGET = 4096

    /** 一次请求最多生成多少 token：正文之外留出思考的余量。 */
    fun maxTokens(base: String, thinking: Boolean): Int =
        base.length * 4 + if (thinking) THINK_BUDGET else PLAIN_BUDGET

    /** 复核请求的预算：思考给得多，正文也留得多。 */
    fun verifyTokens(base: String): Int = base.length * 6 + VERIFY_THINK_BUDGET

    /**
     * 画面上认出来的文字：板书和课件正文，放在请求的最前面。
     *
     * 模型先看到证据，再看原文，才知道该信谁。
     */
    private fun appendOcr(user: StringBuilder, ocr: OcrRefs) {
        if (ocr.empty) return
        if (ocr.board.isNotEmpty()) {
            user.append("【板书】\n").append(ocr.board.joinToString("、")).append('\n')
        }
        if (ocr.scene.isNotEmpty()) {
            user.append("【画面】\n").append(ocr.scene.joinToString("、")).append('\n')
        }
    }

    fun body(
        base: String,
        references: List<String>,
        terms: List<String>,
        spec: SynthModel,
        ocr: OcrRefs = OcrRefs.EMPTY,
    ): String {
        val user = StringBuilder()
        appendOcr(user, ocr)
        if (terms.isNotEmpty()) {
            user.append("【术语表】\n").append(terms.joinToString("、")).append('\n')
        }
        user.append("【路径1】\n").append(base).append('\n')
        for (reference in references) {
            val text = reference.trim()
            if (text.isEmpty()) continue
            user.append("【参考】\n").append(text).append('\n')
        }
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", SYSTEM))
            .put(JSONObject().put("role", "user").put("content", user.toString()))
        val root = JSONObject()
            .put("model", spec.name)
            .put("messages", messages)
            .put("stream", false)
        if (spec.chat) {
            root.put("max_tokens", maxTokens(base, !spec.thinkingOff))
            if (spec.thinkingOff) {
                root.put("thinking", JSONObject().put("type", "disabled"))
            } else if (spec.reasoningEffort.isNotEmpty()) {
                // M3.1-Flash 这类关不掉思考的模型，只能调等级
                root.put("reasoning_effort", spec.reasoningEffort)
            }
        } else {
            root.put("max_completion_tokens", maxTokens(base, true))
            root.put("reasoning_effort", spec.reasoningEffort)
        }
        return root.toString()
    }

    /**
     * 复核请求：低置信度的那一段送进来，让模型逐字判断并修正。
     * 思考等级用规格里的（复核走 default，让它多想），正文预算给得比平常宽。
     */
    fun verifyBody(
        base: String,
        references: List<String>,
        terms: List<String>,
        spec: SynthModel,
        ocr: OcrRefs = OcrRefs.EMPTY,
    ): String {
        val user = StringBuilder()
        appendOcr(user, ocr)
        if (terms.isNotEmpty()) {
            user.append("【术语表】\n").append(terms.joinToString("、")).append('\n')
        }
        user.append("【路径1】\n").append(base).append('\n')
        for (reference in references) {
            val text = reference.trim()
            if (text.isEmpty()) continue
            user.append("【参考】\n").append(text).append('\n')
        }
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", VERIFY_SYSTEM))
            .put(JSONObject().put("role", "user").put("content", user.toString()))
        val root = JSONObject()
            .put("model", spec.name)
            .put("messages", messages)
            .put("stream", false)
        if (spec.chat) {
            root.put("max_tokens", verifyTokens(base))
            if (spec.thinkingOff) {
                root.put("thinking", JSONObject().put("type", "disabled"))
            } else if (spec.reasoningEffort.isNotEmpty()) {
                root.put("reasoning_effort", spec.reasoningEffort)
            }
        } else {
            root.put("max_completion_tokens", verifyTokens(base))
            // 不传思考等级就是用模型自己的默认强度（接口不认 default 这个值）
            if (spec.reasoningEffort.isNotEmpty()) {
                root.put("reasoning_effort", spec.reasoningEffort)
            }
        }
        return root.toString()
    }

    /**
     * 追问请求：把这节课的笔记和问题一起送过去，让模型只根据笔记回答。
     *
     * 笔记是唯一的依据：不让它凭自己的知识编，
     * 答错了比「没答」更糟——用户分不清哪句是老师说的，哪句是模型编的。
     */
    fun askBody(question: String, context: String, spec: SynthModel): String {
        val user = StringBuilder()
        user.append("【课堂笔记】\n").append(context).append('\n')
        user.append("【问题】\n").append(question).append('\n')
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", ASK_SYSTEM))
            .put(JSONObject().put("role", "user").put("content", user.toString()))
        val root = JSONObject()
            .put("model", spec.name)
            .put("messages", messages)
            .put("stream", false)
        if (spec.chat) {
            root.put("max_tokens", 2048)
            if (spec.thinkingOff) {
                root.put("thinking", JSONObject().put("type", "disabled"))
            } else if (spec.reasoningEffort.isNotEmpty()) {
                root.put("reasoning_effort", spec.reasoningEffort)
            }
        } else {
            root.put("max_completion_tokens", 4096)
            if (spec.reasoningEffort.isNotEmpty()) {
                root.put("reasoning_effort", spec.reasoningEffort)
            }
        }
        return root.toString()
    }

    /**
     * 翻译请求：请求文本已经由 Translate 拼好了（说清翻什么、翻成什么、哪些词不许动），
     * 这里只负责把它包成一次请求。
     */
    fun translateBody(request: String, spec: SynthModel): String {
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", TRANSLATE_SYSTEM))
            .put(JSONObject().put("role", "user").put("content", request))
        val root = JSONObject()
            .put("model", spec.name)
            .put("messages", messages)
            .put("stream", false)
        if (spec.chat) {
            root.put("max_tokens", 4096)
            if (spec.thinkingOff) {
                root.put("thinking", JSONObject().put("type", "disabled"))
            } else if (spec.reasoningEffort.isNotEmpty()) {
                root.put("reasoning_effort", spec.reasoningEffort)
            }
        } else {
            root.put("max_completion_tokens", 8192)
            if (spec.reasoningEffort.isNotEmpty()) {
                root.put("reasoning_effort", spec.reasoningEffort)
            }
        }
        return root.toString()
    }

    /** 取出模型输出的正文；接口报错或没有正文时返回 null。 */
    fun content(response: String): String? {
        val root = try {
            JSONObject(response)
        } catch (t: Throwable) {
            return null
        }
        val base = root.optJSONObject("base_resp")
        if (base != null && base.optInt("status_code", 0) != 0) return null
        val choices = root.optJSONArray("choices") ?: return null
        val first = choices.optJSONObject(0) ?: return null
        val message = first.optJSONObject("message") ?: return null
        val text = message.optString("content", "")
        return if (text.isBlank()) null else text
    }

    /** 接口自报的报错（HTTP 200 但 base_resp.status_code 不为 0）："状态码 说明"；没有就返回 null。 */
    fun problem(response: String): String? {
        val root = try {
            JSONObject(response)
        } catch (t: Throwable) {
            return null
        }
        val base = root.optJSONObject("base_resp") ?: return null
        val code = base.optInt("status_code", 0)
        if (code == 0) return null
        return code.toString() + " " + base.optString("status_msg", "")
    }

    /** 模型为什么停下：预算用光了是 "length"。 */
    fun finishReason(response: String): String {
        val root = try {
            JSONObject(response)
        } catch (t: Throwable) {
            return ""
        }
        val choices = root.optJSONArray("choices") ?: return ""
        val first = choices.optJSONObject(0) ?: return ""
        return first.optString("finish_reason", "")
    }

    private const val THINK_OPEN = "<" + "think" + ">"
    private const val THINK_CLOSE = "</" + "think" + ">"
    private val FENCE = String(CharArray(3) { 96.toChar() })

    private val LABEL = Regex("^\\s*[*#\\s]*(?:正文|校对结果|校对后|输出)\\s*[：:]\\s*")

    /**
     * 模型输出里的正文：去掉思考块、围栏和开头的标签；没有正文时返回 null。
     * 有的模型关了思考还在正文里写思考块；思考块没写完说明正文没出来。
     */
    fun text(content: String): String? {
        var out = content.trim()
        while (true) {
            val open = out.indexOf(THINK_OPEN)
            if (open < 0) break
            val close = out.indexOf(THINK_CLOSE, open)
            if (close < 0) return null
            out = (out.substring(0, open) + out.substring(close + THINK_CLOSE.length)).trim()
        }
        if (out.startsWith(FENCE)) {
            out = out.removePrefix(FENCE)
            val lineEnd = out.indexOf('\n')
            if (lineEnd in 0..8) out = out.substring(lineEnd + 1)
        }
        if (out.endsWith(FENCE)) out = out.removeSuffix(FENCE)
        out = LABEL.replaceFirst(out, "").trim()
        return if (out.isBlank()) null else out
    }
}
