package app.gvoicewv.ui

import android.os.Build
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.clickable
import app.gvoicewv.R
import app.gvoicewv.account.Account
import app.gvoicewv.call.CallAudioRoute
import app.gvoicewv.call.CallUiState
import app.gvoicewv.call.VoicemailPlaybackState
import app.gvoicewv.data.CallRedirectionMode
import app.gvoicewv.data.LayoutMode
import app.gvoicewv.data.ThemeMode
import app.gvoicewv.data.WrapperSettings
import app.gvoicewv.web.FileChooserSpec
import app.gvoicewv.web.WebEngineUiState
import kotlin.math.roundToInt

private val BrandPurple = Color(0xFF7C3AED)
private val LightFallbackColors = lightColorScheme(primary = BrandPurple)
private val DarkFallbackColors = darkColorScheme(primary = Color(0xFFA78BFA))

@Composable
fun GVoiceTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkFallbackColors
        else -> LightFallbackColors
    }
    MaterialTheme(
        colorScheme = colorScheme,
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun GVoiceAppScreen(
    uiState: WebEngineUiState,
    isOnline: Boolean,
    settings: WrapperSettings,
    accounts: List<Account> = emptyList(),
    activeAccountId: String = Account.DEFAULT_ID,
    onSelectAccount: (String) -> Unit = {},
    onAddAccount: (String) -> Unit = {},
    onRemoveAccount: (String) -> Unit = {},
    onToggleAccountNotifications: (String, Boolean) -> Unit = { _, _ -> },
    onRenameAccount: (String, String) -> Unit = { _, _ -> },
    notificationsAllowed: Boolean,
    ignoringBatteryOptimizations: Boolean,
    canUseBackgroundWindow: Boolean = true,
    snackbarHostState: SnackbarHostState,
    onSelectLayoutMode: (LayoutMode) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onToggleBackgroundNotifications: (Boolean) -> Unit,
    onOptionsButtonOffsetChanged: (Float) -> Unit = {},
    onRequestNotificationPermission: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenOverlaySettings: () -> Unit = {},
    onQuickNavigate: (String) -> Unit,
    onReload: () -> Unit,
    onOpenExternalBrowser: (String) -> Unit,
    onDismissAuthBanner: () -> Unit,
    callUiState: CallUiState = CallUiState(),
    onToggleCallSpeaker: () -> Unit = {},
    onSelectCallRoute: (CallAudioRoute) -> Unit = {},
    onToggleCallMute: () -> Unit = {},
    onEndActiveCall: () -> Unit = {},
    voicemailUiState: VoicemailPlaybackState = VoicemailPlaybackState(),
    onSelectVoicemailRoute: (CallAudioRoute) -> Unit = {},
    pendingFilePickerSpec: FileChooserSpec? = null,
    onFilePickerTakePhoto: () -> Unit = {},
    onFilePickerChooseLibrary: () -> Unit = {},
    onDismissFilePicker: () -> Unit = {},
    callRedirectionSupported: Boolean = false,
    callRedirectionRoleHeld: Boolean = false,
    onToggleHighContrast: (Boolean) -> Unit = {},
    onToggleBubbles: (Boolean) -> Unit = {},
    onToggleContactEnrichment: (Boolean) -> Unit = {},
    onSelectCallRedirectionMode: (CallRedirectionMode) -> Unit = {},
    onRequestCallRedirectionRole: () -> Unit = {},
    onOpenNotificationChannels: () -> Unit = {},
    webContent: @Composable (Modifier) -> Unit,
) {
    var showOptionsSheet by rememberSaveable { mutableStateOf(false) }
    val imeVisible = WindowInsets.isImeVisible

    val density = LocalDensity.current
    val minOffsetPx = remember(density) { with(density) { 12.dp.toPx() } }
    val buttonSizePx = remember(density) { with(density) { 38.dp.toPx() } }
    var containerHeightPx by remember { mutableIntStateOf(0) }
    val persistedOffsetPx = remember(density, settings.optionsButtonOffsetDp) {
        with(density) { settings.optionsButtonOffsetDp.dp.toPx() }
    }
    var dragOffsetPx by remember { mutableStateOf<Float?>(null) }
    var isDragging by remember { mutableStateOf(false) }
    val currentPersistedOffsetPx by rememberUpdatedState(persistedOffsetPx)
    val currentContainerHeightPx by rememberUpdatedState(containerHeightPx)
    val currentOnOptionsButtonOffsetChanged by rememberUpdatedState(onOptionsButtonOffsetChanged)

    LaunchedEffect(persistedOffsetPx) {
        if (!isDragging) {
            dragOffsetPx = null
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .imePadding()
                .onSizeChanged { size -> containerHeightPx = size.height },
        ) {
            webContent(Modifier.fillMaxSize())

            if (uiState.isLoading) {
                LinearProgressIndicator(
                    progress = { (uiState.progress.coerceIn(0, 100)) / 100f },
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter),
                )
            }

            if ((!isOnline || callUiState.isCallActive || voicemailUiState.isPlaying) && uiState.pageError == null) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = 8.dp, start = 12.dp, end = 12.dp),
                ) {
                    if (!isOnline) {
                        OfflineStatusPill()
                    }
                    if (callUiState.isCallActive) {
                        ActiveCallAudioBar(
                            callUiState = callUiState,
                            onToggleSpeaker = onToggleCallSpeaker,
                            onSelectRoute = onSelectCallRoute,
                            onEndCall = onEndActiveCall,
                            onToggleMute = onToggleCallMute,
                        )
                    } else if (voicemailUiState.isPlaying) {
                        VoicemailAudioBar(
                            voicemailState = voicemailUiState,
                            onSelectRoute = onSelectVoicemailRoute,
                        )
                    }
                }
            }

            uiState.authBlockedMessage?.let { message ->
                AuthBlockedBanner(
                    message = message,
                    onOpenExternal = { onOpenExternalBrowser(uiState.currentUrl) },
                    onDismiss = onDismissAuthBanner,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(12.dp),
                )
            }

            uiState.pageError?.let { errorMessage ->
                PageErrorScreen(
                    errorMessage = errorMessage,
                    isOnline = isOnline,
                    onRetry = onReload,
                    onOpenOptions = { showOptionsSheet = true },
                )
            }

            if (!imeVisible && uiState.pageError == null) {
                val maxOffsetPx = (containerHeightPx - buttonSizePx - minOffsetPx).coerceAtLeast(minOffsetPx)
                val activeOffsetPx = dragOffsetPx ?: persistedOffsetPx
                val clampedOffsetPx = activeOffsetPx.coerceIn(minOffsetPx, maxOffsetPx)

                FilledTonalIconButton(
                    onClick = { showOptionsSheet = true },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.82f),
                    ),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(end = 8.dp)
                        .offset { IntOffset(0, clampedOffsetPx.roundToInt()) }
                        .size(38.dp)
                        .pointerInput(density) {
                            var dragActive = false
                            fun finishDrag() {
                                dragActive = false
                                isDragging = false
                                val height = currentContainerHeightPx
                                val current = dragOffsetPx ?: return
                                if (height > 0) {
                                    val currentMax = (height - buttonSizePx - minOffsetPx)
                                        .coerceAtLeast(minOffsetPx)
                                    val clamped = current.coerceIn(minOffsetPx, currentMax)
                                    dragOffsetPx = clamped
                                    currentOnOptionsButtonOffsetChanged(with(density) { clamped.toDp().value })
                                }
                            }
                            try {
                                detectDragGestures(
                                    onDragStart = {
                                        dragActive = true
                                        isDragging = true
                                        val height = currentContainerHeightPx
                                        val base = dragOffsetPx ?: currentPersistedOffsetPx
                                        dragOffsetPx = if (height > 0) {
                                            val currentMax = (height - buttonSizePx - minOffsetPx)
                                                .coerceAtLeast(minOffsetPx)
                                            base.coerceIn(minOffsetPx, currentMax)
                                        } else {
                                            base
                                        }
                                    },
                                    onDragEnd = { finishDrag() },
                                    onDragCancel = { finishDrag() },
                                ) { change, dragAmount ->
                                    change.consume()
                                    val height = currentContainerHeightPx
                                    if (height > 0) {
                                        val currentMax = (height - buttonSizePx - minOffsetPx)
                                            .coerceAtLeast(minOffsetPx)
                                        val current = dragOffsetPx ?: currentPersistedOffsetPx
                                        dragOffsetPx = (current + dragAmount.y)
                                            .coerceIn(minOffsetPx, currentMax)
                                    }
                                }
                            } finally {
                                if (dragActive) {
                                    isDragging = false
                                    dragOffsetPx = null
                                }
                            }
                        },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = stringResource(R.string.menu_button_desc),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }

    if (showOptionsSheet) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showOptionsSheet = false },
            sheetState = sheetState,
        ) {
            OptionsBottomSheetContent(
                currentUrl = uiState.currentUrl,
                isOnline = isOnline,
                settings = settings,
                accounts = accounts,
                activeAccountId = activeAccountId,
                onSelectAccount = onSelectAccount,
                onAddAccount = onAddAccount,
                onRemoveAccount = onRemoveAccount,
                onToggleAccountNotifications = onToggleAccountNotifications,
                onRenameAccount = onRenameAccount,
                notificationsAllowed = notificationsAllowed,
                ignoringBatteryOptimizations = ignoringBatteryOptimizations,
                canUseBackgroundWindow = canUseBackgroundWindow,
                onSelectLayoutMode = onSelectLayoutMode,
                onSelectThemeMode = onSelectThemeMode,
                onToggleBackgroundNotifications = onToggleBackgroundNotifications,
                onRequestNotificationPermission = onRequestNotificationPermission,
                onOpenBatterySettings = {
                    showOptionsSheet = false
                    onOpenBatterySettings()
                },
                onOpenOverlaySettings = {
                    showOptionsSheet = false
                    onOpenOverlaySettings()
                },
                onQuickNavigate = { targetUrl ->
                    showOptionsSheet = false
                    onQuickNavigate(targetUrl)
                },
                onReload = {
                    showOptionsSheet = false
                    onReload()
                },
                onOpenExternalBrowser = {
                    showOptionsSheet = false
                    onOpenExternalBrowser(uiState.currentUrl)
                },
                callRedirectionSupported = callRedirectionSupported,
                callRedirectionRoleHeld = callRedirectionRoleHeld,
                onToggleHighContrast = onToggleHighContrast,
                onToggleBubbles = onToggleBubbles,
                onToggleContactEnrichment = onToggleContactEnrichment,
                onSelectCallRedirectionMode = onSelectCallRedirectionMode,
                onRequestCallRedirectionRole = onRequestCallRedirectionRole,
                onOpenNotificationChannels = {
                    showOptionsSheet = false
                    onOpenNotificationChannels()
                },
            )
        }
    }

    if (pendingFilePickerSpec != null) {
        AlertDialog(
            onDismissRequest = onDismissFilePicker,
            title = { Text(stringResource(R.string.media_chooser_title)) },
            text = {
                Column {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.media_chooser_camera)) },
                        leadingContent = {
                            Icon(imageVector = Icons.Rounded.PhotoCamera, contentDescription = null)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onFilePickerTakePhoto),
                    )
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.media_chooser_library)) },
                        leadingContent = {
                            Icon(imageVector = Icons.Rounded.PhotoLibrary, contentDescription = null)
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onFilePickerChooseLibrary),
                    )
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = onDismissFilePicker) {
                    Text(stringResource(R.string.dismiss))
                }
            },
        )
    }
}