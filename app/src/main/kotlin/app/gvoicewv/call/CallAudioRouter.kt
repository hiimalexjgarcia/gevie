package app.gvoicewv.call

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Routes WebRTC call audio through communication mode ([AudioManager.MODE_IN_COMMUNICATION]),
 * prioritizes Bluetooth / wired headsets / earpiece over speakerphone, and manages a proximity
 * screen-off wake lock while the earpiece is active.
 */
class CallAudioRouter(
    context: Context,
    private val onRouteChangedWhileActive: (CallUiState) -> Unit = {},
) {
    private val appContext: Context = context.applicationContext
    private val audioManager: AudioManager? = appContext.getSystemService(AudioManager::class.java)
    private val proximityWakeLockController = ProximityWakeLockController(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()

    private val _state = MutableStateFlow(CallUiState())
    val state: StateFlow<CallUiState> = _state.asStateFlow()

    private var savedAudioMode: Int = AudioManager.MODE_NORMAL
    private var audioFocusRequest: AudioFocusRequest? = null
    private var deviceCallbackRegistered = false
    private var communicationHelper: CommunicationDeviceHelper? = null

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            handleDevicesChanged(isAddition = true)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            handleDevicesChanged(isAddition = false)
        }
    }

    fun startCall() {
        val snapshot: CallUiState
        synchronized(lock) {
            if (_state.value.isCallActive) return

            val am = audioManager
            if (am != null) {
                savedAudioMode = am.mode
                requestCommunicationAudioFocus(am)
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                registerDeviceListeners(am)
            }

            val available = queryAvailableRoutes(am)
            val initialRoute = CallAudioRoutePolicy.selectDefaultRoute(available)
            applyRouteToPlatform(am, initialRoute)

            snapshot = CallUiState(
                isCallActive = true,
                activeRoute = initialRoute,
                availableRoutes = available,
            )
            _state.value = snapshot
            proximityWakeLockController.sync(snapshot)
        }
        onRouteChangedWhileActive(snapshot)
    }

    fun selectRoute(route: CallAudioRoute) {
        updateActiveRoute { _, available ->
            if (route in available) route else CallAudioRoutePolicy.selectDefaultRoute(available)
        }
    }

    fun toggleSpeaker() {
        updateActiveRoute { current, available ->
            CallAudioRoutePolicy.nextToggleRoute(current.activeRoute, available)
        }
    }

    fun setMicrophoneMute(muted: Boolean) {
        synchronized(lock) {
            val current = _state.value
            if (!current.isCallActive) return
            val am = audioManager ?: return
            runCatching { am.isMicrophoneMute = muted }
            _state.value = current.copy(isMuted = muted)
        }
    }

    private inline fun updateActiveRoute(
        chooseRoute: (CallUiState, Set<CallAudioRoute>) -> CallAudioRoute,
    ) {
        val snapshot: CallUiState
        synchronized(lock) {
            val current = _state.value
            if (!current.isCallActive) return
            val available = queryAvailableRoutes(audioManager)
            val targetRoute = chooseRoute(current, available)
            applyRouteToPlatform(audioManager, targetRoute)
            snapshot = current.copy(
                activeRoute = targetRoute,
                availableRoutes = available,
            )
            _state.value = snapshot
            proximityWakeLockController.sync(snapshot)
        }
        onRouteChangedWhileActive(snapshot)
    }

    fun stopCall() {
        synchronized(lock) {
            val wasActive = _state.value.isCallActive
            proximityWakeLockController.release()

            val am = audioManager
            if (am != null) {
                unregisterDeviceListeners(am)
                clearPlatformRoute(am)
                if (wasActive) {
                    runCatching { am.isMicrophoneMute = false }
                    am.mode = if (savedAudioMode == AudioManager.MODE_IN_COMMUNICATION) {
                        AudioManager.MODE_NORMAL
                    } else {
                        savedAudioMode
                    }
                    audioFocusRequest?.let { req ->
                        runCatching { am.abandonAudioFocusRequest(req) }
                    }
                }
            }
            audioFocusRequest = null
            savedAudioMode = AudioManager.MODE_NORMAL
            _state.value = CallUiState(isCallActive = false)
        }
    }

    private fun handleDevicesChanged(isAddition: Boolean) {
        var notifyState: CallUiState? = null
        synchronized(lock) {
            val current = _state.value
            if (!current.isCallActive) return

            val prevAvailable = current.availableRoutes
            val nextAvailable = queryAvailableRoutes(audioManager)
            val nextRoute = when {
                isAddition && CallAudioRoute.BLUETOOTH in nextAvailable &&
                    CallAudioRoute.BLUETOOTH !in prevAvailable &&
                    current.activeRoute != CallAudioRoute.SPEAKER -> CallAudioRoute.BLUETOOTH

                isAddition && CallAudioRoute.WIRED_HEADSET in nextAvailable &&
                    CallAudioRoute.WIRED_HEADSET !in prevAvailable &&
                    current.activeRoute == CallAudioRoute.EARPIECE -> CallAudioRoute.WIRED_HEADSET

                current.activeRoute !in nextAvailable -> CallAudioRoutePolicy.selectDefaultRoute(nextAvailable)

                else -> current.activeRoute
            }

            if (nextRoute != current.activeRoute) {
                applyRouteToPlatform(audioManager, nextRoute)
            }

            val updated = current.copy(
                activeRoute = nextRoute,
                availableRoutes = nextAvailable,
            )
            _state.value = updated
            proximityWakeLockController.sync(updated)
            if (updated != current) {
                notifyState = updated
            }
        }
        notifyState?.let(onRouteChangedWhileActive)
    }

    private fun requestCommunicationAudioFocus(am: AudioManager) {
        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes)
            .setOnAudioFocusChangeListener {}
            .build()
        audioFocusRequest = request
        runCatching { am.requestAudioFocus(request) }
    }

    private fun registerDeviceListeners(am: AudioManager) {
        if (!deviceCallbackRegistered) {
            am.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
            deviceCallbackRegistered = true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && communicationHelper == null) {
            communicationHelper = CommunicationDeviceHelper(am, appContext) {
                syncObservedCommunicationRoute()
            }.also { it.register() }
        }
    }

    private fun unregisterDeviceListeners(am: AudioManager) {
        if (deviceCallbackRegistered) {
            runCatching { am.unregisterAudioDeviceCallback(audioDeviceCallback) }
            deviceCallbackRegistered = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            communicationHelper?.unregister()
            communicationHelper = null
        }
    }

    private fun syncObservedCommunicationRoute() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        var notifyState: CallUiState? = null
        synchronized(lock) {
            val current = _state.value
            if (!current.isCallActive) return
            val am = audioManager ?: return
            val available = queryAvailableRoutes(am)
            val observed = mapDeviceTypeToRoute(am.communicationDevice?.type) ?: return
            if (observed != current.activeRoute || available != current.availableRoutes) {
                val updated = current.copy(
                    activeRoute = if (observed in available) observed else current.activeRoute,
                    availableRoutes = available,
                )
                _state.value = updated
                proximityWakeLockController.sync(updated)
                notifyState = updated
            }
        }
        notifyState?.let(onRouteChangedWhileActive)
    }

    private fun queryAvailableRoutes(am: AudioManager?): Set<CallAudioRoute> {
        if (am == null) {
            return setOf(CallAudioRoute.EARPIECE, CallAudioRoute.SPEAKER)
        }
        val routes = linkedSetOf<CallAudioRoute>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            for (device in am.availableCommunicationDevices) {
                mapDeviceTypeToRoute(device.type)?.let { routes.add(it) }
            }
        } else {
            for (device in am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
                mapDeviceTypeToRoute(device.type)?.let { routes.add(it) }
            }
        }
        if (routes.isEmpty()) {
            routes.add(CallAudioRoute.EARPIECE)
        }
        routes.add(CallAudioRoute.SPEAKER)
        return routes
    }

    private fun mapDeviceTypeToRoute(type: Int?): CallAudioRoute? =
        when (type) {
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> CallAudioRoute.EARPIECE
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> CallAudioRoute.SPEAKER
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLE_HEADSET -> CallAudioRoute.BLUETOOTH
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET -> CallAudioRoute.WIRED_HEADSET
            else -> null
        }

    private fun applyRouteToPlatform(am: AudioManager?, route: CallAudioRoute) {
        if (am == null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val targetDevice = am.availableCommunicationDevices.firstOrNull { device ->
                mapDeviceTypeToRoute(device.type) == route
            }
            if (targetDevice != null) {
                runCatching { am.setCommunicationDevice(targetDevice) }
            }
        } else {
            applyLegacyRoute(am, route)
        }
    }

    @Suppress("DEPRECATION")
    private fun applyLegacyRoute(am: AudioManager, route: CallAudioRoute) {
        when (route) {
            CallAudioRoute.SPEAKER -> {
                stopBluetoothScoIfOn(am)
                am.isSpeakerphoneOn = true
            }

            CallAudioRoute.BLUETOOTH -> {
                am.isSpeakerphoneOn = false
                runCatching { am.startBluetoothSco() }
                am.isBluetoothScoOn = true
            }

            CallAudioRoute.WIRED_HEADSET,
            CallAudioRoute.EARPIECE -> {
                stopBluetoothScoIfOn(am)
                am.isSpeakerphoneOn = false
            }
        }
    }

    private fun clearPlatformRoute(am: AudioManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { am.clearCommunicationDevice() }
        } else {
            clearLegacyRoute(am)
        }
    }

    @Suppress("DEPRECATION")
    private fun clearLegacyRoute(am: AudioManager) {
        stopBluetoothScoIfOn(am)
        am.isSpeakerphoneOn = false
    }

    @Suppress("DEPRECATION")
    private fun stopBluetoothScoIfOn(am: AudioManager) {
        if (am.isBluetoothScoOn) {
            runCatching { am.stopBluetoothSco() }
        }
        am.isBluetoothScoOn = false
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private class CommunicationDeviceHelper(
        private val audioManager: AudioManager,
        private val appContext: Context,
        private val onChanged: () -> Unit,
    ) {
        private val listener = AudioManager.OnCommunicationDeviceChangedListener {
            onChanged()
        }

        fun register() {
            runCatching {
                audioManager.addOnCommunicationDeviceChangedListener(appContext.mainExecutor, listener)
            }
        }

        fun unregister() {
            runCatching {
                audioManager.removeOnCommunicationDeviceChangedListener(listener)
            }
        }
    }
}
