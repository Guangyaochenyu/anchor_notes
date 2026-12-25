package com.anchornotes.app

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * 译文：翻好的那一版，按时刻存着。
 *
 * 一个视频一份，跟笔记放在同一个目录里。
 * 键是「时刻」而不是「句子」：笔记重写了，句子会变，时刻不会——
 * 同一时刻翻出来的还是那句话。
 */
object TranslationStore {

    /** 一份译文。 */
    class Saved(
        /** 翻成了哪种语言（语种代码，如 en）。 */
        val lang: String,
        /** 时刻对译文：时刻写成 mm:ss。 */
        val lines: Map<String, String>,
        /** 什么时候翻的。 */
        val updatedAt: Long = 0,
    )

    /** 译文文件：一个视频一份。 */
    private fun file(context: Context, link: String): File? {
        if (link.isBlank()) return null
        return File(NoteStore.dir(context), NoteStore.keyOf(link) + ".tr")
    }

    /** 读出译文；没有就是空的。 */
    fun load(context: Context, link: String): Saved {
        val target = file(context, link) ?: return Saved("", emptyMap())
        return try {
            if (!target.exists()) return Saved("", emptyMap())
            val json = JSONObject(target.readText())
            val lines = HashMap<String, String>()
            val obj = json.optJSONObject("lines")
            if (obj != null) {
                for (key in obj.keys()) {
                    val value = obj.optString(key, "")
                    if (value.isNotEmpty()) lines[key] = value
                }
            }
            Saved(json.optString("lang", ""), lines, json.optLong("updatedAt", 0L))
        } catch (_: Throwable) {
            Saved("", emptyMap())
        }
    }

    /** 存译文；存好了返回同一份，调用方好接着显示。 */
    fun save(context: Context, link: String, saved: Saved): Saved {
        val target = file(context, link) ?: return saved
        try {
            val json = JSONObject()
            json.put("lang", saved.lang)
            json.put("updatedAt", System.currentTimeMillis())
            val obj = JSONObject()
            for ((key, value) in saved.lines) obj.put(key, value)
            json.put("lines", obj)
            target.writeText(json.toString())
        } catch (_: Throwable) {
        }
        return saved
    }

    /** 某一时刻的译文。 */
    fun at(saved: Saved, clock: String): String? = saved.lines[clock]
}
