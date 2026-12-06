package com.music.bitchord.ui.replay

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.music.bitchord.R
import com.music.bitchord.data.model.ROW_ART_PX
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.artworkAt
import com.music.bitchord.data.stats.ArtistFacts
import com.music.bitchord.data.stats.ReplayPeriod
import com.music.bitchord.data.stats.ReplaySummary
import com.music.bitchord.ui.components.PAGE_GUTTER
import com.music.bitchord.ui.icons.BitChordIcons
import com.music.bitchord.ui.player.MeshGradientBackground
import com.music.bitchord.ui.player.rememberArtworkColors
import com.music.bitchord.ui.theme.AccentRed

/** Whether the Replay page is being shown in dark mode (vs light). */
@Composable
private fun isDarkMode(): Boolean =
    MaterialTheme.colorScheme.background.luminance() < 0.5f

/**
 * The Replay page: four headline cards, four charts and a way to play or share
 * the lot.
 *
 * ## Two ways in to the same numbers
 *
 * The headline cards also live on the Library page, where each one opens this
 * page at its matching chart. They remain here as Replay's own visual summary;
 * the ranked lists below answer the follow-up questions those cards provoke.
 *
 * ## Why the page is washed in the top song's colours
 *
 * The mesh backdrop is the player's, and that is the point: this page is about
 * one particular year of listening, and running it in the colours of the record
 * that defined that year ties the two together without a line of copy saying so.
 * It also means two people's Replays do not look alike, which a fixed brand
 * gradient could never manage.
 */
@Composable
fun ReplayScreen(
    state: ReplayState,
    /** The signed-in account name embossed on the Replay cards. */
    holder: String,
    onPeriodChange: (ReplayPeriod) -> Unit,
    onOpenStory: (ReplayStoryPage) -> Unit,
    onPlaySong: (Song) -> Unit,
    /**
     * Opens the artist's page. The browse id is null for most rows — an artist
     * is counted by name, and the id only rides along when the track that
     * credited them carried one — so the caller has to be able to find the page
     * from the name alone. Same for the album below.
     */
    onOpenArtist: (String?, String) -> Unit,
    onOpenAlbum: (String?, String, String?, String?) -> Unit,
    onShare: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    landingPage: ReplayStoryPage = ReplayStoryPage.INTRO,
) {
    val context = LocalContext.current
    val summary = state.summary
    var detailPage by rememberSaveable(state.period, state.month.toString()) {
        mutableStateOf(landingPage.takeUnless { it == ReplayStoryPage.INTRO })
    }
    BackHandler(enabled = detailPage != null) { detailPage = null }
    LaunchedEffect(landingPage) {
        if (landingPage != ReplayStoryPage.INTRO) detailPage = landingPage
    }

    Box(modifier.fillMaxSize()) {
        // The mesh is built to sit behind a player, where the only thing over it
        // is a handful of large controls. A page of ranked lists needs a good
        // deal more separation than that, so most of it is put back under ink.
        val dark = isDarkMode()
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        if (dark) listOf(
                            Color(0xFF1B102B),
                            Color(0xFF0C0812),
                            Color(0xFF08070A),
                        ) else listOf(
                            Color(0xFFF3E9FF),
                            Color(0xFFFAF7FF),
                            Color.White,
                        ),
                    ),
                ),
        )

        val textColor = if (dark) Color.White else Color.Black
        val textVariant = if (dark) Color.White.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.55f)

        if (detailPage == null || summary == null || summary.isEmpty) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
        ) {
            item("heading") { Heading(state, onPeriodChange, dark) }

            when {
                state.loading && summary == null -> item("loading") {
                    Box(Modifier.fillMaxWidth().padding(64.dp), Alignment.Center) {
                        CircularProgressIndicator(color = textColor.copy(alpha = 0.6f))
                    }
                }
                summary == null || summary.isEmpty -> item("empty") { EmptyReplay(state.period, dark) }
                else -> {
                    item("cards") {
                        ReplayOverviewGrid(
                            cards = summary.cards(context),
                            summary = summary,
                            dark = dark,
                            onCardClick = { detailPage = it },
                        )
                    }
                    item("open") {
                        Column {
                            ReplayActionRow(
                                Icons.Rounded.IosShare,
                                stringResource(R.string.share_my_replay),
                                dark,
                                onShare,
                            )
                            ReplayActionRow(BitChordIcons.Play, stringResource(R.string.play_your_replay), dark) {
                                onOpenStory(ReplayStoryPage.INTRO)
                            }
                        }
                    }

                    item("habits") { Habits(summary, dark) }
                }
            }
        }
        } else {
            val selected = detailPage ?: ReplayStoryPage.MINUTES
            androidx.compose.runtime.key(selected) {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().background(if (dark) Color(0xFF100B19) else Color(0xFFF8F4FC)),
                    contentPadding = contentPadding,
                ) {
                    item("detail-heading") {
                        Column(Modifier.padding(horizontal = PAGE_GUTTER + 4.dp)) {
                            Spacer(Modifier.height(46.dp))
                            Row(Modifier.clickable { detailPage = null }.padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Text("‹", color = textColor, fontSize = 30.sp)
                                Spacer(Modifier.width(10.dp))
                                Text(stringResource(R.string.replay), color = textColor, fontWeight = FontWeight.W700)
                            }
                            Text(summary.localizedLabel(context), color = textVariant)
                        }
                    }
                    when (selected) {
                        ReplayStoryPage.SONGS -> chart("songs", "Top 10 · " + context.getString(R.string.top_songs), summary.songRows(10), dark, { i ->
                            summary.songs.getOrNull(i)?.let { detailPage = null; onPlaySong(it.song) }
                        })
                        ReplayStoryPage.ARTISTS -> chart("artists", "Top 10 · " + context.getString(R.string.top_artists), summary.artistRows(10), dark, { i ->
                            summary.artists.getOrNull(i)?.let { detailPage = null; onOpenArtist(it.browseId, it.title) }
                        }, circular = true)
                        ReplayStoryPage.ALBUMS -> chart("albums", "Top 10 · " + context.getString(R.string.top_albums), summary.albumRows(10), dark, { i ->
                            summary.albums.getOrNull(i)?.let { detailPage = null; onOpenAlbum(it.browseId, it.title, it.subtitle, it.artworkUrl) }
                        })
                        else -> {
                            item("minutes") {
                                summary.cards(context).firstOrNull { it.page == ReplayStoryPage.MINUTES }?.let {
                                    ReplayOverviewTile(it, dark, Modifier.fillMaxWidth().padding(PAGE_GUTTER), onCardClick = { onOpenStory(ReplayStoryPage.MINUTES) })
                                }
                            }
                            item("habits") { Habits(summary, dark) }
                            if (summary.genres.isNotEmpty()) chart("genres", context.getString(R.string.top_genres), summary.genreRows(10), dark, {})
                        }
                    }
                }
            }
        }
    }
}

// ── Heading ─────────────────────────────────────────────────────────────────

@Composable
private fun Heading(state: ReplayState, onPeriodChange: (ReplayPeriod) -> Unit, dark: Boolean) {
    val context = LocalContext.current
    val textColor = if (dark) Color.White else Color.Black
    Column(Modifier.padding(horizontal = PAGE_GUTTER + 4.dp)) {
        Spacer(Modifier.height(48.dp))
        Text(
            text = stringResource(R.string.replay),
            style = MaterialTheme.typography.displayLarge,
            fontWeight = FontWeight.W800,
            color = textColor,
        )
        Text(
            text = if (state.period == ReplayPeriod.THIS_MONTH) localizedMonth(state.month)
                else state.summary?.localizedLabel(context) ?: state.period.localizedChip(context),
            style = MaterialTheme.typography.titleMedium,
            color = textColor.copy(alpha = 0.6f),
        )
        Spacer(Modifier.height(14.dp))
        if (state.annualAvailable) {
            PeriodPicker(state.period, onPeriodChange, dark)
        }
        if (state.period == ReplayPeriod.THIS_MONTH) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                items(state.availableMonths, key = { it.toString() }) { month ->
                    val selected = month == state.month
                    Text(
                        localizedMonth(month),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.W700,
                        color = if (selected) Color.White else textColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (selected) Color(0xFF6D28D9) else textColor.copy(alpha = 0.10f))
                            .clickable { state.onMonthChange(month) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(18.dp))
    }
}

/**
 * The four stretches a Replay can cover.
 *
 * Weeks and months rather than a date range, because that is the granularity the
 * listening is actually kept at — see [com.music.bitchord.data.stats.ListeningStats].
 * A "last 30 days" chip would have to be answered from monthly totals, which
 * would make it a lie for the first thirty days of every month.
 */
@Composable
private fun PeriodPicker(selected: ReplayPeriod, onSelect: (ReplayPeriod) -> Unit, dark: Boolean) {
    val context = LocalContext.current
    val textColor = if (dark) Color.White else Color.Black
    // Four equal shares of the full width, each held to one line. Sized to
    // their labels instead, the chips ran past the edge on a narrow phone and
    // the last was squeezed into whatever was left, one letter to a line.
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(textColor.copy(alpha = 0.10f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf(ReplayPeriod.THIS_MONTH, ReplayPeriod.THIS_YEAR).forEach { period ->
            val active = period == selected
            val background by animateColorAsState(
                if (active) textColor.copy(alpha = 0.92f) else Color.Transparent,
                tween(160),
                label = "periodChip",
            )
            Text(
                text = period.localizedTab(context),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.W700,
                color = if (active) if (dark) Color.Black else Color.White else textColor.copy(alpha = 0.75f),
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(background)
                    .clickable { onSelect(period) }
                    .padding(horizontal = 6.dp, vertical = 8.dp),
            )
        }
    }
}

// ── The cards ───────────────────────────────────────────────────────────────

/** A glanceable overview for the selected period. All values come from ReplaySummary. */
@Composable
private fun ReplayOverviewGrid(
    cards: List<ReplayHeroCard>,
    summary: ReplaySummary,
    dark: Boolean,
    onCardClick: (ReplayStoryPage) -> Unit,
) {
    val byPage = cards.associateBy { it.page }
    val minutes = byPage[ReplayStoryPage.MINUTES]
    val artist = byPage[ReplayStoryPage.ARTISTS]
    val song = byPage[ReplayStoryPage.SONGS]
    val album = byPage[ReplayStoryPage.ALBUMS]
    Column(
        Modifier.fillMaxWidth().padding(horizontal = PAGE_GUTTER + 4.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        minutes?.let {
            ReplayOverviewTile(it, dark, Modifier.fillMaxWidth(), onCardClick)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOfNotNull(artist, song).forEach { card ->
                ReplayOverviewTile(card, dark, Modifier.weight(1f), onCardClick)
            }
        }
        album?.let { ReplayOverviewTile(it, dark, Modifier.fillMaxWidth(), onCardClick) }
        if (summary.partyMs > 0L) {
            Text("Party", color = if (dark) Color(0xFFD8B4FE) else Color(0xFF6D28D9),
                fontSize = 22.sp, fontWeight = FontWeight.W800)
            Text(stringResource(R.string.minutes_listened) + " · " + formatMinutes(summary.partyMs),
                color = if (dark) Color.White else Color.Black)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                summary.topPartyArtist?.let {
                    PartyReplayFact(stringResource(R.string.top_artist), it.title, it.artworkUrl, true, dark, Modifier.weight(1f))
                }
                summary.topPartySong?.let {
                    PartyReplayFact(stringResource(R.string.top_song), it.song.title, it.song.thumbnailUrl, false, dark, Modifier.weight(1f))
                }
            }
        }
        SoulsReplaySection(summary, dark)
    }
}

/**
 * Souls in Replay, from what this phone measured or completed itself: minutes
 * played from Souls shared playlists (already part of the totals above, never
 * added to them) and the connections completed in the period. Nothing about
 * the other person is shown, so a shared Replay card reveals no one.
 */
@Composable
private fun SoulsReplaySection(summary: ReplaySummary, dark: Boolean) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val range = androidx.compose.runtime.remember(summary.monthKey, summary.period) {
        summary.monthKey?.let { key ->
            runCatching { java.time.YearMonth.parse(key) }.getOrNull()?.let { it.atDay(1) to it.atEndOfMonth() }
        } ?: summary.period.range(java.time.LocalDate.now())
    }
    val matches by androidx.compose.runtime.produceState(
        initialValue = emptyList<com.music.bitchord.data.souls.SoulsReplayLog.Entry>(), range,
    ) { value = com.music.bitchord.data.souls.SoulsReplayLog.between(context, range) }
    if (summary.soulsMs <= 0L && matches.isEmpty()) return
    val accent = if (dark) Color(0xFFD8B4FE) else Color(0xFF6D28D9)
    val ink = if (dark) Color.White else Color.Black
    Text("souls.", color = accent, fontSize = 22.sp, fontWeight = FontWeight.W800)
    if (matches.isNotEmpty()) {
        Text(
            context.resources.getQuantityString(R.plurals.replay_souls_connections, matches.size, matches.size) +
                " · " + stringResource(R.string.replay_souls_best, matches.maxOf { it.percent }),
            color = ink,
        )
    }
    if (summary.soulsMs > 0L) {
        Text(stringResource(R.string.replay_souls_minutes) + " · " + formatMinutes(summary.soulsMs), color = ink)
        summary.topSoulsSong?.let {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PartyReplayFact(stringResource(R.string.top_song), it.song.title, it.song.thumbnailUrl, false, dark, Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PartyReplayFact(label: String, name: String, art: String?, circular: Boolean, dark: Boolean, modifier: Modifier) {
    val ink = if (dark) Color.White else Color(0xFF20152D)
    val accent = if (dark) Color(0xFFD8B4FE) else Color(0xFF6D28D9)
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier.clip(shape).background(if (dark) Color(0xFF251737) else Color(0xFFF5EEFF))
            .border(1.dp, accent.copy(alpha = 0.16f), shape).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(label, color = accent, style = MaterialTheme.typography.labelLarge, maxLines = 2)
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f)
                .clip(if (circular) CircleShape else RoundedCornerShape(14.dp))
                .background(accent.copy(alpha = 0.12f)),
            contentAlignment = Alignment.Center,
        ) {
            if (art != null) {
                AsyncImage(art.artworkAt(com.music.bitchord.data.model.CARD_ART_PX),
                    contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Text(name.take(1).uppercase(), color = accent, fontSize = 32.sp, fontWeight = FontWeight.W800)
            }
        }
        Text(name, color = ink, fontWeight = FontWeight.W700, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ReplayOverviewTile(
    card: ReplayHeroCard,
    dark: Boolean,
    modifier: Modifier,
    onCardClick: (ReplayStoryPage) -> Unit,
) {
    val ink = if (dark) Color.White else Color(0xFF20152D)
    val accent = if (dark) Color(0xFFD8B4FE) else Color(0xFF6D28D9)
    val shape = RoundedCornerShape(20.dp)
    val minutes = card.page == ReplayStoryPage.MINUTES
    val wideAlbum = card.page == ReplayStoryPage.ALBUMS
    Column(
        modifier
            .clip(shape)
            .background(
                Brush.linearGradient(
                    if (dark) listOf(Color(0xFF251737), Color(0xFF151019))
                    else listOf(Color(0xFFF5EEFF), Color(0xFFFFFBFF)),
                ),
            )
            .border(1.dp, accent.copy(alpha = 0.16f), shape)
            .clickable { onCardClick(card.page) }
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = card.label,
                color = accent,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(BitChordIcons.ChevronRight, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = card.value,
            fontSize = if (minutes) 44.sp else 20.sp,
            lineHeight = if (minutes) 46.sp else 23.sp,
            fontWeight = FontWeight.W800,
            color = ink,
            maxLines = if (minutes) 1 else 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!minutes) {
            Spacer(Modifier.height(12.dp))
            val artworkShape = if (card.page == ReplayStoryPage.ARTISTS) CircleShape else RoundedCornerShape(14.dp)
            Box(
                (if (wideAlbum) Modifier.size(116.dp) else Modifier.fillMaxWidth().aspectRatio(1f)).clip(artworkShape)
                    .background(accent.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                if (card.artworkUrl != null) {
                    AsyncImage(
                        model = card.artworkUrl.artworkAt(com.music.bitchord.data.model.CARD_ART_PX),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(card.value.take(1).uppercase(), color = accent, fontSize = 36.sp, fontWeight = FontWeight.W800)
                }
            }
        }
        card.detail?.let {
            Spacer(Modifier.height(8.dp))
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = ink.copy(alpha = 0.66f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}


/**
 * The wallet of cards, wherever it is drawn.
 *
 * It lives on the Library page rather than here — see [ReplayScreen]'s note on
 * where each half of Replay belongs — but it is defined alongside the page it
 * summarises, because the two have to keep saying the same thing.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ReplayCardRow(
    cards: List<ReplayHeroCard>,
    holder: String,
    memberSince: String?,
    onCardClick: (ReplayStoryPage) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = PAGE_GUTTER + 4.dp),
) {
    val rowState = rememberLazyListState()
    LazyRow(
        modifier = modifier,
        state = rowState,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        flingBehavior = rememberSnapFlingBehavior(lazyListState = rowState),
    ) {
        items(cards, key = { it.label }) { card ->
            ReplayCreditCard(
                label = card.label,
                value = card.value,
                detail = card.detail,
                artworkUrl = card.artworkUrl,
                holder = holder,
                memberSince = memberSince,
                onClick = { onCardClick(card.page) },
                modifier = Modifier.width(300.dp),
            )
        }
    }
}

/**
 * Lazy-list index of a chart title after the heading, card row and Replay action.
 * Each preceding chart contributes its title, visible rows and trailing gap.
 */
private fun replayChartIndex(summary: ReplaySummary, page: ReplayStoryPage): Int {
    val songs = summary.songRows(CHART_LENGTH)
    val artists = summary.artistRows(CHART_LENGTH)
    fun span(rows: List<ReplayRow>): Int = if (rows.isEmpty()) 0 else rows.size + 2

    return when (page) {
        ReplayStoryPage.SONGS -> 3
        ReplayStoryPage.ARTISTS -> 3 + span(songs)
        ReplayStoryPage.ALBUMS -> 3 + span(songs) + span(artists)
        else -> 0
    }
}

/**
 * The two things this page can do, drawn the same way.
 *
 * They sit at either end of it and are the same kind of act — open the Replay,
 * send the Replay — so they have no business looking unalike. The share button
 * used to be a filled red slab, which on a page with no destructive control on
 * it was the loudest thing there and read like one.
 */
@Composable
private fun ReplayActionRow(icon: ImageVector, label: String, dark: Boolean, onClick: () -> Unit) {
    val textColor = if (dark) Color.White else Color.Black
    Row(
        Modifier
            .padding(horizontal = PAGE_GUTTER + 4.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(textColor.copy(alpha = 0.12f))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = textColor,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            color = textColor,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = BitChordIcons.ChevronRight,
            contentDescription = null,
            tint = textColor.copy(alpha = 0.5f),
            modifier = Modifier.size(16.dp),
        )
    }
}

// ── Charts ──────────────────────────────────────────────────────────────────

private fun LazyListScope.chart(
    key: String,
    title: String,
    rows: List<ReplayRow>,
    dark: Boolean,
    onClick: (Int) -> Unit,
    circular: Boolean = false,
) {
    if (rows.isEmpty()) return
    item("$key-title") { SectionTitle(title, dark) }
    // The rank is in the key so two rows can never share one: a duplicate key
    // crashes the whole list, and the data behind these rows is years of files
    // written by older builds.
    items(rows, key = { "$key-${it.rank}-${it.key}" }) { row ->
        ReplayChartRow(row, circular, dark) { onClick(row.rank - 1) }
    }
    item("$key-gap") { Spacer(Modifier.height(20.dp)) }
}

@Composable
private fun SectionTitle(text: String, dark: Boolean) {
    val textColor = if (dark) Color.White else Color.Black
    Text(
        text = text,
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.W800,
        color = textColor,
        modifier = Modifier.padding(
            start = PAGE_GUTTER + 4.dp,
            end = PAGE_GUTTER + 4.dp,
            top = 8.dp,
            bottom = 10.dp,
        ),
    )
}

@Composable
private fun ReplayChartRow(row: ReplayRow, circular: Boolean, dark: Boolean, onClick: () -> Unit) {
    val textColor = if (dark) Color.White else Color.Black
    val textVariant = if (dark) Color.White.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.55f)
    val shape = if (circular) CircleShape else RoundedCornerShape(6.dp)
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = PAGE_GUTTER + 4.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RankBadge(row.rank, Color(0xFFAB82FF))
        if (row.artworkUrl != null) {
            AsyncImage(
                model = row.artworkUrl.artworkAt(ROW_ART_PX),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(48.dp).clip(shape),
            )
        } else {
            InitialTile(row.title, 48.dp, shape)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = row.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.W600,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = listOfNotNull(row.subtitle, formatListening(LocalContext.current, row.ms))
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = textVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (row.plays > 0) {
            Text(
                text = row.plays.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = textColor.copy(alpha = 0.45f),
            )
        }
    }
}

// ── Tail ────────────────────────────────────────────────────────────────────

@Composable
private fun Habits(summary: ReplaySummary, dark: Boolean) {
    val context = LocalContext.current
    Column(Modifier.padding(horizontal = PAGE_GUTTER + 4.dp)) {
        SectionTitleInline(stringResource(R.string.listening_shape), dark)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            StatTile(stringResource(R.string.songs), summary.distinctSongs.toString(), dark, Modifier.weight(1f))
            StatTile(stringResource(R.string.artists), summary.distinctArtists.toString(), dark, Modifier.weight(1f))
            StatTile(stringResource(R.string.albums), summary.distinctAlbums.toString(), dark, Modifier.weight(1f))
        }
        summary.peakHour?.let {
            Spacer(Modifier.height(10.dp))
            Note(stringResource(R.string.listen_most_around, formatHour(context, it)), dark)
        }
        summary.busiestDay?.let {
            Spacer(Modifier.height(6.dp))
            Note(
                stringResource(
                    R.string.biggest_day_note,
                    formatDay(context, it),
                    formatListening(context, summary.busiestDayMs),
                ),
                dark,
            )
        }
        Spacer(Modifier.height(22.dp))
        Note(stringResource(R.string.replay_habits_closing), dark)
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun SectionTitleInline(text: String, dark: Boolean) {
    val textColor = if (dark) Color.White else Color.Black
    Text(
        text = text,
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = FontWeight.W800,
        color = textColor,
        modifier = Modifier.padding(top = 8.dp, bottom = 10.dp),
    )
}

@Composable
private fun StatTile(label: String, value: String, dark: Boolean, modifier: Modifier = Modifier) {
    val textColor = if (dark) Color.White else Color.Black
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(textColor.copy(alpha = 0.09f))
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.W800,
            color = textColor,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = textColor.copy(alpha = 0.55f),
            letterSpacing = 1.sp,
        )
    }
}

@Composable
private fun Note(text: String, dark: Boolean, modifier: Modifier = Modifier) {
    val textColor = if (dark) Color.White else Color.Black
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = textColor.copy(alpha = 0.6f),
        modifier = modifier,
    )
}

@Composable
private fun EmptyReplay(period: ReplayPeriod, dark: Boolean) {
    val emptyColor = if (dark) Color.White else Color.Black
    val emptyVariant = if (dark) Color.White.copy(alpha = 0.4f) else Color.Black.copy(alpha = 0.4f)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 36.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = BitChordIcons.Clock,
            contentDescription = null,
            tint = emptyVariant,
            modifier = Modifier.size(44.dp),
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.not_enough_listening),
            style = MaterialTheme.typography.titleLarge,
            color = emptyColor,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = when (period) {
                ReplayPeriod.THIS_WEEK -> stringResource(R.string.not_enough_this_week)
                ReplayPeriod.THIS_MONTH -> stringResource(R.string.not_enough_this_month)
                else -> stringResource(R.string.replay_empty_description)
            },
            style = MaterialTheme.typography.bodyMedium,
            color = emptyColor.copy(alpha = 0.6f),
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * How far down each chart the page goes.
 *
 * Five. Ten was the first guess and it made the page a scroll of forty rows
 * whose second half nobody has an opinion about — a top five is a result, and a
 * top ten is a list.
 */
private const val CHART_LENGTH = 5
