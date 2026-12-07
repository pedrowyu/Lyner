package com.music.bitchord.data.souls

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.music.bitchord.auth.EncryptedPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** One collaborative playlist this phone belongs to. */
internal data class GroupMembership(
    val origin: String,
    val id: String,
    val token: String,
    val invite: String,
    /** The playlist's name as last seen, to label the list. */
    val title: String = "",
)

internal data class GroupInvite(val origin: String, val secret: String)

/** Invitation links: https://<site>/grupo#<secret>, or bitchord://group?server=…#<secret> from the page. */
internal object GroupLinks {
    val pending = MutableStateFlow<GroupInvite?>(null)

    fun parse(value: String): GroupInvite? = runCatching {
        val u = Uri.parse(value.trim())
        val server = when {
            u.scheme == "bitchord" && u.host == "group" -> u.getQueryParameter("server")
            u.scheme == "https" && (u.path == "/grupo" || u.path == "/grupo.html") -> "https://" + u.encodedAuthority
            else -> null
        }
        val base = SoulsLinks.origin(server.orEmpty()) ?: return null
        val secret = u.fragment.orEmpty()
        if (!Regex("[a-f0-9]{64}").matches(secret)) return null
        GroupInvite(base, secret)
    }.getOrNull()

    fun consume(intent: Intent?): Boolean {
        if (intent?.action != Intent.ACTION_VIEW || intent.getBooleanExtra("groupConsumed", false)) return false
        val invite = parse(intent.dataString.orEmpty()) ?: return false
        intent.putExtra("groupConsumed", true)
        pending.value = invite
        return true
    }

    fun url(g: GroupMembership) = g.origin + "/grupo#" + g.invite
}

/**
 * The collaborative playlists API (site/lib/groups.js): the same server and
 * secure storage as Souls, with as many members as the playlist allows.
 */
internal object GroupsClient {
    private fun prefs(context: Context) = EncryptedPrefs.openSecure(context, "souls_credentials")
        ?: error("Armazenamento seguro indisponível")

    /** Ticks whenever the list changes, so the screens and the Library reload it. */
    val changed = MutableStateFlow(0)

    /** A playlist the Library asked the screen to open, by [libraryId]. */
    val openRequest = MutableStateFlow<String?>(null)
    const val LIBRARY_PREFIX = "group:"
    fun libraryId(g: GroupMembership) = LIBRARY_PREFIX + g.origin + "|" + g.id

    suspend fun list(context: Context): List<GroupMembership> = withContext(Dispatchers.IO) {
        val a = JSONArray(prefs(context).getString("groups", "[]"))
        (0 until a.length()).mapNotNull { i ->
            a.optJSONObject(i)?.let {
                val origin = it.optString("origin"); val id = it.optString("id"); val token = it.optString("token")
                if (origin.isEmpty() || id.isEmpty() || token.isEmpty()) null
                else GroupMembership(origin, id, token, it.optString("invite"), it.optString("title"))
            }
        }
    }

    private suspend fun save(context: Context, list: List<GroupMembership>) = withContext(Dispatchers.IO) {
        val a = JSONArray().apply {
            list.forEach {
                put(JSONObject().put("origin", it.origin).put("id", it.id).put("token", it.token)
                    .put("invite", it.invite).put("title", it.title))
            }
        }
        check(prefs(context).edit().putString("groups", a.toString()).commit())
        changed.value = changed.value + 1
    }

    private fun member(name: String, avatar: String?) = JSONObject().put("name", name.trim().take(30).ifBlank { "Lyner" })
        .apply { SoulsClient.avatarOf(avatar).takeIf { it.isNotEmpty() }?.let { put("avatar", it) } }

    suspend fun create(context: Context, origin: String, title: String, name: String, avatar: String?): GroupMembership {
        val body = JSONObject().put("title", title.trim().take(70)).put("member", member(name, avatar))
        val r = SoulsClient.request(origin, "/api/groups", "POST", body)
        val g = GroupMembership(origin, r.getJSONObject("view").getString("id"), r.getString("token"), r.getString("invite"), title.trim())
        save(context, list(context).filterNot { it.id == g.id && it.origin == g.origin } + g)
        return g
    }

    suspend fun join(context: Context, invite: GroupInvite, name: String, avatar: String?): GroupMembership {
        val body = JSONObject().put("invite", invite.secret).put("member", member(name, avatar))
        val r = SoulsClient.request(invite.origin, "/api/groups/join", "POST", body)
        val view = r.getJSONObject("view")
        val g = GroupMembership(invite.origin, view.getString("id"), r.getString("token"), invite.secret,
            view.optJSONObject("playlist")?.optString("title").orEmpty())
        save(context, list(context).filterNot { it.id == g.id && it.origin == g.origin } + g)
        return g
    }

    suspend fun get(g: GroupMembership) = SoulsClient.request(g.origin, "/api/groups/" + g.id, token = g.token)
    suspend fun edit(g: GroupMembership, playlist: JSONObject) =
        SoulsClient.request(g.origin, "/api/groups/" + g.id + "/playlist", "PUT", playlist, g.token)
    suspend fun setMe(g: GroupMembership, name: String, avatar: String?) =
        SoulsClient.request(g.origin, "/api/groups/" + g.id + "/me", "PUT", member(name, avatar), g.token)

    /** Keeps the list's label in step with the playlist's name. */
    suspend fun remember(context: Context, g: GroupMembership, title: String): GroupMembership {
        val clean = title.trim().take(70)
        if (clean.isEmpty() || clean == g.title) return g
        val updated = g.copy(title = clean)
        save(context, list(context).map { if (it.id == g.id && it.origin == g.origin) updated else it })
        return updated
    }

    suspend fun leave(context: Context, g: GroupMembership) {
        try {
            SoulsClient.request(g.origin, "/api/groups/" + g.id, "DELETE", token = g.token)
        } catch (e: SoulsHttpException) {
            if (e.status != 404) throw e
        }
        save(context, list(context).filterNot { it.id == g.id && it.origin == g.origin })
    }
}
