package com.orion.emu.itch

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Cached upload metadata for an itch.io game (available Windows packages and download sizes). */
data class ItchLook(
    val gameId: String,
    val uploads: List<ItchUpload>,
) {
    val primary: ItchUpload? get() = uploads.firstOrNull()
    val download: Long get() = primary?.size ?: 0L
    val disk: Long get() = download
}

/** Keeps the upload list and sizes of itch.io games on the phone so that pages fill at once and offline. */
class ItchLooks(context: Context, private val session: ItchSession) {
    private val file = File(context.applicationContext.filesDir, "itch/looks.json")

    fun all(): Map<String, ItchLook> = synchronized(LOCK) { read() }

    fun fetch(game: ItchGame): ItchLook {
        val uploads = ItchApi.uploads(session, game)
        if (uploads.isEmpty()) throw java.io.IOException("itch.io has no supported Windows download for this game.")
        val look = ItchLook(game.id, uploads)
        synchronized(LOCK) {
            val map = read().toMutableMap()
            map[game.id] = look
            write(map)
        }
        return look
    }

    fun forget() {
        synchronized(LOCK) { file.delete() }
    }

    private fun read(): Map<String, ItchLook> = runCatching {
        val root = JSONObject(file.readText()).getJSONObject("games")
        buildMap {
            for (k in root.keys()) {
                val o = root.getJSONObject(k)
                val arr = o.optJSONArray("uploads") ?: continue
                val uploads = (0 until arr.length()).mapNotNull { ItchUpload.fromJson(arr.getJSONObject(it)) }
                if (uploads.isNotEmpty()) put(k, ItchLook(k, uploads))
            }
        }
    }.getOrDefault(emptyMap())

    private fun write(map: Map<String, ItchLook>) {
        file.parentFile?.mkdirs()
        val games = JSONObject()
        map.forEach { (k, v) ->
            games.put(k, JSONObject().put("uploads", JSONArray().apply { v.uploads.forEach { put(it.toJson()) } }))
        }
        val part = File(file.path + ".part")
        part.writeText(JSONObject().put("version", 1).put("games", games).toString())
        file.delete()
        part.renameTo(file)
    }

    private companion object {
        val LOCK = Any()
    }
}
