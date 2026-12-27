package com.orion.emu.itch

import android.content.Context
import android.text.Html
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class ItchPage(
    val genres: List<String>,
    val tags: List<String>,
    val screenshots: List<String>,
    val about: String,
    val info: List<Pair<String, String>>,
)

/** What a game's own itch.io page says about it. Kept for a day; only a few pages are asked for at once. */
object ItchDetails {
    private val memory = ConcurrentHashMap<String, ItchPage>()
    // a few pages at once, so a screen of cards fills together without flooding itch.io
    private val turn = Semaphore(4)
    private const val DAY = 24 * 3600_000L

    fun known(id: String): ItchPage? = memory[id]

    private fun file(context: Context, game: ItchGame) = File(context.cacheDir, "itch-page/${game.key}.json")

    /** What is already on the phone, without asking itch.io. */
    suspend fun cached(context: Context, game: ItchGame): ItchPage? = withContext(Dispatchers.IO) {
        memory[game.id] ?: file(context, game).takeIf { it.isFile && System.currentTimeMillis() - it.lastModified() < DAY }
            ?.let { read(it) }?.also { memory[game.id] = it }
    }

    /** Drops the pages held in memory; the files are removed by Clear cache. */
    fun forget() = memory.clear()

    suspend fun get(context: Context, game: ItchGame): ItchPage? = withContext(Dispatchers.IO) {
        cached(context, game)?.let { return@withContext it }
        val file = file(context, game)
        turn.withPermit {
            memory[game.id] ?: run {
                val url = if (game.id.startsWith("https://")) game.id else "https://${game.id}"
                val got = runCatching {
                    parse(ItchSession(ItchAccount(context.applicationContext)).pageGet(url))
                }.getOrNull()
                if (got != null) {
                    memory[game.id] = got
                    file.parentFile?.mkdirs()
                    file.writeText(json(got).toString())
                }
                got ?: read(file)
            }
        }
    }

    private fun text(html: String): String =
        Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT).toString().replace("\uFFFC", "").replace(Regex("\n{3,}"), "\n\n").trim()

    fun parse(html: String): ItchPage {
        val rows = Regex("<tr>\\s*<td>(.*?)</td>\\s*<td>(.*?)</td>\\s*</tr>", RegexOption.DOT_MATCHES_ALL)
        val table = html.substringAfter("game_info_panel_widget", "").substringBefore("</table>")
        val info = rows.findAll(table).map { text(it.groupValues[1]) to it.groupValues[2] }.toList()
        fun links(name: String) = info.firstOrNull { it.first == name }?.let { row ->
            Regex("<a[^>]*>(.*?)</a>").findAll(row.second).map { text(it.groupValues[1]) }.toList()
        }.orEmpty()
        val shots = Regex("href=\"(https://img\\.itch\\.zone/[^\"]+)\"")
            .findAll(html.substringAfter("screenshot_list", "")).map { it.groupValues[1] }.distinct().take(12).toList()
        val about = Regex("<div[^>]*formatted_description[^>]*>(.*?)</div>\\s*(<div|</div)", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1).orEmpty().replace(Regex("<img[^>]*>"), "")
        return ItchPage(
            genres = links("Genre"),
            tags = links("Tags"),
            screenshots = shots,
            about = text(about).take(6000),
            info = info.filter { it.first != "Genre" && it.first != "Tags" }.map { it.first to text(it.second) },
        )
    }

    private fun json(p: ItchPage) = JSONObject()
        .put("genres", JSONArray(p.genres))
        .put("tags", JSONArray(p.tags))
        .put("shots", JSONArray(p.screenshots))
        .put("about", p.about)
        .put("info", JSONArray(p.info.map { JSONArray(listOf(it.first, it.second)) }))

    private fun read(file: File): ItchPage? = runCatching {
        val o = JSONObject(file.readText())
        fun list(key: String) = o.getJSONArray(key).let { a -> (0 until a.length()).map { a.getString(it) } }
        val info = o.getJSONArray("info")
        ItchPage(
            list("genres"), list("tags"), list("shots"), o.getString("about"),
            (0 until info.length()).map { info.getJSONArray(it).getString(0) to info.getJSONArray(it).getString(1) },
        )
    }.getOrNull()
}
