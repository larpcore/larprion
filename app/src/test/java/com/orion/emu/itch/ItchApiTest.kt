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
