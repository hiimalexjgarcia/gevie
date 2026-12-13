package app.gvoicewv.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BluetoothAudio
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Headset
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.PhoneInTalk
import androidx.compose.material.icons.rounded.RecordVoiceOver
import androidx.compose.material.icons.rounded.Voicemail
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.gvoicewv.R
import app.gvoicewv.call.CallAudioRoute
import app.gvoicewv.call.CallUiState
import app.gvoicewv.call.VoicemailPlaybackState

/** Floating bar shown while a call is active, with audio-route, mute, and End Call controls. */
@Composable
internal fun ActiveCallAudioBar(
    callUiState: CallUiState,
    onToggleSpeaker: () -> Unit,
    onSelectRoute: (CallAudioRoute) -> Unit,
    onEndCall: () -> Unit,
    onToggleMute: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val routeLabelRes = when (callUiState.activeRoute) {
        CallAudioRoute.EARPIECE -> R.string.call_audio_route_earpiece
        CallAudioRoute.SPEAKER -> R.string.call_audio_route_speaker
        CallAudioRoute.BLUETOOTH -> R.string.call_audio_route_bluetooth
        CallAudioRoute.WIRED_HEADSET -> R.string.call_audio_route_headset
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        tonalElevation = 6.dp,
        modifier = modifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.PhoneInTalk,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(routeLabelRes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )

            FilterChip(
                selected = callUiState.isMuted,
                onClick = onToggleMute,
                label = {
                    Text(
                        stringResource(
                            if (callUiState.isMuted) R.string.call_action_unmute else R.string.call_action_mute,
                        ),
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = if (callUiState.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
            )

            FilterChip(
                selected = callUiState.activeRoute == CallAudioRoute.SPEAKER,
                onClick = onToggleSpeaker,
                label = { Text(stringResource(R.string.call_audio_route_speaker)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
            )

            if (CallAudioRoute.BLUETOOTH in callUiState.availableRoutes) {
                FilterChip(
                    selected = callUiState.activeRoute == CallAudioRoute.BLUETOOTH,
                    onClick = {
                        val nextRoute = if (callUiState.activeRoute == CallAudioRoute.BLUETOOTH) {
                            CallAudioRoute.EARPIECE
                        } else {
                            CallAudioRoute.BLUETOOTH
                        }
                        onSelectRoute(nextRoute)
                    },
                    label = { Text(stringResource(R.string.call_audio_route_bluetooth)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.BluetoothAudio,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
            } else if (CallAudioRoute.WIRED_HEADSET in callUiState.availableRoutes) {
                FilterChip(
                    selected = callUiState.activeRoute == CallAudioRoute.WIRED_HEADSET,
                    onClick = { onSelectRoute(CallAudioRoute.WIRED_HEADSET) },
                    label = { Text(stringResource(R.string.call_audio_route_headset)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Headset,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
            }

            FilledTonalIconButton(
                onClick = onEndCall,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CallEnd,
                    contentDescription = stringResource(R.string.call_action_end),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** Floating bar shown while voicemail or audio playback is active, allowing earpiece/speaker/BT routing. */
@Composable
internal fun VoicemailAudioBar(
    voicemailState: VoicemailPlaybackState,
    onSelectRoute: (CallAudioRoute) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        tonalElevation = 6.dp,
        modifier = modifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Voicemail,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(16.dp),
            )
            FilterChip(
                selected = voicemailState.activeRoute == CallAudioRoute.SPEAKER,
                onClick = { onSelectRoute(CallAudioRoute.SPEAKER) },
                label = { Text(stringResource(R.string.call_audio_route_speaker)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
            FilterChip(
                selected = voicemailState.activeRoute == CallAudioRoute.EARPIECE,
                onClick = { onSelectRoute(CallAudioRoute.EARPIECE) },
                label = { Text(stringResource(R.string.call_audio_route_earpiece)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Rounded.RecordVoiceOver,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
            if (CallAudioRoute.BLUETOOTH in voicemailState.availableRoutes) {
                FilterChip(
                    selected = voicemailState.activeRoute == CallAudioRoute.BLUETOOTH,
                    onClick = { onSelectRoute(CallAudioRoute.BLUETOOTH) },
                    label = { Text(stringResource(R.string.call_audio_route_bluetooth)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.BluetoothAudio,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
            } else if (CallAudioRoute.WIRED_HEADSET in voicemailState.availableRoutes) {
                FilterChip(
                    selected = voicemailState.activeRoute == CallAudioRoute.WIRED_HEADSET,
                    onClick = { onSelectRoute(CallAudioRoute.WIRED_HEADSET) },
                    label = { Text(stringResource(R.string.call_audio_route_headset)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Headset,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                )
            }
        }
    }
}

/** Small pill shown while the device is offline. */
@Composable
internal fun OfflineStatusPill(modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.secondaryContainer,
        tonalElevation = 4.dp,
        modifier = modifier,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.CloudOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = stringResource(R.string.offline_banner),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

/** Banner shown when sign-in is blocked inside the embedded WebView. */
@Composable
internal fun AuthBlockedBanner(
    message: String,
    onOpenExternal: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ElevatedCard(
        colors = CardDefaults.elevatedCardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.WarningAmber,
                    contentDescription = null,
                )
                Text(
                    text = stringResource(R.string.auth_blocked_banner_title),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(onClick = onOpenExternal) {
                    Text(stringResource(R.string.open_in_browser))
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.dismiss))
                }
            }
        }
    }
}

/** Full-screen error state shown when the page cannot be loaded. */
@Composable
internal fun PageErrorScreen(
    errorMessage: String,
    isOnline: Boolean,
    onRetry: () -> Unit,
    onOpenOptions: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                imageVector = Icons.Rounded.WifiOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.error,
                modifier = Modifier.size(48.dp),
            )
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = stringResource(R.string.page_error_title),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = errorMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (!isOnline) {
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.page_error_offline_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(modifier = Modifier.height(24.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(onClick = onRetry) {
                    Text(stringResource(R.string.retry))
                }
                OutlinedButton(onClick = onOpenOptions) {
                    Text(stringResource(R.string.options))
                }
            }
        }
    }
}