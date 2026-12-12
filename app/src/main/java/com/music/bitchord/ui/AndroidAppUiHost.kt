package com.music.bitchord.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.data.AppleCatalogue
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.canvas.AppleArtistArtRepository
import com.music.bitchord.data.canvas.CanvasArtwork
import com.music.bitchord.data.canvas.CanvasRepository
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.download.Downloads

/** The shared pages' settings and downloads, answered from the phone's own stores. */
object AndroidAppUiHost : AppUiHost {
    lateinit var context: android.content.Context
    override val swipeToPlayNext = AppSettings.swipeToPlayNext
    override val pinnedPlaylists = AppSettings.pinnedPlaylists
    override val librarySort = AppSettings.librarySort

    @Composable
    override fun downloadedIds(): Set<String> {
        val saved by Downloads.saved.collectAsStateWithLifecycle()
        return saved.keys
    }

    override suspend fun releaseMotion(album: String, artist: String): CanvasArtwork? {
        if (!AppSettings.animatedCanvas.value || album.isBlank() || artist.isBlank()) return null
        return CanvasRepository.canvasForAlbum(album, artist)
    }

    /**
     * The clip the artist page plays, off the same proven Apple lookup — so
     * opening the artist from the card costs nothing more, and a card never
     * moves with somebody else's face. The YouTube page it is proved against is
     * fetched only when that lookup hasn't settled already.
     */
    override suspend fun artistMotion(browseId: String, artistName: String): CanvasArtwork? {
        if (!AppSettings.animatedCanvas.value) return null
        val art = AppleArtistArtRepository.artFor(browseId, artistName) {
            YtMusicRepository.artistLanding(browseId).getOrNull()?.let(AppleCatalogue::titlesOf).orEmpty()
        }
        return art?.videoUrl?.let { CanvasArtwork(url = it) }
    }

    @Composable
    override fun peopleSearchLabel(): String? = androidx.compose.ui.res.stringResource(com.music.bitchord.R.string.search_people)

    @Composable
    override fun PeopleResults(query: String) = com.music.bitchord.ui.screens.PeopleSearchResults(query)

    override fun shareRatedSongs(stars: Int, songs: List<com.music.bitchord.data.model.ShelfItem>) {
        if (songs.isEmpty()) return
        com.music.bitchord.ui.share.PlaylistShare.open(
            com.music.bitchord.ui.share.PlaylistShareRequest(
                title = "★".repeat(stars.coerceIn(1, 5)) + "☆".repeat(5 - stars.coerceIn(1, 5)),
                subtitle = context.getString(com.music.bitchord.R.string.rated_card_subtitle),
                coverUrl = songs.first().thumbnailUrl,
                tracks = songs.map { com.music.bitchord.ui.share.PlaylistShareTrack(it.title, it.subtitle, it.thumbnailUrl) },
            ),
        )
    }
}
