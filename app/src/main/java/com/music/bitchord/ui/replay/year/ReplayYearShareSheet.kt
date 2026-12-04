package com.music.bitchord.ui.replay.year

import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import com.music.bitchord.data.model.CARD_ART_PX
import com.music.bitchord.ui.replay.Cover
import com.music.bitchord.ui.replay.formatMinutes
import com.music.bitchord.R
import com.music.bitchord.ui.replay.ShareAction
import com.music.bitchord.ui.replay.cacheForSharing
import com.music.bitchord.ui.replay.saveToGallery
import com.music.bitchord.ui.replay.sendIntent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Sharing a card of the year story: the card itself, as it stood when it had
 * finished playing, not one of the ordinary Replay's posters.
 *
 * The card is laid out at full story size and drawn into a layer that the
 * preview shows scaled down, and once its artwork has had a moment to arrive
 * that layer is read back as the picture. So what is sent is what was seen,
 * at the phone's own resolution, with nothing drawn twice by hand.
 */
@Composable
fun ReplayYearShareSheet(year: ReplayYear, slide: YearSlide, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    val configuration = LocalConfiguration.current
    val previewWidth = minOf(
        (configuration.screenWidthDp * 0.58f).dp,
        (configuration.screenHeightDp * 0.36f * CARD_WIDTH / CARD_HEIGHT).dp,
        240.dp,
    )
    val pager = rememberPagerState(pageCount = { 3 })
    val selected = pager.settledPage
    val cardName = when (selected) {
        0 -> "overview"
        1 -> "highlights"
        else -> slide.name.lowercase()
    }
    var picture by remember(year, slide, selected) { mutableStateOf<Bitmap?>(null) }
    var saved by remember(year, slide, selected) { mutableStateOf(false) }
    var saving by remember(year, slide, selected) { mutableStateOf(false) }
    var sharing by remember(year, slide, selected) { mutableStateOf(false) }
    var failed by remember(year, slide, selected) { mutableStateOf(false) }

    LaunchedEffect(year, slide, selected, pager.isScrollInProgress) {
        if (pager.isScrollInProgress) return@LaunchedEffect
        if (picture != null) return@LaunchedEffect
        // The covers on the card come from the image cache, but a frame or
        // two late; read back too soon and they are blank tiles.
        delay(SETTLE_MS)
        picture = runCatching {
            layer.toImageBitmap().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, false)
        }.onFailure {
            if (it is kotlinx.coroutines.CancellationException) throw it
            failed = true
        }.getOrNull()
    }

    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 20.dp),
    ) {
        Text(
            text = stringResource(R.string.share_my_replay),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.W800,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        Text(
            text = stringResource(R.string.replay_share_card_description),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))

        HorizontalPager(
            state = pager,
            pageSize = PageSize.Fixed(previewWidth),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                horizontal = ((configuration.screenWidthDp.dp - 40.dp - previewWidth) / 2).coerceAtLeast(0.dp),
            ),
            pageSpacing = 12.dp,
            userScrollEnabled = !saving && !sharing,
            modifier = Modifier.fillMaxWidth(),
        ) { index ->
            BoxWithConstraints(
                Modifier.width(previewWidth)
                    .aspectRatio(CARD_WIDTH / CARD_HEIGHT)
                    .clip(RoundedCornerShape(18.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                val captured = if (index == selected) picture else null
                if (captured != null) {
                    Image(captured.asImageBitmap(), stringResource(R.string.your_replay),
                        modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                } else {
                    val scale = maxWidth / CARD_WIDTH.dp
                    val recording = if (index == selected) {
                        Modifier.drawWithContent {
                            layer.record { this@drawWithContent.drawContent() }
                            drawLayer(layer)
                        }
                    } else Modifier
                    val cardModifier = Modifier.requiredSize(CARD_WIDTH.dp, CARD_HEIGHT.dp)
                        .graphicsLayer { scaleX = scale; scaleY = scale }
                        .then(recording)
                        .clipToBounds()
                    when (index) {
                        0 -> ReplaySharePoster(year, highlights = false, modifier = cardModifier)
                        1 -> ReplaySharePoster(year, highlights = true, modifier = cardModifier)
                        else -> YearCardStill(year, slide, cardModifier)
                    }
                    if (index == selected && failed) {
                        Text(stringResource(R.string.couldnt_draw_picture), color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.align(Alignment.Center).background(Color.Black).padding(10.dp))
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            repeat(3) { index ->
                Box(
                    Modifier.size(30.dp).clickable(enabled = !saving && !sharing) {
                        scope.launch { pager.animateScrollToPage(index) }
                    },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(if (pager.currentPage == index) 9.dp else 6.dp)
                        .clip(CircleShape)
                        .background(if (pager.currentPage == index) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.28f)))
                }
            }
        }

        Spacer(Modifier.height(22.dp))

        val ready = picture != null && !pager.isScrollInProgress
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ShareAction(
                label = if (saved) stringResource(R.string.saved) else stringResource(R.string.save),
                icon = Icons.Rounded.Download,
                accent = false,
                enabled = ready && !saved && !saving && !sharing,
                saved = saved,
                busy = saving,
                modifier = Modifier.weight(1f),
            ) {
                val image = picture ?: return@ShareAction
                saving = true
                scope.launch {
                    try {
                        saved = saveToGallery(context, image, "${year.year}-${cardName}")
                    } finally {
                        saving = false
                    }
                }
            }
            ShareAction(
                label = stringResource(R.string.share),
                icon = Icons.Rounded.IosShare,
                accent = true,
                enabled = ready && !saving && !sharing,
                busy = sharing,
                modifier = Modifier.weight(1f),
            ) {
                val image = picture ?: return@ShareAction
                sharing = true
                scope.launch {
                    try {
                        val uri = cacheForSharing(context, image, fileName = "replay-${year.year}-${cardName}.png")
                            ?: return@launch
                        context.startActivity(
                            Intent.createChooser(sendIntent(uri), context.getString(R.string.share_your_replay)),
                        )
                        onDismiss()
                    } finally {
                        sharing = false
                    }
                }
            }
        }
    }
}

/** Share-only compositions: actual listening rankings, never example data. */
@Composable
private fun ReplaySharePoster(year: ReplayYear, highlights: Boolean, modifier: Modifier = Modifier) {
    val summary = year.data.summary
    val artist = summary.artists.firstOrNull()
    val song = summary.songs.firstOrNull()
    val album = summary.albums.firstOrNull()
    val accent = if (highlights) Color(0xFFF0B8F5) else Color(0xFFD1B4FF)
    Column(
        modifier.background(Brush.linearGradient(
            if (highlights) listOf(Color(0xFF190C28), Color(0xFF50245E), Color(0xFF100B18), Color(0xFF1C102B))
            else listOf(Color(0xFF10091D), Color(0xFF3C236A), Color(0xFF13101E), Color(0xFF09070F)),
        )).padding(25.dp),
    ) {
        Text("LYNER / REPLAY", color = accent, fontSize = 13.sp, fontWeight = FontWeight.W800, letterSpacing = 3.sp)
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(R.string.replay_year_summary_title, year.year.toString()),
            fontSize = 38.sp, lineHeight = 41.sp, fontWeight = FontWeight.W900, color = Color.White,
        )
        Spacer(Modifier.height(18.dp))
        Box(
            Modifier.fillMaxWidth().height(218.dp).clip(RoundedCornerShape(24.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF7543B6), Color(0xFF271640), Color(0xFFA55B95)))),
            contentAlignment = Alignment.Center,
        ) {
            if (highlights) {
                artist?.let {
                    Cover(it.artworkUrl, it.title, 124.dp, CircleShape, CARD_ART_PX,
                        modifier = Modifier.align(Alignment.TopStart).padding(14.dp), elevated = true)
                }
                song?.song?.let {
                    Cover(it.thumbnailUrl, it.title, 116.dp, RoundedCornerShape(15.dp), CARD_ART_PX,
                        modifier = Modifier.align(Alignment.TopEnd).padding(14.dp), elevated = true)
                }
                album?.let {
                    Cover(it.artworkUrl, it.title, 104.dp, RoundedCornerShape(15.dp), CARD_ART_PX,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(8.dp), elevated = true)
                }
            } else {
                Cover(artist?.artworkUrl ?: song?.song?.thumbnailUrl, artist?.title ?: song?.song?.title.orEmpty(),
                    186.dp, RoundedCornerShape(18.dp), CARD_ART_PX, elevated = true)
            }
        }
        Spacer(Modifier.height(20.dp))
        if (highlights) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1f)) {
                    artist?.let { PosterFact(stringResource(R.string.top_artist), it.title, accent) }
                    Spacer(Modifier.height(14.dp))
                    album?.let { PosterFact(stringResource(R.string.top_album), it.title, accent) }
                }
                Column(Modifier.weight(1f)) {
                    song?.let { PosterFact(stringResource(R.string.top_song), it.song.title, accent) }
                    Spacer(Modifier.height(14.dp))
                    summary.genres.firstOrNull()?.let { PosterFact(stringResource(R.string.top_genre), it.title, accent) }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                PosterRanking(stringResource(R.string.top_artists), summary.artists.take(5).map { it.title }, accent, Modifier.weight(1f))
                PosterRanking(stringResource(R.string.top_songs), summary.songs.take(5).map { it.song.title }, accent, Modifier.weight(1f))
            }
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Column(Modifier.weight(1f)) {
                PosterFact(stringResource(R.string.minutes_listened), formatMinutes(summary.totalMs), accent)
            }
            if (!highlights) summary.genres.firstOrNull()?.let {
                Column(Modifier.weight(1f)) { PosterFact(stringResource(R.string.top_genre), it.title, accent) }
            }
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(accent.copy(alpha = 0.35f)))
        Spacer(Modifier.height(12.dp))
        Text("Lyner Replay  /  ${year.year}", color = accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun PosterFact(label: String, value: String, accent: Color) {
    Text(label, color = accent, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    Text(value, color = Color.White, fontSize = 22.sp, lineHeight = 25.sp,
        fontWeight = FontWeight.W800, maxLines = 2, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun PosterRanking(label: String, names: List<String>, accent: Color, modifier: Modifier) {
    Column(modifier) {
        Text(label, color = accent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        names.forEachIndexed { index, name ->
            Text("${index + 1}  $name", color = Color.White, fontSize = 16.sp, lineHeight = 22.sp,
                fontWeight = FontWeight.W600, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The card's size as the picture is drawn, in dp: a phone's width, at the story's 9:16. */
private const val CARD_WIDTH = 405f
private const val CARD_HEIGHT = 720f

private const val SETTLE_MS = 1_200L
