package com.anchornotes.app

import android.Manifest
import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 启动主界面。界面一启动就开始加载识别引擎。
 *
 * 其余测试都不碰界面，字段初始化里提前用 Context 之类的坑只有这一条能兜住：
 * 进程一崩，这个测试就失败。
 */
@RunWith(AndroidJUnit4::class)
class MainActivityLaunchTest {

    @Test
    fun activityStartsAndLoadsModels() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        try {
            instrumentation.uiAutomation.grantRuntimePermission(
                instrumentation.targetContext.packageName,
                Manifest.permission.RECORD_AUDIO,
            )
        } catch (_: Throwable) {
            // 已经授过权或者系统不让授：不影响启动
        }
        val intent = Intent(instrumentation.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val activity = instrumentation.startActivitySync(intent)
        try {
            assertNotNull("主界面没起来", activity)
            instrumentation.waitForIdleSync()
            assertNotNull("缺文本框", activity.findViewById<TextView>(R.id.transcript))
            assertNotNull("缺录音按钮", activity.findViewById<View>(R.id.mic_button))
            // 等四路加载：加载线程崩了这里能看出来
            SystemClock.sleep(LOAD_WAIT_MS)
        } finally {
            activity.finish()
            instrumentation.waitForIdleSync()
            // onDestroy 里的释放是异步的：等它跑完，别和后面的测试抢内存
            SystemClock.sleep(RELEASE_WAIT_MS)
        }
    }

    private companion object {
        const val LOAD_WAIT_MS = 20_000L
        const val RELEASE_WAIT_MS = 5_000L
    }
}
