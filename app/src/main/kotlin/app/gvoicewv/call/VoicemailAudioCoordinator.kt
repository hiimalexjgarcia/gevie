package app.gvoicewv.call

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordinates audio output routing (Speaker, Earpiece, Bluetooth, Wired Headset) and earpiece
 * proximity screen-off wake lock during voicemail / audio-clip playback in the WebView.
 */
@SuppressLint("StaticFieldLeak")
object VoicemailAudioCoordinator {

    private val _state = MutableStateFlow(VoicemailPlaybackState())
    val state: StateFlow<VoicemailPlaybackState> = _state.asStateFlow()

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var audioManager: AudioManager? = null
    private var proximityController: ProximityWakeLockController? = null
    private var deviceCallbackRegistered = false
    private var commModeApplied = false
    private var savedAudioMode = AudioManager.MODE_NORMAL

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refreshRoutes(isAddition = true)
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refreshRoutes(isAddition = false)
        }
    }

    fun onPlaybackStarted(context: Context) {
        if (CallSessionCoordinator.state.value.isCallActive) return
        val ctx = context.applicationContext
        synchronized(lock) {
            ensureInitialized(ctx)
            val am = audioManager
            registerDeviceListener(am)
            val available = queryAvailableRoutes(am)
            val current = _state.value
            val targetRoute = if (current.isPlaying && current.activeRoute in available) {
                current.activeRoute
            } else {
                VoicemailAudioPolicy.selectDefaultRoute(available)
            }
            val next = VoicemailPlaybackState(
                isPlaying = true,
                activeRoute = targetRoute,
                availableRoutes = available,
            )
            applyRouteLocked(am, next)
            _state.value = next
        }
    }

    fun onPlaybackStopped(context: Context) {
        stopIfPlaying(context)
    }

    fun stopIfPlaying(context: Context) {
        val ctx = context.applicationContext
        synchronized(lock) {
            ensureInitialized(ctx)
            val current = _state.value
            if (!current.isPlaying && !commModeApplied) return
            proximityController?.release()
            val am = audioManager
            unregisterDeviceListener(am)
            restoreNormalModeLocked(am)
            _state.value = VoicemailPlaybackState(isPlaying = false)
        }
    }

    fun selectRoute(context: Context, route: CallAudioRoute) {
        if (CallSessionCoordinator.state.value.isCallActive) return
        val ctx = context.applicationContext
        synchronized(lock) {
            ensureInitialized(ctx)
            val current = _state.value
            if (!current.isPlaying) return
            val available = queryAvailableRoutes(audioManager)
            val target = if (route in available) route else VoicemailAudioPolicy.selectDefaultRoute(available)
            val next = current.copy(activeRoute = target, availableRoutes = available)
            applyRouteLocked(audioManager, next)
            _state.value = next
        }
    }

    private fun refreshRoutes(isAddition: Boolean) {
        synchronized(lock) {
            val current = _state.value
            if (!current.isPlaying) return
            val prevAvailable = current.availableRoutes
            val nextAvailable = queryAvailableRoutes(audioManager)
            val nextRoute = when {
                isAddition && CallAudioRoute.BLUETOOTH in nextAvailable &&
                    CallAudioRoute.BLUETOOTH !in prevAvailable &&
                    current.activeRoute != CallAudioRoute.EARPIECE -> CallAudioRoute.BLUETOOTH

                isAddition && CallAudioRoute.WIRED_HEADSET in nextAvailable &&
                    CallAudioRoute.WIRED_HEADSET !in prevAvailable &&
                    current.activeRoute != CallAudioRoute.EARPIECE -> CallAudioRoute.WIRED_HEADSET

                current.activeRoute !in nextAvailable -> VoicemailAudioPolicy.selectDefaultRoute(nextAvailable)

                else -> current.activeRoute
            }
            val next = current.copy(activeRoute = nextRoute, availableRoutes = nextAvailable)
            applyRouteLocked(audioManager, next)
            _state.value = next
        }
    }

    private fun ensureInitialized(ctx: Context) {
        if (appContext == null) {
            appContext = ctx
            audioManager = ctx.getSystemService(AudioManager::class.java)
            proximityController = ProximityWakeLockController(ctx)
        }
    }

    private fun applyRouteLocked(am: AudioManager?, state: VoicemailPlaybackState) {
        proximityController?.syncEnabled(
            VoicemailAudioPolicy.shouldEnableProximityScreenOff(state.isPlaying, state.activeRoute),
        )
        if (am == null) return

        val needsCommunicationMode = state.activeRoute == CallAudioRoute.EARPIECE ||
            (state.activeRoute == CallAudioRoute.SPEAKER &&
                (CallAudioRoute.BLUETOOTH in state.availableRoutes ||
                    CallAudioRoute.WIRED_HEADSET in state.availableRoutes))

        if (needsCommunicationMode) {
            if (!commModeApplied) {
                savedAudioMode = am.mode
                am.mode = AudioManager.MODE_IN_COMMUNICATION
                commModeApplied = true
            }
            applyPlatformRoute(am, state.activeRoute)
        } else {
            restoreNormalModeLocked(am)
        }
    }

    private fun restoreNormalModeLocked(am: AudioManager?) {
        if (am != null && commModeApplied) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { am.clearCommunicationDevice() }
            } else {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = false
            }
            am.mode = if (savedAudioMode == AudioManager.MODE_IN_COMMUNICATION) {
                AudioManager.MODE_NORMAL
            } else {
                savedAudioMode
            }
        }
        commModeApplied = false
        savedAudioMode = AudioManager.MODE_NORMAL
    }

    private fun applyPlatformRoute(am: AudioManager, route: CallAudioRoute) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val target = am.availableCommunicationDevices.firstOrNull { device ->
                mapDeviceTypeToRoute(device.type) == route
            }
            if (target != null) {
                runCatching { am.setCommunicationDevice(target) }
            }
        } else {
            @Suppress("DEPRECATION")
            am.isSpeakerphoneOn = route == CallAudioRoute.SPEAKER
        }
    }

    private fun registerDeviceListener(am: AudioManager?) {
        if (am != null && !deviceCallbackRegistered) {
            am.registerAudioDeviceCallback(audioDeviceCallback, mainHandler)
            deviceCallbackRegistered = true
        }
    }

    private fun unregisterDeviceListener(am: AudioManager?) {
        if (am != null && deviceCallbackRegistered) {
            runCatching { am.unregisterAudioDeviceCallback(audioDeviceCallback) }
            deviceCallbackRegistered = false
        }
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
        routes.add(CallAudioRoute.EARPIECE)
        routes.add(CallAudioRoute.SPEAKER)
        return routes
    }

    private fun mapDeviceTypeToRoute(type: Int): CallAudioRoute? =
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
}
