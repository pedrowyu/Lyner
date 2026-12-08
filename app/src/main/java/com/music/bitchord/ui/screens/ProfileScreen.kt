package com.music.bitchord.ui.screens

import androidx.compose.animation.togetherWith
import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.music.bitchord.R
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.backup.DriveAuth
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.profile.ProfileAccount
import com.music.bitchord.data.profile.ProfileClient
import com.music.bitchord.data.souls.SoulsHttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** What the profile page is showing. */
private sealed interface ProfilePage {
    /** A profile: the signed-in one when [handle] is null. */
    data class View(val handle: String?) : ProfilePage
    data object Edit : ProfilePage
    data object Manage : ProfilePage
    data object Find : ProfilePage
    data class People(val handle: String, val which: String) : ProfilePage
    data class Playlist(val handle: String, val id: String) : ProfilePage
    data object Friends : ProfilePage
    data object Messages : ProfilePage
    data class Chat(val handle: String) : ProfilePage
    data object Notifications : ProfilePage
}

/**
 * Lyner profiles, the way X and Spotify draw them: a banner, the photo over
 * its edge, the name and @handle, a bio, followers and following, and the
 * playlists chosen to be public. Signed in with the Google account; more than
 * one profile can be kept on the phone.
 */
@Composable
internal fun ProfileScreen(
    contentPadding: PaddingValues,
    /** The listener's own playlists, from the Library, for choosing which are public. */
    libraryPlaylists: List<ShelfItem>,
    onPlay: (List<Song>, Int) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val active by ProfileClient.active.collectAsState()
    val accounts by ProfileClient.accounts.collectAsState()
    var stack by remember { mutableStateOf(listOf<ProfilePage>(ProfilePage.View(null))) }
    val page = stack.last()
    fun open(p: ProfilePage) { stack = stack + p }
    BackHandler(enabled = stack.size > 1) { stack = stack.dropLast(1) }

    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val errorText = stringResource(R.string.group_error)
    fun run(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true; problem = null
            try { block() } catch (e: CancellationException) { throw e } catch (e: SoulsHttpException) {
                problem = when (e.status) {
                    409 -> context.getString(R.string.profile_handle_taken)
                    422 -> context.getString(R.string.profile_invalid)
                    else -> errorText
                }
            } catch (e: Exception) { problem = errorText } finally { busy = false }
        }
    }

    LaunchedEffect(Unit) { runCatching { ProfileClient.load(context) } }
    // A link or a tapped face asked for someone's profile.
    val requested by ProfileClient.openRequest.collectAsState()
    LaunchedEffect(requested) {
        val handle = requested ?: return@LaunchedEffect
        // "#friends", "#messages", "#notifications", "#chat:handle": the menu
        // and the bell; anything else is a handle.
        // Friends, Messages and the bell open on their own, so going back
        // leaves the profile for where the listener was (Home, usually).
        stack = when {
            handle == "#friends" -> listOf(ProfilePage.Friends)
            handle == "#messages" -> listOf(ProfilePage.Messages)
            handle == "#notifications" -> listOf(ProfilePage.Notifications)
            handle.startsWith("#chat:") -> listOf(ProfilePage.Chat(handle.removePrefix("#chat:")))
            else -> listOf(ProfilePage.View(null), ProfilePage.View(handle))
        }
        ProfileClient.openRequest.value = null
    }

    // Google sign-in: the Drive backup's grant, or its consent sheet.
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { answer ->
        if (answer.resultCode != Activity.RESULT_OK && answer.data == null) return@rememberLauncherForActivityResult
        run {
            when (val outcome = DriveAuth.fromIntent(context, answer.data)) {
                is DriveAuth.Outcome.Granted -> ProfileClient.signIn(context, outcome.accessToken)
                is DriveAuth.Outcome.NeedsConsent -> error("not granted")
            }
            stack = listOf(ProfilePage.View(null))
        }
    }
    fun signIn(pick: Boolean) = run {
        val account = if (pick) null else com.music.bitchord.data.backup.DriveBackup.settings.value.account
        when (val outcome = DriveAuth.authorize(context, account)) {
            is DriveAuth.Outcome.Granted -> { ProfileClient.signIn(context, outcome.accessToken); stack = listOf(ProfilePage.View(null)) }
            is DriveAuth.Outcome.NeedsConsent -> consent.launch(IntentSenderRequest.Builder(outcome.intent.intentSender).build())
        }
    }

    // A conversation is its own screen: the box to write in stays put above the player.
    val chatWith = (page as? ProfilePage.Chat)?.handle
    if (chatWith != null && active?.handle != null) {
        ChatPage(
            chatWith, contentPadding, onPlay = onPlay,
            onOpenPlaylist = { h, id -> open(ProfilePage.Playlist(h, id)) },
            onOpenProfile = { open(ProfilePage.View(it)) },
        )
        return
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(SoulsInk)
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(contentPadding)
            .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth(), color = SoulsViolet, trackColor = SoulsRaised)
        problem?.let { Text(it, color = SoulsError, modifier = Modifier.padding(horizontal = 20.dp)) }
        val me = active
        when {
            me == null -> SignInCard(busy) { signIn(pick = false) }
            me.handle == null && page !is ProfilePage.Edit -> ClaimHandle(me, busy) { handle, name ->
                run { ProfileClient.update(context, handle, name, "") }
            }
            else -> when (page) {
                is ProfilePage.View -> ProfileView(
                    top = contentPadding.calculateTopPadding(),
                    handle = page.handle ?: me.handle.orEmpty(),
                    mine = page.handle == null || page.handle == me.handle,
                    accounts = accounts,
                    active = me,
                    onEdit = { open(ProfilePage.Edit) },
                    onManage = { open(ProfilePage.Manage) },
                    onFind = { open(ProfilePage.Find) },
                    onPeople = { handle, which -> open(ProfilePage.People(handle, which)) },
                    onPlaylist = { handle, id -> open(ProfilePage.Playlist(handle, id)) },
                    onSwitch = { account -> run { ProfileClient.switchTo(context, account.id); stack = listOf(ProfilePage.View(null)) } },
                    onAddAccount = { signIn(pick = true) },
                    onSignOut = { run { ProfileClient.signOut(context, me); stack = listOf(ProfilePage.View(null)) } },
                    onOpenSettings = onOpenSettings,
                    onFriends = { open(ProfilePage.Friends) },
                    onMessages = { open(ProfilePage.Messages) },
                    onChat = { open(ProfilePage.Chat(it)) },
                    run = ::run,
                )
                ProfilePage.Edit -> EditProfile(me, busy, top = contentPadding.calculateTopPadding(), run = ::run, onDone = { stack = stack.dropLast(1) })
                ProfilePage.Manage -> ManagePlaylists(me, libraryPlaylists, busy, run = ::run)
                ProfilePage.Find -> FindPeople(onOpen = { open(ProfilePage.View(it)) })
                is ProfilePage.People -> PeopleList(page.handle, page.which, onOpen = { open(ProfilePage.View(it)) })
                is ProfilePage.Playlist -> PublicPlaylist(page.handle, page.id, mine = page.handle == me.handle, onPlay = onPlay)
                ProfilePage.Friends -> FriendsPage(
                    onOpenProfile = { open(ProfilePage.View(it)) }, onPlay = onPlay, onMessages = { open(ProfilePage.Messages) },
                )
                ProfilePage.Messages -> MessagesPage(onOpenChat = { open(ProfilePage.Chat(it)) })
                is ProfilePage.Chat -> Unit
                ProfilePage.Notifications -> NotificationsPage(
                    onOpenProfile = { open(ProfilePage.View(it)) },
                    onOpenPlaylist = { h, id -> open(ProfilePage.Playlist(h, id)) },
                    onMessages = { open(ProfilePage.Messages) },
                )
            }
        }
    }
}

@Composable
private fun SignInCard(busy: Boolean, onSignIn: () -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("lyner.", color = SoulsLavender, fontSize = 52.sp, fontWeight = FontWeight.Black)
        Text(stringResource(R.string.profile_signin_title), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.profile_signin_body), color = Color.White.copy(alpha = 0.72f), fontSize = 16.sp)
        Button(
            enabled = !busy && DriveAuth.available(LocalContext.current), onClick = onSignIn,
            colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet), shape = RoundedCornerShape(50),
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { Text(stringResource(R.string.profile_signin_google), fontSize = 18.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun ClaimHandle(me: ProfileAccount, busy: Boolean, onSave: (String, String) -> Unit) {
    var handle by remember { mutableStateOf("") }
    var name by remember(me.id) { mutableStateOf(me.name) }
    Column(Modifier.padding(horizontal = 20.dp, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(stringResource(R.string.profile_claim_title), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.profile_claim_body), color = Color.White.copy(alpha = 0.72f))
        OutlinedTextField(
            handle, { handle = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' || c == '.' }.take(20) },
            label = { Text(stringResource(R.string.profile_handle)) }, prefix = { Text("@") },
            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(name, { name = it.take(50) }, label = { Text(stringResource(R.string.profile_name)) },
            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
        Button(
            enabled = !busy && handle.length >= 3, onClick = { onSave(handle, name) },
            colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet), shape = RoundedCornerShape(50),
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) { Text(stringResource(R.string.profile_continue), fontSize = 18.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun ProfileView(
    /** How far the page starts below the screen's top, which the banner runs up into. */
    top: androidx.compose.ui.unit.Dp,
    handle: String,
    mine: Boolean,
    accounts: List<ProfileAccount>,
    active: ProfileAccount,
    onEdit: () -> Unit,
    onManage: () -> Unit,
    onFind: () -> Unit,
    onPeople: (String, String) -> Unit,
    onPlaylist: (String, String) -> Unit,
    onSwitch: (ProfileAccount) -> Unit,
    onAddAccount: () -> Unit,
    onSignOut: () -> Unit,
    onOpenSettings: () -> Unit,
    onFriends: () -> Unit,
    onMessages: () -> Unit,
    onChat: (String) -> Unit,
    run: (suspend () -> Unit) -> Unit,
) {
    val context = LocalContext.current
    var view by remember(handle, active.id) { mutableStateOf<JSONObject?>(null) }
    var missing by remember(handle) { mutableStateOf(false) }
    LaunchedEffect(handle, active.id, active.avatar, active.name) {
        view = try {
            if (mine) ProfileClient.me(context) else ProfileClient.profile(context, handle)
        } catch (e: CancellationException) { throw e } catch (e: Exception) { missing = true; null }
    }
    val v = view
    if (v == null) {
        Text(
            if (missing) stringResource(R.string.profile_not_found) else stringResource(R.string.souls_loading),
            color = SoulsLavender, modifier = Modifier.padding(20.dp),
        )
        return
    }
    val shown = v.optString("handle")
    // Banner, run up to the screen's top edge, then the photo over its lower edge.
    // 16:9, the shape the banner is stored in, so the picture is shown whole.
    val bannerHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * 9 / 16).dp
    Box(Modifier.fullBleed(0.dp).bleedUp(top).height(bannerHeight + 66.dp)) {
        Box(
            Modifier.fillMaxWidth().height(bannerHeight)
                .background(Brush.linearGradient(listOf(Color(0xFF2E1065), SoulsViolet, Color(0xFFDB2777)))),
        ) {
            v.optString("banner").takeIf { it.isNotBlank() }?.let {
                AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
        }
        Box(
            Modifier.padding(start = 20.dp).align(Alignment.BottomStart).size(116.dp).clip(CircleShape)
                .border(4.dp, SoulsInk, CircleShape)
                .background(Brush.linearGradient(listOf(SoulsViolet, Color(0xFFDB2777)))),
            contentAlignment = Alignment.Center,
        ) {
            val avatar = v.optString("avatar")
            if (avatar.isNotBlank()) AsyncImage(model = avatar, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Text(v.optString("name").ifBlank { shown }.take(1).uppercase(), color = Color.White, fontSize = 44.sp, fontWeight = FontWeight.Black)
        }
    }
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(v.optString("name").ifBlank { "@$shown" }, color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("@$shown", color = Color.White.copy(alpha = 0.6f), fontSize = 16.sp)
        v.optString("bio").takeIf { it.isNotBlank() }?.let { Text(it, color = Color.White, fontSize = 16.sp) }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(
                pluralStringResource(R.plurals.profile_followers, v.optInt("followers"), v.optInt("followers")),
                color = Color.White, modifier = Modifier.clickable { onPeople(shown, "followers") },
            )
            Text(
                stringResource(R.string.profile_following_count, v.optInt("following")),
                color = Color.White, modifier = Modifier.clickable { onPeople(shown, "following") },
            )
        }
        ListeningNow(mine, shown, v.optJSONObject("now_playing"))
    }
    Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (mine) {
            OutlinedButton(onClick = onEdit, shape = RoundedCornerShape(50)) { Text(stringResource(R.string.profile_edit), color = Color.White) }
            OutlinedButton(onClick = onFind, shape = RoundedCornerShape(50)) {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.profile_find), color = Color.White)
            }
        } else {
            val following = v.optBoolean("following_them")
            Button(
                onClick = { run { view = ProfileClient.follow(context, shown, !following) } },
                colors = ButtonDefaults.buttonColors(containerColor = if (following) SoulsRaised else SoulsViolet),
                shape = RoundedCornerShape(50),
            ) { Text(stringResource(if (following) R.string.profile_following_button else R.string.profile_follow)) }
            OutlinedButton(onClick = { onChat(shown) }, shape = RoundedCornerShape(50)) {
                Text(stringResource(R.string.messages_send_message), color = Color.White)
            }
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = {
            val send = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                .putExtra(android.content.Intent.EXTRA_TEXT, "https://lyner.pages.dev/@$shown")
            context.startActivity(android.content.Intent.createChooser(send, null))
        }) { Icon(Icons.Rounded.Share, contentDescription = stringResource(R.string.share), tint = SoulsLavender) }
    }

    Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.profile_playlists), color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        if (mine) TextButton(onClick = onManage) { Text(stringResource(R.string.profile_manage), color = SoulsLavender) }
    }
    val lists = v.optJSONArray("playlists") ?: JSONArray()
    if (lists.length() == 0) {
        Text(
            stringResource(if (mine) R.string.profile_no_playlists_mine else R.string.profile_no_playlists),
            color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(horizontal = 20.dp),
        )
    }
    for (i in 0 until lists.length()) {
        val p = lists.getJSONObject(i)
        PlaylistRow(p.optString("cover"), p.optString("title"), pluralStringResource(R.plurals.souls_song_count, p.optInt("count"), p.optInt("count"))) {
            onPlaylist(shown, p.optString("id"))
        }
    }

    if (mine) {
        // Friends and Messages, right under the profile.
        Row(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onFriends, shape = RoundedCornerShape(50)) { Text(stringResource(R.string.friends_title), color = Color.White) }
            OutlinedButton(onClick = onMessages, shape = RoundedCornerShape(50)) { Text(stringResource(R.string.messages_title), color = Color.White) }
        }
        FollowedPlaylists(onOpenPlaylist = onPlaylist)
        Spacer(Modifier.height(10.dp))
        // The profiles on this phone, kept small in a box of their own.
        Column(
            Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(SoulsSurface)
                .padding(vertical = 8.dp),
        ) {
            Text(
                stringResource(R.string.profile_accounts), color = Color.White.copy(alpha = 0.7f), fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            accounts.forEach { account ->
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = account.id != active.id) { onSwitch(account) }.padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MemberFaces(listOf(account.avatar to account.name.ifBlank { account.handle.orEmpty() }), size = 30.dp)
                    Text(
                        account.handle?.let { "@$it" } ?: account.name, color = Color.White, fontSize = 15.sp,
                        modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (account.id == active.id) Text("✓", color = SoulsLavender, fontSize = 15.sp)
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = onAddAccount) { Text(stringResource(R.string.profile_add_account), color = SoulsLavender, fontSize = 14.sp) }
                TextButton(onClick = onSignOut) { Text(stringResource(R.string.profile_sign_out), color = SoulsError, fontSize = 14.sp) }
            }
        }
        TextButton(onClick = onOpenSettings, modifier = Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.settings), color = SoulsLavender) }
    }
}

@Composable
private fun PlaylistRow(cover: String, title: String, subtitle: String, trailing: (@Composable () -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SoulsArtwork(cover, Modifier.size(64.dp), corner = 8.dp)
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing?.invoke()
    }
}

@Composable
private fun EditProfile(me: ProfileAccount, busy: Boolean, top: androidx.compose.ui.unit.Dp, run: (suspend () -> Unit) -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    var view by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(Unit) { view = runCatching { ProfileClient.me(context) }.getOrNull() }
    val v = view ?: return
    var handle by remember { mutableStateOf(v.optString("handle")) }
    var name by remember { mutableStateOf(v.optString("name")) }
    var bio by remember { mutableStateOf(v.optString("bio")) }
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) run { view = ProfileClient.setImage(context, "avatar", uri) }
    }
    val bannerPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) run { view = ProfileClient.setImage(context, "banner", uri) }
    }
    val bannerHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * 9 / 16).dp
    Box(Modifier.fullBleed(0.dp).bleedUp(top).height(bannerHeight + 66.dp)) {
        Box(
            Modifier.fillMaxWidth().height(bannerHeight).clickable(enabled = !busy) { bannerPicker.launch("image/*") }
                .background(Brush.linearGradient(listOf(Color(0xFF2E1065), SoulsViolet, Color(0xFFDB2777)))),
            contentAlignment = Alignment.Center,
        ) {
            view?.optString("banner")?.takeIf { it.isNotBlank() }?.let {
                AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Icon(Icons.Rounded.CameraAlt, contentDescription = stringResource(R.string.profile_change_banner), tint = Color.White)
        }
        Box(
            Modifier.padding(start = 20.dp).align(Alignment.BottomStart).size(116.dp).clip(CircleShape)
                .border(4.dp, SoulsInk, CircleShape).background(SoulsRaised)
                .clickable(enabled = !busy) { avatarPicker.launch("image/*") },
            contentAlignment = Alignment.Center,
        ) {
            view?.optString("avatar")?.takeIf { it.isNotBlank() }?.let {
                AsyncImage(model = it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            }
            Icon(Icons.Rounded.CameraAlt, contentDescription = stringResource(R.string.profile_change_photo), tint = Color.White)
        }
    }
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(name, { name = it.take(50) }, label = { Text(stringResource(R.string.profile_name)) },
            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(
            handle, { handle = it.lowercase().filter { c -> c.isLetterOrDigit() || c == '_' || c == '.' }.take(20) },
            label = { Text(stringResource(R.string.profile_handle)) }, prefix = { Text("@") },
            singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(bio, { bio = it.take(160) }, label = { Text(stringResource(R.string.profile_bio)) },
            enabled = !busy, modifier = Modifier.fillMaxWidth(), minLines = 2)
        Button(
            enabled = !busy && handle.length >= 3,
            onClick = { run { ProfileClient.update(context, handle, name, bio); onDone() } },
            colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet), shape = RoundedCornerShape(50),
            modifier = Modifier.fillMaxWidth().height(52.dp),
        ) { Text(stringResource(R.string.souls_save), fontWeight = FontWeight.Bold) }
        if (v.optString("avatar").contains("/api/profiles/img/")) {
            TextButton(enabled = !busy, onClick = { run { view = ProfileClient.setImage(context, "avatar", null) } }) {
                Text(stringResource(R.string.profile_remove_photo), color = SoulsLavender)
            }
        }
        if (v.optString("banner").isNotBlank()) {
            TextButton(enabled = !busy, onClick = { run { view = ProfileClient.setImage(context, "banner", null) } }) {
                Text(stringResource(R.string.profile_remove_banner), color = SoulsLavender)
            }
        }
    }
}

@Composable
private fun ManagePlaylists(me: ProfileAccount, playlists: List<ShelfItem>, busy: Boolean, run: (suspend () -> Unit) -> Unit) {
    val context = LocalContext.current
    var published by remember { mutableStateOf<Set<String>?>(null) }
    LaunchedEffect(me.id) {
        published = runCatching {
            val lists = ProfileClient.me(context).optJSONArray("playlists") ?: JSONArray()
            (0 until lists.length()).map { lists.getJSONObject(it).optString("id") }.toSet()
        }.getOrNull()
    }
    Text(stringResource(R.string.profile_manage_title), color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp))
    Text(stringResource(R.string.profile_manage_body), color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(horizontal = 20.dp))
    val shown = published ?: return
    // The listener's playlists, Souls and collaborative ones included; not the
    // automatic Liked songs, nor anything only on this phone.
    val own = playlists.filter { item ->
        val id = item.browseId ?: return@filter false
        !id.startsWith("local:") && id.removePrefix("VL") != "LM"
    }.distinctBy { it.browseId }
    if (own.isEmpty()) Text(stringResource(R.string.profile_no_playlists_mine), color = Color.White.copy(alpha = 0.6f), modifier = Modifier.padding(horizontal = 20.dp))
    own.forEach { item ->
        val id = ProfileClient.publicId(item.browseId!!)
        val on = id in shown
        PlaylistRow(
            item.thumbnailUrl.orEmpty(), item.title,
            stringResource(if (on) R.string.profile_public else R.string.profile_private),
            trailing = {
                Icon(if (on) Icons.Rounded.Public else Icons.Rounded.Lock, contentDescription = null, tint = SoulsLavender, modifier = Modifier.size(18.dp))
                Switch(
                    checked = on, enabled = !busy,
                    colors = SwitchDefaults.colors(checkedTrackColor = SoulsViolet),
                    onCheckedChange = { want ->
                        run {
                            if (want) {
                                val (songs, cover) = playlistToPublish(context, item)
                                ProfileClient.publish(context, item.browseId!!, item.title, cover, songs)
                                published = shown + id
                            } else {
                                ProfileClient.unpublish(context, item.browseId!!)
                                published = shown - id
                            }
                        }
                    },
                )
            },
            onClick = {},
        )
    }
}

@Composable
private fun FindPeople(onOpen: (String) -> Unit) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var found by remember { mutableStateOf(JSONArray()) }
    LaunchedEffect(query) {
        if (query.trim().length < 2) { found = JSONArray(); return@LaunchedEffect }
        kotlinx.coroutines.delay(300)
        found = runCatching { ProfileClient.search(context, query) }.getOrDefault(JSONArray())
    }
    OutlinedTextField(
        query, { query = it.take(30) }, label = { Text(stringResource(R.string.profile_find)) }, singleLine = true,
        leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
    )
    PeopleRows(found, onOpen)
}

@Composable
private fun PeopleList(handle: String, which: String, onOpen: (String) -> Unit) {
    val context = LocalContext.current
    var people by remember { mutableStateOf<JSONArray?>(null) }
    LaunchedEffect(handle, which) { people = runCatching { ProfileClient.people(context, handle, which) }.getOrDefault(JSONArray()) }
    Text(
        stringResource(if (which == "followers") R.string.profile_followers_title else R.string.profile_following_title),
        color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp),
    )
    PeopleRows(people ?: return, onOpen)
}

@Composable
private fun PeopleRows(people: JSONArray, onOpen: (String) -> Unit) {
    for (i in 0 until people.length()) {
        val p = people.getJSONObject(i)
        val handle = p.optString("handle")
        Row(
            Modifier.fillMaxWidth().clickable { onOpen(handle) }.padding(horizontal = 20.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MemberFaces(listOf(p.optString("avatar") to p.optString("name").ifBlank { handle }), size = 48.dp)
            Column(Modifier.weight(1f)) {
                Text(p.optString("name").ifBlank { "@$handle" }, color = Color.White, fontSize = 17.sp)
                Text("@$handle", color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp)
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = SoulsLavender)
        }
    }
}

@Composable
private fun PublicPlaylist(handle: String, id: String, mine: Boolean, onPlay: (List<Song>, Int) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var playlist by remember { mutableStateOf<JSONObject?>(null) }
    var followingIt by remember(handle, id) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(handle, id) { playlist = runCatching { ProfileClient.playlist(context, handle, id) }.getOrNull() }
    LaunchedEffect(handle, id, mine) {
        if (!mine) followingIt = runCatching { ProfileClient.followsPlaylist(context, handle, id) }.getOrNull()
    }
    val p = playlist ?: return
    val songs = ProfileClient.songs(p)
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.fullBleed(20.dp).height(320.dp), contentAlignment = Alignment.Center) {
            SoulsArtwork(p.optString("cover"), Modifier.size(236.dp), corner = 10.dp)
        }
        Text(p.optString("title"), color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text("@$handle • " + pluralStringResource(R.plurals.souls_song_count, songs.size, songs.size), color = SoulsLavender)
        Button(
            onClick = {
                if (songs.isNotEmpty()) {
                    com.music.bitchord.playback.QueueShuffle.disableForNextQueue()
                    onPlay(songs, 0)
                }
            }, enabled = songs.isNotEmpty(),
            colors = ButtonDefaults.buttonColors(containerColor = SoulsViolet), shape = RoundedCornerShape(50),
        ) { Text(stringResource(R.string.souls_play)) }
        followingIt?.let { on ->
            OutlinedButton(
                onClick = {
                    scope.launch {
                        followingIt = runCatching { ProfileClient.followPlaylist(context, handle, id, !on) }.getOrDefault(on)
                    }
                },
                shape = RoundedCornerShape(50),
            ) { Text(stringResource(if (on) R.string.playlist_following else R.string.playlist_follow), color = Color.White) }
        }
        songs.forEachIndexed { i, song ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onPlay(songs, i) }.padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SoulsArtwork(song.thumbnailUrl.orEmpty(), Modifier.size(52.dp), corner = 8.dp)
                Column(Modifier.weight(1f)) {
                    Text(song.title, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(song.artist, color = SoulsLavender, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * The songs and the cover a playlist is published with: YouTube's own for a
 * Library playlist; for a Souls or collaborative one, what its server holds now.
 */
private suspend fun playlistToPublish(context: android.content.Context, item: ShelfItem): Pair<List<Song>, String?> {
    val id = item.browseId!!
    fun firstHttps(playlist: JSONObject?): String? {
        val art = playlist?.optString("artwork").orEmpty()
        // A gallery picture goes up with the playlist, so the profile shows it too.
        if (art.startsWith("https://") || art.startsWith("data:image/")) return art
        val tracks = playlist?.optJSONArray("tracks") ?: return null
        return (0 until tracks.length()).firstNotNullOfOrNull { i -> tracks.optJSONObject(i)?.optString("artwork")?.takeIf { it.startsWith("https://") } }
    }
    return when {
        id.startsWith(com.music.bitchord.data.souls.SoulsClient.LIBRARY_PREFIX) -> {
            val member = com.music.bitchord.data.souls.SoulsClient.members(context)
                .first { com.music.bitchord.data.souls.SoulsClient.libraryId(it) == id }
            val playlist = com.music.bitchord.data.souls.SoulsClient.get(member).optJSONObject("playlist")
            (playlist?.let { com.music.bitchord.data.souls.SoulsClient.songs(it) }.orEmpty()) to firstHttps(playlist)
        }
        id.startsWith(com.music.bitchord.data.souls.GroupsClient.LIBRARY_PREFIX) -> {
            val group = com.music.bitchord.data.souls.GroupsClient.list(context)
                .first { com.music.bitchord.data.souls.GroupsClient.libraryId(it) == id }
            val playlist = com.music.bitchord.data.souls.GroupsClient.get(group).optJSONObject("playlist")
            (playlist?.let { com.music.bitchord.data.souls.SoulsClient.songs(it) }.orEmpty()) to firstHttps(playlist)
        }
        else -> YtMusicRepository.allSongs(id).getOrThrow() to item.thumbnailUrl
    }
}


/**
 * "Listening now" under the counts: on your own profile straight from the
 * player, so it changes with the song; on someone else's, asked again every
 * 20 seconds. No box around it, and the song cross-fades as it changes.
 */
@Composable
private fun ListeningNow(mine: Boolean, handle: String, first: JSONObject?) {
    val context = LocalContext.current
    val local by NowPlayingReport.current.collectAsState()
    val playing by NowPlayingReport.playing.collectAsState()
    var remote by remember(handle) { mutableStateOf(ProfileClient.songOf(first)) }
    LaunchedEffect(handle, mine) {
        if (mine) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(20_000)
            runCatching { ProfileClient.profile(context, handle) }.getOrNull()?.let {
                remote = ProfileClient.songOf(it.optJSONObject("now_playing"))
            }
        }
    }
    val song = if (mine) local?.takeIf { playing && NowPlayingReport.enabled(context) } else remote
    androidx.compose.animation.AnimatedContent(
        targetState = song,
        contentKey = { it?.videoId },
        transitionSpec = {
            androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(350)) togetherWith
                androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(250))
        },
        label = "listeningNow",
    ) { s ->
        if (s == null) return@AnimatedContent
        Row(
            Modifier.padding(top = 2.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SoulsArtwork(s.thumbnailUrl.orEmpty(), Modifier.size(36.dp), corner = 6.dp)
            Column {
                Text(stringResource(R.string.friends_listening_now), color = Color(0xFF34D399), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Text(s.title + " • " + s.artist, color = Color.White, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
