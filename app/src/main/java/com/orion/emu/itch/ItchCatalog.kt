package com.orion.emu.itch

import android.content.Context
import android.text.Html
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import org.w3c.dom.Element
import org.xml.sax.InputSource
import java.io.File
import java.io.StringReader
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.xml.parsers.DocumentBuilderFactory

data class ItchBrowseQuery(
    val search: String = "",
    val sort: String = "popular",
    val price: String = "any",
    val tag: String = "",
    val feedOnly: Boolean = false,
    val genre: String = "",
) {
    val featured: Boolean get() = !feedOnly && search.isBlank() && sort == "popular" && price == "any" && tag.isBlank() && genre.isBlank()
}

data class ItchCatalogSnapshot(
    val query: ItchBrowseQuery = ItchBrowseQuery(),
    val sections: Map<String, List<ItchGame>> = emptyMap(),
    val games: List<ItchGame> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String = "",
    val page: Int = 0,
    val more: Boolean = true,
)

/**
 * Browses itch.io's public Windows game feeds (RSS XML) and authenticated search API.
 */
object ItchCatalog {
    val state = MutableStateFlow(ItchCatalogSnapshot())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private val generation = AtomicInteger()
    private val known = ConcurrentHashMap<String, ItchGame>()
    private const val FRESH = 3 * 3600_000L
    private val memory = ConcurrentHashMap<ItchBrowseQuery, Pair<Long, ItchCatalogSnapshot>>()

    private val barred = Regex("\\b(loli|lolis|lolicon|shota|shotas|shotacon|underage)\\b", RegexOption.IGNORE_CASE)

    /** Nothing that sexualizes children is listed or searchable. */
    fun allowed(text: String): Boolean = !barred.containsMatchIn(text.replace('-', ' '))

    val adultTags = listOf("adult", "nsfw", "erotic", "eroge", "hentai", "porn", "yaoi", "yuri", "futanari", "bdsm", "harem")

    fun adultUnlocked(context: Context): Boolean = ItchAccount(context).adultEnabled()

    val sorts = listOf("popular", "newest", "top-rated", "top-sellers", "new-and-popular")
    val prices = listOf("any", "price-free", "on-sale", "store")
    val genres = listOf(
        "action", "adventure", "card-game", "educational", "fighting", "interactive-fiction",
        "platformer", "puzzle", "racing", "rhythm", "role-playing", "shooter", "simulation",
        "sports", "strategy", "survival", "visual-novel", "other",
    )
    val tags = (
        "2d,3d,anime,arcade,atmospheric,boyfriend,casual,character-customization,comedy,creepy,cute,cyberpunk,dark," +
            "dating-sim,dungeon-crawler,exploration,fantasy,female-protagonist,first-person,fnaf,fps,furry,gay,gore," +
            "gxg,bxb,horror,idle,incremental,indie,isometric,jrpg,kawaii,lgbt,local-multiplayer,low-poly," +
            "male-protagonist,management,medieval,metroidvania,mystery,narrative,open-world,otome,pixel-art," +
            "point-and-click,post-apocalyptic,psx,psychological-horror,relaxing,renpy,retro,roguelike,roguelite," +
            "romance,rpgmaker,sandbox,sci-fi,short,singleplayer,multiplayer,space,stealth,story-rich,survival-horror," +
            "third-person,tower-defense,turn-based,unity,unreal-engine,godot,zombies"
        ).split(",").sorted()

    fun game(id: String): ItchGame? = known[id]

    /** Drops the browse results held in memory; the files are removed by Clear cache. */
    fun forget() = memory.clear()

    fun slug(text: String): String = text.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')

    fun rememberGame(context: Context, game: ItchGame) {
        known[game.id] = game
        val file = File(context.applicationContext.filesDir, "itch-selected/${game.key}.json")
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        part.writeText(game.toJson().toString())
        file.delete()
        part.renameTo(file)
    }

    fun selected(context: Context, id: String): ItchGame? = known[id] ?: runCatching {
        val file = File(context.applicationContext.filesDir, "itch-selected/${sha256(id).take(32)}.json")
        ItchGame.fromJson(JSONObject(file.readText()))?.also {
            require(it.id == id)
            known[id] = it
        }
    }.getOrNull()

    fun url(query: ItchBrowseQuery, page: Int): String {
        require(query.sort in sorts && query.price in prices && page > 0)
        val tag = query.tag.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(80)
        val parts = listOfNotNull(
            query.sort.takeUnless { it == "popular" },
            query.price.takeUnless { it == "any" },
            query.genre.takeIf { it in genres }?.let { "genre-$it" },
            "platform-windows",
            tag.takeIf { it.isNotBlank() }?.let { "tag-$it" },
        )
        return "https://itch.io/games/${parts.joinToString("/")}.xml" + if (page > 1) "?page=$page" else ""
    }

    fun parseRss(xml: String): List<ItchGame> {
        require(!xml.contains("<!DOCTYPE", ignoreCase = true) && !xml.contains("<!ENTITY", ignoreCase = true)) {
            "itch.io returned an unexpected XML document"
        }
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = false
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature(javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { isExpandEntityReferences = false }
        }
        val doc = factory.newDocumentBuilder().parse(InputSource(StringReader(xml)))
        val channels = doc.getElementsByTagName("channel")
        require(channels.length > 0) { "itch.io did not return a game feed" }
        val items = doc.getElementsByTagName("item")
        val out = linkedMapOf<String, ItchGame>()
        for (i in 0 until items.length) {
            val item = items.item(i) as? Element ?: continue
            val link = item.textOf("link")
            val id = runCatching { ItchApi.gameUrl(link) }.getOrNull() ?: continue
            val rawTitle = item.textOf("title")
            val title = item.textOf("plainTitle").ifBlank { rawTitle.substringBefore(" [") }.trim()
            if (title.isBlank() || !allowed(title + " " + item.textOf("description"))) continue
            val price = item.textOf("price")
            val free = price in listOf("$0.00", "0.00", "Free", "free") || "[Free]" in rawTitle
            val descHtml = item.textOf("description")
            val desc = runCatching {
                Html.fromHtml(descHtml, Html.FROM_HTML_MODE_COMPACT).toString().replace("\uFFFC", "").trim()
            }.getOrElse { descHtml.replace(Regex("<[^>]+>"), " ").trim() }.take(2500)
            val image = item.textOf("imageurl")
            val createDate = item.textOf("createDate")
            out[id] = ItchGame(
                id = id,
                title = title,
                image = image,
                free = free,
                price = price,
                description = desc,
                releaseDate = createDate,
            )
        }
        return out.values.toList()
    }

    private fun Element.textOf(tag: String): String {
        val nodes = getElementsByTagName(tag)
        if (nodes.length == 0) return ""
        return nodes.item(0).textContent.orEmpty().trim()
    }

    private fun cacheFile(context: Context, url: String) = File(context.cacheDir, "itch-catalog/${sha256(url)}.json")

    private fun fresh(file: File) = file.isFile && System.currentTimeMillis() - file.lastModified() < FRESH

    private fun read(file: File): List<ItchGame>? = runCatching {
        val rows = JSONArray(file.readText())
        (0 until rows.length()).mapNotNull { ItchGame.fromJson(rows.getJSONObject(it)) }
    }.getOrNull()

    private val featuredFeeds = listOf(
        "newest" to ItchBrowseQuery(sort = "newest"),
        "sale" to ItchBrowseQuery(price = "on-sale"),
        "free" to ItchBrowseQuery(price = "price-free"),
        "popular" to ItchBrowseQuery(),
        "rated" to ItchBrowseQuery(sort = "top-rated"),
        "sellers" to ItchBrowseQuery(sort = "top-sellers"),
    )

    /** What is already on disk, however old, so the page is never blank while it reloads. */
    private fun saved(context: Context, query: ItchBrowseQuery): ItchCatalogSnapshot {
        if (query.featured) {
            val sections = featuredFeeds.mapNotNull { (key, q) -> read(cacheFile(context, url(q, 1)))?.let { key to it } }.toMap()
            sections.values.flatten().forEach { known[it.id] = it }
            return ItchCatalogSnapshot(query = query, sections = sections)
        }
        val games = if (query.search.isBlank()) read(cacheFile(context, url(query, 1))).orEmpty() else emptyList()
        games.forEach { known[it.id] = it }
        return ItchCatalogSnapshot(query = query, games = games, page = if (games.isEmpty()) 0 else 1)
    }

    private fun feed(context: Context, session: ItchSession, query: ItchBrowseQuery, page: Int, force: Boolean): List<ItchGame> {
        val url = url(query, page)
        val file = cacheFile(context, url)
        if (!force && fresh(file)) read(file)?.let { return it }
        val result = parseRss(session.pageGet(url))
        file.parentFile?.mkdirs()
        val part = File(file.path + ".part")
        part.writeText(JSONArray().apply { result.forEach { put(it.toJson()) } }.toString())
        file.delete()
        part.renameTo(file)
        return result
    }

    fun cancel() {
        generation.incrementAndGet()
        job?.cancel()
        job = null
        state.update { it.copy(loading = false) }
    }

    fun open(context: Context, query: ItchBrowseQuery = state.value.query, force: Boolean = false, more: Boolean = false) {
        // a locked 18+ tag is dropped here, so a kept or repeated query cannot bring it back
        @Suppress("NAME_SHADOWING")
        val query = if (query.tag in adultTags && !adultUnlocked(context)) query.copy(tag = "") else query
        if (!force && !more) {
            val kept = memory[query]
            if (kept != null && System.currentTimeMillis() - kept.first < FRESH) {
                cancel()
                state.value = kept.second
                return
            }
        }
        if (more && (state.value.loading || !state.value.more)) return
        cancel()
        val serial = generation.get()
        val app = context.applicationContext
        val next = if (more) state.value.page + 1 else 1
        val old = if (more) state.value.games else emptyList()
        val shown = state.value.takeIf { it.query == query && (it.sections.isNotEmpty() || it.games.isNotEmpty()) }
        state.value = (shown ?: saved(app, query)).copy(loading = true, error = "")
        job = scope.launch {
            try {
                val session = ItchSession(ItchAccount(app))
                var got = 0
                if (query.featured) {
                    val sections = LinkedHashMap(state.value.sections)
                    var failure = ""
                    for ((index, entry) in featuredFeeds.withIndex()) {
                        if (index > 0 && (force || !fresh(cacheFile(app, url(entry.second, 1))))) delay(900)
                        ensureActive()
                        runCatching { feed(app, session, entry.second, 1, force) }.onSuccess { rows ->
                            sections[entry.first] = rows
                            got++
                            rows.forEach { known[it.id] = it }
                        }.onFailure { failure = it.message.orEmpty() }
                        if (generation.get() == serial) {
                            state.update { it.copy(sections = sections.toMap(), error = if (sections.isEmpty()) failure else "") }
                        }
                    }
                } else {
                    val filtered = query.price != "any" || query.genre.isNotBlank() || query.tag.isNotBlank() || query.sort != "popular"
                    var last = next
                    var exhausted = false
                    val rows = if (query.search.isBlank()) {
                        feed(app, session, query, next, force).also { exhausted = it.isEmpty() }
                    } else if (!filtered && (session.canSearch() || slug(query.search) in genres + tags + adultTags)) {
                        val name = slug(query.search)
                        val named = when (name) {
                            in genres -> feed(app, session, ItchBrowseQuery(genre = name), next, force)
                            in tags -> feed(app, session, ItchBrowseQuery(tag = name), next, force)
                            in adultTags -> if (adultUnlocked(app)) feed(app, session, ItchBrowseQuery(tag = name), next, force) else emptyList()
                            else -> emptyList()
                        }
                        val titled = if (session.canSearch()) ItchApi.search(session, query.search, next) else emptyList()
                        (titled.filter { allowed(it.title + " " + it.description) } + named).also { exhausted = it.isEmpty() }
                    } else {
                        // itch.io cannot search inside a filter, so read its pages and match them here
                        val found = mutableListOf<ItchGame>()
                        val words = query.search.lowercase().split(" ").filter { it.isNotBlank() }
                        for (n in next until next + 4) {
                            if (n > next) delay(900)
                            ensureActive()
                            val batch = feed(app, session, query.copy(search = ""), n, force)
                            last = n
                            if (batch.isEmpty()) {
                                exhausted = true
                                break
                            }
                            found += batch.filter { g -> words.all { (g.title + " " + g.description).lowercase().contains(it) } }
                        }
                        found
                    }
                    ensureActive()
                    rows.forEach { known[it.id] = it }
                    val games = (old + rows).distinctBy { it.id }
                    if (generation.get() == serial) {
                        state.update { it.copy(games = games, page = last, more = !exhausted) }
                    }
                }
                if (generation.get() == serial) {
                    state.update { it.copy(loaded = !query.featured || got == featuredFeeds.size, loading = false) }
                    if (state.value.loaded) memory[query] = System.currentTimeMillis() to state.value
                }
            } catch (error: Exception) {
                if (generation.get() == serial && error !is CancellationException) {
                    state.update { it.copy(error = error.message.orEmpty()) }
                }
            } finally {
                if (generation.get() == serial) state.update { it.copy(loading = false) }
            }
        }
    }
}
