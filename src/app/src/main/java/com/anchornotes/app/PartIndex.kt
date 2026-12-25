package com.anchornotes.app

import java.security.MessageDigest

/**
 * 分 P：一部视频拆成好几集，每一集一份笔记。
 *
 * B 站的合集课一个视频页里挂着好几集，地址上用 `?p=2` 表示第二集。
 * 这里只管纯逻辑：从链接认出第几集、给一集一个稳定键、拼出带 p 的链接。
 * 落盘和界面不归这儿管，调用方拿 [keyOf] 当笔记的区分依据就行。
 *
 * p 号一律从 1 开始（B 站自己就是这么数的）。
 * 认不出 p（没有、写坏了）就当第一集：宁可跟第一集合在一起，
 * 也不要凭空造出一个谁也没见过的键。
 */
object PartIndex {

    /** 一集：第几个 P。 */
    data class Part(
        /** 在整部视频里的序号，从 0 开始（第一集是 0）。 */
        val index: Int,
        /** B 站上的 P 号，从 1 开始。 */
        val page: Int,
    )

    /** 认出链接里的 BV 号。 */
    private val BVID = Regex("BV[0-9A-Za-z]{10}")

    /** 认出链接里的 av 号。 */
    private val AVID = Regex("av(\\d+)", RegexOption.IGNORE_CASE)

    /**
     * 这个链接是第几集。
     *
     * 没有 p 参数就是第一集；p 写坏了（0、负数、不是数字）也当第一集。
     */
    fun partOf(link: String): Part {
        val page = pageOf(link)
        return Part(page - 1, page)
    }

    /**
     * 一集的稳定键：同一个视频的同一集，永远是同一个键。
     *
     * 不同 p 是不同的键，不同 BV 号更是不同的键（键里带着 BV 号，天然不会撞）。
     * 键要人看得懂，调试的时候一眼能看出是哪一集。
     */
    fun keyOf(link: String): String {
        val page = pageOf(link)
        val id = videoIdOf(link)
        // 认不出 BV/av 号的链接只能拿摘要顶上去，但一样要稳定、一样不能撞
        val head = if (id.isEmpty()) digestOf(baseOf(link)) else id
        return head + "-p" + page
    }

    /**
     * 拼出带 `?p=` 的链接。
     *
     * 已经有 p 就把它换掉（换掉，不是在后面再接一个），
     * 免得拼出两个 `?p=`；别的一律留着：t、spm 这些参数可能还有用。
     */
    fun withPart(link: String, page: Int): String {
        val target = if (page >= 1) page else 1
        val s = link.trim()
        val hash = s.indexOf('#')
        val fragment = if (hash >= 0) s.substring(hash) else ""
        val withoutFragment = if (hash >= 0) s.substring(0, hash) else s
        val q = withoutFragment.indexOf('?')
        val base = if (q >= 0) withoutFragment.substring(0, q) else withoutFragment
        val query = if (q >= 0) withoutFragment.substring(q + 1) else ""
        val kept = ArrayList<String>()
        var replaced = false
        for (item in query.split("&")) {
            if (item.isEmpty()) continue
            val name = item.substringBefore("=")
            if (name.equals("p", ignoreCase = true)) {
                if (!replaced) {
                    kept += "p=" + target
                    replaced = true
                }
                continue
            }
            kept += item
        }
        if (!replaced) kept += "p=" + target
        return buildString {
            append(base)
            append("?")
            append(kept.joinToString("&"))
            append(fragment)
        }
    }

    /**
     * 两个链接是不是同一部视频：只看视频本身，不管第几集。
     */
    fun isSameVideo(a: String, b: String): Boolean {
        val x = identityOf(a)
        val y = identityOf(b)
        if (x.isEmpty() || y.isEmpty()) return false
        return x == y
    }

    /**
     * 一部视频一共有几集，就给出几集。
     *
     * P 号从 1 开始按顺序排：合集课在 B 站上就是 1、2、3 这样。
     * 每一集自己的链接用 [withPart] 拼。
     */
    fun pagesOf(link: String, total: Int): List<Part> {
        if (link.isBlank() || total <= 0) return emptyList()
        val out = ArrayList<Part>()
        for (page in 1..total) out += Part(page - 1, page)
        return out
    }

    /** 链接里是第几集：认不出就当第一集。 */
    private fun pageOf(link: String): Int {
        val s = link.trim()
        // 锚点后面的话不算查询串：#frag?p=3 里的 p 是锚点的一部分，不是分 P
        val hash = s.indexOf('#')
        val head = if (hash >= 0) s.substring(0, hash) else s
        val q = head.indexOf('?')
        if (q < 0) return 1
        val query = head.substring(q + 1)
        for (item in query.split("&")) {
            if (item.isEmpty()) continue
            val name = item.substringBefore("=")
            if (!name.equals("p", ignoreCase = true)) continue
            // p 必须是正整数：0、负数、不是数字都当没有
            val value = item.substringAfter("=", "").trim()
            val n = value.toIntOrNull() ?: continue
            if (n >= 1) return n
        }
        return 1
    }

    /** 这个链接认出来的视频号：BV 号或 av 号，都没有就空串。 */
    private fun videoIdOf(link: String): String {
        val s = link.trim()
        val bv = BVID.find(s)
        if (bv != null) return bv.value
        val av = AVID.find(s)
        if (av != null) return "av" + av.groupValues[1]
        return ""
    }

    /** 视频的身份：只认视频本身，跟第几集无关。 */
    private fun identityOf(link: String): String {
        val s = link.trim()
        if (s.isEmpty()) return ""
        val id = videoIdOf(s)
        if (id.isNotEmpty()) return id
        // 认不出 BV/av 号的链接只能比地址本身
        return "url:" + baseOf(s)
    }

    /** 链接去掉查询串和锚点剩下的那截。 */
    private fun baseOf(link: String): String {
        val s = link.trim()
        val cut = s.indexOfAny(charArrayOf('?', '#'))
        return if (cut >= 0) s.substring(0, cut) else s
    }

    /** 算个短摘要：认不出视频号时也得有个稳定又不会撞的键。 */
    private fun digestOf(text: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(text.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(12)
    }
}
