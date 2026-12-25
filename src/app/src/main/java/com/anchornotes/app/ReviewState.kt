package com.anchornotes.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 复习的状态：上次看到哪、打了哪些书签。
 *
 * 跟笔记放在一起：一个视频一份。
 * 换节课再回来，接着上次看，不用每次都从头找。
 */
object ReviewState {

    /** 一个书签：视频里的某一刻，配一句话。 */
    class Mark(
        /** 视频里的第几毫秒。 */
        val ms: Long,
        /** 那一刻讲的是什么。 */
        val text: String,
    )

    /** 复习状态。 */
    class State(
        /** 上次复习到视频的哪一刻。 */
        val progressMs: Long = 0,
        /** 上次复习到第几段。 */
        val segment: Int = 0,
        /** 最后一次更新是什么时候。 */
        val updatedAt: Long = 0,
        /** 打的书签。 */
        val marks: List<Mark> = emptyList(),
    )

    /** 状态文件：一个视频一份，跟笔记放在同一个目录里。 */
    private fun file(context: Context, link: String): File? {
        if (link.isBlank()) return null
        return File(NoteStore.dir(context), NoteStore.keyOf(link) + ".state")
    }

    /** 读出复习状态；没有就是空的。 */
    fun load(context: Context, link: String): State {
        val target = file(context, link) ?: return State()
        return try {
            if (!target.exists()) return State()
            val json = JSONObject(target.readText())
            val marks = ArrayList<Mark>()
            val array = json.optJSONArray("marks") ?: JSONArray()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val ms = item.optLong("ms", 0L)
                if (ms <= 0) continue
                marks += Mark(ms, item.optString("text", ""))
            }
            State(
                json.optLong("progressMs", 0L),
                json.optInt("segment", 0),
                json.optLong("updatedAt", 0L),
                marks,
            )
        } catch (_: Throwable) {
            State()
        }
    }

    /** 存复习状态。 */
    fun save(context: Context, link: String, state: State) {
        val target = file(context, link) ?: return
        try {
            val json = JSONObject()
            json.put("progressMs", state.progressMs)
            json.put("segment", state.segment)
            json.put("updatedAt", System.currentTimeMillis())
            val array = JSONArray()
            for (mark in state.marks) {
                val item = JSONObject()
                item.put("ms", mark.ms)
                item.put("text", mark.text)
                array.put(item)
            }
            json.put("marks", array)
            target.writeText(json.toString())
        } catch (_: Throwable) {
        }
    }

    /**
     * 记一个书签。
     *
     * 新的排最前面：最近记的，最先想找。
     */
    fun addMark(context: Context, link: String, ms: Long, text: String): State {
        val state = load(context, link)
        val marks = ArrayList(state.marks)
        marks.add(0, Mark(ms, text))
        val out = State(state.progressMs, state.segment, System.currentTimeMillis(), marks)
        save(context, link, out)
        return out
    }

    /** 记下复习进度：看到哪一段、哪一刻。 */
    fun saveProgress(context: Context, link: String, progressMs: Long, segment: Int): State {
        val state = load(context, link)
        val out = State(progressMs, segment, System.currentTimeMillis(), state.marks)
        save(context, link, out)
        return out
    }
}
