<img src="assets/icon.svg" width="64" height="64" alt="Gevie icon">

# Gevie

Native Android client built with Kotlin, Jetpack Compose, and AndroidX WebKit.

Gevie keeps your web session persistent in Android System WebView, adapts the web interface cleanly for phones, bridges web notifications to native Android notification channels, and routes calls and messages from system intents. Multiple accounts can stay signed in and connected at the same time, each in its own isolated WebView profile.

## Features

- **Persistent Sign-In:** Configured in [`SystemWebViewEngine`](app/src/main/kotlin/app/gvoicewv/web/GVoiceWebViewFactory.kt) with `CookieManager` persistence, `WebSettingsCompat.setWebAuthenticationSupport`, and Safe Browsing.
- **Native Android Notifications, Contacts Enrichment & Bubbles:** Bridges web notifications over an origin-locked `WebMessageListener` (`GVoiceNativeBridge`) in [`notification_polyfill.js`](app/src/main/assets/web/notification_polyfill.js) and [`NotificationHelper`](app/src/main/kotlin/app/gvoicewv/notification/NotificationHelper.kt) into per-account grouped channels (**Messages**, **Voicemail**, **Calls**, **Incoming calls**, **Silenced incoming calls**, and **Missed calls**). Message notifications stack conversation history via `MessagingStyle` + [`ConversationHistoryCache`](app/src/main/kotlin/app/gvoicewv/notification/ConversationHistoryCache.kt), support inline **Reply** and **Mark read** actions (plus Android Auto `CarExtender` and Wear OS `WearableExtender` quick replies), enrich caller/sender names and circular avatars via optional `READ_CONTACTS` ([`ContactLookupHelper`](app/src/main/kotlin/app/gvoicewv/contacts/ContactLookupHelper.kt)), add a **Call back** action on missed calls, and optionally open in Android Conversation Bubbles ([`BubbleActivity`](app/src/main/kotlin/app/gvoicewv/notification/BubbleActivity.kt)).
- **Multiple Accounts:** Each account runs in its own isolated AndroidX WebKit [`Profile`](app/src/main/kotlin/app/gvoicewv/web/AccountSessionManager.kt) (separate cookie jar + storage), so several accounts stay signed in and connected simultaneously. Accounts are stored in a DataStore-backed [`AccountRegistry`](app/src/main/kotlin/app/gvoicewv/account/AccountRegistry.kt) and switched instantly from the options sheet with no reload. While minimized, every account's WebView is kept warm in its own background overlay window so all accounts keep receiving notifications and calls. Only one call is active at a time: an incoming call on a different account while one is busy is auto-declined ([`CallBusyPolicy`](app/src/main/kotlin/app/gvoicewv/call/CallBusyPolicy.kt)), and Answer / Decline / Hang up route to the owning account. Removing an account deletes its isolated profile and channel group.
- **Self-Managed Telecom, Audio Routing & Media Controls:** [`WebPermissionPolicy`](app/src/main/kotlin/app/gvoicewv/web/WebPermissionPolicy.kt) and [`GVoiceChromeClient`](app/src/main/kotlin/app/gvoicewv/web/GVoiceChromeClient.kt) restrict `RESOURCE_AUDIO_CAPTURE` strictly to the configured voice web origin after runtime `RECORD_AUDIO` / `BLUETOOTH_CONNECT` grants. Coordinated by [`CallSessionCoordinator`](app/src/main/kotlin/app/gvoicewv/call/CallSessionCoordinator.kt), active calls detected by [`call_lifecycle_bridge.js`](app/src/main/assets/web/call_lifecycle_bridge.js) integrate with Android's self-managed Telecom framework ([`GVoiceTelecomManager`](app/src/main/kotlin/app/gvoicewv/call/GVoiceTelecomManager.kt) + [`GVoiceConnectionService`](app/src/main/kotlin/app/gvoicewv/call/GVoiceConnectionService.kt)), switch audio to `MODE_IN_COMMUNICATION` via [`CallAudioRouter`](app/src/main/kotlin/app/gvoicewv/call/CallAudioRouter.kt) with Bluetooth/wired headset/earpiece priority and a proximity screen-off lock, handle volume-key ring silencing and Bluetooth/wired media buttons via [`CallMediaButtonController`](app/src/main/kotlin/app/gvoicewv/call/CallMediaButtonController.kt), expose bidirectional **Mute** and **Speaker** toggles in both `ActiveCallAudioBar` and [`CallForegroundService`](app/src/main/kotlin/app/gvoicewv/call/CallForegroundService.kt), and route voicemail audio through [`VoicemailAudioCoordinator`](app/src/main/kotlin/app/gvoicewv/call/VoicemailAudioCoordinator.kt) + [`voicemail_audio_bridge.js`](app/src/main/assets/web/voicemail_audio_bridge.js) with earpiece/speaker switching and proximity screen-off protection.
- **System Outgoing Call Redirection:** Optional Android `CallRedirectionService` ([`GVoiceCallRedirectionService`](app/src/main/kotlin/app/gvoicewv/call/GVoiceCallRedirectionService.kt), [`CallRedirectionPolicy`](app/src/main/kotlin/app/gvoicewv/call/CallRedirectionPolicy.kt), [`CallRedirectionPromptActivity`](app/src/main/kotlin/app/gvoicewv/call/CallRedirectionPromptActivity.kt)) supports **Off**, **All calls**, **International only**, and **Ask every time** modes (leaving emergency numbers and carrier/short codes unmodified).
- **Background Keep-Alive & Boot Recovery:** [`KeepAliveService`](app/src/main/kotlin/app/gvoicewv/notification/KeepAliveService.kt) runs a low-priority foreground service (`remoteMessaging` on Android 14+) with a **Turn off** action, while [`BootUpgradeReceiver`](app/src/main/kotlin/app/gvoicewv/notification/BootUpgradeReceiver.kt) restarts keep-alive after reboot or app upgrade (falling back to a one-tap reconnect notification on Android 15+ when background start is restricted).
- **Mobile & Desktop Layout Modes:** Origin-scoped CSS/JS ([`mobile_layout.css`](app/src/main/assets/web/mobile_layout.css) + [`mobile_layout.js`](app/src/main/assets/web/mobile_layout.js)) provides responsive viewport sizing, hides the idle call sidebar across mobile routes while promoting active and incoming call UI to a full-screen layout, and collapses the thread list into single-pane drill-down when opening conversations—switchable anytime between **Mobile** and **Desktop**.
- **Live Theme & High-Contrast Synchronization:** Switching **System**, **Light**, or **Dark** or toggling **High contrast** in the options sheet updates the Material 3 shell, WebView darkening (`ALGORITHMIC_DARKENING` / `FORCE_DARK`), web theme state (`prefers-color-scheme`, `localStorage`, `.gvDarkMode`), and the top navigation bar dynamically without reloading the page.
- **Web UI Refinements:** [`voice_ui_fixes.css`](app/src/main/assets/web/voice_ui_fixes.css) and [`voice_ui_fixes.js`](app/src/main/assets/web/voice_ui_fixes.js) hide the top-bar 9-dot external apps launcher in this dedicated app and prevent sticky grey focus/hover highlights on the **Calls** navigation drawer item.
- **Camera Capture, MMS Attachments & Voicemail Downloads:** [`GVoiceChromeClient`](app/src/main/kotlin/app/gvoicewv/web/GVoiceChromeClient.kt), [`FileChooserResolver`](app/src/main/kotlin/app/gvoicewv/web/FileChooserResolver.kt), and [`FileChooserLauncher`](app/src/main/kotlin/app/gvoicewv/FileChooserLauncher.kt) support direct `FileProvider` camera photo capture alongside Android Photo Picker and document choosers without camera/storage permissions, while [`MediaDownloadManager`](app/src/main/kotlin/app/gvoicewv/download/MediaDownloadManager.kt) + [`blob_download_helper.js`](app/src/main/assets/web/blob_download_helper.js) save authenticated `https:` downloads via `DownloadManager` and `blob:` / `data:` exports directly to `MediaStore.Downloads`.
- **Android System Integration, Widgets & Shortcuts:** Handles `tel:` (`DIAL` and `CALL`), `sms:` / `smsto:`, HTTPS web deep links, `SEND` / `SEND_MULTIPLE` text and multi-image Share intents (via [`SharedMediaStager`](app/src/main/kotlin/app/gvoicewv/intent/SharedMediaStager.kt) + [`share_compose_helper.js`](app/src/main/assets/web/share_compose_helper.js)), static and dynamic account/conversation Direct Share shortcuts ([`shortcuts.xml`](app/src/main/res/xml/shortcuts.xml) + [`ConversationShortcutManager`](app/src/main/kotlin/app/gvoicewv/intent/ConversationShortcutManager.kt)), and two home-screen AppWidgets ([`QuickActionsWidgetProvider`](app/src/main/kotlin/app/gvoicewv/widget/QuickActionsWidgetProvider.kt) and [`RecentActivityWidgetProvider`](app/src/main/kotlin/app/gvoicewv/widget/RecentActivityWidgetProvider.kt)).

## Security & Origin Isolation

- **Strict URL Classification:** [`OriginPolicy`](app/src/main/kotlin/app/gvoicewv/web/OriginPolicy.kt) keeps the voice web origin and required sign-in/auth endpoints inside the embedded WebView, routes third-party links to Chrome Custom Tabs, delegates `tel:` / `sms:` / `mailto:` / `geo:` schemes to Android system handlers, and blocks `javascript:`, `file:`, `content:`, `intent:`, `data:`, `about:`, `market:`, and cleartext protected URLs.
- **Safe Redirect Unwrapping:** Outbound redirector wrappers (`/url?q=...`) are decoded and re-validated against `OriginPolicy` before opening externally.
- **HTTPS-Only & Backup Exclusion:** [`network_security_config.xml`](app/src/main/res/xml/network_security_config.xml) disables cleartext traffic (`cleartextTrafficPermitted="false"`), and `android:allowBackup="false"` paired with [`data_extraction_rules.xml`](app/src/main/res/xml/data_extraction_rules.xml) excludes session cookies and local data from cloud backups and device transfers.
- **Origin-Locked Bridges & No UA Spoofing:** All `DOCUMENT_START_SCRIPT` and `WebMessageListener` registrations are restricted to the configured voice web origin, and no custom or spoofed User-Agent header is sent.

## Notifications & Calling Setup

1. Grant notification and microphone permissions when prompted (or use the draggable options button `⋮`/sliders and tap **Allow notifications**).
2. Inside the web app, open **Settings → Web notifications** to enable notifications, and under **Settings → Calls → My devices** ensure **Web** is enabled for browser VoIP calling.
3. *(Optional)* Keep **Background notifications** enabled in the Gevie options sheet and tap **Unrestricted battery recommended** if shown so Android does not pause incoming message and call delivery when minimized.

## Requirements & Building

- **Android OS:** Android 10+ (`minSdk = 29`, `targetSdk = 35`)
- **JDK:** Java 21 (configured via [`gradle/gradle-daemon-jvm.properties`](gradle/gradle-daemon-jvm.properties))
- **Android SDK:** Platform 35 (`compileSdk = 35`); set `ANDROID_HOME` or add `sdk.dir=/path/to/Android/Sdk` in `local.properties`

Run unit tests, Android Lint, instrumented tests, and APK builds:

```bash
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew lintRelease
./gradlew assembleDebug
./gradlew assembleRelease
./gradlew connectedDebugAndroidTest
```

Outputs:

```text
app/build/outputs/apk/debug/app-debug.apk
app/build/outputs/apk/release/app-release-unsigned.apk   # or app-release.apk when signed
app/build/outputs/mapping/release/mapping.txt
```

Release builds enable R8 code minification (`isMinifyEnabled = true`) and resource shrinking (`isShrinkResources = true`) using [`proguard-rules.pro`](app/proguard-rules.pro). To sign release builds automatically, set `GVOICE_RELEASE_STORE_FILE`, `GVOICE_RELEASE_STORE_PASSWORD`, `GVOICE_RELEASE_KEY_ALIAS`, and `GVOICE_RELEASE_KEY_PASSWORD` in your environment.

## Project Structure

```text
app/
  proguard-rules.pro             # R8 keep/line-number rules for release builds
  src/main/
    assets/web/
      blob_download_helper.js    # Origin-scoped blob: download & chunked bridge helper
      call_lifecycle_bridge.js   # Origin-scoped WebRTC/incoming-call, mute & caller title bridge
      mobile_layout.css          # Responsive rules, single-pane drill-down & full-screen call overlay
      mobile_layout.js           # Viewport meta, route tracking & idle/active call sidebar helpers
      notification_polyfill.js   # Origin-scoped Notification, reply/mark-read & focus sync bridge
      share_compose_helper.js    # Origin-scoped staged media attachment injection for Share intents
      voicemail_audio_bridge.js  # Origin-scoped voicemail playback monitor for earpiece/proximity
      voice_ui_fixes.css         # Sticky nav highlight suppression, high contrast, 9-dot hide
      voice_ui_fixes.js          # Focus guard, live theme/high-contrast sync & top bar helpers
    kotlin/app/gvoicewv/
      FileChooserLauncher.kt     # Camera capture (FileProvider), Photo Picker & document chooser
      MainActivity.kt            # Single-activity Compose, intent, redirection & permission host
      SettingsIntents.kt         # Android notification, app info & call redirection settings intents
      ShareIntents.kt            # Outbound share sheet helpers
      account/
        Account.kt               # Account model & per-account WebKit profile naming
        AccountCodec.kt          # Pure account-list serialization for DataStore
        AccountRegistry.kt       # DataStore-backed account list & active-account selection
        ActiveAccountCoordinator.kt # Active-account coordination across sessions & services
      call/
        CallAudioRouter.kt       # MODE_IN_COMMUNICATION audio routing & proximity wake lock
        CallBusyPolicy.kt        # Single-call-at-a-time auto-decline decision
        CallForegroundService.kt # Active-call phoneCall|microphone|mediaPlayback foreground service
        CallMediaButtonController.kt # MediaSession volume-key ring silence & headset hook handler
        CallModels.kt            # Call/voicemail/media policies & call lifecycle bridge parser
        CallRedirectionBypass.kt # Short-lived cellular carrier bypass registry
        CallRedirectionPolicy.kt # Outgoing call redirection policy & international/short-code rules
        CallRedirectionPromptActivity.kt # Translucent prompt dialog for ASK_EVERY_TIME mode
        CallSessionCoordinator.kt # Process-scoped coordinator across Telecom, service, audio & UI
        GVoiceCallRedirectionService.kt # Android CallRedirectionService integration
        GVoiceConnectionService.kt # Self-managed Telecom ConnectionService & Connection callbacks
        GVoiceTelecomManager.kt  # Self-managed PhoneAccount registration & call lifecycle wrapper
        IncomingCallActionReceiver.kt # Non-exported receiver for background Answer/Decline/Silence/Mute
        ProximityWakeLockController.kt # Proximity screen-off wake lock wrapper
        VoicemailAudioCoordinator.kt # Voicemail audio route & earpiece proximity coordinator
      contacts/
        ContactLookupHelper.kt   # Optional READ_CONTACTS PhoneLookup name & circular avatar resolver
      data/AppPreferences.kt     # DataStore-backed LayoutMode, ThemeMode, high-contrast & call prefs
      download/
        DownloadBridgeModels.kt  # Pure-Kotlin blob bridge parser & filename/MIME resolver
        DownloadFilenameResolver.kt # Filename sanitization and MIME helpers
        MediaDownloadManager.kt  # DownloadManager & MediaStore.Downloads writer
      intent/
        ConversationShortcutManager.kt # Dynamic account & long-lived Direct Share shortcuts
        IntentRouter.kt          # tel:/ACTION_CALL, sms:/smsto:, VIEW, SEND/SEND_MULTIPLE & shortcuts
        SharedMediaStager.kt     # Private cache staging & base64 preparation for shared images
      network/ConnectivityMonitor.kt  # Default network callback for offline & auto-retry
      notification/
        BootUpgradeReceiver.kt   # Reboot/app-upgrade keep-alive recovery & Android 15 fallback
        BubbleActivity.kt        # Dedicated Activity for Android Conversation Bubbles
        ConversationHistoryCache.kt # Bounded per-thread message stack for MessagingStyle replies
        KeepAliveService.kt      # Optional foreground service for background notifications
        NotificationActionReceiver.kt # Inline Reply, Mark Read & Reconnect broadcast receiver
        NotificationBridgeModels.kt   # Pure-Kotlin WebMessage JSON parser, missed-call & phone extraction
        NotificationBuilders.kt  # CallStyle, MessagingStyle (Auto/Wear/Bubble), Voicemail & Call builders
        NotificationChannels.kt  # Per-account NotificationChannelGroups & channels
        NotificationHelper.kt    # Notification permission checks, contact enrichment & posting
        NotificationTags.kt      # Per-account notification tag namespacing
      ui/
        GVoiceAppScreen.kt       # Material 3 shell, draggable trigger, media chooser & overlays
        GVoiceOptionsSheet.kt    # Accounts, appearance, high contrast, call redirection & options UI
        GVoiceOverlays.kt        # ActiveCallAudioBar, VoicemailAudioBar & error overlays
      web/
        AccountSessionManager.kt # One isolated engine per account & active-session switching
        BackgroundWebViewWindow.kt # Off-screen warm WebView window host for background accounts
        ExternalIntentDispatcher.kt # Custom Tabs & external intent dispatch
        FileChooserResolver.kt   # Accept-type mapper & camera capture eligibility
        FlatJsonParser.kt        # Pure-Kotlin flat JSON reader for bridge messages
        GVoiceChromeClient.kt    # Progress, file chooser, media audio & multi-window popup isolation
        GVoiceWebViewClient.kt   # Navigation enforcement, back-stack tracking & error handling
        GVoiceWebViewFactory.kt  # SystemWebViewEngine & AndroidX WebKit bridge wiring
        OriginPolicy.kt          # URL/scheme origin policy & history filtering
        VoiceScriptController.kt # Origin-scoped JS/CSS script injection & state sync
        VoiceWebScripts.kt       # JS script builders for theme, high contrast, layout & shares
        WebAudioPermissionGate.kt # Microphone permission state gate
        WebEngineHost.kt         # Process-scoped WebView host across configuration/keep-alive
        WebEngine.kt             # WebEngineController interface & UI state model
        WebPermissionPolicy.kt   # Origin-locked audio capture permission policy
        WebViewDownloadRouter.kt # Download routing & filename helpers
      widget/
        QuickActionsWidgetProvider.kt # 4x1 home screen quick actions widget
        RecentActivityCodec.kt   # Pure-Kotlin recent activity snapshot serializer & read markers
        RecentActivityStore.kt   # SharedPreferences store for widget activity snapshot
        RecentActivityWidgetProvider.kt # 4x2 unread summary & recent items widget
        WidgetUpdater.kt         # Central widget state recording & broadcast refresh
    res/
      layout/widget_*.xml        # Quick actions & recent activity AppWidget layouts
      xml/automotive_app_desc.xml # Android Auto messaging notification descriptor
      xml/file_paths.xml         # FileProvider paths for camera captures
      xml/shortcuts.xml          # Static launcher shortcuts & Direct Share targets
      xml/widget_*_info.xml      # AppWidget provider metadata
  src/test/kotlin/app/gvoicewv/  # JVM unit tests (routing, redirection, media/voicemail, notifications, widgets)
  src/androidTest/kotlin/app/gvoicewv/ # Compose UI, DataStore & notification channel tests
```
