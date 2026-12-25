package com.anchornotes.app

import java.util.Locale

/**
 * 笔记翻译：认语言、挑术语、拼请求、排对照。
 *
 * 对标 HoverNotes 的「多语种输出」和钉钉闪记的「翻译」：
 * 中文课可以出英文笔记，译完还能原文译文对着看。
 *
 * 这个文件只放纯逻辑，不碰 Android 的任何东西，也不联网：
 * 怎么判语言、哪些词不许翻、请求怎么拼、译文怎么排版，都能单独测。
 * 真正调模型那一步在 MainActivity 里做，用这里拼好的请求文本。
 */
object Translate {

    /** 语言。 */
    // 语种名不叫 name：Enum 已经有 name 了，同名编译不过
    enum class Lang(val code: String, val label: String) {
        /** 中文。 */
        ZH("zh", "中文"),

        /** 英文。 */
        EN("en", "English"),

        /** 日文。 */
        JA("ja", "日本語"),

        /** 韩文。 */
        KO("ko", "한국어"),

        /** 法文。 */
        FR("fr", "Français"),

        /** 德文。 */
        DE("de", "Deutsch"),

        /** 西班牙文。 */
        ES("es", "Español"),

        /** 俄文。 */
        RU("ru", "Русский"),

        /** 意大利文：认得出来，这版还没做。 */
        IT("it", "Italiano"),

        /** 葡萄牙文：认得出来，这版还没做。 */
        PT("pt", "Português"),
    }

    /**
     * 这个语言现在能不能翻。
     *
     * 枚举里认得出的语言比能翻的多：界面用这一条挡掉还没做的，
     * 免得用户选了意大利语，等半天等来一句乱码。
     */
    fun isSupported(lang: Lang): Boolean = SUPPORTED.contains(lang)

    /** 现在真能翻的语言，界面下拉框用这个。 */
    fun supported(): List<Lang> = Lang.values().filter { isSupported(it) }

    /**
     * 判断这段文字是什么语言。
     *
     * 靠字符集统计：汉字、假名、谚文、西里尔字母各占多少，
     * 到拉丁字母那几种（英法德西）再看重音字符和常见虚词。
     *
     * 拿不准就当中文：这个 App 的主力场景就是中文课，
     * 判错了用户还得手动改，不如先给个默认。
     */
    fun detect(text: String): Lang {
        val s = text.trim()
        if (s.isEmpty()) return Lang.ZH
        var han = 0
        var kana = 0
        var hangul = 0
        var cyrillic = 0
        var latin = 0
        for (c in s) {
            when {
                c in '\u4e00'..'\u9fff' -> han++
                c in '\u3040'..'\u30ff' -> kana++
                c in '\uac00'..'\ud7af' -> hangul++
                c in '\u0400'..'\u04ff' -> cyrillic++
                c in 'a'..'z' || c in 'A'..'Z' -> latin++
            }
        }
        val total = han + kana + hangul + cyrillic + latin
        if (total == 0) return Lang.ZH
        // 假名是日语独有的标记：中文里不会出现假名。
        // 反过来纯汉字的日文认不出来（机械学习和中文写法长得一样），那是这层逻辑的天花板。
        if (kana > 0) return Lang.JA
        // 谚文、西里尔字母占了大半，就是那门语言
        if (hangul * 2 >= total) return Lang.KO
        if (cyrillic * 2 >= total) return Lang.RU
        // 一个汉字承载的信息量约等于两个英文字母：
        // 不加权的话，夹了几个术语的中文笔记会被判成英文
        if (han * HAN_WEIGHT > latin) return Lang.ZH
        // 到这儿是拉丁字母：英法德西靠重音字符和常见虚词分
        return latinLang(s)
    }

    /**
     * 把笔记拆成「时刻 → 正文」的对照列表。
     *
     * 正文里没有时间戳标签，也没有 markdown 记号：
     * 送去翻译的就是话本身，标签和星号翻过去是噪声。
     *
     * 没有时间戳的行不收：这类笔记没法和视频对上，
     * 跟「摘关键词」「抽问答卡」一个口径。
     */
    fun lines(markdown: String): List<Pair<String, String>> {
        if (markdown.isBlank()) return emptyList()
        val out = ArrayList<Pair<String, String>>()
        for (raw in markdown.lines()) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) continue
            // 标题、分隔线、表格的分隔行是排版，不是内容
            if (trimmed.startsWith("#")) continue
            if (trimmed.startsWith("---") || trimmed.startsWith("***")) continue
            if (TABLE_SEP.matches(trimmed)) continue
            val stamp = stampOf(raw) ?: continue
            val body = clean(raw)
            if (body.isEmpty()) continue
            out.add(clock(stamp.first) to body)
        }
        return out
    }

    /**
     * 该保留不翻的词：英文术语、缩写、公式、型号、数值。
     *
     * 规则按顺序：
     * 一、字母数字组成的词都留：BERT、ResNet-50、GPT-4、A100、16GB。
     *     术语和型号翻成中文反而不认得了，型号更是不能动。
     * 二、纯数字：0.01、3.14、1024 留着。
     *     两位数不收：「第 12 步」里的 12 是序号，收到术语表里只是干扰。
     * 三、行内公式和代码原样留着，它们最容易被模型改坏。
     * 四、常见英文虚词不收：the、of、is 这些是要翻的。
     *
     * 收的词按出现的先后排，同一个词只留一次，最多收这么多：
     * 术语表太长模型顾不过来。
     */
    fun glossary(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val found = ArrayList<Pair<Int, String>>()
        for (m in MATH_SPAN.findAll(text)) found.add(m.range.first to m.groupValues[1])
        for (m in CODE_SPAN.findAll(text)) found.add(m.range.first to m.groupValues[1])
        for (m in TOKEN.findAll(text)) {
            val token = m.value
            if (!keepToken(token)) continue
            found.add(m.range.first to token)
        }
        // 按在原文里的位置排：术语表和原文对得上，模型才不会搞混谁是谁
        found.sortBy { it.first }
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        for (item in found) {
            val term = item.second
            if (!seen.add(term)) continue
            out.add(term)
            if (out.size >= MAX_GLOSSARY) break
        }
        return out
    }

    /**
     * 拼给模型的翻译请求。
     *
     * 原语言和目标语言一样就返回空串：不用翻。
     * 原文是空白的也返回空串：没什么可翻的，别去浪费一次请求。
     */
    fun translateRequest(text: String, from: Lang, to: Lang, glossary: List<String>): String {
        if (text.isBlank()) return ""
        if (from == to) return ""
        val sb = StringBuilder()
        sb.append("你是课堂笔记的翻译。把【原文】从")
            .append(from.label).append('（').append(from.code).append('）')
            .append("翻成").append(to.label).append('（').append(to.code).append("）。\n")
        sb.append("规则按顺序：\n")
        sb.append("一、逐句翻译，原文的顺序、段落、条数都保持不变：一行对一行，不要合并、不要拆分、不要漏。\n")
        sb.append("二、【术语表】里的词原样保留，不要翻译、不要改写、不要换成同义词。\n")
        sb.append("三、公式、编号、专有名词保持原样。\n")
        sb.append("四、只输出译文：不要写解释、不要写「译文：」这种前缀、不要用代码围栏包起来。\n")
        sb.append("【原文】\n").append(text.trim()).append('\n')
        sb.append("【术语表】\n")
        if (glossary.isEmpty()) {
            sb.append("（无）\n")
        } else {
            sb.append(glossary.joinToString("、")).append('\n')
        }
        return sb.toString()
    }

    /**
     * 原文和译文对照排版：一行一条，形如「原文  ⇒  译文」。
     *
     * 原文和译文都按行对：模型翻好之后是一行对一行，
     * 对不上的那条空着，看着就知道哪条没翻出来。
     */
    fun bilingual(original: String, translated: String): String {
        val aligned = alignRows(original, translated)
        if (aligned.isEmpty()) return ""
        val sb = StringBuilder()
        for (row in aligned) {
            if (sb.isNotEmpty()) sb.append('\n')
            val o = row.first
            val t = row.second
            // 一头空的时候只写另一头：留一个空箭头看着像已经翻完了
            if (o.isEmpty()) {
                sb.append(t)
            } else if (t.isEmpty()) {
                sb.append(o)
            } else {
                sb.append(o).append(ARROW).append(t)
            }
        }
        return sb.toString()
    }

    /**
     * 导出成 Markdown：每条一行，形如 - 00:12 原文 ⇒ 译文。
     *
     * 译文可以按时刻存，也可以按原文存：两种都认，
     * MainActivity 那边怎么存都行。
     * 还没翻出来的那条只写原文。
     */
    fun export(lines: List<Pair<String, String>>, translations: Map<String, String>): String {
        if (lines.isEmpty()) return ""
        val sb = StringBuilder()
        for (line in lines) {
            if (sb.isNotEmpty()) sb.append('\n')
            val stamp = line.first
            val body = line.second
            sb.append("- ").append(stamp).append(' ').append(oneLine(body))
            val t = translations[stamp] ?: translations[body] ?: ""
            if (t.isNotBlank()) sb.append(ARROW).append(oneLine(t))
        }
        return sb.toString()
    }

    // ---------- 内部：拉丁字母那几种语言怎么分 ----------

    /** 拉丁字母的文字是英法德西：看重音字符和常见虚词。 */
    private fun latinLang(text: String): Lang {
        val lower = text.lowercase(Locale.US)
        var fr = 0
        var de = 0
        var es = 0
        for (c in lower) {
            when (c) {
                // 法语独有的那些：è ù û î ç ï œ æ ê
                'è', 'ù', 'û', 'î', 'ç', 'ï', 'œ', 'æ', 'ê' -> fr++
                // 德语的变音字母
                'ä', 'ö', 'ü', 'ß' -> de++
                // 西班牙语的变音字母和问号叹号
                'ñ', '¿', '¡', 'á', 'í', 'ó', 'ú' -> es++
            }
        }
        // é 法语西班牙语都有，不算哪一边的记号
        val words = WORD.findAll(lower).map { it.value }.toList()
        fr += hits(words, FR_WORDS)
        de += hits(words, DE_WORDS)
        es += hits(words, ES_WORDS)
        val best = maxOf(fr, de, es)
        if (best <= 0) return Lang.EN
        // 平手就当英文：外文笔记里英文最常见
        if (fr == best) return Lang.FR
        if (de == best) return Lang.DE
        return Lang.ES
    }

    /** 文本里有几个常见虚词。 */
    private fun hits(words: List<String>, dict: Set<String>): Int {
        var n = 0
        for (w in words) if (dict.contains(w)) n++
        return n
    }

    // ---------- 内部：术语怎么挑 ----------

    /** 这个词该不该留在术语表里。 */
    private fun keepToken(token: String): Boolean {
        if (token.isEmpty()) return false
        val hasLetter = token.any { it.isLetter() }
        val hasDigit = token.any { it.isDigit() }
        // 型号、缩写带数字：A100、16GB、GPT-4
        if (hasLetter && hasDigit) return true
        if (hasDigit) {
            // 纯数字：带小数点或者至少三位才收，两位数多半是序号
            return token.contains('.') || token.length >= MIN_NUMBER_LEN
        }
        // 单个字母多半是变量
        if (token.length < MIN_ALNUM_LEN) return false
        // 常见英文虚词是要翻的，不收
        return !EN_STOP.contains(token.lowercase(Locale.US))
    }

    // ---------- 内部：原文怎么拆 ----------

    /** 这一行的时间戳：取时间戳那个标签里的起止时刻。 */
    private fun stampOf(line: String): Pair<Long, Long>? {
        val tag = TS_TAG.find(line) ?: return null
        val t0 = T0.find(tag.value)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        val t1 = T1.find(tag.value)?.groupValues?.get(1)?.toLongOrNull() ?: return null
        return t0 to t1
    }

    /** 去掉时间戳标签和排版记号，只留下话本身。 */
    private fun clean(line: String): String {
        var s = TS_SPAN.replace(line, "")
        s = SHOT_SPAN.replace(s, "")
        s = IMAGE.replace(s, "") // 图片没有字
        s = LINK.replace(s, "$1") // [文字](地址) 只留文字
        s = s.replace("**", "").replace("__", "")
        s = s.replace("\u0060", "")
        s = LIST_PREFIX.replace(s, "") // 行首的列表记号
        s = s.replace("*", "").replace("_", "")
        return s.trim()
    }

    /** 原文和译文按行对：短的那头多出来的行算空。 */
    private fun alignRows(original: String, translated: String): List<Pair<String, String>> {
        val os = contentLines(original)
        val ts = contentLines(translated)
        val out = ArrayList<Pair<String, String>>()
        val n = maxOf(os.size, ts.size)
        for (i in 0 until n) {
            out.add(Pair(os.getOrNull(i) ?: "", ts.getOrNull(i) ?: ""))
        }
        return out
    }

    /** 拆成一行一行的内容：空行不算。 */
    private fun contentLines(text: String): List<String> {
        val out = ArrayList<String>()
        for (line in text.lines()) {
            val t = line.trim()
            if (t.isNotEmpty()) out.add(t)
        }
        return out
    }

    /** 压成一行：导出的对照不能一段一段。 */
    private fun oneLine(text: String): String {
        val sb = StringBuilder(text.length)
        var space = false
        for (c in text) {
            if (c.isWhitespace()) {
                space = true
                continue
            }
            if (space && sb.isNotEmpty()) sb.append(' ')
            space = false
            sb.append(c)
        }
        return sb.toString()
    }

    /** 毫秒写成 mm:ss：跟笔记里的时间戳一个写法，看的人不用换脑子。 */
    private fun clock(ms: Long): String {
        val total = (ms / 1000).coerceAtLeast(0)
        return String.format(Locale.US, "%02d:%02d", total / 60, total % 60)
    }

    // ---------- 常量 ----------
    // 常量就放在这个 object 里：Kotlin 不允许 object 里面再套 companion object

    /** 现在真能翻的语言。 */
    private val SUPPORTED: Set<Lang> = setOf(
        Lang.ZH, Lang.EN, Lang.JA, Lang.KO, Lang.FR, Lang.DE, Lang.ES, Lang.RU,
    )

    /** 原文译文之间的记号。 */
    private const val ARROW = "  ⇒  "

    /** 一个汉字算几个英文字母：汉字信息量大，不加权中文笔记会被判成英文。 */
    private const val HAN_WEIGHT = 2

    /** 术语表最多收这么多词。 */
    private const val MAX_GLOSSARY = 40

    /** 纯数字至少这么长才算术语：两位数多半是序号。 */
    private const val MIN_NUMBER_LEN = 3

    /** 字母词至少这么长：一个字母多半是变量。 */
    private const val MIN_ALNUM_LEN = 2

    /** 时间戳那个标签：span class="ts" data-t0="..." data-t1="..." */
    private val TS_TAG = Regex("<span[^>]*class=\"ts\"[^>]*>")

    /** 时间戳标签的整个外壳：拆掉之后里面只剩话。 */
    private val TS_SPAN = Regex("<span[^>]*class=\"ts\"[^>]*>.*?</span>")

    /** 截图锚点的外壳：里面是图，没有字。 */
    private val SHOT_SPAN = Regex("<span[^>]*class=\"shot\"[^>]*>.*?</span>")

    private val T0 = Regex("data-t0=\"(\\d+)\"")

    private val T1 = Regex("data-t1=\"(\\d+)\"")

    private val IMAGE = Regex("!\\[[^\\]]*\\]\\([^)]*\\)")

    private val LINK = Regex("\\[([^\\]]*)\\]\\([^)]*\\)")

    private val LIST_PREFIX = Regex("^(?:[-*+] |\\d+[.)] )")

    private val TABLE_SEP = Regex("^\\|?[\\s:|-]+\\|?$")

    /** 字母数字的词：BERT、ResNet-50、0.01、16GB。 */
    private val TOKEN = Regex("[A-Za-z0-9][A-Za-z0-9]*(?:[-._][A-Za-z0-9]+)*")

    /** 行内公式：f(x) 这种，两头是美元符号。 */
    private val MATH_SPAN = Regex("\\\$([^\$]+)\\\$")

    /** 行内代码：两头是反引号。 */
    private val CODE_SPAN = Regex("\u0060([^\u0060]+)\u0060")

    /** 词：字母连着算一个。 */
    private val WORD = Regex("[\\p{L}]+")

    /** 法语常见虚词：认这些词多半是法文。 */
    private val FR_WORDS: Set<String> = setOf(
        "le", "les", "des", "du", "une", "dans", "est", "avec", "cette",
        "nous", "notre", "pour", "aux", "ses", "leur", "plus", "très",
        "entre", "tout", "tous", "sont", "être",
    )

    /** 德语常见虚词。 */
    private val DE_WORDS: Set<String> = setOf(
        "der", "die", "das", "und", "ist", "nicht", "ein", "eine", "zu",
        "mit", "für", "auf", "von", "dem", "den", "sich", "auch", "werden",
        "bei", "aus", "zum", "zur", "nur", "mehr", "diese", "dieser",
    )

    /** 西班牙语常见虚词。 */
    private val ES_WORDS: Set<String> = setOf(
        "el", "los", "las", "una", "unos", "unas", "por", "para", "con",
        "como", "más", "pero", "este", "esta", "todos", "todas", "nuestro",
        "nuestra", "está", "están", "del", "desde", "muy", "entre", "sobre",
        "también", "donde", "cuando", "porque", "sus", "cada", "otro",
    )

    /** 常见英文虚词：这些是要翻的，不进术语表。 */
    private val EN_STOP: Set<String> = setOf(
        "the", "a", "an", "and", "or", "but", "of", "to", "in", "on", "at",
        "by", "for", "with", "from", "as", "is", "are", "was", "were", "be",
        "been", "being", "it", "its", "this", "that", "these", "those",
        "we", "our", "you", "your", "they", "their", "he", "she", "not",
        "no", "do", "does", "did", "have", "has", "had", "can", "could",
        "will", "would", "should", "may", "might", "must", "if", "then",
        "else", "when", "where", "which", "who", "what", "how", "why", "so",
        "than", "too", "very", "just", "only", "also", "into", "over",
        "under", "again", "more", "most", "some", "any", "all", "each",
        "both", "other", "such", "own", "same", "up", "out", "down",
        "about", "because", "while", "before", "after", "between",
        "through", "until", "against", "among",
    )
}
