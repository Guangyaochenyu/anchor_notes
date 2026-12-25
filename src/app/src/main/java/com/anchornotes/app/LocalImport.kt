package com.anchornotes.app

import java.util.Locale

/**
 * 本地导入：只回答两个问题——「这是什么文件」和「拿它该怎么办」。
 *
 * 0.4.1 起 App 不只吃 B 站视频，还要能从手机里导入本地的音频、视频、PDF、PPT。
 * 这一层只放纯逻辑：认扩展名、给处理方案、挑 PPT 里内嵌的幻灯片图片、数 PDF 页数。
 * 真正的解码、OCR、ASR 都在主工程那边（那边才有播放器、OCR 引擎、sherpa），
 * 所以这里不碰 Android、不联网，每条判断都能单独测。
 */
object LocalImport {

    /**
     * 认出来的文件类型。
     *
     * label 是给界面看的名字：枚举名要写成能当标识符用的形式，中文名字放 label 里。
     */
    enum class Kind(val label: String) {
        /** 音频：交给 ASR 转写。 */
        音频("音频"),
        /** 视频：能播，也能交给 ASR 转写。 */
        视频("视频"),
        /** PDF：逐页 OCR。 */
        PDF("PDF"),
        /** PPT：抽出内嵌的幻灯片图片再 OCR。 */
        PPT("PPT"),
        /** 图片：直接 OCR。 */
        图片("图片"),
        /** 认不出来：没有扩展名，或者扩展名不在支持范围里。 */
        未知("未知"),
    }

    /** 音频扩展名。 */
    private val AUDIO_EXTS = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "opus")

    /** 视频扩展名。 */
    private val VIDEO_EXTS = setOf("mp4", "mkv", "mov", "avi", "webm", "m4v", "flv", "wmv", "3gp", "ts", "mts")

    /** 图片扩展名：这些能直接喂给 OCR 引擎。 */
    private val IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "bmp")

    /** PPT 里内嵌图片可能的扩展名：比普通图片多两种矢量图（emf/wmf），OCR 引擎不认。 */
    private val SLIDE_IMAGE_EXTS = setOf("png", "jpg", "jpeg", "gif", "bmp", "emf", "wmf")

    /** 矢量图扩展名：OCR 之前要先转成位图。 */
    private val VECTOR_EXTS = setOf("emf", "wmf")

    /** pptx 里幻灯片图片放在这个目录下。 */
    private val SLIDE_MEDIA_DIR = "ppt/media/"

    /** 幻灯片图片的名字形如 image12.jpeg，取 image 后面的数字当顺序。 */
    private val IMAGE_NO = Regex("image(\\d+)", RegexOption.IGNORE_CASE)

    /** 文件名里不能出现的字符：路径分隔符、Windows 保留字符、控制字符。 */
    private val BAD_FILE_CHARS = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

    /** PDF 里的页对象关键字："/Type" 后面跟空白再跟 "/Page"。 */
    private val PDF_TYPE_KEY = "/Type".toByteArray(Charsets.ISO_8859_1)

    /** 页对象的第二个关键字。 */
    private val PDF_PAGE_WORD = "/Page".toByteArray(Charsets.ISO_8859_1)

    /**
     * 这个文件是什么类型。
     *
     * 只看扩展名，大小写不敏感：手机里存出来的名字有 "MOV"、"MP4"、".PDF" 各种写法。
     * 至于文件头里到底是什么格式，那得真去读文件才知道，是主工程那边的活。
     */
    fun kindOf(pathOrName: String): Kind {
        val ext = extensionOf(pathOrName)
        return when {
            ext.isEmpty() -> Kind.未知
            ext in AUDIO_EXTS -> Kind.音频
            ext in VIDEO_EXTS -> Kind.视频
            ext == "pdf" -> Kind.PDF
            ext == "ppt" || ext == "pptx" -> Kind.PPT
            ext in IMAGE_EXTS -> Kind.图片
            else -> Kind.未知
        }
    }

    /**
     * 扩展名（小写，不含点）；没有就是空串。
     *
     * 目录里的点不算数："a.b/c" 没有扩展名。
     * 开头的点也不算数：".mp4" 这种隐藏文件当成没有扩展名，
     * 免得把一个名字就叫 ".mp4" 的怪文件认成视频。
     */
    fun extensionOf(path: String): String {
        val name = path.substringAfterLast('/').substringAfterLast('\\')
        val dot = name.lastIndexOf('.')
        if (dot <= 0 || dot == name.length - 1) return ""
        return name.substring(dot + 1).lowercase(Locale.ROOT)
    }

    /** 一次导入的处理方案。 */
    class Plan(
        val kind: Kind,
        /** 落进私有目录后用的文件名。 */
        val name: String,
        /** 要不要走 OCR（PDF、PPT、图片要；视频、音频不要）。 */
        val needsOcr: Boolean,
        /** 要不要走 ASR 转写（音频、视频要）。 */
        val needsAsr: Boolean,
        /** 能不能直接播（视频可以，音频也可以当背景播但这里只标视频）。 */
        val canPlay: Boolean,
    )

    /**
     * 给出导入方案；认不出来返回 null。
     *
     * 认不出来就返回 null，而不是给一个"未知"的方案：
     * 调用方一句 if (plan == null) 就能把文件挡在门外，
     * 不会把一个 .txt 送进解码器里白跑一圈。
     */
    fun planOf(pathOrName: String): Plan? {
        val kind = kindOf(pathOrName)
        if (kind == Kind.未知) return null
        return Plan(
            kind = kind,
            name = localFileName(pathOrName),
            needsOcr = kind == Kind.PDF || kind == Kind.PPT || kind == Kind.图片,
            needsAsr = kind == Kind.音频 || kind == Kind.视频,
            canPlay = kind == Kind.视频,
        )
    }

    /**
     * 从 pptx 里挑出幻灯片图片的文件名，按 slide 顺序排好的。
     *
     * entries 是 zip 里的条目路径，形如 "ppt/media/image1.jpeg"。
     * 返回的是原始条目路径（一个字没动），主工程拿它直接去 getEntry 取字节；
     * 只要文件名的部分，取 substringAfterLast('/') 就有。
     */
    fun slideImagesOf(entries: List<String>): List<String> {
        val picked = ArrayList<String>()
        for (entry in entries) {
            // pptx 里的目录名一律小写，这里也比一下大小写，免得少数生成器写成大写被漏掉
            if (!entry.lowercase(Locale.ROOT).startsWith(SLIDE_MEDIA_DIR)) continue
            if (extensionOf(entry) !in SLIDE_IMAGE_EXTS) continue
            picked.add(entry)
        }
        // 按 image 后面的数字排：image2 得排在 image10 前面，按字符串排会反过来。
        // 数字一样时按路径排，保证结果跟 zip 里的条目顺序无关，每次跑出来都一样。
        picked.sortWith { a, b ->
            val byNo = imageNo(a).compareTo(imageNo(b))
            if (byNo != 0) byNo else a.compareTo(b)
        }
        return picked
    }

    /**
     * 是不是矢量图（EMF/WMF）。
     *
     * PPT 里嵌的图有的是矢量的，OCR 引擎只吃位图，
     * 所以主工程拿到这种图要先转成 PNG 再送去识别。
     */
    fun isVectorImage(name: String): Boolean = extensionOf(name) in VECTOR_EXTS

    /**
     * 从 pdf 的字节头里数出页数；数不出来返回 0。
     *
     * 数的是 "/Type /Page" 出现的次数（中间的空白可有可无）。
     * "/Type /Pages" 是页树根节点，不算一页，所以后面还跟着字母的都不算。
     *
     * 只能当粗略提示：PDF 把页对象压进对象流的时候数不到，
     * 这时候返回 0，主工程看到 0 就该走"渲染成图再数"那条路。
     */
    fun pdfPageCount(bytes: ByteArray): Int {
        if (bytes.size < 32) return 0
        var count = 0
        var i = 0
        while (i < bytes.size) {
            val at = indexOf(bytes, PDF_TYPE_KEY, i)
            if (at < 0) break
            // "/Type" 和 "/Page" 中间的空白可有可无："/Type/Page"、"/Type  /Page" 都算
            var j = at + PDF_TYPE_KEY.size
            while (j < bytes.size && isPdfSpace(bytes[j])) j++
            // "/Type /Pages" 是页树根节点，不算一页，所以后面不能再跟字母
            if (matchesAt(bytes, j, PDF_PAGE_WORD) && !isLetterAt(bytes, j + PDF_PAGE_WORD.size)) count++
            i = at + 1
        }
        return count
    }

    /**
     * 在 bytes 里从 from 开始找 needle，返回下标；找不到返回 -1。
     *
     * 自己写这个朴素查找，而不是把整个 PDF 转成字符串再上正则：
     * 一来几十兆的 PDF 转成字符串会占一堆内存，二来分段扫描最容易在段边界上漏数。
     * 直接按字节找，一次扫完，省心也准。
     */
    private fun indexOf(bytes: ByteArray, needle: ByteArray, from: Int): Int {
        val last = bytes.size - needle.size
        var i = maxOf(from, 0)
        while (i <= last) {
            var k = 0
            while (k < needle.size && bytes[i + k] == needle[k]) k++
            if (k == needle.size) return i
            i++
        }
        return -1
    }

    /** pos 处是不是 word。 */
    private fun matchesAt(bytes: ByteArray, pos: Int, word: ByteArray): Boolean {
        if (pos < 0 || pos + word.size > bytes.size) return false
        for (k in word.indices) {
            if (bytes[pos + k] != word[k]) return false
        }
        return true
    }

    /** PDF 里算空白的字符：空格、制表、换行、回车、换页、垂直制表。 */
    private fun isPdfSpace(b: Byte): Boolean =
        b == ' '.code.toByte() || b == '\t'.code.toByte() || b == '\n'.code.toByte() ||
            b == '\r'.code.toByte() || b == 0x0C.toByte() || b == 0x0B.toByte()

    /** pos 处是不是字母：用来把 "/Type /Pages"（页树）排除掉。 */
    private fun isLetterAt(bytes: ByteArray, pos: Int): Boolean {
        if (pos < 0 || pos >= bytes.size) return false
        val b = bytes[pos].toInt() and 0xFF
        return (b >= 'a'.code && b <= 'z'.code) || (b >= 'A'.code && b <= 'Z'.code)
    }

    /**
     * 落盘用的文件名：去掉目录，把不能进文件名的字符换成下划线。
     *
     * 自己写一份，不去调 VideoKinds 那边的：两边各有各的用途，
     * 以后改一边不至于把另一边带坏。
     */
    private fun localFileName(pathOrName: String): String {
        val base = pathOrName.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = BAD_FILE_CHARS.replace(base, "_").trim()
        // 万一整个名字都没了（路径以 / 结尾之类的怪情况），给个兜底名，
        // 不然主工程拼路径时会拿到一个空文件名。
        return if (cleaned.isEmpty()) "import" else cleaned
    }

    /** 图片序号：image12.jpeg → 12；名字里没有数字就当 0（排在最前面，且保持原次序）。 */
    private fun imageNo(entry: String): Int {
        val base = entry.substringAfterLast('/')
        val m = IMAGE_NO.find(base)
        if (m == null) return 0
        return m.groupValues[1].toIntOrNull() ?: 0
    }
}
