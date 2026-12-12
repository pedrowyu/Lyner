package com.music.bitchord.ui.screens

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.material.icons.rounded.Edit
import androidx.activity.compose.BackHandler
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Add
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.music.bitchord.R
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.souls.SoulsClient
import com.music.bitchord.data.souls.SoulsHttpException
import com.music.bitchord.data.souls.SoulsInvite
import com.music.bitchord.data.souls.SoulsLinks
import com.music.bitchord.data.souls.SoulsMember
import com.music.bitchord.data.souls.SoulsPlayback
import com.music.bitchord.data.souls.SoulsProblem
import com.music.bitchord.data.souls.SoulsProblems
import com.music.bitchord.data.souls.SoulsReplayLog
import com.music.bitchord.data.souls.SoulsServer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

internal val SoulsInk = Color(0xFF0B0612)
internal val SoulsSurface = Color(0xFF1A1027)
internal val SoulsRaised = Color(0xFF26163A)
internal val SoulsLavender = Color(0xFFD8B4FE)
internal val SoulsViolet = Color(0xFF8B5CF6)
internal val SoulsError = Color(0xFFFDA4AF)

/** Where the service stands, checked when the page opens and on retry. */
private sealed interface SoulsHealth {
    data object Checking : SoulsHealth
    data object Online : SoulsHealth
    data class Down(val problem: SoulsProblem) : SoulsHealth
}

/** What the consent step is about to do. */
private sealed interface SoulsIntent {
    data object Create : SoulsIntent
    data class Accept(val invite: SoulsInvite) : SoulsIntent
}

/** Image bytes rejected for a reason the listener can act on. */
private class SoulsCoverException(val message0: Int) : IllegalArgumentException()

@Composable
internal fun SoulsScreen(
    contentPadding: PaddingValues,
    initialName: String,
    incoming: SoulsInvite?,
    onInviteHandled: () -> Unit,
    onPlay: (List<Song>, Int) -> Unit,
    /** The account's photo, put beside the songs this listener brings. */
    avatar: String? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var origin by remember { mutableStateOf(SoulsServer.origin(context)) }
    var health by remember { mutableStateOf<SoulsHealth>(SoulsHealth.Checking) }
    var healthAttempt by remember { mutableIntStateOf(0) }

    var name by remember { mutableStateOf(initialName) }
    var intent by remember { mutableStateOf<SoulsIntent?>(null) }
    var consent by remember { mutableStateOf(false) }
    var showPaste by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }

    var members by remember { mutableStateOf(emptyList<SoulsMember>()) }
    var selected by remember { mutableStateOf<SoulsMember?>(null) }
    var view by remember { mutableStateOf<JSONObject?>(null) }
    var story by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<SoulsProblem?>(null) }
    var coverProblem by remember { mutableStateOf<Int?>(null) }
    var refreshProblem by remember { mutableStateOf<SoulsProblem?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var draft by remember { mutableStateOf<JSONObject?>(null) }
    var conflict by remember { mutableStateOf<JSONObject?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf(emptyList<Song>()) }

    /** One action at a time; failures become a [SoulsProblem] instead of raw text. */
    fun run(accepting: Boolean = false, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        coverProblem = null
        scope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SoulsCoverException) {
                coverProblem = e.message0
            } catch (e: Exception) {
                problem = SoulsProblems.classify(context, e, accepting)
            } finally {
                busy = false
            }
        }
    }

    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val editing = draft
        if (uri != null && editing != null) run {
            val cover = withContext(Dispatchers.IO) { readCover(context, uri) }
            draft = JSONObject(editing.toString()).put("artwork", cover)
        }
    }

    LaunchedEffect(origin, healthAttempt) {
        val server = origin
        if (server == null) {
            health = SoulsHealth.Down(SoulsProblem.NOT_CONFIGURED)
            return@LaunchedEffect
        }
        health = SoulsHealth.Checking
        health = try {
            if (SoulsClient.healthy(server)) SoulsHealth.Online else SoulsHealth.Down(SoulsProblem.SERVER_UNAVAILABLE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            SoulsHealth.Down(SoulsProblems.classify(context, e))
        }
    }
    val fromAccount by SoulsClient.changed.collectAsState()
    LaunchedEffect(Unit) { com.music.bitchord.data.backup.DriveBackup.syncSouls(context) }
    // Opened from a Souls card in the Library: straight to that pair's playlist.
    val requested by SoulsClient.openRequest.collectAsState()
    LaunchedEffect(requested, members) {
        val wanted = requested ?: return@LaunchedEffect
        val found = members.firstOrNull { SoulsClient.libraryId(it) == wanted } ?: return@LaunchedEffect
        selected = found; view = null; draft = null; story = 4; problem = null; intent = null
        SoulsClient.openRequest.value = null
    }
    LaunchedEffect(fromAccount) {
        try {
            members = SoulsClient.members(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = SoulsProblem.TEMPORARY
        }
    }
    LaunchedEffect(incoming) {
        val received = incoming ?: return@LaunchedEffect
        selected = null; view = null; draft = null; story = 0
        problem = null; refreshProblem = null; consent = false
        searchQuery = ""; searchResults = emptyList()
        if (SoulsServer.trusts(context, received)) {
            intent = SoulsIntent.Accept(received)
        } else {
            intent = null
            problem = if (origin == null) SoulsProblem.NOT_CONFIGURED else SoulsProblem.INVITE_FOREIGN
        }
        onInviteHandled()
    }
    // Polling keeps the other person's edits arriving while nobody is editing here.
    LaunchedEffect(selected, refreshKey) {
        refreshProblem = null
        val member = selected ?: return@LaunchedEffect
        var current = member
        while (true) {
            if (!busy && draft == null && conflict == null) {
                try {
                    val result = SoulsClient.get(current)
                    if (selected?.id == member.id && !busy && draft == null) {
                        view = result
                        refreshProblem = null
                        val names = result.optJSONArray("members")
                        if (names != null && names.length() > 0) {
                            val label = (0 until names.length()).joinToString(" + ") { names.optString(it) }
                            current = SoulsClient.remember(context, current, label)
                            members = SoulsClient.members(context)
                        }
                        result.optJSONObject("match")?.let {
                            SoulsReplayLog.recordMatch(context, member.id, it.optInt("percent"))
                        }
                        com.music.bitchord.data.souls.LibraryCovers.remember(context, SoulsClient.libraryId(current), result.optJSONObject("playlist"))
                        // Bring the server's copy of this listener's photo up to date.
                        val mine = SoulsClient.avatarOf(avatar)
                        val slot = result.optInt("you", -1)
                        val held = result.optJSONArray("avatars")?.optString(slot).orEmpty()
                        if (mine.isNotEmpty() && slot in 0..1 && held != mine) {
                            runCatching { SoulsClient.setAvatar(current, mine) }.getOrNull()?.let { if (selected?.id == member.id) view = it }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (selected?.id == member.id && !busy && draft == null) {
                        val found = SoulsProblems.classify(context, e)
                        refreshProblem = found
                        if (found == SoulsProblem.GONE) {
                            view = null
                            return@LaunchedEffect
                        }
                    }
                }
            }
            delay(4000)
        }
    }

    val available = health == SoulsHealth.Online

    Column(
        Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(Color(0xFF241338), SoulsInk, SoulsInk)))
            .imePadding()
            .verticalScroll(rememberScrollState())
            // Inside the scroll, not around it: around it, the page was cut
            // off in hard lines under the top bar and above the mini player.
            .padding(contentPadding)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // The big title is the list's; a pair's page opens on its cover, as
        // the app's own playlist pages do, and Back returns to the list.
        if (selected == null) {
            Text("souls.", color = SoulsLavender, fontSize = 52.sp, fontWeight = FontWeight.Black)
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = SoulsViolet, trackColor = SoulsRaised)

        val member = selected
        if (member == null) {
            Text(
                stringResource(R.string.souls_tagline),
                color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold, lineHeight = 31.sp,
            )
            Text(stringResource(R.string.souls_intro), color = Color.White.copy(alpha = 0.78f), fontSize = 16.sp)

            when (val h = health) {
                SoulsHealth.Checking -> StatusRow(stringResource(R.string.souls_checking), progress = true)
                is SoulsHealth.Down -> {
                    val retry: (() -> Unit)? =
                        if (h.problem == SoulsProblem.NOT_CONFIGURED) null else ({ healthAttempt += 1 })
                    ProblemCard(h.problem, onRetry = retry)
                }
                SoulsHealth.Online -> Unit
            }
            problem?.let { ProblemCard(it, onRetry = null) }

            val pending = intent
            if (pending != null) {
                ConsentCard(
                    accepting = pending is SoulsIntent.Accept,
                    name = name,
                    onName = { name = it.take(30) },
                    consent = consent,
                    onConsent = { consent = it },
                    enabled = !busy,
                    canContinue = !busy && available && consent && name.isNotBlank(),
                    onCancel = { intent = null; consent = false },
                    onContinue = {
                        val server = origin ?: return@ConsentCard
                        val invite = (pending as? SoulsIntent.Accept)?.invite
                        run(accepting = invite != null) {
                            val created = SoulsClient.create(context, server, name, invite, avatar)
                            members = SoulsClient.members(context)
                            intent = null; consent = false
                            selected = created; view = null; story = 0
                        }
                    },
                )
            } else {
                Button(
                    onClick = { intent = SoulsIntent.Create; consent = false; problem = null },
                    enabled = !busy && available,
                    modifier = Modifier.fillMaxWidth().height(54.dp),
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet, contentColor = Color.White),
                ) { Text(stringResource(R.string.souls_create), fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                if (!showPaste) {
                    OutlinedButton(
                        onClick = { showPaste = true; problem = null },
                        enabled = !busy && origin != null,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(18.dp),
                    ) { Text(stringResource(R.string.souls_have_invite), color = SoulsLavender) }
                } else {
                    Panel {
                        OutlinedTextField(
                            pasted, { pasted = it.take(400) },
                            label = { Text(stringResource(R.string.souls_invite_link_hint)) },
                            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { showPaste = false; pasted = "" }) {
                                Text(stringResource(R.string.souls_cancel), color = SoulsLavender)
                            }
                            Spacer(Modifier.weight(1f))
                            Button(
                                enabled = !busy && pasted.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet),
                                onClick = {
                                    // Judged only once the listener asks, never while typing.
                                    val parsed = SoulsLinks.parse(pasted)
                                    when {
                                        parsed == null -> problem = SoulsProblem.INVITE_INVALID
                                        !SoulsServer.trusts(context, parsed) -> problem = SoulsProblem.INVITE_FOREIGN
                                        else -> {
                                            problem = null; showPaste = false; pasted = ""
                                            intent = SoulsIntent.Accept(parsed); consent = false
                                        }
                                    }
                                },
                            ) { Text(stringResource(R.string.souls_open_invite)) }
                        }
                    }
                }
            }

            if (members.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(stringResource(R.string.souls_my_connections), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                members.forEach { item ->
                    ConnectionRow(
                        title = item.label.ifBlank { stringResource(R.string.souls_connection_default) },
                        subtitle = if (item.label.isBlank()) stringResource(R.string.souls_connection_pending) else null,
                        enabled = !busy,
                        onClick = { selected = item; view = null; story = 0; problem = null; intent = null },
                    )
                }
            }

            if (SoulsServer.isDevBuild) DevServerPanel(
                current = origin,
                onApply = { value ->
                    SoulsServer.setDevOverride(context, value)
                    origin = SoulsServer.origin(context)
                    healthAttempt += 1
                },
            )
        } else {
            BackHandler(enabled = !busy) { selected = null; view = null; draft = null; problem = null; refreshProblem = null }
            problem?.let { ProblemCard(it, onRetry = null) }
            refreshProblem?.let { found ->
                if (found == SoulsProblem.GONE) {
                    ProblemCard(found, onRetry = null)
                    Button(
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet),
                        onClick = {
                            run {
                                SoulsClient.leave(context, member)
                                members = SoulsClient.members(context)
                                selected = null; view = null
                            }
                        },
                    ) { Text(stringResource(R.string.souls_remove_connection)) }
                } else if (view == null) {
                    ProblemCard(found, onRetry = { refreshKey += 1 })
                }
            }

            val current = view
            val match = current?.optJSONObject("match")
            val playlist = current?.optJSONObject("playlist")
            when {
                current == null -> if (refreshProblem == null) StatusRow(stringResource(R.string.souls_loading), progress = true)
                match == null -> WaitingCard(member, current.optLong("expiresAt"))
                story < 4 -> SoulsStories(
                    match = match,
                    members = current.optJSONArray("members"),
                    story = story,
                    onBack = { if (story > 0) story-- else story = 4 },
                    onNext = { story++ },
                )
                playlist != null -> {
                    val editing = draft
                    if (editing == null) {
                        PlaylistView(
                            view = current,
                            playlist = playlist,
                            busy = busy,
                            top = contentPadding.calculateTopPadding(),
                            onPlay = { index ->
                                val songs = SoulsPlayback.tag(SoulsClient.songs(playlist), member.id, playlist.optString("title"))
                                if (songs.isNotEmpty()) onPlay(songs, index.coerceIn(0, songs.lastIndex))
                            },
                            onShuffle = {
                                val songs = SoulsPlayback.tag(SoulsClient.songs(playlist), member.id, playlist.optString("title"))
                                if (songs.isNotEmpty()) {
                                    // Shuffle on before the queue is built, as on album pages.
                                    com.music.bitchord.playback.QueueShuffle.enableForNextQueue()
                                    onPlay(songs, songs.indices.random())
                                }
                            },
                            onStories = { story = 0 },
                            onEdit = { draft = JSONObject(playlist.toString()); searchQuery = ""; searchResults = emptyList() },
                        )
                    } else {
                        PlaylistEditor(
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
                                        view = SoulsClient.edit(member, editing)
                                        draft = null
                                    } catch (e: SoulsHttpException) {
                                        if (e.status != 409) throw e
                                        // Someone saved first: fetch their version and let the listener decide.
                                        val latest = SoulsClient.get(member)
                                        view = latest
                                        conflict = latest
                                    }
                                }
                            },
                            onCancel = { draft = null },
                            onPreview = { onPlay(listOf(it), 0) },
                        )
                    }
                }
            }
            TextButton(enabled = !busy, onClick = { confirmDelete = true }) {
                Text(stringResource(R.string.souls_delete), color = SoulsError)
            }
        }
        Spacer(Modifier.height(24.dp))
    }

    conflict?.let { latest ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.souls_conflict_title)) },
            text = { Text(stringResource(R.string.souls_conflict_body)) },
            confirmButton = {
                TextButton(onClick = {
                    val revision = latest.optJSONObject("playlist")?.optLong("revision")
                    val mine = draft
                    conflict = null
                    if (revision != null && mine != null) {
                        // Rebase the listener's edit onto the newest revision; they still press Save.
                        draft = JSONObject(mine.toString()).put("revision", revision)
                    } else {
                        draft = null
                    }
                }) { Text(stringResource(R.string.souls_conflict_keep)) }
            },
            dismissButton = {
                TextButton(onClick = { conflict = null; draft = null }) {
                    Text(stringResource(R.string.souls_conflict_discard))
                }
            },
        )
    }

    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(stringResource(R.string.souls_delete_title)) },
        text = { Text(stringResource(R.string.souls_delete_body)) },
        confirmButton = {
            TextButton(onClick = {
                confirmDelete = false
                selected?.let { member ->
                    run {
                        SoulsClient.leave(context, member)
                        members = SoulsClient.members(context)
                        selected = null; view = null; draft = null
                    }
                }
            }) { Text(stringResource(R.string.souls_delete_confirm), color = SoulsError) }
        },
        dismissButton = {
            TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.souls_cancel)) }
        },
    )
}

internal fun readCover(context: Context, uri: android.net.Uri): String {
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            if (output.size() + n > 512 * 1024) throw SoulsCoverException(R.string.souls_cover_too_big)
            output.write(buffer, 0, n)
        }
        output.toByteArray()
    } ?: throw SoulsCoverException(R.string.souls_cover_unreadable)
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth !in 1..2048 || options.outHeight !in 1..2048 ||
        options.outMimeType !in listOf("image/jpeg", "image/png")
    ) throw SoulsCoverException(R.string.souls_cover_invalid)
    return "data:" + options.outMimeType + ";base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
}

@Composable
internal fun Panel(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(SoulsSurface)
            .border(1.dp, SoulsLavender.copy(alpha = 0.12f), RoundedCornerShape(24.dp))
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) { content() }
}

@Composable
private fun StatusRow(text: String, progress: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (progress) CircularProgressIndicator(Modifier.size(18.dp), color = SoulsLavender, strokeWidth = 2.dp)
        Text(text, color = Color.White.copy(alpha = 0.8f))
    }
}

private fun SoulsProblem.message(): Int = when (this) {
    SoulsProblem.NOT_CONFIGURED -> R.string.souls_problem_not_configured
    SoulsProblem.NO_INTERNET -> R.string.souls_problem_no_internet
    SoulsProblem.SERVER_UNAVAILABLE -> R.string.souls_problem_server_unavailable
    SoulsProblem.INVITE_INVALID -> R.string.souls_problem_invite_invalid
    SoulsProblem.INVITE_EXPIRED -> R.string.souls_problem_invite_expired
    SoulsProblem.INVITE_FOREIGN -> R.string.souls_problem_invite_foreign
    SoulsProblem.HISTORY -> R.string.souls_problem_history
    SoulsProblem.RATE_LIMITED -> R.string.souls_problem_rate_limited
    SoulsProblem.GONE -> R.string.souls_problem_gone
    SoulsProblem.CONFLICT -> R.string.souls_conflict_body
    SoulsProblem.TEMPORARY -> R.string.souls_problem_temporary
}

private fun SoulsProblem.icon(): ImageVector? = when (this) {
    SoulsProblem.NO_INTERNET -> Icons.Rounded.WifiOff
    SoulsProblem.SERVER_UNAVAILABLE, SoulsProblem.NOT_CONFIGURED -> Icons.Rounded.CloudOff
    else -> null
}

@Composable
private fun ProblemCard(problem: SoulsProblem, onRetry: (() -> Unit)?) {
    Panel {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            problem.icon()?.let { Icon(it, contentDescription = null, tint = SoulsLavender) }
            Text(
                stringResource(problem.message()),
                color = if (problem == SoulsProblem.NOT_CONFIGURED) Color.White else SoulsError,
                modifier = Modifier.weight(1f),
            )
        }
        if (onRetry != null) TextButton(onClick = onRetry) {
            Text(stringResource(R.string.souls_retry), color = SoulsLavender)
        }
    }
}

@Composable
private fun ConsentCard(
    accepting: Boolean,
    name: String,
    onName: (String) -> Unit,
    consent: Boolean,
    onConsent: (Boolean) -> Unit,
    enabled: Boolean,
    canContinue: Boolean,
    onCancel: () -> Unit,
    onContinue: () -> Unit,
) {
    Panel {
        Text(
            stringResource(if (accepting) R.string.souls_invite_received_title else R.string.souls_consent_title),
            color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold,
        )
        if (accepting) Text(stringResource(R.string.souls_invite_received_body), color = SoulsLavender)
        OutlinedTextField(
            name, onName,
            label = { Text(stringResource(R.string.souls_your_name)) },
            singleLine = true, enabled = enabled, modifier = Modifier.fillMaxWidth(),
        )
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = enabled) { onConsent(!consent) },
            verticalAlignment = Alignment.Top,
        ) {
            Checkbox(
                checked = consent, onCheckedChange = onConsent, enabled = enabled,
                colors = CheckboxDefaults.colors(checkedColor = SoulsViolet),
            )
            Text(
                stringResource(R.string.souls_consent),
                color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp,
                modifier = Modifier.weight(1f).padding(top = 12.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onCancel, enabled = enabled) {
                Text(stringResource(R.string.souls_cancel), color = SoulsLavender)
            }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = onContinue, enabled = canContinue, shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet),
            ) { Text(stringResource(if (accepting) R.string.souls_accept else R.string.souls_create)) }
        }
    }
}

@Composable
private fun ConnectionRow(title: String, subtitle: String?, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(SoulsSurface)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(44.dp).clip(CircleShape)
                .background(Brush.linearGradient(listOf(SoulsViolet, Color(0xFFEC4899)))),
            contentAlignment = Alignment.Center,
        ) { Text("s.", color = Color.White, fontWeight = FontWeight.Black) }
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, color = SoulsLavender, fontSize = 13.sp)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = SoulsLavender)
    }
}

@Composable
private fun WaitingCard(member: SoulsMember, expiresAt: Long) {
    val context = LocalContext.current
    Panel {
        Text(stringResource(R.string.souls_waiting_title), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.souls_waiting_body), color = SoulsLavender)
        if (expiresAt > 0) {
            val hours = ((expiresAt * 1000 - System.currentTimeMillis()) / 3_600_000L).coerceAtLeast(0L)
            Text(
                context.resources.getQuantityString(R.plurals.souls_expires_hours, hours.toInt().coerceAtLeast(1), hours.coerceAtLeast(1L)),
                color = Color.White.copy(alpha = 0.6f), fontSize = 13.sp,
            )
        }
        if (member.invite.isNotBlank()) {
            val chooser = stringResource(R.string.souls_share_chooser)
            val text = stringResource(R.string.souls_share_text, SoulsLinks.url(member))
            Button(
                onClick = {
                    context.startActivity(
                        Intent.createChooser(
                            Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text),
                            chooser,
                        ),
                    )
                },
                colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet),
                shape = RoundedCornerShape(16.dp),
            ) {
                Icon(Icons.Rounded.Share, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.souls_share_invite))
            }
            InviteByHandle(SoulsLinks.url(member), "Souls")
        }
    }
}

@Composable
private fun SoulsStories(match: JSONObject, members: JSONArray?, story: Int, onBack: () -> Unit, onNext: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(4) { i ->
            Box(
                Modifier.weight(1f).height(3.dp).clip(RoundedCornerShape(2.dp))
                    .background(if (i <= story) SoulsLavender else Color.White.copy(alpha = 0.18f)),
            )
        }
    }
    AnimatedContent(
        targetState = story,
        // No clipping while pages of different heights swap: it cut the card's
        // bottom off mid-transition and left it cut.
        transitionSpec = { (fadeIn(tween(320)) togetherWith fadeOut(tween(200))).using(SizeTransform(clip = false)) },
        label = "soulsStory",
    ) { page ->
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 380.dp)
                .clip(RoundedCornerShape(30.dp))
                .background(Brush.verticalGradient(listOf(Color(0xFF3B1D5C), SoulsRaised, Color(0xFF140B20))))
                .padding(26.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            val percent = match.optInt("percent").coerceIn(0, 100)
            when (page) {
                0 -> {
                    var target by remember { mutableIntStateOf(0) }
                    LaunchedEffect(percent) { target = percent }
                    val value by animateIntAsState(target, tween(1200), label = "soulsPercent")
                    if (members != null) Text(
                        (0 until members.length()).joinToString("  +  ") { members.optString(it) },
                        color = Color.White.copy(alpha = 0.85f), textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("$value%", color = Color.White, fontSize = 84.sp, fontWeight = FontWeight.Black)
                    Text(stringResource(R.string.souls_story_compat), color = SoulsLavender)
                    Spacer(Modifier.height(18.dp))
                    Text(
                        stringResource(soulsPhrase(percent)), color = Color.White, fontSize = 20.sp,
                        fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                    )
                }
                1, 2 -> {
                    // 1: the artist that matches them most, 2: the song — both
                    // chosen by the service from the two tastes together.
                    val isArtist = page == 1
                    val item = match.optJSONObject(if (isArtist) "artist" else "song")
                    Text(
                        stringResource(if (isArtist) R.string.souls_story_artist else R.string.souls_story_song),
                        color = SoulsLavender, fontSize = 20.sp, textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(20.dp))
                    if (item != null) SoulsArtwork(
                        SoulsClient.safeArtwork(item.optString("artwork")),
                        Modifier.size(180.dp),
                        circular = isArtist,
                    )
                    Spacer(Modifier.height(18.dp))
                    Text(
                        item?.optString(if (isArtist) "name" else "title")?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.souls_story_none),
                        color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (!isArtist && item != null) Text(item.optString("artist"), color = SoulsLavender, textAlign = TextAlign.Center)
                }
                else -> {
                    Text(stringResource(R.string.souls_story_final_title), color = SoulsLavender, fontSize = 34.sp, fontWeight = FontWeight.Black)
                    Spacer(Modifier.height(10.dp))
                    Text(stringResource(R.string.souls_story_final_percent, percent), color = Color.White, fontSize = 28.sp)
                    Text(stringResource(R.string.souls_story_final_body), color = SoulsLavender)
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onBack) { Text(stringResource(R.string.souls_back), color = SoulsLavender) }
        Spacer(Modifier.weight(1f))
        Button(onClick = onNext, colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet), shape = RoundedCornerShape(16.dp)) {
            Text(stringResource(if (story == 3) R.string.souls_open_playlist else R.string.souls_next))
        }
    }
}

@Composable
private fun PlaylistView(
    view: JSONObject,
    playlist: JSONObject,
    busy: Boolean,
    top: androidx.compose.ui.unit.Dp,
    onPlay: (Int) -> Unit,
    onShuffle: () -> Unit,
    onStories: () -> Unit,
    onEdit: () -> Unit,
) {
    val tracks = playlist.optJSONArray("tracks") ?: JSONArray()
    // Rows as the server holds them, so each keeps who brought it.
    val rows = (0 until tracks.length()).map { tracks.getJSONObject(it) }
    val songs = SoulsClient.songs(playlist)
    val names = view.optJSONArray("members")
    val avatars = view.optJSONArray("avatars")
    fun avatarAt(i: Int) = SoulsClient.safeArtwork(avatars?.optString(i))
    fun nameAt(i: Int) = names?.optString(i).orEmpty()
    val cover = playlist.optString("artwork").ifBlank { rows.firstNotNullOfOrNull { r -> r.optString("artwork").takeIf { it.isNotBlank() } }.orEmpty() }
    val percent = view.optJSONObject("match")?.optInt("percent")

    PlaylistHeader(
        cover = cover,
        top = top,
        title = playlist.optString("title"),
        description = playlist.optString("description"),
        faces = listOf(avatarAt(0) to nameAt(0), avatarAt(1) to nameAt(1)),
        names = listOf(nameAt(0), nameAt(1)).filter { it.isNotBlank() }.joinToString(" & "),
        meta = listOfNotNull("Souls", percent?.let { "$it%" }, pluralStringResource(R.plurals.souls_song_count, songs.size, songs.size))
            .joinToString(" • "),
        canPlay = songs.isNotEmpty(),
        busy = busy,
        // Play is the playlist in order: a shuffle left on from the last
        // queue goes off first, or the songs after the first came out random.
        onPlay = { com.music.bitchord.playback.QueueShuffle.disableForNextQueue(); onPlay(0) },
        onShuffle = onShuffle,
        onAdd = onEdit,
    ) {
        OutlinedButton(onClick = onStories, shape = RoundedCornerShape(50)) {
            Text(stringResource(R.string.souls_view_stories), color = SoulsLavender)
        }
        IconButton(enabled = !busy, onClick = onEdit) {
            Icon(Icons.Rounded.Edit, contentDescription = stringResource(R.string.souls_edit_playlist), tint = SoulsLavender)
        }
        IconButton(onClick = {
            sharePlaylistCard(playlist, "Souls • " + listOf(nameAt(0), nameAt(1)).filter { it.isNotBlank() }.joinToString(" & "))
        }) {
            Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.share), tint = SoulsLavender)
        }
    }
    var index = 0
    rows.forEach { row ->
        val id = row.optString("id")
        val song = songs.getOrNull(index)?.takeIf { it.videoId == id } ?: return@forEach
        val position = index
        index++
        // Whose song it is: one face for one listener's, both for one they share.
        val faces = when (row.optString("source")) {
            "first" -> listOf(avatarAt(0) to nameAt(0))
            "second" -> listOf(avatarAt(1) to nameAt(1))
            "both" -> listOf(avatarAt(0) to nameAt(0), avatarAt(1) to nameAt(1))
            else -> emptyList()
        }
        TrackRow(song, faces) { onPlay(position) }
    }
}

/**
 * The top of a Souls or collaborative playlist, laid out as the app's own
 * playlist pages are: the cover centred under the bar over a blur of itself,
 * the name and who it is by centred under it, then shuffle, a white Play pill
 * and + (add songs), and a row of this playlist's own actions.
 */
@Composable
internal fun PlaylistHeader(
    cover: String,
    top: androidx.compose.ui.unit.Dp,
    title: String,
    description: String,
    faces: List<Pair<String, String>>,
    names: String,
    meta: String,
    canPlay: Boolean,
    busy: Boolean,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onAdd: () -> Unit,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Box(Modifier.fullBleed(20.dp).bleedUp(top).height(300.dp + top), contentAlignment = Alignment.BottomCenter) {
        SoulsArtwork(
            cover,
            Modifier.matchParentSize().softEdges().graphicsLayer { alpha = 0.6f }.blur(48.dp),
            square = true,
        )
        SoulsArtwork(
            cover,
            Modifier.padding(bottom = 8.dp).size(272.dp).shadow(24.dp, RoundedCornerShape(14.dp)),
            corner = 14.dp,
        )
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            title, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            MemberFaces(faces.take(5), size = 24.dp)
            Text(names, color = Color.White.copy(alpha = 0.85f), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(meta, color = SoulsLavender, fontSize = 14.sp)
        if (description.isNotBlank()) {
            Text(description, color = Color.White.copy(alpha = 0.7f), fontSize = 14.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        IconButton(
            onClick = onShuffle, enabled = canPlay,
            modifier = Modifier.size(56.dp).clip(CircleShape).background(SoulsRaised),
        ) { Icon(Icons.Rounded.Shuffle, contentDescription = null, tint = Color.White) }
        Button(
            onClick = onPlay, enabled = canPlay,
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
            shape = RoundedCornerShape(50),
            modifier = Modifier.weight(1f).height(56.dp),
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.souls_play), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        IconButton(
            onClick = onAdd, enabled = !busy,
            modifier = Modifier.size(56.dp).clip(CircleShape).border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape),
        ) { Icon(Icons.Rounded.Add, contentDescription = stringResource(R.string.souls_add_songs), tint = Color.White) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), content = actions)
}

/** One song of a Souls or collaborative playlist, with the faces of who brought it. */
@Composable
internal fun TrackRow(song: Song, faces: List<Pair<String, String>>, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SoulsArtwork(song.thumbnailUrl.orEmpty(), Modifier.size(52.dp), corner = 8.dp)
        Column(Modifier.weight(1f)) {
            Text(song.title, color = Color.White, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(song.artist, color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (faces.isNotEmpty()) MemberFaces(faces, size = 24.dp)
    }
}

/** Runs [top] up past the content's top padding, to the screen's edge, without moving what follows. */
internal fun Modifier.bleedUp(top: androidx.compose.ui.unit.Dp) = layout { measurable, constraints ->
    val up = top.roundToPx()
    val placeable = measurable.measure(constraints)
    layout(placeable.width, (placeable.height - up).coerceAtLeast(0)) { placeable.place(0, -up) }
}

/** Round photos, overlapping, with the first letter of the name where there is no photo. */
@Composable
internal fun MemberFaces(faces: List<Pair<String, String>>, size: androidx.compose.ui.unit.Dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(-(size / 3))) {
        faces.forEach { (url, name) ->
            Box(
                Modifier
                    .size(size)
                    .clip(CircleShape)
                    .border(1.5.dp, SoulsInk, CircleShape)
                    .background(Brush.linearGradient(listOf(SoulsViolet, Color(0xFFDB2777)))),
                contentAlignment = Alignment.Center,
            ) {
                if (url.isNotBlank()) {
                    AsyncImage(model = url, contentDescription = name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    Text(
                        name.trim().take(1).uppercase(),
                        color = Color.White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.45f).sp,
                    )
                }
            }
        }
    }
}

/** Runs past the page's side padding of [gutter], to the screen's edges. */
internal fun Modifier.fullBleed(gutter: androidx.compose.ui.unit.Dp) = layout { measurable, constraints ->
    val extra = (gutter * 2).roundToPx()
    val width = constraints.maxWidth + extra
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}

@Composable
internal fun PlaylistEditor(
    editing: JSONObject,
    busy: Boolean,
    coverProblem: Int?,
    searchQuery: String,
    searchResults: List<Song>,
    onDraft: (JSONObject) -> Unit,
    onPickCover: () -> Unit,
    onQuery: (String) -> Unit,
    onSearch: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
    onPreview: ((Song) -> Unit)? = null,
) {
    // Several songs can be added before the draft comes back round; each
    // builds on the last one added.
    val latestDraft = remember { mutableStateOf(editing) }
    LaunchedEffect(editing) { latestDraft.value = editing }
    Panel {
        OutlinedTextField(
            editing.optString("title"), { onDraft(JSONObject(editing.toString()).put("title", it.take(70))) },
            label = { Text(stringResource(R.string.souls_playlist_name)) }, enabled = !busy, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            editing.optString("description"), { onDraft(JSONObject(editing.toString()).put("description", it.take(240))) },
            label = { Text(stringResource(R.string.souls_playlist_description)) }, enabled = !busy, modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SoulsArtwork(editing.optString("artwork"), Modifier.size(96.dp))
            Column {
                TextButton(enabled = !busy, onClick = onPickCover) { Text(stringResource(R.string.souls_change_cover), color = SoulsLavender) }
                TextButton(enabled = !busy, onClick = { onDraft(JSONObject(editing.toString()).put("artwork", "")) }) {
                    Text(stringResource(R.string.souls_remove_cover), color = SoulsLavender)
                }
            }
        }
        coverProblem?.let { Text(stringResource(it), color = SoulsError) }
    }
    // Songs are found in a sheet like Spotify's: cover to hear it, Add to put it in.
    var searching by remember { mutableStateOf(false) }
    Button(
        enabled = !busy, onClick = { searching = true },
        colors = ButtonDefaults.buttonColors(containerColor = SoulsRaised), shape = RoundedCornerShape(50),
        modifier = Modifier.fillMaxWidth(),
    ) { Text(stringResource(R.string.souls_search_songs), color = Color.White) }
    if (searching) {
        val current = editing.optJSONArray("tracks") ?: JSONArray()
        SongSearchSheet(
            actionLabel = stringResource(R.string.song_search_add),
            alreadyIn = (0 until current.length()).map { current.getJSONObject(it).optString("id") }.toSet(),
            onPreview = onPreview,
            onPick = { song ->
                val now = latestDraft.value.optJSONArray("tracks") ?: JSONArray()
                if (now.length() < 200) {
                    val next = JSONObject(latestDraft.value.toString()).put("tracks", JSONArray(now.toString()).put(SoulsClient.track(song)))
                    latestDraft.value = next
                    onDraft(next)
                }
            },
            onDismiss = { searching = false },
        )
    }
    val rows = editing.optJSONArray("tracks") ?: JSONArray()
    fun reorder(from: Int, to: Int?) {
        val items = (0 until rows.length()).map { rows.getJSONObject(it) }.toMutableList()
        val item = items.removeAt(from)
        if (to != null) items.add(to, item)
        onDraft(JSONObject(editing.toString()).put("tracks", JSONArray(items)))
    }
    for (i in 0 until rows.length()) {
        val row = rows.getJSONObject(i)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(row.optString("title"), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(row.optString("artist"), color = SoulsLavender, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(enabled = !busy && i > 0, onClick = { reorder(i, i - 1) }) {
                Icon(Icons.Rounded.ArrowUpward, contentDescription = stringResource(R.string.souls_move_up), tint = SoulsLavender)
            }
            IconButton(enabled = !busy && i + 1 < rows.length(), onClick = { reorder(i, i + 1) }) {
                Icon(Icons.Rounded.ArrowDownward, contentDescription = stringResource(R.string.souls_move_down), tint = SoulsLavender)
            }
            IconButton(enabled = !busy, onClick = { reorder(i, null) }) {
                Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.souls_remove_track), tint = SoulsError)
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(enabled = !busy, onClick = onCancel) { Text(stringResource(R.string.souls_cancel), color = SoulsLavender) }
        Spacer(Modifier.weight(1f))
        Button(
            enabled = !busy && editing.optString("title").isNotBlank(), onClick = onSave,
            colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet), shape = RoundedCornerShape(16.dp),
        ) { Text(stringResource(R.string.souls_save)) }
    }
}

@Composable
private fun DevServerPanel(current: String?, onApply: (String?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var value by remember(current) { mutableStateOf(current.orEmpty()) }
    Spacer(Modifier.height(8.dp))
    TextButton(onClick = { open = !open }) {
        Text(stringResource(R.string.souls_dev_title), color = Color.White.copy(alpha = 0.5f), fontSize = 13.sp)
    }
    if (open) Panel {
        OutlinedTextField(
            value, { value = it.take(200) }, label = { Text(stringResource(R.string.souls_dev_server)) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
        Row {
            TextButton(onClick = { onApply(null) }) { Text(stringResource(R.string.souls_dev_reset), color = SoulsLavender) }
            Spacer(Modifier.weight(1f))
            Button(
                enabled = SoulsLinks.origin(value) != null, onClick = { onApply(value) },
                colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet),
            ) { Text(stringResource(R.string.souls_dev_apply)) }
        }
    }
}

private fun soulsPhrase(percent: Int): Int = when {
    percent >= 91 -> R.string.souls_phrase_5
    percent >= 76 -> R.string.souls_phrase_4
    percent >= 51 -> R.string.souls_phrase_3
    percent >= 26 -> R.string.souls_phrase_2
    else -> R.string.souls_phrase_1
}

@Composable
internal fun SoulsArtwork(
    value: String,
    modifier: Modifier = Modifier,
    circular: Boolean = false,
    corner: androidx.compose.ui.unit.Dp = 18.dp,
    /** Drawn edge to edge with no rounding, as a backdrop. */
    square: Boolean = false,
) {
    val bitmap = remember(value) {
        if (value.startsWith("data:image/jpeg;base64,") || value.startsWith("data:image/png;base64,")) {
            runCatching {
                val encoded = value.substringAfter(',')
                require(encoded.length <= 700_000)
                val data = Base64.decode(encoded, Base64.DEFAULT)
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, opts)
                require(opts.outWidth in 1..2048 && opts.outHeight in 1..2048)
                BitmapFactory.decodeByteArray(data, 0, data.size)?.asImageBitmap()
            }.getOrNull()
        } else null
    }
    val url = SoulsClient.safeArtwork(value)
    val shape = when {
        circular -> CircleShape
        square -> androidx.compose.ui.graphics.RectangleShape
        else -> RoundedCornerShape(corner)
    }
    val description = stringResource(R.string.souls_artwork_cd)
    Box(
        modifier.clip(shape).background(Brush.linearGradient(listOf(Color(0xFF4A2868), Color(0xFF1E1030)))),
        contentAlignment = Alignment.Center,
    ) {
        when {
            bitmap != null -> Image(bitmap, contentDescription = description, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            url.isNotBlank() -> AsyncImage(model = url, contentDescription = description, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            // A cover kept on the phone (see LibraryCovers).
            value.startsWith("file://") -> AsyncImage(model = value, contentDescription = description, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else -> Text("souls.", color = Color(0xFFE9D5FF), fontWeight = FontWeight.Bold, fontSize = 18.sp)
        }
    }
}

/** Opens the share card for a Souls or collaborative playlist. */
internal fun sharePlaylistCard(playlist: JSONObject, subtitle: String, link: String? = null) {
    val tracks = playlist.optJSONArray("tracks") ?: JSONArray()
    val rows = (0 until tracks.length()).map { tracks.getJSONObject(it) }
    val art = playlist.optString("artwork")
    val firstArt = rows.firstNotNullOfOrNull { r -> SoulsClient.safeArtwork(r.optString("artwork")).takeIf { it.isNotBlank() } }
    val picked = if (art.startsWith("data:image/")) runCatching {
        val data = Base64.decode(art.substringAfter(','), Base64.DEFAULT)
        BitmapFactory.decodeByteArray(data, 0, data.size)
    }.getOrNull() else null
    com.music.bitchord.ui.share.PlaylistShare.open(
        com.music.bitchord.ui.share.PlaylistShareRequest(
            title = playlist.optString("title"),
            subtitle = subtitle,
            coverUrl = SoulsClient.safeArtwork(art).takeIf { it.isNotBlank() } ?: firstArt,
            coverBitmap = picked,
            tracks = rows.take(4).map {
                com.music.bitchord.ui.share.PlaylistShareTrack(
                    it.optString("title"), it.optString("artist"),
                    SoulsClient.safeArtwork(it.optString("artwork")).takeIf { a -> a.isNotBlank() },
                )
            },
            link = link,
        ),
    )
}

/**
 * Fades a backdrop out at its top and its foot, so a blurred cover dissolves
 * into the page instead of stopping in a straight line.
 */
internal fun Modifier.softEdges() = graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(0f to Color.Transparent, 0.3f to Color.Black, 0.6f to Color.Black, 1f to Color.Transparent),
            blendMode = androidx.compose.ui.graphics.BlendMode.DstIn,
        )
    }
