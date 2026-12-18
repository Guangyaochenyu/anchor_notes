package com.anchornotes.app

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.ReplacementSpan
import android.text.style.StyleSpan
import android.text.style.SubscriptSpan
import android.text.style.SuperscriptSpan

/**
 * 行内 LaTeX：把 $...$、\(...\)、\[...\] 里的公式换成能直接显示的样子。
 *
 * 不依赖第三方库，用系统自带的 span 就够用了：变量斜体、上标下标、分式堆叠、
 * 希腊字母和常用符号换成对应的 Unicode 字符。做不到的结构（矩阵、多行对齐）按原样输出文字。
 */
object LatexInline {

    /** 公式里一小段的样式。 */
    enum class Style { NORMAL, ITALIC, UPRIGHT, SUP, SUB, FRACTION }

    /** 公式里的一小段：[text] 是要显示的文字，[den] 只在 [Style.FRACTION] 时有值（分母）。 */
    data class Piece(val text: String, val style: Style = Style.NORMAL, val den: String? = null)

    /** 切出来的一段：普通文字，或者一段已经拆好的公式。 */
    sealed class Segment {
        data class Plain(val text: String) : Segment()
        data class Math(val pieces: List<Piece>) : Segment()
    }

    /** 一段在原文里的位置：调用方好按位置上色。 */
    data class Ranged(val segment: Segment, val start: Int, val end: Int)

    /** 把文字切成"普通文字"和"公式"两类；没闭合的定界符按普通文字算。 */
    fun split(text: String): List<Segment> = splitRanged(text).map { it.segment }

    /** 和 [split] 一样，但每一段都带着它在原文里的范围。 */
    fun splitRanged(text: String): List<Ranged> {
        val out = ArrayList<Ranged>()
        val plain = StringBuilder()
        var plainStart = 0
        var i = 0
        while (i < text.length) {
            val open = opener(text, i)
            if (open == null) {
                if (plain.isEmpty()) plainStart = i
                plain.append(text[i])
                i++
                continue
            }
            val close = text.indexOf(open.second, i + open.first)
            if (close < 0) {
                if (plain.isEmpty()) plainStart = i
                plain.append(text[i])
                i++
                continue
            }
            if (plain.isNotEmpty()) {
                out += Ranged(Segment.Plain(plain.toString()), plainStart, i)
                plain.setLength(0)
            }
            val source = text.substring(i + open.first, close)
            val pieces = render(source)
            val end = close + open.second.length
            val segment = if (pieces.isEmpty()) Segment.Plain(source) else Segment.Math(pieces)
            out += Ranged(segment, i, end)
            i = end
        }
        if (plain.isNotEmpty()) out += Ranged(Segment.Plain(plain.toString()), plainStart, text.length)
        return out
    }

    /** 定界符：返回（开的长度，闭的字符串）；不是定界符就返回 null。 */
    private fun opener(text: String, i: Int): Pair<Int, String>? {
        val c = text[i]
        if (c == '$') {
            return if (i + 1 < text.length && text[i + 1] == '$') 2 to "$$" else 1 to "$"
        }
        if (c == '\\' && i + 1 < text.length) {
            if (text[i + 1] == '(') return 2 to "\\)"
            if (text[i + 1] == '[') return 2 to "\\]"
        }
        return null
    }

    /** 把 [text] 追加到 [builder]：公式去掉定界符并加上样式。 */
    fun append(builder: SpannableStringBuilder, text: String) {
        for (segment in split(text)) appendSegment(builder, segment)
    }

    /** 把切好的一段追加到 [builder]。 */
    fun appendSegment(builder: SpannableStringBuilder, segment: Segment) {
        when (segment) {
            is Segment.Plain -> builder.append(segment.text)
            is Segment.Math -> segment.pieces.forEach { appendPiece(builder, it) }
        }
    }

    private fun appendPiece(builder: SpannableStringBuilder, piece: Piece) {
        val start = builder.length
        if (piece.style == Style.FRACTION) {
            // 占位文字用"分子/分母"，万一 span 没生效也读得懂
            builder.append(piece.text).append('/').append(piece.den.orEmpty())
        } else {
            builder.append(piece.text)
        }
        val end = builder.length
        if (end == start) return
        when (piece.style) {
            Style.ITALIC -> builder.setSpan(
                StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            Style.UPRIGHT -> builder.setSpan(
                StyleSpan(Typeface.NORMAL), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            Style.SUP -> {
                builder.setSpan(SuperscriptSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                builder.setSpan(RelativeSizeSpan(SCRIPT_SIZE), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            Style.SUB -> {
                builder.setSpan(SubscriptSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                builder.setSpan(RelativeSizeSpan(SCRIPT_SIZE), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            Style.FRACTION -> builder.setSpan(
                FractionSpan(piece.text, piece.den.orEmpty()), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            Style.NORMAL -> Unit
        }
    }

    /** 公式源码 -> 带样式的片段。 */
    fun render(source: String): List<Piece> {
        val tokens = tokenize(source)
        if (tokens.isEmpty()) return emptyList()
        return merge(Parser(tokens).parse(false))
    }

    /** 切成记号：命令（\\alpha）、分组括号、上下标、普通字符。 */
    private fun tokenize(source: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < source.length) {
            val c = source[i]
            when {
                c == '\\' -> {
                    val j = i + 1
                    when {
                        j >= source.length -> i++
                        source[j].isLetter() -> {
                            var k = j
                            while (k < source.length && source[k].isLetter()) k++
                            out += source.substring(i, k)
                            i = k
                        }
                        else -> {
                            out += source.substring(i, j + 1)
                            i = j + 1
                        }
                    }
                }
                c == '{' || c == '}' || c == '^' || c == '_' -> {
                    out += c.toString()
                    i++
                }
                c.isWhitespace() -> {
                    if (out.isNotEmpty() && out.last() != " ") out += " "
                    i++
                }
                else -> {
                    out += c.toString()
                    i++
                }
            }
        }
        return out
    }

    /** 逐个记号拼成片段；遇到分组就递归。 */
    private class Parser(private val tokens: List<String>) {

        private var pos = 0

        fun parse(untilClose: Boolean): List<Piece> {
            val out = ArrayList<Piece>()
            while (pos < tokens.size) {
                when (val token = tokens[pos]) {
                    "}" -> {
                        pos++
                        if (untilClose) return out
                    }
                    "{" -> {
                        pos++
                        out += parse(true)
                    }
                    "^" -> {
                        pos++
                        out += script(Style.SUP)
                    }
                    "_" -> {
                        pos++
                        out += script(Style.SUB)
                    }
                    else -> {
                        pos++
                        out += token(token)
                    }
                }
            }
            return out
        }

        /** 上标或下标：后面是一个分组，或者单个符号。 */
        private fun script(style: Style): List<Piece> {
            if (pos >= tokens.size) return emptyList()
            val text = groupText()
            return if (text.isEmpty()) emptyList() else listOf(Piece(text, style))
        }

        private fun token(token: String): List<Piece> {
            if (!token.startsWith("\\")) {
                val style = if (token.length == 1 && token[0].isLetter()) Style.ITALIC else Style.NORMAL
                return listOf(Piece(token, style))
            }
            return command(token)
        }

        private fun command(name: String): List<Piece> {
            when (name) {
                "\\frac" -> {
                    val numerator = groupText()
                    val denominator = groupText()
                    if (numerator.isEmpty() || denominator.isEmpty()) {
                        return listOf(Piece("frac", Style.NORMAL))
                    }
                    return listOf(Piece(numerator, Style.FRACTION, denominator))
                }
                "\\sqrt" -> return listOf(Piece("√" + groupText(), Style.NORMAL))
                "\\text", "\\mathrm", "\\operatorname" -> {
                    return listOf(Piece(groupText(), Style.UPRIGHT))
                }
                "\\left", "\\right", "\\big", "\\Big", "\\bigg", "\\Bigg",
                "\\bigl", "\\bigr", "\\Bigl", "\\Bigr" -> return emptyList()
                "\\,", "\\;", "\\:", "\\ ", "\\\\", "\\quad", "\\qquad" -> {
                    return listOf(Piece(" ", Style.NORMAL))
                }
                "\\!" -> return emptyList()
            }
            FUNCTIONS[name]?.let { return listOf(Piece(it, Style.UPRIGHT)) }
            SYMBOLS[name]?.let { return listOf(Piece(it, Style.NORMAL)) }
            return listOf(Piece(name.removePrefix("\\"), Style.NORMAL))
        }

        /** 读一个分组（{...}）或者单个记号，返回纯文字。 */
        private fun groupText(): String {
            if (pos >= tokens.size) return ""
            if (tokens[pos] == "{") {
                pos++
                return parse(true).joinToString("") { it.text }
            }
            val token = tokens[pos]
            pos++
            return token(token).joinToString("") { it.text }
        }
    }

    /** 相邻的同样式片段合成一个，界面上少一些 span；首尾的空格去掉。 */
    private fun merge(pieces: List<Piece>): List<Piece> {
        val out = ArrayList<Piece>()
        for (piece in pieces) {
            if (piece.text.isEmpty()) continue
            val last = out.lastOrNull()
            if (last != null && last.style == piece.style && last.den == null && piece.den == null) {
                out[out.size - 1] = Piece(last.text + piece.text, last.style)
            } else {
                out += piece
            }
        }
        while (out.isNotEmpty() && out.first().text.isBlank() && out.first().den == null) out.removeAt(0)
        while (out.isNotEmpty() && out.last().text.isBlank() && out.last().den == null) out.removeAt(out.size - 1)
        return out
    }

    private const val SCRIPT_SIZE = 0.72f
    internal const val FRACTION_SCALE = 0.72f
    internal const val FRACTION_PAD = 4f
    internal const val AXIS_RATIO = 0.28f

    private val FUNCTIONS: Map<String, String> = mapOf(
        "\\sin" to "sin", "\\cos" to "cos", "\\tan" to "tan", "\\cot" to "cot",
        "\\sec" to "sec", "\\csc" to "csc", "\\arcsin" to "arcsin", "\\arccos" to "arccos",
        "\\arctan" to "arctan", "\\sinh" to "sinh", "\\cosh" to "cosh", "\\tanh" to "tanh",
        "\\ln" to "ln", "\\log" to "log", "\\lg" to "lg", "\\exp" to "exp",
        "\\lim" to "lim", "\\max" to "max", "\\min" to "min", "\\sup" to "sup",
        "\\inf" to "inf", "\\det" to "det", "\\gcd" to "gcd", "\\arg" to "arg",
        "\\deg" to "deg", "\\dim" to "dim", "\\ker" to "ker", "\\Pr" to "Pr", "\\mod" to "mod",
    )

    private val SYMBOLS: Map<String, String> = mapOf(
        "\\alpha" to "α", "\\beta" to "β", "\\gamma" to "γ", "\\delta" to "δ",
        "\\epsilon" to "ε", "\\varepsilon" to "ε", "\\zeta" to "ζ", "\\eta" to "η",
        "\\theta" to "θ", "\\vartheta" to "ϑ", "\\iota" to "ι", "\\kappa" to "κ",
        "\\lambda" to "λ", "\\mu" to "μ", "\\nu" to "ν", "\\xi" to "ξ", "\\pi" to "π",
        "\\rho" to "ρ", "\\sigma" to "σ", "\\tau" to "τ", "\\upsilon" to "υ",
        "\\phi" to "φ", "\\varphi" to "φ", "\\chi" to "χ", "\\psi" to "ψ", "\\omega" to "ω",
        "\\Gamma" to "Γ", "\\Delta" to "Δ", "\\Theta" to "Θ", "\\Lambda" to "Λ",
        "\\Xi" to "Ξ", "\\Pi" to "Π", "\\Sigma" to "Σ", "\\Phi" to "Φ", "\\Psi" to "Ψ",
        "\\Omega" to "Ω",
        "\\infty" to "∞", "\\partial" to "∂", "\\nabla" to "∇", "\\forall" to "∀",
        "\\exists" to "∃", "\\in" to "∈", "\\notin" to "∉", "\\ni" to "∋",
        "\\subset" to "⊂", "\\subseteq" to "⊆", "\\supset" to "⊃", "\\supseteq" to "⊇",
        "\\cup" to "∪", "\\cap" to "∩", "\\emptyset" to "∅", "\\varnothing" to "∅",
        "\\to" to "→", "\\rightarrow" to "→", "\\leftarrow" to "←", "\\leftrightarrow" to "↔",
        "\\Rightarrow" to "⇒", "\\Leftarrow" to "⇐", "\\Leftrightarrow" to "⇔", "\\iff" to "⇔",
        "\\mapsto" to "↦", "\\implies" to "⟹", "\\uparrow" to "↑", "\\downarrow" to "↓",
        "\\int" to "∫", "\\iint" to "∬", "\\oint" to "∮", "\\sum" to "∑", "\\prod" to "∏",
        "\\pm" to "±", "\\mp" to "∓", "\\times" to "×", "\\div" to "÷", "\\cdot" to "·",
        "\\ast" to "∗", "\\star" to "⋆", "\\bullet" to "∙", "\\circ" to "∘",
        "\\oplus" to "⊕", "\\otimes" to "⊗",
        "\\leq" to "≤", "\\le" to "≤", "\\geq" to "≥", "\\ge" to "≥", "\\neq" to "≠",
        "\\ne" to "≠", "\\approx" to "≈", "\\equiv" to "≡", "\\sim" to "∼",
        "\\simeq" to "≃", "\\cong" to "≅", "\\propto" to "∝", "\\ll" to "≪", "\\gg" to "≫",
        "\\prec" to "≺", "\\succ" to "≻",
        "\\perp" to "⊥", "\\parallel" to "∥", "\\angle" to "∠", "\\triangle" to "△",
        "\\square" to "□", "\\degree" to "°", "\\prime" to "′", "\\ldots" to "…",
        "\\cdots" to "⋯", "\\dots" to "…", "\\because" to "∵", "\\therefore" to "∴",
        "\\hbar" to "ℏ", "\\ell" to "ℓ", "\\Re" to "ℜ", "\\Im" to "ℑ", "\\aleph" to "ℵ",
        "\\vee" to "∨", "\\wedge" to "∧", "\\neg" to "¬", "\\setminus" to "∖",
        "\\mid" to "∣", "\\top" to "⊤", "\\bot" to "⊥", "\\vdash" to "⊢", "\\models" to "⊨",
    )
}

/** 分式：分子在上、分母在下，中间一条横线。 */
private class FractionSpan(
    private val numerator: String,
    private val denominator: String,
) : ReplacementSpan() {

    override fun getSize(
        paint: Paint,
        text: CharSequence,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int {
        val small = Paint(paint)
        small.textSize = paint.textSize * LatexInline.FRACTION_SCALE
        val width = maxOf(small.measureText(numerator), small.measureText(denominator))
        if (fm != null) {
            val metrics = small.fontMetricsInt
            val height = metrics.descent - metrics.ascent
            fm.ascent = minOf(fm.ascent, metrics.ascent - height / 2)
            fm.descent = maxOf(fm.descent, metrics.descent + height / 2)
            fm.top = minOf(fm.top, fm.ascent)
            fm.bottom = maxOf(fm.bottom, fm.descent)
        }
        return (width + LatexInline.FRACTION_PAD * 2).toInt()
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        val small = Paint(paint)
        small.textSize = paint.textSize * LatexInline.FRACTION_SCALE
        val numeratorWidth = small.measureText(numerator)
        val denominatorWidth = small.measureText(denominator)
        val width = maxOf(numeratorWidth, denominatorWidth)
        val left = x + LatexInline.FRACTION_PAD
        val axis = y - paint.textSize * LatexInline.AXIS_RATIO
        canvas.drawLine(left, axis, left + width, axis, paint)
        canvas.drawText(numerator, left + (width - numeratorWidth) / 2f, axis - small.textSize * 0.25f, small)
        canvas.drawText(denominator, left + (width - denominatorWidth) / 2f, axis + small.textSize * 0.95f, small)
    }
}
