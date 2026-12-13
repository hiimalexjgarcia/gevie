package app.gvoicewv.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.gvoicewv.account.Account
import app.gvoicewv.call.CallAudioRoute
import app.gvoicewv.call.CallUiState
import app.gvoicewv.data.LayoutMode
import app.gvoicewv.data.ThemeMode
import app.gvoicewv.data.WrapperSettings
import app.gvoicewv.web.OriginPolicy
import app.gvoicewv.web.WebEngineUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GVoiceAppScreenTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setGVoiceContent(
        uiState: WebEngineUiState = WebEngineUiState(isLoading = false),
        isOnline: Boolean = true,
        settings: WrapperSettings = WrapperSettings(),
        accounts: List<Account> = emptyList(),
        activeAccountId: String = Account.DEFAULT_ID,
        onSelectAccount: (String) -> Unit = {},
        notificationsAllowed: Boolean = true,
        ignoringBatteryOptimizations: Boolean = true,
        callUiState: CallUiState = CallUiState(),
        onSelectLayoutMode: (LayoutMode) -> Unit = {},
        onSelectThemeMode: (ThemeMode) -> Unit = {},
        onToggleBackgroundNotifications: (Boolean) -> Unit = {},
        onOptionsButtonOffsetChanged: (Float) -> Unit = {},
        onRequestNotificationPermission: () -> Unit = {},
        onOpenBatterySettings: () -> Unit = {},
        onQuickNavigate: (String) -> Unit = {},
        onReload: () -> Unit = {},
        onOpenExternalBrowser: (String) -> Unit = {},
        onDismissAuthBanner: () -> Unit = {},
        onToggleCallSpeaker: () -> Unit = {},
        onSelectCallRoute: (CallAudioRoute) -> Unit = {},
        onEndActiveCall: () -> Unit = {},
    ) {
        composeRule.setContent {
            GVoiceTheme {
                GVoiceAppScreen(
                    uiState = uiState,
                    isOnline = isOnline,
                    settings = settings,
                    accounts = accounts,
                    activeAccountId = activeAccountId,
                    onSelectAccount = onSelectAccount,
                    notificationsAllowed = notificationsAllowed,
                    ignoringBatteryOptimizations = ignoringBatteryOptimizations,
                    snackbarHostState = SnackbarHostState(),
                    onSelectLayoutMode = onSelectLayoutMode,
                    onSelectThemeMode = onSelectThemeMode,
                    onToggleBackgroundNotifications = onToggleBackgroundNotifications,
                    onOptionsButtonOffsetChanged = onOptionsButtonOffsetChanged,
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onOpenBatterySettings = onOpenBatterySettings,
                    onQuickNavigate = onQuickNavigate,
                    onReload = onReload,
                    onOpenExternalBrowser = onOpenExternalBrowser,
                    onDismissAuthBanner = onDismissAuthBanner,
                    callUiState = callUiState,
                    onToggleCallSpeaker = onToggleCallSpeaker,
                    onSelectCallRoute = onSelectCallRoute,
                    onEndActiveCall = onEndActiveCall,
                    webContent = { Text("WebView Placeholder") },
                )
            }
        }
    }

    @Test
    fun optionsTriggerOpensSheetAndDelegatesLayoutThemeAndQuickJump() {
        var selectedLayout: LayoutMode? = null
        var selectedTheme: ThemeMode? = null
        var quickNavigatedUrl: String? = null

        setGVoiceContent(
            onSelectLayoutMode = { selectedLayout = it },
            onSelectThemeMode = { selectedTheme = it },
            onQuickNavigate = { quickNavigatedUrl = it },
        )

        composeRule.onNodeWithContentDescription("Open GVoice WV options").performClick()
        composeRule.onNodeWithText("GVoice WV Options").assertIsDisplayed()
        composeRule.onNodeWithText("Online").assertIsDisplayed()

        composeRule.onNodeWithText("Desktop").performClick()
        assertEquals(LayoutMode.DESKTOP_WIDE, selectedLayout)

        composeRule.onNodeWithText("Dark").performClick()
        assertEquals(ThemeMode.DARK, selectedTheme)

        composeRule.onNodeWithText("Calls").performClick()
        assertEquals("https://voice.google.com/u/0/calls", quickNavigatedUrl)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("GVoice WV Options").assertDoesNotExist()
    }

    @Test
    fun optionsSheetReloadAndOpenExternalActionsCloseSheetAndInvokeCallbacks() {
        var reloadCount = 0
        var openedExternalUrl: String? = null
        val activeUrl = "${OriginPolicy.VOICE_HOME_URL}u/0/messages"

        setGVoiceContent(
            uiState = WebEngineUiState(currentUrl = activeUrl, isLoading = false),
            onReload = { reloadCount++ },
            onOpenExternalBrowser = { openedExternalUrl = it },
        )

        composeRule.onNodeWithContentDescription("Open GVoice WV options").performClick()
        composeRule.onNodeWithText("Reload page").performScrollTo().performClick()
        assertEquals(1, reloadCount)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("GVoice WV Options").assertDoesNotExist()

        composeRule.onNodeWithContentDescription("Open GVoice WV options").performClick()
        composeRule.onNodeWithText("Open in external browser").performScrollTo().performClick()
        assertEquals(activeUrl, openedExternalUrl)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("GVoice WV Options").assertDoesNotExist()
    }

    @Test
    fun notificationAndBatteryGuidanceVisibilityAndCallbacks() {
        var permissionRequested = 0
        var batterySettingsOpened = 0
        var toggledBackgroundNotifications: Boolean? = null

        setGVoiceContent(
            settings = WrapperSettings(backgroundNotifications = true),
            notificationsAllowed = false,
            ignoringBatteryOptimizations = false,
            onRequestNotificationPermission = { permissionRequested++ },
            onOpenBatterySettings = { batterySettingsOpened++ },
            onToggleBackgroundNotifications = { toggledBackgroundNotifications = it },
        )

        composeRule.onNodeWithContentDescription("Open GVoice WV options").performClick()

        composeRule.onNodeWithText("Background notifications").performScrollTo().performClick()
        assertEquals(false, toggledBackgroundNotifications)

        composeRule.onNodeWithText("Allow notifications").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, permissionRequested)

        composeRule.onNodeWithText("Unrestricted battery recommended").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(1, batterySettingsOpened)
        composeRule.waitForIdle()
        composeRule.onNodeWithText("GVoice WV Options").assertDoesNotExist()
    }

    @Test
    fun notificationAndBatteryPromptsHiddenWhenPermissionsSatisfied() {
        setGVoiceContent(
            settings = WrapperSettings(backgroundNotifications = true),
            notificationsAllowed = true,
            ignoringBatteryOptimizations = true,
        )

        composeRule.onNodeWithContentDescription("Open GVoice WV options").performClick()
        composeRule.onNodeWithText("GVoice WV Options").assertIsDisplayed()
        composeRule.onNodeWithText("Allow notifications").assertDoesNotExist()
        composeRule.onNodeWithText("Unrestricted battery recommended").assertDoesNotExist()
    }

    @Test
    fun offlinePillShownWithoutPageError() {
        setGVoiceContent(
            uiState = WebEngineUiState(isLoading = false, pageError = null),
            isOnline = false,
        )

        composeRule.onNodeWithText("Offline — waiting for network").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Open GVoice WV options").assertIsDisplayed()
    }

    @Test
    fun pageErrorScreenDisplaysErrorAndSupportsRetryAndOptions() {
        var reloadCount = 0
        val errorMessage = "net::ERR_INTERNET_DISCONNECTED"

        setGVoiceContent(
            uiState = WebEngineUiState(isLoading = false, pageError = errorMessage),
            isOnline = false,
            onReload = { reloadCount++ },
        )

        composeRule.onNodeWithText("Unable to load page").assertIsDisplayed()
        composeRule.onNodeWithText(errorMessage).assertIsDisplayed()
        composeRule.onNodeWithText(
            "No internet connection detected. The page will reload automatically when you are back online.",
        ).assertIsDisplayed()
        composeRule.onNodeWithContentDescription("Open GVoice WV options").assertDoesNotExist()

        composeRule.onNodeWithText("Retry").performClick()
        assertEquals(1, reloadCount)

        composeRule.onNodeWithText("Options").performClick()
        composeRule.onNodeWithText("GVoice WV Options").assertIsDisplayed()
        composeRule.onNodeWithText("Offline").assertIsDisplayed()
    }

    @Test
    fun authBlockedBannerInvokesOpenExternalAndDismiss() {
        var openedExternalUrl: String? = null
        var dismissCount = 0
        val authUrl = "https://accounts.google.com/v3/signin"
        val bannerMessage = "Authentication failed in embedded WebView."

        setGVoiceContent(
            uiState = WebEngineUiState(
                currentUrl = authUrl,
                isLoading = false,
                authBlockedMessage = bannerMessage,
            ),
            onOpenExternalBrowser = { openedExternalUrl = it },
            onDismissAuthBanner = { dismissCount++ },
        )

        composeRule.onNodeWithText("Google Sign-In blocked in embedded WebView").assertIsDisplayed()
        composeRule.onNodeWithText(bannerMessage).assertIsDisplayed()

        composeRule.onNodeWithText("Open in external browser").performClick()
        assertEquals(authUrl, openedExternalUrl)

        composeRule.onNodeWithText("Dismiss").performClick()
        assertEquals(1, dismissCount)
    }

    @Test
    fun activeCallAudioBarHandlesBluetoothSpeakerHeadsetAndEndCall() {
        var speakerToggles = 0
        var selectedRoute: CallAudioRoute? = null
        var endCallClicks = 0

        setGVoiceContent(
            callUiState = CallUiState(
                isCallActive = true,
                activeRoute = CallAudioRoute.BLUETOOTH,
                availableRoutes = setOf(
                    CallAudioRoute.EARPIECE,
                    CallAudioRoute.SPEAKER,
                    CallAudioRoute.BLUETOOTH,
                ),
            ),
            onToggleCallSpeaker = { speakerToggles++ },
            onSelectCallRoute = { selectedRoute = it },
            onEndActiveCall = { endCallClicks++ },
        )

        composeRule.onNode(hasText("Speaker") and hasClickAction()).performClick()
        assertEquals(1, speakerToggles)

        composeRule.onNode(hasText("Bluetooth") and hasClickAction()).performClick()
        assertEquals(CallAudioRoute.EARPIECE, selectedRoute)

        composeRule.onNodeWithContentDescription("End call").performClick()
        assertEquals(1, endCallClicks)
    }

    @Test
    fun activeCallAudioBarHandlesWiredHeadsetRouteSelection() {
        var selectedRoute: CallAudioRoute? = null

        setGVoiceContent(
            callUiState = CallUiState(
                isCallActive = true,
                activeRoute = CallAudioRoute.EARPIECE,
                availableRoutes = setOf(
                    CallAudioRoute.EARPIECE,
                    CallAudioRoute.SPEAKER,
                    CallAudioRoute.WIRED_HEADSET,
                ),
            ),
            onSelectCallRoute = { selectedRoute = it },
        )

        composeRule.onNode(hasText("Headset") and hasClickAction()).performClick()
        assertEquals(CallAudioRoute.WIRED_HEADSET, selectedRoute)
    }

    @Test
    fun accountSwitcherUpdatesSelectionWhenSwitchingBetweenAccounts() {
        val accounts = listOf(
            Account.DEFAULT_ACCOUNT,
            Account(id = "a2", label = "Account 2", profileName = Account.profileNameFor("a2")),
        )
        val selectedIds = mutableListOf<String>()
        var activeAccountId by mutableStateOf(Account.DEFAULT_ID)

        composeRule.setContent {
            GVoiceTheme {
                GVoiceAppScreen(
                    uiState = WebEngineUiState(isLoading = false),
                    isOnline = true,
                    settings = WrapperSettings(),
                    accounts = accounts,
                    activeAccountId = activeAccountId,
                    onSelectAccount = { id ->
                        selectedIds.add(id)
                        activeAccountId = id
                    },
                    notificationsAllowed = true,
                    ignoringBatteryOptimizations = true,
                    snackbarHostState = SnackbarHostState(),
                    onSelectLayoutMode = {},
                    onSelectThemeMode = {},
                    onToggleBackgroundNotifications = {},
                    onRequestNotificationPermission = {},
                    onOpenBatterySettings = {},
                    onQuickNavigate = {},
                    onReload = {},
                    onOpenExternalBrowser = {},
                    onDismissAuthBanner = {},
                    webContent = { Text("WebView Placeholder") },
                )
            }
        }

        composeRule.onNodeWithContentDescription("Open GVoice WV options").performClick()
        composeRule.onAllNodes(hasText("Notifications on · Active")).assertCountEquals(1)
        composeRule.onNodeWithText("Account 2").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("a2"), selectedIds)
        assertEquals("a2", activeAccountId)
        composeRule.onAllNodes(hasText("Notifications on · Active")).assertCountEquals(1)
        composeRule.onNodeWithText("Notifications on").assertIsDisplayed()

        composeRule.onNodeWithText("Account 1").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals(listOf("a2", Account.DEFAULT_ID), selectedIds)
        assertEquals(Account.DEFAULT_ID, activeAccountId)
        composeRule.onAllNodes(hasText("Notifications on · Active")).assertCountEquals(1)
        composeRule.onNodeWithText("Notifications on").assertIsDisplayed()
    }

    @Test
    fun draggingOptionsButtonReportsOffsetAndPersistsAcrossAccountSwitch() {
        val accounts = listOf(
            Account.DEFAULT_ACCOUNT,
            Account(id = "a2", label = "Account 2", profileName = Account.profileNameFor("a2")),
        )
        var settings by mutableStateOf(WrapperSettings())
        var activeAccountId by mutableStateOf(Account.DEFAULT_ID)
        val reportedOffsets = mutableListOf<Float>()

        composeRule.setContent {
            GVoiceTheme {
                key(activeAccountId) {
                    GVoiceAppScreen(
                        uiState = WebEngineUiState(isLoading = false),
                        isOnline = true,
                        settings = settings,
                        accounts = accounts,
                        activeAccountId = activeAccountId,
                        onSelectAccount = { activeAccountId = it },
                        notificationsAllowed = true,
                        ignoringBatteryOptimizations = true,
                        snackbarHostState = SnackbarHostState(),
                        onSelectLayoutMode = {},
                        onSelectThemeMode = {},
                        onToggleBackgroundNotifications = {},
                        onOptionsButtonOffsetChanged = { offsetDp ->
                            reportedOffsets.add(offsetDp)
                            settings = settings.copy(optionsButtonOffsetDp = offsetDp)
                        },
                        onRequestNotificationPermission = {},
                        onOpenBatterySettings = {},
                        onQuickNavigate = {},
                        onReload = {},
                        onOpenExternalBrowser = {},
                        onDismissAuthBanner = {},
                        webContent = { Text("WebView Placeholder") },
                    )
                }
            }
        }

        val initialBounds = composeRule
            .onNodeWithContentDescription("Open GVoice WV options")
            .getBoundsInRoot()

        composeRule.onNodeWithContentDescription("Open GVoice WV options").performTouchInput {
            swipe(
                start = center,
                end = Offset(center.x, center.y + 120.dp.toPx()),
                durationMillis = 200L,
            )
        }
        composeRule.waitForIdle()

        assertTrue(reportedOffsets.isNotEmpty())
        val persistedOffsetDp = reportedOffsets.last()
        assertTrue(persistedOffsetDp > WrapperSettings.DEFAULT_OPTIONS_BUTTON_OFFSET_DP)

        val draggedBounds = composeRule
            .onNodeWithContentDescription("Open GVoice WV options")
            .getBoundsInRoot()
        assertTrue(draggedBounds.top > initialBounds.top)

        activeAccountId = "a2"
        composeRule.waitForIdle()

        val afterSwitchBounds = composeRule
            .onNodeWithContentDescription("Open GVoice WV options")
            .getBoundsInRoot()
        assertEquals(draggedBounds.top.value, afterSwitchBounds.top.value, 0.5f)
    }

    @Test
    fun updatingPersistedOffsetRepositionsOptionsButton() {
        var settings by mutableStateOf(WrapperSettings())

        composeRule.setContent {
            GVoiceTheme {
                GVoiceAppScreen(
                    uiState = WebEngineUiState(isLoading = false),
                    isOnline = true,
                    settings = settings,
                    notificationsAllowed = true,
                    ignoringBatteryOptimizations = true,
                    snackbarHostState = SnackbarHostState(),
                    onSelectLayoutMode = {},
                    onSelectThemeMode = {},
                    onToggleBackgroundNotifications = {},
                    onRequestNotificationPermission = {},
                    onOpenBatterySettings = {},
                    onQuickNavigate = {},
                    onReload = {},
                    onOpenExternalBrowser = {},
                    onDismissAuthBanner = {},
                    webContent = { Text("WebView Placeholder") },
                )
            }
        }

        val defaultTop = composeRule
            .onNodeWithContentDescription("Open GVoice WV options")
            .getBoundsInRoot()
            .top

        settings = settings.copy(optionsButtonOffsetDp = 200f)
        composeRule.waitForIdle()

        val updatedTop = composeRule
            .onNodeWithContentDescription("Open GVoice WV options")
            .getBoundsInRoot()
            .top

        assertTrue(updatedTop > defaultTop)
        assertEquals(200f, updatedTop.value, 1f)
    }
}
