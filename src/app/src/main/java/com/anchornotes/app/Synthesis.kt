package com.anchornotes.app

import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

/** 一次综合请求。 */
internal class SynthRequest(
    val session: SynthSession,
    val generation: Int,
    /** 要校对的那段文字：第一路的内容。整篇重校时是全文。 */
    val base: String,
    /** 其它七路里同一段音频对应的识别结果。 */
    val references: List<String>,
    val final: Boolean,
    /** 这一轮已经判断出的领域；null 表示还没判断出来。 */
    val domain: String?,
    /** 这一轮第一次发请求：上传全部词库。 */
    val first: Boolean,
    /** 整篇重校：连已经定稿的正文一起送。 */
    val whole: Boolean,
    /** 发请求时已经定稿的字数，结果回来时据此对齐。 */
    val committedAtSubmit: Int,
) {
    /** 这次实际附上的术语，由调度器在发请求前填好。 */
    var terms: List<String> = emptyList()
}

/** 一次综合的结果：模型判断出的领域（没有就为 null）和校对后的文字。 */
internal data class SynthResult(val domain: String?, val text: String)

/**
 * 综合请求的提示词、请求体和响应解析。单独放一个对象里，测试不用联网就能验。
 *
 * 采样参数（temperature、top_p）一律不传：这个接口的模型强制开启思考，采样参数固定不可调。
 * 思考会占掉一部分输出预算，所以 max_completion_tokens 要在正文之外留足余量。
 */
internal object SynthProtocol {

    /** 词库按这些领域打标签；模型判断不出领域时写"未知"。 */
    val DOMAINS = listOf(
        "数学", "物理", "化学", "生物", "天文", "地理", "语文", "英语", "历史", "政治",
        "法律", "经济", "医学", "机械", "电子", "计算机", "艺术", "其他",
    )

    private val SYSTEM =
        "你是语音转写的校对员。输入是同一段音频的八路识别结果：路径1 是主结果，界面显示的就是它；" +
            "路径2 到路径8 是同一段音频用不同解码方式得到的识别结果，只作参考。\n" +
            "请只输出路径1 这段文字的校对结果，要求：\n" +
            "一、断句加标点：句中用逗号或顿号，句末用句号、问号或感叹号；\n" +
            "二、改错字：按读音和上下文把同音错别字改对，平卷舌、前后鼻音、n 和 l 不分都要还原；" +
            "八路里多数路径写法一致的，以多数为准；\n" +
            "三、补漏：路径1 漏掉、但其它路径里有的字词（尤其是术语），补进结果；\n" +
            "四、删冗：路径1 里明显重复的字词，或者把停顿、杂音识别成的多余字，删掉；\n" +
            "五、数学式写成行内 LaTeX，用 \$...\$ 包住，例如 \$f(x)\$、\$x^2\$，单个字母不包；\n" +
            "六、其余逐字保留：不换同义词（“你们”不能改成“大家”），不改人称和语气，" +
            "不分段、不列清单、不加解释。\n" +
            "这段文字可能从句子中间开始：照着校对就行，不要补全开头，也不要只输出一部分。\n" +
            "术语表只作参考：用到的词按表里的写法写，表里没有的不要硬塞。\n" +
            "输出格式：先写一行“领域：<学科>”，再写一行“正文：<校对后的文字>”，不要输出任何别的内容。\n" +
            "领域只能从这些里选：" + DOMAINS.joinToString("、") + "；判断不出就写“未知”。"

    fun system(): String = SYSTEM

    /** 一次请求最多生成多少 token：正文之外还要给思考留出余量，术语表很大时再多留一些。 */
    fun maxTokens(base: String, terms: List<String>): Int =
        base.length * 4 + 1024 + if (terms.size > 200) 2048 else 0

    fun body(base: String, references: List<String>, terms: List<String>, model: String): String {
        val user = StringBuilder()
        if (terms.isNotEmpty()) {
            user.append("【术语表】\n").append(terms.joinToString("、")).append('\n')
        }
        user.append("【路径1】\n").append(base).append('\n')
        for (i in references.indices) {
            val text = references[i].trim()
            if (text.isEmpty()) continue
            user.append("【路径").append(i + 2).append("】\n").append(text).append('\n')
        }
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", SYSTEM))
            .put(JSONObject().put("role", "user").put("content", user.toString()))
        return JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("stream", false)
            .put("max_completion_tokens", maxTokens(base, terms))
            .put("reasoning_effort", "low")
            .toString()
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

    private val DOMAIN_LINE = Regex("(?m)^\\s*[*#\\s]*领域\\s*[：:]\\s*(.+)$")
    private val BODY_MARK = Regex("(?m)^\\s*[*#\\s]*正文\\s*[：:]\\s*")
    private val FENCE = "```"

    /** 把模型输出拆成领域和正文；模型没按格式写时，整段都当正文、领域为空。 */
    fun split(content: String): SynthResult? {
        var text = content.trim()
        if (text.startsWith(FENCE)) {
            text = text.removePrefix(FENCE)
            val lineEnd = text.indexOf('\n')
            if (lineEnd in 0..8) text = text.substring(lineEnd + 1)
        }
        if (text.endsWith(FENCE)) text = text.removeSuffix(FENCE)
        text = text.trim()
        if (text.isBlank()) return null
        var domain: String? = null
        var body = text
        val domainMatch = DOMAIN_LINE.find(text)
        if (domainMatch != null) {
            domain = normalizeDomain(domainMatch.groupValues[1])
            body = text.removeRange(domainMatch.range.first, domainMatch.range.last + 1)
        }
        val bodyMatch = BODY_MARK.find(body)
        if (bodyMatch != null) body = body.substring(bodyMatch.range.last + 1)
        val cleaned = body.trim()
        if (cleaned.isBlank()) return null
        return SynthResult(domain, cleaned)
    }

    private fun normalizeDomain(value: String): String? {
        val name = value.trim().trim('*', '#', '。', '.', ' ', '\u3000', '"', '“', '”')
        if (name.isEmpty()) return null
        if (name == "未知" || name == "不确定" || name == "无法判断" || name == "不知道") return null
        for (candidate in DOMAINS) if (name == candidate) return candidate
        for (candidate in DOMAINS) if (name.contains(candidate)) return candidate
        return null
    }
}

/** 综合结果的清洗和把关：模型自由发挥（写说明、抄术语表、复读）时把结果作废。 */
internal object SynthText {

    private val PREFIXES = listOf(
        "校对后：", "校对后:", "校对：", "校对:", "修改后：", "修改后:", "原文：", "原文:",
    )

    /** 行首的编号或项目符号：模型偶尔会把转写文本排成清单。 */
    private val LINE_MARK = Regex("(?m)^\\s*(?:\\d+\\s*[.、)）]|[-*•#]+)\\s*")

    /** 出现这些字样，说明模型没在校对，而是在写说明或者把提示词里的标签抄了出来。 */
    private val EXPLAIN_MARKS = listOf(
        "（注", "(注", "术语参考", "术语：", "术语:", "根据您", "根据你",
        "已修正", "已进行", "供参考", "校对说明", "以上是",
    )

    /** 术语表是一串用顿号隔开的词：输出里出现这种挨着的组合，说明模型把它抄了进来。 */
    private val TERM_JOINS = listOf("、", "，", ",", " ", "；", ";")

    /** 原文里没有的术语最多查这么多条，两两比对太费。 */
    private const val MAX_EXTRA_TERMS = 30

    /** 结果长度和原文差太多，说明模型开始自由发挥，不能用。 */
    private const val MIN_RATIO = 0.5f
    private const val MAX_RATIO = 2.2f

    /** 标点和 LaTeX 会让结果比原文长一点，留几个字的余量。 */
    private const val RATIO_SLACK = 8

    private val LATEX_COMMAND = Regex("\\\\[a-zA-Z]+")

    /** 模型输出里偶尔会带标签、前缀、引号或清单排版，去掉。 */
    fun clean(text: String, raw: String = ""): String {
        var out = text.trim()
        val junk = junkIndex(out, raw)
        if (junk >= 0) out = out.substring(0, junk).trim()
        for (prefix in PREFIXES) {
            if (out.startsWith(prefix)) {
                out = out.removePrefix(prefix).trim()
                break
            }
        }
        out = joinLines(LINE_MARK.replace(out, "")).trim()
        if (out.length >= 2) {
            val first = out.first()
            val last = out.last()
            if ((first == '"' && last == '"') || (first == '“' && last == '”')) {
                out = out.substring(1, out.length - 1).trim()
            }
        }
        return out
    }

    /** 模型输出里说明、标签开始的位置；没有就返回 -1。原文里本来就有这个字样时不算。 */
    fun junkIndex(text: String, raw: String = ""): Int {
        var best = -1
        for (mark in EXPLAIN_MARKS) {
            if (raw.contains(mark)) continue
            val index = text.indexOf(mark)
            if (index >= 0 && (best < 0 || index < best)) best = index
        }
        return best
    }

    /**
     * 模型这次输出能不能用。[text] 是清洗后的输出，[raw] 是送进去的原文，[terms] 是这次附上的术语。
     * 复读、把术语表抄进输出没法救，返回原因；正常输出返回 null。
     */
    fun reject(text: String, raw: String = "", terms: List<String> = emptyList()): String? {
        if (text.isBlank()) return "没有输出"
        if (!repetitive(raw) && repetitive(text)) return "复读"
        if (unrelated(text, raw)) return "和原文对不上"
        if (stuffedTerms(text, raw, terms)) return "把术语表抄进了输出"
        return null
    }

    /** 结果能不能用：空输出、或者长度和原文差太多，都说明模型没在校对。 */
    fun plausible(raw: String, opt: String): Boolean {
        if (raw.isEmpty() || opt.isBlank()) return false
        if (opt.length < raw.length * MIN_RATIO) return false
        return opt.length <= raw.length * MAX_RATIO + RATIO_SLACK
    }

    /** 同一段话反复出现：模型卡住时的典型症状。 */
    private fun repetitive(text: String): Boolean {
        val n = text.length
        if (n < 48) return false
        val maxPeriod = minOf(24, n / 2)
        for (period in 1..maxPeriod) {
            var run = 0
            var best = 0
            for (i in 0 until n - period) {
                if (text[i] == text[i + period]) {
                    run++
                    if (run > best) best = run
                } else {
                    run = 0
                }
            }
            if (best >= 48 && best >= period * 3) return true
        }
        return false
    }

    /**
     * 输出和原文几乎没有共同的四字片段：模型没在校对这一段，多半是在背提示词里的示例。
     * 比较前先去掉标点、空格和 LaTeX 命令：模型加一个逗号、写一条公式命令就会打断四字片段。
     */
    private fun unrelated(text: String, raw: String): Boolean {
        val a = content(text)
        val b = content(raw)
        if (a.length < 20 || b.length < 20) return false
        val grams = HashSet<String>(b.length)
        for (i in 0..b.length - 4) grams.add(b.substring(i, i + 4))
        var hit = 0
        var total = 0
        for (i in 0..a.length - 4) {
            total++
            if (grams.contains(a.substring(i, i + 4))) hit++
        }
        return total > 0 && hit.toFloat() / total.toFloat() < 0.15f
    }

    /** 只留字母、数字和汉字，LaTeX 命令名不算。 */
    private fun content(text: String): String {
        val stripped = LATEX_COMMAND.replace(text, "")
        val out = StringBuilder(stripped.length)
        for (c in stripped) if (c.isLetterOrDigit()) out.append(c)
        return out.toString()
    }

    /** 原文里没有的术语，输出里挨着出现了两个以上：模型把术语表整个抄了进来。 */
    private fun stuffedTerms(text: String, raw: String, terms: List<String>): Boolean {
        if (terms.size < 2) return false
        val extra = ArrayList<String>()
        for (term in terms) {
            if (term.length < 2 || raw.contains(term) || !text.contains(term)) continue
            extra.add(term)
            if (extra.size >= MAX_EXTRA_TERMS) break
        }
        if (extra.size < 2) return false
        for (a in extra) {
            for (b in extra) {
                if (a === b) continue
                for (join in TERM_JOINS) {
                    if (text.contains(a + join + b)) return true
                }
            }
        }
        return false
    }

    /** 转写文本是一整段：换行去掉，中文之间不补空格。 */
    private fun joinLines(text: String): String {
        val builder = StringBuilder(text.length)
        for (i in text.indices) {
            val c = text[i]
            if (c == '\r') continue
            if (c != '\n') {
                builder.append(c)
                continue
            }
            val before = builder.lastOrNull()
            val after = text.getOrNull(i + 1)
            if (before != null && after != null && isCjk(before) && isCjk(after)) continue
            builder.append(' ')
        }
        return builder.toString()
    }

    /** 汉字和中文标点：换行落在它们中间时直接接上，不补空格。 */
    private fun isCjk(c: Char): Boolean =
        c.code in 0x4E00..0x9FFF ||
            c.code in 0x3000..0x303F ||
            c.code in 0xFF00..0xFFEF ||
            c.code in 0x2000..0x206F
}

/**
 * 第二栏的会话：把第一路的识别文本按"步"交给 MiniMax M4 综合。
 *
 * 界面按状态上色：刚识别出来、模型还没看过的原文是灰色；模型确认过的是黑色；
 * 模型新增的是绿色，删掉的是红色加删除线。
 *
 * 步进策略：
 * 1. 只送"还没定稿"的尾部，已经定稿的前面部分不再重算；
 * 2. 尾部比上次多出 [MIN_STEP_CHARS] 个字、且距上次请求超过 [MIN_INTERVAL_MS] 才发一次；
 * 3. 文本 [IDLE_MS] 没再变（说话停顿）就补一次，避免短句一直不综合；
 * 4. 已经综合过的部分只留 [CONTEXT_CHARS] 个字当上下文（断句要看前文），其余定稿；
 *    离结尾不到 [SAFE_TAIL_CHARS] 个字的部分绝不定稿，因为识别引擎还会改写最后几个字；
 * 5. 请求在路上的这段时间原文继续增长时，这次结果照样采纳——它覆盖的是原文的前缀，
 *    新长出来的部分先按灰色原文显示，等下一步再综合；
 * 6. 识别引擎改写了已经综合过的部分时，结果只保留到没被改到的地方；
 * 7. 综合一直跟不上、尾部超过 [HARD_CAP_CHARS] 时，最早的一段按原文定稿，保证窗口有界；
 * 8. 这一轮结束时，如果全文不超过逐字对比的上限，再整篇送一次，连已定稿的正文一起重校。
 */
class SynthSession internal constructor(
    private val synthesizer: Synthesizer,
    private val paths: PathTexts,
    private val onRender: (List<DiffSpan>) -> Unit,
) {

    private val lock = Object()

    /** 换一轮识别就加一，旧请求的结果全部作废。 */
    private var generation = 0

    /** 已定稿：不再重算。原文被改写时只能截断到没被改到的地方。 */
    private var committedRaw = ""
    private var committedSpans: List<DiffSpan> = emptyList()

    /** 已综合但还没定稿的一段：[optRaw] 是它对应的原文，[optText] 是综合结果。 */
    private var optRaw = ""
    private var optText: String? = null

    /** 尾部原文（已定稿之后的部分）。 */
    private var pendingRaw = ""
    private var submitted = ""
    private var pendingFinal = false

    /** 有请求在飞：这期间不再发新的。 */
    private var inFlight = false

    /** 这一轮已经整篇送过了。 */
    private var wholeSent = false

    /** 模型判断出的领域；null 表示还没判断出来，继续上传全部词库。 */
    private var domain: String? = null

    /** 这一轮已经上传过全部词库了。 */
    private var bankSent = false

    private var lastTriggerMs = 0L
    private var lastUpdateMs = 0L

    /** 尾部对比结果的缓存：原文和综合结果都没变就不重算。 */
    private var cacheRaw = ""
    private var cacheOpt = ""
    private var cacheSpans: List<DiffSpan> = emptyList()
    private var cacheValid = false

    /** 换一轮识别：清空内容，并作废还在路上的请求。 */
    fun reset() {
        synchronized(lock) {
            generation++
            committedRaw = ""
            committedSpans = emptyList()
            optRaw = ""
            optText = null
            pendingRaw = ""
            submitted = ""
            pendingFinal = false
            inFlight = false
            wholeSent = false
            domain = null
            bankSent = false
            cacheValid = false
        }
        synthesizer.drop(this)
        render()
    }

    /** 第一路识别文本更新。[final] 表示这一轮已经结束。 */
    fun update(raw: String, final: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        var trigger = false
        synchronized(lock) {
            if (!raw.startsWith(committedRaw)) {
                // 识别引擎改写了已经定稿的部分：只保留没被改到的前缀
                truncateCommittedLocked(commonPrefix(committedRaw, raw))
            }
            val tail = raw.substring(committedRaw.length)
            if (optText != null && !tail.startsWith(optRaw)) {
                // 已经综合过的那段被改写：这次结果作废
                optRaw = ""
                optText = null
                cacheValid = false
            }
            pendingRaw = tail
            if (tail.length > HARD_CAP_CHARS) capWindowLocked()
            pendingFinal = final
            lastUpdateMs = now
            trigger = if (!final) {
                shouldRun(now)
            } else if (inFlight) {
                false // 结果回来时再定稿
            } else if (pendingRaw.isBlank()) {
                commitAllLocked()
                false
            } else if (pendingRaw == submitted && optText != null && optRaw.length == pendingRaw.length) {
                // 这一段已经综合过，直接定稿
                commitAllLocked()
                false
            } else {
                true // 送最后一次
            }
        }
        render()
        if (trigger) synthesizer.request(this)
    }

    /** 综合一直跟不上：把最早的一段定稿（综合过的按综合结果，其余按原文），窗口保持有界。 */
    private fun capWindowLocked() {
        val cut = pendingRaw.length - SAFE_TAIL_CHARS
        if (cut <= 0) return
        val opt = optText
        var done = 0
        if (opt != null && optRaw.isNotEmpty()) {
            val covered = minOf(optRaw.length, cut)
            val split = TextDiff.splitAt(optRaw, opt, covered)
            appendCommittedLocked(split.rawHead, split.optHead)
            done = covered
            pendingRaw = split.rawTail + pendingRaw.substring(optRaw.length)
        }
        if (done < cut) {
            val take = cut - done
            appendRawCommittedLocked(pendingRaw.substring(0, take))
            pendingRaw = pendingRaw.substring(take)
        }
        optRaw = ""
        optText = null
        submitted = ""
        cacheValid = false
    }

    /** 停顿够久、尾部还有没综合过的内容：触发一次。 */
    internal fun wantsIdleRun(now: Long): Boolean = synchronized(lock) {
        if (inFlight || pendingFinal) return false
        if (now - lastUpdateMs < IDLE_MS) return false
        if (pendingRaw.isBlank()) return false
        if (optText != null && optRaw.length == pendingRaw.length) return false
        return now - lastTriggerMs >= MIN_INTERVAL_MS
    }

    /** 取一条要发的请求；没有就返回 null。 */
    internal fun nextRequest(): SynthRequest? = synchronized(lock) {
        if (inFlight || pendingRaw.isBlank()) return null
        commitContextLocked()
        val now = SystemClock.uptimeMillis()
        val total = committedRaw.length + pendingRaw.length
        val whole = pendingFinal && !wholeSent && committedRaw.isNotEmpty() && total <= TextDiff.MAX_LCS
        val base = if (whole) committedRaw + pendingRaw else pendingRaw
        val references = paths.references(if (whole) 0 else committedRaw.length)
        if (whole) wholeSent = true
        val request = SynthRequest(
            this,
            generation,
            base,
            references,
            pendingFinal,
            domain,
            !bankSent,
            whole,
            committedRaw.length,
        )
        bankSent = true
        submitted = pendingRaw
        inFlight = true
        lastTriggerMs = now
        return request
    }

    /**
     * 已经综合过的部分只留 [CONTEXT_CHARS] 个字当上下文，其余定稿；
     * 离结尾不到 [SAFE_TAIL_CHARS] 个字的部分绝不定稿。
     *
     * 切口尽量落在句末：尾巴从句子中间开始时，模型容易把它当成"补全题"。
     */
    private fun commitContextLocked() {
        val opt = optText ?: return
        if (optRaw.isEmpty()) return
        val from = minOf(optRaw.length - CONTEXT_CHARS, pendingRaw.length - SAFE_TAIL_CHARS)
        if (from <= 0) return
        var cut = from
        var onSentenceEnd = false
        while (cut > 0 && from - cut < SENTENCE_LOOKBACK) {
            val head = TextDiff.splitAt(optRaw, opt, cut).optHead
            if (head.isNotEmpty() && SENTENCE_ENDS.contains(head.last())) {
                onSentenceEnd = true
                break
            }
            cut--
        }
        if (!onSentenceEnd) cut = from
        val split = TextDiff.splitAt(optRaw, opt, cut)
        if (split.rawHead.isEmpty()) return
        appendCommittedLocked(split.rawHead, split.optHead)
        pendingRaw = split.rawTail + pendingRaw.substring(optRaw.length)
        optRaw = split.rawTail
        optText = split.optTail
        cacheValid = false
    }

    /** 结果回来：只有它对应的那段原文还在、没被改写时才采纳。 */
    internal fun onResult(request: SynthRequest, result: SynthResult) {
        synchronized(lock) {
            if (request.generation != generation) return@synchronized
            inFlight = false
            if (result.domain != null) domain = result.domain
            val cleaned = SynthText.clean(result.text, request.base)
            val usable = SynthText.reject(cleaned, request.base, request.terms) == null &&
                SynthText.plausible(request.base, cleaned)
            if (request.whole) {
                if (usable && committedRaw + pendingRaw == request.base) {
                    // 整篇替换：原文没变才采纳，已经定稿的正文也换成综合结果
                    committedRaw = request.base
                    committedSpans = TextDiff.diff(request.base, cleaned)
                    pendingRaw = ""
                    optRaw = ""
                    optText = null
                    submitted = ""
                    cacheValid = false
                }
            } else if (usable) {
                acceptLocked(request, cleaned)
            }
            if (pendingFinal && !inFlight) commitAllLocked()
        }
        render()
    }

    /** 请求没发出去、失败或超时：不再等，按现有内容定稿。 */
    internal fun onFailure(request: SynthRequest) {
        synchronized(lock) {
            if (request.generation != generation) return@synchronized
            inFlight = false
            if (pendingFinal) commitAllLocked()
        }
        render()
    }

    /**
     * 采纳一次综合结果。请求在路上的这段时间原文可能又长了，甚至被改写过：
     * 结果只保留到原文没被改到的地方，新长出来的部分等下一步再综合。
     */
    private fun acceptLocked(request: SynthRequest, cleaned: String): Boolean {
        val skipped = committedRaw.length - request.committedAtSubmit
        if (skipped < 0 || skipped > request.base.length) return false
        val head = if (skipped == 0) {
            DiffSplit("", "", request.base, cleaned)
        } else {
            TextDiff.splitAt(request.base, cleaned, skipped)
        }
        val restRaw = head.rawTail
        val restOpt = head.optTail
        val keep = commonPrefix(restRaw, pendingRaw)
        if (keep == 0) return false
        if (keep == restRaw.length) {
            optRaw = restRaw
            optText = restOpt
        } else {
            val split = TextDiff.splitAt(restRaw, restOpt, keep)
            optRaw = split.rawHead
            optText = split.optHead
        }
        cacheValid = false
        return true
    }

    /** 模型这一轮判断出的领域；还没判断出来时为 null。 */
    fun domain(): String? = synchronized(lock) { domain }

    /** 有请求在飞。 */
    fun busy(): Boolean = synchronized(lock) { inFlight }

    /** 当前要显示的内容：原文与综合结果的逐字对比。 */
    fun spans(): List<DiffSpan> {
        synchronized(lock) {
            val out = ArrayList<DiffSpan>(committedSpans.size + 4)
            appendMerged(out, committedSpans)
            val opt = optText
            if (opt == null) {
                if (pendingRaw.isNotEmpty()) {
                    // 模型还没看过：灰色
                    appendMerged(out, listOf(DiffSpan(DiffOp.PENDING, pendingRaw)))
                }
            } else {
                if (!cacheValid || cacheRaw != optRaw || cacheOpt != opt) {
                    val rest = pendingRaw.substring(optRaw.length)
                    val fresh = ArrayList<DiffSpan>()
                    appendMerged(fresh, TextDiff.diff(optRaw, opt))
                    if (rest.isNotEmpty()) {
                        // 刚识别出来、还没轮到综合的部分：灰色
                        appendMerged(fresh, listOf(DiffSpan(DiffOp.PENDING, rest)))
                    }
                    cacheRaw = optRaw
                    cacheOpt = opt
                    cacheSpans = fresh
                    cacheValid = true
                }
                appendMerged(out, cacheSpans)
            }
            return out
        }
    }

    /** 综合后的纯文本（没有综合结果的部分按原文算）。 */
    fun optimizedText(): String {
        synchronized(lock) {
            val builder = StringBuilder()
            for (span in committedSpans) {
                if (span.op != DiffOp.DELETE) builder.append(span.text)
            }
            val opt = optText
            if (opt == null) {
                builder.append(pendingRaw)
            } else {
                builder.append(opt)
                builder.append(pendingRaw, optRaw.length, pendingRaw.length)
            }
            return builder.toString()
        }
    }

    private fun shouldRun(now: Long): Boolean {
        if (inFlight || pendingRaw.isBlank() || pendingRaw == submitted) return false
        if (now - lastTriggerMs < MIN_INTERVAL_MS) return false
        return pendingRaw.length - submitted.length >= MIN_STEP_CHARS
    }

    private fun commitAllLocked() {
        val opt = optText
        if (opt == null) {
            appendRawCommittedLocked(pendingRaw)
        } else {
            appendCommittedLocked(optRaw, opt)
            appendRawCommittedLocked(pendingRaw.substring(optRaw.length))
        }
        pendingRaw = ""
        optRaw = ""
        optText = null
        submitted = ""
        pendingFinal = false
        cacheValid = false
    }

    private fun appendCommittedLocked(raw: String, opt: String) {
        if (raw.isEmpty() && opt.isEmpty()) return
        committedRaw += raw
        val merged = ArrayList<DiffSpan>(committedSpans.size + 4)
        appendMerged(merged, committedSpans)
        appendMerged(merged, TextDiff.diff(raw, opt))
        committedSpans = merged
    }

    /** 定稿一段模型没看过的原文：它一直是灰色，不再送回模型。 */
    private fun appendRawCommittedLocked(raw: String) {
        if (raw.isEmpty()) return
        committedRaw += raw
        val merged = ArrayList<DiffSpan>(committedSpans.size + 2)
        appendMerged(merged, committedSpans)
        appendMerged(merged, listOf(DiffSpan(DiffOp.PENDING, raw)))
        committedSpans = merged
    }

    /** 原文被改写：把已定稿的部分截断到 [rawIndex]。 */
    private fun truncateCommittedLocked(rawIndex: Int) {
        if (rawIndex >= committedRaw.length) return
        committedRaw = committedRaw.substring(0, rawIndex)
        committedSpans = TextDiff.truncateSpans(committedSpans, rawIndex)
    }

    private fun commonPrefix(a: String, b: String): Int {
        val limit = minOf(a.length, b.length)
        var i = 0
        while (i < limit && a[i] == b[i]) i++
        return i
    }

    /** 追加片段：相邻的同类片段合成一个，界面上少一些无意义的 span。 */
    private fun appendMerged(out: ArrayList<DiffSpan>, spans: List<DiffSpan>) {
        for (span in spans) {
            val last = out.lastOrNull()
            if (last != null && last.op == span.op) {
                out[out.size - 1] = DiffSpan(last.op, last.text + span.text)
            } else {
                out.add(span)
            }
        }
    }

    /** 请求重新渲染：交给调度器的渲染线程去算对比、拼样式，不占调用线程。 */
    private fun render() {
        synthesizer.requestRender(this)
    }

    /** 在渲染线程里调用：把当前的对比结果交给界面。 */
    internal fun emitRender() {
        onRender(spans())
    }

    private companion object {
        const val MIN_STEP_CHARS = 24
        const val MIN_INTERVAL_MS = 6_000L
        const val IDLE_MS = 2_500L
        const val CONTEXT_CHARS = 48
        const val SAFE_TAIL_CHARS = 40
        const val HARD_CAP_CHARS = 200

        /** 找句末切口时最多往前找多少个字。 */
        const val SENTENCE_LOOKBACK = 16

        /** 句末标点：切口落在这些字后面，尾巴就是从一整句话开始的。 */
        val SENTENCE_ENDS = charArrayOf('。', '！', '？', '!', '?', '；', ';')
    }
}
