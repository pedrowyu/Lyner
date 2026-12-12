package com.music.bitchord.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.music.bitchord.R
import com.music.bitchord.data.YtMusicRepository
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.SearchResult
import com.music.bitchord.data.model.Song
import kotlinx.coroutines.delay

/**
 * Find any song to send or add, the way Spotify's chat does: a search box,
 * then rows with the cover (tap it to hear the song), the title, "Song •
 * artist", and one button — [actionLabel] — that becomes a tick once used.
 * With nothing typed it offers [suggestions] (what's playing, for one).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SongSearchSheet(
    actionLabel: String,
    onPick: (Song) -> Unit,
    onDismiss: () -> Unit,
    onPreview: ((Song) -> Unit)? = null,
    suggestions: List<Song> = emptyList(),
    alreadyIn: Set<String> = emptySet(),
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Song>?>(null) }
    var picked by remember { mutableStateOf(alreadyIn) }
    // With nothing typed: what was played lately, as Spotify's chat opens.
    var recent by remember { mutableStateOf<List<Song>?>(null) }
    LaunchedEffect(Unit) {
        recent = (suggestions + YtMusicRepository.history().getOrNull().orEmpty())
            .filter { Regex("[A-Za-z0-9_-]{11}").matches(it.videoId) }
            .distinctBy { it.videoId }
            .take(30)
    }
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) { results = null; return@LaunchedEffect }
        delay(350) // typing settles before asking
        results = null
        results = YtMusicRepository.search(q, SearchFilter.SONGS).getOrNull().orEmpty()
            .mapNotNull { r ->
                when (r) {
                    is SearchResult.Track -> r.song
                    is SearchResult.TopTrack -> r.song
                    is SearchResult.Browse -> null
                }
            }
            .filter { Regex("[A-Za-z0-9_-]{11}").matches(it.videoId) }
            .distinctBy { it.videoId }
            .take(30)
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = SoulsSurface) {
        Column(Modifier.fillMaxWidth().fillMaxHeight(0.92f).imePadding()) {
            TextField(
                query, { query = it.take(100) }, singleLine = true,
                placeholder = { Text(stringResource(R.string.souls_search_songs)) },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                shape = RoundedCornerShape(12.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = SoulsRaised, unfocusedContainerColor = SoulsRaised,
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
            val typing = query.trim().length >= 2
            if (!typing) {
                Text(
                    stringResource(R.string.song_search_recent), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp),
                )
            }
            val shown = if (typing) results else recent
            if (shown == null) {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = SoulsViolet)
                }
                return@Column
            }
            LazyColumn(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                items(shown, key = { it.videoId }) { song ->
                    val done = song.videoId in picked
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            Modifier.size(56.dp).clip(RoundedCornerShape(6.dp))
                                .clickable(enabled = onPreview != null) { onPreview?.invoke(song) },
                            contentAlignment = Alignment.Center,
                        ) {
                            SoulsArtwork(song.thumbnailUrl.orEmpty(), Modifier.size(56.dp), corner = 6.dp)
                            if (onPreview != null) {
                                Box(Modifier.size(56.dp).background(Color.Black.copy(alpha = 0.25f)))
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(song.title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                stringResource(R.string.song_search_kind_song) + " • " + song.artist,
                                color = Color.White.copy(alpha = 0.6f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Button(
                            enabled = !done,
                            onClick = { picked = picked + song.videoId; onPick(song) },
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SoulsRaised, contentColor = Color.White,
                                disabledContainerColor = SoulsRaised, disabledContentColor = SoulsLavender,
                            ),
                        ) {
                            if (done) Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                            else Text(actionLabel, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}
