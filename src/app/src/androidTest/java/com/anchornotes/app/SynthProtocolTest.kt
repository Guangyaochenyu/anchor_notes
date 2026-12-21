package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** 综合请求的请求体、响应解析和结果把关：不用联网就能验。 */
@RunWith(AndroidJUnit4::class)
class SynthProtocolTest {

    private val base = "今天天汽很好我们一起出去走走吧"

    private val m3 = SynthModels.of("MiniMax-M3")
    private val m4 = SynthModels.of("MiniMax-M4")

    @Test
    fun modelSpecsPickEndpointAndThinking() {
        assertTrue(
            "M3 默认关掉思考：" + m3.endpoint + " chat=" + m3.chat + " off=" + m3.thinkingOff,
            m3.thinkingOff && m3.chat,
        )
        assertEquals(SynthModels.CHAT, m3.endpoint)
        assertFalse("M4 走 chatcompletion_v2，不关思考", m4.thinkingOff || m4.chat)
        assertEquals(SynthModels.V2, m4.endpoint)
        assertEquals("MiniMax-M3.1-Flash", SynthModels.next("MiniMax-M3"))
        assertEquals("MiniMax-M4", SynthModels.next("MiniMax-M3.1-Flash"))
        assertEquals("MiniMax-M2.5", SynthModels.next("MiniMax-M4"))
        assertEquals("MiniMax-M3", SynthModels.next("MiniMax-M2.5"))
        val proxy = SynthModels.of("MiniMax-M3", "https://proxy.test/v1/chat/completions")
        assertEquals("https://proxy.test/v1/chat/completions", proxy.endpoint)
        assertTrue(proxy.thinkingOff)
        assertFalse("M4 换了地址也不关思考", SynthModels.of("MiniMax-M4", proxy.endpoint).thinkingOff)
    }

    @Test
    fun defaultModelIsTheFastOne() {
        assertEquals("MiniMax-M3", CloudConfig.model)
        val spec = SynthModels.of(CloudConfig.model, CloudConfig.endpoint)
        assertTrue(
            "默认就关掉思考：" + spec.endpoint + " 覆盖=[" + CloudConfig.endpoint + "]",
            spec.thinkingOff,
        )
        assertEquals(SynthModels.CHAT, spec.endpoint)
    }

    @Test
    fun thinkingOffBodyShape() {
        val body = JSONObject(
            SynthProtocol.body(
                base,
                listOf("今天天汽很好", "今天天气很好"),
                listOf("勾股定理", "导数"),
                m3,
            ),
        )
        assertEquals("MiniMax-M3", body.getString("model"))
        assertFalse("不要流式", body.getBoolean("stream"))
        assertTrue("用 max_tokens", body.has("max_tokens"))
        assertFalse("不用 chatcompletion_v2 的字段", body.has("max_completion_tokens"))
        assertFalse(body.has("reasoning_effort"))
        assertEquals("disabled", body.getJSONObject("thinking").getString("type"))
        assertFalse("采样参数不传", body.has("temperature"))
        assertFalse("采样参数不传", body.has("top_p"))
        val messages = body.getJSONArray("messages")
        assertEquals(2, messages.length())
        assertEquals("system", messages.getJSONObject(0).getString("role"))
        val user = messages.getJSONObject(1).getString("content")
        assertTrue(user.contains("【术语表】\n勾股定理、导数"))
        assertTrue(user.contains("【路径1】\n" + base))
        assertTrue(user.contains("【参考】\n今天天汽很好"))
        assertTrue(user.contains("【参考】\n今天天气很好"))
    }

    @Test
    fun thinkingBodyShape() {
        val body = JSONObject(SynthProtocol.body(base, emptyList(), emptyList(), m4))
        assertTrue("用 max_completion_tokens", body.has("max_completion_tokens"))
        assertEquals("low", body.getString("reasoning_effort"))
        assertFalse("不在这个接口上关思考", body.has("thinking"))
    }

    @Test
    fun systemPromptDoesTextAndFormulaInOneGo() {
        val prompt = SynthProtocol.system()
        assertTrue("按读音纠正错别字", prompt.contains("按读音纠正错别字"))
        assertTrue("断句加标点", prompt.contains("断句加标点"))
        assertTrue("公式也在这一个请求里", prompt.contains("行内 LaTeX"))
        assertTrue("乱码时采用参考", prompt.contains("直接采用那条参考"))
        assertTrue("不换同义词", prompt.contains("不换同义词"))
        assertTrue("不补全句子", prompt.contains("不要补全句子"))
        assertTrue("带英文示例", prompt.contains("Hello, world, what can I say?"))
        assertFalse("不再要求输出领域行", prompt.contains("领域"))
    }

    @Test
    fun emptyReferenceIsSkipped() {
        val user = JSONObject(SynthProtocol.body(base, listOf("", "  ", "有内容"), emptyList(), m3))
            .getJSONArray("messages").getJSONObject(1).getString("content")
        assertEquals("只有一条参考", 1, Regex("【参考】").findAll(user).count())
        assertTrue(user.contains("【参考】\n有内容"))
        assertFalse("没有术语就不写术语表", user.contains("【术语表】"))
    }

    @Test
    fun budgetLeavesRoomForThinking() {
        val plain = SynthProtocol.maxTokens(base, false)
        assertTrue("关掉思考后也要留够正文", plain >= base.length * 4 + 1024)
        assertTrue("关掉思考后不用留太多", plain <= base.length * 4 + 2048)
        val thinking = SynthProtocol.maxTokens(base, true)
        assertTrue("思考的余量要留够", thinking >= base.length * 4 + 1024)
        assertTrue("预算不能太大：乱码的块会一直想到用光", thinking <= base.length * 4 + 4096)
    }

    @Test
    fun readsApiErrorAndFinishReason() {
        assertNull(SynthProtocol.problem("""{"base_resp":{"status_code":0}}"""))
        assertEquals("1002 rate limit", SynthProtocol.problem("""{"base_resp":{"status_code":1002,"status_msg":"rate limit"}}"""))
        assertEquals("length", SynthProtocol.finishReason("""{"choices":[{"finish_reason":"length"}]}"""))
        assertEquals("", SynthProtocol.finishReason("不是 JSON"))
    }

    @Test
    fun contentTakesMessageContent() {
        val text = SynthProtocol.content(
            """{"base_resp":{"status_code":0},"choices":[{"message":{"role":"assistant","reasoning_content":"想一想","content":"你好，世界。"}}]}""",
        )
        assertEquals("你好，世界。", text)
    }

    @Test
    fun contentRejectsBadResponses() {
        assertNull(SynthProtocol.content("不是 JSON"))
        assertNull(SynthProtocol.content("""{"base_resp":{"status_code":1008},"choices":[]}"""))
        assertNull(SynthProtocol.content("""{"choices":[{"message":{"content":"   "}}]}"""))
        assertNull(SynthProtocol.content("""{"choices":[]}"""))
    }

    @Test
    fun textStripsThinkingFenceAndLabel() {
        assertEquals("今天天气很好。", SynthProtocol.text("今天天气很好。"))
        assertEquals("今天天气很好。", SynthProtocol.text("正文：今天天气很好。"))
        assertEquals("今天天气很好。", SynthProtocol.text("<think>想一想</think>今天天气很好。"))
        val fence = String(CharArray(3) { 96.toChar() })
        assertEquals("今天天气很好。", SynthProtocol.text(fence + "text\n今天天气很好。" + fence))
        assertNull("思考块没写完：正文没出来", SynthProtocol.text("<think>想一想"))
        assertNull(SynthProtocol.text("   "))
    }

    @Test
    fun cleanDropsLabelsAndQuotes() {
        assertEquals("今天天气很好。", SynthText.clean("校对后：今天天气很好。"))
        assertEquals("今天天气很好。", SynthText.clean("“今天天气很好。”"))
        assertEquals("今天天气很好。", SynthText.clean("今天天气很好。（注：改了一个错字）"))
    }

    @Test
    fun rejectCatchesRunawayOutput() {
        assertNull(SynthText.reject("今天天气很好，我们一起出去走走吧。", base))
        assertEquals("没有输出", SynthText.reject("   ", base))
        val terms = listOf("勾股定理", "拉格朗日中值定理", "柯西中值定理")
        assertEquals(
            "把术语表抄进了输出",
            SynthText.reject("今天天气很好。勾股定理、拉格朗日中值定理、柯西中值定理", base, terms),
        )
    }

    @Test
    fun englishFromAReferenceIsAccepted() {
        val raw = "好点我的我肯爱谁"
        val references = listOf("Hello, world, what can i say?")
        val text = "Hello, world, what can I say?"
        assertTrue("长度和参考对得上", SynthText.plausible(raw, text, references))
        assertNull("参考里有这句话，不算跑题", SynthText.reject(text, raw, emptyList(), references))
        assertFalse("只有原文时还是对不上", SynthText.plausible(raw, text))
    }

    @Test
    fun longGarbledTextWithMatchingReferenceIsAccepted() {
        val raw = "好点我的我肯爱谁今天我们来讲第四讲微分终止经理和导术"
        val references = listOf("Hello, world, what can I say? Today we start lecture four.")
        val text = "Hello, world, what can I say? Today we start lecture four."
        assertNull("跟着参考走的不算跑题", SynthText.reject(text, raw, emptyList(), references))
        assertNotNull("没有参考时照样判成跑题", SynthText.reject(text, raw))
    }

    @Test
    fun plausibleAllowsPunctuationAndLatex() {
        assertTrue(SynthText.plausible(base, "今天天气很好，我们一起出去走走吧。"))
        assertTrue(SynthText.plausible("设函数f x在闭区间a b上连续", "设函数 \$f(x)\$ 在闭区间 \$[a,b]\$ 上连续。"))
        assertFalse(SynthText.plausible(base, ""))
        assertFalse(SynthText.plausible(base, "今天"))
        assertFalse(SynthText.plausible(base, base + base + base))
    }

    @Test
    fun latexDoesNotLookUnrelated() {
        val raw = "设函数f x在闭区间a b上连续则存在一点使得导数等于零"
        val opt = "设函数 \$f(x)\$ 在闭区间 \$[a,b]\$ 上连续，则存在一点 \$\\xi\$ 使得 \$f'(\\xi)=0\$。"
        assertNull("公式多不该被判成跑题", SynthText.reject(opt, raw))
    }

    @Test
    fun overreachBeyondTheChunkIsTrimmed() {
        // 结尾：模型把下一块的字补了进来，连着的句号也是越界的
        assertEquals("我们分两部", SynthText.trimOverreach("我们分两部", "我们分两部分。", "", "分讲"))
        assertEquals("我们分两部", SynthText.trimOverreach("我们分两部", "我们分两部分讲。", "", "分第一部分讲"))
        // 开头：模型把上一块的字补了进来
        assertEquals("部分我们", SynthText.trimOverreach("部分我们", "两部分我们", "我们分两", ""))
        // 没越界的不动：加标点、改错字都留着
        assertEquals("今天天气很好。", SynthText.trimOverreach("今天天汽很好", "今天天气很好。", "昨天", "我们"))
        assertEquals("今天天气很好", SynthText.trimOverreach("今天天汽很好", "今天天气很好", "昨天", "我们"))
        // 这一块就是结尾：补全句子没问题
        assertEquals("我们分两部分。", SynthText.trimOverreach("我们分两部", "我们分两部分。", "", ""))
        // 只多补了下一块的字：裁掉之后就是原文
        assertEquals("分两部", SynthText.trimOverreach("分两部", "分两部分", "", "分"))
        // 模型还删了原文的字：裁完比原文还短，整段不裁
        assertEquals("分部分", SynthText.trimOverreach("分两部", "分部分", "", "分"))
        // 模型自己往后编的半个词：接不上后面的原文，裁掉
        assertEquals(
            "简称罗尔定理，这名",
            SynthText.trimOverreach("简称罗尔地理这名", "简称罗尔定理，这名还有", "", "有中止可赛"),
        )
        assertEquals(
            "简称罗尔定理，这名",
            SynthText.trimOverreach("简称罗尔地理这名", "简称罗尔定理，这名还", "", "有中止可赛"),
        )
        // 参考里原样有的词：路径1 漏掉的术语要补进来，留着
        assertEquals(
            "还有这种可算可赛",
            SynthText.trimOverreach(
                "还有这种可算", "还有这种可算可赛", "", "叫中子嘛", listOf("还有这种可算可赛叫中子嘛"),
            ),
        )
        // 邻块的字优先：参考里也有，但后面原文里接得上，还是裁
        assertEquals(
            "简称罗尔定理，这名",
            SynthText.trimOverreach(
                "简称罗尔地理这名", "简称罗尔定理，这名还有", "", "有中止可赛",
                listOf("简称罗尔地理这名还有中止可赛"),
            ),
        )
        // 整段都换成了参考里的句子：没有对齐关系，不动
        assertEquals(
            "Hello, world, what can I say?",
            SynthText.trimOverreach("好点我的我肯爱谁", "Hello, world, what can I say?", "", "今天我们"),
        )
    }

    @Test
    fun overreachBeyondTheReferenceWindowIsTrimmed() {
        // 参考里原样有这个词，但它落在这一块范围之外：是后面那一块的字，裁掉
        assertEquals(
            "第一个利用罗尔中子为地这名止可赛导的",
            SynthText.trimOverreach(
                "第一个利用罗尔中子为地这名止可赛导的",
                "第一个利用罗尔中子为地这名止可赛导的值可赛的等式，就是含有这种。",
                "",
                "恩等式就是含有这种",
                listOf("第一个利用罗尔中值定理简称罗尔定理证明含有中值可赛的等式，就是含有这种。"),
            ),
        )
    }

    @Test
    fun overreachIntoTheOverlapIsTrimmed() {
        // 模型把和下一块重叠的那段字提前写进了这一块：参考里也有这几个字，但它是下一块的
        assertEquals(
            "第一个利用罗尔中子为地这名止可赛导的",
            SynthText.trimOverreach(
                "第一个利用罗尔中子为地这名止可赛导的",
                "第一个利用罗尔中子为地这名止可赛导的第一理",
                "",
                "用罗三尔中子定理",
                listOf("第一个利用罗尔中值定理简称罗尔定理证明含有中值可赛的等式第一个理和导数的应用"),
                "",
                "第一个理和导朱数的应用",
            ),
        )
    }

    @Test
    fun repeatedSentenceFromBeforeIsRejected() {
        val said = "这种类型的题，同学们比较害怕的，我给你们讲。"
        val recent = "前面的话。所以叫中值啊。" + said
        val raw = "今天我们接着往下讲这种提醒的题同鞋们比较害怕的我给你们讲后面还有一句"
        val text = "今天我们接着往下讲。" + said + "后面还有一句。"
        assertEquals("复读", SynthText.reject(text, raw, emptyList(), emptyList(), recent))
        assertNull("原文里本来就有这截字：是真的又说了一遍", SynthText.reject(text, raw + said, emptyList(), emptyList(), recent))
    }

    @Test
    fun repeatedHeadIsDropped() {
        // 模型把上一句又写了一遍：开头这截和前面写出来的字原样重复，原文开头又没有它，裁掉
        assertEquals(
            "证明含有中值可导的等式，就是含有这种。",
            SynthText.dropRepeatedHead(
                "第一个利用罗尔中值定理，简称罗尔定理，证明含有中值可导的等式，就是含有这种。",
                "这名止可赛导的恩等式，就是含有这种。",
                "第一个利用罗尔中值定理，简称罗尔定理。",
            ),
        )
        // 原文开头就有这截字：是真的又说了一遍，不裁
        val said = "为什么叫中值？因为可赛介于"
        assertEquals(
            said + "为什么？可赛介于A、B的中间",
            SynthText.dropRepeatedHead(
                said + "为什么？可赛介于A、B的中间",
                "为什么叫中值因为可赛介于为什么可赛介于A市的中间",
                "前面的话因为可赛介于",
            ),
        )
        // 前面没有重复的字：不裁
        assertEquals("今天天气很好。", SynthText.dropRepeatedHead("今天天气很好。", "今天天汽很好", "昨天我们"))
        // 整个输出都是前面写过的话：作废
        assertEquals(
            "",
            SynthText.dropRepeatedHead("简称罗尔定理。", "这名止", "第一个利用罗尔中值定理，简称罗尔定理。"),
        )
    }

    @Test
    fun m31FlashBodyShape() {
        val spec = SynthModels.of("MiniMax-M3.1-Flash")
        assertTrue("M3.1-Flash 走 chat 接口", spec.chat)
        assertFalse("M3.1-Flash 关不掉思考", spec.thinkingOff)
        val body = JSONObject(SynthProtocol.body(base, emptyList(), emptyList(), spec))
        assertEquals("MiniMax-M3.1-Flash", body.getString("model"))
        assertFalse("不用 thinking 去关思考，接口会拒", body.has("thinking"))
        assertEquals("low", body.getString("reasoning_effort"))
        assertTrue("用 max_tokens", body.has("max_tokens"))
    }

    @Test
    fun 复核换成M31Flash() {
        val spec = SynthModels.strongest()
        assertEquals("MiniMax-M3.1-Flash", spec.name)
        assertFalse("复核不该再有关思考的写法", spec.thinkingOff)
        assertEquals("low", spec.reasoningEffort)
    }

    @Test
    fun 板书和画面进请求体() {
        val spec = SynthModels.of("MiniMax-M3")
        val ocr = OcrRefs(listOf("斗争性和同一性"), listOf("唯物辩证法", "三大规律"))
        val body = JSONObject(
            SynthProtocol.body(base, emptyList(), emptyList(), spec, ocr),
        )
        val user = body.getJSONArray("messages").getJSONObject(1).getString("content")
        assertTrue(user.contains("【板书】"))
        assertTrue(user.contains("斗争性和同一性"))
        assertTrue(user.contains("【画面】"))
        assertTrue(user.contains("唯物辩证法、三大规律"))
        // 证据先给，原文后给
        assertTrue(user.indexOf("【板书】") < user.indexOf("【路径1】"))
        assertTrue(user.indexOf("【画面】") < user.indexOf("【路径1】"))
    }

    @Test
    fun 没有板书时不加画面段() {
        val spec = SynthModels.of("MiniMax-M3")
        val body = JSONObject(SynthProtocol.body(base, emptyList(), emptyList(), spec))
        val user = body.getJSONArray("messages").getJSONObject(1).getString("content")
        assertFalse(user.contains("【板书】"))
        assertFalse(user.contains("【画面】"))
    }

    @Test
    fun 提示词写明证据强弱() {
        assertTrue(SynthProtocol.system().contains("板书 > 画面 > 参考"))
        assertTrue(SynthProtocol.verifySystem().contains("板书 > 画面 > 参考"))
    }
}
