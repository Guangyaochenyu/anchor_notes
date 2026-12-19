package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * 文本处理任务：从服务取当前字幕、切成块并行发请求、算出修改、提交回去。
 * 网络用假连接顶替，测的是切块、触发条件、请求内容、把关和提交的内容。
 */
@RunWith(AndroidJUnit4::class)
class SubtitleTasksTest {

    /**
     * 假连接：把请求体记下来，[reply] 按请求体给响应体。
     * 请求体里带 [blockOn] 的那一条会在 [gate] 上等：模拟一个特别慢的请求。
     */
    private class FakeConnection(
        private val status: Int,
        private val reply: (String) -> String,
        private val blockOn: String,
        private val gate: CountDownLatch?,
    ) : HttpURLConnection(URL(ENDPOINT)) {
        val body = ByteArrayOutputStream()

        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy(): Boolean = false
        override fun setRequestProperty(key: String, value: String?) {}
        override fun getOutputStream(): OutputStream = body
        override fun getResponseCode(): Int {
            val sent = body.toString(Charsets.UTF_8.name())
            if (blockOn.isNotEmpty() && gate != null && sent.contains(blockOn)) {
                gate.await(10, TimeUnit.SECONDS)
            }
            return status
        }

        override fun getInputStream(): InputStream =
            reply(body.toString(Charsets.UTF_8.name())).byteInputStream(Charsets.UTF_8)
    }

    /** 一组假连接：每个请求开一条新的，记下来供断言。 */
    private class Net(
        private val status: Int = 200,
        private val blockOn: String = "",
        private val gate: CountDownLatch? = null,
        private val reply: (String) -> String,
    ) {
        private val connections = Collections.synchronizedList(ArrayList<FakeConnection>())

        fun client(model: String = "MiniMax-M4", endpoint: String = ENDPOINT): M4Client = M4Client(
            InstrumentationRegistry.getInstrumentation().targetContext,
            endpoint,
            "test-key",
            model,
        ) { _ ->
            val connection = FakeConnection(status, reply, blockOn, gate)
            connections.add(connection)
            connection
        }

        fun count(): Int = connections.size

        fun bodies(): List<String> = synchronized(connections) {
            connections.map { it.body.toString(Charsets.UTF_8.name()) }
        }
    }

    private fun ok(content: String, finish: String = "stop"): String = JSONObject()
        .put("base_resp", JSONObject().put("status_code", 0))
        .put(
            "choices",
            JSONArray().put(
                JSONObject()
                    .put("finish_reason", finish)
                    .put(
                        "message",
                        JSONObject().put("role", "assistant").put("content", content),
                    ),
            ),
        )
        .toString()

    /** 请求里的用户消息：只有这一块原文、参考和术语表，没有系统提示。 */
    private fun user(sent: String): String =
        JSONObject(sent).getJSONArray("messages").getJSONObject(1).getString("content")

    /** 用户消息里【路径1】那一段的原文。 */
    private fun path1(sent: String): String = section(user(sent), "【路径1】")

    /** 用户消息里第一条【参考】的文本。 */
    private fun reference(sent: String): String = section(user(sent), "【参考】")

    /** 用户消息里某个标签后面那一行。 */
    private fun section(message: String, label: String): String {
        val from = message.indexOf(label + "\n")
        if (from < 0) return ""
        val start = from + label.length + 1
        val end = message.indexOf('\n', start)
        return message.substring(start, if (end < 0) message.length else end)
    }

    /** 按请求里的那一段原样回一句：验并行时每一块各自落地。 */
    private fun echo(sent: String): String = ok(path1(sent) + "。")

    private fun bank(): TermBank = TermBank.of(
        mapOf('天' to "tian", '气' to "qi", '汽' to "qi"),
        listOf("天气"),
    )

    private fun service(): SubtitleService = SubtitleService(IntArray(4) { 0 }) { _, _ -> }

    /** [n] 个互不相同的字：每一块的原文都不一样，按原文卡住哪一块就只卡那一块。 */
    private fun distinctText(n: Int): String = String(CharArray(n) { (0x4E00 + it).toChar() })

    @Test
    fun refineSubmitsWhenTheRoundEnds() {
        val net = Net(reply = ::echo)
        val service = service()
        service.finish("今天天汽很好我们一起出去走走吧啊")
        service.processPending()
        val task = RefineTask(service, net.client(), bank(), PathTexts(2)) { true }
        assertEquals("这一轮结束，剩下的字就该发出去", 1, task.tick())
        assertTrue(task.awaitIdle(5_000))
        service.processPending()
        assertEquals("修改已经落地", 0, service.snapshot().unrefined.length)
        val sent = user(net.bodies()[0])
        assertTrue(sent.contains("【路径1】\n今天天汽很好我们一起出去走走吧啊"))
        assertTrue("按读音对上的候选词要附上", sent.contains("【术语表】") && sent.contains("天气"))
    }

    @Test
    fun refineWaitsForEnoughText() {
        val net = Net(reply = ::echo)
        val service = service()
        service.append("今天天汽很好")
        service.processPending()
        val task = RefineTask(service, net.client(), bank(), PathTexts(2)) { true }
        assertEquals("字还不够一段", 0, task.tick())
        assertEquals("不该发请求", 0, net.count())
    }

    @Test
    fun eachChunkIsAFreshSession() {
        val text = "一二三四五六七八九十".repeat(10)
        val net = Net(reply = ::echo)
        val service = service()
        service.finish(text)
        service.processPending()
        val task = RefineTask(service, net.client(), bank(), PathTexts(2)) { true }
        assertEquals("块长 64、步长 48：100 个字切成两块", 2, task.tick())
        assertTrue(task.awaitIdle(5_000))
        service.processPending()
        assertEquals("两块都落地了", 0, service.snapshot().unrefined.length)
        // 两块的请求是并发发的，谁先记下来不固定：按内容比，不按数组下标比
        val bases = net.bodies().map { path1(it) }.toSet()
        assertEquals(
            "两块分别是开头 64 个字和从第 49 个字开始的那块",
            setOf(text.substring(0, 64), text.substring(48)),
            bases,
        )
        for (sent in net.bodies()) {
            val messages = JSONObject(sent).getJSONArray("messages")
            assertEquals("只有系统提示和这一块，没有历史", 2, messages.length())
        }
    }

    @Test
    fun slowChunkDoesNotHoldUpTheOthers() {
        val text = "一二三四五六七八九十".repeat(10)
        val gate = CountDownLatch(1)
        val fast = CountDownLatch(1)
        val net = Net(blockOn = text.substring(0, 64), gate = gate, reply = ::echo)
        val service = service()
        service.finish(text)
        service.processPending()
        val task = RefineTask(
            service,
            net.client(),
            bank(),
            PathTexts(2),
            onReport = { if (it.note.isEmpty()) fast.countDown() },
            ready = { true },
        )
        assertEquals(2, task.tick())
        assertTrue("第一块卡住的时候，第二块已经回来了", fast.await(10, TimeUnit.SECONDS))
        assertEquals("第一块还没回来", 1L, gate.count)
        gate.countDown()
        assertTrue(task.awaitIdle(10_000))
        service.processPending()
        assertEquals("两块都落地了", 0, service.snapshot().unrefined.length)
    }

    @Test
    fun onlyMatchingTermsAreSent() {
        val bank = TermBank.of(
            mapOf('天' to "tian", '气' to "qi", '汽' to "qi", '导' to "dao", '数' to "shu"),
            listOf("天气", "导数"),
        )
        val net = Net(reply = ::echo)
        val service = service()
        service.finish("今天天汽很好我们一起出去走走吧啊")
        service.processPending()
        val task = RefineTask(service, net.client(), bank, PathTexts(2)) { true }
        task.tick()
        assertTrue(task.awaitIdle(5_000))
        val sent = user(net.bodies()[0])
        assertTrue(sent.contains("天气"))
        assertFalse("词库里对不上的词不传", sent.contains("导数"))
    }

    @Test
    fun referencesAreCutToTheChunk() {
        val paths = PathTexts(2)
        paths.recordText(1, "甲".repeat(200))
        val net = Net(reply = ::echo)
        val service = service()
        val base = "今天天汽很好我们一起出去走走吧啊"
        service.finish(base)
        service.processPending()
        val task = RefineTask(service, net.client(), bank(), paths) { true }
        task.tick()
        assertTrue(task.awaitIdle(5_000))
        val reference = reference(net.bodies()[0])
        assertTrue("参考文本按这一块的长度裁剪：" + reference.length, reference.length <= base.length * 3 + 12)
    }

    @Test
    fun unusableResultIsNotSubmitted() {
        val repeated = "今天天气很好，我们一起出去走走吧啊。"
        val net = Net(reply = { ok(repeated + repeated + repeated + repeated) })
        val service = service()
        service.finish("今天天汽很好我们一起出去走走吧啊")
        service.processPending()
        val task = RefineTask(service, net.client(), bank(), PathTexts(2)) { true }
        assertEquals("请求照发", 1, task.tick())
        assertTrue(task.awaitIdle(5_000))
        service.processPending()
        assertEquals("模型跑题的结果不落地", 16, service.snapshot().unrefined.length)
    }

    @Test
    fun reportsWhatTheModelReturned() {
        val net = Net(reply = { ok("今天天气很好，我们一起出去走走吧啊。") })
        val service = service()
        service.finish("今天天汽很好我们一起出去走走吧啊")
        service.processPending()
        val reports = Collections.synchronizedList(ArrayList<SynthReport>())
        val task = RefineTask(
            service,
            net.client(),
            bank(),
            PathTexts(2),
            onReport = { reports.add(it) },
            ready = { true },
        )
        task.tick()
        assertTrue(task.awaitIdle(5_000))
        assertEquals("每次调用报一次", 1, reports.size)
        assertEquals("今天天气很好，我们一起出去走走吧啊。", reports[0].text)
        assertEquals("用上了的结果不带原因", "", reports[0].note)
    }

    @Test
    fun reportsUnusableResultsWithReason() {
        val repeated = "今天天气很好，我们一起出去走走吧啊。"
        val net = Net(reply = { ok(repeated + repeated + repeated + repeated) })
        val service = service()
        service.finish("今天天汽很好我们一起出去走走吧啊")
        service.processPending()
        val reports = Collections.synchronizedList(ArrayList<SynthReport>())
        val task = RefineTask(
            service,
            net.client(),
            bank(),
            PathTexts(2),
            onReport = { reports.add(it) },
            ready = { true },
        )
        task.tick()
        assertTrue(task.awaitIdle(5_000))
        assertEquals(1, reports.size)
        assertTrue("跑题的结果要说明原因", reports[0].note.isNotEmpty())
        assertTrue("返回的原文照样要报出来", reports[0].text.contains(repeated))
    }

    @Test
    fun reportsFailureWhenNothingCameBack() {
        val net = Net(status = 500, reply = { "{}" })
        val service = service()
        service.finish("今天天汽很好我们一起出去走走吧啊")
        service.processPending()
        val reports = Collections.synchronizedList(ArrayList<SynthReport>())
        val task = RefineTask(
            service,
            net.client(),
            bank(),
            PathTexts(2),
            onReport = { reports.add(it) },
            ready = { true },
        )
        task.tick()
        assertTrue(task.awaitIdle(5_000))
        assertEquals(1, reports.size)
        assertTrue("失败原因要写清楚：" + reports[0].note, reports[0].note.contains("500"))
        assertEquals("没拿到内容就没有原文", "", reports[0].text)
    }

    @Test
    fun budgetExhaustedIsNotRetried() {
        val net = Net(reply = { ok("今天天汽", "length") })
        val service = service()
        service.finish("今天天汽很好我们一起出去走走吧啊")
        service.processPending()
        val reports = Collections.synchronizedList(ArrayList<SynthReport>())
        val task = RefineTask(
            service,
            net.client(),
            bank(),
            PathTexts(2),
            onReport = { reports.add(it) },
            ready = { true },
        )
        assertEquals(1, task.tick())
        assertTrue(task.awaitIdle(5_000))
        assertEquals("用光预算的块不再试", 0, task.tick())
        assertEquals(1, net.count())
        assertTrue("原因要写清楚：" + reports[0].note, reports[0].note.contains("预算"))
        assertEquals("这段文字按灰色留下", 16, service.snapshot().unrefined.length)
    }

    @Test
    fun oneRequestDoesTextAndFormula() {
        val net = Net(reply = { ok("设函数 \$f(x)\$ 在区间上连续。") })
        val service = service()
        service.finish("设函数f x在区间上连续")
        service.processPending()
        val task = RefineTask(service, net.client(), bank(), PathTexts(2)) { true }
        assertEquals(1, task.tick())
        assertTrue(task.awaitIdle(5_000))
        service.processPending()
        assertEquals("文本处理和公式只发了一个请求", 1, net.count())
        assertEquals("这一段处理完", 0, service.snapshot().unrefined.length)
        val text = service.spans().joinToString("") { it.text }
        assertTrue("公式直接标在结果里：" + text, text.contains("f(x)"))
    }

    @Test
    fun englishFromTheCloudPathIsUsed() {
        val paths = PathTexts(2)
        paths.recordText(1, "Hello, world, what can i say?")
        val net = Net(reply = { ok("Hello, world, what can I say?") })
        val service = service()
        service.finish("好点我的我肯爱谁")
        service.processPending()
        val reports = Collections.synchronizedList(ArrayList<SynthReport>())
        val task = RefineTask(
            service,
            net.client(),
            bank(),
            paths,
            onReport = { reports.add(it) },
            ready = { true },
        )
        assertEquals(1, task.tick())
        assertTrue(task.awaitIdle(5_000))
        service.processPending()
        val sent = user(net.bodies()[0])
        assertTrue(
            "参考带的是云端那一路",
            sent.contains("【参考】\nHello, world, what can i say?"),
        )
        assertEquals("用上了，不再判长度对不上", "", reports[0].note)
        assertEquals("结果落地了", 0, service.snapshot().unrefined.length)
    }

    @Test
    fun overreachBeyondTheChunkIsTrimmed() {
        // 前 61 个字是填充，「分两部」正好落在第一块的结尾
        val text = "一二三四五六七八九十".repeat(6) + "一" +
            "分两部" + "分第一部分讲完再讲第二部分"
        val net = Net(reply = { sent ->
            val base = path1(sent)
            if (base.endsWith("分两部")) ok(base + "分。") else ok(base + "。")
        })
        val service = service()
        service.finish(text)
        service.processPending()
        val task = RefineTask(service, net.client(), bank(), PathTexts(2)) { true }
        assertEquals("切成两块", 2, task.tick())
        assertTrue(task.awaitIdle(5_000))
        service.processPending()
        val inserted = service.spans().filter { it.op == DiffOp.INSERT }.joinToString("") { it.text }
        assertEquals("第一块多补的字和句号都裁掉了，只剩第二块自己的句号", "。", inserted)
    }

    @Test
    fun twelveChunksGoOutAtOnce() {
        val text = distinctText(700)
        // 所有请求都卡在闸门上：名额占满之后就不会再发，直到放行
        val gate = CountDownLatch(1)
        val net = Net(blockOn = "【路径1】", gate = gate, reply = ::echo)
        val service = service()
        service.finish(text)
        service.processPending()
        val task = RefineTask(service, net.client(), bank(), PathTexts(2)) { true }
        assertEquals("十二路并发：这一轮先发十二块", 12, task.tick())
        assertEquals("名额满了：这一轮不再发", 0, task.tick())
        gate.countDown()
        assertTrue(task.awaitIdle(10_000))
        assertEquals("名额空出来：剩下的三块下一轮发", 3, task.tick())
        assertTrue(task.awaitIdle(10_000))
        service.processPending()
        assertEquals("都落地了", 0, service.snapshot().unrefined.length)
        assertEquals(15, net.count())
    }

    @Test
    fun pendingChunksHoldTheWindow() {
        val text = distinctText(400)
        val gate = CountDownLatch(1)
        val fast = CountDownLatch(7)
        val net = Net(blockOn = text.substring(0, 64), gate = gate, reply = ::echo)
        val service = service()
        service.finish(text)
        service.processPending()
        val reports = Collections.synchronizedList(ArrayList<SynthReport>())
        val task = RefineTask(
            service,
            net.client(),
            bank(),
            PathTexts(2),
            onReport = {
                reports.add(it)
                if (it.note.isEmpty()) fast.countDown()
            },
            ready = { true },
        )
        task.tick()
        val arrived = fast.await(10, TimeUnit.SECONDS)
        assertTrue(
            "第一块卡住的时候，另外七块已经回来了：返回 " + reports.size + " 条，原因 " +
                reports.joinToString("|") { it.note },
            arrived,
        )
        service.processPending()
        assertEquals("第一块还没回来：它前面的字不定稿", 0, service.snapshot().committedChars)
        gate.countDown()
        assertTrue(task.awaitIdle(10_000))
        service.processPending()
        task.tick()
        service.processPending()
        assertTrue("都做完了：前面的字定稿", service.snapshot().committedChars > 0)
    }

    @Test
    fun progressShowsWhatIsDoneAndWhatIsLeft() {
        val text = distinctText(700)
        // 所有请求都卡在闸门上：第一轮报出来的进度是确定的
        val gate = CountDownLatch(1)
        val net = Net(blockOn = "【路径1】", gate = gate, reply = ::echo)
        val service = service()
        service.finish(text)
        service.processPending()
        val progress = Collections.synchronizedList(ArrayList<SynthProgress>())
        val task = RefineTask(
            service,
            net.client(),
            bank(),
            PathTexts(2),
            onProgress = { progress.add(it) },
            ready = { true },
        )
        task.tick()
        val first = progress.last()
        assertEquals("全文 700 字", 700, first.totalChars)
        assertEquals("一个字都还没做完", 0, first.doneChars)
        assertEquals("十二块在路上", 12, first.inFlight)
        assertEquals("三块在排队", 3, first.queued)
        assertEquals("还没有耗时可算", -1L, first.etaMs)
        gate.countDown()
        assertTrue(task.awaitIdle(10_000))
        service.processPending()
        task.tick()
        val second = progress.last()
        assertTrue("十二块做完了：" + second.doneChars, second.doneChars >= 576)
        assertTrue("剩下的三块刚发出去", second.inFlight + second.queued <= 3)
        assertTrue(task.awaitIdle(10_000))
        service.processPending()
        task.tick()
        service.processPending()
        val last = progress.last()
        assertEquals("全部做完", 700, last.doneChars)
        assertEquals(0, last.inFlight)
        assertEquals(0, last.queued)
        assertEquals("不用再等了", 0L, last.etaMs)
    }

    @Test
    fun longTaskWaitsForAWholeBatch() {
        val net = Net(reply = ::echo)
        val service = service()
        service.append(distinctText(400))
        service.processPending()
        val task = LongTask(service, net.client()) { true }
        assertEquals("攒够一整批之前不发", 0, task.tick())
        assertEquals(0, net.count())
    }

    @Test
    fun longTaskGoesOneBatchAtATime() {
        val text = distinctText(1500)
        val gate = CountDownLatch(1)
        val net = Net(blockOn = "【原文】", gate = gate, reply = { sent ->
            ok(section(user(sent), "【原文】"))
        })
        val service = service()
        service.finish(text)
        service.processPending()
        val task = LongTask(service, net.client()) { true }
        assertEquals("一次只发一批", 1, task.tick())
        assertEquals("串行：下一批等这一批回来", 0, task.tick())
        gate.countDown()
        assertTrue(task.awaitIdle(10_000))
        service.processPending()
        assertEquals("下一批接着发", 1, task.tick())
        assertTrue(task.awaitIdle(10_000))
        service.processPending()
        assertEquals("第三批接着发", 1, task.tick())
        assertTrue(task.awaitIdle(10_000))
        service.processPending()
        assertEquals("三批都落地了", 0, service.snapshot().unrefined.length)
    }

    private companion object {
        const val ENDPOINT = "https://example.test/v1/text/chatcompletion_v2"
    }
}
