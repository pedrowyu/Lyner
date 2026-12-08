package com.music.bitchord.connect

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import com.music.bitchord.BitChordApplication
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lyner Connect: the phone hands what it is playing to a Lyner TV on the same
 * Wi-Fi, signed in to the same YouTube Music account.
 *
 * The TV (TvConnectService in the tv module) advertises itself over mDNS as
 * [SERVICE_TYPE] with the key of its account in the TXT record, and listens for
 * a few small HTTP requests. The phone lists only TVs whose key matches one of
 * its own accounts, and sends the queue to the one picked.
 *
 * The key is a hash of the account's YouTube identity, not a secret: it keeps
 * someone else's TV out of the list and someone else's phone off this TV, on a
 * network the listener already trusts. Plain sockets rather than an HTTP
 * client, because the app forbids cleartext HTTP and this never leaves the LAN.
 */
object LynerConnect {
    const val SERVICE_TYPE = "_lynerconnect._tcp."
    const val TXT_KEY = "k"
    const val TXT_NAME = "n"
    /** Present while the TV is waiting to be signed in from a phone. */
    const val TXT_PAIRING = "p"
    private const val TAG = "LynerConnect"

    /** The most songs sent at once: the current one and what follows it. */
    const val MAX_SONGS = 100

    // ---- Identity -------------------------------------------------------------

    /**
     * What this device advertises and sends as its identity: the keys of every
     * account and profile signed in here, comma-joined, or null when nobody is.
     * Two devices are on the same account when their lists share a key; a list
     * rather than one key because phone and TV may not know the same things
     * about an account (one has the profile id, the other only the e-mail).
     */
    fun activeKey(): String? = allKeys().sorted().take(MAX_KEYS).joinToString(",").takeIf { it.isNotEmpty() }

    /** Whether two key lists (see [activeKey]) share an account. */
    fun sameAccount(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        return a.split(',').toSet().intersect(b.split(',').toSet()).isNotEmpty()
    }

    private const val MAX_KEYS = 12

    /** Keys of every account and profile signed in here: a TV on any of them is ours. */
    fun allKeys(): Set<String> = runCatching {
        BitChordApplication.authStore.sessions.flatMap { session ->
            session.profiles.flatMap { listOfNotNull(it.dataSyncId, it.pageId) } +
                listOfNotNull(session.email.takeIf { it.isNotBlank() }?.lowercase(), session.accountId)
        }.filter { it.isNotBlank() }.map(::keyOf).toSet()
    }.getOrDefault(emptySet())

    private fun keyOf(identity: String): String = MessageDigest.getInstance("SHA-256")
        .digest("lyner-connect:$identity".toByteArray())
        .joinToString("") { "%02x".format(it) }
        .take(16)

    // ---- Wire format ----------------------------------------------------------

    fun songsToJson(songs: List<Song>): JSONArray = JSONArray().apply {
        songs.forEach { s ->
            put(JSONObject().apply {
                put("v", s.videoId)
                put("t", s.title)
                put("a", s.artist)
                s.thumbnailUrl?.let { put("th", it) }
                s.durationText?.let { put("d", it) }
                s.albumName?.let { put("al", it) }
                s.artistId?.let { put("ai", it) }
            })
        }
    }

    fun songsFromJson(array: JSONArray?): List<Song> {
        if (array == null) return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("v").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Song(
                videoId = id,
                title = o.optString("t"),
                artist = o.optString("a"),
                thumbnailUrl = o.optString("th").takeIf { it.isNotBlank() },
                durationText = o.optString("d").takeIf { it.isNotBlank() },
                artistId = o.optString("ai").takeIf { it.isNotBlank() },
                albumName = o.optString("al").takeIf { it.isNotBlank() },
            )
        }
    }

    /**
     * One HTTP request to a TV, over a plain socket. Returns the response body
     * on a 2xx, null on anything else.
     */
    suspend fun request(host: String, port: Int, method: String, path: String, body: JSONObject? = null): String? =
        withContext(Dispatchers.IO) {
            runCatching {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), 3_000)
                    socket.soTimeout = 6_000
                    val payload = body?.toString()?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
                    val head = buildString {
                        append("$method $path HTTP/1.1\r\n")
                        append("Host: $host:$port\r\n")
                        append("Content-Type: application/json; charset=utf-8\r\n")
                        append("Content-Length: ${payload.size}\r\n")
                        append("Connection: close\r\n\r\n")
                    }
                    val out = socket.getOutputStream()
                    out.write(head.toByteArray(Charsets.UTF_8))
                    out.write(payload)
                    out.flush()
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                    val status = reader.readLine()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: 0
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val text = reader.readText()
                    text.takeIf { status in 200..299 }
                }
            }.onFailure { Log.w(TAG, "$method $path to $host failed", it) }.getOrNull()
        }

    // ---- Phone side: finding TVs and sending to them ---------------------------

    /** A TV found on the network: one of ours ([pairing] false), or one asking to be signed in. */
    data class Tv(val id: String, val name: String, val host: String, val port: Int, val pairing: Boolean = false)

    data class State(
        val tvs: List<Tv> = emptyList(),
        /** TVs showing a code to be signed in with this phone's account. */
        val pairable: List<Tv> = emptyList(),
        val pairResult: Boolean? = null,
        /** Lyner TVs found on another account. */
        val others: List<Tv> = emptyList(),
        val searching: Boolean = false,
        /** The TV the music was last sent to, while it is still playing there. */
        val playingOn: Tv? = null,
        /** What that TV is playing, while the phone acts as its remote. */
        val remote: Remote? = null,
        val sending: String? = null,
        val failed: Boolean = false,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /**
     * Looks for TVs of this account while the returned stop function has not
     * been called. Resolves one service at a time, which is all NsdManager
     * allows on older Android.
     */
    fun discover(context: Context): () -> Unit {
        val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as? NsdManager
            ?: return {}
        val mine = activeKey() ?: return {}
        val stopped = AtomicBoolean(false)
        val pending = ConcurrentLinkedQueue<NsdServiceInfo>()
        val resolving = AtomicBoolean(false)
        _state.update { it.copy(searching = true, tvs = emptyList(), pairable = emptyList(), others = emptyList(), failed = false, pairResult = null) }

        fun resolveNext() {
            if (stopped.get() || !resolving.compareAndSet(false, true)) return
            val next = pending.poll() ?: run { resolving.set(false); return }
            @Suppress("DEPRECATION")
            nsd.resolveService(next, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                    resolving.set(false); resolveNext()
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    val key = info.attributes[TXT_KEY]?.toString(Charsets.UTF_8)
                    val name = info.attributes[TXT_NAME]?.toString(Charsets.UTF_8)
                        ?.takeIf { it.isNotBlank() } ?: info.serviceName
                    @Suppress("DEPRECATION")
                    val host = info.host?.hostAddress
                    val pairing = info.attributes[TXT_PAIRING] != null
                    if (sameAccount(key, mine) && host != null && !stopped.get()) {
                        val tv = Tv(info.serviceName, name, host, info.port)
                        _state.update { s -> s.copy(tvs = (s.tvs.filterNot { it.id == tv.id } + tv).sortedBy { it.name }) }
                    } else if (pairing && host != null && !stopped.get()) {
                        val tv = Tv(info.serviceName, name, host, info.port, pairing = true)
                        _state.update { s -> s.copy(pairable = (s.pairable.filterNot { it.id == tv.id } + tv).sortedBy { it.name }) }
                    } else if (host != null && !stopped.get()) {
                        // A Lyner TV on another account: listed, so the listener
                        // knows it was found and why it can't be picked.
                        val tv = Tv(info.serviceName, name, host, info.port)
                        _state.update { s -> s.copy(others = (s.others.filterNot { it.id == tv.id } + tv).sortedBy { it.name }) }
                    }
                    resolving.set(false); resolveNext()
                }
            })
        }

        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                _state.update { it.copy(searching = false) }
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                pending.add(info); resolveNext()
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                _state.update { s ->
                    s.copy(
                        tvs = s.tvs.filterNot { it.id == info.serviceName },
                        pairable = s.pairable.filterNot { it.id == info.serviceName },
                        others = s.others.filterNot { it.id == info.serviceName },
                    )
                }
            }
        }
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener) }
            .onFailure { _state.update { s -> s.copy(searching = false) }; return {} }
        return {
            if (stopped.compareAndSet(false, true)) {
                runCatching { nsd.stopServiceDiscovery(listener) }
                _state.update { it.copy(searching = false) }
            }
        }
    }

    /** Sends [songs] to [tv], starting at [index] and [positionMs]. True when the TV took it. */
    suspend fun play(tv: Tv, songs: List<Song>, index: Int, positionMs: Long): Boolean {
        val key = activeKey() ?: return false
        _state.update { it.copy(sending = tv.id, failed = false) }
        val body = JSONObject()
            .put("key", key)
            .put("index", index)
            .put("positionMs", positionMs)
            .put("from", Build.MODEL ?: "")
            .put("songs", songsToJson(songs))
        val ok = request(tv.host, tv.port, "POST", "/connect/play", body) != null
        _state.update { it.copy(sending = null, failed = !ok, playingOn = if (ok) tv else it.playingOn) }
        return ok
    }

    /** play_pause, next, previous, pause or play on the TV the music went to. */
    suspend fun control(action: String): Boolean {
        val tv = _state.value.playingOn ?: return false
        val key = activeKey() ?: return false
        val ok = request(tv.host, tv.port, "POST", "/connect/control", JSONObject().put("key", key).put("action", action)) != null
        if (ok) refresh()
        return ok
    }

    /** Where the TV is in the current song, so the phone can pick up from there. */
    suspend fun position(): Pair<String, Long>? {
        val tv = _state.value.playingOn ?: return null
        val key = activeKey() ?: return null
        val text = request(tv.host, tv.port, "POST", "/connect/state", JSONObject().put("key", key)) ?: return null
        return runCatching {
            val o = JSONObject(text)
            o.getString("videoId") to o.optLong("positionMs")
        }.getOrNull()
    }

    fun forget() = _state.update { it.copy(playingOn = null, remote = null) }

    /** What the TV is playing, as the phone's remote shows it. */
    data class Remote(
        val song: Song,
        val playing: Boolean,
        val positionMs: Long,
        val durationMs: Long,
    )

    /** Songs picked on the phone while it is the TV's remote: [index] on, in place of the TV's queue. */
    suspend fun playOnTv(songs: List<Song>, index: Int): Boolean {
        val tv = _state.value.playingOn ?: return false
        // The TV takes [MAX_SONGS]; keep the picked song inside that window.
        val from = (index - MAX_SONGS / 2).coerceIn(0, (songs.size - MAX_SONGS).coerceAtLeast(0))
        val window = songs.drop(from).take(MAX_SONGS)
        val ok = play(tv, window, index - from, 0L)
        if (ok) refresh()
        return ok
    }

    /** Adds [songs] to the TV's queue, after the current song when [next]. */
    suspend fun queueOnTv(songs: List<Song>, next: Boolean): Boolean {
        val tv = _state.value.playingOn ?: return false
        val key = activeKey() ?: return false
        val body = JSONObject().put("key", key).put("next", next).put("songs", songsToJson(songs.take(MAX_SONGS)))
        return request(tv.host, tv.port, "POST", "/connect/queue", body) != null
    }

    suspend fun seek(positionMs: Long): Boolean {
        val tv = _state.value.playingOn ?: return false
        val key = activeKey() ?: return false
        val body = JSONObject().put("key", key).put("action", "seek").put("positionMs", positionMs)
        return request(tv.host, tv.port, "POST", "/connect/control", body) != null
    }

    /**
     * Asks the TV what it is playing and keeps it in [State.remote]. A TV that
     * no longer answers (switched off, or off the Wi-Fi) stops being the
     * target, so songs go back to playing on the phone.
     */
    suspend fun refresh() {
        val tv = _state.value.playingOn ?: return
        val key = activeKey() ?: return
        val text = request(tv.host, tv.port, "POST", "/connect/state", JSONObject().put("key", key))
        if (text == null) {
            missed++
            if (missed >= 3) forget()
            return
        }
        missed = 0
        val remote = runCatching {
            val o = JSONObject(text)
            val id = o.optString("videoId")
            if (id.isEmpty()) null else Remote(
                song = Song(
                    videoId = id,
                    title = o.optString("title"),
                    artist = o.optString("artist"),
                    thumbnailUrl = o.optString("artwork").ifEmpty { null },
                ),
                playing = o.optBoolean("playing"),
                positionMs = o.optLong("positionMs"),
                durationMs = o.optLong("durationMs"),
            )
        }.getOrNull()
        _state.update { if (it.playingOn == tv) it.copy(remote = remote) else it }
    }

    @Volatile private var missed = 0

    /**
     * Signs [tv] in with this phone's account, after the listener typed the
     * [code] the TV is showing. The TV checks the code; a wrong one is refused.
     */
    suspend fun pair(tv: Tv, code: String): Boolean {
        val cookie = runCatching {
            BitChordApplication.authStore.activeSession?.cookie ?: BitChordApplication.authStore.cookie
        }.getOrNull() ?: return false
        _state.update { it.copy(sending = tv.id, pairResult = null) }
        val ok = request(
            tv.host, tv.port, "POST", "/connect/pair",
            JSONObject().put("code", code.trim()).put("cookie", cookie),
        ) != null
        _state.update { s ->
            s.copy(
                sending = null,
                pairResult = ok,
                pairable = if (ok) s.pairable.filterNot { it.id == tv.id } else s.pairable,
            )
        }
        return ok
    }
}


/**
 * The TV's sign-in QR code, opened by the phone's camera:
 * `lyner://connect?h=<tv address>&p=<port>&c=<code>` (through the site's
 * /connect page). Signs that TV in with this phone's account, as typing the
 * code in Conexão would.
 */
object LynerConnectLink {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)

    fun consume(context: Context, intent: android.content.Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme != "lyner" || uri.host != "connect") return
        val host = uri.getQueryParameter("h") ?: return
        val port = uri.getQueryParameter("p")?.toIntOrNull() ?: return
        val code = uri.getQueryParameter("c") ?: return
        intent.data = null
        val app = context.applicationContext
        scope.launch {
            val ok = LynerConnect.pair(LynerConnect.Tv(host, "TV", host, port, pairing = true), code)
            android.widget.Toast.makeText(
                app,
                app.getString(
                    if (ok) com.music.bitchord.R.string.lyner_connect_signed_in_tv
                    else com.music.bitchord.R.string.lyner_connect_wrong_code,
                ),
                android.widget.Toast.LENGTH_LONG,
            ).show()
        }
    }
}
