package com.music.bitchord.ui.tv.screens

import com.music.bitchord.ui.tv.i18n.L

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.music.bitchord.BuildConfig
import com.music.bitchord.data.AppUpdateChecker
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.TvSettings
import com.music.bitchord.ui.MainViewModel
import com.music.bitchord.ui.tv.TvAppMark
import com.music.bitchord.ui.tv.audio.TvSpatialAudioEngine
import com.music.bitchord.ui.tv.components.TvChromePinned
import com.music.bitchord.ui.tv.components.TvListHeader
import com.music.bitchord.ui.tv.components.TvListRow
import com.music.bitchord.ui.tv.dialogs.TvAboutDialog
import com.music.bitchord.ui.tv.dialogs.TvEqualizerDialog
import com.music.bitchord.ui.tv.dialogs.TvLyricsSourcesDialog
import com.music.bitchord.ui.tv.dialogs.TvRefreshRateDialog
import com.music.bitchord.ui.tv.dialogs.TvScrobbleDialog
import com.music.bitchord.data.settings.TvPlayerStyle
import com.music.bitchord.ui.tv.dialogs.TvThemeDialog
import com.music.bitchord.ui.tv.dialogs.TvUpdateDialog
import com.music.bitchord.ui.tv.display.TvRefreshRateController
import com.music.bitchord.ui.tv.personalization.AppThemeOption
import com.music.bitchord.ui.tv.theme.TvDimensions
import com.music.bitchord.ui.tv.theme.TvGlass
import com.music.bitchord.ui.tv.theme.TvType

// Discord Rich Presence is hidden on TV for now; TvDiscordDialog is kept for when it returns.
private enum class SettingsSheet { Theme, RefreshRate, Equalizer, Scrobbling, LyricsSources, Update, About }

private val DefaultBlurb = L("Playback, sound and display preferences for Lyner on this TV.")

/**
 * Settings, as tvOS lays it out: the app on the left with a plain description of
 * whatever row has focus, the grouped rows on the right. Values are written out
 * ("On", "6 s") and change in place on select; rows that need a choice open one.
 */
@Composable
fun TvSettingsScreen(
    viewModel: MainViewModel,
    onOpenAccount: () -> Unit,
    onRunSetupAgain: () -> Unit,
    modifier: Modifier = Modifier,
) {
    TvChromePinned()
    val signedIn by viewModel.signedIn.collectAsState()
    val account by viewModel.account.collectAsState()

    val automix by AppSettings.smartFadeEnabled.collectAsState()
    val automixModels by com.music.bitchord.playback.smart.AutomixModels.state.collectAsState()
    val crossfade by AppSettings.crossfadeSeconds.collectAsState()
    val autoplay by AppSettings.autoplay.collectAsState()
    val skipSilence by AppSettings.skipSilence.collectAsState()
    val eqEnabled by AppSettings.equalizerEnabled.collectAsState()
    val spatial by TvSettings.spatialAudioEnabled.collectAsState()
    val loudness by AppSettings.loudnessNormalization.collectAsState()
    val usbDac by AppSettings.preferUsbDac.collectAsState()
    val syncedLyrics by AppSettings.syncedLyrics.collectAsState()
    val lyricsSources by AppSettings.lyricsSources.collectAsState()
    val canvas by AppSettings.animatedCanvas.collectAsState()
    val lyricsCanvas by TvSettings.tvLyricsCanvasEnabled.collectAsState()
    val nerdStats by AppSettings.showNerdStats.collectAsState()
    val themeId by TvSettings.tvTheme.collectAsState()
    val playerStyle by TvSettings.tvPlayerStyle.collectAsState()
    val uiScale by TvSettings.tvUiScale.collectAsState()
    val refreshRate by TvRefreshRateController.preference.collectAsState()
    val reduceMotion by AppSettings.reduceAnimation.collectAsState()
    val reduceTransparency by AppSettings.reduceDynamicBlur.collectAsState()

    var blurb by remember { mutableStateOf(DefaultBlurb) }
    var sheet by remember { mutableStateOf<SettingsSheet?>(null) }
    val update by AppUpdateChecker.available.collectAsState()

    Row(
        modifier = modifier
            .fillMaxSize()
            .padding(top = TvDimensions.ContentTop),
    ) {
        Column(
            modifier = Modifier
                .weight(0.42f)
                .fillMaxHeight()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            TvAppMark(size = 120.dp)
            Spacer(modifier = Modifier.height(22.dp))
            AnimatedContent(
                targetState = blurb,
                transitionSpec = { fadeIn().togetherWith(fadeOut()) },
                label = "settingsBlurb",
            ) { text ->
                Text(
                    text = text,
                    style = TvType.Callout,
                    color = TvGlass.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.widthIn(max = 272.dp),
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(0.58f)
                .fillMaxHeight(),
            contentPadding = PaddingValues(end = TvDimensions.SafeMarginHorizontal, bottom = 38.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            item { TvListHeader(L("Account")) }
            item {
                TvListRow(
                    title = L("YouTube Music"),
                    value = if (signedIn) account?.name ?: L("Signed In") else L("Sign In"),
                    onFocused = { blurb = L("Your library, playlists and recommendations come from this account.") },
                    onClick = onOpenAccount,
                )
            }

            item { TvListHeader(L("Playback")) }
            item {
                TvListRow(
                    title = L("Automix"),
                    // Its models are fetched on first use; until then songs crossfade normally.
                    value = when (val models = automixModels) {
                        is com.music.bitchord.playback.smart.AutomixModels.State.Downloading ->
                            if (automix) L("Downloading %1\$s%%", (models.fraction * 100).toInt()) else onOff(false)
                        com.music.bitchord.playback.smart.AutomixModels.State.Failed ->
                            if (automix) L("Download failed") else onOff(false)
                        else -> onOff(automix)
                    },
                    onFocused = { blurb = L("Blends one song into the next, matched to their tempo.") },
                    onClick = { AppSettings.setSmartFadeEnabled(!automix) },
                )
            }
            item {
                TvListRow(
                    title = L("Crossfade"),
                    value = if (crossfade > 0) "$crossfade s" else L("Off"),
                    onFocused = { blurb = L("Fades each song out as the next one fades in. Select to change the length.") },
                    onClick = {
                        AppSettings.setCrossfadeSeconds(
                            when (crossfade) {
                                0 -> 3
                                3 -> 6
                                6 -> 10
                                else -> 0
                            },
                        )
                    },
                )
            }
            item {
                TvListRow(
                    title = L("Autoplay"),
                    value = onOff(autoplay),
                    onFocused = { blurb = L("When the queue ends, keeps playing music similar to what you were listening to.") },
                    onClick = { AppSettings.setAutoplay(!autoplay) },
                )
            }
            item {
                TvListRow(
                    title = L("Skip Silence"),
                    value = onOff(skipSilence),
                    onFocused = { blurb = L("Skips over silent stretches at the start and end of songs.") },
                    onClick = { AppSettings.setSkipSilence(!skipSilence) },
                )
            }

            item { TvListHeader(L("Sound")) }
            item {
                TvListRow(
                    title = L("Equalizer"),
                    value = onOff(eqEnabled),
                    onFocused = { blurb = L("Shape the sound with presets or seven bands of your own.") },
                    onClick = { sheet = SettingsSheet.Equalizer },
                )
            }
            item {
                TvListRow(
                    title = L("Spatial Audio"),
                    value = onOff(spatial),
                    onFocused = { blurb = L("Widens stereo music using the TV's audio virtualizer, where it has one.") },
                    onClick = {
                        TvSettings.setSpatialAudioEnabled(!spatial)
                        TvSpatialAudioEngine.setEnabled(!spatial)
                    },
                )
            }
            item {
                TvListRow(
                    title = L("Sound Check"),
                    value = onOff(loudness),
                    onFocused = { blurb = L("Plays every song at the same perceived loudness.") },
                    onClick = { AppSettings.setLoudnessNormalization(!loudness) },
                )
            }
            item {
                TvListRow(
                    title = L("USB DAC"),
                    value = onOff(usbDac),
                    onFocused = { blurb = L("Sends audio straight to a connected USB DAC, unchanged, when one is attached.") },
                    onClick = { AppSettings.setPreferUsbDac(!usbDac) },
                )
            }

            item { TvListHeader(L("Now Playing")) }
            item {
                TvListRow(
                    title = L("Synced Lyrics"),
                    value = onOff(syncedLyrics),
                    onFocused = { blurb = L("Lyrics that follow along with the song, line by line.") },
                    onClick = { AppSettings.setSyncedLyrics(!syncedLyrics) },
                )
            }
            item {
                TvListRow(
                    title = L("Lyrics Sources"),
                    value = L("%1\$s On", lyricsSources.size),
                    onFocused = { blurb = L("Choose which lyric databases to ask, and in what order.") },
                    onClick = { sheet = SettingsSheet.LyricsSources },
                )
            }
            item {
                TvListRow(
                    title = L("Motion Artwork"),
                    value = onOff(canvas),
                    onFocused = { blurb = L("Plays a song's looping video artwork behind the player, when it has one.") },
                    onClick = { AppSettings.setAnimatedCanvas(!canvas) },
                )
            }
            item {
                TvListRow(
                    title = L("Motion Artwork in Lyrics"),
                    value = onOff(lyricsCanvas),
                    onFocused = { blurb = L("Keeps the video artwork playing behind full-screen lyrics.") },
                    onClick = { TvSettings.setTvLyricsCanvasEnabled(!lyricsCanvas) },
                )
            }
            item {
                TvListRow(
                    title = L("Stats for Nerds"),
                    value = onOff(nerdStats),
                    onFocused = { blurb = L("Shows the codec, bitrate and sample rate of what's playing.") },
                    onClick = { AppSettings.setShowNerdStats(!nerdStats) },
                )
            }

            item { TvListHeader(L("Display")) }
            item {
                TvListRow(
                    title = L("Appearance"),
                    value = AppThemeOption.fromId(themeId).title,
                    onFocused = { blurb = L("The background behind Lyner's pages.") },
                    onClick = { sheet = SettingsSheet.Theme },
                )
            }
            item {
                TvListRow(
                    title = L("Player Background"),
                    value = playerStyle.label,
                    onFocused = { blurb = L("What Now Playing shows behind the song: the artwork's colours, or AMOLED's pure black.") },
                    onClick = {
                        val styles = TvPlayerStyle.entries
                        TvSettings.setTvPlayerStyle(styles[(playerStyle.ordinal + 1) % styles.size])
                    },
                )
            }
            item {
                TvListRow(
                    title = L("Interface Size"),
                    value = "${(uiScale * 100).toInt()}%",
                    onFocused = { blurb = L("Makes everything larger or smaller. Select to step through sizes.") },
                    onClick = {
                        val steps = listOf(0.8f, 0.9f, 1f, 1.1f, 1.2f, 1.3f)
                        val next = steps.firstOrNull { it > uiScale + 0.01f } ?: steps.first()
                        TvSettings.setTvUiScale(next)
                    },
                )
            }
            item {
                TvListRow(
                    title = L("Refresh Rate"),
                    value = refreshRate.label.substringBefore(" ("),
                    onFocused = { blurb = L("How often the screen redraws while you browse.") },
                    onClick = { sheet = SettingsSheet.RefreshRate },
                )
            }
            item {
                TvListRow(
                    title = L("Reduce Motion"),
                    value = onOff(reduceMotion),
                    onFocused = { blurb = L("Calms the moving background and other decorative animation.") },
                    onClick = { AppSettings.setReduceAnimation(!reduceMotion) },
                )
            }
            item {
                TvListRow(
                    title = L("Reduce Transparency"),
                    value = onOff(reduceTransparency),
                    onFocused = { blurb = L("Replaces blurred backgrounds with solid ones. Helps on slower TVs.") },
                    onClick = { AppSettings.setReduceDynamicBlur(!reduceTransparency) },
                )
            }

            item { TvListHeader(L("Connections")) }
            item {
                TvListRow(
                    title = L("Scrobbling"),
                    onFocused = { blurb = L("Last.fm and ListenBrainz.") },
                    onClick = { sheet = SettingsSheet.Scrobbling },
                )
            }

            item { TvListHeader(L("General")) }
            if (update != null) {
                item {
                    TvListRow(
                        title = L("Software Update"),
                        value = L("%1\$s Available", update?.version.orEmpty()),
                        onFocused = { blurb = L("Download and install the new version of Lyner for TV.") },
                        onClick = { sheet = SettingsSheet.Update },
                    )
                }
            }
            item {
                TvListRow(
                    title = L("Set Up Again"),
                    onFocused = { blurb = L("Go through the first-time setup again.") },
                    onClick = onRunSetupAgain,
                )
            }
            item {
                TvListRow(
                    title = L("About"),
                    value = BuildConfig.VERSION_NAME,
                    onFocused = { blurb = DefaultBlurb },
                    onClick = { sheet = SettingsSheet.About },
                )
            }
        }
    }

    when (sheet) {
        SettingsSheet.Theme -> TvThemeDialog(onDismiss = { sheet = null })
        SettingsSheet.RefreshRate -> TvRefreshRateDialog(onDismiss = { sheet = null })
        SettingsSheet.Equalizer -> TvEqualizerDialog(onDismiss = { sheet = null })
        SettingsSheet.Scrobbling -> TvScrobbleDialog(onDismiss = { sheet = null })
        SettingsSheet.LyricsSources -> TvLyricsSourcesDialog(onDismiss = { sheet = null })
        SettingsSheet.Update -> update?.let { TvUpdateDialog(update = it, onDismiss = { sheet = null }) }
        SettingsSheet.About -> TvAboutDialog(onDismiss = { sheet = null })
        null -> Unit
    }
}

private fun onOff(value: Boolean) = if (value) L("On") else L("Off")
