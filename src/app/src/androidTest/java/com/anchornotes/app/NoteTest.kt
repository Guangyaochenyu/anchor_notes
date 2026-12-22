package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Markdown 渲染和笔记请求体的测试。
 */
@RunWith(AndroidJUnit4::class)
class NoteTest {

    @Test
    fun 标题列表加粗都渲染出来() {
        val out = HtmlRender.html(
            "# 唯物辩证法\n\n## 三大规律\n\n- 对立统一\n- 质量互变\n\n**重点**",
        )
        assertTrue(out.contains("唯物辩证法"))
        assertTrue(out.contains("三大规律"))
        assertTrue("列表要有标记：" + out, out.contains("<li>对立统一</li>"))
        assertTrue(out.contains("<strong>重点</strong>"))
    }

    @Test
    fun 表格排成真的表格() {
        val out = HtmlRender.html(
            "| 名 | 含义 |\n|---|---|\n| 矛盾 | 对立统一 |",
        )
        assertTrue("要有真表格：" + out, out.contains("<table>"))
        assertTrue(out.contains("名"))
        assertTrue(out.contains("矛盾"))
    }

    @Test
    fun 表格外面套一层好横向滑() {
        val out = HtmlRender.html(
            "| 规律 | 内容 | 方法论 |\n|:---|:---:|---:|\n| 对立统一规律 | 又称矛盾规律 | 矛盾分析法 |",
        )
        assertTrue("表格要套一层：" + out, out.contains("<div class=\"tw\">"))
        assertTrue("要收尾：" + out, out.contains("</table></div>"))
        assertTrue("表头要保留：" + out, out.contains("<th"))
    }

    @Test
    fun 空文本不炸() {
        assertEquals("", HtmlRender.html("   "))
    }

    @Test
    fun 笔记请求体带齐三样材料() {
        val ocr = OcrRefs(listOf("斗争性和同一性"), listOf("唯物辩证法"))
        val body = JSONObject(
            NoteProtocol.body(
                "# 已有笔记\n- 要点",
                "刚讲出来的一段",
                ocr,
                SynthModels.of("MiniMax-M3"),
            ),
        )
        val user = body.getJSONArray("messages").getJSONObject(1).getString("content")
        assertTrue(user.contains("【已有笔记】"))
        assertTrue(user.contains("【新增转写】"))
        assertTrue(user.contains("【板书】"))
        assertTrue(user.contains("【画面】"))
        assertTrue(user.contains("斗争性和同一性"))
        assertTrue(user.contains("唯物辩证法"))
        assertTrue(user.contains("刚讲出来的一段"))
    }

    @Test
    fun 没有板书就不加那一段() {
        val body = JSONObject(
            NoteProtocol.body(
                "",
                "刚讲出来的一段",
                OcrRefs.EMPTY,
                SynthModels.of("MiniMax-M3"),
            ),
        )
        val user = body.getJSONArray("messages").getJSONObject(1).getString("content")
        assertTrue(!user.contains("【板书】"))
        assertTrue(!user.contains("【画面】"))
        assertTrue(!user.contains("【已有笔记】"))
    }

    @Test
    fun 笔记用当前模型并关掉思考() {
        val body = JSONObject(
            NoteProtocol.body("", "一段", OcrRefs.EMPTY, SynthModels.of("MiniMax-M3")),
        )
        assertEquals("MiniMax-M3", body.getString("model"))
        assertEquals("disabled", body.getJSONObject("thinking").getString("type"))
        assertTrue("正文预算要够：" + body.getInt("max_tokens"), body.getInt("max_tokens") > 1024)
    }

    @Test
    fun 已有笔记太长时按行截断不切碎要点() {
        val long = (1..80).joinToString("\n") { "- 第 $it 条要点" }
        val cut = NoteProtocol.takeNote(long, 300)
        assertTrue("要标出省略：" + cut, cut.contains("（中间略）"))
        for (line in cut.lines()) {
            val s = line.trim()
            if (!s.startsWith("- ")) continue
            assertTrue("要点不能被切一半：" + s, s.matches(Regex("- 第 \\d+ 条要点")))
        }
    }

    @Test
    fun 平铺的条目列表算退化() {
        val flat = (1..12).joinToString("\n") { "- 第 $it 条" }
        assertTrue(NoteProtocol.degraded(flat))
        val good = "## 三大规律\n\n- 对立统一规律是唯物辩证法的根本规律\n- 量变质变规律揭示发展的过程"
        assertTrue(!NoteProtocol.degraded(good))
    }

    @Test
    fun 笔记退化时请求体里要求重排() {
        val flat = (1..12).joinToString("\n") { "- 第 $it 条" }
        val body = JSONObject(
            NoteProtocol.body(flat, "新讲的一段", OcrRefs.EMPTY, SynthModels.of("MiniMax-M3")),
        )
        val user = body.getJSONArray("messages").getJSONObject(1).getString("content")
        assertTrue("要提醒重排：" + user, user.contains("重新分节"))
    }

    @Test
    fun 打印一份请求体() {
        val ocr = OcrRefs(
            listOf("对立统一规律"),
            listOf("唯物辩证法"),
            0L,
            listOf("http://127.0.0.1:8765/img/board-1.png"),
            listOf("对立统一规律；矛盾是发展的动力"),
        )
        val body = NoteProtocol.body(
            "## 三大规律\n\n- 对立统一规律是根本规律",
            "刚才讲了对立统一规律是唯物辩证法的根本规律",
            ocr,
            SynthModels.of("MiniMax-M3"),
        )
        println("BODY_START" + body + "BODY_END")
    }

    @Test
    fun 笔记里的图能数出来() {
        val md = "正文\n\n![板书](http://127.0.0.1:8765/img/board-1.png)\n\n![第二张](http://127.0.0.1:8765/img/board-2.png)\n"
        val images = NoteProtocol.imagesIn(md)
        assertEquals(2, images.size)
        assertTrue(images[0].endsWith("board-1.png"))
    }

    @Test
    fun 请求体里带上新截的图() {
        val ocr = OcrRefs(emptyList(), emptyList(), 0L, listOf("http://127.0.0.1:8765/img/board-9.png"))
        val body = JSONObject(
            NoteProtocol.body("", "刚讲的", ocr, SynthModels.of("MiniMax-M3")),
        )
        val user = body.getJSONArray("messages").getJSONObject(1).getString("content")
        assertTrue(user.contains("【图片】"))
        assertTrue(user.contains("board-9.png"))
    }

    @Test
    fun 标签式条目原样留着() {
        val out = HtmlRender.html("- 联系的定义：\n- 联系是事物之间相互影响的关系")
        assertTrue(out.contains("联系的定义"))
        assertTrue(out.contains("联系是事物之间相互影响的关系"))
    }
}