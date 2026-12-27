package com.orion.emu.library

import android.content.Context
import com.orion.emu.epic.EpicDownloads
import com.orion.emu.gog.GogDownloads
import com.orion.emu.itch.ItchDownloads
import java.io.File

/** An installed game of GOG or Epic as its store knows it: the store, its key there (product id or app name) and the build that is on the phone. */
data class Managed(val store: String, val key: String, val build: String) {
    /** What the update checks are kept under. */
    val tag get() = "$store:$key"
}

object StoreInstalls {
    private fun inside(program: File?, path: String): Boolean {
        val real = program?.let { runCatching { it.canonicalPath }.getOrNull() } ?: return false
        return runCatching { real.startsWith(File(path).canonicalPath + File.separator) }.getOrDefault(false)
    }

    /** The GOG or Epic install a game's program lies in; null for any other game. */
    fun of(context: Context, game: Game): Managed? = when (game.store) {
        Store.GOG -> GogDownloads.installs(context).value.values.firstOrNull { it.finished && inside(game.program, it.path) }
            ?.let { Managed(Store.GOG, it.product, it.buildId) }
        Store.EPIC -> EpicDownloads.installs(context).value.values.firstOrNull { it.finished && inside(game.program, it.path) }
            ?.let { Managed(Store.EPIC, it.app, it.build) }
        Store.ITCH -> ItchDownloads.installs(context).value.values.firstOrNull { it.finished && inside(game.program, it.path) }
            ?.let { Managed(Store.ITCH, it.key, it.uploadId) }
        else -> null
    }
}

/**
 * A game of GOG or Epic that is set to play offline: Orion makes no contact with the store for it. Epic's game then starts without signing in
 * (see EpicLaunch); for both, the saves are not synced before it starts or after it ends, so nothing waits on a network that is not there.
 */
object StoreOffline {
    private fun prefs(context: Context, store: String) = context.applicationContext.getSharedPreferences(if (store == "epic") "epic" else "gog", Context.MODE_PRIVATE)

    fun get(context: Context, store: String, key: String) = prefs(context, store).getBoolean("offline_$key", false)

    fun set(context: Context, store: String, key: String, value: Boolean) = prefs(context, store).edit().putBoolean("offline_$key", value).apply()
}
