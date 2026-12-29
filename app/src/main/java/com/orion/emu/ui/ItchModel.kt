package com.orion.emu.ui

import android.app.Application
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.orion.emu.itch.ItchAccount
import com.orion.emu.itch.ItchGame
import com.orion.emu.itch.ItchLibrary
import com.orion.emu.itch.ItchLogin
import com.orion.emu.itch.ItchLook
import com.orion.emu.itch.ItchLooks
import com.orion.emu.itch.ItchSession
import com.orion.emu.itch.ItchSignedOut
import com.orion.emu.library.Connection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** itch.io: who is signed in, the owned games, and where a sign-in or upload lookup stands. */
class ItchModel(application: Application) : AndroidViewModel(application) {
    private val session = ItchSession(ItchAccount(application))
    private val library = ItchLibrary(application, session)
    private val looks = ItchLooks(application, session)

    var account by mutableStateOf(session.name())
        private set
    var games by mutableStateOf<List<ItchGame>?>(null)
        private set
    var reading by mutableStateOf<String?>(null)
        private set
    var signingIn by mutableStateOf(false)
    var browsing by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)

    var seen by mutableStateOf<Map<String, ItchLook>>(emptyMap())
        private set
    var looking by mutableStateOf<Set<String>>(emptySet())
        private set
    var unanswered by mutableStateOf<Set<String>>(emptySet())
        private set

    private var autoRefreshed = false

    init {
        reload(autoRefresh = true)
        viewModelScope.launch { seen = withContext(Dispatchers.IO) { looks.all() } }
        viewModelScope.launch { ItchLogin.state.collect { browserLogin(it) } }
    }

    private fun browserLogin(step: ItchLogin.State) {
        when (step) {
            ItchLogin.State.Idle -> Unit
            ItchLogin.State.Working -> reading = "Signing in…"
            ItchLogin.State.Done -> {
                ItchLogin.state.value = ItchLogin.State.Idle
                account = session.name()
                signingIn = false
                reading = null
                refresh()
            }
            is ItchLogin.State.Failed -> {
                ItchLogin.state.value = ItchLogin.State.Idle
                reading = null
                message = step.message
            }
        }
    }

    fun look(game: ItchGame) {
        if (game.id in looking || !Connection.possible(getApplication()) || account == null) return
        looking = looking + game.id
        unanswered = unanswered - game.id
        viewModelScope.launch {
            try {
                val got = withContext(Dispatchers.IO) { looks.fetch(game) }
                seen = seen + (game.id to got)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "itch.io details could not be read: ${e.javaClass.simpleName}")
                unanswered = unanswered + game.id
            } finally {
                looking = looking - game.id
            }
        }
    }

    /** Every file itch.io offers for [game], whatever it is for: what Force download picks from. */
    suspend fun allFiles(game: ItchGame) = withContext(Dispatchers.IO) { com.orion.emu.itch.ItchApi.uploads(session, game, all = true) }

    /** Picks up the sign-in and library a restored backup put in place. */
    fun restored() {
        account = session.name()
        games = null
        reload()
    }

    fun reload(autoRefresh: Boolean = false) {
        viewModelScope.launch {
            val list = withContext(Dispatchers.IO) { library.cached() }
            games = list
            val canAuto = autoRefresh && !autoRefreshed && Connection.possible(getApplication())
            if (account != null && reading == null && (list.isEmpty() || canAuto)) {
                autoRefreshed = true
                refresh()
            }
        }
    }

    fun refresh() {
        if (reading != null || account == null) return
        if (!Connection.possible(getApplication())) {
            message = "No internet connection. Your itch.io library is read when you are back."
            return
        }
        reading = "Asking itch.io…"
        viewModelScope.launch {
            try {
                val list = withContext(Dispatchers.IO) { library.refresh() }
                games = list
                com.orion.emu.library.StoreSync.notifyChanged()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e(TAG, "The itch.io library could not be read", e)
                if (e is ItchSignedOut) account = null
                message = e.message ?: "itch.io's library could not be read"
            } finally {
                reading = null
            }
        }
    }

    fun signInWithKey(token: String, onError: (String) -> Unit) {
        if (reading != null) return
        reading = "Signing in…"
        viewModelScope.launch {
            try {
                val (_, name) = withContext(Dispatchers.IO) { session.signIn(token) }
                account = name
                signingIn = false
                reading = null
                refresh()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e(TAG, "itch.io sign-in failed", e)
                reading = null
                onError(e.message ?: "itch.io did not accept this API key.")
            }
        }
    }

    fun signOut() {
        session.signOut()
        library.forget()
        looks.forget()
        account = null
        games = emptyList()
        seen = emptyMap()
        unanswered = emptySet()
        com.orion.emu.library.StoreSync.notifyChanged()
    }

    private companion object {
        const val TAG = "ItchModel"
    }
}
