package com.music.bitchord.data.lyrics

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Lyrics kept on the device for every song they were found for, so a song
 * heard once still has its words with no connection — not only the ones
 * downloaded, which carry theirs inside the file (see [EmbeddedLyrics]).
 *
 * Stored as enhanced LRC, the same form the downloads write, so word timing
 * survives. One small file per video id under filesDir/lyrics; the oldest go
 * once there are more than [MAX_FILES].
 */
object OfflineLyrics {

    private const val MAX_FILES = 3000
    private const val MAX_CHARS = 256 * 1024
    @Volatile private var dir: File? = null

    fun install(context: Context) {
        dir = File(context.filesDir, "lyrics").apply { mkdirs() }
    }

    private fun fileOf(videoId: String): File? {
        val d = dir ?: return null
        if (videoId.isBlank()) return null
        val safe = videoId.replace(Regex("[^A-Za-z0-9_-]"), "_")
        return File(d, "$safe.lrc")
    }

    fun has(videoId: String): Boolean = fileOf(videoId)?.isFile == true

    suspend fun read(videoId: String): List<LyricLine>? = withContext(Dispatchers.IO) {
        val f = fileOf(videoId)?.takeIf { it.isFile } ?: return@withContext null
        runCatching {
            f.setLastModified(System.currentTimeMillis())
            EmbeddedLyrics.linesOf(f.readText())?.withBackgroundVocals()
        }.getOrNull()
    }

    suspend fun save(videoId: String, lines: List<LyricLine>) = withContext(Dispatchers.IO) {
        if (lines.none { it.text.isNotBlank() }) return@withContext
        val f = fileOf(videoId) ?: return@withContext
        runCatching {
            val text = lines.toEnhancedLrc().takeIf { it.isNotBlank() && it.length <= MAX_CHARS }
                ?: lines.toLrc().takeIf { it.isNotBlank() && it.length <= MAX_CHARS }
                ?: return@runCatching
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            prune(f.parentFile)
        }
    }

    private fun prune(d: File?) {
        val files = d?.listFiles { file -> file.name.endsWith(".lrc") } ?: return
        if (files.size <= MAX_FILES) return
        files.sortedBy { it.lastModified() }.take(files.size - MAX_FILES).forEach { it.delete() }
    }
}
