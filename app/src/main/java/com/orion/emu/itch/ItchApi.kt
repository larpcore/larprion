package com.orion.emu.itch

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/** An itch.io game owned by the account or listed in the itch.io catalog. */
data class ItchGame(
    /** Canonical HTTPS page URL (`https://<creator>.itch.io/<slug>`). */
    val id: String,
    val title: String,
    val image: String = "",
    val itchId: String = "",
    val downloadKey: String = "",
    val owned: Boolean = false,
    val free: Boolean = false,
    val price: String = "",
    val description: String = "",
    val developer: String = "",
    val releaseDate: String = "",
) {
    /** Stable 32-char hex key for files and shortcuts. */
    val key: String get() = sha256(id).take(32)

    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("image", image)
        .put("itchId", itchId)
        .put("downloadKey", downloadKey)
        .put("owned", owned)
        .put("free", free)
        .put("price", price)
        .put("description", description)
        .put("developer", developer)
        .put("releaseDate", releaseDate)

    companion object {
        fun fromJson(o: JSONObject): ItchGame? {
            val id = runCatching { ItchApi.gameUrl(o.getString("id")) }.getOrNull() ?: return null
            val title = o.optString("title").trim()
            if (title.isEmpty()) return null
            return ItchGame(
                id = id,
                title = title,
                image = o.optString("image"),
                itchId = o.optString("itchId"),
                downloadKey = o.optString("downloadKey"),
                owned = o.optBoolean("owned", false),
                free = o.optBoolean("free", false),
                price = o.optString("price"),
                description = o.optString("description"),
                developer = o.optString("developer"),
                releaseDate = o.optString("releaseDate"),
            )
        }
    }
}

/** A downloadable Windows package/file offered for an itch.io game. */
data class ItchUpload(
    val id: String,
    val name: String,
    val size: Long,
    /** False for a file only "Force download" offers: not marked for Windows, or in another format. */
    val supported: Boolean = true,
) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("size", size)

    companion object {
        fun fromJson(o: JSONObject): ItchUpload? {
            val id = o.optString("id").takeIf { it.toLongOrNull()?.let { n -> n > 0 } == true } ?: return null
            val name = o.optString("name").takeIf { it.isNotBlank() } ?: return null
            return ItchUpload(id, name, o.optLong("size", 0L))
        }
    }
}

internal fun sha256(text: String): String =
    java.security.MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

/**
 * itch.io REST API v1 client logic and pure parsers.
 * Ported from Winlator-Ludashi's ItchApi & ItchConnector, adapted for Orion's HTTP session.
 */
object ItchApi {
    const val KEYS_URL = "https://itch.io/user/settings/api-keys"
    private const val BASE = "https://api.itch.io"
    private val SUPPORTED_EXTENSIONS = listOf(".zip", ".7z", ".rar", ".exe", ".tar.gz", ".tar.xz")

    /** Validates and canonicalizes an itch.io game URL (`https://<creator>.itch.io/<slug>`). */
    fun gameUrl(url: String): String {
        val uri = URI(url.trim())
        val scheme = uri.scheme?.lowercase()
        val host = uri.host?.lowercase()
        require(scheme == "https" && host?.endsWith(".itch.io") == true && uri.userInfo == null) {
            "Enter an HTTPS itch.io game URL"
        }
        val slug = uri.path.trim('/').split('/')
        require(slug.size == 1 && slug[0].matches(Regex("[A-Za-z0-9_.-]+"))) {
            "Enter the game's main page URL"
        }
        return "https://$host/${slug[0]}"
    }

    fun validKey(token: String): Boolean = token.trim().matches(Regex("[A-Za-z0-9]{40,128}"))

    fun checkResponse(body: String): JSONObject {
        val json = JSONObject(body.ifBlank { error("Empty itch.io response") })
        check((json.optJSONArray("errors")?.length() ?: 0) == 0 && !json.has("error")) {
            "itch.io rejected this request. Check the API key and game access."
        }
        return json
    }

    /** Signs in with an API key and returns `(userId, displayName)`. */
    fun signIn(session: ItchSession, token: String): Pair<String, String> {
        val clean = token.trim()
        require(validKey(clean)) { "Enter a valid itch.io API key" }
        return profile(session, clean)
    }

    /** Who [token], an API key or a browser sign-in token, belongs to. */
    fun profile(session: ItchSession, token: String): Pair<String, String> {
        val user = checkResponse(session.apiGet("$BASE/profile", token)).getJSONObject("user")
        val id = user.optLong("id")
        require(id > 0) { "itch.io did not identify your account" }
        val name = user.optString("display_name").ifBlank { user.optString("username") }.ifBlank { "itch.io" }
        return id.toString() to name
    }

    fun parseGames(rows: JSONArray): List<ItchGame> = (0 until rows.length()).mapNotNull { index ->
        val row = rows.optJSONObject(index) ?: return@mapNotNull null
        val game = row.optJSONObject("game") ?: return@mapNotNull null
        val canonical = runCatching { gameUrl(game.optString("url")) }.getOrNull() ?: return@mapNotNull null
        val itchId = game.optLong("id")
        val title = game.optString("title").trim()
        if (itchId <= 0 || title.isEmpty()) return@mapNotNull null
        val image = game.optString("coverUrl")
            .ifBlank { game.optString("cover_url") }
            .ifBlank { game.optString("stillCoverUrl") }
            .ifBlank { game.optString("still_cover_url") }
        val downloadKey = row.optString("id")
        val minPrice = game.optLong("minPrice", game.optLong("min_price", 0))
        val developer = game.optJSONObject("user")?.let {
            it.optString("displayName").ifBlank { it.optString("display_name") }.ifBlank { it.optString("username") }
        }.orEmpty()
        ItchGame(
            id = canonical,
            title = title,
            image = image,
            itchId = itchId.toString(),
            downloadKey = downloadKey,
            owned = downloadKey.isNotBlank(),
            free = minPrice == 0L,
            description = game.optString("shortText").ifBlank { game.optString("short_text") },
            developer = developer,
        )
    }

    fun ownedRows(body: JSONObject): JSONArray {
        val source = body.optJSONObject("data") ?: body
        for (envelope in listOf(body, source)) {
            check(!envelope.has("error") && (envelope.optJSONArray("errors")?.length() ?: 0) == 0) {
                "itch.io rejected the library request. Check your API key."
            }
        }
        val names = listOf("owned_keys", "ownedKeys")
        for (name in names) source.optJSONArray(name)?.let { return it }
        for (name in names) {
            if (!source.has(name) || source.isNull(name)) continue
            val keyed = source.optJSONObject(name) ?: error("itch.io returned invalid download keys. Please retry.")
            if (keyed.length() == 0) return JSONArray()
            val keys = keyed.keys().asSequence().toList()
            check(keys.all { key -> key.toLongOrNull() != null && keyed.optJSONObject(key)?.optJSONObject("game") != null }) {
                "itch.io returned invalid download keys. Please retry."
            }
            return JSONArray().apply { keys.sortedBy { it.toLong() }.forEach { put(keyed.getJSONObject(it)) } }
        }
        return JSONArray()
    }

    fun library(session: ItchSession): List<ItchGame> {
        val all = linkedMapOf<String, ItchGame>()
        val pages = mutableSetOf<String>()
        var received = 0L
        for (page in 1..10_000) {
            val body = checkResponse(session.apiGet("$BASE/profile/owned-keys?page=$page&per_page=500"))
            val rows = ownedRows(body)
            if (rows.length() == 0) return all.values.toList()
            check(pages.add(rows.toString())) { "itch.io repeated a library page" }
            received += rows.length()
            parseGames(rows).forEach { all[it.id] = it }
            val total = body.optLong("total", -1)
            if (total >= 0 && received >= total) return all.values.toList()
        }
        error("itch.io library pagination did not finish")
    }

    fun search(session: ItchSession, query: String, page: Int = 1): List<ItchGame> {
        val encoded = Uri.encode(query)
        val result = checkResponse(session.apiGet("$BASE/search/games?query=$encoded&page=$page"))
        val rows = result.optJSONArray("games") ?: JSONArray()
        val wrapped = JSONArray().apply {
            for (i in 0 until rows.length()) put(JSONObject().put("game", rows.getJSONObject(i)))
        }
        return parseGames(wrapped)
    }

    /** Extracts the numeric itch.io game id from a game's store page HTML `<meta name="itch:path" content="games/12345">`. */
    fun pageId(html: String): String? {
        val match = Regex("""<meta\b[^>]*\bname\s*=\s*["']itch:path["'][^>]*\bcontent\s*=\s*["']games/(\d+)["']""", RegexOption.IGNORE_CASE)
            .find(html)
            ?: Regex("""<meta\b[^>]*\bcontent\s*=\s*["']games/(\d+)["'][^>]*\bname\s*=\s*["']itch:path["']""", RegexOption.IGNORE_CASE)
                .find(html)
        return match?.groupValues?.get(1)
    }

    fun resolve(session: ItchSession, game: ItchGame): ItchGame {
        if (game.itchId.toLongOrNull()?.let { it > 0 } == true) return game
        for (page in 1..2) {
            val rows = runCatching { search(session, game.title, page) }.getOrDefault(emptyList())
            rows.find { it.id == game.id }?.let { found ->
                return game.copy(itchId = found.itchId)
            }
            if (rows.isEmpty()) break
        }
        val html = session.pageGet(gameUrl(game.id))
        val id = pageId(html) ?: error("itch.io did not identify this game. Open its store page or try again.")
        return game.copy(itchId = id)
    }

    private fun keyQuery(game: ItchGame): String =
        game.downloadKey.takeIf { it.toLongOrNull()?.let { n -> n > 0 } == true }
            ?.let { "?download_key_id=$it" }
            .orEmpty()

    fun uploads(session: ItchSession, game: ItchGame, all: Boolean = false): List<ItchUpload> {
        val resolved = resolve(session, game)
        val id = resolved.itchId
        require(id.toLongOrNull()?.let { it > 0 } == true) { "Refresh your itch.io library to load this game" }
        val body = checkResponse(session.apiGet("$BASE/games/$id/uploads${keyQuery(resolved)}"))
        return parseUploads(body.optJSONArray("uploads") ?: JSONArray(), all)
    }

    fun parseUploads(rows: JSONArray, all: Boolean = false): List<ItchUpload> = (0 until rows.length()).mapNotNull { i ->
        val file = rows.optJSONObject(i) ?: return@mapNotNull null
        if (file.optString("storage") == "external") return@mapNotNull null
        val platforms = file.optJSONObject("platforms")
        val traits = file.optJSONArray("traits")?.let { list -> (0 until list.length()).map { list.optString(it) } }.orEmpty()
        val windows = platforms?.optBoolean("windows") == true || "p_windows" in traits
        val other = listOf("linux", "osx", "android").any { platforms?.optBoolean(it) == true || "p_$it" in traits }
        val filename = file.optString("filename")
        val supported = (windows || !other) && SUPPORTED_EXTENSIONS.any { filename.endsWith(it, ignoreCase = true) }
        if (!supported && !all) return@mapNotNull null
        val id = file.optString("id").takeIf { it.toLongOrNull()?.let { n -> n > 0 } == true } ?: return@mapNotNull null
        // Files tagged for Windows go first: the first supported one is what gets installed by default.
        windows to ItchUpload(id, filename.ifBlank { "download-$id" }, file.optLong("size", file.optLong("size_bytes", 0L)), supported)
    }.sortedByDescending { it.first }.map { it.second }

    fun downloadUrl(game: ItchGame, upload: ItchUpload): String =
        "$BASE/uploads/${upload.id}/download${keyQuery(game)}"
}
