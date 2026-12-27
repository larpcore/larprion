package com.orion.emu.itch

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The account's owned itch.io games, cached on the phone between visits so that the list shows at once and offline. */
class ItchLibrary(context: Context, private val session: ItchSession) {
    private val file = File(context.applicationContext.filesDir, "itch/library.json")

    fun cached(): List<ItchGame> = runCatching {
        val array = JSONObject(file.readText()).getJSONArray("games")
        (0 until array.length()).mapNotNull { ItchGame.fromJson(array.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    private fun save(list: List<ItchGame>) {
        file.parentFile?.mkdirs()
        val array = JSONArray()
        list.forEach { array.put(it.toJson()) }
        val part = File(file.path + ".part")
        part.writeText(JSONObject().put("version", 1).put("games", array).toString())
        file.delete()
        part.renameTo(file)
    }

    fun refresh(): List<ItchGame> {
        val list = ItchApi.library(session).sortedBy { it.title.lowercase() }
        save(list)
        return list
    }

    fun forget() {
        file.delete()
    }
}
