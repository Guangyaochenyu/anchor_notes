package com.anchornotes.app

import android.content.Context
import java.io.File
import java.security.MessageDigest

/**
 * 笔记存到本地。
 *
 * 一个视频一份笔记：文件名是链接的摘要，链接和标题放在旁边的小文件里。
 * 换一节课再切回来，笔记还在；这一层也���以后做课库（课程列表）打基础。
 *
 * 笔记本体是带时间戳的 Markdown，时间戳是复习时回放视频的入口，
 * 所以存下来的必须是打完标记的那一份，不是原始文本。
 */
object NoteStore {

    /** 存过的一份笔记。 */
    class Entry(
        /** 这份笔记的键。 */
        val key: String,
        /** 视频标题。 */
        val title: String,
        /** 视频链接。 */
        val link: String,
        /** 最后一次改的时间。 */
        val updatedAt: Long,
        /** 笔记有多长。 */
        val chars: Int,
    )

    private const val DIR = "notes"

    /** 笔记都放在这个目录里。 */
    fun dir(context: Context): File = File(context.filesDir, DIR).apply { mkdirs() }

    /** 链接变成一个短而稳定的键：同一个链接永远是同一个键。 */
    fun keyOf(link: String): String {
        val digest = MessageDigest.getInstance("SHA-1").digest(link.trim().toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    /** 笔记本体。 */
    fun noteFile(context: Context, key: String): File = File(dir(context), key + ".md")

    /** 笔记的附带信息：链接、标题、最后修改时间。 */
    private fun metaFile(context: Context, key: String): File = File(dir(context), key + ".meta")

    /** 存一份笔记。 */
    fun save(context: Context, link: String, title: String, markdown: String) {
        if (link.isBlank()) return
        val key = keyOf(link)
        try {
            noteFile(context, key).writeText(markdown)
            metaFile(context, key).writeText(
                link.replace("\n", " ") + "\n" +
                    title.replace("\n", " ") + "\n" +
                    System.currentTimeMillis(),
            )
        } catch (_: Throwable) {
        }
    }

    /** 取回一份笔记；没有就空字符串。 */
    fun load(context: Context, link: String): String {
        if (link.isBlank()) return ""
        val file = noteFile(context, keyOf(link))
        return try {
            if (file.exists()) file.readText() else ""
        } catch (_: Throwable) {
            ""
        }
    }

    /** 这个视频存过笔记吗。 */
    fun has(context: Context, link: String): Boolean {
        if (link.isBlank()) return false
        return noteFile(context, keyOf(link)).exists()
    }

    /** 存过的所有笔记，最近改的在前。 */
    fun list(context: Context): List<Entry> {
        val out = ArrayList<Entry>()
        val files = dir(context).listFiles() ?: return out
        for (file in files) {
            if (!file.name.endsWith(".md")) continue
            val key = file.name.removeSuffix(".md")
            var link = ""
            var title = ""
            var at = 0L
            try {
                val meta = metaFile(context, key)
                if (meta.exists()) {
                    val parts = meta.readText().split("\n")
                    link = parts.getOrNull(0) ?: ""
                    title = parts.getOrNull(1) ?: ""
                    at = parts.getOrNull(2)?.toLongOrNull() ?: 0L
                }
                out += Entry(key, title, link, at, file.readText().length)
            } catch (_: Throwable) {
            }
        }
        out.sortByDescending { it.updatedAt }
        return out
    }
}
