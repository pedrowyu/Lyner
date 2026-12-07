package com.music.bitchord.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.R
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.souls.GroupInvite
import com.music.bitchord.data.souls.GroupLinks
import com.music.bitchord.data.souls.GroupMembership
import com.music.bitchord.data.souls.GroupsClient
import com.music.bitchord.data.souls.SoulsClient
import com.music.bitchord.data.souls.SoulsHttpException
import com.music.bitchord.data.souls.SoulsServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Collaborative playlists: one playlist, up to ten people, everyone adds
 * songs, and every song shows the photo of whoever brought it. Drawn like the
 * Souls playlist, on the same server.
 */
@Composable
internal fun GroupScreen(
    contentPadding: PaddingValues,
    initialName: String,
    avatar: String?,
    onPlay: (List<Song>, Int) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val origin = remember { SoulsServer.origin(context) }

    var groups by remember { mutableStateOf(emptyList<GroupMembership>()) }
    var selected by remember { mutableStateOf<GroupMembership?>(null) }
    var view by remember { mutableStateOf<JSONObject?>(null) }
    var draft by remember { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var newTitle by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf(emptyList<Song>()) }
    var coverProblem by remember { mutableStateOf<Int?>(null) }
    var confirmLeave by remember { mutableStateOf(false) }
    val errorText = stringResource(R.string.group_error)

    fun run(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            problem = null
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = errorText
            } finally {
                busy = false
            }
        }
    }

    val revision by GroupsClient.changed.collectAsState()
    LaunchedEffect(revision) { groups = runCatching { GroupsClient.list(context) }.getOrDefault(emptyList()) }

    // Opened from a Library card.
    val requested by GroupsClient.openRequest.collectAsState()
    LaunchedEffect(requested, groups) {
        val wanted = requested ?: return@LaunchedEffect
        groups.firstOrNull { GroupsClient.libraryId(it) == wanted }?.let {
            selected = it; view = null; draft = null
            GroupsClient.openRequest.value = null
        }
    }

    // An invitation link.
    val incoming by GroupLinks.pending.collectAsState()

    LaunchedEffect(selected) {
        val group = selected ?: return@LaunchedEffect
        var current = group
        while (true) {
            if (!busy && draft == null) {
                try {
                    val result = GroupsClient.get(current)
                    if (selected?.id == group.id && draft == null) {
                        view = result
                        current = GroupsClient.remember(context, current, result.optJSONObject("playlist")?.optString("title").orEmpty())
                        com.music.bitchord.data.souls.LibraryCovers.remember(context, GroupsClient.libraryId(current), result.optJSONObject("playlist"))
                        // Keep this listener's photo and name there up to date.
                        val you = result.optInt("you", -1)
                        val me = result.optJSONArray("members")?.optJSONObject(you)
                        val mine = SoulsClient.avatarOf(avatar)
                        if (me != null && mine.isNotEmpty() && me.optString("avatar") != mine) {
                            runCatching { GroupsClient.setMe(current, me.optString("name").ifBlank { initialName }, mine) }
                                .getOrNull()?.let { view = it }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: SoulsHttpException) {
                    if (e.status == 404) {
                        // Gone, or this phone was removed: forget it here too.
                        GroupsClient.leave(context, current)
                        selected = null; view = null
                        return@LaunchedEffect
                    }
                } catch (e: Exception) {
                    if (view == null) problem = errorText
                }
            }
            delay(15_000)
        }
    }

    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val editing = draft
        if (uri != null && editing != null) run {
            coverProblem = null
            val cover = runCatching { withContext(Dispatchers.IO) { readCover(context, uri) } }
                .onFailure { coverProblem = R.string.souls_cover_unreadable }.getOrNull() ?: return@run
            draft = JSONObject(editing.toString()).put("artwork", cover)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF241338), SoulsInk, SoulsInk)))
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = SoulsViolet, trackColor = SoulsRaised)
        problem?.let { Text(it, color = SoulsError) }

        val invite = incoming
        val group = selected
        val current = view
        when {
            invite != null -> JoinCard(
                busy = busy,
                onJoin = {
                    run {
                        val joined = GroupsClient.join(context, invite, initialName, avatar)
                        GroupLinks.pending.value = null
                        selected = joined; view = null; draft = null
                    }
                },
                onCancel = { GroupLinks.pending.value = null },
            )
            group == null -> {
                Text("juntos.", color = SoulsLavender, fontSize = 52.sp, fontWeight = FontWeight.Black)
                Text(stringResource(R.string.group_title), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                Text(stringResource(R.string.group_desc), color = Color.White.copy(alpha = 0.72f), fontSize = 17.sp)
                OutlinedTextField(
                    newTitle, { newTitle = it.take(70) },
                    label = { Text(stringResource(R.string.souls_playlist_name)) },
                    enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth(),
                )
                Button(
                    enabled = !busy && newTitle.isNotBlank() && origin != null,
                    onClick = {
                        val server = origin ?: return@Button
                        run {
                            val made = GroupsClient.create(context, server, newTitle, initialName, avatar)
                            newTitle = ""
                            selected = made; view = null
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet),
                    shape = RoundedCornerShape(50),
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) { Text(stringResource(R.string.group_create), fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                if (groups.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.group_yours), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                    groups.forEach { g ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(24.dp))
                                .background(SoulsSurface)
                                .clickable(enabled = !busy) { selected = g; view = null; draft = null }
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(
                                Modifier.size(52.dp).clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(SoulsViolet, Color(0xFF0EA5E9)))),
                                contentAlignment = Alignment.Center,
                            ) { Text("j.", color = Color.White, fontWeight = FontWeight.Black, fontSize = 20.sp) }
                            Text(
                                g.title.ifBlank { stringResource(R.string.group_title) },
                                color = Color.White, fontSize = 18.sp, modifier = Modifier.weight(1f),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = SoulsLavender)
                        }
                    }
                }
            }
            else -> {
                TextButton(onClick = { selected = null; view = null; draft = null }) {
                    Text("‹ " + stringResource(R.string.group_yours), color = SoulsLavender)
                }
                val playlist = current?.optJSONObject("playlist")
                val editing = draft
                when {
                    current == null || playlist == null -> Text(stringResource(R.string.souls_loading), color = SoulsLavender)
                    editing != null -> PlaylistEditor(
                        editing = editing,
                        busy = busy,
                        coverProblem = coverProblem,
                        searchQuery = searchQuery,
                        searchResults = searchResults,
                        onDraft = { draft = it },
                        onPickCover = { coverPicker.launch("image/*") },
                        onQuery = { searchQuery = it.take(100); searchResults = emptyList() },
                        onSearch = {
                            run {
                                searchResults = YtMusicRepository.search(searchQuery.trim(), SearchFilter.SONGS).getOrThrow()
                                    .mapNotNull { result ->
                                        when (result) {
                                            is SearchResult.Track -> result.song
                                            is SearchResult.TopTrack -> result.song
                                            is SearchResult.Browse -> null
                                        }
                                    }
                                    .filter { Regex("[A-Za-z0-9_-]{11}").matches(it.videoId) }
                                    .distinctBy { it.videoId }
                                    .take(15)
                            }
                        },
                        onSave = {
                            run {
                                try {
                                    view = GroupsClient.edit(group, editing)
                                    draft = null
                                } catch (e: SoulsHttpException) {
                                    if (e.status != 409) throw e
                                    // Someone saved first: their version comes in, and this
                                    // edit is kept on top of it for another press of Save.
                                    val latest = GroupsClient.get(group)
                                    view = latest
                                    latest.optJSONObject("playlist")?.optLong("revision")?.let {
                                        draft = JSONObject(editing.toString()).put("revision", it)
                                    }
                                    problem = context.getString(R.string.souls_conflict_body)
                                }
                            }
                        },
                        onCancel = { draft = null },
                    )
                    else -> GroupPlaylist(
                        view = current,
                        playlist = playlist,
                        busy = busy,
                        onPlay = { index ->
                            val songs = SoulsClient.songs(playlist)
                            if (songs.isNotEmpty()) onPlay(songs, index.coerceIn(0, songs.lastIndex))
                        },
                        onEdit = { draft = JSONObject(playlist.toString()); searchQuery = ""; searchResults = emptyList() },
                        inviteLink = GroupLinks.url(group),
                        onInvite = {
                            val text = context.getString(R.string.group_invite_text, GroupLinks.url(group))
                            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                            context.startActivity(Intent.createChooser(send, null))
                        },
                    )
                }
                TextButton(enabled = !busy, onClick = { confirmLeave = true }) {
                    Text(stringResource(R.string.group_leave), color = SoulsError)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    if (confirmLeave) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmLeave = false },
        title = { Text(stringResource(R.string.group_leave)) },
        text = { Text(stringResource(R.string.group_leave_body)) },
        confirmButton = {
            TextButton(onClick = {
                confirmLeave = false
                selected?.let { g -> run { GroupsClient.leave(context, g); selected = null; view = null; draft = null } }
            }) { Text(stringResource(R.string.group_leave), color = SoulsError) }
        },
        dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.souls_cancel)) } },
    )
}

@Composable
private fun JoinCard(busy: Boolean, onJoin: () -> Unit, onCancel: () -> Unit) {
    Text("juntos.", color = SoulsLavender, fontSize = 52.sp, fontWeight = FontWeight.Black)
    Text(stringResource(R.string.group_join_prompt), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
    Text(stringResource(R.string.group_desc), color = Color.White.copy(alpha = 0.72f))
    Button(
        enabled = !busy, onClick = onJoin,
        colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet), shape = RoundedCornerShape(50),
        modifier = Modifier.fillMaxWidth().height(56.dp),
    ) { Text(stringResource(R.string.group_join), fontSize = 18.sp, fontWeight = FontWeight.Bold) }
    TextButton(enabled = !busy, onClick = onCancel) { Text(stringResource(R.string.souls_cancel), color = SoulsLavender) }
}

@Composable
private fun GroupPlaylist(
    view: JSONObject,
    playlist: JSONObject,
    busy: Boolean,
    onPlay: (Int) -> Unit,
    onEdit: () -> Unit,
    onInvite: () -> Unit,
    /** The invitation, which is what Copy link gives on the share card. */
    inviteLink: String? = null,
) {
    val tracks = playlist.optJSONArray("tracks") ?: JSONArray()
    val rows = (0 until tracks.length()).map { tracks.getJSONObject(it) }
    val songs = SoulsClient.songs(playlist)
    val members = view.optJSONArray("members") ?: JSONArray()
    fun face(i: Int): Pair<String, String> {
        val m = members.optJSONObject(i)
        return SoulsClient.safeArtwork(m?.optString("avatar")) to m?.optString("name").orEmpty()
    }
    val present = (0 until members.length()).filter { members.optJSONObject(it)?.optBoolean("left") != true }
    val cover = playlist.optString("artwork").ifBlank { rows.firstNotNullOfOrNull { r -> r.optString("artwork").takeIf { it.isNotBlank() } }.orEmpty() }

    Box(Modifier.fullBleed(20.dp).height(264.dp), contentAlignment = Alignment.Center) {
        SoulsArtwork(cover, Modifier.matchParentSize().softEdges().graphicsLayer { alpha = 0.6f }.blur(48.dp), square = true)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Transparent, SoulsInk.copy(alpha = 0.55f), SoulsInk))))
        SoulsArtwork(cover, Modifier.size(236.dp).shadow(24.dp, RoundedCornerShape(10.dp)), corner = 10.dp)
    }
    Text(playlist.optString("title"), color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, lineHeight = 34.sp)
    if (playlist.optString("description").isNotBlank()) Text(playlist.optString("description"), color = SoulsLavender)
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MemberFaces(present.take(5).map(::face), size = 26.dp)
        Text(
            present.map { face(it).second }.filter { it.isNotBlank() }.joinToString(", "),
            color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    Text(
        stringResource(R.string.group_title) + " • " + pluralStringResource(R.plurals.souls_song_count, songs.size, songs.size),
        color = SoulsLavender, fontSize = 14.sp,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        OutlinedButton(onClick = onInvite, shape = RoundedCornerShape(50)) {
            Icon(Icons.Rounded.PersonAdd, contentDescription = null, tint = SoulsLavender, modifier = Modifier.size(18.dp))
            Spacer(Modifier.size(6.dp))
            Text(stringResource(R.string.group_invite), color = SoulsLavender)
        }
        IconButton(enabled = !busy, onClick = onEdit) {
            Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.souls_edit_playlist), tint = SoulsLavender)
        }
        val groupLabel = stringResource(R.string.group_title)
        IconButton(onClick = { sharePlaylistCard(playlist, groupLabel + " • " + present.map { face(it).second }.joinToString(", "), inviteLink) }) {
            Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.share), tint = SoulsLavender)
        }
        Spacer(Modifier.weight(1f))
        IconButton(
            onClick = { onPlay(0) }, enabled = songs.isNotEmpty(),
            modifier = Modifier.size(60.dp).clip(CircleShape).background(SoulsViolet),
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = stringResource(R.string.souls_play), tint = Color.White, modifier = Modifier.size(32.dp))
        }
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = !busy, onClick = onEdit).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(8.dp)).background(SoulsRaised), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Add, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
        }
        Text(stringResource(R.string.souls_add_songs), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
    var index = 0
    rows.forEach { row ->
        val song = songs.getOrNull(index)?.takeIf { it.videoId == row.optString("id") } ?: return@forEach
        val position = index
        index++
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onPlay(position) }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SoulsArtwork(song.thumbnailUrl.orEmpty(), Modifier.size(52.dp), corner = 8.dp)
            Column(Modifier.weight(1f)) {
                Text(song.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(song.artist, color = SoulsLavender, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (row.has("by")) MemberFaces(listOf(face(row.optInt("by"))), size = 24.dp)
        }
    }
}
