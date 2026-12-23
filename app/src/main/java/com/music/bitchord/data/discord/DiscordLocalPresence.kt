/*
 * The connection to Discord's Android service is adapted from LastWave's
 * DiscordIpcTransport (https://github.com/Clash-Projects/LastWave-Native),
 * GPL-3.0-only, (C) 2026 LastWave Authors.
 */
package com.music.bitchord.data.discord

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.util.Log
import com.discord.socialsdk.rpc.IDiscordRpcCallback
import com.discord.socialsdk.rpc.IDiscordRpcConnection
import com.discord.socialsdk.rpc.IDiscordRpcService
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.data.model.youTubeThumbnailFallback
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/**
 * Rich Presence through the Discord app installed on the phone, with no login.
 *
 * Discord for Android exports a bound service (part of its Social SDK) that
 * accepts the same `SET_ACTIVITY` frames desktop games send over the local
 * socket. The card is published by the Discord app, as the Lyner application,
 * on whatever account is signed in there: Lyner never sees a token.
 *
 * Used when no account was connected in Lyner's own Discord screen; a
 * connected account keeps the gateway path in [DiscordRPC].
 */
class DiscordLocalPresence private constructor(
    private val context: Context,
    private val serviceConnection: ServiceConnection,
    private val connection: IDiscordRpcConnection,
    private val closedFlag: AtomicBoolean,
    private val component: ComponentName,
) {
    @Volatile private var ready = false
    @Volatile private var pendingFrame: String? = null
    @Volatile private var lastFrame: String? = null
    @Volatile private var retriedAfterError = false

    /** Frames from the Discord app: READY, ERROR and SET_ACTIVITY replies. */
    fun handleFrame(frame: String?) {
        val o = runCatching { JSONObject(frame ?: "") }.getOrNull() ?: return
        val evt = o.optString("evt")
        val cmd = o.optString("cmd")
        when {
            evt == "READY" -> {
                ready = true
                report("Via app do Discord: conectado (READY) · ${component.shortClassName}")
                pendingFrame?.let { pendingFrame = null; sendNow(it) }
            }
            evt == "ERROR" -> {
                val data = o.optJSONObject("data")
                val code = data?.optInt("code", -1) ?: -1
                val message = data?.optString("message").orEmpty().ifBlank { "sem mensagem" }
                report("Discord recusou ($cmd $code): $message")
                // One resend of the last card, in case the refusal was the
                // frame racing the handshake; never loop on a real error.
                val last = lastFrame
                if (cmd == "SET_ACTIVITY" && last != null && !retriedAfterError) {
                    retriedAfterError = true
                    sendNow(last)
                }
            }
            cmd == "SET_ACTIVITY" ->
                report("Via app do Discord: status confirmado · ${component.shortClassName}")
        }
    }

    fun handleClose(code: Int, message: String?) {
        ready = false
        closedFlag.set(true)
        report("App do Discord fechou a conexão ($code${message?.let { ": $it" } ?: ""})")
    }

    val isOpen: Boolean
        get() = !closedFlag.get() &&
            runCatching { connection.asBinder().isBinderAlive }.getOrDefault(false)

    /** Same card as [DiscordRPC.updateSong], built as a local frame. */
    fun updateSong(
        song: Song,
        currentPlaybackTimeMillis: Long,
        durationMillis: Long,
        playbackSpeed: Float,
        useDetails: Boolean,
        button1Text: String,
        button1Visible: Boolean,
        button2Text: String,
        button2Visible: Boolean,
        activityType: String,
        activityName: String,
        audioQuality: String?,
    ): Boolean {
        val now = System.currentTimeMillis()
        val speed = playbackSpeed.takeIf { it > 0f } ?: 1f
        val position = currentPlaybackTimeMillis.coerceAtLeast(0L)
        val title = if (speed != 1f) {
            "${song.title} [${String.format(Locale.ROOT, "%.2fx", speed)}]"
        } else {
            song.title
        }

        val activity = JSONObject().apply {
            put("type", typeOf(activityType))
            // Without it Discord titles the card with a generic "Game".
            put("name", clip(activityName.ifBlank { "Lyner" }))
            put("details", clip(title))
            put("state", clip(song.artist.ifBlank { " " }))
            put("status_display_type", if (useDetails) 2 else 1)
            if (durationMillis > 0) {
                val start = now - (position / speed).toLong()
                val end = now + ((durationMillis - position).coerceAtLeast(0L) / speed).toLong()
                put("timestamps", JSONObject().put("start", start / 1000).put("end", end / 1000))
            }
            val art = song.artworkAt(ART_PX)
                ?.let { youTubeThumbnailFallback(it) ?: it }
                ?.takeIf { it.startsWith("http") }
            val assets = JSONObject()
            art?.let { assets.put("large_image", it) }
            // The card's third line: the album, as on the login path.
            (song.albumName?.takeIf { it.isNotBlank() } ?: audioQuality)?.takeIf { it.isNotBlank() }
                ?.let { assets.put("large_text", clip(it)) }
            if (assets.length() > 0) put("assets", assets)

            val buttons = JSONArray()
            if (button1Visible) {
                buttons.put(button(button1Text.ifEmpty { DiscordRPC.DEFAULT_BUTTON_1 }, song, DiscordRPC.watchUrl(song)))
            }
            if (button2Visible) {
                buttons.put(button(button2Text.ifEmpty { DiscordRPC.DEFAULT_BUTTON_2 }, song, DiscordRPC.PROJECT_URL))
            }
            if (buttons.length() > 0) put("buttons", buttons)
            put("instance", false)
        }
        return send(frame(activity))
    }

    fun clear(): Boolean {
        if (!ready) {
            pendingFrame = null
            return true
        }
        return send(frame(JSONObject.NULL))
    }

    fun close() {
        if (!closedFlag.compareAndSet(false, true)) return
        runCatching { connection.disconnect() }
        runCatching { context.unbindService(serviceConnection) }
    }

    private fun send(frame: String): Boolean {
        if (!isOpen) return false
        // Discord drops SET_ACTIVITY sent before its READY handshake, and
        // used to do it silently: queue the newest card until READY lands.
        if (!ready) {
            pendingFrame = frame
            report("Via app do Discord: aguardando READY · ${component.shortClassName}")
            return true
        }
        return sendNow(frame)
    }

    private fun sendNow(frame: String): Boolean {
        lastFrame = frame
        return runCatching { connection.sendFrame(frame); true }
            .onFailure {
                Log.w(TAG, "sendFrame failed", it)
                closedFlag.set(true)
                report("Falha ao enviar status ao Discord: ${it.message}")
            }
            .getOrDefault(false)
    }

    private fun frame(activity: Any): String = JSONObject()
        .put("cmd", "SET_ACTIVITY")
        .put("args", JSONObject().put("pid", Process.myPid()).put("activity", activity))
        .put("nonce", UUID.randomUUID().toString())
        .toString()

    private fun button(label: String, song: Song, url: String) = JSONObject()
        .put("label", clip(DiscordRPC.resolveVariables(label, song), 32))
        .put("url", url)

    companion object {
        private const val TAG = "DiscordLocalPresence"
        private const val RPC_ACTION = "com.discord.socialsdk.rpc.IDiscordRpcService"
        private const val RPC_VERSION = "1"
        private const val ART_PX = 480
        private const val READY_WAIT_MS = 2_500L
        private val PACKAGES = listOf("com.discord", "com.discord.canary", "com.discord.ptb", "com.discord.debug")

        /**
         * Last diagnostic line from the no-login path, shown on the Discord
         * screen so a refusal is visible instead of silent. Empty until the
         * first connection attempt.
         */
        private val _status = MutableStateFlow("")
        val status: StateFlow<String> = _status

        private fun report(line: String) {
            Log.d(TAG, line)
            _status.value = line
        }

        private fun typeOf(activityType: String) = when (activityType) {
            "playing" -> 0
            "watching" -> 3
            "competing" -> 5
            else -> 2
        }

        private fun clip(text: String, max: Int = 128): String =
            if (text.length <= max) text else text.take(max - 1) + "…"

        /** True when some Discord build that offers the service is installed. */
        fun isAvailable(context: Context): Boolean = findComponent(context) != null

        private fun findComponent(context: Context): ComponentName? {
            val pm = context.packageManager
            for (pkg in PACKAGES) {
                // The official action first: enumerating exported services
                // and taking the first with "rpc" in the name can bind the
                // wrong service after a Discord update adds another one.
                runCatching { resolved(pm, pkg) }.getOrNull()?.let { return it }
                runCatching { exported(pm, pkg) }.getOrNull()?.let { return it }
            }
            return null
        }

        // Fallback only, and only an exact Social SDK service name: any
        // exported service with "rpc" somewhere in its name is not proof.
        private fun exported(pm: PackageManager, pkg: String): ComponentName? {
            val services = if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(PackageManager.GET_SERVICES.toLong())).services
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, PackageManager.GET_SERVICES).services
            } ?: return null
            return services.firstOrNull {
                val name = it.name.orEmpty()
                it.exported && (name.contains("socialsdk", ignoreCase = true) ||
                    name.endsWith(".DiscordRpcService") || name.endsWith(".RpcService"))
            }?.let { ComponentName(pkg, it.name) }
        }

        private fun resolved(pm: PackageManager, pkg: String): ComponentName? {
            val intent = Intent(RPC_ACTION).setPackage(pkg)
            val list = if (Build.VERSION.SDK_INT >= 33) {
                pm.queryIntentServices(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentServices(intent, PackageManager.MATCH_ALL)
            }
            return list.firstOrNull()?.serviceInfo?.let { ComponentName(it.packageName, it.name) }
        }

        /**
         * Binds Discord's service and opens a connection as the Lyner
         * application, or returns null when Discord is missing, signed out or
         * refuses. Must run off the main thread: `connect` is a blocking call.
         */
        suspend fun connectOrNull(context: Context, timeoutMs: Long = 3_000L): DiscordLocalPresence? {
            val component = findComponent(context) ?: run {
                report("App do Discord sem o serviço de status (sem login indisponível)")
                return null
            }
            report("Via app do Discord: conectando · ${component.shortClassName}")
            val app = context.applicationContext
            val intent = Intent(RPC_ACTION).setComponent(component)

            var connectionRef: ServiceConnection? = null
            val binder: IBinder = withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<IBinder?> { cont ->
                    val done = AtomicBoolean(false)
                    fun finish(b: IBinder?) {
                        if (done.compareAndSet(false, true) && cont.isActive) cont.resume(b)
                    }
                    val conn = object : ServiceConnection {
                        override fun onServiceConnected(name: ComponentName?, service: IBinder?) = finish(service)
                        override fun onServiceDisconnected(name: ComponentName?) {}
                        override fun onBindingDied(name: ComponentName?) = finish(null)
                        override fun onNullBinding(name: ComponentName?) = finish(null)
                    }
                    connectionRef = conn
                    val ok = runCatching { app.bindService(intent, conn, Context.BIND_AUTO_CREATE) }
                        .onFailure {
                            Log.w(TAG, "bindService threw for $component", it)
                            report("Discord recusou a conexão: ${it.message}")
                        }
                        .getOrDefault(false)
                    if (!ok) {
                        report("App do Discord não aceitou a conexão · ${component.shortClassName}")
                        finish(null)
                    }
                }
            } ?: run {
                report("App do Discord não respondeu · ${component.shortClassName}")
                connectionRef?.let { c -> runCatching { app.unbindService(c) } }
                return null
            }
            val serviceConnection = connectionRef ?: return null

            val closed = AtomicBoolean(false)
            // READY can arrive inside the blocking connect() call, before
            // the instance exists: buffer early frames and replay them.
            val earlyFrames = mutableListOf<String?>()
            var instance: DiscordLocalPresence? = null
            val callback = object : IDiscordRpcCallback.Stub() {
                override fun onFrame(frame: String?) {
                    val target = instance
                    if (target != null) target.handleFrame(frame)
                    else synchronized(earlyFrames) { earlyFrames.add(frame) }
                }
                override fun onClose(code: Int, message: String?) {
                    Log.d(TAG, "Discord closed the connection: $code $message")
                    val target = instance
                    if (target != null) target.handleClose(code, message) else closed.set(true)
                }
            }
            val rpc = runCatching {
                IDiscordRpcService.Stub.asInterface(binder)
                    .connect(DiscordApplication.ID.toLong(), RPC_VERSION, callback)
            }.onFailure {
                Log.w(TAG, "connect failed", it)
                report("Discord recusou a conexão: ${it.message}")
            }.getOrNull()
            if (rpc == null) {
                if (_status.value.startsWith("Via app do Discord: conectando")) {
                    report("Discord não abriu a conexão · ${component.shortClassName}")
                }
                runCatching { app.unbindService(serviceConnection) }
                return null
            }
            val presence = DiscordLocalPresence(app, serviceConnection, rpc, closed, component)
            instance = presence
            synchronized(earlyFrames) { earlyFrames.forEach { presence.handleFrame(it) } }
            // Give the handshake a chance to land before the first card;
            // if it does not, updateSong queues until READY (see send()).
            var waited = 0L
            while (!presence.ready && !closed.get() && waited < READY_WAIT_MS) {
                delay(100)
                waited += 100
            }
            if (!presence.ready && !closed.get()) {
                report("Via app do Discord: sem READY ainda · ${component.shortClassName}")
            }
            return presence
        }
    }
}
