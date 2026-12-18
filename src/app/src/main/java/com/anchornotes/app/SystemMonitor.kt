package com.anchornotes.app

import android.app.ActivityManager
import android.content.Context
import android.net.TrafficStats
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import java.io.File
import java.util.Locale

/** 一帧采样：values 是画曲线用的 0..1 归一化值，labels 是写在框内下沿的文字。 */
class StatusSnapshot(val values: FloatArray, val labels: Array<String>)

/**
 * 采样 CPU / GPU / 内存 / 磁盘 / 网络。
 *
 * 普通应用在新版 Android 上读不到 /proc/stat、/proc/diskstats 和 GPU 的 sysfs 节点，
 * 所以每一项都有后备：CPU 退回"本应用占用的 CPU"（标签写成 CPU(应用)），
 * 磁盘退回"空间占用率"，GPU 读不到就显示 N/A。
 * 每个数据源只探测一次，失败后不再重试，避免每秒刷一堆拒绝日志。
 */
class SystemMonitor(context: Context) {

    private val activityManager =
        context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    private val memoryInfo = ActivityManager.MemoryInfo()
    private val diskPath = context.filesDir.absolutePath
    private val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

    private var systemCpuAvailable = true
    private var lastCpuTotal = 0L
    private var lastCpuIdle = 0L
    private var lastCpu = Float.NaN

    private var lastProcessCpuMs = Process.getElapsedCpuTime()
    private var lastProcessWallMs = SystemClock.elapsedRealtime()

    private var gpuProbed = false
    private var gpuSource: GpuSource? = null

    private var diskIoAvailable = true
    private var lastDiskSectors = -1L
    private var diskMax = RATE_FLOOR

    private var lastNetBytes = -1L
    private var netMax = RATE_FLOOR

    private var lastTimeNanos = SystemClock.elapsedRealtimeNanos()

    init {
        if (readCpuCounters() == null) {
            systemCpuAvailable = false
        }
        lastDiskSectors = readDiskSectors() ?: -1L
        lastNetBytes = readNetBytes() ?: -1L
    }

    @Synchronized
    fun sample(): StatusSnapshot {
        val now = SystemClock.elapsedRealtimeNanos()
        val seconds = (now - lastTimeNanos) / 1_000_000_000f
        lastTimeNanos = now

        val cpu = readCpuPercent()
        val gpu = readGpuPercent()
        val mem = readMemPercent()
        val diskRate = if (diskIoAvailable) readDiskRate(seconds) else Float.NaN
        val diskUsage = if (diskRate.isNaN()) readDiskUsagePercent() else Float.NaN
        val netRate = readNetRate(seconds)

        val values = FloatArray(SLOTS)
        val labels = Array(SLOTS) { "" }

        values[0] = percentToUnit(cpu)
        labels[0] = label(if (systemCpuAvailable) "CPU" else "CPU(应用)", formatPercent(cpu))
        values[1] = percentToUnit(gpu)
        labels[1] = label("GPU", formatPercent(gpu))
        values[2] = percentToUnit(mem)
        labels[2] = label("MEM", formatPercent(mem))

        if (!diskRate.isNaN()) {
            diskMax = maxOf(diskRate, diskMax * DECAY, RATE_FLOOR)
            values[3] = diskRate / diskMax
            labels[3] = label("DISK", formatRate(diskRate))
        } else {
            values[3] = percentToUnit(diskUsage)
            labels[3] = label("DISK", formatPercent(diskUsage))
        }

        if (!netRate.isNaN()) {
            netMax = maxOf(netRate, netMax * DECAY, RATE_FLOOR)
            values[4] = netRate / netMax
            labels[4] = label("NET", formatRate(netRate))
        } else {
            values[4] = 0f
            labels[4] = label("NET", "N/A")
        }

        return StatusSnapshot(values, labels)
    }

    // ---------- CPU ----------

    /** 优先用 /proc/stat 算整机占用；读不到就改用本应用进程占用的 CPU。 */
    private fun readCpuPercent(): Float {
        if (systemCpuAvailable) {
            val counters = readCpuCounters()
            if (counters != null) {
                val deltaTotal = counters.first - lastCpuTotal
                val deltaIdle = counters.second - lastCpuIdle
                lastCpuTotal = counters.first
                lastCpuIdle = counters.second
                if (deltaTotal > 0L) {
                    lastCpu = ((deltaTotal - deltaIdle) * 100f / deltaTotal).coerceIn(0f, 100f)
                }
                return lastCpu
            }
            systemCpuAvailable = false
        }
        return readProcessCpuPercent()
    }

    private fun readCpuCounters(): Pair<Long, Long>? {
        val line = readFirstLine("/proc/stat") ?: return null
        val parts = line.trim().split(WHITESPACE)
        if (parts.firstOrNull() != "cpu") return null
        val counters = parts.drop(1).mapNotNull { it.toLongOrNull() }
        if (counters.size < 4) return null
        val total = counters.sum()
        val idle = counters[3] + (counters.getOrNull(4) ?: 0L)
        return total to idle
    }

    /** 本进程 CPU 时间 / 墙钟时间 / 核数。 */
    private fun readProcessCpuPercent(): Float {
        val cpuMs = Process.getElapsedCpuTime()
        val wallMs = SystemClock.elapsedRealtime()
        val deltaWall = wallMs - lastProcessWallMs
        val deltaCpu = cpuMs - lastProcessCpuMs
        lastProcessCpuMs = cpuMs
        lastProcessWallMs = wallMs
        if (deltaWall > 0L && deltaCpu >= 0L) {
            lastCpu = (deltaCpu * 100f / deltaWall / cores).coerceIn(0f, 100f)
        }
        return lastCpu
    }

    // ---------- GPU ----------

    private fun readGpuPercent(): Float {
        if (!gpuProbed) {
            gpuProbed = true
            gpuSource = findGpuSource()
        }
        val source = gpuSource ?: return Float.NaN
        val text = readFirstLine(source.path)
        if (text == null) {
            gpuSource = null
            return Float.NaN
        }
        return source.parse(text)?.coerceIn(0f, 100f) ?: Float.NaN
    }

    private fun findGpuSource(): GpuSource? {
        for (source in gpuCandidates()) {
            val text = readFirstLine(source.path) ?: continue
            if (source.parse(text) != null) return source
        }
        return null
    }

    private fun gpuCandidates(): List<GpuSource> {
        val list = ArrayList<GpuSource>()
        list.add(GpuSource("/sys/class/kgsl/kgsl-3d0/gpubusy", GpuKind.BUSY_TOTAL))
        list.add(GpuSource("/sys/class/mali/mali0/utilization", GpuKind.SINGLE))
        list.add(GpuSource("/sys/kernel/gpu/gpu_loading", GpuKind.SINGLE))
        val devfreq = File("/sys/class/devfreq").listFiles()
        if (devfreq != null) {
            for (dir in devfreq.sortedBy { it.name }) {
                if (dir.name.contains("gpu", ignoreCase = true)) {
                    list.add(GpuSource("${dir.path}/load", GpuKind.SECOND))
                }
            }
        }
        return list
    }

    // ---------- 内存 ----------

    private fun readMemPercent(): Float {
        return try {
            activityManager.getMemoryInfo(memoryInfo)
            val total = memoryInfo.totalMem
            if (total <= 0L) {
                Float.NaN
            } else {
                ((total - memoryInfo.availMem) * 100f / total).coerceIn(0f, 100f)
            }
        } catch (t: Throwable) {
            Float.NaN
        }
    }

    // ---------- 磁盘 ----------

    private fun readDiskSectors(): Long? {
        val text = readText("/proc/diskstats")
        if (text == null) {
            diskIoAvailable = false
            return null
        }
        var sectors = 0L
        var found = false
        for (line in text.lineSequence()) {
            val parts = line.trim().split(WHITESPACE)
            if (parts.size < 10) continue
            val name = parts[2]
            if (name.startsWith("loop") || name.startsWith("ram") || name.startsWith("dm-")) continue
            val read = parts[5].toLongOrNull() ?: continue
            val written = parts[9].toLongOrNull() ?: continue
            sectors += read + written
            found = true
        }
        return if (found) sectors else null
    }

    private fun readDiskRate(seconds: Float): Float {
        val sectors = readDiskSectors() ?: return Float.NaN
        val previous = lastDiskSectors
        lastDiskSectors = sectors
        if (previous < 0L || seconds <= 0f || sectors < previous) return Float.NaN
        return (sectors - previous) * 512f / seconds
    }

    /** 读不到磁盘 I/O 时退回磁盘空间占用率。 */
    private fun readDiskUsagePercent(): Float {
        return try {
            val stat = StatFs(diskPath)
            val total = stat.blockCountLong * stat.blockSizeLong
            val free = stat.availableBlocksLong * stat.blockSizeLong
            if (total <= 0L) Float.NaN else ((total - free) * 100f / total).coerceIn(0f, 100f)
        } catch (t: Throwable) {
            Float.NaN
        }
    }

    // ---------- 网络 ----------

    private fun readNetBytes(): Long? {
        val rx = TrafficStats.getTotalRxBytes()
        val tx = TrafficStats.getTotalTxBytes()
        if (rx < 0L || tx < 0L) return null
        return rx + tx
    }

    private fun readNetRate(seconds: Float): Float {
        val bytes = readNetBytes() ?: return Float.NaN
        val previous = lastNetBytes
        lastNetBytes = bytes
        if (previous < 0L || seconds <= 0f || bytes < previous) return Float.NaN
        return (bytes - previous) / seconds
    }

    // ---------- 工具 ----------

    private fun readFirstLine(path: String): String? = try {
        File(path).useLines { lines -> lines.firstOrNull() }
    } catch (t: Throwable) {
        null
    }

    private fun readText(path: String): String? = try {
        File(path).readText()
    } catch (t: Throwable) {
        null
    }

    private fun percentToUnit(value: Float): Float =
        if (value.isNaN()) 0f else (value / 100f).coerceIn(0f, 1f)

    private fun formatPercent(value: Float): String =
        if (value.isNaN()) "N/A" else "${value.toInt()}%"

    private fun formatRate(bytesPerSecond: Float): String = when {
        bytesPerSecond.isNaN() -> "N/A"
        bytesPerSecond < 1024f -> "${bytesPerSecond.toInt()}B/s"
        bytesPerSecond < 1024f * 1024f -> "${(bytesPerSecond / 1024f).toInt()}K/s"
        else -> String.format(Locale.US, "%.1fM/s", bytesPerSecond / (1024f * 1024f))
    }

    private fun label(name: String, value: String): String = "$name $value"

    private companion object {
        const val SLOTS = 5
        const val RATE_FLOOR = 1024f * 1024f
        const val DECAY = 0.99f
        val WHITESPACE = Regex("\\s+")
    }
}

private enum class GpuKind { BUSY_TOTAL, SECOND, SINGLE }

/** 一个 GPU 负载节点及其数值格式。 */
private class GpuSource(val path: String, private val kind: GpuKind) {

    fun parse(text: String): Float? {
        val numbers = text.trim()
            .removeSuffix("%")
            .trim()
            .split(Regex("\\s+"))
            .mapNotNull { it.toFloatOrNull() }
        return when (kind) {
            // "busy total"，例如 Adreno 的 gpubusy
            GpuKind.BUSY_TOTAL ->
                if (numbers.size >= 2 && numbers[1] > 0f) numbers[0] * 100f / numbers[1] else null
            // "频率 百分比"，例如 devfreq 的 load
            GpuKind.SECOND -> numbers.getOrNull(1)
            // 单个百分比，例如 Mali 的 utilization
            GpuKind.SINGLE -> numbers.singleOrNull()
        }
    }
}
