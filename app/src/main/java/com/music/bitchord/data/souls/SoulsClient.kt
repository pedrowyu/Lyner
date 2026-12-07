package com.music.bitchord.data.souls

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.music.bitchord.auth.EncryptedPrefs
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.stats.ListeningStats
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.Locale

internal class SoulsHttpException(val status: Int) : IllegalStateException("Souls: HTTP $status")

internal data class SoulsInvite(val origin: String, val secret: String)
internal data class SoulsMember(
    val origin: String,
    val id: String,
    val token: String,
    val invite: String = "",
    /** The two names as last shown by the service, kept only to label the list. */
    val label: String = "",
)

internal object SoulsLinks {
    val pending = MutableStateFlow<SoulsInvite?>(null)
    fun origin(value: String): String? = runCatching {
        val u = URI(value.trim().trimEnd('/'))
        require(u.scheme == "https" && !u.host.isNullOrBlank() && u.userInfo == null &&
            u.rawQuery == null && u.rawFragment == null && u.path.isNullOrEmpty())
        u.toASCIIString()
    }.getOrNull()
    fun parse(value: String): SoulsInvite? = runCatching {
        val u = Uri.parse(value.trim())
        val server = when {
            u.scheme == "bitchord" && u.host == "souls" -> u.getQueryParameter("server")
            u.scheme == "https" && u.path == "/souls" -> "https://" + u.encodedAuthority
            else -> null
        }
        val base = origin(server.orEmpty()) ?: return null
        val secret = u.fragment.orEmpty()
        if (!Regex("[a-f0-9]{64}").matches(secret)) return null
        SoulsInvite(base, secret)
    }.getOrNull()
    fun consume(intent: Intent?): Boolean {
        if (intent?.action != Intent.ACTION_VIEW || intent.getBooleanExtra("soulsConsumed", false)) return false
        val invite = parse(intent.dataString.orEmpty()) ?: return false
        intent.putExtra("soulsConsumed", true)
        pending.value = invite
        return true
    }
    fun url(member: SoulsMember) = member.origin + "/souls#" + member.invite
}

internal object SoulsClient {
    private val catalogId = Regex("[A-Za-z0-9_-]{11}")
    private fun art(value: String?): String {
        val u = runCatching { URI(value.orEmpty()) }.getOrNull() ?: return ""
        return if (u.scheme == "https" && u.userInfo == null && u.host in
            listOf("i.ytimg.com","lh3.googleusercontent.com","yt3.ggpht.com","yt3.googleusercontent.com")) u.toASCIIString() else ""
    }
    fun safeArtwork(value: String?) = art(value)

    fun track(song: Song): JSONObject {
        require(catalogId.matches(song.videoId))
        return JSONObject().put("id", song.videoId).put("title", song.title.take(120))
            .put("artist", song.artist.take(120)).put("artwork", art(song.thumbnailUrl))
            .put("weight", 0).put("source", "added")
    }

    suspend fun profile(name: String, avatar: String? = null): JSONObject = withContext(Dispatchers.IO) {
        val buckets = ListeningStats.exportAll()
        val tracks = buckets.flatMap { it.tracks }.filter { catalogId.matches(it.id) && it.ms > 0 && it.title.isNotBlank() }
            .groupBy { it.id }.values.map { g -> g.maxByOrNull { it.ms }!! to g.sumOf { it.ms } }
            .sortedByDescending { it.second }.take(100)
        if (tracks.isEmpty()) throw SoulsHistoryException()
        val artists = buckets.flatMap { it.artists }.filter { it.ms > 0 && it.name.isNotBlank() }
            .groupBy { it.name.trim().lowercase(Locale.ROOT) }.values
            .map { g -> g.maxByOrNull { it.ms }!! to g.sumOf { it.ms } }.sortedByDescending { it.second }.take(100)
        JSONObject().put("name", name.trim().take(30))
            .apply { art(avatar).takeIf { it.isNotEmpty() }?.let { put("avatar", it) } }
            .put("tracks", JSONArray().apply { tracks.forEach { (t, ms) ->
                put(JSONObject().put("id", t.id).put("title", t.title.take(120)).put("artist", t.artist.take(120))
                    .put("artwork", art(t.art)).put("weight", ms.coerceAtMost(315360000000L)))
            } })
            .put("artists", JSONArray().apply { artists.forEach { (a, ms) ->
                put(JSONObject().put("name", a.name.take(70)).put("artwork", art(a.art))
                    .put("weight", ms.coerceAtMost(315360000000L)))
            } })
    }
    private fun prefs(context: Context) = EncryptedPrefs.openSecure(context, "souls_credentials")
        ?: error("Armazenamento seguro indisponível")
    suspend fun members(context: Context): List<SoulsMember> = withContext(Dispatchers.IO) {
        val a = JSONArray(prefs(context).getString("members", "[]"))
        (0 until a.length()).map { i -> a.getJSONObject(i).let {
            SoulsMember(it.getString("origin"), it.getString("id"), it.getString("token"), it.optString("invite"), it.optString("label"))
        } }
    }
    private fun membersJson(list: List<SoulsMember>) = JSONArray().apply { list.forEach {
        put(JSONObject().put("origin", it.origin).put("id", it.id).put("token", it.token).put("invite", it.invite).put("label", it.label))
    } }
    private fun parseMembers(a: JSONArray?): List<SoulsMember> = (0 until (a?.length() ?: 0)).mapNotNull { i ->
        a!!.optJSONObject(i)?.let {
            val origin = it.optString("origin"); val id = it.optString("id"); val token = it.optString("token")
            if (origin.isEmpty() || id.isEmpty() || token.isEmpty()) null
            else SoulsMember(origin, id, token, it.optString("invite"), it.optString("label"))
        }
    }
    private suspend fun save(context: Context, list: List<SoulsMember>, notify: Boolean = true) = withContext(Dispatchers.IO) {
        check(prefs(context).edit().putString("members", membersJson(list).toString()).commit())
        changed.value = changed.value + 1
        if (notify) onChanged?.invoke()
    }

    /** Called after a connection is made, renamed or left here, so the account copy follows. */
    @Volatile var onChanged: (() -> Unit)? = null

    /** The connections plus the ones left, as kept in the Google account. */
    internal class Snapshot(val members: List<SoulsMember>, val left: Set<String>) {
        fun sameAs(other: Snapshot) =
            left == other.left && members.associateBy { key(it) } == other.members.associateBy { key(it) }
        fun toJson(): String = JSONObject()
            .put("v", 1)
            .put("members", membersJson(members))
            .put("left", JSONArray(left.sorted()))
            .toString()

        companion object {
            fun key(m: SoulsMember) = m.origin + "|" + m.id
            fun parse(text: String): Snapshot = JSONObject(text).let { o ->
                val l = o.optJSONArray("left")
                Snapshot(parseMembers(o.optJSONArray("members")), (0 until (l?.length() ?: 0)).map { l!!.getString(it) }.toSet())
            }
            /** Everything joined anywhere, less everything left anywhere; this phone's labels win. */
            fun merge(local: Snapshot, remote: Snapshot?): Snapshot {
                if (remote == null) return local
                val left = local.left + remote.left
                val byKey = LinkedHashMap<String, SoulsMember>()
                local.members.forEach { byKey[key(it)] = it }
                remote.members.forEach { r ->
                    val k = key(r)
                    val l = byKey[k]
                    if (l == null) byKey[k] = r
                    else if (l.label.isEmpty() && r.label.isNotEmpty()) byKey[k] = l.copy(label = r.label)
                }
                return Snapshot(byKey.values.filterNot { key(it) in left }, left)
            }
        }
    }

    suspend fun snapshot(context: Context): Snapshot = withContext(Dispatchers.IO) {
        val l = JSONArray(prefs(context).getString("left", "[]"))
        Snapshot(members(context), (0 until l.length()).map { l.getString(it) }.toSet())
    }

    /** Takes the merged list from the account. Doesn't call [onChanged]: it came from there. */
    suspend fun adopt(context: Context, snapshot: Snapshot) = withContext(Dispatchers.IO) {
        check(prefs(context).edit()
            .putString("members", membersJson(snapshot.members).toString())
            .putString("left", JSONArray(snapshot.left.sorted()).toString())
            .commit())
        changed.value = changed.value + 1
    }

    /** Ticks whenever the list changes, so the Souls screen and the Library reload it. */
    val changed = MutableStateFlow(0)

    /** The Library's browse id for a connection's playlist card. */
    const val LIBRARY_PREFIX = "souls:"
    fun libraryId(m: SoulsMember) = LIBRARY_PREFIX + Snapshot.key(m)

    /** A connection the Library asked the Souls screen to open, by [libraryId]. */
    val openRequest = MutableStateFlow<String?>(null)
    suspend fun create(context: Context, origin: String, name: String, invite: SoulsInvite?, avatar: String? = null): SoulsMember {
        require(SoulsLinks.origin(origin) == origin && (invite == null || invite.origin == origin))
        val before = members(context)
        val body = JSONObject().put("consent", true).put("profile", profile(name, avatar))
        if (invite != null) body.put("invite", invite.secret)
        val path = if (invite == null) "/api/souls" else "/api/souls/accept"
        val response = try {
            request(origin, path, "POST", body)
        } catch (e: SoulsHttpException) {
            // A server without member photos (the Go one) refuses the extra field.
            if (e.status != 400 || !body.getJSONObject("profile").has("avatar")) throw e
            body.getJSONObject("profile").remove("avatar")
            request(origin, path, "POST", body)
        }
        val member = SoulsMember(origin, response.getJSONObject("view").getString("id"), response.getString("token"), response.optString("invite"))
        save(context, before.filterNot { it.id == member.id && it.origin == member.origin } + member)
        return member
    }
    /** Remembers the names a connection shows, so the list reads as people rather than ids. */
    suspend fun remember(context: Context, member: SoulsMember, label: String): SoulsMember {
        val clean = label.trim().take(70)
        if (clean.isEmpty() || clean == member.label) return member
        val updated = member.copy(label = clean)
        save(context, members(context).map { if (it.id == member.id && it.origin == member.origin) updated else it })
        return updated
    }

    /** True when the service answers its health check. */
    suspend fun healthy(origin: String): Boolean =
        request(origin, "/api/souls/health").optBoolean("ok", false)

    suspend fun get(m: SoulsMember) = request(m.origin, "/api/souls/" + m.id, token = m.token)
    /** This member's photo, shown beside the songs they brought. */
    suspend fun setAvatar(m: SoulsMember, avatar: String) =
        request(m.origin, "/api/souls/" + m.id + "/me", "PUT", JSONObject().put("avatar", art(avatar)), m.token)
    /** The https form a photo is stored in, to compare with what the server holds. */
    fun avatarOf(value: String?) = art(value)
    suspend fun edit(m: SoulsMember, playlist: JSONObject) = request(m.origin, "/api/souls/" + m.id + "/playlist", "PUT", playlist, m.token)
    suspend fun leave(context: Context, m: SoulsMember) {
        try {
            request(m.origin, "/api/souls/" + m.id, "DELETE", token = m.token)
        } catch (e: SoulsHttpException) {
            // Expired invitations and connections deleted by the other member no longer exist.
            if (e.status != 404) throw e
        }
        withContext(Dispatchers.IO) {
            val l = JSONArray(prefs(context).getString("left", "[]"))
            val k = Snapshot.key(m)
            if ((0 until l.length()).none { l.getString(it) == k }) l.put(k)
            check(prefs(context).edit().putString("left", l.toString()).commit())
        }
        save(context, members(context).filterNot { it.id == m.id && it.origin == m.origin })
    }
    fun songs(p: JSONObject): List<Song> {
        val a = p.optJSONArray("tracks") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val t = a.getJSONObject(i)
            val id = t.optString("id")
            if (!catalogId.matches(id)) null else Song(videoId = id, title = t.optString("title"),
                artist = t.optString("artist"), thumbnailUrl = art(t.optString("artwork")).takeIf { it.isNotEmpty() })
        }
    }
    internal suspend fun request(origin: String, path: String, method: String = "GET",
        body: JSONObject? = null, token: String? = null): JSONObject = withContext(Dispatchers.IO) {
        require(SoulsLinks.origin(origin) == origin)
        val c = URL(origin + path).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.requestMethod = method
            c.connectTimeout = 10000
            c.readTimeout = 15000
            c.setRequestProperty("Accept", "application/json")
            if (token != null) c.setRequestProperty("Authorization", "Bearer " + token)
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val status = c.responseCode
            if (status !in 200..299) throw SoulsHttpException(status)
            val data = c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    check(out.size() + n <= 4 * 1024 * 1024)
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
            JSONObject(String(data, Charsets.UTF_8))
        } finally { c.disconnect() }
    }
}
