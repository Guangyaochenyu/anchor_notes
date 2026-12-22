package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 图片地址的换算。
 */
@RunWith(AndroidJUnit4::class)
class LocalImagesTest {

    @Test
    fun 图片服务器地址换成内部地址() {
        assertEquals(
            "https://local.anchor/img/a.png",
            LocalImages.internal("http://127.0.0.1:8765/img/a.png"),
        )
        assertEquals(
            "https://local.anchor/img/a.png",
            LocalImages.internal("http://localhost:8765/img/a.png"),
        )
    }

    @Test
    fun 别的地址不动() {
        assertEquals("https://example.com/a.png", LocalImages.internal("https://example.com/a.png"))
    }

    @Test
    fun 能取出文件名() {
        assertEquals("a.png", LocalImages.fileName("http://127.0.0.1:8765/img/a.png"))
        assertEquals("a.png", LocalImages.fileName("https://local.anchor/img/a.png"))
    }

    @Test
    fun 外面的地址取不出文件名() {
        assertNull(LocalImages.fileName("https://example.com/a.png"))
        assertNull(LocalImages.fileName("http://127.0.0.1:8765/img/../a.png"))
    }
}
