package com.orion.emu.itch

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ItchApiTest {
    @Test
    fun canonicalizesGameUrlAndRejectsNonGamePages() {
        assertEquals("https://dev.itch.io/my-game", ItchApi.gameUrl("https://Dev.Itch.io/my-game/"))
        assertTrue(runCatching { ItchApi.gameUrl("http://dev.itch.io/my-game") }.isFailure)
        assertTrue(runCatching { ItchApi.gameUrl("https://example.com/my-game") }.isFailure)
        assertTrue(runCatching { ItchApi.gameUrl("https://dev.itch.io/my-game/devlog") }.isFailure)
    }

    @Test
    fun validatesApiKeyFormat() {
        assertTrue(ItchApi.validKey("a".repeat(40)))
        assertFalse(ItchApi.validKey("short"))
        assertFalse(ItchApi.validKey("a".repeat(39) + "!"))
    }

    @Test
    fun parsesOwnedRowsFromArrayOrObjectMap() {
        val row = JSONObject().put("id", 77).put("game", JSONObject().put("id", 10).put("title", "Celeste").put("url", "https://matt.itch.io/celeste"))
        val arrayBody = JSONObject().put("owned_keys", JSONArray().put(row))
        assertEquals(1, ItchApi.ownedRows(arrayBody).length())

        val mapBody = JSONObject().put("ownedKeys", JSONObject().put("77", row))
        val parsed = ItchApi.ownedRows(mapBody)
        assertEquals(1, parsed.length())
        assertEquals(1, ItchApi.parseGames(parsed).size)
    }

    @Test
    fun filtersWindowsSupportedUploads() {
        val rows = JSONArray()
            .put(JSONObject().put("id", 1).put("filename", "game-linux.tar.gz").put("size", 1000).put("platforms", JSONObject().put("linux", true)))
            .put(JSONObject().put("id", 2).put("filename", "game-win.zip").put("size", 2000).put("platforms", JSONObject().put("windows", true)))
            .put(JSONObject().put("id", 3).put("filename", "external.zip").put("size", 3000).put("storage", "external").put("platforms", JSONObject().put("windows", true)))
            .put(JSONObject().put("id", 4).put("filename", "readme.txt").put("size", 50).put("platforms", JSONObject().put("windows", true)))

        val uploads = ItchApi.parseUploads(rows)
        assertEquals(1, uploads.size)
        assertEquals("2", uploads.first().id)
        assertEquals("game-win.zip", uploads.first().name)
    }

    @Test
    fun extractsPageIdFromMetaTag() {
        val html = """<html><head><meta name="itch:path" content="games/123456"></head></html>"""
        assertEquals("123456", ItchApi.pageId(html))
        assertNull(ItchApi.pageId("<html><head></head></html>"))
    }

    @Test
    fun buildsCatalogFeedUrlsAndParsesRss() {
        val url = ItchCatalog.url(ItchBrowseQuery(sort = "newest", price = "price-free", tag = "Pixel Art"), page = 2)
        assertEquals("https://itch.io/games/newest/price-free/platform-windows/tag-pixel-art.xml?page=2", url)

        val rss = """
            <rss><channel>
              <item>
                <title>Test Game [Free]</title>
                <plainTitle>Test Game</plainTitle>
                <link>https://creator.itch.io/test-game</link>
                <price>$0.00</price>
                <imageurl>https://img.itch.zone/cover.png</imageurl>
              </item>
            </channel></rss>
        """.trimIndent()
        val games = ItchCatalog.parseRss(rss)
        assertEquals(1, games.size)
        assertEquals("Test Game", games.first().title)
        assertTrue(games.first().free)
    }

    @Test
    fun buildsSearchUrlsWithOneFacet() {
        assertEquals(
            "https://itch.io/search?q=hollow+knight&facets=p.windows",
            ItchCatalog.searchUrl(ItchBrowseQuery(search = "hollow knight"))
        )
        assertEquals(
            "https://itch.io/search?q=quest&facets=tg.rpg",
            ItchCatalog.searchUrl(ItchBrowseQuery(search = "quest", genre = "role-playing"))
        )
        assertEquals(
            "https://itch.io/search?q=celeste&facets=m.free",
            ItchCatalog.searchUrl(ItchBrowseQuery(search = "celeste", price = "price-free"))
        )
        assertEquals(
            "https://itch.io/search?q=celeste&facets=tg.pixel-art",
            ItchCatalog.searchUrl(ItchBrowseQuery(search = "celeste", tag = "Pixel Art", price = "price-free"))
        )
        assertEquals(
            "https://itch.io/search?q=celeste&facets=p.windows",
            ItchCatalog.searchUrl(ItchBrowseQuery(search = "celeste", tag = "Pixel Art"), windowsOnly = true)
        )
    }

    @Test
    fun parsesWebSearchHtmlCells() {
        val html = """
            <html><body>
            <span class="stats_line">1000+ projects match</span>
            <div dir="auto" data-game_id="216996" class="game_cell has_cover lazy_images"><div class="game_thumb"><a href="https://maddymakesgamesinc.itch.io/celeste" class="thumb_link game_link"><img width="315" data-lazy_src="https://img.itch.zone/cover.png" class="lazy_loaded"/></a></div><div class="game_cell_data"><div class="game_title"><a data-label="game:216996:title" class="title game_link" href="https://maddymakesgamesinc.itch.io/celeste">Celeste &amp; Friends</a></div><div class="game_text" title="Climb the mountain">Climb the mountain</div><div class="game_author"><a href="https://maddymakesgamesinc.itch.io">Maddy Makes Games</a></div></div></div>
            <div class="game_cell" data-game_id="42"><div class="game_thumb"><a class="thumb_link game_link" href="https://dev.itch.io/loli-dream"><img src="https://img.itch.zone/bad.png"/></a></div><div class="game_cell_data"><div class="game_title"><a href="https://dev.itch.io/loli-dream">Loli Dream</a></div><div class="game_text">Nope</div><div class="game_author"><a href="https://dev.itch.io">Dev</a></div></div></div>
            </body></html>
        """.trimIndent()

        val games = ItchCatalog.parseSearchHtml(html)
        assertEquals(1, games.size)
        val game = games.first()
        assertEquals("https://maddymakesgamesinc.itch.io/celeste", game.id)
        assertEquals("216996", game.itchId)
        assertEquals("Celeste & Friends", game.title)
        assertEquals("https://img.itch.zone/cover.png", game.image)
        assertEquals("Climb the mountain", game.description)
        assertEquals("Maddy Makes Games", game.developer)
    }

    @Test
    fun blocksZipSlipAndPicksMainExecutable() {
        val root = Files.createTempDirectory("itch-test").toFile()
        try {
            assertTrue(runCatching { ItchInstaller.safePath(root, "../evil.exe") }.isFailure)
            val sub = File(root, "bin").apply { mkdirs() }
            val launcher = File(sub, "Launcher.exe").apply { writeBytes(ByteArray(1024)) }
            val gameExe = File(root, "MyGame.exe").apply { writeBytes(ByteArray(4096)) }
            val picked = ItchInstaller.pickDefaultExecutable(root, listOf(launcher, gameExe), "My Game")
            assertEquals(gameExe, picked)
        } finally {
            root.deleteRecursively()
        }
    }
}
