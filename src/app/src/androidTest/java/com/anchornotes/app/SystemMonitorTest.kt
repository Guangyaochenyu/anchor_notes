package com.anchornotes.app

import android.os.Process
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** 状态条数据源诊断：记录哪些 /proc、/sys 路径在应用沙箱里可读。 */
@RunWith(AndroidJUnit4::class)
class SystemMonitorTest {

    @Test
    fun sampleReturnsFiveSlots() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val monitor = SystemMonitor(context)
        monitor.sample()
        Thread.sleep(200)
        val snapshot = monitor.sample()
        assertEquals(5, snapshot.values.size)
        assertEquals(5, snapshot.labels.size)
        snapshot.labels.forEach { assertTrue(it.isNotBlank()) }
        assertTrue(snapshot.labels[0].startsWith("CPU"))
        Log.i(TAG, "labels=${snapshot.labels.joinToString()}")
    }

    @Test
    fun logReadablePaths() {
        for (path in CANDIDATES) {
            val result = try {
                File(path).useLines { it.firstOrNull() } ?: "<empty>"
            } catch (t: Throwable) {
                "ERR ${t.javaClass.simpleName}: ${t.message}"
            }
            Log.i(TAG, "$path => $result")
        }
        Log.i(
            TAG,
            "cores=${Runtime.getRuntime().availableProcessors()} " +
                "elapsedCpuMs=${Process.getElapsedCpuTime()}",
        )
    }

    private companion object {
        const val TAG = "SystemMonitorTest"
        val CANDIDATES = listOf(
            "/proc/stat",
            "/proc/loadavg",
            "/proc/self/stat",
            "/proc/diskstats",
            "/proc/meminfo",
            "/proc/vmstat",
            "/proc/uptime",
            "/proc/cpuinfo",
            "/proc/net/dev",
            "/sys/class/kgsl/kgsl-3d0/gpubusy",
            "/sys/class/kgsl/kgsl-3d0/devfreq/load",
            "/sys/class/mali/mali0/utilization",
            "/sys/class/devfreq/gpufreq/load",
            "/sys/class/thermal/thermal_zone0/temp",
            "/sys/devices/system/cpu/cpufreq/policy0/scaling_cur_freq",
            "/sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq",
        )
    }
}
