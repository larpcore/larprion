package com.orion.emu.library

/** Which games the library lists. */
enum class LibraryShow(val title: String, val about: String?) {
    ALL("All games", null),
    INSTALLED("Installed", "Games that are on the phone"),
    NOT_INSTALLED("Not installed", "Games your accounts own that are not on the phone yet"),
    STEAM("Steam", null),
    EPIC("Epic Games", null),
    GOG("GOG", null),
    ITCH("itch.io", null),
    LOCAL("Added by me", "Games you added from the phone's own files"),
}

/** How the library orders them. */
enum class LibrarySort(val title: String) {
    NAME("Name"),
    PLAYED("Recently played"),
    ADDED("Recently added"),
    PLAYTIME("Most played"),
    STORE("Store"),
}

/** What the library shows and in which order; pure, so that it can be tested. */
object LibraryView {
    /** The store a game belongs to: 0 Steam, 1 Epic, 2 GOG, 3 itch.io, 4 none (added from the phone). */
    fun storeRank(game: Game): Int = when {
        game.steamApp != null || game.store == Store.STEAM -> 0
        game.store == Store.EPIC -> 1
        game.store == Store.GOG -> 2
        game.store == Store.ITCH -> 3
        else -> 4
    }

    fun matches(game: Game, show: LibraryShow): Boolean = when (show) {
        LibraryShow.ALL -> true
        LibraryShow.INSTALLED -> game.pending == null
        LibraryShow.NOT_INSTALLED -> game.pending != null
        LibraryShow.STEAM -> storeRank(game) == 0
        LibraryShow.EPIC -> storeRank(game) == 1
        LibraryShow.GOG -> storeRank(game) == 2
        LibraryShow.ITCH -> storeRank(game) == 3
        LibraryShow.LOCAL -> storeRank(game) == 4
    }

    /** Tags as typed, separated by commas: trimmed, short, no repeats (case aside), at most [MAX_TAGS]. */
    fun parseTags(text: String): List<String> =
        text.split(',', ';', '\n').map { it.trim().take(MAX_TAG_LENGTH) }.filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }.take(MAX_TAGS)

    /** Every tag any game has, once each, in alphabetical order. */
    fun allTags(games: List<Game>): List<String> =
        games.flatMap { it.info.tags }.distinctBy { it.lowercase() }.sortedWith(String.CASE_INSENSITIVE_ORDER)

    fun hasTag(game: Game, tag: String?): Boolean = tag == null || game.info.tags.any { it.equals(tag, ignoreCase = true) }

    /** Whether a game is in the collection whose games are [members]; null means no collection is chosen. */
    fun inCollection(game: Game, members: Set<String>?): Boolean = members == null || game.id in members

    /** Every game of the library that the tag and the collection both allow; either may be null for "any". */
    fun within(games: List<Game>, tag: String?, members: Set<String>?): List<Game> =
        games.filter { hasTag(it, tag) && inCollection(it, members) }

    const val MAX_TAGS = 12
    const val MAX_TAG_LENGTH = 24

    /**
     * [games] in the player's own arrangement ([order], game ids): games they have placed come first in that
     * order, the rest keep the order they arrived in (the sort is stable).
     */
    fun inOrder(games: List<Game>, order: List<String>): List<Game> {
        val rank = order.withIndex().associate { it.value to it.index }
        return games.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
    }

    fun arrange(games: List<Game>, show: LibraryShow, sort: LibrarySort, installedFirst: Boolean, tag: String? = null, members: Set<String>? = null): List<Game> {
        val name = compareBy<Game, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
        val order: Comparator<Game> = when (sort) {
            LibrarySort.NAME -> name
            LibrarySort.PLAYED -> compareByDescending<Game> { it.info.lastPlayed }.then(name)
            LibrarySort.ADDED -> compareByDescending<Game> { it.info.added }.then(name)
            LibrarySort.PLAYTIME -> compareByDescending<Game> { it.playtimeMs }.then(name)
            LibrarySort.STORE -> compareBy<Game> { storeRank(it) }.then(name)
        }
        val first = if (installedFirst) compareBy<Game> { it.pending != null }.then(order) else order
        return games.filter { matches(it, show) && hasTag(it, tag) && inCollection(it, members) }.sortedWith(first)
    }
}
