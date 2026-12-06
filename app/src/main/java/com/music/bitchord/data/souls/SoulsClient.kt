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

    suspend fun profile(name: String): JSONObject = withContext(Dispatchers.IO) {
        val buckets = ListeningStats.exportAll()
        val tracks = buckets.flatMap { it.tracks }.filter { catalogId.matches(it.id) && it.ms > 0 && it.title.isNotBlank() }
            .groupBy { it.id }.values.map { g -> g.maxByOrNull { it.ms }!! to g.sumOf { it.ms } }
            .sortedByDescending { it.second }.take(100)
        if (tracks.isEmpty()) throw SoulsHistoryException()
        val artists = buckets.flatMap { it.artists }.filter { it.ms > 0 && it.name.isNotBlank() }
            .groupBy { it.name.trim().lowercase(Locale.ROOT) }.values
            .map { g -> g.maxByOrNull { it.ms }!! to g.sumOf { it.ms } }.sortedByDescending { it.second }.take(100)
        JSONObject().put("name", name.trim().take(30))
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
    private suspend fun save(context: Context, list: List<SoulsMember>) = withContext(Dispatchers.IO) {
        val a = JSONArray().apply { list.forEach {
            put(JSONObject().put("origin", it.origin).put("id", it.id).put("token", it.token).put("invite", it.invite).put("label", it.label))
        } }
        check(prefs(context).edit().putString("members", a.toString()).commit())
    }
    suspend fun create(context: Context, origin: String, name: String, invite: SoulsInvite?): SoulsMember {
        require(SoulsLinks.origin(origin) == origin && (invite == null || invite.origin == origin))
        val before = members(context)
        val body = JSONObject().put("consent", true).put("profile", profile(name))
        if (invite != null) body.put("invite", invite.secret)
        val response = request(origin, if (invite == null) "/api/souls" else "/api/souls/accept", "POST", body)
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
    suspend fun edit(m: SoulsMember, playlist: JSONObject) = request(m.origin, "/api/souls/" + m.id + "/playlist", "PUT", playlist, m.token)
    suspend fun leave(context: Context, m: SoulsMember) {
        try {
            request(m.origin, "/api/souls/" + m.id, "DELETE", token = m.token)
        } catch (e: SoulsHttpException) {
            // Expired invitations and connections deleted by the other member no longer exist.
            if (e.status != 404) throw e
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
    private suspend fun request(origin: String, path: String, method: String = "GET",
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
