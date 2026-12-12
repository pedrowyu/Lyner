package com.music.bitchord.data.backup

import android.content.Context
import com.music.bitchord.data.souls.SoulsClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Keeps the Souls connections in the signed-in Google account, so they come
 * back after a reinstall or on a new phone. It is one file in the app's own
 * Drive folder, shared by all of the account's devices (not per device like
 * the listening history), merged both ways: connections made anywhere are
 * kept, and one left anywhere stays left.
 */
internal object SoulsDriveSync {
    private const val NAME = "souls.json.gz"
    private const val KIND = "kind"
    private const val KIND_SOULS = "souls"
    private val lock = Mutex()

    /** Returns true when this phone's list changed. */
    suspend fun sync(context: Context, token: String): Boolean = lock.withLock {
        withContext(Dispatchers.IO) {
            val file = DriveApi.listAll(token).firstOrNull { it.properties[KIND] == KIND_SOULS }
            val remote = file?.let { SoulsClient.Snapshot.parse(gunzip(DriveApi.download(token, it.id)).decodeToString()) }
            val local = SoulsClient.snapshot(context)
            val merged = SoulsClient.Snapshot.merge(local, remote)
            val changedHere = !merged.sameAs(local)
            if (changedHere) SoulsClient.adopt(context, merged)
            if (remote == null || !merged.sameAs(remote)) {
                if (remote != null || merged.members.isNotEmpty() || merged.left.isNotEmpty()) {
                    DriveApi.put(token, NAME, gzip(merged.toJson().toByteArray()), mapOf(KIND to KIND_SOULS), file?.id)
                }
            }
            changedHere
        }
    }

    private fun gzip(bytes: ByteArray): ByteArray =
        ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

    private fun gunzip(bytes: ByteArray): ByteArray = GZIPInputStream(bytes.inputStream()).use { it.readBytes() }
}
