package com.music.bitchord.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.music.bitchord.BuildConfig
import com.music.bitchord.R
import com.music.bitchord.data.AppUpdateChecker
import kotlinx.coroutines.launch

/**
 * The Home header's update button opens this: what is installed, which
 * channel it follows, a manual check, and — when there is something newer —
 * the way into the existing download/install dialog, which shows the release
 * notes (changelog) before anything is downloaded.
 */
@Composable
internal fun UpdateCenterDialog(
    available: AppUpdateChecker.UpdateInfo?,
    onDismiss: () -> Unit,
    onOpenUpdate: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val state by AppUpdateChecker.checkState.collectAsStateWithLifecycle()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.updates_title), fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.updates_installed, BuildConfig.VERSION_NAME))
                Text(
                    stringResource(if (AppUpdateChecker.isDevChannel) R.string.updates_channel_dev else R.string.updates_channel_global),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
                when {
                    state == AppUpdateChecker.CheckState.Checking -> Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.updates_checking))
                    }
                    available != null -> Text(
                        stringResource(R.string.updates_available_version, available.version),
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                    )
                    state == AppUpdateChecker.CheckState.Failed -> Text(
                        stringResource(R.string.updates_failed),
                        color = MaterialTheme.colorScheme.error,
                    )
                    state == AppUpdateChecker.CheckState.UpToDate -> Text(stringResource(R.string.updates_up_to_date))
                }
            }
        },
        confirmButton = {
            if (available != null) {
                TextButton(onClick = onOpenUpdate) { Text(stringResource(R.string.updates_open_details)) }
            } else {
                TextButton(
                    enabled = state != AppUpdateChecker.CheckState.Checking,
                    onClick = { scope.launch { AppUpdateChecker.check() } },
                ) { Text(stringResource(R.string.updates_check_now)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.souls_close)) }
        },
    )
}
