package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 视频来源的辨认：认来源、提 id、算缓存记号。
 *
 * 这里只测纯逻辑：链接和路径进来，看认得对不对、记号稳不稳。
 * 下载和播放不在这里测。
 */
@RunWith(AndroidJUnit4::class)
class VideoKindsTest {

    @Test
    fun B站链接认成B站() {
        assertEquals(VideoKinds.Kind.B站, VideoKinds.kindOf("https://www.bilibili.com/video/BV1GB8j6jEXR"))
        assertEquals(VideoKinds.Kind.B站, VideoKinds.kindOf("https://www.bilibili.com/video/BV1GB8j6jEXR?p=2"))
        assertEquals(VideoKinds.Kind.B站, VideoKinds.kindOf("https://www.bilibili.com/video/av12345"))
        assertEquals(VideoKinds.Kind.B站, VideoKinds.kindOf("BV1GB8j6jEXR"))
        assertEquals(VideoKinds.Kind.B站, VideoKinds.kindOf("av12345"))
    }

    @Test
    fun YouTube三种链接都认成YouTube() {
        assertEquals(VideoKinds.Kind.YouTube, VideoKinds.kindOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals(VideoKinds.Kind.YouTube, VideoKinds.kindOf("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals(VideoKinds.Kind.YouTube, VideoKinds.kindOf("https://www.youtube.com/embed/dQw4w9WgXcQ"))
        assertEquals(VideoKinds.Kind.YouTube, VideoKinds.kindOf("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=42"))
    }

    @Test
    fun 本地路径认成本地文件() {
        assertEquals(VideoKinds.Kind.本地文件, VideoKinds.kindOf("/storage/emulated/0/Movies/lecture.mp4"))
        assertEquals(VideoKinds.Kind.本地文件, VideoKinds.kindOf("/storage/emulated/0/Downloads/lecture.mkv"))
        assertEquals(VideoKinds.Kind.本地文件, VideoKinds.kindOf("file:///storage/emulated/0/Movies/lecture.mp4"))
    }

    @Test
    fun 乱七八糟的认成未知() {
        assertEquals(VideoKinds.Kind.未知, VideoKinds.kindOf(""))
        assertEquals(VideoKinds.Kind.未知, VideoKinds.kindOf("随便写点什么"))
        assertEquals(VideoKinds.Kind.未知, VideoKinds.kindOf("12345"))
        assertEquals(VideoKinds.Kind.未知, VideoKinds.kindOf("https://example.com/video"))
    }

    @Test
    fun YouTube三种链接取出同一个id() {
        val id = "dQw4w9WgXcQ"
        assertEquals(id, VideoKinds.youtubeIdOf("https://www.youtube.com/watch?v=$id"))
        assertEquals(id, VideoKinds.youtubeIdOf("https://youtu.be/$id"))
        assertEquals(id, VideoKinds.youtubeIdOf("https://www.youtube.com/embed/$id"))
        assertEquals(id, VideoKinds.youtubeIdOf("https://www.youtube.com/watch?v=$id&t=42s"))
    }

    @Test
    fun 认不出的YouTube给空() {
        assertNull(VideoKinds.youtubeIdOf("https://example.com/watch?v=dQw4w9WgXcQ"))
        assertNull(VideoKinds.youtubeIdOf("https://www.youtube.com/watch"))
        assertNull(VideoKinds.youtubeIdOf("BV1GB8j6jEXR"))
    }

    @Test
    fun B站id能取出来() {
        assertEquals("BV1GB8j6jEXR", VideoKinds.bilibiliIdOf("https://www.bilibili.com/video/BV1GB8j6jEXR"))
        assertEquals("BV1GB8j6jEXR", VideoKinds.bilibiliIdOf("BV1GB8j6jEXR"))
        assertEquals("av12345", VideoKinds.bilibiliIdOf("https://www.bilibili.com/video/av12345"))
        assertNull(VideoKinds.bilibiliIdOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
    }

    @Test
    fun 四种来源的缓存记号互不相同() {
        val bili = VideoKinds.cacheKeyOf("https://www.bilibili.com/video/BV1GB8j6jEXR")
        val yt = VideoKinds.cacheKeyOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        val local = VideoKinds.cacheKeyOf("/storage/emulated/0/Movies/lecture.mp4")
        val unknown = VideoKinds.cacheKeyOf("https://example.com/video")
        assertEquals(4, setOf(bili, yt, local, unknown).size)
        assertTrue(bili.startsWith("bili-"))
        assertTrue(yt.startsWith("yt-"))
        assertTrue(local.startsWith("local-"))
        assertTrue(unknown.startsWith("unknown-"))
    }

    @Test
    fun 同一个输入两次记号一样() {
        val links = listOf(
            "https://www.bilibili.com/video/BV1GB8j6jEXR",
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            "/storage/emulated/0/Movies/lecture.mp4",
            "https://example.com/video",
        )
        for (link in links) {
            assertEquals(VideoKinds.cacheKeyOf(link), VideoKinds.cacheKeyOf(link))
        }
    }

    @Test
    fun 同名不同路径的本机文件记号不同() {
        val a = VideoKinds.cacheKeyOf("/storage/emulated/0/Movies/lecture.mp4")
        val b = VideoKinds.cacheKeyOf("/storage/emulated/0/Downloads/lecture.mp4")
        assertNotEquals(a, b)
        assertTrue(a.contains("lecture.mp4"))
        assertTrue(b.contains("lecture.mp4"))
    }

    @Test
    fun 缓存记号里没有路径分隔符() {
        val keys = listOf(
            VideoKinds.cacheKeyOf("https://www.bilibili.com/video/BV1GB8j6jEXR"),
            VideoKinds.cacheKeyOf("https://www.youtube.com/watch?v=dQw4w9WgXcQ"),
            VideoKinds.cacheKeyOf("/storage/emulated/0/Movies/lecture.mp4"),
            VideoKinds.cacheKeyOf("https://example.com/video"),
        )
        for (key in keys) {
            assertFalse(key.contains("/"))
            assertFalse(key.contains("\\"))
            assertFalse(key.contains(":"))
        }
    }

    @Test
    fun isLocal判断对() {
        assertTrue(VideoKinds.isLocal("/storage/emulated/0/Movies/lecture.mp4"))
        assertTrue(VideoKinds.isLocal("/storage/emulated/0/Movies/lecture.webm"))
        assertFalse(VideoKinds.isLocal("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(VideoKinds.isLocal("https://example.com/lecture.mp4"))
        assertFalse(VideoKinds.isLocal("随便写点什么"))
    }

    @Test
    fun isSupported判断对() {
        assertTrue(VideoKinds.isSupported(VideoKinds.Kind.B站))
        assertTrue(VideoKinds.isSupported(VideoKinds.Kind.YouTube))
        assertTrue(VideoKinds.isSupported(VideoKinds.Kind.本地文件))
        assertFalse(VideoKinds.isSupported(VideoKinds.Kind.未知))
    }

    /** 名字里的空格也要换掉：带空格的文件名到处都不方便。 */
    @Test
    fun localFileName把空格也换掉() {
        assertEquals("lecture_01.mp4", VideoKinds.localFileName("/storage/emulated/0/Movies/lecture 01.mp4"))
    }

    @Test
    fun localFileName去掉目录和非法字符() {
        assertEquals("lecture.mp4", VideoKinds.localFileName("/storage/emulated/0/Movies/lecture.mp4"))
        assertEquals("lecture_01.mp4", VideoKinds.localFileName("/storage/emulated/0/Movies/lecture:01.mp4"))
        assertEquals("a_b_c.mp4", VideoKinds.localFileName("/storage/emulated/0/Movies/a:b*c.mp4"))
        assertEquals("lecture.mp4", VideoKinds.localFileName("file:///storage/emulated/0/Movies/lecture.mp4"))
    }

    @Test
    fun 本地文件的标题用文件名() {
        assertEquals("lecture.mp4", VideoKinds.titleGuessOf("/storage/emulated/0/Movies/lecture.mp4"))
        assertEquals("BV1GB8j6jEXR", VideoKinds.titleGuessOf("https://www.bilibili.com/video/BV1GB8j6jEXR"))
        assertEquals("dQw4w9WgXcQ", VideoKinds.titleGuessOf("https://youtu.be/dQw4w9WgXcQ"))
        assertNotNull(VideoKinds.titleGuessOf("https://example.com/video"))
    }

    @Test
    fun 来源的中文名跟界面用词一致() {
        assertEquals("B站", VideoKinds.Kind.B站.label)
        assertEquals("YouTube", VideoKinds.Kind.YouTube.label)
        assertEquals("本地文件", VideoKinds.Kind.本地文件.label)
        assertEquals("未知", VideoKinds.Kind.未知.label)
        // Enum 自带的 name 就是条目名，中文名两处对得上
        assertEquals("B站", VideoKinds.Kind.B站.name)
        assertEquals("本地文件", VideoKinds.Kind.本地文件.name)
    }
}
