package com.anchornotes.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 行内 LaTeX 的纯逻辑测试：切分和公式转片段，不碰界面。 */
class LatexInlineTest {

    @Test
    fun plainTextStaysPlain() {
        val segments = LatexInline.split("今天天气很好")
        assertEquals(1, segments.size)
        val plain = segments[0] as LatexInline.Segment.Plain
        assertEquals("今天天气很好", plain.text)
    }

    @Test
    fun mathIsSplitOut() {
        val segments = LatexInline.split("设函数 \$f(x)\$ 在区间上连续")
        assertEquals(3, segments.size)
        assertEquals("设函数 ", (segments[0] as LatexInline.Segment.Plain).text)
        val math = segments[1] as LatexInline.Segment.Math
        assertEquals(
            listOf(
                LatexInline.Piece("f", LatexInline.Style.ITALIC),
                LatexInline.Piece("(", LatexInline.Style.NORMAL),
                LatexInline.Piece("x", LatexInline.Style.ITALIC),
                LatexInline.Piece(")", LatexInline.Style.NORMAL),
            ),
            math.pieces,
        )
        assertEquals(" 在区间上连续", (segments[2] as LatexInline.Segment.Plain).text)
    }

    @Test
    fun superscriptAndFraction() {
        val pieces = LatexInline.render("x^2 + \\frac{1}{2}")
        assertTrue("上标", pieces.any { it.style == LatexInline.Style.SUP && it.text == "2" })
        val fraction = pieces.first { it.style == LatexInline.Style.FRACTION }
        assertEquals("1", fraction.text)
        assertEquals("2", fraction.den)
    }

    @Test
    fun greekAndSymbols() {
        val text = LatexInline.render("\\alpha \\leq \\infty").joinToString("") { it.text }
        assertTrue(text.contains("α"))
        assertTrue(text.contains("≤"))
        assertTrue(text.contains("∞"))
    }

    @Test
    fun functionsStayUpright() {
        val pieces = LatexInline.render("\\sin x")
        assertTrue(pieces.any { it.style == LatexInline.Style.UPRIGHT && it.text == "sin" })
        assertTrue(pieces.any { it.style == LatexInline.Style.ITALIC && it.text == "x" })
    }

    @Test
    fun unclosedDelimiterIsPlainText() {
        val segments = LatexInline.split("价格是 \$100 美元")
        assertEquals(1, segments.size)
        assertTrue(segments[0] is LatexInline.Segment.Plain)
    }

    @Test
    fun textCommandKeepsSpaces() {
        assertEquals(
            listOf(LatexInline.Piece("a b", LatexInline.Style.UPRIGHT)),
            LatexInline.render("\\text{a b}"),
        )
    }
}
