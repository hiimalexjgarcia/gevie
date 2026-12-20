package app.gvoicewv

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import app.gvoicewv.account.Account
import app.gvoicewv.account.AccountRegistry
import app.gvoicewv.account.ActiveAccountCoordinator
import app.gvoicewv.call.CallSessionCoordinator
import app.gvoicewv.call.GVoiceTelecomManager
import app.gvoicewv.call.VoicemailAudioCoordinator
import app.gvoicewv.data.AppPreferences
import app.gvoicewv.data.CallRedirectionMode
import app.gvoicewv.data.ThemeMode
import app.gvoicewv.data.WrapperSettings
import app.gvoicewv.data.sanitizeOptionsButtonOffsetDp
import app.gvoicewv.download.DownloadEvent
import app.gvoicewv.download.DownloadFailureReason
import app.gvoicewv.intent.ConversationShortcutManager
import app.gvoicewv.intent.InboundRoute
import app.gvoicewv.intent.IntentRouter
import app.gvoicewv.intent.SharedMediaStager
import app.gvoicewv.network.ConnectivityMonitor
import app.gvoicewv.notification.KeepAliveService
import app.gvoicewv.notification.NotificationHelper
import app.gvoicewv.ui.GVoiceAppScreen
import app.gvoicewv.ui.GVoiceTheme
import app.gvoicewv.web.FileChooserSpec
import app.gvoicewv.web.OriginPolicy
import app.gvoicewv.web.SystemWebViewEngine
import app.gvoicewv.web.VoiceWebScripts
import app.gvoicewv.web.WebEngineHost
import app.gvoicewv.widget.RecentActivityStore
import app.gvoicewv.widget.WidgetUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Single-activity host for Gevie, preserving the embedded WebView across configuration
 * changes and routing inbound DIAL, CALL, VIEW, SENDTO, SEND, SEND_MULTIPLE, and notification
 * intents into the web app.
 */
class MainActivity : ComponentActivity() {

    private data class UiNotice(
        val message: String,
        val actionLabel: String? = null,
        val onAction: (() -> Unit)? = null,
    )

    private lateinit var appPreferences: AppPreferences
    private lateinit var accountRegistry: AccountRegistry
    private lateinit var activeAccountCoordinator: ActiveAccountCoordinator
    private lateinit var webEngine: SystemWebViewEngine
    private lateinit var connectivityMonitor: ConnectivityMonitor
    private val accountMutationMutex = Mutex()

    private val settingsState = mutableStateOf(WrapperSettings())
    private val accountsState = mutableStateOf<List<Account>>(emptyList())
    private val activeAccountIdState = mutableStateOf(Account.DEFAULT_ID)
    private val systemNightState = mutableStateOf(false)
    private val notificationsAllowedState = mutableStateOf(false)
    private val ignoringBatteryState = mutableStateOf(true)
    private val displayOverOtherAppsState = mutableStateOf(true)
    private val callRedirectionSupportedState = mutableStateOf(false)
    private val callRedirectionRoleHeldState = mutableStateOf(false)
    private val pendingFilePickerSpecState = mutableStateOf<FileChooserSpec?>(null)
    private val snackbarEvents = MutableSharedFlow<UiNotice>(extraBufferCapacity = 8)
    private var prefsLoaded = false
    private var initialLoadStarted = false
    private var launchIntentHandled = false
    private var openSettingsIfNotifDenied = false

    private val fileChooserLauncher = FileChooserLauncher(
        activity = this,
        onUnavailable = {
            snackbarEvents.tryEmit(UiNotice(getString(R.string.file_picker_unavailable)))
        },
        onRequestMediaSource = { spec ->
            pendingFilePickerSpecState.value = spec
        },
    )

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            val shouldOpenSettings = !granted &&
                openSettingsIfNotifDenied &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
            openSettingsIfNotifDenied = false
            refreshNotificationAndBatteryStates()
            if (shouldOpenSettings) {
                SettingsIntents.openNotificationSettings(this)
            }
        }

    private val audioPermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            val recordAudioGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
                ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            if (::webEngine.isInitialized) {
                webEngine.onAudioPermissionsResult(recordAudioGranted)
            }
            if (!recordAudioGranted) {
                val showRationale = shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
                snackbarEvents.tryEmit(
                    UiNotice(
                        message = getString(R.string.mic_permission_required),
                        actionLabel = if (!showRationale) getString(R.string.open_settings_action) else null,
                        onAction = if (!showRationale) { { SettingsIntents.openAppDetails(this) } } else null,
                    ),
                )
            }
        }

    private val contactsPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            lifecycleScope.launch {
                appPreferences.setContactEnrichmentEnabled(granted)
            }
            if (!granted) {
                val showRationale = shouldShowRequestPermissionRationale(Manifest.permission.READ_CONTACTS)
                snackbarEvents.tryEmit(
                    UiNotice(
                        message = getString(R.string.contacts_permission_required),
                        actionLabel = if (!showRationale) getString(R.string.open_settings_action) else null,
                        onAction = if (!showRationale) { { SettingsIntents.openAppDetails(this) } } else null,
                    ),
                )
            }
        }

    private val callRedirectionRoleLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            refreshCallRedirectionStates()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition { !prefsLoaded }

        super.onCreate(savedInstanceState)
        launchIntentHandled = savedInstanceState?.getBoolean(KEY_LAUNCH_INTENT_HANDLED, false) == true
        if (IntentRouter.shouldConsumeInboundIntent(launchIntentHandled, isLaunchedFromHistory(intent)) &&
            (intent?.action == NotificationHelper.ACTION_INCOMING_CALL_FULL_SCREEN ||
                intent?.action == NotificationHelper.ACTION_ANSWER_INCOMING_CALL)
        ) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        enableEdgeToEdge()
        NotificationHelper.ensureChannels(this)
        NotificationHelper.cancelReconnectNotification(this)
        GVoiceTelecomManager.ensurePhoneAccountRegistered(this)

        appPreferences = AppPreferences(applicationContext)
        accountRegistry = AccountRegistry(applicationContext)
        connectivityMonitor = ConnectivityMonitor(applicationContext)
        systemNightState.value = VoiceWebScripts.isNightModeActive(this)
        notificationsAllowedState.value = NotificationHelper.canPostNotifications(this)
        ignoringBatteryState.value = SettingsIntents.isIgnoringBatteryOptimizations(this)
        displayOverOtherAppsState.value = Settings.canDrawOverlays(this)
        refreshCallRedirectionStates()
        webEngine = WebEngineHost.attach(
            activity = this,
            labels = accountsState.value.associate { it.id to it.label },
            onRequestNotificationPermission = { requestNotificationsPermission(fromUserButton = false) },
            onShowFileChooser = fileChooserLauncher::launch,
            onDownloadEvent = ::handleDownloadEvent,
            onRequestAudioPermissions = ::requestAudioPermissions,
        )
        webEngine.syncNotificationPermission()
        webEngine.syncMicrophonePermission()

        val initialActiveId = WebEngineHost.activeId()
        activeAccountCoordinator = ActiveAccountCoordinator(initialActiveId)
        activeAccountIdState.value = initialActiveId

        lifecycleScope.launch {
            accountRegistry.accounts.collect { accounts ->
                accountsState.value = accounts
                WebEngineHost.setAccountLabels(accounts.associate { it.id to it.label })
                NotificationHelper.syncAccountChannelGroups(applicationContext, accounts)
                ConversationShortcutManager.syncAccountShortcuts(applicationContext, accounts)
                val active = accounts.firstOrNull { it.id == activeAccountIdState.value }
                    ?: accounts.firstOrNull()
                if (active != null) {
                    RecentActivityStore.setActiveAccount(applicationContext, active.id, active.label)
                    WidgetUpdater.updateAll(applicationContext)
                }
            }
        }

        lifecycle.addObserver(
            LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_START -> {
                        WebEngineHost.moveToHost()
                        CallSessionCoordinator.setAppForeground(true)
                        WebEngineHost.setAppForeground(true)
                        // Keep non-active accounts "visible" in overlay windows so they keep
                        // receiving messages/calls while the user views another account.
                        if (Settings.canDrawOverlays(this)) {
                            WebEngineHost.moveInactiveToBackgroundWindow()
                        }
                        displayOverOtherAppsState.value = Settings.canDrawOverlays(this)
                    }

                    Lifecycle.Event.ON_STOP -> {
                        CallSessionCoordinator.setAppForeground(false)
                        WebEngineHost.setAppForeground(false)
                        WebEngineHost.flushAllCookies()
                        if (shouldKeepAliveInBackground()) {
                            // Keep ALL accounts syncing (including the active one) while minimized.
                            WebEngineHost.moveAllToBackgroundWindow()
                        }
                    }

                    else -> Unit
                }
            },
        )

        addOnNewIntentListener { newIntent ->
            setIntent(newIntent)
            launchIntentHandled = true
            handleInboundIntent(newIntent)
        }

        lifecycleScope.launch {
            var wasOnline: Boolean? = null
            connectivityMonitor.isOnline.collect { online ->
                if (wasOnline == false && online && webEngine.state.value.pageError != null) {
                    webEngine.reload()
                }
                wasOnline = online
            }
        }

        lifecycleScope.launch {
            var appliedSettings: WrapperSettings? = null
            appPreferences.settings.collect { settings ->
                val previous = appliedSettings
                appliedSettings = settings
                settingsState.value = settings
                NotificationHelper.setFeatureFlags(
                    contactEnrichment = settings.contactEnrichmentEnabled,
                    bubbles = settings.bubblesEnabled,
                )
                if (previous == null || previous.layoutMode != settings.layoutMode) {
                    webEngine.setLayoutMode(settings.layoutMode)
                }
                if (previous == null || previous.themeMode != settings.themeMode) {
                    applyThemeToSystemAndEngine(
                        themeMode = settings.themeMode,
                        effectiveDark = isEffectiveDark(settings.themeMode, systemNightState.value),
                    )
                }
                if (previous == null || previous.highContrast != settings.highContrast) {
                    webEngine.setHighContrast(settings.highContrast)
                }
                if (previous == null || previous.backgroundNotifications != settings.backgroundNotifications) {
                    KeepAliveService.sync(
                        applicationContext,
                        settings.backgroundNotifications && notificationsAllowedState.value,
                    )
                }
                if (!initialLoadStarted) {
                    initialLoadStarted = true
                    val launchIntent = intent
                    val startupGen = activeAccountCoordinator.currentGeneration
                    val shouldConsumeLaunch = IntentRouter.shouldConsumeInboundIntent(
                        alreadyHandled = launchIntentHandled,
                        launchedFromHistory = isLaunchedFromHistory(launchIntent),
                    )
                    val persistedActiveId = accountRegistry.activeAccountId.first()
                    if (activeAccountCoordinator.applyStartupPersisted(
                            persistedAccountId = persistedActiveId,
                            startupGeneration = startupGen,
                            hasExplicitIntentTarget = shouldConsumeLaunch && hasExplicitAccountTarget(launchIntent),
                            engineActiveId = WebEngineHost.activeId(),
                        )
                    ) {
                        switchAccount(persistedActiveId)
                    }
                    prefsLoaded = true
                    if (intent === launchIntent) {
                        val shouldDispatch = IntentRouter.shouldDispatchLaunchIntent(
                            alreadyHandled = launchIntentHandled,
                            launchedFromHistory = isLaunchedFromHistory(launchIntent),
                            hasExplicitAction = isExplicitInboundAction(launchIntent),
                            hasExplicitAccount = hasExplicitAccountTarget(launchIntent),
                            hasActivePage = webEngine.hasActivePage(),
                        )
                        launchIntentHandled = true
                        if (shouldDispatch) {
                            handleInboundIntent(launchIntent)
                        } else if (IntentRouter.shouldLoadDefaultRoute(webEngine.hasActivePage())) {
                            webEngine.loadUrl(InboundRoute.Default.TARGET_URL)
                        }
                    }
                }
            }
        }

        setContent {
            val settings by settingsState
            val systemNight by systemNightState
            val notificationsAllowed by notificationsAllowedState
            val ignoringBattery by ignoringBatteryState
            val effectiveDark = isEffectiveDark(settings.themeMode, systemNight)

            GVoiceTheme(darkTheme = effectiveDark) {
                key(activeAccountIdState.value) {
                    val uiState by webEngine.state.collectAsStateWithLifecycle()
                    val isOnline by connectivityMonitor.isOnline.collectAsStateWithLifecycle()
                    val callUiState by CallSessionCoordinator.state.collectAsStateWithLifecycle()
                    val voicemailUiState by VoicemailAudioCoordinator.state.collectAsStateWithLifecycle()
                    val snackbarHostState = remember { SnackbarHostState() }
                    val showOverLockScreen = callUiState.isCallActive || callUiState.incomingCall != null

                    LaunchedEffect(showOverLockScreen) {
                        setShowWhenLocked(showOverLockScreen)
                        setTurnScreenOn(showOverLockScreen)
                    }

                    LaunchedEffect(Unit) {
                        snackbarEvents.collect { notice ->
                            val result = snackbarHostState.showSnackbar(
                                message = notice.message,
                                actionLabel = notice.actionLabel,
                                withDismissAction = notice.actionLabel != null,
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                notice.onAction?.invoke()
                            }
                        }
                    }

                    BackHandler(enabled = uiState.canGoBack) {
                        webEngine.goBack()
                    }

                    GVoiceAppScreen(
                        uiState = uiState,
                        isOnline = isOnline,
                        settings = settings,
                        accounts = accountsState.value,
                        activeAccountId = activeAccountIdState.value,
                        onSelectAccount = ::selectAccount,
                        onAddAccount = ::addAccount,
                        onRemoveAccount = ::removeAccount,
                        onToggleAccountNotifications = { id, enabled ->
                            lifecycleScope.launch { accountRegistry.setNotificationsEnabled(id, enabled) }
                        },
                        onRenameAccount = { id, name ->
                            lifecycleScope.launch { accountRegistry.renameAccount(id, name) }
                        },
                        notificationsAllowed = notificationsAllowed,
                        ignoringBatteryOptimizations = ignoringBattery,
                        canUseBackgroundWindow = displayOverOtherAppsState.value,
                        callUiState = callUiState,
                        snackbarHostState = snackbarHostState,
                        onSelectLayoutMode = { mode ->
                            lifecycleScope.launch {
                                appPreferences.setLayoutMode(mode)
                            }
                        },
                        onSelectThemeMode = { mode ->
                            lifecycleScope.launch {
                                appPreferences.setThemeMode(mode)
                            }
                        },
                        onToggleBackgroundNotifications = { enabled ->
                            lifecycleScope.launch {
                                appPreferences.setBackgroundNotifications(enabled)
                            }
                            if (enabled && !notificationsAllowedState.value) {
                                requestNotificationsPermission(fromUserButton = true)
                            }
                        },
                        onOptionsButtonOffsetChanged = { offsetDp ->
                            val sanitized = sanitizeOptionsButtonOffsetDp(offsetDp)
                            settingsState.value = settingsState.value.copy(optionsButtonOffsetDp = sanitized)
                            lifecycleScope.launch {
                                withContext(NonCancellable) {
                                    appPreferences.setOptionsButtonOffsetDp(sanitized)
                                }
                            }
                        },
                        onRequestNotificationPermission = {
                            requestNotificationsPermission(fromUserButton = true)
                        },
                        onOpenBatterySettings = { SettingsIntents.openBatteryOptimizationSettings(this) },
                        onOpenOverlaySettings = { SettingsIntents.openOverlaySettings(this) },
                        onToggleCallSpeaker = { CallSessionCoordinator.toggleSpeaker(applicationContext) },
                        onSelectCallRoute = { route -> CallSessionCoordinator.selectRoute(applicationContext, route) },
                        onToggleCallMute = { CallSessionCoordinator.toggleMute(applicationContext) },
                        onEndActiveCall = { CallSessionCoordinator.requestEndCall(applicationContext) },
                        voicemailUiState = voicemailUiState,
                        onSelectVoicemailRoute = { route ->
                            VoicemailAudioCoordinator.selectRoute(applicationContext, route)
                        },
                        pendingFilePickerSpec = pendingFilePickerSpecState.value,
                        onFilePickerTakePhoto = {
                            pendingFilePickerSpecState.value = null
                            fileChooserLauncher.launchCamera()
                        },
                        onFilePickerChooseLibrary = {
                            pendingFilePickerSpecState.value = null
                            fileChooserLauncher.launchLibrary()
                        },
                        onDismissFilePicker = {
                            pendingFilePickerSpecState.value = null
                            fileChooserLauncher.cancelPending()
                        },
                        callRedirectionSupported = callRedirectionSupportedState.value,
                        callRedirectionRoleHeld = callRedirectionRoleHeldState.value,
                        onToggleHighContrast = { enabled ->
                            lifecycleScope.launch { appPreferences.setHighContrast(enabled) }
                        },
                        onToggleBubbles = { enabled ->
                            lifecycleScope.launch { appPreferences.setBubblesEnabled(enabled) }
                        },
                        onToggleContactEnrichment = ::handleToggleContactEnrichment,
                        onSelectCallRedirectionMode = ::handleSelectCallRedirectionMode,
                        onRequestCallRedirectionRole = ::requestCallRedirectionRole,
                        onOpenNotificationChannels = { SettingsIntents.openNotificationSettings(this) },
                        onQuickNavigate = { url -> webEngine.loadUrl(url) },
                        onReload = { webEngine.reload() },
                        onOpenExternalBrowser = { rawUrl -> ShareIntents.openExternalUrl(this, rawUrl) },
                        onDismissAuthBanner = { webEngine.dismissAuthBlockedBanner() },
                        webContent = { modifier ->
                            AndroidView(
                                factory = { webEngine.hostView },
                                modifier = modifier,
                            )
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshNotificationAndBatteryStates()
        refreshCallRedirectionStates()
        NotificationHelper.cancelReconnectNotification(this)
        displayOverOtherAppsState.value = Settings.canDrawOverlays(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val isNight = (newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        systemNightState.value = isNight
        applyThemeToSystemAndEngine(
            themeMode = settingsState.value.themeMode,
            effectiveDark = isEffectiveDark(settingsState.value.themeMode, isNight),
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(KEY_LAUNCH_INTENT_HANDLED, launchIntentHandled)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        fileChooserLauncher.cancelPending()
        if (::connectivityMonitor.isInitialized) {
            connectivityMonitor.unregister()
        }
        if (::webEngine.isInitialized) {
            WebEngineHost.detach(
                activity = this,
                keepAliveInBackground = isChangingConfigurations ||
                    settingsState.value.backgroundNotifications ||
                    CallSessionCoordinator.state.value.isCallActive ||
                    CallSessionCoordinator.state.value.incomingCall != null,
            )
        }
        super.onDestroy()
    }

    private fun shouldKeepAliveInBackground(): Boolean =
        settingsState.value.backgroundNotifications && notificationsAllowedState.value

    private fun handleToggleContactEnrichment(enabled: Boolean) {
        if (!enabled) {
            lifecycleScope.launch { appPreferences.setContactEnrichmentEnabled(false) }
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            lifecycleScope.launch { appPreferences.setContactEnrichmentEnabled(true) }
        } else {
            contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
        }
    }

    private fun handleSelectCallRedirectionMode(mode: CallRedirectionMode) {
        lifecycleScope.launch { appPreferences.setCallRedirectionMode(mode) }
        if (mode != CallRedirectionMode.OFF &&
            callRedirectionSupportedState.value &&
            !callRedirectionRoleHeldState.value
        ) {
            requestCallRedirectionRole()
        }
    }

    private fun requestCallRedirectionRole() {
        val roleIntent = SettingsIntents.createCallRedirectionRoleIntent(this) ?: return
        runCatching { callRedirectionRoleLauncher.launch(roleIntent) }
    }

    private fun refreshCallRedirectionStates() {
        callRedirectionSupportedState.value = SettingsIntents.isCallRedirectionRoleSupported(this)
        callRedirectionRoleHeldState.value = SettingsIntents.isCallRedirectionRoleHeld(this)
    }

    /**
     * Switches immediately to [accountId] (when not already active) and persists the choice to
     * [AccountRegistry] under [accountMutationMutex] so user taps, notification opens, and
     * incoming-call switches never drift out of sync with DataStore.
     */
    private fun selectAccount(accountId: String) {
        if (!::webEngine.isInitialized || !::activeAccountCoordinator.isInitialized) return
        val decision = activeAccountCoordinator.requestExplicitSwitch(
            accountId = accountId,
            engineActiveId = WebEngineHost.activeId(),
        ) ?: return
        if (decision.shouldSwitchEngine) {
            switchAccount(decision.targetAccountId)
        }
        lifecycleScope.launch {
            accountMutationMutex.withLock {
                if (activeAccountCoordinator.isLatest(decision.generation)) {
                    withContext(NonCancellable) {
                        accountRegistry.setActive(decision.targetAccountId)
                    }
                }
            }
        }
    }

    private fun addAccount(label: String) {
        val gen = activeAccountCoordinator.beginRegistryMutation()
        lifecycleScope.launch {
            val added = accountMutationMutex.withLock {
                withContext(NonCancellable) {
                    accountRegistry.addAccount(label)
                }
            }
            if (activeAccountCoordinator.applyRegistryResult(
                    accountId = added.id,
                    mutationGeneration = gen,
                    engineActiveId = WebEngineHost.activeId(),
                )
            ) {
                switchAccount(added.id)
            }
        }
    }

    private fun removeAccount(accountId: String) {
        if (accountId == Account.DEFAULT_ID) return
        val gen = activeAccountCoordinator.beginRegistryMutation()
        lifecycleScope.launch {
            val nextActiveId = accountMutationMutex.withLock {
                withContext(NonCancellable) {
                    accountRegistry.removeAccount(accountId)
                }.also {
                    WebEngineHost.removeAccount(accountId)
                }
            }
            if (activeAccountCoordinator.applyRegistryResult(
                    accountId = nextActiveId,
                    mutationGeneration = gen,
                    engineActiveId = WebEngineHost.activeId(),
                )
            ) {
                switchAccount(nextActiveId)
            }
        }
    }

    /**
     * Switches the foreground WebView to [accountId]'s already-loaded session and re-applies the
     * current layout, theme, high-contrast, and permission state so the newly shown account renders correctly.
     */
    private fun switchAccount(accountId: String) {
        if (!::webEngine.isInitialized) return
        webEngine = WebEngineHost.switchAccount(accountId)
        activeAccountIdState.value = accountId
        val settings = settingsState.value
        webEngine.setLayoutMode(settings.layoutMode)
        webEngine.setTheme(settings.themeMode, isEffectiveDark(settings.themeMode, systemNightState.value))
        webEngine.setHighContrast(settings.highContrast)
        WebEngineHost.setAppForeground(true)
        webEngine.syncNotificationPermission()
        webEngine.syncMicrophonePermission()

        val label = accountsState.value.firstOrNull { it.id == accountId }?.label ?: accountId
        RecentActivityStore.setActiveAccount(applicationContext, accountId, label)
        WidgetUpdater.updateAll(applicationContext)

        // Keep other signed-in accounts "live" in overlay windows so they receive messages/calls.
        if (Settings.canDrawOverlays(this)) {
            WebEngineHost.moveInactiveToBackgroundWindow()
        }
    }

    private fun isEffectiveDark(themeMode: ThemeMode, systemNight: Boolean): Boolean =
        when (themeMode) {
            ThemeMode.SYSTEM -> systemNight
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
        }

    private fun applyThemeToSystemAndEngine(themeMode: ThemeMode, effectiveDark: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.isAppearanceLightStatusBars = !effectiveDark
        controller.isAppearanceLightNavigationBars = !effectiveDark
        webEngine.setTheme(themeMode, effectiveDark)
    }

    private fun handleInboundIntent(incoming: Intent?) {
        if (isLaunchedFromHistory(incoming)) {
            if (IntentRouter.shouldLoadDefaultRoute(webEngine.hasActivePage())) {
                webEngine.loadUrl(InboundRoute.Default.TARGET_URL)
            }
            return
        }
        when (incoming?.action) {
            NotificationHelper.ACTION_OPEN_NOTIFICATION -> {
                val notifKey = incoming.getStringExtra(NotificationHelper.EXTRA_NOTIF_KEY)
                val tag = incoming.getStringExtra(NotificationHelper.EXTRA_NOTIF_TAG)
                val categoryName = incoming.getStringExtra(NotificationHelper.EXTRA_NOTIF_CATEGORY)
                val notifAccount = incoming.getStringExtra(NotificationHelper.EXTRA_NOTIF_ACCOUNT)
                if (!notifAccount.isNullOrBlank()) {
                    selectAccount(notifAccount)
                }
                NotificationHelper.cancelWebNotification(this, tag, notifAccount)
                if (!tag.isNullOrBlank()) {
                    RecentActivityStore.markItemRead(applicationContext, "${notifAccount.orEmpty()}:$tag")
                    WidgetUpdater.updateAll(applicationContext)
                }
                webEngine.handleNotificationOpen(notifKey, categoryName)
                return
            }

            NotificationHelper.ACTION_INCOMING_CALL_FULL_SCREEN -> {
                CallSessionCoordinator.state.value.accountId
                    ?.takeIf { it.isNotBlank() }
                    ?.let { selectAccount(it) }
                if (IntentRouter.shouldLoadDefaultRoute(webEngine.hasActivePage())) {
                    webEngine.loadUrl(OriginPolicy.VOICE_HOME_URL)
                }
                return
            }

            NotificationHelper.ACTION_ANSWER_INCOMING_CALL -> {
                val ringingAccountId = CallSessionCoordinator.state.value.accountId
                    ?.takeIf { it.isNotBlank() }
                CallSessionCoordinator.dismissIncomingCallNotification(this)
                if (ringingAccountId != null) {
                    selectAccount(ringingAccountId)
                }
                if (IntentRouter.shouldLoadDefaultRoute(webEngine.hasActivePage())) {
                    webEngine.loadUrl(OriginPolicy.VOICE_HOME_URL)
                }
                CallSessionCoordinator.answerIncomingCall(this)
                return
            }
        }

        val targetAccountId = incoming?.getStringExtra(IntentRouter.EXTRA_ACCOUNT_ID)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        if (targetAccountId != null) {
            selectAccount(targetAccountId)
        }

        val sharedText = incoming?.getStringExtra(Intent.EXTRA_TEXT)
            ?: incoming?.getStringExtra("sms_body")
        val sharedUris = SharedMediaStager.extractSharedUris(incoming)

        when (val route = IntentRouter.route(incoming?.action, incoming?.dataString, sharedText, sharedUris.size)) {
            is InboundRoute.OpenSection -> {
                webEngine.loadUrl(route.targetUrl)
            }
            is InboundRoute.Dial -> {
                webEngine.loadUrl(route.targetUrl)
            }
            is InboundRoute.ComposeMessage -> {
                webEngine.loadUrl(route.targetUrl)
                if (!route.body.isNullOrBlank()) {
                    webEngine.prefillComposeText(route.body)
                }
                route.clipboardPrefill?.let { text ->
                    ShareIntents.copyToClipboard(this, text)
                    val notice = if (!route.recipient.isNullOrBlank()) {
                        "${getString(R.string.clipboard_prefill_message)} (${route.recipient})"
                    } else {
                        getString(R.string.clipboard_prefill_message)
                    }
                    snackbarEvents.tryEmit(UiNotice(notice))
                }
                if (sharedUris.isNotEmpty()) {
                    lifecycleScope.launch {
                        val staged = withContext(Dispatchers.IO) {
                            SharedMediaStager.readAndEncode(applicationContext, sharedUris)
                        }
                        if (staged.isNotEmpty()) {
                            webEngine.stageSharedMedia(SharedMediaStager.toJsonArrayString(staged))
                            snackbarEvents.tryEmit(
                                UiNotice(getString(R.string.shared_media_ready, staged.size)),
                            )
                        } else {
                            snackbarEvents.tryEmit(UiNotice(getString(R.string.shared_media_failed)))
                        }
                    }
                }
            }
            InboundRoute.Default -> {
                if (IntentRouter.shouldLoadDefaultRoute(webEngine.hasActivePage())) {
                    webEngine.loadUrl(InboundRoute.Default.TARGET_URL)
                }
            }
        }
    }

    private fun isLaunchedFromHistory(incoming: Intent?): Boolean =
        incoming != null && (incoming.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0

    private fun hasExplicitAccountTarget(incoming: Intent?): Boolean =
        when (incoming?.action) {
            NotificationHelper.ACTION_OPEN_NOTIFICATION ->
                !incoming.getStringExtra(NotificationHelper.EXTRA_NOTIF_ACCOUNT).isNullOrBlank()
            NotificationHelper.ACTION_INCOMING_CALL_FULL_SCREEN,
            NotificationHelper.ACTION_ANSWER_INCOMING_CALL ->
                !CallSessionCoordinator.state.value.accountId.isNullOrBlank()
            else -> !incoming?.getStringExtra(IntentRouter.EXTRA_ACCOUNT_ID).isNullOrBlank()
        }

    private fun isExplicitInboundAction(incoming: Intent?): Boolean {
        val action = incoming?.action
        if (action == NotificationHelper.ACTION_OPEN_NOTIFICATION ||
            action == NotificationHelper.ACTION_INCOMING_CALL_FULL_SCREEN ||
            action == NotificationHelper.ACTION_ANSWER_INCOMING_CALL
        ) {
            return true
        }
        val sharedText = incoming?.getStringExtra(Intent.EXTRA_TEXT)
            ?: incoming?.getStringExtra("sms_body")
        val sharedMediaCount = SharedMediaStager.extractSharedUris(incoming).size
        return IntentRouter.route(incoming?.action, incoming?.dataString, sharedText, sharedMediaCount) !is InboundRoute.Default
    }

    private fun refreshNotificationAndBatteryStates() {
        val allowed = NotificationHelper.canPostNotifications(this)
        notificationsAllowedState.value = allowed
        ignoringBatteryState.value = SettingsIntents.isIgnoringBatteryOptimizations(this)
        if (::webEngine.isInitialized) {
            webEngine.syncNotificationPermission()
            webEngine.syncMicrophonePermission()
        }
        if (prefsLoaded) {
            KeepAliveService.sync(
                applicationContext,
                settingsState.value.backgroundNotifications && allowed,
            )
        }
    }

    private fun requestNotificationsPermission(fromUserButton: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
            ) {
                refreshNotificationAndBatteryStates()
            } else {
                openSettingsIfNotifDenied = fromUserButton
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else if (!NotificationHelper.canPostNotifications(this)) {
            SettingsIntents.openNotificationSettings(this)
        } else {
            refreshNotificationAndBatteryStates()
        }
    }

    private fun requestAudioPermissions() {
        val toRequest = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            toRequest.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            toRequest.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (toRequest.isEmpty()) {
            webEngine.onAudioPermissionsResult(true)
        } else {
            audioPermissionsLauncher.launch(toRequest.toTypedArray())
        }
    }

    private fun handleDownloadEvent(event: DownloadEvent) {
        when (event) {
            is DownloadEvent.Started -> {
                snackbarEvents.tryEmit(
                    UiNotice(getString(R.string.download_started, event.fileName)),
                )
            }

            is DownloadEvent.Saved -> {
                val uri = event.contentUri
                val mime = event.mimeType
                snackbarEvents.tryEmit(
                    UiNotice(
                        message = getString(R.string.download_saved, event.fileName),
                        actionLabel = getString(R.string.share_action),
                        onAction = { ShareIntents.shareFile(this, uri, mime) },
                    ),
                )
            }

            is DownloadEvent.Failed -> {
                val msgRes = if (event.reason == DownloadFailureReason.TOO_LARGE) {
                    R.string.download_too_large
                } else {
                    R.string.download_failed
                }
                snackbarEvents.tryEmit(UiNotice(getString(msgRes)))
            }
        }
    }

    private companion object {
        const val KEY_LAUNCH_INTENT_HANDLED = "launch_intent_handled"
    }
}
