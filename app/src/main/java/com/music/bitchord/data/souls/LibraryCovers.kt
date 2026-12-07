package com.music.bitchord.data.souls

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * The covers of Souls and collaborative playlists, for their Library cards: the
 * picture chosen for the playlist (a gallery picture is kept as a file here),
 * else the first song's. Remembered as each playlist is opened.
 */
internal object LibraryCovers {
    /** Ticks when a cover changes, so the Library redraws its cards. */
    val changed = MutableStateFlow(0)

    private fun prefs(context: Context) = context.getSharedPreferences("library_covers", Context.MODE_PRIVATE)

    fun get(context: Context, key: String): String? = prefs(context).getString(key, null)

    /** Keeps [playlist]'s cover under [key] (a Library id). */
    suspend fun remember(context: Context, key: String, playlist: JSONObject?) = withContext(Dispatchers.IO) {
        playlist ?: return@withContext
        val art = playlist.optString("artwork")
        val tracks = playlist.optJSONArray("tracks")
        val first = (0 until (tracks?.length() ?: 0)).firstNotNullOfOrNull { i ->
            SoulsClient.safeArtwork(tracks!!.optJSONObject(i)?.optString("artwork")).takeIf { it.isNotBlank() }
        }
        val folder = File(context.filesDir, "library_covers").apply { mkdirs() }
        val name = key.hashCode().toUInt().toString(16)
        val cover = when {
            art.startsWith("data:image/") -> runCatching {
                // Named by the picture, so a new cover is a new address the card reloads.
                val file = File(folder, "$name-${art.hashCode().toUInt().toString(16)}.img")
                if (!file.exists()) {
                    folder.listFiles { f -> f.name.startsWith("$name-") }?.forEach { it.delete() }
                    file.writeBytes(Base64.decode(art.substringAfter(','), Base64.DEFAULT))
                }
                "file://" + file.absolutePath
            }.getOrNull()
            SoulsClient.safeArtwork(art).isNotBlank() -> SoulsClient.safeArtwork(art)
            else -> first
        }
        if (cover != get(context, key)) {
            prefs(context).edit().putString(key, cover).apply()
            changed.value = changed.value + 1
        }
    }
}
