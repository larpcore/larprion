package com.orion.emu.library

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryViewTest {
    private fun game(
        name: String, store: String? = null, steam: Int? = null, pending: String? = null, played: Long = 0, added: Long = 0, time: Long = 0,
    ) = Game(
        "id-$name", name, File(""), 1, "c", null, LibraryStore.Info(lastPlayed = played, added = added), null, null, null, null, time, steam, store, pending,
    )

    private val all = listOf(
        game("Zeta", steam = 1, played = 50, added = 5, time = 900),
        game("alpha", store = Store.EPIC, pending = "epic:a", added = 9),
        game("Beta", store = Store.GOG, played = 70, added = 2, time = 100),
        game("Gamma", store = Store.ITCH, pending = "itch:https://dev.itch.io/gamma", added = 3),
        game("Mine", added = 7, time = 400),
        game("Omega", store = Store.STEAM, pending = "steam:3", added = 1),
    )

    private fun names(show: LibraryShow = LibraryShow.ALL, sort: LibrarySort = LibrarySort.NAME, first: Boolean = false) =
        LibraryView.arrange(all, show, sort, first).map { it.name }

    @Test fun sortsByName() = assertEquals(listOf("alpha", "Beta", "Gamma", "Mine", "Omega", "Zeta"), names())

    @Test fun installedGamesCanComeFirst() = assertEquals(listOf("Beta", "Mine", "Zeta", "alpha", "Gamma", "Omega"), names(first = true))

    @Test fun recentlyPlayedAndMostPlayed() {
        assertEquals(listOf("Beta", "Zeta"), names(sort = LibrarySort.PLAYED).take(2))
        assertEquals(listOf("Zeta", "Mine", "Beta"), names(sort = LibrarySort.PLAYTIME).take(3))
        assertEquals(listOf("alpha", "Mine", "Zeta"), names(sort = LibrarySort.ADDED).take(3))
    }

    @Test fun storeGroupsSteamEpicGogItchThenTheRest() =
        assertEquals(listOf("Omega", "Zeta", "alpha", "Beta", "Gamma", "Mine"), names(sort = LibrarySort.STORE))

    @Test fun filtersByInstallStateAndStore() {
        assertEquals(listOf("alpha", "Gamma", "Omega"), names(LibraryShow.NOT_INSTALLED))
        assertEquals(listOf("Beta", "Mine", "Zeta"), names(LibraryShow.INSTALLED))
        assertEquals(listOf("Omega", "Zeta"), names(LibraryShow.STEAM))
        assertEquals(listOf("alpha"), names(LibraryShow.EPIC))
        assertEquals(listOf("Beta"), names(LibraryShow.GOG))
        assertEquals(listOf("Gamma"), names(LibraryShow.ITCH))
        assertEquals(listOf("Mine"), names(LibraryShow.LOCAL))
    }

    @Test fun aNotInstalledGameHasAStableIdThatIsAValidOne() {
        val id = Store.pendingId(Store.EPIC, "Some_App-Name")
        assertEquals(id, Store.pendingId(Store.EPIC, "Some_App-Name"))
        assertNotEquals(id, Store.pendingId(Store.GOG, "Some_App-Name"))
        assertTrue(id.all { it.isLetterOrDigit() })
        assertEquals(25, id.length)
    }
}
