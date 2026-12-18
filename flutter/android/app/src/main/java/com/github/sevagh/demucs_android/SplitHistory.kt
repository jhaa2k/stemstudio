package com.github.sevagh.demucs_android

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Keeps up to ten recent results in private storage. Audio is never in preferences. */
object SplitHistory {
    private const val MAX = 10
    private val valid = Regex("session-[a-f0-9-]{36}")
    private data class Entry(val id: String, val title: String, val hash: String)
    private fun prefs(context: Context) = context.getSharedPreferences("studio", Context.MODE_PRIVATE)

    private fun read(context: Context): List<Entry> {
        val p = prefs(context)
        val byId = linkedMapOf<String, Entry>()
        val rows = runCatching { JSONArray(p.getString("history", "[]")) }.getOrDefault(JSONArray())
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val id = row.optString("id")
            if (valid.matches(id)) byId[id] = Entry(id, row.optString("title").take(180), row.optString("hash"))
        }
        p.getString("session",null)?.takeIf(valid::matches)?.let { id ->
            if (!byId.containsKey(id)) byId[id] = Entry(id,p.getString("title","Untitled").orEmpty(),p.getString("sha256","").orEmpty())
        }
        return byId.values.filter { File(context.filesDir,it.id).isDirectory }.take(MAX)
    }

    @Synchronized fun list(context: Context): List<Map<String,String>> =
        read(context).map { mapOf("session" to it.id,"title" to it.title) }

    @Synchronized fun open(context: Context, session: String): Boolean {
        val e = read(context).find { it.id == session } ?: return false
        if (!verify(context,e.id)) return false
        return prefs(context).edit().putString("session",e.id).putString("title",e.title)
            .putString("sha256",e.hash).commit()
    }

    @Synchronized fun reuse(context: Context, hash: String): Boolean {
        val e = read(context).find { it.hash == hash } ?: return false
        return open(context,e.id)
    }

    @Synchronized fun save(context: Context, session: String, title: String, hash: String): Boolean {
        require(valid.matches(session))
        val previous = read(context).filterNot { it.id == session }
        val next = (listOf(Entry(session,title.take(180),hash))+previous).take(MAX)
        if (!write(context,next,next.firstOrNull())) return false
        previous.filterNot { old -> next.any { it.id == old.id } }.forEach { File(context.filesDir,it.id).deleteRecursively() }
        return true
    }

    @Synchronized fun remove(context: Context, session: String): Boolean {
        if (!valid.matches(session)) return false
        val entries = read(context)
        if (entries.none { it.id == session }) return false
        val next = entries.filterNot { it.id == session }
        val selected = prefs(context).getString("session",null)
        val fallback = next.find { it.id == selected } ?: next.firstOrNull()
        if (!write(context,next,fallback)) return false
        File(context.filesDir,session).deleteRecursively()
        return true
    }

    private fun write(context: Context,next: List<Entry>,active: Entry?): Boolean {
        val arr = JSONArray()
        next.forEach { e -> arr.put(JSONObject().put("id",e.id).put("title",e.title).put("hash",e.hash)) }
        val edit = prefs(context).edit().putString("history",arr.toString())
        if (active == null) edit.remove("session").remove("title").remove("sha256")
        else edit.putString("session",active.id).putString("title",active.title).putString("sha256",active.hash)
        return edit.commit()
    }
    private fun verify(context: Context,id: String): Boolean = runCatching {
        val folder = File(context.filesDir,id)
        val frames = listOf("vocals","bass","drums","other")
            .map { Wave(File(folder,"$it.wav")).use { w -> w.frames } }
        frames.first() > 0 && frames.distinct().size == 1
    }.getOrDefault(false)
}
