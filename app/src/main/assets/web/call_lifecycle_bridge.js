/*
 * Origin-scoped WebRTC call lifecycle bridge injected only onto the configured voice web origin.
 * Tracks live RTCPeerConnection instances and incoming call DOM prompts (ignoring standalone
 * getUserMedia permission probes) to notify window.GVoiceCallBridge on active and incoming call
 * transitions, and exposes UI Answer / Decline / Hang-up helpers.
 */
(function () {
  if (window.__gvoiceWvCallBridgeInit) return;
  window.__gvoiceWvCallBridgeInit = true;

  var activePcs = new Set();
  var callActive = false;
  var incomingRinging = false;
  var lastIncomingTitle = '';
  var lastIncomingSubtitle = '';
  var lastActiveCaller = '';
  var lastMutedState = null;
  var sweepTimer = null;
  var recomputePending = false;
  var observerAttached = false;

  function postCallEvent(type, extra) {
    var bridge = window.GVoiceCallBridge;
    if (!bridge || typeof bridge.postMessage !== 'function') return;
    try {
      var payload = { type: type };
      if (extra && typeof extra === 'object') {
        var keys = Object.keys(extra);
        for (var i = 0; i < keys.length; i++) {
          payload[keys[i]] = extra[keys[i]];
        }
      }
      bridge.postMessage(JSON.stringify(payload));
    } catch (_) {}
  }

  function isElementVisible(el) {
    if (!el || el.disabled) return false;
    if (el.offsetParent !== null) return true;
    return typeof el.getClientRects === 'function' && el.getClientRects().length > 0;
  }

  function findVisibleButton(selectors) {
    if (typeof document === 'undefined' || typeof document.querySelectorAll !== 'function') {
      return null;
    }
    for (var i = 0; i < selectors.length; i++) {
      var buttons = document.querySelectorAll(selectors[i]);
      for (var j = 0; j < buttons.length; j++) {
        var btn = buttons[j];
        if (isElementVisible(btn)) {
          return btn;
        }
      }
    }
    return null;
  }

  function readFirstText(selectors) {
    if (typeof document === 'undefined' || typeof document.querySelector !== 'function') {
      return '';
    }
    for (var i = 0; i < selectors.length; i++) {
      var el = document.querySelector(selectors[i]);
      if (el && typeof el.textContent === 'string') {
        var text = el.textContent.trim();
        if (text) return text;
      }
    }
    return '';
  }

  function findIncomingPickupButton() {
    return findVisibleButton([
      'button[gv-test-id="in-call-pickup-call"]',
      'gv-call-response button[aria-label*="Answer call" i]',
    ]);
  }

  function readIncomingCallerInfo() {
    var title =
      readFirstText([
        'gv-in-call-remote-party .remote-display-title',
        'gv-incoming-call .name',
      ]) || 'Incoming call';
    var subtitle = readFirstText([
      'gv-in-call-remote-party .remote-display-subtitle',
      'gv-in-call-remote-party .phone-number',
    ]);
    if (subtitle === title) {
      subtitle = '';
    }
    return {
      title: title,
      subtitle: subtitle,
    };
  }

  function findMuteButton() {
    return findVisibleButton([
      'button[gv-test-id="in-call-mute"]',
      'gv-in-call button[aria-label*="Unmute" i]',
      'gv-in-call button[aria-label*="Mute" i]',
      'gv-call-sidebar button[aria-label*="Unmute" i]',
      'gv-call-sidebar button[aria-label*="Mute" i]',
    ]);
  }

  function readButtonMuted(btn) {
    if (!btn) return null;
    var ariaPressed = btn.getAttribute('aria-pressed');
    if (ariaPressed === 'true') return true;
    if (ariaPressed === 'false') {
      var label = btn.getAttribute('aria-label') || '';
      if (/unmute/i.test(label)) return true;
      return false;
    }
    var ariaLabel = btn.getAttribute('aria-label') || '';
    if (/unmute/i.test(ariaLabel)) return true;
    if (/mute/i.test(ariaLabel)) return false;
    return null;
  }

  function readActiveCallerTitle() {
    return readFirstText([
      'gv-in-call-remote-party .remote-display-title',
      'gv-call-sidebar .remote-display-title',
    ]);
  }

  function isPcLive(pc) {
    if (!pc) return false;
    return (
      pc.connectionState !== 'closed' &&
      pc.connectionState !== 'failed' &&
      pc.signalingState !== 'closed' &&
      pc.iceConnectionState !== 'closed' &&
      pc.iceConnectionState !== 'failed'
    );
  }

  function pruneDeadPcs() {
    activePcs.forEach(function (pc) {
      if (!isPcLive(pc)) {
        activePcs.delete(pc);
      }
    });
  }

  function stopSweepTimer() {
    if (sweepTimer !== null) {
      clearInterval(sweepTimer);
      sweepTimer = null;
    }
  }

  function startSweepTimer() {
    if (sweepTimer !== null) return;
    sweepTimer = setInterval(recomputeCallState, 3000);
  }

  function syncSweepTimer() {
    if (callActive || incomingRinging) {
      startSweepTimer();
    } else {
      stopSweepTimer();
    }
  }

  function recomputeCallState() {
    pruneDeadPcs();

    var isRingingNow = !!findIncomingPickupButton();
    if (isRingingNow) {
      var caller = readIncomingCallerInfo();
      if (
        !incomingRinging ||
        caller.title !== lastIncomingTitle ||
        caller.subtitle !== lastIncomingSubtitle
      ) {
        incomingRinging = true;
        lastIncomingTitle = caller.title;
        lastIncomingSubtitle = caller.subtitle;
        postCallEvent('incoming_call_started', {
          callerTitle: caller.title,
          callerSubtitle: caller.subtitle,
        });
      }
    } else if (incomingRinging) {
      incomingRinging = false;
      lastIncomingTitle = '';
      lastIncomingSubtitle = '';
      postCallEvent('incoming_call_ended');
    }

    var isNowActive = activePcs.size > 0 && !isRingingNow;
    if (isNowActive !== callActive) {
      callActive = isNowActive;
      if (!callActive) {
        lastActiveCaller = '';
        lastMutedState = null;
      }
      postCallEvent(callActive ? 'call_started' : 'call_ended');
    }

    if (callActive) {
      var activeTitle = readActiveCallerTitle();
      if (activeTitle && activeTitle !== lastActiveCaller) {
        lastActiveCaller = activeTitle;
        postCallEvent('active_caller', { callerTitle: activeTitle });
      }
      var muteBtn = findMuteButton();
      var mutedNow = readButtonMuted(muteBtn);
      if (mutedNow !== null && mutedNow !== lastMutedState) {
        lastMutedState = mutedNow;
        postCallEvent('mute_changed', { muted: mutedNow });
      }
    }

    syncSweepTimer();
  }

  function scheduleRecompute() {
    if (recomputePending) return;
    recomputePending = true;
    var schedule =
      typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function'
        ? window.requestAnimationFrame
        : function (cb) {
            return setTimeout(cb, 16);
          };
    schedule(function () {
      recomputePending = false;
      recomputeCallState();
    });
  }

  function attachIncomingObserver() {
    if (
      observerAttached ||
      typeof MutationObserver !== 'function' ||
      typeof document === 'undefined' ||
      !document.documentElement
    ) {
      return;
    }
    observerAttached = true;
    var observer = new MutationObserver(scheduleRecompute);
    observer.observe(document.documentElement, { childList: true, subtree: true });
    recomputeCallState();
  }

  function registerPc(pc) {
    if (!pc) return;
    activePcs.add(pc);
    if (typeof pc.addEventListener === 'function') {
      var checkPc = function () {
        if (!isPcLive(pc)) {
          activePcs.delete(pc);
        }
        recomputeCallState();
      };
      pc.addEventListener('connectionstatechange', checkPc);
      pc.addEventListener('iceconnectionstatechange', checkPc);
      pc.addEventListener('signalingstatechange', checkPc);
    }
    recomputeCallState();
  }

  if (typeof window.RTCPeerConnection === 'function') {
    var OrigRTCPeerConnection = window.RTCPeerConnection;
    if (OrigRTCPeerConnection.prototype && typeof OrigRTCPeerConnection.prototype.close === 'function') {
      var origPcClose = OrigRTCPeerConnection.prototype.close;
      OrigRTCPeerConnection.prototype.close = function () {
        try {
          return origPcClose.apply(this, arguments);
        } finally {
          activePcs.delete(this);
          recomputeCallState();
        }
      };
    }

    var WrappedRTCPeerConnection = function () {
      var pc = Reflect.construct(OrigRTCPeerConnection, arguments, OrigRTCPeerConnection);
      registerPc(pc);
      return pc;
    };
    WrappedRTCPeerConnection.prototype = OrigRTCPeerConnection.prototype;
    try {
      Object.setPrototypeOf(WrappedRTCPeerConnection, OrigRTCPeerConnection);
    } catch (_) {}

    var staticKeys = Object.getOwnPropertyNames(OrigRTCPeerConnection);
    for (var i = 0; i < staticKeys.length; i++) {
      var key = staticKeys[i];
      if (
        key === 'prototype' ||
        key === 'length' ||
        key === 'name' ||
        key === 'arguments' ||
        key === 'caller'
      ) {
        continue;
      }
      if (!(key in WrappedRTCPeerConnection)) {
        try {
          var desc = Object.getOwnPropertyDescriptor(OrigRTCPeerConnection, key);
          if (desc) {
            Object.defineProperty(WrappedRTCPeerConnection, key, desc);
          }
        } catch (_) {}
      }
    }
    window.RTCPeerConnection = WrappedRTCPeerConnection;
  }

  function endCallOnUnload() {
    stopSweepTimer();
    activePcs.clear();
    lastActiveCaller = '';
    lastMutedState = null;
    if (incomingRinging) {
      incomingRinging = false;
      lastIncomingTitle = '';
      lastIncomingSubtitle = '';
      postCallEvent('incoming_call_ended');
    }
    if (callActive) {
      callActive = false;
      postCallEvent('call_ended');
    }
  }

  window.addEventListener('pagehide', endCallOnUnload);
  window.addEventListener('beforeunload', endCallOnUnload);
  if (typeof document !== 'undefined' && typeof document.addEventListener === 'function') {
    document.addEventListener('DOMContentLoaded', attachIncomingObserver, { once: true });
  }
  attachIncomingObserver();

  function clickFirstVisible(selectors) {
    var btn = findVisibleButton(selectors);
    if (!btn) return false;
    btn.click();
    return true;
  }

  window.__gvoiceWvEndActiveCall = function () {
    return clickFirstVisible([
      'button[gv-test-id="in-call-end-call"]',
      'gv-in-call button[aria-label*="Hang up" i]',
      'gv-in-call button[aria-label*="Leave call" i]',
      'gv-in-call button[aria-label*="End call" i]',
      'gv-call-sidebar button[aria-label*="Hang up" i]',
      'gv-call-sidebar button[aria-label*="Leave call" i]',
      'gv-call-sidebar button[aria-label*="End call" i]',
    ]);
  };

  window.__gvoiceWvAnswerIncomingCall = function () {
    return clickFirstVisible([
      'button[gv-test-id="in-call-pickup-call"]',
      'gv-call-response button[aria-label*="Answer call" i]',
      'gv-incoming-call button[gv-call-chip]:not([aria-label*="Decline" i])',
    ]);
  };

  window.__gvoiceWvDeclineIncomingCall = function () {
    return clickFirstVisible([
      'gv-call-response button[gv-test-id="in-call-end-call"]',
      'gv-incoming-call button[aria-label*="Decline" i]',
      'button[aria-label*="Decline" i]',
    ]);
  };

  window.__gvoiceWvSetMuted = function (desiredMuted) {
    var btn = findMuteButton();
    if (!btn) return false;
    var currentlyMuted = readButtonMuted(btn);
    if (currentlyMuted === null || currentlyMuted !== !!desiredMuted) {
      btn.click();
      scheduleRecompute();
    }
    return true;
  };

  window.__gvoiceWvToggleMute = function () {
    var btn = findMuteButton();
    if (!btn) return false;
    btn.click();
    scheduleRecompute();
    return true;
  };
})();
