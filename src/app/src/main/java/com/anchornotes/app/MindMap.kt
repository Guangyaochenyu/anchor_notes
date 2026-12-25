package com.anchornotes.app

/**
 * 思维导图：把一份带时间戳的笔记变成一棵树。
 *
 * 对标竞品「通义听悟」的思维导图：笔记里本来就分好了层级（标题、列表、正文），
 * 这里把这层级原样摆成一棵树，看的人一眼就知道「这门课讲了什么、哪一块下面又分了几条」。
 *
 * 只做纯逻辑，不碰 Android 的任何东西：解析、缩进、Mermaid、导出都能单独测。
 * 界面上的缩进大纲和 Mermaid 图都从这里出，MainActivity 只负责把结果贴到界面上。
 */
object MindMap {

    /**
     * 节点的种类。
     *
     * 导出成 Markdown 时，标题要写成井号，列表项要写成 `- `，
     * 光看层数分不出来是哪种，所以记一笔。
     */
    enum class Kind {
        /** 虚拟根节点：整棵树的根，自己没有文字。 */
        ROOT,

        /** markdown 标题。 */
        HEADING,

        /** 列表项。 */
        ITEM,

        /** 正文段落。 */
        PARA,
    }

    /**
     * 树上的一个节点。
     *
     * @param text 这个节点显示的文字，已经去掉时间戳标签和 markdown 记号
     * @param level 在树里的层数：根是 0，往下每层加一
     * @param atMs 这一行的时间戳（毫秒），没有时间戳就是 0
     * @param children 子节点
     * @param kind 这个节点是标题、列表项还是正文段落
     */
    class Node(
        val text: String,
        val level: Int,
        val atMs: Long,
        val children: List<Node>,
        val kind: Kind = Kind.ITEM,
    )

    /** 建树过程中的临时节点：先攒着，最后一次性转成不可变的 [Node]。 */
    private class Builder(
        val text: String,
        val level: Int,
        val atMs: Long,
        val kind: Kind,
        /** markdown 标题的井号数：用来判断新标题该挂在哪一层标题底下。 */
        val mdLevel: Int = 0,
    ) {
        val children = ArrayList<Builder>()
    }

    /** 标题行：井号加文字。 */
    private val HEADING = Regex("^(#{1,6})\\s+(.*)\$")

    /** 列表项：`- `、`* `、`+ ` 或者 `1. `。 */
    private val LIST = Regex("^(?:[-*+]\\s+|\\d+[.)]\\s+)(.*)\$")

    /** 时间戳标签里的开始时刻。 */
    private val STAMP = Regex("data-t0=\"(\\d+)\"")

    /** 时间戳和截图锚点的外壳。 */
    private val TAG = Regex("<span class=\"(?:ts|shot)\"[^>]*>.*?</span>")

    /** 分隔线：不是内容，跳过。 */
    private val RULE = Regex("^[-*_]{3,}\$")

    /** 列表项内容里可能还带着的有序记号：`1. ` 这种。 */
    private val ORDERED_ITEM = Regex("^\\d+[.)]\\s+")

    /** Mermaid 里这些字符会打断解析，统一转义。 */
    private val MERMAID_SPECIAL = setOf(
        '\\', '"', '`', '[', ']', '{', '}', '(', ')', '<', '>',
        '#', ';', '|', '&', '%', '!', '$', '*', '+', '=', '?', '@', '/', ':',
    )

    /**
     * 把笔记解析成一棵树。
     *
     * 标题定层级：标题是父节点，它下面更深一层的标题是子节点；
     * 列表项和正文挂在「当前标题」底下——也就是它前面最近的那个标题；
     * 开头还没遇到标题的列表项，就挂在虚拟根节点下。
     *
     * 每一行的时间戳记在这一行造出来的节点上，没时间戳就是 0。
     */
    fun tree(markdown: String): Node {
        val root = Builder("", 0, 0L, Kind.ROOT)
        // 当前还开着的标题，从浅到深：新标题来了才知道该挂在谁底下
        val stack = ArrayList<Builder>()
        for (line in markdown.lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            // 先把时间戳标签摘掉：标签里的话不是内容，还挡着后面的判断
            val stripped = TAG.replace(trimmed, "").replace("**", "").trim()
            if (stripped.isEmpty()) continue
            if (RULE.matches(stripped)) continue
            val heading = HEADING.find(stripped)
            if (heading != null) {
                val text = headingText(heading.groupValues[2])
                if (text.isEmpty()) continue
                val mdLevel = heading.groupValues[1].length
                // 比新标题浅的标题都要合上：它们不再管着后面的内容
                while (stack.isNotEmpty() && stack[stack.size - 1].mdLevel >= mdLevel) {
                    stack.removeAt(stack.size - 1)
                }
                val parent = stack.lastOrNull() ?: root
                val node = Builder(text, parent.level + 1, stampOf(line), Kind.HEADING, mdLevel)
                parent.children.add(node)
                stack.add(node)
                continue
            }
            val parent = stack.lastOrNull() ?: root
            val item = LIST.find(stripped)
            if (item != null) {
                val text = cleanText(item.groupValues[1])
                if (text.isEmpty()) continue
                parent.children.add(Builder(text, parent.level + 1, stampOf(line), Kind.ITEM))
            } else {
                parent.children.add(Builder(stripped, parent.level + 1, stampOf(line), Kind.PARA))
            }
        }
        return toNode(root)
    }

    /**
     * 缩进文本：把这个节点画成一棵缩进的大纲。
     *
     * 一层一层往右缩，每层缩进 [step] 个空格：
     * `- 标题`、`  - 子项`。给定的节点自己排第一层，它的孩子排第二层。
     */
    fun indent(node: Node, step: Int = 2): String {
        val lines = ArrayList<String>()
        if (node.text.isEmpty()) {
            collectIndent(node.children, 0, step, lines)
        } else {
            lines.add("- " + node.text)
            collectIndent(node.children, 1, step, lines)
        }
        return lines.joinToString("\n")
    }

    /**
     * Mermaid 风格的思维导图文本。
     *
     * 第一行是 `mindmap`，后面每个节点一行 `- 文字`，靠缩进表示层级。
     * 文字里的 Mermaid 特殊字符都转义掉，免得把图的结构弄乱。
     */
    fun mermaid(node: Node): String {
        val lines = ArrayList<String>()
        lines.add("mindmap")
        if (node.text.isEmpty()) {
            collectMermaid(node.children, 0, lines)
        } else {
            lines.add("- " + escape(node.text))
            collectMermaid(node.children, 1, lines)
        }
        return lines.joinToString("\n")
    }

    /**
     * 导出成 Markdown 大纲。
     *
     * 标题按层数写成井号（`#`、`##`……），其余节点统一写成列表项 `- `。
     *
     * 列表项不缩进：Markdown 里紧跟在标题后面的列表就是这一节的内容，
     * 缩太多反而会被当成代码块。
     */
    fun export(node: Node): String {
        val lines = ArrayList<String>()
        if (node.text.isEmpty()) {
            exportChildren(node.children, 1, lines)
        } else {
            exportNode(node, 1, lines)
        }
        return lines.joinToString("\n")
    }

    /**
     * 节点总数（不含自己）。
     *
     * 根节点自己不算数：给的是整棵树的数量，根是虚拟的，不该占一格。
     */
    fun count(node: Node): Int {
        var total = 0
        for (child in node.children) {
            total += 1 + count(child)
        }
        return total
    }

    /**
     * 最大深度：根是 0，叶子也是 0。
     *
     * 和节点的 [Node.level] 是一套口径：树里最深的那层是几，就是几。
     * 根下面挂一个标题就是 1，再往下挂一层就是 2。
     */
    fun depth(node: Node): Int {
        var max = 0
        for (child in node.children) {
            val d = depth(child) + 1
            if (d > max) max = d
        }
        return max
    }

    /** 缩进文本的收集：空节点（虚拟根）不画出来，它没有文字。 */
    private fun collectIndent(children: List<Node>, depth: Int, step: Int, lines: ArrayList<String>) {
        for (child in children) {
            if (child.text.isEmpty()) {
                collectIndent(child.children, depth, step, lines)
            } else {
                lines.add(" ".repeat(depth * step) + "- " + child.text)
                collectIndent(child.children, depth + 1, step, lines)
            }
        }
    }

    /** Mermaid 的收集：和缩进文本一个走法，只是多转义一层。 */
    private fun collectMermaid(children: List<Node>, depth: Int, lines: ArrayList<String>) {
        for (child in children) {
            if (child.text.isEmpty()) {
                collectMermaid(child.children, depth, lines)
            } else {
                lines.add(" ".repeat(depth * 2) + "- " + escape(child.text))
                collectMermaid(child.children, depth + 1, lines)
            }
        }
    }

    /** 导出：写自己这一行，再写孩子。 */
    private fun exportNode(node: Node, depth: Int, lines: ArrayList<String>) {
        if (node.text.isEmpty()) {
            exportChildren(node.children, depth, lines)
            return
        }
        when (node.kind) {
            Kind.HEADING -> lines.add("#".repeat(depth.coerceAtMost(6)) + " " + node.text)
            else -> lines.add("- " + node.text)
        }
        exportChildren(node.children, depth + 1, lines)
    }

    /** 导出的孩子收集。 */
    private fun exportChildren(children: List<Node>, depth: Int, lines: ArrayList<String>) {
        for (child in children) {
            exportNode(child, depth, lines)
        }
    }

    /** 建树过程用：临时节点转成最终的节点。 */
    private fun toNode(builder: Builder): Node {
        val children = ArrayList<Node>()
        for (child in builder.children) {
            children.add(toNode(child))
        }
        return Node(builder.text, builder.level, builder.atMs, children, builder.kind)
    }

    /** 标题文字：去掉井号、markdown 记号和结尾的收尾井号。 */
    private fun headingText(text: String): String =
        text.trim().trimEnd('#').trim().replace("**", "").replace("__", "").trim()

    /** 列表项的内容：去掉 markdown 记号和可能还剩下的列表记号。 */
    private fun cleanText(text: String): String =
        ORDERED_ITEM.replace(text, "")
            .replace("**", "")
            .replace("__", "")
            .trim()
            .trimStart('-', '*', ' ')
            .trim()

    /** 一行上的开始时刻（毫秒）；没有时间戳就是 0。 */
    private fun stampOf(line: String): Long {
        val match = STAMP.find(line) ?: return 0L
        return match.groupValues[1].toLongOrNull() ?: 0L
    }

    /** Mermaid 特殊字符加反斜杠转义。 */
    private fun escape(text: String): String {
        val out = StringBuilder()
        for (ch in text) {
            if (ch in MERMAID_SPECIAL) out.append('\\')
            out.append(ch)
        }
        return out.toString()
    }
}
