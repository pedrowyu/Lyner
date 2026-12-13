package com.music.bitchord.data.souls

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.music.bitchord.BuildConfig
import com.music.bitchord.data.model.PlaybackSourceType
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDate
import javax.net.ssl.SSLException

/**
 * Where Souls lives. Listeners never type it: the official HTTPS origin is
 * baked in at build time (`SOULS_SERVER` in local.properties or the CI secret
 * of the same name). An empty value is a supported state that keeps Souls
 * switched off instead of pointing anyone at an unverified host.
 *
 * DEV builds alone may override it from the advanced section of the Souls
 * screen, for testing a staging deployment.
 */
internal object SoulsServer {
    private const val PREFS = "souls_dev"
    private const val KEY_OVERRIDE = "server_override"

    val isDevBuild: Boolean get() = BuildConfig.FLAVOR == "dev"

    /** The build's own origin, or null when this build ships without one. */
    val bundled: String? get() = SoulsLinks.origin(BuildConfig.SOULS_SERVER)

    fun devOverride(context: Context): String? =
        if (!isDevBuild) null
        else context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_OVERRIDE, null)
            ?.let { SoulsLinks.origin(it) }

    fun setDevOverride(context: Context, value: String?) {
        if (!isDevBuild) return
        val origin = value?.let { SoulsLinks.origin(it) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().apply {
            if (origin == null) remove(KEY_OVERRIDE) else putString(KEY_OVERRIDE, origin)
        }.apply()
    }

    /** The one origin this install talks to, or null when Souls is not available yet. */
    fun origin(context: Context): String? = devOverride(context) ?: bundled

    /**
     * Whether an invite may be opened here. Profiles are only ever sent to the
     * configured service, so a link naming any other host is refused rather
     * than followed — a forged link must not be able to collect listening data.
     */
    fun trusts(context: Context, invite: SoulsInvite): Boolean = invite.origin == origin(context)
}

/** Raised before any request when there is not enough local listening to compare. */
internal class SoulsHistoryException : IllegalStateException("Insufficient listening history")

/** Everything that can stop Souls, as the listener should hear about it. */
internal enum class SoulsProblem {
    NOT_CONFIGURED,
    NO_INTERNET,
    SERVER_UNAVAILABLE,
    INVITE_INVALID,
    INVITE_EXPIRED,
    INVITE_FOREIGN,
    HISTORY,
    RATE_LIMITED,
    GONE,
    CONFLICT,
    TEMPORARY,
}

internal object SoulsProblems {
    fun online(context: Context): Boolean = runCatching {
        val manager = context.getSystemService(ConnectivityManager::class.java) ?: return true
        val caps = manager.getNetworkCapabilities(manager.activeNetwork) ?: return false
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }.getOrDefault(true)

    /** [accepting] separates a vanished invitation (404 on accept) from a vanished connection. */
    fun classify(context: Context, error: Throwable, accepting: Boolean = false): SoulsProblem = when (error) {
        is SoulsHistoryException -> SoulsProblem.HISTORY
        is SoulsHttpException -> when (error.status) {
            404 -> if (accepting) SoulsProblem.INVITE_EXPIRED else SoulsProblem.GONE
            409 -> SoulsProblem.CONFLICT
            422 -> SoulsProblem.HISTORY
            429 -> SoulsProblem.RATE_LIMITED
            in 500..599 -> SoulsProblem.SERVER_UNAVAILABLE
            else -> SoulsProblem.TEMPORARY
        }
        is UnknownHostException, is ConnectException, is SocketTimeoutException, is SSLException ->
            if (online(context)) SoulsProblem.SERVER_UNAVAILABLE else SoulsProblem.NO_INTERNET
        is IOException -> if (online(context)) SoulsProblem.TEMPORARY else SoulsProblem.NO_INTERNET
        else -> SoulsProblem.TEMPORARY
    }
}

/**
 * Marks a queue as started from a Souls playlist. The tag travels with each
 * track through the player (it is the queue's playback source), so Replay can
 * count Souls minutes from what actually played — and the same song started
 * from anywhere else is never mistaken for one.
 */
internal object SoulsPlayback {
    private const val PREFIX = "souls:"

    fun isSoulsSource(sourceId: String?): Boolean = sourceId?.startsWith(PREFIX) == true

    fun tag(songs: List<Song>, soulsId: String, title: String): List<Song> = songs.map {
        it.copy(
            playbackSource = title.ifBlank { "Souls" },
            playbackSourceType = PlaybackSourceType.QUEUE,
            playbackSourceId = PREFIX + soulsId,
        )
    }
}

/**
 * This phone's own record of the Souls connections it completed, for Replay:
 * the connection id, the day the result first arrived and its percentage. No
 * names, tokens or anything about the other person — and it outlives a
 * connection that is later deleted, since it did happen in that month.
 */
internal object SoulsReplayLog {
    private const val PREFS = "souls_replay"
    private const val KEY = "matches"

    data class Entry(val id: String, val day: LocalDate, val percent: Int)

    suspend fun recordMatch(context: Context, id: String, percent: Int) = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        synchronized(this@SoulsReplayLog) {
            val list = read(prefs.getString(KEY, null))
            if (list.any { it.id == id }) return@withContext
            val next = (list + Entry(id, LocalDate.now(), percent.coerceIn(0, 100))).takeLast(500)
            prefs.edit().putString(KEY, write(next)).apply()
        }
    }

    suspend fun between(context: Context, range: Pair<LocalDate, LocalDate>?): List<Entry> =
        withContext(Dispatchers.IO) {
            read(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
                .filter { range == null || it.day in range.first..range.second }
        }

    internal fun read(raw: String?): List<Entry> = runCatching {
        val a = JSONArray(raw ?: "[]")
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val day = runCatching { LocalDate.parse(o.optString("day")) }.getOrNull() ?: return@mapNotNull null
            Entry(o.optString("id").takeIf { it.isNotBlank() } ?: return@mapNotNull null, day, o.optInt("percent"))
        }
    }.getOrDefault(emptyList())

    internal fun write(list: List<Entry>): String = JSONArray().apply {
        list.forEach { put(JSONObject().put("id", it.id).put("day", it.day.toString()).put("percent", it.percent)) }
    }.toString()
}
