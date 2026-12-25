package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 倍速播放：档位、上下档、回退、记忆。
 */
@RunWith(AndroidJUnit4::class)
class PlaybackSpeedTest {

    /** 档位表本身：默认是 1.0、往上一路排、带着 2.0。 */
    @Test
    fun 档位表是对的() {
        assertTrue("默认档要在里面：" + PlaybackSpeed.PRESETS, PlaybackSpeed.PRESETS.contains(1.0f))
        assertTrue("要能两倍速：" + PlaybackSpeed.PRESETS, PlaybackSpeed.PRESETS.contains(2.0f))
        assertEquals(1.0f, PlaybackSpeed.DEFAULT, 1e-5f)
        for (i in 1 until PlaybackSpeed.PRESETS.size) {
            assertTrue(
                "档位要往上一路排：" + PlaybackSpeed.PRESETS,
                PlaybackSpeed.PRESETS[i] > PlaybackSpeed.PRESETS[i - 1],
            )
        }
    }

    /** 往快一档：落在档位上就走到隔壁那一档。 */
    @Test
    fun 往快一档() {
        assertEquals(1.25f, PlaybackSpeed.next(1.0f), 1e-5f)
        assertEquals(1.75f, PlaybackSpeed.next(1.5f), 1e-5f)
        assertEquals(2.0f, PlaybackSpeed.next(1.75f), 1e-5f)
    }

    /** 到顶了就从最慢重新开始（跟 HoverNotes 一样绕圈）。 */
    @Test
    fun 到顶了从最慢重来() {
        assertEquals(0.5f, PlaybackSpeed.next(4.0f), 1e-5f)
    }

    /** 往慢一档。 */
    @Test
    fun 往慢一档() {
        assertEquals(0.75f, PlaybackSpeed.prev(1.0f), 1e-5f)
        assertEquals(1.25f, PlaybackSpeed.prev(1.5f), 1e-5f)
        assertEquals(0.5f, PlaybackSpeed.prev(0.75f), 1e-5f)
    }

    /** 到最慢了跳到最快。 */
    @Test
    fun 到最慢了跳到最快() {
        assertEquals(4.0f, PlaybackSpeed.prev(0.5f), 1e-5f)
    }

    /**
     * 不在档位表里的值，上下都要有个明确的下一步。
     *
     * 1.1 往上走到第一个比它大的档位，往下退到最后一个比它小的档位；
     * 不能原地不动，用户点了按钮得看见速度变了。
     */
    @Test
    fun 不在档位表里的值也能上下() {
        assertEquals(1.25f, PlaybackSpeed.next(1.1f), 1e-5f)
        assertEquals(1.0f, PlaybackSpeed.prev(1.1f), 1e-5f)
        // 比最慢档还慢：已经退无可退，往最快走
        assertEquals(4.0f, PlaybackSpeed.prev(0.3f), 1e-5f)
        // 比最快档还快：往回绕到最慢
        assertEquals(0.5f, PlaybackSpeed.next(8.0f), 1e-5f)
    }

    /**
     * 设备只认几个速度时，退到最近的那个。
     *
     * 一样近时取慢的那个：宁可慢一点，也不要快出用户原本的意思。
     */
    @Test
    fun 挑最近的可用档位() {
        val supported = listOf(1.0f, 2.0f)
        assertEquals(1.0f, PlaybackSpeed.nearest(supported, 1.4f), 1e-5f)
        assertEquals(2.0f, PlaybackSpeed.nearest(supported, 1.6f), 1e-5f)
        assertEquals(1.0f, PlaybackSpeed.nearest(supported, 1.5f), 1e-5f)
        // 支持列表里本来就有：一动不动
        assertEquals(2.0f, PlaybackSpeed.nearest(supported, 2.0f), 1e-5f)
    }

    /** 一个都支持不了就按正常速度来。 */
    @Test
    fun 没有可用档位就按正常速度() {
        assertEquals(1.0f, PlaybackSpeed.nearest(emptyList(), 2.0f), 1e-5f)
        // 全是非法的档位，等于没有
        assertEquals(1.0f, PlaybackSpeed.nearest(listOf(0f, -1f), 2.0f), 1e-5f)
    }

    /** 速度记得住：存进去再读出来还是那个速度。 */
    @Test
    fun 速度记得住() {
        assertEquals(1.5f, SpeedMemory.load(SpeedMemory.store(1.5f)), 1e-5f)
        assertEquals(0.5f, SpeedMemory.load(SpeedMemory.store(0.5f)), 1e-5f)
        assertEquals(4.0f, SpeedMemory.load(SpeedMemory.store(4.0f)), 1e-5f)
        // 存出来的字要能看懂：1.5 就存成 "1.5"
        assertEquals("1.5", SpeedMemory.store(1.5f))
    }

    /** 记坏了的东西按正常速度算，不能把视频卡住。 */
    @Test
    fun 记坏了按正常速度算() {
        assertEquals(1.0f, SpeedMemory.load(null), 1e-5f)
        assertEquals(1.0f, SpeedMemory.load(""), 1e-5f)
        assertEquals(1.0f, SpeedMemory.load("abc"), 1e-5f)
        assertEquals(1.0f, SpeedMemory.load("0"), 1e-5f)
        assertEquals(1.0f, SpeedMemory.load("-2"), 1e-5f)
        assertEquals(1.0f, SpeedMemory.load("NaN"), 1e-5f)
    }

    /** 零速（以及负数）不合法：一律按正常速度算。 */
    @Test
    fun 零速不合法() {
        assertEquals(1.0f, PlaybackSpeed.normalize(0f), 1e-5f)
        assertEquals(1.0f, PlaybackSpeed.normalize(-1f), 1e-5f)
        assertEquals(1.25f, PlaybackSpeed.next(0f), 1e-5f)
        assertEquals(0.75f, PlaybackSpeed.prev(0f), 1e-5f)
        assertEquals(1.0f, SpeedMemory.load(SpeedMemory.store(0f)), 1e-5f)
        assertEquals("1.0", SpeedMemory.store(0f))
    }
}
