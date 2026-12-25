package com.anchornotes.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 自测卡片的状态：每张卡记得多牢、下次什么时候该复习。
 *
 * 一个视频一份，跟笔记和复习状态放在同一个目录里。
 * 抽出来的卡是笔记的派生物，卡的状态是自己的：笔记重写了，卡的编号不变，
 * 之前练过多少遍、什么时候该再见它，都得留着。
 */
object QuizState {

    /** 一个视频的全部卡片。 */
    class Cards(
        /** 卡片列表。 */
        val list: List<SrsScheduler.Card> = emptyList(),
        /** 最后一次更新是什么时候。 */
        val updatedAt: Long = 0,
    )

    /** 状态文件：一个视频一份。 */
    private fun file(context: Context, link: String): File? {
        if (link.isBlank()) return null
        return File(NoteStore.dir(context), NoteStore.keyOf(link) + ".srs")
    }

    /** 读出卡片状态；没有就是空的。 */
    fun load(context: Context, link: String): Cards {
        val target = file(context, link) ?: return Cards()
        return try {
            if (!target.exists()) return Cards()
            val json = JSONObject(target.readText())
            val array = json.optJSONArray("cards") ?: JSONArray()
            val out = ArrayList<SrsScheduler.Card>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString("id", "")
                if (id.isBlank()) continue
                out += SrsScheduler.Card(
                    id = id,
                    question = item.optString("question", ""),
                    answer = item.optString("answer", ""),
                    atMs = item.optLong("atMs", 0L),
                    stability = item.optDouble("stability", 1.0),
                    difficulty = item.optDouble("difficulty", 5.0),
                    dueAt = item.optLong("dueAt", 0L),
                    lastAt = item.optLong("lastAt", 0L),
                    reps = item.optInt("reps", 0),
                    lapses = item.optInt("lapses", 0),
                )
            }
            Cards(out, json.optLong("updatedAt", 0L))
        } catch (_: Throwable) {
            Cards()
        }
    }

    /** 存卡片状态。 */
    fun save(context: Context, link: String, cards: Cards) {
        val target = file(context, link) ?: return
        try {
            val json = JSONObject()
            json.put("updatedAt", System.currentTimeMillis())
            val array = JSONArray()
            for (card in cards.list) {
                val item = JSONObject()
                item.put("id", card.id)
                item.put("question", card.question)
                item.put("answer", card.answer)
                item.put("atMs", card.atMs)
                item.put("stability", card.stability)
                item.put("difficulty", card.difficulty)
                item.put("dueAt", card.dueAt)
                item.put("lastAt", card.lastAt)
                item.put("reps", card.reps)
                item.put("lapses", card.lapses)
                array.put(item)
            }
            json.put("cards", array)
            target.writeText(json.toString())
        } catch (_: Throwable) {
        }
    }

    /**
     * 记下一张卡：同编号的覆盖，别的留下。
     *
     * 编号是按问题算的：同一节课里同一个问题永远同一个编号，
     * 笔记重写了也还是它。
     */
    fun put(context: Context, link: String, card: SrsScheduler.Card): Cards {
        val old = load(context, link)
        val out = ArrayList<SrsScheduler.Card>()
        for (one in old.list) {
            if (one.id != card.id) out += one
        }
        out += card
        val cards = Cards(out, System.currentTimeMillis())
        save(context, link, cards)
        return cards
    }

    /** 找出某张卡。 */
    fun find(cards: Cards, id: String): SrsScheduler.Card? =
        cards.list.firstOrNull { it.id == id }
}
