package com.orion.emu.ingame

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import com.orion.emu.i18n.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.orion.emu.steam.DockFriends
import com.orion.emu.steam.Friend
import com.orion.emu.steam.FriendAction
import com.orion.emu.steam.FriendsStatus
import com.orion.emu.ui.Amber
import com.orion.emu.ui.GlassButton
import com.orion.emu.ui.Ink
import com.orion.emu.ui.InkSoft
import com.orion.emu.ui.Segmented
import com.orion.emu.ui.SettingsGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Steam friends while a game runs: who is there, and inviting or joining them. */
@Composable
internal fun FriendsPage(friends: DockFriends) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf(FriendsStatus.chosen(context)) }
    var list by remember { mutableStateOf<List<Friend>?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(friends) {
        while (true) {
            list = withContext(Dispatchers.IO) { friends.read() }
            delay(2_000)
        }
    }

    fun ask(action: FriendAction, id: Long, done: () -> Unit = {}) {
        if (busy) return
        busy = true
        said = null
        scope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) {
                    val number = friends.send(action, id)
                    var answer: Int? = null
                    var waited = 0
                    while (answer == null && waited++ < 20) {
                        delay(500)
                        answer = friends.answer(number)
                    }
                    answer
                }
            }.getOrNull()
            if (result == 1) done()
            said = DockFriends.words(action, result)
            busy = false
        }
    }

    val shown = list
    if (status == FriendsStatus.OFF) {
        Note("Friends are off for this game. Choose how you appear under Friends on the game's page; it takes effect from the next start.")
        return
    }
    if (shown == null) {
        Note("Waiting for Steam's friends list…")
        return
    }
    val choices = FriendsStatus.entries.filter { it != FriendsStatus.OFF }
    Segmented(choices.map { it.title }, choices.indexOf(status).coerceAtLeast(0), Modifier.fillMaxWidth()) { picked ->
        val wanted = choices[picked]
        ask(FriendAction.STATUS, wanted.persona.toLong()) {
            status = wanted
            FriendsStatus.choose(context, wanted)
        }
    }
    said?.let { Note(it) }
    if (shown.isEmpty()) {
        Note("No friends to show.")
        return
    }
    SettingsGroup(null) {
        shown.forEach { friend ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val there = friend.state > 0 || friend.playing
                    Text(friend.name.ifEmpty { "…" }, color = if (there) Ink else InkSoft, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(words(friend), color = if (friend.invitedYou || friend.inThisGame) Amber else InkSoft, style = MaterialTheme.typography.bodySmall)
                }
                val action = when {
                    friend.invitedYou -> "Accept" to FriendAction.JOIN
                    friend.joinable -> "Join" to FriendAction.JOIN
                    friend.invitable -> "Invite" to FriendAction.INVITE
                    else -> null
                }
                if (action != null) {
                    Spacer(Modifier.width(8.dp))
                    GlassButton(action.first, enabled = !busy) { ask(action.second, friend.steamId) }
                }
            }
        }
    }
}

private fun words(friend: Friend): String = when {
    friend.invitedYou -> "Invited you to play"
    friend.joinable -> "In this game · can be joined"
    friend.inThisGame -> "In this game"
    friend.playing -> "In another game"
    friend.state == 0 -> "Offline"
    friend.state == 2 -> "Busy"
    friend.state == 3 || friend.state == 4 -> "Away"
    else -> "Online"
}

@Composable
private fun Note(text: String) {
    Text(text, Modifier.padding(horizontal = 6.dp, vertical = 4.dp), color = InkSoft, style = MaterialTheme.typography.bodyMedium)
}
