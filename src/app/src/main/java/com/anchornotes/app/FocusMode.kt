package com.anchornotes.app

/**
 * 专注模式：把「视频 / 字幕 / 笔记」三选一的页签，变成视频和笔记同时占屏幕。
 *
 * 上课最烦的就是来回切页签：老师在讲第十二分钟，笔记却停在第三分钟。
 * 专注模式把视频和笔记摆到一屏（上下分屏或左右分屏），中间那些杂七杂八的面板一律藏掉；
 * 还能规定笔记区到底露哪几块（时间点原文 / 自测闪卡 / 要点清单 / 译文对照），
 * 免得笔记区越堆越满，字反而看不见。
 *
 * 这里只放纯逻辑，不碰 Android 的任何东西，也不联网：
 * 版面怎么循环、开关怎么切、哪些块该露出来，都能单独测。
 */
object FocusMode {

    /**
     * 专注模式下的版面。
     *
     * [普通] 不算「专注」本身，只是循环的起点，也是退出专注之后的落点。
     */
    enum class Layout(val label: String) {
        /** 跟平时一样：视频、字幕、笔记三个页签。 */
        普通("普通"),
        /** 视频和笔记上下分屏。 */
        上下("上下"),
        /** 视频和笔记左右分屏。 */
        左右("左右"),
        /** 只留笔记，全屏写字。 */
        纯笔记("纯笔记"),
    }

    /** 笔记区显示哪几块。 */
    enum class Block(val label: String) {
        /** 带时间戳的原文。 */
        原文("原文"),
        /** 自测闪卡。 */
        闪卡("闪卡"),
        /** 关键词/待办/重点。 */
        要点("要点"),
        /** 译文对照。 */
        译文("译文"),
    }

    /**
     * 笔记区块的固定展示顺序：原文、闪卡、要点、译文。
     *
     * 顺序写死是为了界面不跳：不管用户按什么顺序勾选，
     * 笔记区从上往下永远是这四块的次序，勾选框的位置也就不会来回搬家。
     */
    private val BLOCK_ORDER = listOf(Block.原文, Block.闪卡, Block.要点, Block.译文)

    /**
     * 下一个版面：普通 → 上下 → 左右 → 纯笔记 → 普通。
     *
     * 四个版面串成一个圈，点一下就往前走一格，永远不会卡住。
     */
    fun nextLayout(current: Layout): Layout = when (current) {
        Layout.普通 -> Layout.上下
        Layout.上下 -> Layout.左右
        Layout.左右 -> Layout.纯笔记
        Layout.纯笔记 -> Layout.普通
    }

    /**
     * 这个版面要不要显示视频。
     *
     * 只有纯笔记版面把视频收起来：那时候屏幕全给笔记，人是在补写不是在看片。
     */
    fun showsVideo(layout: Layout): Boolean = when (layout) {
        Layout.普通, Layout.上下, Layout.左右 -> true
        Layout.纯笔记 -> false
    }

    /**
     * 这个版面要不要显示笔记。
     *
     * 普通版面里视频和笔记是互斥的两个页签，同时摆出来就是老样子，所以这里算「不显示」。
     * 分屏和纯笔记才是一心二用，笔记必须一直在。
     */
    fun showsNote(layout: Layout): Boolean = when (layout) {
        Layout.普通 -> false
        Layout.上下, Layout.左右, Layout.纯笔记 -> true
    }

    /**
     * 这个版面是不是分屏（视频和笔记同时在）。
     *
     * 只有上下和左右算：纯笔记没有视频，普通版面是页签三选一，都不是分屏。
     */
    fun isSplit(layout: Layout): Boolean = layout == Layout.上下 || layout == Layout.左右

    /**
     * 这个版面要不要自动往下滑（跟着播放进度滚笔记）。
     *
     * 跟着滚的前提是屏幕上有视频当参照，分屏版面才有这个条件；
     * 普通版面里笔记独占一页签、纯笔记里根本没有视频，都不跟着滚。
     */
    fun followsPlayback(layout: Layout): Boolean = isSplit(layout)

    /**
     * 专注模式的状态。
     *
     * 三个字段合起来就是「界面上该摆什么」：开没开、摆成什么样、笔记区露哪几块。
     */
    class State(
        /** 开着没有。 */
        val on: Boolean,
        /** 现在的版面。 */
        val layout: Layout,
        /** 笔记区露出来哪几块。 */
        val blocks: List<Block>,
    )

    /**
     * 默认状态：关着，普通版面，显示原文和闪卡。
     *
     * 默认给原文是因为它是笔记的底子：没有原文，闪卡那些内容也不知道在讲哪一段。
     * 默认给闪卡是因为它是这个 App 的老本行，翻出来正好复习一遍。
     */
    fun initialState(): State =
        State(on = false, layout = Layout.普通, blocks = listOf(Block.原文, Block.闪卡))

    /**
     * 点一下专注按钮：开着就关，没开就开。
     *
     * 开的时候直接进上下分屏：竖屏手机上上下分屏最常用，先给一个能用的版面，
     * 用户想换左右再点一次版面按钮就行。
     * 关的时候回到普通版面，但块的选择留着——下次再开还是上次那几块，不用重新勾。
     */
    fun toggle(state: State): State =
        if (state.on) {
            State(on = false, layout = Layout.普通, blocks = state.blocks)
        } else {
            State(on = true, layout = Layout.上下, blocks = state.blocks)
        }

    /**
     * 在专注模式里切版面。
     *
     * 没开专注就不动：这时候界面上根本没有版面按钮，点了也没意义，
     * 免得把普通模式下的版面搅乱。
     */
    fun switchLayout(state: State): State {
        if (!state.on) return state
        return State(on = true, layout = nextLayout(state.layout), blocks = state.blocks)
    }

    /**
     * 勾选/取消一个笔记块。
     *
     * 取消最后一块的时候把原文加回去：笔记区不能空着，那等于把人关进一个什么也没有的白板。
     * 加回原文而不是加回别的，是因为原文是唯一谁都用得上的那块。
     * 顺手按固定顺序重排，免得勾选顺序不同、露出来的顺序也乱跳。
     */
    fun toggleBlock(state: State, block: Block): State {
        val picked = ArrayList<Block>()
        for (b in BLOCK_ORDER) {
            val selected = state.blocks.contains(b)
            // 只有正在操作的那一块会翻面，其它块原样留着
            val keep = if (b == block) !selected else selected
            if (keep) picked.add(b)
        }
        if (picked.isEmpty()) picked.add(Block.原文)
        return State(on = state.on, layout = state.layout, blocks = picked)
    }

    /**
     * 专注模式里该露出来的块。
     *
     * 顺序固定：原文、闪卡、要点、译文。
     * 一块都没选的时候也给原文，理由和取消最后一块时一样：笔记区不能空空如也。
     */
    fun visibleBlocks(state: State): List<Block> {
        val out = ArrayList<Block>()
        for (b in BLOCK_ORDER) {
            if (state.blocks.contains(b)) out.add(b)
        }
        if (out.isEmpty()) out.add(Block.原文)
        return out
    }
}
