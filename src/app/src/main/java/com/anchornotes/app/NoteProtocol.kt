package com.anchornotes.app

import org.json.JSONArray
import org.json.JSONObject

/**
 * 课堂笔记的提示词和请求体。
 *
 * 笔记是**增量**的：每次只把新讲出来的一段话和最新的板书送进去，
 * 让模型在已有笔记的基础上补充和修正，而不是每次从头写一遍。
 *
 * 提示词的重点是**结构**：按主题分节、每条要点写成一句完整的话、
 * 不许出现只有标签没有内容的条目。不然模型很容易退化成一大串条目，
 * 看着像流水账而不是笔记。
 */
internal object NoteProtocol {

    private const val SYSTEM =
        "你是课堂笔记助手。把一堂课的现场材料整理成一份**结构清楚、能直接拿来复习**的 Markdown 课堂笔记。\n" +
            "材料：【已有笔记】是到目前为止已经整理的笔记（可能是空的）；【新增转写】是刚刚讲出来的一段课堂原话，\n" +
            "【板书】是老师在画面上手写或标注的内容，【画面】是课件画面上的印刷文字。\n" +
            "输出规则：\n" +
            "一、先按主题分节，每节用二级标题（## 主题名）。整份笔记至少 3 个二级标题，主题多了就多开节，不要把所有内容挤在一节里。\n" +
            "二、每节写 2–5 条要点。每条要点把课上讲到的关键结论说清楚，不要只写一个词或一个光杆标签；也不必每条都套「是什么—为什么—起什么作用」的固定格式，课上怎么讲的怎么写。\n" +
            "三、不许出现空条目：不要写「- 联系的定义：」这种只有标签、没有内容的条目，每一条都要能独立读懂。\n" +
            "四、同一个主题下相近的内容合成一条，别为每一句话都单开一条；同一条内容也不要出现两次。\n" +
            "五、该突出的要突出，但别过头：成对或并列的内容（两个规律、两种属性、方法论之类）可以用 Markdown 表格对比；\n" +
            "需要展开解释的地方写成两三句话的短段落，不要硬塞成条目。\n" +
            "六、内容要全：课堂讲过的要点一个都不能漏（精简是写得短，不是写得少）；已有笔记里说错的按新材料改对，说漏的补上。\n" +
            "七、【板书】和【画面】里的关键词是老师强调的重点，要写进对应的节里。\n" +
            "八、【新增转写】里可能有错别字（语音识别常有的），先按上下文和术语纠正再写。\n" +
            "九、【已有笔记】中间可能有「…（中间略）…」这样的省略号，那部分已经写过：不要重复它，也不要留下没有内容的空标题。\n" +
            "十、只输出笔记本身：不要写「课堂笔记」这种总标题，直接从第一个二级标题开始；不要写解释性的话；不要用代码围栏包起来。\n" +
            "十一、【图片】里是从画面上自动截下来的板书和圈画重点，每一条后面写了现成的写法：原样照抄进笔记，放在对应主题下面，地址一个字都不要改，也不要自己另写一个地址；方括号里写图上原样有的字，不要写自己总结的概述；图上的字已经写进要点时，图就放在那个要点下面。\n" +
            "十二、笔记里已有的图片要逐张判断还有没有必要留下：后面讲的内容已经把它说清楚、或者有更清楚的新图，就删掉旧图换成新图；仍然重要就原样保留，地址一个字都不能改。\n" +
            "十三、不要用「这张图」「这个课件」「上面的内容」「这块板书」这种含糊的指代，要写清楚具体是什么：图里是哪句话、课件上写的是哪个概念、哪一段内容，直接写出来。\n" +
            "十四、写法要像人整理的课堂笔记，不要像 AI 写的文章：\n" +
            "· 保留老师说话的原话和口气（「就是说」「举个例子」「注意」这类），不要改写成通顺的书面语；\n" +
            "· 允许写短句、半句话、用破折号接着补，不要每条都写成完整通顺的长句；\n" +
            "· 不要用「首先／其次／最后／综上所述／总而言之／值得注意的是／这说明／由此可见」这类连接词和评价性的话，除非老师本人就是这么说的；\n" +
            "· 不要每条都套「是什么—为什么—起什么作用」的三段式，课上没讲的就不写；\n" +
            "· 关键术语可以加粗，但一节里最多一两处，不要每条都带加粗；\n" +
            "· 表格只在真的适合对比时用（两个概念、两种方法），不要为了排版而用；\n" +
            "· 听不清的地方写「[听不清]」，不要猜、不要编；\n" +
            "· 不要写概括和总结的话：「本节的目的就是…」「课程主要讲了…」「为后面打下了基础」「这些知识很重要」这类句子，课上没这么说的就别写；\n" +
            "· 开头那段老师的导语就直接记他说的话，不要替他总结课程目的；\n" +
            "· 分节的标题要用课上真出现过的说法：课上说「导通过程」就写「导通过程」，不要自己概括成「理解难点」「核心要点」这种题目；\n" +
            "· 已经写过的要点原样保留，不要换个说法重写；只补新讲的内容，只有说错的才改；\n· 图片的说明只写图上原样有的字，不要写「这张图讲的是…」「对…进行概述」这种自己总结的话；\n" +
            "· 不要写对材料的解释，比如「画面中出现了某个标记，具体对应什么，现有材料无法确认，保留原始标记」这种：笔记只写内容本身，不要解释你是怎么处理的；\n" +
            "· 分节用课上实际讲的主题词，不要用「第一部分」「其他内容」这类占位标题。"

    /** 新增转写最多带这么多字，再多模型会漏重点。 */
    const val MAX_ADDITION = 3000

    /** 已有笔记最多带这么多字，太长的话后面的要点会被截掉。 */
    const val MAX_PREVIOUS = 16000

    /** 只有标签、没有内容的条目：比如「- 联系的定义：」。 */
    private const val LABEL_MAX = 14

    fun body(
        previous: String,
        addition: String,
        ocr: OcrRefs,
        spec: SynthModel,
    ): String {
        val user = StringBuilder()
        if (previous.isNotBlank()) {
            user.append("【已有笔记】\n")
            if (degraded(previous)) {
                user.append(
                    "（这份已有笔记已经退化成平铺的条目列表，请在这次更新里按主题重新分节改写，" +
                        "内容一条都不能丢，也不要留下没有内容的空条目。）\n",
                )
            }
            user.append(takeNote(previous, MAX_PREVIOUS)).append('\n')
        }
        if (addition.isNotBlank()) {
            user.append("【新增转写】\n").append(takeTail(addition, MAX_ADDITION)).append('\n')
        }
        if (ocr.board.isNotEmpty()) {
            user.append("【板书】\n").append(ocr.board.joinToString("、")).append('\n')
        }
        if (ocr.scene.isNotEmpty()) {
            user.append("【画面】\n").append(ocr.scene.joinToString("、")).append('\n')
        }
        if (ocr.images.isNotEmpty()) {
            user.append("【图片】\n")
            for ((index, url) in ocr.images.withIndex()) {
                val note = ocr.imageNotes.getOrNull(index)
                // 图上没字可认的，给个编号：模型照抄整行就行，不用自己想
                val text = if (!note.isNullOrBlank()) note else "图" + (index + 1)
                // 直接给写好的样子：模型照抄比照着规则写靠谱得多
                user.append("- 写成：![").append(text).append("](").append(url).append(")\n")
            }
        }
        val existing = imagesIn(previous)
        if (existing.isNotEmpty()) {
            user.append("【现有图片】\n")
            for (url in existing) {
                user.append("- ").append(url).append('\n')
            }
        }
        val messages = JSONArray()
            .put(JSONObject().put("role", "system").put("content", SYSTEM))
            .put(JSONObject().put("role", "user").put("content", user.toString()))
        val root = JSONObject()
            .put("model", spec.name)
            .put("messages", messages)
            .put("stream", false)
        if (spec.chat) {
            root.put("max_tokens", (previous.length + addition.length) * 2 + 4096)
            if (spec.thinkingOff) {
                root.put("thinking", JSONObject().put("type", "disabled"))
            } else if (spec.reasoningEffort.isNotEmpty()) {
                root.put("reasoning_effort", spec.reasoningEffort)
            }
        } else {
            root.put("max_completion_tokens", (previous.length + addition.length) * 2 + 4096)
            root.put("reasoning_effort", spec.reasoningEffort)
        }
        return root.toString()
    }

    /**
     * 已有笔记：太长时两头都留。
     *
     * 头是标题结构（模型靠它延续原来的骨架），尾是刚写的新内容。
     * 按行切，不把一条要点切成两半——切碎的条目会让模型以为那边有内容，
     * 于是补一堆空条目上来。
     */
    internal fun takeNote(text: String, limit: Int): String {
        val clean = text.trim()
        if (clean.length <= limit) return clean
        val lines = clean.split('\n')
        val head = StringBuilder()
        var headLen = 0
        var i = 0
        val headBudget = limit / 4
        while (i < lines.size && headLen < headBudget) {
            val line = lines[i]
            head.append(line).append('\n')
            headLen += line.length + 1
            i++
        }
        val tail = ArrayList<String>()
        var tailLen = 0
        val tailBudget = limit - headBudget - 24
        var j = lines.size - 1
        while (j >= i && tailLen < tailBudget) {
            val line = lines[j]
            tail.add(0, line)
            tailLen += line.length + 1
            j--
        }
        return head.toString().trimEnd() +
            "\n\n…（中间略）…\n\n" +
            tail.joinToString("\n")
    }

    /** 新增转写：只从尾部取，新讲的内容在后面。 */
    private fun takeTail(text: String, limit: Int): String {
        val clean = text.trim()
        if (clean.length <= limit) return clean
        return "…（前略）" + clean.substring(clean.length - limit)
    }

    /** 图片的正则：把笔记里的图地址挑出来。 */
    private val IMAGE_PATTERN = Regex("""!\[[^\]]*\]\(([^)\s]+)\)""")

    /** 笔记里现在有哪些图。 */
    internal fun imagesIn(markdown: String): List<String> {
        if (markdown.isBlank()) return emptyList()
        val out = ArrayList<String>()
        for (match in IMAGE_PATTERN.findAll(markdown)) {
            val url = match.groupValues[1]
            if (url.isNotEmpty() && !out.contains(url)) out.add(url)
        }
        return out
    }

    /** 标题的个数。 */
    internal fun headings(markdown: String): Int =
        markdown.lines().count { it.trim().startsWith("#") }

    /** 只有标签、没有内容的条目有几个。 */
    internal fun emptyLabels(markdown: String): Int {
        var count = 0
        for (line in markdown.lines()) {
            val s = line.trim()
            if (!s.startsWith("- ")) continue
            val body = s.removePrefix("- ").trim()
            if (body.isEmpty()) {
                count++
                continue
            }
            if ((body.endsWith("：") || body.endsWith(":")) && body.length <= LABEL_MAX) count++
        }
        return count
    }

    /**
     * 已有笔记是不是已经退化成平铺的条目列表。
     *
     * 退化了就让模型在这次更新里顺手重排，不然错的结构会一轮轮传下去。
     */
    internal fun degraded(markdown: String): Boolean {
        if (markdown.isBlank()) return false
        if (emptyLabels(markdown) >= 2) return true
        val bullets = markdown.lines().count { it.trim().startsWith("- ") }
        return headings(markdown) == 0 && bullets >= 8
    }
}
