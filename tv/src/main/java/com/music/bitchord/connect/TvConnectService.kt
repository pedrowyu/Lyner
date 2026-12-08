package com.music.bitchord.connect

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.music.bitchord.R
import com.music.bitchord.TvActivity
import com.music.bitchord.playback.PlaybackService
import com.music.bitchord.playback.playSongs
import com.music.bitchord.playback.toMediaItem
import com.music.bitchord.playback.toSong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket

/**
 * The TV end of Lyner Connect (see [LynerConnect]): always listening, so a
 * phone on the same account can send music while the TV app is closed.
 *
 * Started from the launcher activity and at boot, kept alive as a quiet
 * foreground service. It advertises the TV over mDNS with its account's key,
 * accepts the queue a phone sends, plays it through the app's own
 * PlaybackService, and brings the TV app up on the player when Android allows
 * it (from the background that takes "display over other apps" on newer
 * versions; the music plays either way).
 */
class TvConnectService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var server: ServerSocket? = null
    private var registered: NsdManager.RegistrationListener? = null
    private var advertisedKey: String? = null
    private var advertisedPairing = false
    private var wrongCodes = 0
    private var controller: MediaController? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        goForeground()
        scope.launch(Dispatchers.IO) { serve() }
        // The account can change under us (sign in, sign out, another profile):
        // advertise under whatever key is current.
        scope.launch {
            while (isActive) {
                val key = LynerConnect.activeKey()
                val port = server?.localPort
                if (port != null && key != advertisedKey) advertise(key, port)
                delay(KEY_CHECK_MS)
            }
        }
        // Opening or closing "sign in with your phone" changes what the TV offers.
        scope.launch {
            pairingCode.collect { code ->
                val port = server?.localPort ?: return@collect
                if ((code != null) != advertisedPairing) advertise(LynerConnect.activeKey(), port)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        unadvertise()
        runCatching { server?.close() }
        controller?.release()
        scope.cancel()
        super.onDestroy()
    }

    // ---- Foreground ------------------------------------------------------------

    private fun goForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager?.createNotificationChannel(
                NotificationChannel(CHANNEL, "Lyner Connect", NotificationManager.IMPORTANCE_MIN),
            )
        }
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle("Lyner Connect")
            .setContentText(com.music.bitchord.ui.tv.i18n.L("Ready for music from your phone."))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type) }
            .onFailure { Log.w(TAG, "Could not go foreground", it) }
    }

    // ---- mDNS ------------------------------------------------------------------

    private fun advertise(key: String?, port: Int) {
        unadvertise()
        advertisedKey = key
        val pairing = pairingCode.value != null
        advertisedPairing = pairing
        // Signed out and not waiting for a phone: nothing to offer anyone.
        if (key == null && !pairing) return
        val nsd = getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        val info = NsdServiceInfo().apply {
            serviceName = "Lyner TV ${Build.MODEL.orEmpty()}".trim().take(60)
            serviceType = LynerConnect.SERVICE_TYPE
            setPort(port)
            setAttribute(LynerConnect.TXT_KEY, key.orEmpty())
            setAttribute(LynerConnect.TXT_NAME, tvName())
            if (pairing) setAttribute(LynerConnect.TXT_PAIRING, "1")
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                Log.w(TAG, "mDNS registration failed: $errorCode")
                advertisedKey = null
            }
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
        }
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener); registered = listener }
            .onFailure { advertisedKey = null }
    }

    private fun unadvertise() {
        val listener = registered ?: return
        registered = null
        val nsd = getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        runCatching { nsd.unregisterService(listener) }
    }

    /** The name the TV goes by on this network, as set in its own settings. */
    private fun tvName(): String =
        runCatching { Settings.Global.getString(contentResolver, "device_name") }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?: Build.MODEL.orEmpty().ifBlank { "Lyner TV" }

    // ---- HTTP ------------------------------------------------------------------

    private fun serve() {
        val socket = runCatching { ServerSocket(DEFAULT_PORT) }.getOrElse { ServerSocket(0) }
        server = socket
        listeningPort.value = socket.localPort
        scope.launch { advertise(LynerConnect.activeKey(), socket.localPort) }
        while (!socket.isClosed) {
            val client = runCatching { socket.accept() }.getOrNull() ?: continue
            scope.launch(Dispatchers.IO) { client.use { handle(it) } }
        }
    }

    private suspend fun handle(client: Socket) {
        client.soTimeout = 8_000
        val reader = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.UTF_8))
        val requestLine = reader.readLine() ?: return
        val path = requestLine.split(' ').getOrNull(1)?.substringBefore('?') ?: return
        var length = 0
        while (true) {
            val line = reader.readLine() ?: break
            if (line.isEmpty()) break
            if (line.startsWith("Content-Length:", ignoreCase = true)) {
                length = line.substringAfter(':').trim().toIntOrNull() ?: 0
            }
        }
        if (length > MAX_BODY) return respond(client, 413, "{}")
        val chars = CharArray(length)
        var read = 0
        while (read < length) {
            val n = reader.read(chars, read, length - read)
            if (n < 0) break
            read += n
        }
        val body = runCatching { JSONObject(String(chars, 0, read)) }.getOrNull()
            ?: return respond(client, 400, "{}")
        // Signing the TV in from a phone: the code on the TV's screen is the only key.
        if (path == "/connect/pair") {
            val expected = pairingCode.value ?: return respond(client, 409, "{}")
            if (body.optString("code") != expected) {
                // A few guesses at most, then the TV shows a new code.
                if (++wrongCodes >= MAX_WRONG_CODES) {
                    wrongCodes = 0
                    pairingCode.value = newPairingCode()
                }
                return respond(client, 403, "{}")
            }
            val cookie = body.optString("cookie").takeIf { it.isNotBlank() } ?: return respond(client, 400, "{}")
            wrongCodes = 0
            pairingCode.value = null
            pairedCookie.tryEmit(cookie)
            bringUpPlayer(openPlayer = false)
            return respond(client, 200, "{}")
        }
        // Same account only: the key the phone holds must be this TV's.
        val mine = LynerConnect.activeKey()
        if (!LynerConnect.sameAccount(body.optString("key"), mine)) return respond(client, 403, "{}")

        when (path) {
            "/connect/play" -> {
                val songs = LynerConnect.songsFromJson(body.optJSONArray("songs")).take(LynerConnect.MAX_SONGS)
                if (songs.isEmpty()) return respond(client, 400, "{}")
                val index = body.optInt("index").coerceIn(songs.indices)
                val position = body.optLong("positionMs").coerceAtLeast(0L)
                val ok = withContext(Dispatchers.Main) {
                    runCatching {
                        val c = controller() ?: return@runCatching false
                        c.playSongs(songs, index)
                        if (position > 0) {
                            // playSongs may have moved the picked song to the top (shuffle).
                            val at = (0 until c.mediaItemCount).firstOrNull {
                                c.getMediaItemAt(it).mediaId == songs[index].videoId
                            } ?: c.currentMediaItemIndex
                            c.seekTo(at, position)
                        }
                        true
                    }.getOrDefault(false)
                }
                if (ok) bringUpPlayer()
                respond(client, if (ok) 200 else 500, "{}")
            }
            "/connect/control" -> {
                val action = body.optString("action")
                withContext(Dispatchers.Main) {
                    val c = controller()
                    when (action) {
                        "play_pause" -> c?.let { if (it.isPlaying) it.pause() else it.play() }
                        "play" -> c?.play()
                        "pause" -> c?.pause()
                        "next" -> c?.seekToNextMediaItem()
                        "previous" -> c?.seekToPreviousMediaItem()
                        // The phone's remote: a drag on its progress bar.
                        "seek" -> c?.seekTo(body.optLong("positionMs").coerceAtLeast(0L))
                    }
                }
                respond(client, 200, "{}")
            }
            // Songs picked on the phone while the TV plays: next, or at the end.
            "/connect/queue" -> {
                val songs = LynerConnect.songsFromJson(body.optJSONArray("songs")).take(LynerConnect.MAX_SONGS)
                if (songs.isEmpty()) return respond(client, 400, "{}")
                val next = body.optBoolean("next")
                val ok = withContext(Dispatchers.Main) {
                    runCatching {
                        val c = controller() ?: return@runCatching false
                        val items = songs.map { it.toMediaItem() }
                        if (next && c.mediaItemCount > 0) c.addMediaItems(c.currentMediaItemIndex + 1, items)
                        else c.addMediaItems(items)
                        true
                    }.getOrDefault(false)
                }
                respond(client, if (ok) 200 else 500, "{}")
            }
            "/connect/state" -> {
                val json = withContext(Dispatchers.Main) {
                    val c = controller()
                    val song = c?.currentMediaItem?.toSong()
                    JSONObject()
                        .put("videoId", song?.videoId ?: "")
                        .put("title", song?.title ?: "")
                        .put("artist", song?.artist ?: "")
                        .put("playing", c?.isPlaying == true)
                        .put("positionMs", c?.currentPosition ?: 0L)
                        .put("durationMs", c?.duration?.takeIf { it > 0 } ?: 0L)
                        .put("artwork", song?.thumbnailUrl ?: "")
                        .put("hasNext", c?.hasNextMediaItem() == true)
                }
                respond(client, 200, json.toString())
            }
            else -> respond(client, 404, "{}")
        }
    }

    private fun respond(client: Socket, status: Int, json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        val out = client.getOutputStream()
        out.write(
            ("HTTP/1.1 $status ${if (status in 200..299) "OK" else "Error"}\r\n" +
                "Content-Type: application/json; charset=utf-8\r\n" +
                "Content-Length: ${bytes.size}\r\n" +
                "Connection: close\r\n\r\n").toByteArray(Charsets.UTF_8),
        )
        out.write(bytes)
        out.flush()
    }

    private suspend fun controller(): MediaController? {
        controller?.takeIf { it.isConnected }?.let { return it }
        controller?.release()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        return runCatching { MediaController.Builder(this, token).buildAsync().await() }
            .onFailure { Log.w(TAG, "No media controller", it) }
            .getOrNull()
            .also { controller = it }
    }

    /** Opens the TV app on the player; the music is already playing whether or not Android lets it. */
    private fun bringUpPlayer(openPlayer: Boolean = true) {
        if (openPlayer) openPlayerRequested.value = true
        val intent = Intent(this, TvActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        runCatching { startActivity(intent) }
            .onFailure { Log.i(TAG, "TV app not brought up from the background", it) }
    }

    companion object {
        private const val TAG = "TvConnect"
        private const val CHANNEL = "lyner_connect"
        private const val NOTIFICATION_ID = 7310
        private const val DEFAULT_PORT = 8788
        private const val MAX_BODY = 512 * 1024
        private const val KEY_CHECK_MS = 30_000L

        /** Set when a phone sent music; the TV app opens its player and clears it. */
        val openPlayerRequested = MutableStateFlow(false)

        private const val MAX_WRONG_CODES = 5

        /** The code shown while the TV waits to be signed in from a phone, or null. */
        val pairingCode = MutableStateFlow<String?>(null)

        /** The port Lyner Connect listens on, once it does. */
        val listeningPort = MutableStateFlow<Int?>(null)

        /** The session a phone handed over after the right code. */
        val pairedCookie = kotlinx.coroutines.flow.MutableSharedFlow<String>(extraBufferCapacity = 1)

        fun newPairingCode(): String = (1000..9999).random().toString()

        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, TvConnectService::class.java))
            }.onFailure { Log.w(TAG, "Could not start Lyner Connect", it) }
        }
    }
}

/** Starts Lyner Connect when the TV boots, so the app need not have been opened. */
class TvConnectBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == "android.intent.action.QUICKBOOT_POWERON") {
            TvConnectService.start(context)
        }
    }
}
