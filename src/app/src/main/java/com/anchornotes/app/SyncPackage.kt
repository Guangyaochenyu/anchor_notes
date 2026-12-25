package com.anchornotes.app

/**
 * 同步包：把整个课库打成一段文本，导出去、导回来，两边再合并。
 *
 * 这一版 App 还没有服务器，能先做的是「同步的本地一半」：
 * 把所有笔记打成一个包，导出去（发给自己、丢进网盘），导回来，两边合并。
 * 将来接上 WebDAV 或者自家 API，只要还是这个格式、还是这套合并规则，上层一行都不用改。
 *
 * 冲突怎么判：同一个 link（就是笔记存盘用的那个键）有两条，谁的 updatedAt 大听谁的；
 * 一样大听本地的 —— 本机刚改的东西不该被远端同一时刻的内容盖掉，
 * 而且这样合并是幂等的：合并两遍跟合并一遍一样，两台手机不会来回震荡。
 *
 * 这个文件只放纯逻辑：不 import 任何 android 类，不联网，也不引第三方 JSON 库。
 * JSON 的生成和解析都手写在文件末尾，理由写在那里。
 */
object SyncPackage {

    /** 当前包格式的版本号。格式变了就加一；拆到不认识的版本就返回 null，不瞎猜。 */
    const val VERSION = 1

    /** 一条笔记。 */
    class Entry(
        /** 这节课的键：跟笔记存盘用的键一样。 */
        val link: String,
        /** 标题。 */
        val title: String,
        /** 笔记正文（Markdown）。 */
        val markdown: String,
        /** 最后修改时间：毫秒。 */
        val updatedAt: Long,
    )

    /** 一个同步包。 */
    class Package(
        /** 包格式版本：以后格式变了就加一。 */
        val version: Int,
        /** 打包时间：毫秒。 */
        val exportedAt: Long,
        /** 里面的笔记。 */
        val entries: List<Entry>,
    )

    /**
     * 打包成一段 JSON 文本。
     *
     * 用 JSON 而不是自定义格式，因为这个包将来要落到网盘、Git、WebDAV 上：
     * JSON 谁都认，出问题能拿眼睛看、能拿别的工具读。
     * 字段顺序写死（顶层 version、exportedAt、entries；每条 link、title、markdown、updatedAt），
     * 同一个课库打出来的包长得一模一样，两份包拿文本编辑器对着比也看得明白。
     *
     * 正文原样放进去，只转义 JSON 该转的那些字符：
     * 笔记里的时间戳标签、换行都原样保留，导回来还是那一课。
     */
    fun pack(entries: List<Entry>, exportedAt: Long): String {
        val sb = StringBuilder()
        sb.append("{\n")
        sb.append("  \"version\": ").append(VERSION).append(",\n")
        sb.append("  \"exportedAt\": ").append(exportedAt).append(",\n")
        sb.append("  \"entries\": [")
        if (entries.isEmpty()) {
            // 空课库也是合法的包：别打出一个半截的数组
            sb.append("]\n}")
            return sb.toString()
        }
        sb.append("\n")
        for (i in entries.indices) {
            val one = entries[i]
            sb.append("    {")
            sb.append("\"link\": ").append(jsonString(one.link))
            sb.append(", \"title\": ").append(jsonString(one.title))
            sb.append(", \"markdown\": ").append(jsonString(one.markdown))
            sb.append(", \"updatedAt\": ").append(one.updatedAt)
            sb.append("}")
            if (i < entries.size - 1) sb.append(",")
            sb.append("\n")
        }
        sb.append("  ]\n}")
        return sb.toString()
    }

    /**
     * 拆包。
     *
     * 认不出来就返回 null，调用方只要管「成功」和「失败」两种情况：
     * 文本坏掉、不是 JSON、版本不认识（包括比现在更新的版本）都算失败。
     * 宁可让用户重导一次，也不要拿半懂不懂的内容去覆盖课库。
     *
     * 容忍的地方：每条笔记缺 updatedAt 当 0（早先的包可能没这个字段），
     * 缺 title、markdown 当空串，没见过的字段直接忽略，entries 是空数组也没问题。
     * 顶层 version 必须有，而且要等于当前版本，别的都不认。
     *
     * 没有 link 的条目会被丢掉：合并靠 link 认人，没有键的笔记认不出是谁，
     * 留在里面只会把课库搅乱。
     */
    fun unpack(text: String): Package? {
        val root = Parser(text).parseWhole() ?: return null
        val obj = root as? Json.Obj ?: return null
        val rawVersion = (obj.fields["version"] as? Json.Num)?.value ?: return null
        // 版本必须是整数：1.5 不是版本号；只认自己这一版，更新的版本将来再说
        if (rawVersion != VERSION.toDouble()) return null
        val exportedAt = (obj.fields["exportedAt"] as? Json.Num)?.value?.toLong() ?: 0L
        val entries = ArrayList<Entry>()
        val arr = obj.fields["entries"] as? Json.Arr
        if (arr != null) {
            for (item in arr.items) {
                val one = item as? Json.Obj ?: continue
                val link = textOf(one.fields["link"])
                if (link.isEmpty()) continue
                entries.add(
                    Entry(
                        link,
                        textOf(one.fields["title"]),
                        textOf(one.fields["markdown"]),
                        numberOf(one.fields["updatedAt"]),
                    ),
                )
            }
        }
        return Package(VERSION, exportedAt, entries)
    }

    /**
     * 合并两份：同一个 link 听 updatedAt 大的那份；本地的没有就补进去。
     *
     * 结果按 link 排好（字典序）：这样同一份课库合并两遍结果都一样，
     * 拿两边的包对着比也只看得出内容差在哪，不用再自己排一遍。
     */
    fun merge(local: List<Entry>, remote: List<Entry>): List<Entry> {
        val byLink = LinkedHashMap<String, Entry>()
        for (one in local) {
            val old = byLink[one.link]
            if (old == null || one.updatedAt > old.updatedAt) byLink[one.link] = one
        }
        for (one in remote) {
            val old = byLink[one.link]
            // 一样大听先放进来的那份：本地先放，所以一样大听本地的
            if (old == null || one.updatedAt > old.updatedAt) byLink[one.link] = one
        }
        return byLink.values.sortedBy { it.link }
    }

    /**
     * 本地比对方新的：这些是要往上传的。
     *
     * 两边都有同一个 link 时，只有本地 updatedAt 严格更大才算要上传；
     * 一样大不算：多半内容本来就一样，没必要再传一遍。
     */
    fun toUpload(local: List<Entry>, remote: List<Entry>): List<Entry> {
        val remoteByLink = newestByLink(remote)
        val out = ArrayList<Entry>()
        for (one in local) {
            val other = remoteByLink[one.link]
            if (other == null || one.updatedAt > other.updatedAt) out.add(one)
        }
        return out.sortedBy { it.link }
    }

    /**
     * 对方比本地新的：这些是要拿回来的。
     *
     * 对方独有的当然要拿回来；两边都有同一个 link 时，只有对方 updatedAt
     * 严格更大才算。一模一样的两边都不出现，不来回折腾。
     */
    fun toDownload(local: List<Entry>, remote: List<Entry>): List<Entry> {
        val localByLink = newestByLink(local)
        val out = ArrayList<Entry>()
        for (one in remote) {
            val other = localByLink[one.link]
            if (other == null || one.updatedAt > other.updatedAt) out.add(one)
        }
        return out.sortedBy { it.link }
    }

    /**
     * 两条笔记是不是同一条：link 一样就是同一条。
     *
     * 只看 link，不看标题和正文：同一节课的笔记标题可能改过，
     * 正文更是天天变，拿它们认人只会认错。
     */
    fun isSame(a: Entry, b: Entry): Boolean = a.link == b.link

    /** 同一个 link 出现多次时，留最后修改时间最大的那条。 */
    private fun newestByLink(entries: List<Entry>): Map<String, Entry> {
        val byLink = LinkedHashMap<String, Entry>()
        for (one in entries) {
            val old = byLink[one.link]
            if (old == null || one.updatedAt > old.updatedAt) byLink[one.link] = one
        }
        return byLink
    }

    /** 取一个字段里的文字：不是字符串就当空串，null 也一样。 */
    private fun textOf(value: Json?): String = when (value) {
        is Json.Str -> value.text
        else -> ""
    }

    /** 取一个字段里的数字：缺了、坏了都当 0。 */
    private fun numberOf(value: Json?): Long = when (value) {
        is Json.Num -> value.value.toLong()
        is Json.Str -> value.text.toLongOrNull() ?: 0L
        else -> 0L
    }

    /**
     * 把一段文字写成 JSON 字符串（带两边的引号）。
     *
     * 换行、反斜杠、引号这些必须转义，不然打出来的 JSON 自己都读不回来；
     * 其余控制字符写成 \uXXXX，免得文本编辑器里出现看不见的怪字符。
     * 笔记里的中文、emoji、HTML 标签都原样留着，不做别的加工。
     */
    private fun jsonString(text: String): String {
        val sb = StringBuilder()
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> {
                    if (ch < ' ') sb.append("\\u").append(hex4(ch.code)) else sb.append(ch)
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    /** 四个十六进制数字，不带 0x 前缀。 */
    private fun hex4(code: Int): String {
        val digits = "0123456789abcdef"
        val sb = StringBuilder()
        sb.append(digits[(code shr 12) and 0xF])
        sb.append(digits[(code shr 8) and 0xF])
        sb.append(digits[(code shr 4) and 0xF])
        sb.append(digits[code and 0xF])
        return sb.toString()
    }

    /**
     * 一个够用的 JSON 值。
     *
     * 只认六种：对象、数组、字符串、数字、布尔、空。
     * 这里只做同步包用得上的那几种，多余的没必要。
     */
    private sealed class Json {
        /** 一个对象：字段按原顺序存着。 */
        class Obj(val fields: Map<String, Json>) : Json()

        /** 一个数组。 */
        class Arr(val items: List<Json>) : Json()

        /** 一个字符串。 */
        class Str(val text: String) : Json()

        /** 一个数字。毫秒时间戳用 Double 装得下（2^53 以内都是精确的）。 */
        class Num(val value: Double) : Json()

        /** true / false。 */
        class Bool(val flag: Boolean) : Json()

        /** null。 */
        object Null : Json()
    }

    /**
     * 手写的小 JSON 解析器。
     *
     * 为什么不用现成的库：这个模块不 import 任何 android 类，也不引第三方依赖，
     * 免得为了一个「读一段文本」把依赖表撑大，还怕将来的依赖跟别的地方打架。
     * 而且需求很小——一个对象、一个数组、几个标量，几十行就能写完，还更好测。
     *
     * 写法是常见的递归下降：认到左括号就往里读，读不动就返回 null。
     * 任何一步不对劲（引号没闭合、少了逗号、括号不配对）一律当坏包。
     */
    private class Parser(private val src: String) {

        /** 现在读到第几个字符。 */
        private var pos = 0

        /** 解析整个文本；有任何一步不对就返回 null。 */
        fun parseWhole(): Json? {
            skipSpaces()
            val value = parseValue() ?: return null
            skipSpaces()
            // 后面还剩东西：这就不是一个完整的包
            if (pos != src.length) return null
            return value
        }

        /** 读一个值。 */
        private fun parseValue(): Json? {
            if (pos >= src.length) return null
            val c = src[pos]
            if (c == '{') return parseObject()
            if (c == '[') return parseArray()
            if (c == '"') {
                val text = parseString() ?: return null
                return Json.Str(text)
            }
            if (c == 't') return parseLiteral("true", Json.Bool(true))
            if (c == 'f') return parseLiteral("false", Json.Bool(false))
            if (c == 'n') return parseLiteral("null", Json.Null)
            return parseNumber()
        }

        /** 读一个对象。 */
        private fun parseObject(): Json? {
            pos++ // 跳过 '{'
            val fields = LinkedHashMap<String, Json>()
            skipSpaces()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return Json.Obj(fields)
            }
            while (true) {
                skipSpaces()
                if (pos >= src.length || src[pos] != '"') return null
                val key = parseString() ?: return null
                skipSpaces()
                if (pos >= src.length || src[pos] != ':') return null
                pos++
                skipSpaces()
                val value = parseValue() ?: return null
                // 同一个字段名出现两次：后一个盖前一个，跟大多数 JSON 库一样
                fields[key] = value
                skipSpaces()
                if (pos >= src.length) return null
                val c = src[pos]
                if (c == ',') {
                    pos++
                    continue
                }
                if (c == '}') {
                    pos++
                    return Json.Obj(fields)
                }
                return null
            }
        }

        /** 读一个数组。 */
        private fun parseArray(): Json? {
            pos++ // 跳过 '['
            val items = ArrayList<Json>()
            skipSpaces()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return Json.Arr(items)
            }
            while (true) {
                skipSpaces()
                val value = parseValue() ?: return null
                items.add(value)
                skipSpaces()
                if (pos >= src.length) return null
                val c = src[pos]
                if (c == ',') {
                    pos++
                    continue
                }
                if (c == ']') {
                    pos++
                    return Json.Arr(items)
                }
                return null
            }
        }

        /** 读一个字符串（含转义）。 */
        private fun parseString(): String? {
            pos++ // 跳过开头的引号
            val sb = StringBuilder()
            while (true) {
                if (pos >= src.length) return null
                val ch = src[pos]
                if (ch == '"') {
                    pos++
                    return sb.toString()
                }
                if (ch == '\\') {
                    pos++
                    if (pos >= src.length) return null
                    val esc = src[pos]
                    when (esc) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            val code = readHex4() ?: return null
                            sb.append(code.toChar())
                        }
                        else -> return null
                    }
                    pos++
                    continue
                }
                // 没转义的字符原样收下（换行算坏包，JSON 的字符串里不能有裸换行）
                if (ch == '\n' || ch == '\r') return null
                sb.append(ch)
                pos++
            }
        }

        /** 读 \u 后面那四个十六进制数字。 */
        private fun readHex4(): Int? {
            // 现在 pos 指着 u，四位十六进制在它后面
            if (pos + 4 >= src.length) return null
            var value = 0
            for (i in 1..4) {
                val c = src[pos + i]
                val digit = when (c) {
                    in '0'..'9' -> c - '0'
                    in 'a'..'f' -> c - 'a' + 10
                    in 'A'..'F' -> c - 'A' + 10
                    else -> return null
                }
                value = value * 16 + digit
            }
            pos += 4
            return value
        }

        /** 读一个数字（整数和小数都认）。 */
        private fun parseNumber(): Json? {
            val start = pos
            if (pos < src.length && (src[pos] == '-' || src[pos] == '+')) pos++
            var digits = 0
            while (pos < src.length && src[pos].isDigit()) {
                pos++
                digits++
            }
            if (pos < src.length && src[pos] == '.') {
                pos++
                while (pos < src.length && src[pos].isDigit()) {
                    pos++
                    digits++
                }
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                pos++
                if (pos < src.length && (src[pos] == '-' || src[pos] == '+')) pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            if (digits == 0) return null
            val value = src.substring(start, pos).toDoubleOrNull() ?: return null
            return Json.Num(value)
        }

        /** 读 true / false / null 这种固定写法。 */
        private fun parseLiteral(word: String, value: Json): Json? {
            if (!src.startsWith(word, pos)) return null
            pos += word.length
            return value
        }

        /** 跳过空白。 */
        private fun skipSpaces() {
            while (pos < src.length) {
                val c = src[pos]
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++ else break
            }
        }
    }
}
