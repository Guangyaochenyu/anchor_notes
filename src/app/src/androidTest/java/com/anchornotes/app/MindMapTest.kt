package com.anchornotes.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * 思维导图：解析成树、缩进、Mermaid、导出。
 */
@RunWith(AndroidJUnit4::class)
class MindMapTest {

    /** 一个时间戳标签。 */
    private fun stamp(t0: Long, t1: Long): String =
        "<span class=\"ts\" data-t0=\"" + t0 + "\" data-t1=\"" + t1 + "\">[00:01]</span>"

    /** 一级标题和它下面的二级标题：得是父子关系。 */
    @Test
    fun 一级标题下面是二级标题() {
        val root = MindMap.tree("# 引入\n## 背景")
        assertEquals(1, root.children.size)
        val a = root.children[0]
        assertEquals("引入", a.text)
        assertEquals(1, a.level)
        assertEquals(1, a.children.size)
        assertEquals("背景", a.children[0].text)
        assertEquals(2, a.children[0].level)
    }

    /** 三级标题：一层套一层，不能串位。 */
    @Test
    fun 三级标题嵌套正确() {
        val root = MindMap.tree("# 一\n## 二\n### 三")
        val a = root.children[0]
        val b = a.children[0]
        val c = b.children[0]
        assertEquals("一", a.text)
        assertEquals("二", b.text)
        assertEquals("三", c.text)
        assertEquals(3, c.level)
        assertEquals(0, c.children.size)
        assertEquals(3, MindMap.depth(root))
    }

    /** 列表项挂在它前面最近的那个标题底下。 */
    @Test
    fun 列表项挂在最近的标题下() {
        val root = MindMap.tree("# 甲\n- 甲的要点\n## 乙\n- 乙的要点")
        val a = root.children[0]
        assertEquals(listOf("甲的要点", "乙"), a.children.map { it.text })
        val b = a.children[1]
        assertEquals("乙的要点", b.children[0].text)
        assertEquals(0, a.children[0].children.size)
    }

    /** 开头没有标题：列表项挂在虚拟根底下。 */
    @Test
    fun 没有标题的列表项挂在根下() {
        val root = MindMap.tree("- 甲\n- 乙")
        assertEquals(2, root.children.size)
        assertEquals("甲", root.children[0].text)
        assertEquals("乙", root.children[1].text)
        assertEquals(1, root.children[0].level)
    }

    /** 节点上的时刻来自它自己那一行的时间戳。 */
    @Test
    fun 节点上的时刻来自该行的时间戳() {
        val md = "# 甲 " + stamp(12000L, 13000L) + "\n- 乙 " + stamp(34000L, 35000L)
        val root = MindMap.tree(md)
        assertEquals(12000L, root.children[0].atMs)
        assertEquals(34000L, root.children[0].children[0].atMs)
        // 没有时间戳的行，时刻就是 0
        assertEquals(0L, MindMap.tree("# 甲").children[0].atMs)
        // 时间戳标签不该留在文字里
        assertTrue(MindMap.tree(md).children[0].text.indexOf("span") < 0)
    }

    /** 缩进：一层一层往右，每层缩进 step 个空格。 */
    @Test
    fun 缩进层级正确() {
        val root = MindMap.tree("# 甲\n## 乙\n### 丙\n- 丁")
        assertEquals("- 甲\n  - 乙\n    - 丙\n      - 丁", MindMap.indent(root))
        // 换 step 就换缩进宽度
        assertTrue(MindMap.indent(root, step = 4).contains("\n    - 乙"))
    }

    /** Mermaid：第一行是 mindmap，后面每个节点一行。 */
    @Test
    fun mermaid以mindmap开头每行一个节点() {
        val root = MindMap.tree("# 甲\n## 乙\n- 丙")
        val lines = MindMap.mermaid(root).lines()
        assertEquals("mindmap", lines[0])
        assertEquals(4, lines.size)
        assertEquals("- 甲", lines[1])
        assertEquals("  - 乙", lines[2])
        assertEquals("    - 丙", lines[3])
    }

    /** Mermaid 里的特殊字符要转义，不然图的结构会被弄乱。 */
    @Test
    fun mermaid转义特殊字符() {
        val m = MindMap.mermaid(MindMap.tree("# 甲(乙)丙"))
        assertTrue("括号要转义：" + m, m.contains("甲\\(乙\\)丙"))
        assertTrue("不该有裸括号：" + m, !m.contains("甲(乙)"))
    }

    /** 节点数和深度：一个字一个数，别多别少。 */
    @Test
    fun 节点数和深度正确() {
        val root = MindMap.tree("# 甲\n## 乙\n### 丙\n- 丁")
        assertEquals(4, MindMap.count(root))
        // 最深的是「丁」，在第四层
        assertEquals(4, MindMap.depth(root))
        // 子树单独数：不含自己
        assertEquals(3, MindMap.count(root.children[0]))
        assertEquals(0, MindMap.count(root.children[0].children[0].children[0].children[0]))
    }

    /** 空笔记：只有虚拟根，什么都没有。 */
    @Test
    fun 空markdown只有根节点() {
        val root = MindMap.tree("")
        assertEquals(0, root.children.size)
        assertEquals(0, MindMap.count(root))
        assertEquals(0, MindMap.depth(root))
        assertEquals("", MindMap.indent(root))
        assertEquals("mindmap", MindMap.mermaid(root))
        assertEquals("", MindMap.export(root))
    }

    /** 导出的 Markdown 大纲：标题用井号，列表项用短横。 */
    @Test
    fun 导出是markdown大纲() {
        val md = MindMap.export(MindMap.tree("# 甲\n## 乙\n- 丙"))
        assertTrue("要有一级标题：" + md, md.contains("# 甲"))
        assertTrue("要有二级标题：" + md, md.contains("## 乙"))
        assertTrue("列表项用短横：" + md, md.contains("- 丙"))
        assertEquals("# 甲\n## 乙\n- 丙", md)
    }

    /** 正文段落也是叶子，挂在当前标题下。 */
    @Test
    fun 正文段落也是叶子() {
        val root = MindMap.tree("# 甲\n这是正文")
        assertEquals(1, root.children[0].children.size)
        assertEquals("这是正文", root.children[0].children[0].text)
        assertEquals(MindMap.Kind.PARA, root.children[0].children[0].kind)
    }

    /** 标题、列表项、正文三者要分得清：导出时才用得上。 */
    @Test
    fun 节点种类分得清() {
        val root = MindMap.tree("# 甲\n- 乙\n丙")
        assertEquals(MindMap.Kind.HEADING, root.children[0].kind)
        assertEquals(MindMap.Kind.ITEM, root.children[0].children[0].kind)
        assertEquals(MindMap.Kind.PARA, root.children[0].children[1].kind)
    }
}
