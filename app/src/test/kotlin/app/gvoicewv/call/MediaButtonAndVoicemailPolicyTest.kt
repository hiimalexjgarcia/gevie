package app.gvoicewv.call

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MediaButtonAndVoicemailPolicyTest {
    @Test
    fun `ringing key mapping covers headset hook, answer, decline, and volume silence`() {
        assertEquals(RingingMediaAction.ANSWER, MediaButtonActionPolicy.resolveRingingKey(KeyEvent.KEYCODE_HEADSETHOOK))
        assertEquals(RingingMediaAction.ANSWER, MediaButtonActionPolicy.resolveRingingKey(KeyEvent.KEYCODE_CALL))
        assertEquals(RingingMediaAction.ANSWER, MediaButtonActionPolicy.resolveRingingKey(KeyEvent.KEYCODE_MEDIA_PLAY))
        assertEquals(RingingMediaAction.ANSWER, MediaButtonActionPolicy.resolveRingingKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))

        assertEquals(RingingMediaAction.DECLINE, MediaButtonActionPolicy.resolveRingingKey(KeyEvent.KEYCODE_ENDCALL))
        assertEquals(RingingMediaAction.DECLINE, MediaButtonActionPolicy.resolveRingingKey(KeyEvent.KEYCODE_MEDIA_STOP))
        assertEquals(RingingMediaAction.DECLINE, MediaButtonActionPolicy.resolveRingingKey(KeyEvent.KEYCODE_MEDIA_PAUSE))

        assertEquals(RingingMediaAction.SILENCE, MediaButtonActionPolicy.resolveRingingKey(KeyEvent.KEYCODE_VOLUME_UP))
        assertEquals(RingingMediaAction.SILENCE, MediaButtonActionPolicy.resolveRingingKey(KeyEvent.KEYCODE_VOLUME_DOWN))
        assertEquals(RingingMediaAction.SILENCE, MediaButtonActionPolicy.resolveRingingKey(KeyEvent.KEYCODE_VOLUME_MUTE))

        assertEquals(RingingMediaAction.NONE, MediaButtonActionPolicy.resolveRingingKey(KeyEvent.KEYCODE_0))
    }

    @Test
    fun `active call key mapping toggles mute and ends call`() {
        assertEquals(ActiveCallMediaAction.TOGGLE_MUTE, MediaButtonActionPolicy.resolveActiveCallKey(KeyEvent.KEYCODE_HEADSETHOOK))
        assertEquals(ActiveCallMediaAction.TOGGLE_MUTE, MediaButtonActionPolicy.resolveActiveCallKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertEquals(ActiveCallMediaAction.TOGGLE_MUTE, MediaButtonActionPolicy.resolveActiveCallKey(KeyEvent.KEYCODE_MUTE))

        assertEquals(ActiveCallMediaAction.END_CALL, MediaButtonActionPolicy.resolveActiveCallKey(KeyEvent.KEYCODE_ENDCALL))
        assertEquals(ActiveCallMediaAction.END_CALL, MediaButtonActionPolicy.resolveActiveCallKey(KeyEvent.KEYCODE_MEDIA_STOP))

        assertEquals(ActiveCallMediaAction.NONE, MediaButtonActionPolicy.resolveActiveCallKey(KeyEvent.KEYCODE_VOLUME_DOWN))
    }

    @Test
    fun `voicemail audio policy prefers external headset then speaker and locks screen only on earpiece`() {
        assertEquals(
            CallAudioRoute.BLUETOOTH,
            VoicemailAudioPolicy.selectDefaultRoute(
                setOf(CallAudioRoute.EARPIECE, CallAudioRoute.SPEAKER, CallAudioRoute.WIRED_HEADSET, CallAudioRoute.BLUETOOTH),
            ),
        )
        assertEquals(
            CallAudioRoute.WIRED_HEADSET,
            VoicemailAudioPolicy.selectDefaultRoute(
                setOf(CallAudioRoute.EARPIECE, CallAudioRoute.SPEAKER, CallAudioRoute.WIRED_HEADSET),
            ),
        )
        assertEquals(
            CallAudioRoute.SPEAKER,
            VoicemailAudioPolicy.selectDefaultRoute(setOf(CallAudioRoute.EARPIECE, CallAudioRoute.SPEAKER)),
        )

        assertTrue(VoicemailAudioPolicy.shouldEnableProximityScreenOff(isPlaying = true, activeRoute = CallAudioRoute.EARPIECE))
        assertFalse(VoicemailAudioPolicy.shouldEnableProximityScreenOff(isPlaying = false, activeRoute = CallAudioRoute.EARPIECE))
        assertFalse(VoicemailAudioPolicy.shouldEnableProximityScreenOff(isPlaying = true, activeRoute = CallAudioRoute.SPEAKER))
        assertFalse(VoicemailAudioPolicy.shouldEnableProximityScreenOff(isPlaying = true, activeRoute = CallAudioRoute.BLUETOOTH))
        assertFalse(VoicemailAudioPolicy.shouldEnableProximityScreenOff(isPlaying = true, activeRoute = CallAudioRoute.WIRED_HEADSET))
    }

    @Test
    fun `call bridge parser parses mute_changed and active_caller payloads`() {
        assertEquals(
            CallBridgeAction.MuteStateChanged(muted = true),
            CallBridgeParser.parse("""{"type":"mute_changed","muted":true}"""),
        )
        assertEquals(
            CallBridgeAction.MuteStateChanged(muted = false),
            CallBridgeParser.parse("""{"type":"mute_changed","muted":false}"""),
        )
        assertEquals(
            CallBridgeAction.OutgoingCallerUpdated(callerTitle = "Alice +1 (650) 555-0199"),
            CallBridgeParser.parse("""{"type":"active_caller","callerTitle":"Alice +1 (650) 555-0199"}"""),
        )
        assertNull(CallBridgeParser.parse("""{"type":"active_caller","callerTitle":"  "}"""))
    }

    @Test
    fun `extractDialablePhoneNumber extracts valid phone numbers and ignores short or blank text`() {
        assertEquals("+16505550199", extractDialablePhoneNumber("Alice", "Call +1 (650) 555-0199"))
        assertEquals("6505550199", extractDialablePhoneNumber("(650) 555-0199"))
        assertNull(extractDialablePhoneNumber(null, "   ", "Room 12"))
    }
}
