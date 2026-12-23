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
) {
    private val released = AtomicBoolean(false)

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

    fun clear(): Boolean = send(frame(JSONObject.NULL))

    fun close() {
        if (!released.compareAndSet(false, true)) return
        closedFlag.set(true)
        runCatching { connection.disconnect() }
        runCatching { context.unbindService(serviceConnection) }
    }

    private fun send(frame: String): Boolean {
        if (!isOpen) return false
        return runCatching { connection.sendFrame(frame); true }
            .onFailure { Log.w(TAG, "sendFrame failed", it); closedFlag.set(true) }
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
        private val PACKAGES = listOf("com.discord", "com.discord.canary", "com.discord.ptb", "com.discord.debug")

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
                runCatching { exported(pm, pkg) }.getOrNull()?.let { return it }
                runCatching { resolved(pm, pkg) }.getOrNull()?.let { return it }
            }
            return null
        }

        // Explicit enumeration first, immune to the action string changing.
        private fun exported(pm: PackageManager, pkg: String): ComponentName? {
            val services = if (Build.VERSION.SDK_INT >= 33) {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(PackageManager.GET_SERVICES.toLong())).services
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(pkg, PackageManager.GET_SERVICES).services
            } ?: return null
            return services.firstOrNull { it.exported && it.name.orEmpty().contains("rpc", ignoreCase = true) }
                ?.let { ComponentName(pkg, it.name) }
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
            val component = findComponent(context) ?: return null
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
                        .onFailure { Log.w(TAG, "bindService threw for $component", it) }
                        .getOrDefault(false)
                    if (ok) cont.invokeOnCancellation { runCatching { app.unbindService(conn) } }
                    else finish(null)
                }
            } ?: run {
                connectionRef?.let { c -> runCatching { app.unbindService(c) } }
                return null
            }
            val serviceConnection = connectionRef ?: return null

            val closed = AtomicBoolean(false)
            val callback = object : IDiscordRpcCallback.Stub() {
                override fun onFrame(frame: String?) {}
                override fun onClose(code: Int, message: String?) {
                    Log.d(TAG, "Discord closed the connection: $code $message")
                    closed.set(true)
                }
            }
            val rpc = runCatching {
                IDiscordRpcService.Stub.asInterface(binder)
                    .connect(DiscordApplication.ID.toLong(), RPC_VERSION, callback)
            }.onFailure { Log.w(TAG, "connect failed", it) }.getOrNull()
            if (rpc == null) {
                runCatching { app.unbindService(serviceConnection) }
                return null
            }
            return DiscordLocalPresence(app, serviceConnection, rpc, closed)
        }
    }
}
