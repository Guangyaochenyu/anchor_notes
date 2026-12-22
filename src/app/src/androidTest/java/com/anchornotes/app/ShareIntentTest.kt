package com.anchornotes.app

import android.content.Intent
import android.os.SystemClock
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 别的应用把链接分享过来：主界面要接住，并且换成那个视频。
 *
 * 这里用一个查不到的 BV 号：换成视频这一步能验，
 * 又不会真的去下 234 MB。
 */
@RunWith(AndroidJUnit4::class)
class ShareIntentTest {

    @Test
    fun 接住分享过来的链接() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val intent = Intent(instrumentation.targetContext, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(
                Intent.EXTRA_TEXT,
                "【某个视频】 https://www.bilibili.com/video/BV1zzzzzzzzz 复制打开哔哩哔哩客户端立即观看",
            )
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        val activity = instrumentation.startActivitySync(intent)
        try {
            assertNotNull("主界面没起来", activity)
            instrumentation.waitForIdleSync()
            val badge = activity.findViewById<TextView>(R.id.video_badge)
            assertEquals("bilibili.com/video/BV1zzzzzzzzz", badge.text.toString())
        } finally {
            activity.finish()
            instrumentation.waitForIdleSync()
            // onDestroy 里的释放是异步的：等它跑完，别和后面的测试抢内存
            SystemClock.sleep(RELEASE_WAIT_MS)
        }
    }

    private companion object {
        const val RELEASE_WAIT_MS = 3_000L
    }
}
