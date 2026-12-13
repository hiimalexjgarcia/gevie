/*
 * Origin-scoped HTMLAudioElement playback bridge injected only onto the configured voice web origin.
 * Tracks voicemail / audio-clip <audio> elements (ignoring WebRTC MediaStream srcObject audio
 * and sub-500ms UI sounds) and posts playback_started / playback_stopped to
 * window.GVoiceVoicemailAudioBridge.
 */
(function () {
  if (window.__gvoiceWvVoicemailAudioBridgeInit) return;
  window.__gvoiceWvVoicemailAudioBridgeInit = true;

  var activeElements = new Set();
  var isPlayingNow = false;

  function postState(type) {
    var bridge = window.GVoiceVoicemailAudioBridge;
    if (!bridge || typeof bridge.postMessage !== 'function') return;
    try {
      bridge.postMessage(JSON.stringify({ type: type }));
    } catch (_) {}
  }

  function isTrackableAudio(el) {
    if (!el || el.tagName !== 'AUDIO') return false;
    if (el.srcObject) return false;
    var dur = el.duration;
    if (typeof dur === 'number' && isFinite(dur) && dur > 0 && dur < 0.5) {
      return false;
    }
    return true;
  }

  function recompute() {
    activeElements.forEach(function (el) {
      if (!el || el.paused || el.ended || el.srcObject || !el.isConnected) {
        activeElements.delete(el);
      }
    });
    var nextPlaying = activeElements.size > 0;
    if (nextPlaying !== isPlayingNow) {
      isPlayingNow = nextPlaying;
      postState(isPlayingNow ? 'playback_started' : 'playback_stopped');
    }
  }

  function handlePlayEvent(event) {
    var el = event && event.target;
    if (!isTrackableAudio(el)) return;
    if (!el.paused && !el.ended) {
      activeElements.add(el);
      recompute();
    }
  }

  function handleStopEvent(event) {
    var el = event && event.target;
    if (el && activeElements.has(el)) {
      activeElements.delete(el);
      recompute();
    }
  }

  function stopAllOnUnload() {
    activeElements.clear();
    if (isPlayingNow) {
      isPlayingNow = false;
      postState('playback_stopped');
    }
  }

  document.addEventListener('play', handlePlayEvent, true);
  document.addEventListener('playing', handlePlayEvent, true);
  document.addEventListener('pause', handleStopEvent, true);
  document.addEventListener('ended', handleStopEvent, true);
  document.addEventListener('emptied', handleStopEvent, true);
  window.addEventListener('pagehide', stopAllOnUnload);
  window.addEventListener('beforeunload', stopAllOnUnload);
})();
