package com.music.bitchord.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.BuildConfig
import com.music.bitchord.R
import com.music.bitchord.data.AppUpdateChecker
import com.music.bitchord.data.settings.AppSettings
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.materials.ExperimentalHazeMaterialsApi
import dev.chrisbanes.haze.materials.HazeMaterials
import kotlinx.coroutines.launch

/**
 * The Home header's update button opens this: the same frosted-glass card as
 * [UpdateAvailableDialog], so the two read as one flow. It shows what is
 * installed and on which channel, checks on request, and — when there is
 * something newer — hands over to [UpdateAvailableDialog], which shows the
 * changelog before anything is downloaded.
 */
@OptIn(ExperimentalHazeMaterialsApi::class)
@Composable
internal fun UpdateCenterDialog(
    available: AppUpdateChecker.UpdateInfo?,
    hazeState: HazeState,
    onDismiss: () -> Unit,
    onOpenUpdate: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state by AppUpdateChecker.checkState.collectAsStateWithLifecycle()
    val reduceDynamicBlur by AppSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val shape = RoundedCornerShape(26.dp)
    val violet = Color(0xFF8B5CF6)

    // Opening the centre is itself a reason to look, once, if nothing has yet.
    LaunchedEffect(Unit) {
        if (available == null && state == AppUpdateChecker.CheckState.Idle) AppUpdateChecker.check()
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(SCRIM_COLOR)
            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }, onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .width(300.dp)
                .clip(shape)
                .then(
                    if (reduceDynamicBlur) Modifier.background(MaterialTheme.colorScheme.surface)
                    else Modifier.optimizedHazeEffect(state = hazeState, style = HazeMaterials.regular(MaterialTheme.colorScheme.surface)),
                )
                .background(Brush.verticalGradient(listOf(violet.copy(alpha = 0.22f), Color.Transparent)))
                .border(0.75.dp, Color.White.copy(alpha = 0.14f), shape)
                .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }, onClick = {}),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Brush.linearGradient(listOf(Color(0xFF7C3AED), Color(0xFF2E1065)))),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(R.drawable.ic_logo),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(Color.White),
                        modifier = Modifier.size(38.dp),
                    )
                }
                Text(
                    stringResource(R.string.updates_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 19.sp, fontWeight = FontWeight.W700),
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    BuildConfig.VERSION_NAME + " · " +
                        stringResource(if (AppUpdateChecker.isDevChannel) R.string.updates_channel_dev_short else R.string.updates_channel_global_short),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.W600),
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f))
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                )
                StatusLine(state, available)
            }

            AlertRule()
            if (available != null) {
                AlertAction(stringResource(R.string.updates_open_details), emphasised = true, onClick = onOpenUpdate)
            } else {
                AlertAction(
                    stringResource(R.string.updates_check_now),
                    emphasised = true,
                    enabled = state != AppUpdateChecker.CheckState.Checking,
                    onClick = { scope.launch { AppUpdateChecker.check() } },
                )
            }
            AlertRule()
            AlertAction(stringResource(R.string.souls_close), emphasised = false, onClick = onDismiss)
        }
    }
}

@Composable
private fun StatusLine(state: AppUpdateChecker.CheckState, available: AppUpdateChecker.UpdateInfo?) {
    val (icon, text, tint) = when {
        state == AppUpdateChecker.CheckState.Checking ->
            Triple(null, stringResource(R.string.updates_checking), MaterialTheme.colorScheme.onSurface)
        available != null ->
            Triple(Icons.Rounded.NewReleases, stringResource(R.string.updates_available_version, available.version), MaterialTheme.colorScheme.primary)
        state == AppUpdateChecker.CheckState.Failed ->
            Triple(Icons.Rounded.ErrorOutline, stringResource(R.string.updates_failed), MaterialTheme.colorScheme.error)
        state == AppUpdateChecker.CheckState.UpToDate ->
            Triple(Icons.Rounded.CheckCircle, stringResource(R.string.updates_up_to_date), Color(0xFF34D399))
        else -> Triple(null, stringResource(R.string.updates_checking), MaterialTheme.colorScheme.onSurface)
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (icon == null) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        } else {
            Icon(icon as ImageVector, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp),
            color = if (icon == null) MaterialTheme.colorScheme.onSurface else tint,
            textAlign = TextAlign.Center,
        )
    }
}


/** Settings › Updates asking for the update card, wherever the app is. */
internal object UpdateCenterRequest {
    val open = kotlinx.coroutines.flow.MutableStateFlow(false)
}
