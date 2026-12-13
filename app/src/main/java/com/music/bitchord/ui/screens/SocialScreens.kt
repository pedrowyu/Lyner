package com.music.bitchord.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.R
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.profile.ProfileClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

@Composable
private fun PageTitle(text: String) {
    Text(
        text, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 20.dp),
    )
}

@Composable
private fun Faint(text: String) {
    Text(text, color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(horizontal = 20.dp))
}

/** "3 min", "2 h", "5 d" since [at] (unix seconds). */
private fun ago(at: Long): String {
    val s = (System.currentTimeMillis() / 1000 - at).coerceAtLeast(0)
    return when {
        s < 3600 -> "${(s / 60).coerceAtLeast(1)} min"
        s < 86_400 -> "${s / 3600} h"
        else -> "${s / 86_400} d"
    }
}

/**
 * Who you follow, each with what they are listening to now (or last
 * listened to): tap the song to play it, the person to open their profile.
 */
@Composable
internal fun FriendsPage(onOpenProfile: (String) -> Unit, onPlay: (List<Song>, Int) -> Unit, onMessages: () -> Unit) {
    val context = LocalContext.current
    var friends by remember { mutableStateOf<JSONArray?>(null) }
    var sharing by remember { mutableStateOf(NowPlayingReport.enabled(context)) }
    LaunchedEffect(Unit) {
        while (true) {
            friends = runCatching { ProfileClient.friends(context) }.getOrElse { friends ?: JSONArray() }
            delay(30_000)
        }
    }
    Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { PageTitle(stringResource(R.string.friends_title)) }
        IconButton(onClick = onMessages) {
            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = stringResource(R.string.messages_title), tint = SoulsLavender)
        }
    }
    Row(
        Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(SoulsSurface)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.friends_share_listening), color = Color.White, modifier = Modifier.weight(1f))
        Switch(
            checked = sharing,
            onCheckedChange = { sharing = it; NowPlayingReport.setEnabled(context, it) },
            colors = SwitchDefaults.colors(checkedTrackColor = SoulsViolet),
        )
    }
    val list = friends ?: return
    if (list.length() == 0) Faint(stringResource(R.string.friends_empty))
    for (i in 0 until list.length()) {
        val f = list.getJSONObject(i)
        val handle = f.optString("handle")
        val song = ProfileClient.songOf(f.optJSONObject("track"))
        val live = f.optBoolean("live")
        Row(
            Modifier.fillMaxWidth().clickable { onOpenProfile(handle) }.padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box {
                MemberFaces(listOf(f.optString("avatar") to f.optString("name").ifBlank { handle }), size = 52.dp)
                if (live) Box(
                    Modifier.align(Alignment.BottomEnd).size(16.dp).clip(CircleShape).background(SoulsInk).padding(2.dp)
                        .clip(CircleShape).background(Color(0xFF34D399)),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(f.optString("name").ifBlank { "@$handle" }, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (song != null) {
                    Row(
                        Modifier.clip(RoundedCornerShape(8.dp)).clickable { onPlay(listOf(song), 0) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            if (live) Icons.Rounded.Equalizer else Icons.Rounded.MusicNote, contentDescription = null,
                            tint = if (live) Color(0xFF34D399) else SoulsLavender, modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.size(4.dp))
                        Text(
                            song.title + (song.artist.takeIf { it.isNotBlank() }?.let { " • $it" } ?: ""),
                            color = SoulsLavender, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        if (live) stringResource(R.string.friends_listening_now) else ago(f.optLong("at")),
                        color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp,
                    )
                } else {
                    Text("@$handle", color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp)
                }
            }
            if (song != null) SoulsArtwork(song.thumbnailUrl.orEmpty(), Modifier.size(48.dp), corner = 6.dp)
        }
    }
}

/** Conversations, newest first, and a way to start one with a friend. */
@Composable
internal fun MessagesPage(onOpenChat: (String) -> Unit) {
    val context = LocalContext.current
    var chats by remember { mutableStateOf<JSONArray?>(null) }
    var picking by remember { mutableStateOf(false) }
    var friends by remember { mutableStateOf(JSONArray()) }
    LaunchedEffect(Unit) {
        while (true) {
            chats = runCatching { ProfileClient.chats(context) }.getOrElse { chats ?: JSONArray() }
            delay(15_000)
        }
    }
    LaunchedEffect(picking) {
        if (picking) friends = runCatching { ProfileClient.friends(context) }.getOrDefault(JSONArray())
    }
    Row(Modifier.padding(end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { PageTitle(stringResource(R.string.messages_title)) }
        IconButton(onClick = { picking = !picking }) {
            Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.messages_new), tint = SoulsLavender)
        }
    }
    if (picking) {
        Text(stringResource(R.string.messages_new), color = SoulsLavender, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp))
        if (friends.length() == 0) Faint(stringResource(R.string.friends_empty))
        for (i in 0 until friends.length()) {
            val f = friends.getJSONObject(i)
            val handle = f.optString("handle")
            PersonRow(f.optString("avatar"), f.optString("name"), handle, "@$handle") { picking = false; onOpenChat(handle) }
        }
        Spacer(Modifier.size(8.dp))
    }
    val list = chats ?: return
    if (list.length() == 0 && !picking) Faint(stringResource(R.string.messages_empty))
    for (i in 0 until list.length()) {
        val c = list.getJSONObject(i)
        val who = c.getJSONObject("with")
        val handle = who.optString("handle")
        val last = c.optJSONObject("last")
        val preview = when {
            last == null -> ""
            last.optString("text").isNotBlank() -> last.optString("text")
            last.optJSONObject("song") != null -> "♪ " + last.getJSONObject("song").optString("title")
            last.optJSONObject("playlist") != null -> "≡ " + last.getJSONObject("playlist").optString("title")
            else -> ""
        }.let { if (last?.optBoolean("mine") == true) stringResource(R.string.messages_you, it) else it }
        PersonRow(
            who.optString("avatar"), who.optString("name"), handle, preview,
            badge = c.optInt("unread").takeIf { it > 0 },
        ) { onOpenChat(handle) }
    }
}

@Composable
private fun PersonRow(avatar: String, name: String, handle: String, line: String, badge: Int? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        MemberFaces(listOf(avatar to name.ifBlank { handle }), size = 50.dp)
        Column(Modifier.weight(1f)) {
            Text(name.ifBlank { "@$handle" }, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, color = Color.White.copy(alpha = if (badge != null) 0.9f else 0.6f), fontSize = 14.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (badge != null) {
            Box(Modifier.clip(CircleShape).background(SoulsViolet).padding(horizontal = 8.dp, vertical = 2.dp)) {
                Text(badge.toString(), color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        } else {
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = SoulsLavender)
        }
    }
}

/**
 * One conversation, on its own screen: the person at the top, bubbles in
 * between (songs and playlists as cards that play or open), and the box to
 * write in held just above the player. "+" finds any song to send; the list
 * icon sends one of your public playlists.
 */
@Composable
internal fun ChatPage(
    handle: String,
    contentPadding: androidx.compose.foundation.layout.PaddingValues,
    onPlay: (List<Song>, Int) -> Unit,
    onOpenPlaylist: (String, String) -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var messages by remember(handle) { mutableStateOf(listOf<JSONObject>()) }
    var who by remember(handle) { mutableStateOf<JSONObject?>(null) }
    var canSend by remember(handle) { mutableStateOf(true) }
    var draft by remember(handle) { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var pickPlaylist by remember { mutableStateOf(false) }
    var myPlaylists by remember { mutableStateOf(JSONArray()) }
    var sending by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val current by NowPlayingReport.current.collectAsState()
    val me by ProfileClient.active.collectAsState()
    val list = androidx.compose.foundation.lazy.rememberLazyListState()

    LaunchedEffect(handle) {
        while (true) {
            // The whole recent thread each time, so a message deleted on
            // either phone goes from both.
            runCatching { ProfileClient.thread(context, handle, 0) }.getOrNull()?.let { t ->
                who = t.optJSONObject("with")
                canSend = t.optBoolean("can_send", true)
                val all = t.optJSONArray("messages") ?: JSONArray()
                val next = (0 until all.length()).map { all.getJSONObject(it) }
                if (next.map { it.optLong("id") } != messages.map { it.optLong("id") }) messages = next
            }
            delay(4_000)
        }
    }
    var deleting by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) list.animateScrollToItem(messages.lastIndex) }
    LaunchedEffect(pickPlaylist) {
        if (pickPlaylist) myPlaylists = runCatching { ProfileClient.me(context).optJSONArray("playlists") }.getOrNull() ?: JSONArray()
    }

    fun send(text: String, song: Song? = null, playlist: JSONObject? = null) {
        scope.launch {
            sending = true; failed = false
            try {
                val m = ProfileClient.send(context, handle, text, song, playlist)
                if (messages.none { it.optLong("id") == m.optLong("id") }) messages = messages + m
                if (song == null && playlist == null) draft = ""
            } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = true } finally { sending = false }
        }
    }

    // Above the keyboard when it is up, above the player and bar when it isn't.
    val density = androidx.compose.ui.platform.LocalDensity.current
    val ime = with(density) { androidx.compose.foundation.layout.WindowInsets.ime.getBottom(density).toDp() }
    // The page padding leaves room for the bar *and* breathing space under
    // lists; the box sits right on the player, so most of that space goes.
    // The window keeps its size with the keyboard up (adjustResize under
    // edge-to-edge), so the keyboard's own inset lifts the box onto it; with
    // it down, the box sits on the player.
    Column(
        Modifier.fillMaxSize().background(SoulsInk)
            .padding(top = contentPadding.calculateTopPadding())
            .imePadding()
            .padding(bottom = if (ime > 0.dp) 8.dp else contentPadding.calculateBottomPadding() - 42.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { onOpenProfile(handle) }.padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MemberFaces(listOf(who?.optString("avatar").orEmpty() to (who?.optString("name")?.ifBlank { null } ?: handle)), size = 44.dp)
            Column {
                Text(who?.optString("name")?.ifBlank { null } ?: "@$handle", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                Text("@$handle", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
            }
        }
        androidx.compose.foundation.lazy.LazyColumn(
            state = list,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp, Alignment.Bottom),
        ) {
            items(messages.size, key = { messages[it].optLong("id") }) { i ->
                Bubble(messages[i], onPlay, onOpenPlaylist, onLongPress = { deleting = messages[i] })
            }
        }
        if (!canSend) {
            Faint(stringResource(R.string.messages_cant_send))
            return@Column
        }
        if (failed) Text(stringResource(R.string.group_error), color = SoulsError, modifier = Modifier.padding(horizontal = 20.dp))
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp).fillMaxWidth()
                .clip(RoundedCornerShape(28.dp)).background(SoulsRaised).padding(start = 18.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f).padding(vertical = 14.dp)) {
                if (draft.isEmpty()) Text(stringResource(R.string.messages_hint), color = Color.White.copy(alpha = 0.5f), fontSize = 16.sp)
                androidx.compose.foundation.text.BasicTextField(
                    draft, { draft = it.take(1000) }, maxLines = 4,
                    textStyle = androidx.compose.ui.text.TextStyle(color = Color.White, fontSize = 16.sp),
                    cursorBrush = androidx.compose.ui.graphics.SolidColor(SoulsLavender),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (draft.isNotBlank()) {
                IconButton(onClick = { send(draft.trim()) }, enabled = !sending) {
                    Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = stringResource(R.string.messages_send), tint = SoulsLavender)
                }
            } else {
                IconButton(onClick = { searching = true }) {
                    Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.messages_attach), tint = Color.White)
                }
                Box {
                    IconButton(onClick = { pickPlaylist = true }) {
                        Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = stringResource(R.string.messages_share_playlist), tint = Color.White)
                    }
                    DropdownMenu(expanded = pickPlaylist, onDismissRequest = { pickPlaylist = false }) {
                        val owner = me?.handle
                        if (owner != null) for (i in 0 until myPlaylists.length()) {
                            val p = myPlaylists.getJSONObject(i)
                            DropdownMenuItem(
                                text = { Text(p.optString("title"), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                onClick = {
                                    pickPlaylist = false
                                    send(
                                        "", playlist = JSONObject().put("owner", owner).put("id", p.optString("id"))
                                            .put("title", p.optString("title")).put("cover", p.optString("cover").takeIf { it.startsWith("https://") } ?: ""),
                                    )
                                },
                            )
                        }
                        if (myPlaylists.length() == 0) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.messages_nothing_to_share)) }, onClick = { pickPlaylist = false })
                        }
                    }
                }
            }
        }
    }
    deleting?.let { m ->
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.messages_delete_title)) },
            text = { Text(stringResource(R.string.messages_delete_body)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    deleting = null
                    scope.launch {
                        runCatching { ProfileClient.deleteMessage(context, handle, m.optLong("id")) }
                            .onSuccess { messages = messages.filter { it.optLong("id") != m.optLong("id") } }
                            .onFailure { failed = true }
                    }
                }) { Text(stringResource(R.string.messages_delete), color = SoulsError) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.souls_cancel)) }
            },
        )
    }
    if (searching) {
        SongSearchSheet(
            actionLabel = stringResource(R.string.messages_send),
            onPick = { song -> send("", song = song) },
            onPreview = { onPlay(listOf(it), 0) },
            suggestions = listOfNotNull(current),
            onDismiss = { searching = false },
        )
    }
}

@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun Bubble(
    m: JSONObject,
    onPlay: (List<Song>, Int) -> Unit,
    onOpenPlaylist: (String, String) -> Unit,
    onLongPress: () -> Unit,
) {
    val mine = m.optBoolean("mine")
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(
            Modifier.widthIn(max = 290.dp).clip(RoundedCornerShape(18.dp))
                // Hold a message of your own to delete it for both of you.
                .then(if (mine) Modifier.combinedClickable(onClick = {}, onLongClick = onLongPress) else Modifier)
                .background(if (mine) SoulsViolet else SoulsRaised).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            ProfileClient.songOf(m.optJSONObject("song"))?.let { song ->
                Row(
                    Modifier.clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.25f))
                        .clickable { onPlay(listOf(song), 0) }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SoulsArtwork(song.thumbnailUrl.orEmpty(), Modifier.size(48.dp), corner = 6.dp)
                    Column(Modifier.widthIn(max = 190.dp)) {
                        Text(song.title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(song.artist, color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            m.optJSONObject("playlist")?.let { p ->
                Row(
                    Modifier.clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.25f))
                        .clickable { onOpenPlaylist(p.optString("owner"), p.optString("id")) }.padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SoulsArtwork(p.optString("cover"), Modifier.size(48.dp), corner = 6.dp)
                    Column(Modifier.widthIn(max = 190.dp)) {
                        Text(p.optString("title"), color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("@" + p.optString("owner"), color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp)
                    }
                }
            }
            m.optString("text").takeIf { it.isNotBlank() }?.let { Text(it, color = Color.White, fontSize = 16.sp) }
        }
    }
}

/** Follows, playlist follows and invitations, newest first. Opening it marks them read. */
@Composable
internal fun NotificationsPage(
    onOpenProfile: (String) -> Unit,
    onOpenPlaylist: (String, String) -> Unit,
    onMessages: () -> Unit,
) {
    val context = LocalContext.current
    var data by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(Unit) {
        data = runCatching { ProfileClient.notifications(context) }.getOrElse { JSONObject() }
        runCatching { ProfileClient.markNotificationsRead(context) }
    }
    PageTitle(stringResource(R.string.notifications_title))
    val d = data ?: return
    val unreadMessages = d.optInt("unread_messages")
    if (unreadMessages > 0) {
        PersonRow("", "✉", "", stringResource(R.string.notifications_unread_messages, unreadMessages), badge = unreadMessages, onClick = onMessages)
    }
    val list = d.optJSONArray("notifications") ?: JSONArray()
    if (list.length() == 0 && unreadMessages == 0) Faint(stringResource(R.string.notifications_empty))
    for (i in 0 until list.length()) {
        val n = list.getJSONObject(i)
        val actor = n.optJSONObject("actor") ?: continue
        val handle = actor.optString("handle")
        val name = actor.optString("name").ifBlank { "@$handle" }
        val extra = n.optJSONObject("data") ?: JSONObject()
        val line = when (n.optString("kind")) {
            "follow" -> stringResource(R.string.notif_follow, name)
            "playlist_follow" -> stringResource(R.string.notif_playlist_follow, name, extra.optString("title"))
            "souls_invite" -> stringResource(R.string.notif_souls_invite, name)
            "group_invite" -> stringResource(R.string.notif_group_invite, name, extra.optString("title"))
            else -> continue
        }
        val link = extra.optString("link")
        Row(
            Modifier.fillMaxWidth()
                .background(if (!n.optBoolean("read")) SoulsViolet.copy(alpha = 0.12f) else Color.Transparent)
                .clickable {
                    onOpenProfile(handle)
                }
                .padding(horizontal = 20.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MemberFaces(listOf(actor.optString("avatar") to name), size = 46.dp)
            Column(Modifier.weight(1f)) {
                Text(line, color = Color.White, fontSize = 15.sp)
                Text(ago(n.optLong("at")), color = Color.White.copy(alpha = 0.5f), fontSize = 12.sp)
            }
            if (link.isNotBlank()) {
                Button(
                    onClick = { openInvite(link) },
                    colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet), shape = RoundedCornerShape(50),
                ) { Text(stringResource(R.string.notif_accept)) }
            }
        }
    }
}

/** Hands a Souls or collaborative-playlist link to the screen that accepts it. */
private fun openInvite(link: String) {
    com.music.bitchord.data.souls.SoulsLinks.parse(link)?.let {
        com.music.bitchord.data.souls.SoulsLinks.pending.value = it
        return
    }
    com.music.bitchord.data.souls.GroupLinks.parse(link)?.let {
        com.music.bitchord.data.souls.GroupLinks.pending.value = it
    }
}

/**
 * Sends a Souls or collaborative-playlist [link] to someone's notifications by
 * their @. Shown beside the usual share-link button.
 */
@Composable
internal fun InviteByHandle(link: String?, title: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val me by ProfileClient.active.collectAsState()
    if (me?.handle == null || link == null) return
    var handle by remember { mutableStateOf("") }
    var found by remember { mutableStateOf(JSONArray()) }
    var state by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(handle) {
        state = null
        if (handle.trim().removePrefix("@").length < 2) { found = JSONArray(); return@LaunchedEffect }
        delay(300)
        found = runCatching { ProfileClient.search(context, handle.removePrefix("@")) }.getOrDefault(JSONArray())
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedTextField(
            handle, { handle = it.take(21) }, singleLine = true,
            label = { Text(stringResource(R.string.invite_by_handle)) },
            placeholder = { Text(stringResource(R.string.invite_handle_hint)) },
            modifier = Modifier.fillMaxWidth(),
        )
        for (i in 0 until minOf(found.length(), 4)) {
            val p = found.getJSONObject(i)
            val h = p.optString("handle")
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                    scope.launch {
                        state = runCatching { ProfileClient.invite(context, h, link, title) }.isSuccess
                        if (state == true) { handle = ""; state = true }
                    }
                }.padding(6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MemberFaces(listOf(p.optString("avatar") to p.optString("name").ifBlank { h }), size = 34.dp)
                Text("@$h", color = Color.White, modifier = Modifier.weight(1f))
                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = stringResource(R.string.messages_send), tint = SoulsLavender)
            }
        }
        when (state) {
            true -> Text(stringResource(R.string.invite_sent), color = Color(0xFF34D399))
            false -> Text(stringResource(R.string.group_error), color = SoulsError)
            null -> Unit
        }
    }
}

/** Playlists from other profiles that you follow. */
@Composable
internal fun FollowedPlaylists(onOpenPlaylist: (String, String) -> Unit) {
    val context = LocalContext.current
    var lists by remember { mutableStateOf(JSONArray()) }
    LaunchedEffect(Unit) { lists = runCatching { ProfileClient.followedPlaylists(context) }.getOrDefault(JSONArray()) }
    if (lists.length() == 0) return
    Text(
        stringResource(R.string.followed_playlists), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
    )
    for (i in 0 until lists.length()) {
        val p = lists.getJSONObject(i)
        val owner = p.optJSONObject("owner")?.optString("handle").orEmpty()
        Row(
            Modifier.fillMaxWidth().clickable { onOpenPlaylist(owner, p.optString("id")) }.padding(horizontal = 20.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            SoulsArtwork(p.optString("cover"), Modifier.size(56.dp), corner = 8.dp)
            Column(Modifier.weight(1f)) {
                Text(p.optString("title"), color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("@$owner", color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp)
            }
        }
    }
}

/**
 * Tells the profile server what is playing, so friends see it, and keeps the
 * song for the chat's "send what's playing". On by default; Friends has the switch.
 */
internal object NowPlayingReport {
    val current = kotlinx.coroutines.flow.MutableStateFlow<Song?>(null)
    val playing = kotlinx.coroutines.flow.MutableStateFlow(false)
    private fun prefs(context: android.content.Context) =
        context.getSharedPreferences("lyner_now_playing", android.content.Context.MODE_PRIVATE)
    fun enabled(context: android.content.Context) = prefs(context).getBoolean("share", true)
    fun setEnabled(context: android.content.Context, on: Boolean) {
        prefs(context).edit().putBoolean("share", on).apply()
        if (!on) kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch { runCatching { ProfileClient.nowPlaying(context.applicationContext, null) } }
    }
}

/** Reports [song] while it plays: when it changes, and every few minutes so it stays "now". */
@Composable
fun LynerNowPlayingReporter(song: Song?, playing: Boolean) {
    val context = LocalContext.current
    val active by ProfileClient.active.collectAsState()
    LaunchedEffect(song?.videoId) { NowPlayingReport.current.value = song }
    LaunchedEffect(playing) { NowPlayingReport.playing.value = playing }
    LaunchedEffect(song?.videoId, playing, active?.handle) {
        if (song == null || !playing || active?.handle == null || !NowPlayingReport.enabled(context)) return@LaunchedEffect
        delay(3_000) // a skip through several songs reports only the one kept
        while (true) {
            runCatching { ProfileClient.nowPlaying(context, song) }
            delay(5 * 60_000)
        }
    }
}

/** Search's People filter: Lyner profiles by @ or name; a tap opens the profile. */
@Composable
internal fun PeopleSearchResults(query: String) {
    val context = LocalContext.current
    var found by remember { mutableStateOf<JSONArray?>(null) }
    LaunchedEffect(query) {
        found = null
        found = if (query.removePrefix("@").length < 2) JSONArray()
        else runCatching { ProfileClient.search(context, query.removePrefix("@")) }.getOrDefault(JSONArray())
    }
    val list = found ?: return
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        if (list.length() == 0) {
            Text(
                stringResource(R.string.search_people_none), color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            )
        }
        for (i in 0 until list.length()) {
            val p = list.getJSONObject(i)
            val handle = p.optString("handle")
            Row(
                Modifier.fillMaxWidth().clickable { ProfileClient.openRequest.value = handle }.padding(horizontal = 20.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MemberFaces(listOf(p.optString("avatar") to p.optString("name").ifBlank { handle }), size = 48.dp)
                Column(Modifier.weight(1f)) {
                    Text(
                        p.optString("name").ifBlank { "@$handle" }, style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Text("@$handle", color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                }
            }
        }
    }
}
