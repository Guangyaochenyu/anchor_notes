package com.anchornotes.app

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToLong

/**
 * JSON 解析出错。
 *
 * 放在 object 外面（文件级私有）：解析器在 object 里面，
 * 引用同文件里的私有类不会有可见性的麻烦。
 */
private class JsonError(message: String) : Exception(message)

/**
 * 间隔重复调度（FSRS 简化版）：按评分安排一张卡下次出现的时间。
 *
 * 为什么要有这一块：v0.3.0 已经能把笔记抽成问答卡了，卡有了，可「什么时候该复习」还是空的。
 * 背书靠的不是意志力，是安排——今天该看的卡今天看，别的时候就不看。
 * 所以这里给一张卡一个评分（忘了 / 吃力 / 答对 / 太简单），算出它下次该出现的时间，
 * 以及今天该复习哪几张。
 *
 * 公式出处：FSRS（Free Spaced Repetition Scheduler，py-fsrs / fsrs-optimizer 的官方实现）。
 * 这里只借它的形状，不是完整版：完整的 FSRS 有二十来个要靠复习历史拟合的权重，
 * 而一张笔记抽出来的卡通常只复习几次，拟合不出东西，硬套只会得到一堆看着精确的假数字。
 * 所以下面把权重换成几个能讲清楚的常数，行为照着 FSRS 来：
 * 记住 → 间隔变长；忘了 → 间隔变短、难度上升。
 *
 * 这一份是纯逻辑：不碰安卓的类，机器上就能跑测试，界面层（MainActivity）
 * 只管调用和存盘。
 */
object SrsScheduler {

    /** 一张卡的调度状态：题面 + 调度器记着的那些数。 */
    data class Card(
        /** 这张卡的记号：跟抽卡时用的是同一个（同一份笔记每次生成都一样）。 */
        val id: String,
        /** 问什么。 */
        val question: String,
        /** 答什么。 */
        val answer: String,
        /** 它来自视频的哪一刻（毫秒）：答错时跳回去。 */
        val atMs: Long,
        /** 稳定度（天）：能撑多久不忘。 */
        val stability: Double,
        /** 难度（1 到 10）：越高越难记住。 */
        val difficulty: Double,
        /** 下次该复习的时刻（毫秒）。 */
        val dueAt: Long,
        /** 上次复习的时刻（毫秒）：新卡就是它被建起来的时候。 */
        val lastAt: Long,
        /** 复习过几次。 */
        val reps: Int,
        /** 忘了几次。 */
        val lapses: Int,
    )

    /** 完全忘了。 */
    const val AGAIN = 1

    /** 答得吃力，想了很久。 */
    const val HARD = 2

    /** 正常答对。 */
    const val GOOD = 3

    /** 太简单了，不用想。 */
    const val EASY = 4

    /** 一天多少毫秒。 */
    const val DAY_MS = 86_400_000L

    /**
     * 按评分安排下一次复习。
     *
     * 评分不在 1 到 4 之间（界面传错了、或者将来加了新评分忘了适配）就当 AGAIN：
     * 结果必须是确定的，不能出现「不知道该按哪种算」的卡。
     * 当 AGAIN 最保守——忘了的东西很快再见，比卡住不动安全。
     */
    fun schedule(card: Card, rating: Int, now: Long): Card {
        val mark = normalizeRating(rating)
        val stability = card.stability.saneStability()
        val difficulty = card.difficulty.saneDifficulty()
        // 答之前的保持率：记得越牢，这次答对能涨的稳定度越少
        val kept = retention(card, now)

        val nextStability: Double
        val nextDifficulty: Double
        val intervalDays: Double
        if (mark == AGAIN) {
            // FSRS 的 w11：忘了以后稳定度掉到四成左右
            nextStability = clampStability(stability * AGAIN_FACTOR)
            // 难度跟着涨（rating 越低涨得越多）
            nextDifficulty = clampDifficulty(difficulty + DIFFICULTY_STEP * (3 - mark))
            // FSRS 里 AGAIN 走的是学习步长（几分钟就重来），这里简化成一天
            intervalDays = 1.0
        } else {
            // 吃力打折、太简单加分：FSRS 的 hardPenalty / easyBonus
            val bonus = when (mark) {
                HARD -> HARD_BONUS
                EASY -> EASY_BONUS
                else -> 1.0
            }
            // FSRS 稳定度公式的简化版，见下面的说明
            val growth = 1.0 + GROWTH * (11.0 - difficulty) / 10.0 * (2.0 - kept)
            nextStability = clampStability(stability * growth * bonus)
            nextDifficulty = clampDifficulty(difficulty - DIFFICULTY_STEP * (mark - 3))
            intervalDays = maxOf(1.0, intervalFor(nextStability))
        }

        val dueAt = now + (intervalDays * DAY_MS.toDouble()).roundToLong()
        return Card(
            id = card.id,
            question = card.question,
            answer = card.answer,
            atMs = card.atMs,
            stability = nextStability,
            difficulty = nextDifficulty,
            dueAt = dueAt,
            lastAt = now,
            reps = card.reps + 1,
            lapses = if (mark == AGAIN) card.lapses + 1 else card.lapses,
        )
    }

    /**
     * 新卡的样子。
     *
     * 新卡今天就该学：抽出来的卡丢到明天才第一次看，等于白抽。
     * 所以到期时刻就是现在，稳定度给 1 天（刚学的卡本来也撑不了多久），
     * 难度给 5（中间值，不预设这卡好记还是难记）。
     */
    fun initial(now: Long, id: String, question: String, answer: String, atMs: Long): Card =
        Card(
            id = id,
            question = question,
            answer = answer,
            atMs = atMs,
            stability = INITIAL_STABILITY,
            difficulty = INITIAL_DIFFICULTY,
            dueAt = now,
            lastAt = now,
            reps = 0,
            lapses = 0,
        )

    /**
     * 把抽出来的问答卡接成一张待复习的卡。
     *
     * id 直接用抽卡时的那个：同一份笔记每次抽出来的 id 都一样，
     * 复习进度才对得上号（这是 QuizCards 用内容算 id 的原因）。
     */
    fun fromQuiz(card: QuizCards.Card, now: Long): Card =
        initial(now, card.id, card.question, card.answer, card.atMs)

    /**
     * 到期的卡：今天该复习的就是这些。
     * 按到期先后排：早到期的前面，先把欠着的补了。
     */
    fun due(cards: List<Card>, now: Long): List<Card> =
        cards.filter { it.dueAt <= now }.sortedBy { it.dueAt }

    /**
     * 现在的记忆保持率：0 到 1。
     *
     * 公式：FSRS-4.5 的遗忘曲线 R(t) = (1 + t / (9·S))^(-1)。
     * t 是距上次复习的天数，S 是稳定度。S=10、过了 10 天，R 约 0.9。
     * 这条曲线是 FSRS 的核心：它把「稳定度」换算成「现在还记得的概率」，
     * 界面上就能直接告诉人「这张大概还剩八成印象」。
     */
    fun retention(card: Card, now: Long): Double {
        val s = card.stability.saneStability()
        if (s <= 0.0) return 0.0
        val days = (now - card.lastAt).toDouble() / DAY_MS.toDouble()
        // 时间倒流（改系统时间）时也按刚复习完算
        if (days <= 0.0) return 1.0
        val r = 1.0 / (1.0 + days / (9.0 * s))
        return r.coerceIn(0.0, 1.0)
    }

    /**
     * 今天复习了多少张：这些卡里今天真的复习过的才算。
     * 新卡（还没复习过）不算——它是今天要学的，不是今天学过的。
     */
    fun reviewCount(cards: List<Card>): Int =
        reviewCount(cards, System.currentTimeMillis())

    /** 指定时刻看：那天复习了多少张。 */
    fun reviewCount(cards: List<Card>, now: Long): Int =
        cards.count { it.reps > 0 && sameDay(it.lastAt, now) }

    /**
     * 存成一行 JSON。
     *
     * 字段名跟 ReviewState 一样用驼峰，写法也跟它一个路子：扁平对象，一个字段一行的事。
     * 这里自己写而不用 org.json：那是安卓的类，在机器上跑测试只会拿到桩，
     * 纯逻辑模块不该依赖它。
     */
    fun toJson(card: Card): String {
        val sb = StringBuilder()
        sb.append('{')
        sb.append("\"id\":\"").append(escape(card.id)).append("\",")
        sb.append("\"question\":\"").append(escape(card.question)).append("\",")
        sb.append("\"answer\":\"").append(escape(card.answer)).append("\",")
        sb.append("\"atMs\":").append(card.atMs).append(',')
        sb.append("\"stability\":").append(card.stability).append(',')
        sb.append("\"difficulty\":").append(card.difficulty).append(',')
        sb.append("\"dueAt\":").append(card.dueAt).append(',')
        sb.append("\"lastAt\":").append(card.lastAt).append(',')
        sb.append("\"reps\":").append(card.reps).append(',')
        sb.append("\"lapses\":").append(card.lapses)
        sb.append('}')
        return sb.toString()
    }

    /**
     * 读回一张卡；读不出来就是 null。
     *
     * 缺字段、数值坏掉、根本不是 JSON，都算读不出来：
     * 复习进度宁可没有，也不能是错的——错的会让卡永远卡在错的状态里。
     */
    fun fromJson(text: String): Card? {
        if (text.isBlank()) return null
        val map = try {
            MiniJson(text).parseObject()
        } catch (_: Throwable) {
            null
        } ?: return null
        val id = map["id"] as? String ?: return null
        val question = map["question"] as? String ?: return null
        val answer = map["answer"] as? String ?: return null
        val atMs = map["atMs"] as? Double ?: return null
        val stability = map["stability"] as? Double ?: return null
        val difficulty = map["difficulty"] as? Double ?: return null
        val dueAt = map["dueAt"] as? Double ?: return null
        val lastAt = map["lastAt"] as? Double ?: return null
        val reps = map["reps"] as? Double ?: return null
        val lapses = map["lapses"] as? Double ?: return null
        return Card(
            id = id,
            question = question,
            answer = answer,
            atMs = atMs.toLong(),
            stability = stability.saneStability(),
            difficulty = difficulty.saneDifficulty(),
            dueAt = dueAt.toLong(),
            lastAt = lastAt.toLong(),
            reps = reps.toInt(),
            lapses = lapses.toInt(),
        )
    }

    /**
     * 导出成一张复习表：一眼看出问什么、什么时候该复习。
     * 一张卡一行，行太长不好读，所以压成一行。
     */
    fun export(cards: List<Card>): String {
        val sb = StringBuilder()
        for (card in cards) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append("- **Q**: ").append(oneLine(card.question))
            sb.append("  ·  A: ").append(oneLine(card.answer))
            sb.append("  ·  下次复习: ").append(dateOf(card.dueAt))
        }
        return sb.toString()
    }

    // 下面是内部的东西

    /**
     * 间隔天数：FSRS 由遗忘曲线反解出来的。
     *
     * 官方做法：给定目标保持率 R_target，解 (1 + t/(9·S))^(-1) = R_target，
     * 得 t = 9·S·(R_target^(-1) - 1)。R_target = 0.9 时系数正好是 1，间隔约等于稳定度。
     * 所以「稳定度涨了，间隔自然跟着涨」这件事不是硬凑的，是这条公式本来就这样。
     */
    private fun intervalFor(stability: Double): Double =
        9.0 * stability * (1.0 / TARGET_RETENTION - 1.0)

    /** 评分不在 1 到 4 里就当 AGAIN。 */
    private fun normalizeRating(rating: Int): Int =
        if (rating in AGAIN..EASY) rating else AGAIN

    /** 稳定度夹在合理区间里：不会负数，也不会 NaN。 */
    private fun Double.saneStability(): Double {
        if (isNaN() || isInfinite()) return INITIAL_STABILITY
        return coerceIn(MIN_STABILITY, MAX_STABILITY)
    }

    /** 难度夹在 1 到 10 之间（FSRS 的难度范围）。 */
    private fun Double.saneDifficulty(): Double {
        if (isNaN() || isInfinite()) return INITIAL_DIFFICULTY
        return coerceIn(MIN_DIFFICULTY, MAX_DIFFICULTY)
    }

    private fun clampStability(value: Double): Double = value.saneStability()

    private fun clampDifficulty(value: Double): Double = value.saneDifficulty()

    /** 两个时刻是不是同一个日历日。 */
    private fun sameDay(a: Long, b: Long): Boolean {
        val fmt = SimpleDateFormat("yyyyMMdd", Locale.US)
        return fmt.format(Date(a)) == fmt.format(Date(b))
    }

    /** 到期时刻写成日期。 */
    private fun dateOf(dueAt: Long): String {
        if (dueAt <= 0L) return "未定"
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(dueAt))
    }

    /** 压成一行：导出的表不能一段一段。 */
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

    /** JSON 里的字符串转义。 */
    private fun escape(text: String): String {
        val sb = StringBuilder(text.length + 8)
        for (c in text) {
            when {
                c == '"' -> sb.append("\\\"")
                c == '\\' -> sb.append("\\\\")
                c == '\n' -> sb.append("\\n")
                c == '\r' -> sb.append("\\r")
                c == '\t' -> sb.append("\\t")
                c == '\b' -> sb.append("\\b")
                c < ' ' -> sb.append("\\u").append(String.format(Locale.US, "%04x", c.code))
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /**
     * 极小的 JSON 解析器：只认我们要用的那种扁平对象。
     *
     * 不用 org.json 是因为它是安卓的类，机器上跑测试只会拿到桩。
     * 遇到不认识的一律当坏：宁可不读，也不要读出一张半截的卡。
     */
    private class MiniJson(private val src: String) {

        /** 读到哪儿了。 */
        private var pos = 0

        /** 解析出一个扁平对象。 */
        fun parseObject(): Map<String, Any?> {
            skipBlank()
            expect('{')
            val map = LinkedHashMap<String, Any?>()
            skipBlank()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipBlank()
                val key = readString()
                skipBlank()
                expect(':')
                skipBlank()
                map[key] = readValue()
                skipBlank()
                val c = peek()
                if (c == ',') {
                    pos++
                    continue
                }
                if (c == '}') {
                    pos++
                    return map
                }
                throw JsonError("对象里多了别的东西")
            }
        }

        /** 下一个字符，没有了就是 null。 */
        private fun peek(): Char? = if (pos < src.length) src[pos] else null

        /** 跳过空白。 */
        private fun skipBlank() {
            while (pos < src.length && src[pos].isWhitespace()) pos++
        }

        /** 要这个字符，不是就坏。 */
        private fun expect(ch: Char) {
            if (peek() != ch) throw JsonError("该是 " + ch)
            pos++
        }

        /** 读一个字符串，把转义解开。 */
        private fun readString(): String {
            if (peek() != '"') throw JsonError("字符串缺引号")
            pos++
            val sb = StringBuilder()
            while (true) {
                if (pos >= src.length) throw JsonError("字符串没结尾")
                val c = src[pos++]
                if (c == '"') return sb.toString()
                if (c != '\\') {
                    sb.append(c)
                    continue
                }
                if (pos >= src.length) throw JsonError("转义没结尾")
                when (src[pos++]) {
                    '"' -> sb.append('"')
                    '\\' -> sb.append('\\')
                    '/' -> sb.append('/')
                    'b' -> sb.append('\b')
                    'f' -> sb.append('\u000C')
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    'u' -> {
                        if (pos + 4 > src.length) throw JsonError("Unicode 转义坏了")
                        val code = src.substring(pos, pos + 4).toIntOrNull(16)
                            ?: throw JsonError("Unicode 转义坏了")
                        sb.append(code.toChar())
                        pos += 4
                    }
                    else -> throw JsonError("不认识的转义")
                }
            }
        }

        /** 读一个值。 */
        private fun readValue(): Any? {
            return when (peek()) {
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                '{' -> throw JsonError("不支持嵌套对象")
                '[' -> throw JsonError("不支持数组")
                else -> readNumber()
            }
        }

        /** 读关键字。 */
        private fun readLiteral(word: String, value: Any?): Any? {
            if (!src.startsWith(word, pos)) throw JsonError("关键字不对")
            pos += word.length
            return value
        }

        /** 读一个数字。 */
        private fun readNumber(): Double {
            val start = pos
            if (peek() == '-') pos++
            while (pos < src.length && src[pos] in '0'..'9') pos++
            if (pos < src.length && src[pos] == '.') {
                pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos] in '0'..'9') pos++
            }
            val text = src.substring(start, pos)
            return text.toDoubleOrNull() ?: throw JsonError("数字坏了")
        }
    }

    // 常量都放在这个 object 里：Kotlin 不允许 object 里面再套 companion object

    /** 新卡的稳定度：1 天（刚学的卡本来也撑不了多久）。 */
    private const val INITIAL_STABILITY = 1.0

    /** 新卡的难度：5，中间值。 */
    private const val INITIAL_DIFFICULTY = 5.0

    /** 稳定度下限：再小也还是正数，不然间隔算不出来。 */
    private const val MIN_STABILITY = 0.1

    /** 稳定度上限：100 年，够用了，再长也没人活到。 */
    private const val MAX_STABILITY = 36500.0

    /** 难度下限：FSRS 的难度范围是 1 到 10。 */
    private const val MIN_DIFFICULTY = 1.0

    /** 难度上限：FSRS 的难度范围是 1 到 10。 */
    private const val MAX_DIFFICULTY = 10.0

    /**
     * 答对时稳定度的增长强度。
     *
     * 官方公式（FSRS-5）：
     *   S' = S · (1 + e^{w8} · (11 - D) · S^{-w9} · (e^{(1-R)·w10} - 1) · w14)
     * 简化了三点：
     *   1. e^{w8}、S^{-w9}、(e^{(1-R)·w10} - 1)、w14 四个权重合成这一个系数；
     *   2. S^{-w9} 那一项去掉，改用 (11 - D)/10 表达「简单的卡涨得快」；
     *   3. (e^{(1-R)·w10} - 1) 用 (2 - R) 线性代替：记得越牢涨得越少，
     *      但 R=1 时也还有 1 倍的底，不会出现「刚答对就一点不涨」。
     */
    private const val GROWTH = 2.0

    /** 答错时稳定度掉到几成（FSRS 的 w11，约 0.4）。 */
    private const val AGAIN_FACTOR = 0.4

    /** 答得吃力：稳定度打折（FSRS 的 hardPenalty）。 */
    private const val HARD_BONUS = 0.6

    /** 太简单：稳定度多涨些（FSRS 的 easyBonus）。 */
    private const val EASY_BONUS = 1.4

    /** 难度一步动多少：FSRS-5 的 w6 是 0.5。 */
    private const val DIFFICULTY_STEP = 0.5

    /** 目标保持率 0.9：复习安排的目标就是「九成的时候还记得」。 */
    private const val TARGET_RETENTION = 0.9
}
