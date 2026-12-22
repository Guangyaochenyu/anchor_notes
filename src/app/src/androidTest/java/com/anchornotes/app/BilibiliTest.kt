package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * B 站链接和接口返回的解析。
 *
 * 网络那部分不在这里测：这里只管「拿到返回之后认不认得出来」。
 */
@RunWith(AndroidJUnit4::class)
class BilibiliTest {

    @Test
    fun 完整网址能认出BV号() {
        assertEquals("BV1GB8j6jEXR", BilibiliVideo.bvidOf("https://www.bilibili.com/video/BV1GB8j6jEXR"))
        assertEquals("BV1GB8j6jEXR", BilibiliVideo.bvidOf("BV1GB8j6jEXR"))
        assertEquals("BV1GB8j6jEXR", BilibiliVideo.bvidOf("https://www.bilibili.com/video/BV1GB8j6jEXR?p=2"))
    }

    @Test
    fun 认不出的链接给空() {
        assertEquals("", BilibiliVideo.bvidOf("https://example.com/video"))
        assertEquals("", BilibiliVideo.queryOf("不是链接"))
    }

    @Test
    fun av号也能认() {
        assertEquals("aid=12345", BilibiliVideo.queryOf("https://www.bilibili.com/video/av12345"))
    }

    @Test
    fun 视频信息读得出来() {
        val json = "{\"code\":0,\"message\":\"OK\",\"data\":{\"bvid\":\"BV1GB8j6jEXR\",\"title\":\"睡前听完一本书\",\"cid\":41048608758,\"duration\":3046}}"
        val video = BilibiliVideo.parseView(json, "bvid=BV1GB8j6jEXR")
        assertNotNull(video)
        assertEquals("BV1GB8j6jEXR", video!!.bvid)
        assertEquals(41048608758L, video.cid)
        assertEquals(3046, video.durationSec)
    }

    @Test
    fun 出错的返回不认() {
        assertNull(BilibiliVideo.parseView("{\"code\":-403,\"message\":\"访问权限不足\"}", "bvid=x"))
        assertNull(BilibiliVideo.parseView("不是 JSON", "bvid=x"))
        assertNull(BilibiliVideo.parseStream(null))
        assertNull(BilibiliVideo.parseStream("{\"code\":0,\"data\":{\"durl\":[]}}"))
    }

    @Test
    fun 播放地址读得出来() {
        val json = "{\"code\":0,\"data\":{\"quality\":64,\"durl\":[{\"order\":1,\"size\":245923062,\"url\":\"https://cdn.example/a.mp4?token=1\"}]}}"
        val stream = BilibiliVideo.parseStream(json)
        assertNotNull(stream)
        assertEquals(1, stream!!.urls.size)
        assertEquals(245923062L, stream.sizeBytes)
        assertEquals(64, stream.quality)
    }

    @Test
    fun 分段的播放地址都留着() {
        val json = "{\"code\":0,\"data\":{\"quality\":16,\"durl\":[{\"size\":10,\"url\":\"u1\"},{\"size\":20,\"url\":\"u2\"}]}}"
        val stream = BilibiliVideo.parseStream(json)
        assertNotNull(stream)
        assertEquals(2, stream!!.urls.size)
        assertEquals(30L, stream.sizeBytes)
    }
}
