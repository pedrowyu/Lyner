package com.music.bitchord.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.R
import com.music.bitchord.connect.LynerConnect
import com.music.bitchord.data.model.Song
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The mini player while the music plays on a Lyner TV: the TV's song, its
 * progress, and play/pause, next and previous sent to the TV. Tapping it
 * opens the device list, where the music can come back to the phone.
 */
@Composable
fun ConnectRemoteBar(
    hazeState: HazeState,
    modifier: Modifier = Modifier,
) {
    val connect by LynerConnect.state.collectAsStateWithLifecycle()
    val tv = connect.playingOn ?: return
    val scope = rememberCoroutineScope()
    var showDevices by remember { mutableStateOf(false) }
    // Optimistic play/pause, so the button answers before the TV does.
    var playing by remember(connect.remote?.playing) { mutableStateOf(connect.remote?.playing ?: true) }

    LaunchedEffect(tv) {
        while (true) {
            LynerConnect.refresh()
            delay(1_000)
        }
    }

    val remote = connect.remote
    val song = remote?.song ?: Song(videoId = "", title = tv.name, artist = "", thumbnailUrl = null)
    Column(modifier) {
        Text(
            text = stringResource(R.string.lyner_connect_on_tv, tv.name),
            modifier = Modifier.padding(start = 14.dp, bottom = 4.dp),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
            color = Color(0xFF7FD4A8),
        )
        MiniPlayer(
            song = song,
            isPlaying = playing,
            isLoading = remote == null,
            hazeState = hazeState,
            onPlayPause = {
                playing = !playing
                scope.launch { LynerConnect.control(if (playing) "play" else "pause") }
            },
            onNext = { scope.launch { LynerConnect.control("next") } },
            onPrevious = { scope.launch { LynerConnect.control("previous") } },
            onExpand = { showDevices = true },
            modifier = Modifier.fillMaxWidth(),
        )
        if (remote != null && remote.durationMs > 0) {
            val fraction = (remote.positionMs.toFloat() / remote.durationMs).coerceIn(0f, 1f)
            Box(
                Modifier
                    .padding(horizontal = 18.dp, vertical = 3.dp)
                    .fillMaxWidth()
                    .height(2.dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(Color.White.copy(alpha = 0.18f)),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fraction)
                        .height(2.dp)
                        .background(Color(0xFF7FD4A8)),
                )
            }
        }
    }
    if (showDevices) {
        CastDialog(hazeState = hazeState, onDismiss = { showDevices = false })
    }
}
