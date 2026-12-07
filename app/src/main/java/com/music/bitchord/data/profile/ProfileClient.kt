package com.music.bitchord.data.profile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import com.music.bitchord.auth.EncryptedPrefs
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.souls.SoulsClient
import com.music.bitchord.data.souls.SoulsServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** One Lyner profile signed in on this phone. */
internal data class ProfileAccount(
    val session: String,
    val id: String,
    val handle: String? = null,
    val name: String = "",
    val avatar: String = "",
)

/**
 * Lyner profiles (site/lib/profiles.js): sign in with the Google account,
 * an @handle, a photo and a banner, followers, and the playlists made public.
 * More than one profile can be signed in; one is active at a time.
 */
internal object ProfileClient {
    val accounts = MutableStateFlow<List<ProfileAccount>>(emptyList())
    val active = MutableStateFlow<ProfileAccount?>(null)

    /** A profile someone asked to see (a link, a face tapped), by handle. */
    val openRequest = MutableStateFlow<String?>(null)

    private fun prefs(context: Context) = EncryptedPrefs.openSecure(context, "lyner_profile")
        ?: error("Armazenamento seguro indisponível")

    private fun origin(context: Context) = SoulsServer.origin(context) ?: error("Servidor indisponível")

    suspend fun load(context: Context) = withContext(Dispatchers.IO) {
        val p = prefs(context)
        val list = JSONArray(p.getString("accounts", "[]")).let { a ->
            (0 until a.length()).mapNotNull { i ->
                a.optJSONObject(i)?.let {
                    val session = it.optString("session"); val id = it.optString("id")
                    if (session.isEmpty() || id.isEmpty()) null
                    else ProfileAccount(session, id, it.optString("handle").ifBlank { null }, it.optString("name"), it.optString("avatar"))
                }
            }
        }
        accounts.value = list
        active.value = list.firstOrNull { it.id == p.getString("active", null) } ?: list.firstOrNull()
    }

    private suspend fun save(context: Context, list: List<ProfileAccount>, activeId: String?) = withContext(Dispatchers.IO) {
        val a = JSONArray().apply {
            list.forEach {
                put(JSONObject().put("session", it.session).put("id", it.id).put("handle", it.handle ?: "")
                    .put("name", it.name).put("avatar", it.avatar))
            }
        }
        check(prefs(context).edit().putString("accounts", a.toString()).putString("active", activeId).commit())
        accounts.value = list
        active.value = list.firstOrNull { it.id == activeId } ?: list.firstOrNull()
    }

    /** Keeps the stored copy of a profile in step with what the server just said. */
    private suspend fun remember(context: Context, session: String, view: JSONObject): ProfileAccount {
        val updated = ProfileAccount(
            session = session,
            id = view.getString("id"),
            handle = view.optString("handle").takeIf { it.isNotBlank() && it != "null" },
            name = view.optString("name"),
            avatar = view.optString("avatar"),
        )
        val list = accounts.value.toMutableList()
        val at = list.indexOfFirst { it.id == updated.id }
        if (at >= 0) list[at] = updated else list.add(updated)
        save(context, list, active.value?.id ?: updated.id)
        return updated
    }

    /** Signs in with a Google access token (the Drive backup's grant) and makes that profile active. */
    suspend fun signIn(context: Context, googleToken: String): ProfileAccount {
        val r = SoulsClient.request(origin(context), "/api/profiles/session", "POST", JSONObject().put("google", googleToken))
        val session = r.getString("session")
        val account = remember(context, session, r.getJSONObject("profile"))
        save(context, accounts.value, account.id)
        return account
    }

    suspend fun switchTo(context: Context, id: String) = save(context, accounts.value, id)

    /**
     * Brings the profile back on its own: the profile belongs to the Google
     * account, so a phone that already has the Drive grant (the backup's, or
     * one left from before a reinstall) signs in without asking. Shows nothing:
     * when Google wants a screen, the profile page offers the button instead.
     */
    suspend fun autoSignIn(context: Context) {
        if (accounts.value.isNotEmpty()) return
        val account = com.music.bitchord.data.backup.DriveBackup.settings.value.account
        val outcome = runCatching { com.music.bitchord.data.backup.DriveAuth.authorize(context, account) }.getOrNull()
        if (outcome is com.music.bitchord.data.backup.DriveAuth.Outcome.Granted) {
            runCatching { signIn(context, outcome.accessToken) }
        }
    }

    suspend fun signOut(context: Context, account: ProfileAccount) {
        runCatching { SoulsClient.request(origin(context), "/api/profiles/session", "DELETE", token = account.session) }
        val rest = accounts.value.filterNot { it.id == account.id }
        save(context, rest, rest.firstOrNull()?.id)
    }

    suspend fun deleteProfile(context: Context, account: ProfileAccount) {
        SoulsClient.request(origin(context), "/api/profiles/me", "DELETE", token = account.session)
        val rest = accounts.value.filterNot { it.id == account.id }
        save(context, rest, rest.firstOrNull()?.id)
    }

    private fun token() = active.value?.session

    suspend fun me(context: Context): JSONObject {
        val account = active.value ?: error("Sem perfil")
        val view = SoulsClient.request(origin(context), "/api/profiles/me", token = account.session)
        remember(context, account.session, view)
        return view
    }

    suspend fun update(context: Context, handle: String, name: String, bio: String): JSONObject {
        val account = active.value ?: error("Sem perfil")
        val body = JSONObject().put("handle", handle.trim()).put("name", name.trim()).put("bio", bio.trim())
        val view = SoulsClient.request(origin(context), "/api/profiles/me", "PUT", body, account.session)
        remember(context, account.session, view)
        return view
    }

    /** Sets the photo or the banner from a picture on the phone, scaled and recompressed to fit. */
    suspend fun setImage(context: Context, kind: String, uri: Uri?): JSONObject {
        val account = active.value ?: error("Sem perfil")
        val data = uri?.let { encodeImage(context, it, if (kind == "avatar") 640 to 640 else 1600 to 900) } ?: ""
        val view = SoulsClient.request(origin(context), "/api/profiles/me/$kind", "PUT", JSONObject().put("image", data), account.session)
        remember(context, account.session, view)
        return view
    }

    suspend fun profile(context: Context, handle: String): JSONObject =
        SoulsClient.request(origin(context), "/api/profiles/@" + Uri.encode(handle), token = token())

    suspend fun follow(context: Context, handle: String, on: Boolean): JSONObject =
        SoulsClient.request(origin(context), "/api/profiles/@" + Uri.encode(handle) + "/follow", if (on) "POST" else "DELETE", token = token())

    suspend fun people(context: Context, handle: String, which: String): JSONArray =
        SoulsClient.request(origin(context), "/api/profiles/@" + Uri.encode(handle) + "/" + which, token = token()).optJSONArray("people") ?: JSONArray()

    suspend fun search(context: Context, query: String): JSONArray =
        SoulsClient.request(origin(context), "/api/profiles/search?q=" + Uri.encode(query.trim()), token = token())
            .optJSONArray("people") ?: JSONArray()

    suspend fun playlist(context: Context, handle: String, id: String): JSONObject =
        SoulsClient.request(origin(context), "/api/profiles/@" + Uri.encode(handle) + "/playlists/" + Uri.encode(id), token = token())

    /** Makes a playlist public on the profile, with the songs it has now. */
    suspend fun publish(context: Context, id: String, title: String, cover: String?, songs: List<Song>) {
        val tracks = JSONArray().apply {
            songs.filter { Regex("[A-Za-z0-9_-]{11}").matches(it.videoId) }.distinctBy { it.videoId }.take(200).forEach {
                put(JSONObject().put("id", it.videoId).put("title", it.title.take(200).ifBlank { "?" }).put("artist", it.artist.take(200))
                    .put("artwork", SoulsClient.safeArtwork(it.thumbnailUrl)))
            }
        }
        val body = JSONObject().put("title", title.take(150)).put("cover", SoulsClient.safeArtwork(cover)).put("tracks", tracks)
        SoulsClient.request(origin(context), "/api/profiles/me/playlists/" + Uri.encode(publicId(id)), "PUT", body, token())
    }

    suspend fun unpublish(context: Context, id: String) {
        SoulsClient.request(origin(context), "/api/profiles/me/playlists/" + Uri.encode(publicId(id)), "DELETE", token = token())
    }

    /** A playlist's id as the profile keeps it: YouTube's, without the page prefix. */
    fun publicId(browseId: String): String = when {
        // Souls and collaborative playlists: their server id, which is unique and short enough.
        browseId.startsWith("souls:") -> "souls-" + browseId.substringAfterLast('|').take(48)
        browseId.startsWith("group:") -> "group-" + browseId.substringAfterLast('|').take(48)
        else -> browseId.removePrefix("VL").filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(80)
    }

    /** Songs from a public playlist, ready to play. */
    fun songs(playlist: JSONObject): List<Song> {
        val a = playlist.optJSONArray("tracks") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val t = a.optJSONObject(i) ?: return@mapNotNull null
            Song(
                videoId = t.optString("id"),
                title = t.optString("title"),
                artist = t.optString("artist"),
                thumbnailUrl = t.optString("artwork").takeIf { it.startsWith("https://") },
            )
        }
    }

    /** A picture from the phone as a JPEG data URL no larger than [box], under the server's 512 KB. */
    private suspend fun encodeImage(context: Context, uri: Uri, box: Pair<Int, Int>): String = withContext(Dispatchers.IO) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Imagem ilegível" }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= box.first && bounds.outHeight / (sample * 2) >= box.second) sample *= 2
        val decoded = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("Imagem ilegível")
        // Cropped to the box's shape from the middle, then scaled down to it.
        val target = box.first.toFloat() / box.second
        val w = decoded.width; val h = decoded.height
        val (cw, ch) = if (w.toFloat() / h > target) (h * target).toInt() to h else w to (w / target).toInt()
        val cropped = Bitmap.createBitmap(decoded, (w - cw) / 2, (h - ch) / 2, cw, ch)
        val scaled = if (cw > box.first) Bitmap.createScaledBitmap(cropped, box.first, box.second, true) else cropped
        var quality = 88
        var bytes: ByteArray
        do {
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
            bytes = out.toByteArray()
            quality -= 10
        } while (bytes.size > 480 * 1024 && quality > 30)
        "data:image/jpeg;base64," + Base64.encodeToString(bytes, Base64.NO_WRAP)
    }
}
