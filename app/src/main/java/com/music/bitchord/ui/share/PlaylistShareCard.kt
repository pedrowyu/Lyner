package com.music.bitchord.ui.share

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.music.bitchord.R
import com.music.bitchord.ui.replay.Fonts
import com.music.bitchord.ui.replay.cacheForSharing
import com.music.bitchord.ui.replay.drawLogo
import com.music.bitchord.ui.replay.ellipsised
import com.music.bitchord.ui.replay.loadBitmap
import com.music.bitchord.ui.replay.saveToGallery
import com.music.bitchord.ui.replay.sendIntent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.graphics.Color as ComposeColor

/** One song on the card. */
data class PlaylistShareTrack(val title: String, val artist: String, val artworkUrl: String?)

/** What a playlist's share card is made of. */
data class PlaylistShareRequest(
    val title: String,
    /** "Playlist • PedroWyu", "Souls • Ana & Bia". */
    val subtitle: String,
    val coverUrl: String?,
    /** A cover with no URL, such as a Souls cover picked from the gallery. */
    val coverBitmap: Bitmap? = null,
    val tracks: List<PlaylistShareTrack>,
    /** The playlist's address, for Copy link; null where it has none to give. */
    val link: String? = null,
)

/**
 * Any page asks for the share card here, and one host draws the sheet — so the
 * album pages, Souls and collaborative playlists all share the same one.
 */
object PlaylistShare {
    val request = MutableStateFlow<PlaylistShareRequest?>(null)
    fun open(value: PlaylistShareRequest) { request.value = value }
}

/** The card's look: the cover's own colours blurred, Lyner violet, or plain black. */
enum class PlaylistCardStyle { BLUR, VIOLET, BLACK }

/**
 * The playlist as a 9:16 story: a card in the middle — the cover beside the
 * title, then the first songs — over a blur of the cover, as Spotify's does.
 * Drawn on a software canvas, like the Replay and lyrics cards, so it looks
 * the same on every phone.
 */
suspend fun renderPlaylistShareCard(
    context: Context,
    card: PlaylistShareRequest,
    style: PlaylistCardStyle,
): Bitmap = withContext(Dispatchers.Default) {
    val type = Fonts(context)
    val cover = card.coverBitmap ?: card.coverUrl?.let { loadBitmap(context, it, 600) }
    val arts = card.tracks.take(ROWS).map { t -> t.artworkUrl?.let { loadBitmap(context, it, 200) } }

    val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    // Backdrop: the cover, blurred, under a dark wash — or Lyner's own colours.
    when {
        style == PlaylistCardStyle.BLUR && cover != null -> {
            drawCrop(canvas, softBlur(cover), RectF(0f, 0f, W.toFloat(), H.toFloat()), paint)
            canvas.drawColor(0x8C000000.toInt())
        }
        style == PlaylistCardStyle.BLACK -> canvas.drawColor(0xFF050505.toInt())
        else -> {
            paint.shader = LinearGradient(0f, 0f, 0f, H.toFloat(), 0xFF2E1065.toInt(), 0xFF0B0612.toInt(), Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, W.toFloat(), H.toFloat(), paint)
            paint.shader = null
        }
    }

    // The card, sized to what it holds and centred.
    val rows = card.tracks.take(ROWS)
    val cardH = PAD + COVER + 44f + rows.size * ROW_H + 24f + FOOT
    val top = (H - cardH) / 2f
    val box = RectF(CARD_X, top, W - CARD_X, top + cardH)
    val shape = Path().apply { addRoundRect(box, 48f, 48f, Path.Direction.CW) }
    canvas.save()
    canvas.clipPath(shape)
    when (style) {
        PlaylistCardStyle.BLACK -> canvas.drawColor(0xFF161616.toInt())
        PlaylistCardStyle.VIOLET -> {
            paint.shader = LinearGradient(0f, box.top, 0f, box.bottom, 0xFF6D28D9.toInt(), 0xFF1E1030.toInt(), Shader.TileMode.CLAMP)
            canvas.drawRect(box, paint)
            paint.shader = null
        }
        PlaylistCardStyle.BLUR -> {
            if (cover != null) drawCrop(canvas, softBlur(cover), box, paint)
            paint.shader = LinearGradient(0f, box.top, 0f, box.bottom, 0x40000000, 0xD9000000.toInt(), Shader.TileMode.CLAMP)
            canvas.drawRect(box, paint)
            paint.shader = null
        }
    }

    // Header: the cover, then the title and who it is by beside it.
    val left = box.left + PAD
    val coverBox = RectF(left, box.top + PAD, left + COVER, box.top + PAD + COVER)
    drawRounded(canvas, cover, coverBox, 20f, paint, 0xFF3B1E5E.toInt())
    val textLeft = coverBox.right + 40f
    val textWidth = box.right - PAD - textLeft
    val titlePaint = type.heading(60f, Color.WHITE)
    val titleLines = twoLines(card.title, titlePaint, textWidth)
    var y = coverBox.top + (COVER - (titleLines.size * 70f + 56f)) / 2f + 58f
    titleLines.forEach { line -> canvas.drawText(line, textLeft, y, titlePaint); y += 70f }
    val subPaint = type.body(38f, 0xD9FFFFFF.toInt())
    canvas.drawText(ellipsised(card.subtitle, subPaint, textWidth), textLeft, y + 4f, subPaint)

    // The first songs.
    var rowTop = coverBox.bottom + 44f
    val songPaint = type.body(44f, Color.WHITE, bold = true)
    val artistPaint = type.body(36f, 0xB3FFFFFF.toInt())
    rows.forEachIndexed { i, t ->
        val art = RectF(left, rowTop, left + 118f, rowTop + 118f)
        drawRounded(canvas, arts.getOrNull(i), art, 12f, paint, 0xFF2A2A2A.toInt())
        val tx = art.right + 32f
        val tw = box.right - PAD - tx
        canvas.drawText(ellipsised(t.title, songPaint, tw), tx, rowTop + 52f, songPaint)
        canvas.drawText(ellipsised(t.artist, artistPaint, tw), tx, rowTop + 100f, artistPaint)
        rowTop += ROW_H
    }

    // Foot: Lyner's mark and name.
    val foot = box.bottom - 48f
    val name = type.heading(40f, Color.WHITE).apply { textAlign = Paint.Align.RIGHT }
    canvas.drawText("Lyner", box.right - PAD, foot, name)
    drawLogo(canvas, context, box.right - PAD - name.measureText("Lyner") - 16f, foot + 4f)
    canvas.restore()
    out
}

/** A cheap, even blur that a software canvas can do: down to a few pixels and back up, twice. */
private fun softBlur(source: Bitmap): Bitmap {
    val tiny = Bitmap.createScaledBitmap(source, 12, 12, true)
    val mid = Bitmap.createScaledBitmap(tiny, 48, 48, true)
    return Bitmap.createScaledBitmap(mid, 192, 192, true)
}

private fun drawCrop(canvas: Canvas, bitmap: Bitmap, into: RectF, paint: Paint) {
    val scale = maxOf(into.width() / bitmap.width, into.height() / bitmap.height)
    val w = bitmap.width * scale
    val h = bitmap.height * scale
    val dst = RectF(into.centerX() - w / 2f, into.centerY() - h / 2f, into.centerX() + w / 2f, into.centerY() + h / 2f)
    canvas.save()
    canvas.clipRect(into)
    canvas.drawBitmap(bitmap, null, dst, paint)
    canvas.restore()
}

private fun drawRounded(canvas: Canvas, bitmap: Bitmap?, into: RectF, radius: Float, paint: Paint, fallback: Int) {
    canvas.save()
    canvas.clipPath(Path().apply { addRoundRect(into, radius, radius, Path.Direction.CW) })
    if (bitmap != null) drawCrop(canvas, bitmap, into, paint) else {
        paint.color = fallback
        canvas.drawRect(into, paint)
        paint.color = Color.WHITE
    }
    canvas.restore()
}

/** The title on up to two lines, the second ellipsised. */
private fun twoLines(text: String, paint: Paint, width: Float): List<String> {
    if (paint.measureText(text) <= width) return listOf(text)
    val words = text.split(' ')
    var first = ""
    var i = 0
    while (i < words.size) {
        val next = if (first.isEmpty()) words[i] else first + " " + words[i]
        if (paint.measureText(next) > width) break
        first = next
        i++
    }
    if (first.isEmpty()) return listOf(ellipsised(text, paint, width))
    return listOf(first, ellipsised(words.drop(i).joinToString(" "), paint, width))
}

private const val W = 1080
private const val H = 1920
private const val CARD_X = 80f
private const val PAD = 56f
private const val COVER = 300f
private const val ROW_H = 150f
private const val FOOT = 96f
private const val ROWS = 4

/**
 * The sheet any page's share opens: the card, its three looks, and Share,
 * Save and (where the playlist has one) Copy link. Hosted once, at the top of
 * the app, and fed through [PlaylistShare].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistShareHost() {
    val request by PlaylistShare.request.collectAsState()
    val card = request ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var style by remember(card) { mutableStateOf(PlaylistCardStyle.BLUR) }
    var image by remember(card) { mutableStateOf<Bitmap?>(null) }
    var saved by remember(card, style) { mutableStateOf(false) }
    LaunchedEffect(card, style) {
        image = null
        image = runCatching { renderPlaylistShareCard(context, card, style) }.getOrNull()
    }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = { PlaylistShare.request.value = null },
        sheetState = state,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Box(
                Modifier.height(430.dp).aspectRatio(9f / 16f).clip(RoundedCornerShape(20.dp))
                    .background(ComposeColor(0xFF1A1027)),
                contentAlignment = Alignment.Center,
            ) {
                val shown = image
                if (shown != null) {
                    Image(shown.asImageBitmap(), contentDescription = card.title, contentScale = ContentScale.Fit)
                } else {
                    CircularProgressIndicator(color = ComposeColor(0xFFA78BFA))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                StyleDot(Brush.linearGradient(listOf(ComposeColor(0xFF8B5CF6), ComposeColor(0xFFDB2777), ComposeColor(0xFF0EA5E9))), style == PlaylistCardStyle.BLUR) { style = PlaylistCardStyle.BLUR }
                StyleDot(Brush.verticalGradient(listOf(ComposeColor(0xFF6D28D9), ComposeColor(0xFF1E1030))), style == PlaylistCardStyle.VIOLET) { style = PlaylistCardStyle.VIOLET }
                StyleDot(Brush.verticalGradient(listOf(ComposeColor(0xFF161616), ComposeColor(0xFF050505))), style == PlaylistCardStyle.BLACK) { style = PlaylistCardStyle.BLACK }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                ShareButton(Icons.Rounded.IosShare, stringResource(R.string.share), enabled = image != null) {
                    val shown = image ?: return@ShareButton
                    scope.launch {
                        val uri = cacheForSharing(context, shown, "playlist.png") ?: return@launch
                        context.startActivity(Intent.createChooser(sendIntent(uri), card.title))
                    }
                }
                ShareButton(Icons.Rounded.Download, stringResource(if (saved) R.string.saved_bang else R.string.save), enabled = image != null) {
                    val shown = image ?: return@ShareButton
                    scope.launch { saved = saveToGallery(context, shown, card.title, prefix = "lyner-playlist") }
                }
                card.link?.let { link ->
                    ShareButton(Icons.Rounded.Link, stringResource(R.string.playlist_copy_link), enabled = true) {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText(card.title, link))
                        Toast.makeText(context, R.string.playlist_link_copied, Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }
}

@Composable
private fun StyleDot(fill: Brush, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(fill)
            .border(if (selected) 3.dp else 1.dp, if (selected) ComposeColor.White else ComposeColor.White.copy(alpha = 0.25f), CircleShape)
            .clickable(onClick = onClick),
    )
}

@Composable
private fun ShareButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.clip(RoundedCornerShape(16.dp)).clickable(enabled = enabled, onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceContainerHighest),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurface) }
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}
