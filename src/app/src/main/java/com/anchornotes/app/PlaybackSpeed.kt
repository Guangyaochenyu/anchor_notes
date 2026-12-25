package com.anchornotes.app

import kotlin.math.abs

/**
 * 倍速播放：档位、上下档、能不能用、以及记不记得住。
 *
 * 这一层不碰任何 Android 的东西：速度怎么算、怎么存，跟界面没关系，
 * 单测就能验，不用先等模拟器起来。
 */
object PlaybackSpeed {

    /**
     * 面向手机看网课的档位。
     *
     * 0.5 起步：老师讲得太快，0.5 刚好能跟得上记笔记。
     * 1.0 附近给细档（1.25 / 1.5 / 1.75）：听讲的人常在这几档里找节奏。
     * 2.0 以上留给「只想快过一遍重点」，再快就不用细分了。
     */
    val PRESETS: List<Float> = listOf(
        0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f, 3.0f, 4.0f,
    )

    /** 正常速度：什么都不能用时的兜底。 */
    const val DEFAULT: Float = 1.0f

    /** 浮点比大小用的容差：这个以内当作一样。 */
    private const val EPS = 1e-4f

    /**
     * 把一个速度收拾干净：非法的一律按正常速度算。
     *
     * 0 速会让播放器直接停住，负数更是没意义，
     * 这种值不该从任何入口流出去。
     */
    fun normalize(speed: Float): Float {
        if (speed.isNaN() || speed <= 0f) return DEFAULT
        return speed
    }

    /**
     * 下一个档位；到顶了从最慢重新开始。
     *
     * 当前值不在档位表里（比如 1.1）就往上找第一个比它大的档位：
     * 「再快一点」总得给出一个明确的下一步，不能原地不动。
     */
    fun next(current: Float): Float {
        val c = normalize(current)
        for (p in PRESETS) if (p > c) return p
        return PRESETS.first()
    }

    /**
     * 上一档；到最慢了跳到最快。
     *
     * 不在档位表里的值就往下找最后一个比它小的档位；
     * 比最慢档还小的（0.3 这种）已经无档可退，等于撞到了循环的末尾，往最快走。
     */
    fun prev(current: Float): Float {
        val c = normalize(current)
        var out = PRESETS.last()
        for (p in PRESETS) if (p < c) out = p
        return out
    }

    /**
     * 设备只支持几个速度时，挑最接近的那个。
     *
     * MediaPlayer 不是想多快就能多快：某些设备、某些视频只认固定的几个值，
     * 硬设会抛异常，所以先在这儿退到最近的那个、真正支持的档位。
     *
     * 一样近时取慢的那个：宁可慢一点，也不要快出用户原本的意思。
     */
    fun nearest(supported: List<Float>, want: Float): Float {
        val usable = supported.filter { it > 0f && !it.isNaN() }
        if (usable.isEmpty()) return DEFAULT
        val target = normalize(want)
        var best = usable[0]
        for (p in usable) {
            val d = abs(p - target)
            val bd = abs(best - target)
            if (d < bd - EPS || (abs(d - bd) <= EPS && p < best)) best = p
        }
        return best
    }
}

/**
 * 倍速的记忆：上次用的速度，下次打开还在。
 *
 * 存成字符串放进 SharedPreferences：换设备、导配置都能直接看，
 * 不用管浮点数在磁盘上怎么存。
 */
object SpeedMemory {

    /**
     * 读出上次的速度。
     *
     * 存的东西坏了（手改过、别的版本写的、存了个 0）就按正常速度算：
     * 不能因为一条坏记录就让视频一打开就播不了。
     */
    fun load(stored: String?): Float {
        val text = stored?.trim().orEmpty()
        if (text.isEmpty()) return PlaybackSpeed.DEFAULT
        val value = text.toFloatOrNull() ?: return PlaybackSpeed.DEFAULT
        return PlaybackSpeed.normalize(value)
    }

    /**
     * 把速度记下来。
     *
     * 正好落在档位上的就照档位写（1.5 存成 "1.5" 而不是 "1.5000001"），
     * 存进去的东西人能看懂，出了问题还能手改。
     */
    fun store(speed: Float): String {
        val value = PlaybackSpeed.normalize(speed)
        for (p in PlaybackSpeed.PRESETS) {
            if (abs(value - p) < 1e-3f) return p.toString()
        }
        return value.toString()
    }
}
