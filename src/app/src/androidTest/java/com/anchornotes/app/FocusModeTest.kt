package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 专注模式的纯逻辑测试：版面怎么循环、开关怎么切、笔记区露哪几块。
 *
 * 这里只测状态机本身：界面怎么摆是主工程的事，这里管的是「该摆什么」。
 */
@RunWith(AndroidJUnit4::class)
class FocusModeTest {

    @Test
    fun 版面循环一圈回到普通() {
        var layout = FocusMode.Layout.普通
        layout = FocusMode.nextLayout(layout)
        assertEquals("普通之后应该是上下", FocusMode.Layout.上下, layout)
        layout = FocusMode.nextLayout(layout)
        assertEquals("上下之后应该是左右", FocusMode.Layout.左右, layout)
        layout = FocusMode.nextLayout(layout)
        assertEquals("左右之后应该是纯笔记", FocusMode.Layout.纯笔记, layout)
        layout = FocusMode.nextLayout(layout)
        assertEquals("纯笔记之后应该回到普通", FocusMode.Layout.普通, layout)
    }

    @Test
    fun 版面循环四圈回到起点() {
        var layout = FocusMode.Layout.普通
        repeat(4) { layout = FocusMode.nextLayout(layout) }
        assertEquals("转四圈应该回到起点", FocusMode.Layout.普通, layout)
    }

    @Test
    fun 普通版面有视频没有笔记() {
        assertTrue("普通版面要有视频", FocusMode.showsVideo(FocusMode.Layout.普通))
        assertFalse("普通版面里笔记和视频是互斥页签，不该同时露", FocusMode.showsNote(FocusMode.Layout.普通))
    }

    @Test
    fun 分屏版面视频和笔记都有() {
        for (layout in listOf(FocusMode.Layout.上下, FocusMode.Layout.左右)) {
            assertTrue("分屏版面要有视频", FocusMode.showsVideo(layout))
            assertTrue("分屏版面要有笔记", FocusMode.showsNote(layout))
        }
    }

    @Test
    fun 纯笔记版面只有笔记() {
        assertFalse("纯笔记版面不摆视频", FocusMode.showsVideo(FocusMode.Layout.纯笔记))
        assertTrue("纯笔记版面要摆笔记", FocusMode.showsNote(FocusMode.Layout.纯笔记))
    }

    @Test
    fun 只有上下和左右算分屏() {
        assertTrue("上下是分屏", FocusMode.isSplit(FocusMode.Layout.上下))
        assertTrue("左右是分屏", FocusMode.isSplit(FocusMode.Layout.左右))
        assertFalse("普通版面不是分屏", FocusMode.isSplit(FocusMode.Layout.普通))
        assertFalse("纯笔记不是分屏", FocusMode.isSplit(FocusMode.Layout.纯笔记))
    }

    @Test
    fun 只有分屏才跟着播放滚() {
        assertTrue("上下分屏要跟着播放进度滚", FocusMode.followsPlayback(FocusMode.Layout.上下))
        assertTrue("左右分屏要跟着播放进度滚", FocusMode.followsPlayback(FocusMode.Layout.左右))
        assertFalse("普通版面没有视频参照，不跟着滚", FocusMode.followsPlayback(FocusMode.Layout.普通))
        assertFalse("纯笔记没有视频，不跟着滚", FocusMode.followsPlayback(FocusMode.Layout.纯笔记))
    }

    @Test
    fun 默认状态是关着普通版面露原文和闪卡() {
        val state = FocusMode.initialState()
        assertFalse("一开始不该开着专注", state.on)
        assertEquals("一开始是普通版面", FocusMode.Layout.普通, state.layout)
        assertEquals(
            "默认露原文和闪卡",
            listOf(FocusMode.Block.原文, FocusMode.Block.闪卡),
            state.blocks,
        )
    }

    @Test
    fun 关着时点一下就开并且变成上下分屏() {
        val state = FocusMode.toggle(FocusMode.initialState())
        assertTrue("点一下应该开着专注", state.on)
        assertEquals("开专注默认给上下分屏", FocusMode.Layout.上下, state.layout)
    }

    @Test
    fun 开着时点一下就关并且回到普通版面() {
        val on = FocusMode.toggle(FocusMode.initialState())
        val off = FocusMode.toggle(on)
        assertFalse("再点一下应该关掉专注", off.on)
        assertEquals("关掉后回到普通版面", FocusMode.Layout.普通, off.layout)
    }

    @Test
    fun 关掉再开块的选择还记得() {
        var state = FocusMode.toggle(FocusMode.initialState())
        state = FocusMode.toggleBlock(state, FocusMode.Block.要点)
        state = FocusMode.toggle(state)
        assertFalse("先关掉专注", state.on)
        state = FocusMode.toggle(state)
        assertTrue("再开专注", state.on)
        assertEquals("开专注后还是上下分屏", FocusMode.Layout.上下, state.layout)
        assertEquals(
            "上次勾的要点还在",
            listOf(FocusMode.Block.原文, FocusMode.Block.闪卡, FocusMode.Block.要点),
            state.blocks,
        )
    }

    @Test
    fun 关着时切版面不动() {
        val before = FocusMode.initialState()
        val after = FocusMode.switchLayout(before)
        assertEquals("没开专注时版面不变", before.layout, after.layout)
        assertFalse("没开专注时开关也不变", after.on)
        assertEquals("没开专注时块也不变", before.blocks, after.blocks)
    }

    @Test
    fun 开着时切版面按顺序转() {
        var state = FocusMode.toggle(FocusMode.initialState())
        state = FocusMode.switchLayout(state)
        assertEquals("上下之后是左右", FocusMode.Layout.左右, state.layout)
        state = FocusMode.switchLayout(state)
        assertEquals("左右之后是纯笔记", FocusMode.Layout.纯笔记, state.layout)
        state = FocusMode.switchLayout(state)
        assertEquals("纯笔记之后绕回普通", FocusMode.Layout.普通, state.layout)
        state = FocusMode.switchLayout(state)
        assertEquals("再转一次回到上下", FocusMode.Layout.上下, state.layout)
        assertTrue("切版面不把关专注", state.on)
    }

    @Test
    fun 切版面不会动块的选择() {
        var state = FocusMode.toggle(FocusMode.initialState())
        val before = state.blocks
        state = FocusMode.switchLayout(state)
        assertEquals("切版面不该改块", before, state.blocks)
    }

    @Test
    fun 勾上一个块就多一块() {
        val state = FocusMode.toggleBlock(FocusMode.initialState(), FocusMode.Block.译文)
        assertEquals(
            "译文被勾上",
            listOf(FocusMode.Block.原文, FocusMode.Block.闪卡, FocusMode.Block.译文),
            state.blocks,
        )
    }

    @Test
    fun 取消一个块就少一块() {
        val state = FocusMode.toggleBlock(FocusMode.initialState(), FocusMode.Block.闪卡)
        assertEquals(
            "闪卡被取消",
            listOf(FocusMode.Block.原文),
            state.blocks,
        )
    }

    @Test
    fun 取消最后一块会补回原文() {
        val onlyOne = FocusMode.State(
            on = true,
            layout = FocusMode.Layout.上下,
            blocks = listOf(FocusMode.Block.原文),
        )
        val state = FocusMode.toggleBlock(onlyOne, FocusMode.Block.原文)
        assertEquals(
            "取消最后一块要把原文补回来",
            listOf(FocusMode.Block.原文),
            state.blocks,
        )
    }

    @Test
    fun 勾块不影响开关和版面() {
        val on = FocusMode.toggle(FocusMode.initialState())
        val state = FocusMode.toggleBlock(on, FocusMode.Block.要点)
        assertTrue("勾块不该关掉专注", state.on)
        assertEquals("勾块不该改版面", FocusMode.Layout.上下, state.layout)
    }

    @Test
    fun 露出来的块顺序固定() {
        val state = FocusMode.State(
            on = true,
            layout = FocusMode.Layout.上下,
            blocks = listOf(FocusMode.Block.译文, FocusMode.Block.要点, FocusMode.Block.原文),
        )
        assertEquals(
            "不管勾选顺序，露出来都是原文、要点、译文",
            listOf(FocusMode.Block.原文, FocusMode.Block.要点, FocusMode.Block.译文),
            FocusMode.visibleBlocks(state),
        )
    }

    @Test
    fun 露出来的块为空时给原文() {
        val state = FocusMode.State(
            on = true,
            layout = FocusMode.Layout.左右,
            blocks = emptyList(),
        )
        assertEquals(
            "一块都没选也得给原文",
            listOf(FocusMode.Block.原文),
            FocusMode.visibleBlocks(state),
        )
    }

    @Test
    fun 没露的块不会出现在列表里() {
        val state = FocusMode.toggleBlock(FocusMode.initialState(), FocusMode.Block.闪卡)
        assertNull(
            "闪卡取消了就不该再露出来",
            FocusMode.visibleBlocks(state).firstOrNull { it == FocusMode.Block.闪卡 },
        )
    }

    @Test
    fun 版面和块的中文名跟枚举名对得上() {
        assertEquals("普通", FocusMode.Layout.普通.label)
        assertEquals("上下", FocusMode.Layout.上下.label)
        assertEquals("左右", FocusMode.Layout.左右.label)
        assertEquals("纯笔记", FocusMode.Layout.纯笔记.label)
        assertEquals("原文", FocusMode.Block.原文.label)
        assertEquals("闪卡", FocusMode.Block.闪卡.label)
        assertEquals("要点", FocusMode.Block.要点.label)
        assertEquals("译文", FocusMode.Block.译文.label)
        // Enum 自带的 name 就是条目名，中文名两处对得上
        assertEquals("纯笔记", FocusMode.Layout.纯笔记.name)
        assertEquals("译文", FocusMode.Block.译文.name)
    }
}
