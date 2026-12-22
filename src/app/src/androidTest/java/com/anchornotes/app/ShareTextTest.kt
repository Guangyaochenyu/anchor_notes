package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 从别的应用分享过来的文字：B 站分享菜单里选「锚点笔记」就会走这条路。
 */
@RunWith(AndroidJUnit4::class)
class ShareTextTest {

    @Test
    fun 分享文字里能找出链接() {
        val text = "【睡前听完一本书《博弈论】】 https://www.bilibili.com/video/BV1GB8j6jEXR 复制打开哔哩哔哩客户端立即观看"
        assertEquals("https://www.bilibili.com/video/BV1GB8j6jEXR", BilibiliVideo.linkOf(text))
    }

    @Test
    fun 分享的短链也认得() {
        val text = "【睡前听完一本书《博弈论】】 https://b23.tv/AbCdEf 复制打开哔哩哔哩客户端立即观看"
        assertEquals("https://b23.tv/AbCdEf", BilibiliVideo.linkOf(text))
    }

    @Test
    fun 短链里直接带BV号也认得() {
        assertEquals("BV1GB8j6jEXR", BilibiliVideo.bvidOf("https://b23.tv/BV1GB8j6jEXR"))
    }

    @Test
    fun 分享文字里有别的链接时挑B站的() {
        val text = "看看这个 https://example.com/a 还有 https://www.bilibili.com/video/BV1GB8j6jEXR?spm_id_from=333.999"
        assertEquals(
            "https://www.bilibili.com/video/BV1GB8j6jEXR?spm_id_from=333.999",
            BilibiliVideo.linkOf(text),
        )
    }

    @Test
    fun 分享里没有链接给空() {
        assertEquals("", BilibiliVideo.linkOf("就一句话，没有链接"))
    }

    @Test
    fun 链接末尾的标点不算进去() {
        assertEquals(
            "https://www.bilibili.com/video/BV1GB8j6jEXR",
            BilibiliVideo.linkOf("https://www.bilibili.com/video/BV1GB8j6jEXR。"),
        )
    }
}
