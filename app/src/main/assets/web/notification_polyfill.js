/*
 * Origin-scoped Notification and navigator.permissions polyfill bridged over
 * window.GVoiceNativeBridge, plus a context-scoped hook on ClientFlags so
 * web notifications (genDepth > 0), incoming-call notification
 * bootstrap (!document.querySelector('gv-global-styles')), call sidebar mounting
 * (computedDepth > 0), and WebRTC VoIP capability/registration (isRxjsVoipCheck())
 * are not blocked by "mobileclient" while synchronous mobile UI layout checks
 * (constructors and .configure calls) keep it.
 */
(function () {
  var NativeError = Error;
  var nativeCaptureStackTrace =
    typeof NativeError.captureStackTrace === 'function'
      ? NativeError.captureStackTrace.bind(NativeError)
      : null;

  function normalizePerm(raw) {
    if (raw === 'granted' || raw === 'denied') return raw;
    return 'default';
  }

  function normalizeMicPerm(raw) {
    if (raw === 'granted' || raw === 'denied') return raw;
    return 'prompt';
  }

  function toPermissionsApiState(perm) {
    if (perm === 'granted') return 'granted';
    if (perm === 'denied') return 'denied';
    return 'prompt';
  }

  function createSimpleEvent(type) {
    if (typeof Event === 'function') {
      return new Event(type);
    }
    var ev = document.createEvent('Event');
    ev.initEvent(type, false, false);
    return ev;
  }

  if (window.__gvoiceWvNotifPolyfillInit) {
    if (
      window.__gvoiceWvNotifPerm &&
      typeof window.__gvoiceWvSetNotificationPermission === 'function'
    ) {
      window.__gvoiceWvSetNotificationPermission(window.__gvoiceWvNotifPerm);
    }
    if (
      window.__gvoiceWvMicPerm &&
      typeof window.__gvoiceWvSetMicrophonePermission === 'function'
    ) {
      window.__gvoiceWvSetMicrophonePermission(window.__gvoiceWvMicPerm);
    }
    if (
      typeof window.__gvoiceWvAppForeground === 'boolean' &&
      typeof window.__gvoiceWvSetAppForeground === 'function'
    ) {
      window.__gvoiceWvSetAppForeground(window.__gvoiceWvAppForeground);
    }
    return;
  }
  window.__gvoiceWvNotifPolyfillInit = true;

  var currentPerm = normalizePerm(window.__gvoiceWvNotifPerm);
  var currentMicPerm = normalizeMicPerm(window.__gvoiceWvMicPerm);
  var nativeForeground = window.__gvoiceWvAppForeground !== false;
  var seq = window.__gvoiceWvNotifSeq || 0;
  var reqSeq = window.__gvoiceWvReqSeq || 0;
  var activeMap = window.__gvoiceWvActiveNotifMap || {};
  var activeOrder = window.__gvoiceWvActiveNotifOrder || [];
  var pendingRequests = window.__gvoiceWvPendingPermRequests || {};
  var permStatusEntries = [];
  var micPermStatusEntries = [];

  // Persist mutable state across forced polyfill re-installs (SPA/page-finish reapply)
  // so tapping a notification can still dispatch to the original JS Notification handler.
  window.__gvoiceWvNotifSeq = seq;
  window.__gvoiceWvReqSeq = reqSeq;
  window.__gvoiceWvActiveNotifMap = activeMap;
  window.__gvoiceWvActiveNotifOrder = activeOrder;
  window.__gvoiceWvPendingPermRequests = pendingRequests;

  function postToBridge(payloadObj) {
    var bridge = window.GVoiceNativeBridge;
    if (!bridge || typeof bridge.postMessage !== 'function') {
      return false;
    }
    try {
      bridge.postMessage(JSON.stringify(payloadObj));
      return true;
    } catch (_) {
      return false;
    }
  }

  function dispatchStatusEntries(entries, nextApiState) {
    for (var i = 0; i < entries.length; i++) {
      var entry = entries[i];
      if (entry.lastState !== nextApiState) {
        entry.lastState = nextApiState;
        entry.status.dispatchEvent(createSimpleEvent('change'));
      }
    }
  }

  function resolvePendingRequest(reqId, perm) {
    var pending = pendingRequests[reqId];
    if (!pending) return;
    delete pendingRequests[reqId];
    if (pending.timer) {
      clearTimeout(pending.timer);
    }
    var normalized = normalizePerm(perm);
    if (typeof pending.callback === 'function') {
      try {
        pending.callback(normalized);
      } catch (_) {}
    }
    try {
      pending.resolve(normalized);
    } catch (_) {}
  }

  window.__gvoiceWvSetNotificationPermission = function (perm) {
    var normalized = normalizePerm(perm);
    window.__gvoiceWvNotifPerm = normalized;
    if (normalized !== currentPerm) {
      currentPerm = normalized;
      dispatchStatusEntries(permStatusEntries, toPermissionsApiState(currentPerm));
    }
  };

  window.__gvoiceWvSetMicrophonePermission = function (state) {
    var normalized = normalizeMicPerm(state);
    window.__gvoiceWvMicPerm = normalized;
    if (normalized !== currentMicPerm) {
      currentMicPerm = normalized;
      dispatchStatusEntries(micPermStatusEntries, currentMicPerm);
    }
  };

  window.__gvoiceWvSetAppForeground = function (isForeground) {
    var next = !!isForeground;
    window.__gvoiceWvAppForeground = next;
    if (next !== nativeForeground) {
      nativeForeground = next;
      try {
        window.dispatchEvent(createSimpleEvent(next ? 'focus' : 'blur'));
      } catch (_) {}
    }
  };

  try {
    Object.defineProperty(document, 'hasFocus', {
      value: function () {
        return nativeForeground && !document.hidden;
      },
      writable: true,
      configurable: true,
    });
  } catch (_) {
    try {
      document.hasFocus = function () {
        return nativeForeground && !document.hidden;
      };
    } catch (__) {}
  }

  try {
    document.addEventListener('visibilitychange', function () {
      try {
        if (document.hidden) {
          window.dispatchEvent(createSimpleEvent('blur'));
        } else if (nativeForeground) {
          window.dispatchEvent(createSimpleEvent('focus'));
        }
      } catch (_) {}
    });
  } catch (_) {}

  window.__gvoiceWvResolvePermissionRequest = function (reqId, perm) {
    window.__gvoiceWvSetNotificationPermission(perm);
    resolvePendingRequest(reqId, perm);
  };

  window.__gvoiceWvDispatchNotificationClick = function (notifKey) {
    var instance = notifKey ? activeMap[notifKey] : null;
    if (!instance) return false;
    delete activeMap[notifKey];
    try {
      if (typeof window.focus === 'function') {
        window.focus();
      }
    } catch (_) {}
    try {
      instance.dispatchEvent(createSimpleEvent('click'));
      return true;
    } catch (_) {
      return false;
    }
  };

  window.__gvoiceWvCloseNotification = function (notifKey) {
    var instance = notifKey ? activeMap[notifKey] : null;
    if (!instance) return false;
    delete activeMap[notifKey];
    try {
      instance.dispatchEvent(createSimpleEvent('close'));
      return true;
    } catch (_) {
      return false;
    }
  };

  function stripBidiChars(s) {
    return String(s || '').replace(/[\u200E\u200F\u202A-\u202E\u2066-\u2069]/g, '');
  }

  function normalizeContactText(s) {
    var cleaned = stripBidiChars(s).trim().replace(/\s+/g, ' ');
    var lower = cleaned.toLowerCase();
    var prefixes = [
      'new text message from ',
      'message from ',
      'voicemail from ',
      'call from ',
      'missed call from ',
    ];
    for (var i = 0; i < prefixes.length; i++) {
      if (lower.indexOf(prefixes[i]) === 0) {
        cleaned = cleaned.substring(prefixes[i].length).trim();
        break;
      }
    }
    return cleaned.replace(/:+$/, '').trim().toLowerCase();
  }

  function digitsOnly(s) {
    return String(s || '').replace(/\D+/g, '');
  }

  function lastTenDigits(s) {
    var d = digitsOnly(s);
    if (d.length < 7) return '';
    return d.length > 10 ? d.substring(d.length - 10) : d;
  }

  function normalizeCandidateAvatarUrl(raw) {
    var trimmed = String(raw || '').trim();
    if (!trimmed) return '';
    var withScheme = trimmed.indexOf('//') === 0 ? 'https:' + trimmed : trimmed;
    if (withScheme.length > 2048) return '';
    if (!/^https:\/\//i.test(withScheme)) return '';
    try {
      var parsed = new URL(withScheme);
      if (parsed.protocol !== 'https:' || parsed.username || parsed.password) return '';
      var host = String(parsed.hostname || '').toLowerCase();
      var allowedHost =
        host.slice(-22) === '.googleusercontent.com' ||
        host.slice(-10) === '.ggpht.com' ||
        host === 'contacts.google.com';
      if (!allowedHost) return '';
      var pathAndQuery = (parsed.pathname + parsed.search).toLowerCase();
      var rejected = [
        'default-user',
        'silhouette',
        'no_photo',
        'avatar_anonymous',
        'voice_logo',
        '/images/branding/',
      ];
      for (var i = 0; i < rejected.length; i++) {
        if (pathAndQuery.indexOf(rejected[i]) >= 0) return '';
      }
      return withScheme;
    } catch (_) {
      return '';
    }
  }

  function extractValidImgUrl(container) {
    if (!container || typeof container.querySelectorAll !== 'function') return '';
    var imgs = container.querySelectorAll('gv-avatar img, img');
    for (var i = 0; i < imgs.length; i++) {
      var candidate = normalizeCandidateAvatarUrl(imgs[i].currentSrc || imgs[i].src || '');
      if (candidate) return candidate;
    }
    return '';
  }

  function findAvatarUrlForSender(rawTitle, fallbackIcon) {
    var cleanTitle = normalizeContactText(rawTitle);
    var phoneTail = lastTenDigits(rawTitle);
    try {
      var rows = document.querySelectorAll('gv-thread-item');
      for (var i = 0; i < rows.length; i++) {
        var row = rows[i];
        var rowText = normalizeContactText(row.textContent || '');
        var rowDigits = digitsOnly(rowText);
        var matched =
          (cleanTitle.length >= 2 && rowText.indexOf(cleanTitle) >= 0) ||
          (phoneTail && rowDigits.indexOf(phoneTail) >= 0);
        if (matched) {
          var rowUrl = extractValidImgUrl(row);
          if (rowUrl) return rowUrl;
        }
      }
      var detailPanes = document.querySelectorAll('gv-thread-details, gv-conversation-header');
      for (var j = 0; j < detailPanes.length; j++) {
        var pane = detailPanes[j];
        var paneText = normalizeContactText(pane.textContent || '');
        var paneDigits = digitsOnly(paneText);
        var paneMatch =
          (cleanTitle.length >= 2 && paneText.indexOf(cleanTitle) >= 0) ||
          (phoneTail && paneDigits.indexOf(phoneTail) >= 0);
        if (paneMatch) {
          var paneUrl = extractValidImgUrl(pane);
          if (paneUrl) return paneUrl;
        }
      }
    } catch (_) {}
    return normalizeCandidateAvatarUrl(fallbackIcon);
  }

  function isConversationUrl(u) {
    return /\/messages\b/i.test(u) && /[?&]itemId=[^&#]+/i.test(u);
  }

  function addUnique(list, value) {
    if (!value) return;
    for (var i = 0; i < list.length; i++) {
      if (list[i] === value) return;
    }
    list.push(value);
  }

  window.__gvoiceWvResolveNotificationUrl = function (requestId, notifKey) {
    if (!requestId) return false;
    var instance = notifKey ? activeMap[notifKey] : null;
    if (!instance) {
      postToBridge({
        type: 'resolved_url',
        requestId: String(requestId),
        url: '',
      });
      return false;
    }
    delete activeMap[notifKey];
    var beforeUrl = window.location.href || '';
    var normTitle = normalizeContactText(instance.title || '');
    var phoneTail = lastTenDigits(instance.title || '');
    instance.__gvwvSuppressBridgeClose = true;
    try {
      instance.dispatchEvent(createSimpleEvent('click'));
    } catch (_) {}

    var startedAt = Date.now();
    var finished = false;
    var pollTimer = null;

    function finish(url) {
      if (finished) return;
      finished = true;
      if (pollTimer !== null) {
        clearInterval(pollTimer);
        pollTimer = null;
      }
      postToBridge({
        type: 'resolved_url',
        requestId: String(requestId),
        url: url || '',
      });
    }

    pollTimer = setInterval(function () {
      var current = window.location.href || '';
      if (current !== beforeUrl && isConversationUrl(current)) {
        finish(current);
        return;
      }
      var elapsed = Date.now() - startedAt;
      if (elapsed >= 450 && current === beforeUrl && isConversationUrl(current)) {
        try {
          var pane = document.querySelector('gv-thread-details, gv-conversation-header, [role="main"]');
          if (pane) {
            var paneText = normalizeContactText(pane.textContent || '');
            var paneDigits = digitsOnly(paneText);
            if (
              (normTitle.length >= 2 && paneText.indexOf(normTitle) >= 0) ||
              (phoneTail && paneDigits.indexOf(phoneTail) >= 0)
            ) {
              finish(current);
              return;
            }
          }
        } catch (_) {}
      }
      if (elapsed >= 1200) {
        finish('');
      }
    }, 30);

    return true;
  };

  var openConvCleanup = null;

  window.__gvoiceWvOpenConversation = function (title, rawTitle, phoneNumber, snippet) {
    if (openConvCleanup) {
      openConvCleanup();
      openConvCleanup = null;
    }
    if (/[?&]itemId=[^&#]+/i.test(window.location.search || '')) {
      return true;
    }

    var nameCandidates = [];
    var normRaw = normalizeContactText(rawTitle);
    var normTitle = normalizeContactText(title);
    if (normRaw.length >= 2) addUnique(nameCandidates, normRaw);
    if (normTitle.length >= 2) addUnique(nameCandidates, normTitle);

    var phoneCandidates = [];
    addUnique(phoneCandidates, lastTenDigits(phoneNumber));
    addUnique(phoneCandidates, lastTenDigits(rawTitle));
    addUnique(phoneCandidates, lastTenDigits(title));

    var shortCodeCandidates = [];
    var titlePair = [rawTitle, title];
    for (var t = 0; t < titlePair.length; t++) {
      var stripped = stripBidiChars(titlePair[t]).trim();
      if (stripped && !/[a-z]/i.test(stripped)) {
        var scDigits = digitsOnly(stripped);
        if (scDigits.length >= 4 && scDigits.length <= 6) {
          addUnique(shortCodeCandidates, scDigits);
        }
      }
    }

    var normSnippet = normalizeContactText(snippet).substring(0, 40).trim();
    var hasSnippet = normSnippet.length >= 2;
    var clicks = 0;
    var lastClickAt = 0;
    var startedAt = Date.now();
    var observer = null;
    var timer = null;

    function stopWatcher() {
      if (observer) {
        try { observer.disconnect(); } catch (_) {}
        observer = null;
      }
      if (timer !== null) {
        clearInterval(timer);
        timer = null;
      }
      if (openConvCleanup === stopWatcher) {
        openConvCleanup = null;
      }
    }
    openConvCleanup = stopWatcher;

    function attemptOpen() {
      if (/[?&]itemId=[^&#]+/i.test(window.location.search || '')) {
        stopWatcher();
        return;
      }
      var now = Date.now();
      if (now - startedAt >= 8000 || clicks >= 3) {
        stopWatcher();
        return;
      }
      if (clicks > 0 && now - lastClickAt < 700) {
        return;
      }
      var rows = document.querySelectorAll('gv-thread-item');
      var bestRow = null;
      var bestScore = 0;
      for (var i = 0; i < rows.length; i++) {
        var row = rows[i];
        var headerEl = row.querySelector('.participants, .name, [gv-test-id*="name" i], gv-annotation');
        var fullText = normalizeContactText(row.textContent || '');
        var headerText = headerEl ? normalizeContactText(headerEl.textContent || '') : fullText;
        var rowDigits = digitsOnly(fullText);
        var score = 0;

        for (var n = 0; n < nameCandidates.length; n++) {
          if (headerText.indexOf(nameCandidates[n]) >= 0) {
            score += 10;
            break;
          }
        }
        for (var p = 0; p < phoneCandidates.length; p++) {
          if (rowDigits.indexOf(phoneCandidates[p]) >= 0) {
            score += 10;
            break;
          }
        }
        for (var s = 0; s < shortCodeCandidates.length; s++) {
          var scRe = new RegExp('(?:^|\\D)' + shortCodeCandidates[s] + '(?:\\D|$)');
          if (scRe.test(headerText)) {
            score += 8;
            break;
          }
        }
        if (score >= 8) {
          if (hasSnippet && fullText.indexOf(normSnippet) >= 0) {
            score += 5;
          }
          if (row.querySelector('[aria-label*="unread" i], .unread') || (row.classList && row.classList.contains('unread'))) {
            score += 2;
          }
          if (score > bestScore) {
            bestScore = score;
            bestRow = row;
          }
        }
      }

      if (bestRow && bestScore >= 8) {
        var clickTarget =
          clicks >= 2
            ? bestRow
            : bestRow.querySelector('[gv-test-id="thread-item"], [role="listitem"], [role="button"], .container, a, button') || bestRow;
        clicks++;
        lastClickAt = now;
        try {
          clickTarget.click();
        } catch (_) {}
      }
    }

    if (typeof MutationObserver === 'function' && document.documentElement) {
      observer = new MutationObserver(attemptOpen);
      observer.observe(document.documentElement, { childList: true, subtree: true });
    }
    timer = setInterval(attemptOpen, 250);
    attemptOpen();
    return true;
  };

  window.__gvoiceWvMarkNotificationRead = function (notifKey) {
    return window.__gvoiceWvDispatchNotificationClick(notifKey);
  };

  var replyPollTimer = null;

  function findVisibleMessageComposer() {
    var selectors = [
      'gv-message-entry textarea',
      'textarea[gv-test-id*="message" i]',
      'textarea[aria-label*="message" i]',
      'textarea[placeholder*="message" i]',
      'gv-conversation textarea',
    ];
    for (var i = 0; i < selectors.length; i++) {
      var list = document.querySelectorAll(selectors[i]);
      for (var j = 0; j < list.length; j++) {
        var el = list[j];
        if (!el.disabled && (el.offsetParent !== null || (el.getClientRects && el.getClientRects().length > 0))) {
          return el;
        }
      }
    }
    return null;
  }

  function findVisibleSendButton() {
    var selectors = [
      'gv-message-entry button[aria-label*="Send" i]',
      'button[gv-test-id="send_message_button"]',
      'button[aria-label*="Send message" i]',
      'button[aria-label="Send"]',
    ];
    for (var i = 0; i < selectors.length; i++) {
      var list = document.querySelectorAll(selectors[i]);
      for (var j = 0; j < list.length; j++) {
        var btn = list[j];
        if (!btn.disabled && (btn.offsetParent !== null || (btn.getClientRects && btn.getClientRects().length > 0))) {
          return btn;
        }
      }
    }
    return null;
  }

  function setTextareaValueAndSend(textarea, text) {
    try {
      var desc =
        typeof HTMLTextAreaElement !== 'undefined' &&
        Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value');
      if (desc && typeof desc.set === 'function') {
        desc.set.call(textarea, text);
      } else {
        textarea.value = text;
      }
      textarea.dispatchEvent(new Event('input', { bubbles: true }));
      textarea.dispatchEvent(new Event('change', { bubbles: true }));
      setTimeout(function () {
        var sendBtn = findVisibleSendButton();
        if (sendBtn) {
          sendBtn.click();
        }
      }, 80);
      return true;
    } catch (_) {
      return false;
    }
  }

  window.__gvoiceWvReplyToNotification = function (notifKey, replyText) {
    if (typeof replyText !== 'string' || !replyText.trim()) return false;
    var cleanReply = replyText.trim();
    if (replyPollTimer !== null) {
      clearTimeout(replyPollTimer);
      replyPollTimer = null;
    }
    if (notifKey) {
      window.__gvoiceWvDispatchNotificationClick(notifKey);
    }
    var attempts = 0;
    function pollAndSend() {
      var composer = findVisibleMessageComposer();
      if (composer) {
        replyPollTimer = null;
        setTextareaValueAndSend(composer, cleanReply);
        return;
      }
      attempts++;
      if (attempts < 14) {
        replyPollTimer = setTimeout(pollAndSend, 200);
      } else {
        replyPollTimer = null;
      }
    }
    replyPollTimer = setTimeout(pollAndSend, 120);
    return true;
  };

  function setupBridgeIncomingListener() {
    var bridge = window.GVoiceNativeBridge;
    if (!bridge || typeof bridge.addEventListener !== 'function') return;
    bridge.addEventListener('message', function (event) {
      var raw = event && event.data;
      if (typeof raw !== 'string') return;
      try {
        var msg = JSON.parse(raw);
        if (!msg || typeof msg !== 'object') return;
        if (msg.type === 'permission') {
          window.__gvoiceWvResolvePermissionRequest(msg.requestId, msg.permission);
        } else if (msg.type === 'click') {
          window.__gvoiceWvDispatchNotificationClick(msg.notifKey);
        }
      } catch (_) {}
    });
  }
  setupBridgeIncomingListener();

  function createPermissionStatus(permName, getApiState, entries) {
    var listeners = [];
    var onchangeFn = null;
    var status = {
      get state() {
        return getApiState();
      },
      get name() {
        return permName;
      },
      get onchange() {
        return onchangeFn;
      },
      set onchange(fn) {
        onchangeFn = typeof fn === 'function' ? fn : null;
      },
      addEventListener: function (type, listener, options) {
        if (type !== 'change' || !listener) return;
        for (var i = 0; i < listeners.length; i++) {
          if (listeners[i].fn === listener) return;
        }
        var once = !!(options && typeof options === 'object' && options.once);
        listeners.push({ fn: listener, once: once });
      },
      removeEventListener: function (type, listener) {
        if (type !== 'change') return;
        for (var i = listeners.length - 1; i >= 0; i--) {
          if (listeners[i].fn === listener) {
            listeners.splice(i, 1);
          }
        }
      },
      dispatchEvent: function (event) {
        if (!event || event.type !== 'change') return true;
        if (typeof onchangeFn === 'function') {
          try {
            onchangeFn.call(status, event);
          } catch (_) {}
        }
        var snapshot = listeners.slice();
        for (var i = 0; i < snapshot.length; i++) {
          var item = snapshot[i];
          if (item.once) {
            status.removeEventListener('change', item.fn);
          }
          try {
            if (typeof item.fn === 'function') {
              item.fn.call(status, event);
            } else if (item.fn && typeof item.fn.handleEvent === 'function') {
              item.fn.handleEvent(event);
            }
          } catch (_) {}
        }
        return true;
      },
    };
    entries.push({
      status: status,
      lastState: getApiState(),
    });
    return status;
  }

  if (typeof navigator !== 'undefined' && navigator.permissions && typeof navigator.permissions.query === 'function') {
    var origPermQuery = navigator.permissions.query.bind(navigator.permissions);
    navigator.permissions.query = function (descriptor) {
      if (descriptor && descriptor.name === 'notifications') {
        return Promise.resolve(
          createPermissionStatus(
            'notifications',
            function () {
              return toPermissionsApiState(currentPerm);
            },
            permStatusEntries
          )
        );
      }
      if (descriptor && descriptor.name === 'microphone') {
        return Promise.resolve(
          createPermissionStatus(
            'microphone',
            function () {
              return currentMicPerm;
            },
            micPermStatusEntries
          )
        );
      }
      return origPermQuery(descriptor);
    };
  }

  function GVoiceNotification(title, options) {
    if (!(this instanceof GVoiceNotification)) {
      return new GVoiceNotification(title, options);
    }

    var self = this;
    var opts = options && typeof options === 'object' ? options : {};
    var notifKey = 'gv-n-' + (++seq);
    window.__gvoiceWvNotifSeq = seq;
    var resolvedTag =
      opts.tag != null && String(opts.tag).length > 0
        ? String(opts.tag)
        : 'gv:' + notifKey;
    var listenerMap = {};
    var handlerProps = {
      onclick: null,
      onclose: null,
      onerror: null,
      onshow: null,
    };

    self.title = title != null ? String(title) : '';
    self.body = opts.body != null ? String(opts.body) : '';
    self.icon = opts.icon != null ? String(opts.icon) : '';
    self.tag = resolvedTag;
    self.requireInteraction = !!opts.requireInteraction;
    self.silent = !!opts.silent;
    self.__gvwvSuppressBridgeClose = false;

    function defineHandlerProp(propName) {
      Object.defineProperty(self, propName, {
        get: function () {
          return handlerProps[propName];
        },
        set: function (fn) {
          handlerProps[propName] = typeof fn === 'function' ? fn : null;
        },
        enumerable: true,
        configurable: true,
      });
    }

    defineHandlerProp('onclick');
    defineHandlerProp('onclose');
    defineHandlerProp('onerror');
    defineHandlerProp('onshow');

    self.addEventListener = function (type, listener, options) {
      if (!type || !listener) return;
      var list = listenerMap[type];
      if (!list) {
        list = [];
        listenerMap[type] = list;
      }
      for (var i = 0; i < list.length; i++) {
        if (list[i].fn === listener) return;
      }
      var once = !!(options && typeof options === 'object' && options.once);
      list.push({ fn: listener, once: once });
    };

    self.removeEventListener = function (type, listener) {
      var list = type && listenerMap[type];
      if (!list) return;
      for (var i = list.length - 1; i >= 0; i--) {
        if (list[i].fn === listener) {
          list.splice(i, 1);
        }
      }
    };

    self.dispatchEvent = function (event) {
      if (!event || !event.type) return true;
      var type = event.type;
      var propHandler = handlerProps['on' + type];
      if (typeof propHandler === 'function') {
        try {
          propHandler.call(self, event);
        } catch (_) {}
      }
      var list = listenerMap[type];
      if (list && list.length) {
        var snapshot = list.slice();
        for (var i = 0; i < snapshot.length; i++) {
          var item = snapshot[i];
          if (item.once) {
            self.removeEventListener(type, item.fn);
          }
          try {
            if (typeof item.fn === 'function') {
              item.fn.call(self, event);
            } else if (item.fn && typeof item.fn.handleEvent === 'function') {
              item.fn.handleEvent(event);
            }
          } catch (_) {}
        }
      }
      return true;
    };

    self.close = function () {
      delete activeMap[notifKey];
      if (!self.__gvwvSuppressBridgeClose) {
        postToBridge({
          type: 'close',
          notifKey: notifKey,
          tag: resolvedTag,
        });
      }
      self.dispatchEvent(createSimpleEvent('close'));
    };

    activeMap[notifKey] = self;
    activeOrder.push(notifKey);
    while (activeOrder.length > 100) {
      var oldest = activeOrder.shift();
      if (oldest) delete activeMap[oldest];
    }

    postToBridge({
      type: 'show',
      notifKey: notifKey,
      title: self.title,
      body: self.body,
      tag: resolvedTag,
      requireInteraction: self.requireInteraction,
      iconUrl: findAvatarUrlForSender(self.title, self.icon) || '',
    });
  }

  Object.defineProperty(GVoiceNotification, 'permission', {
    get: function () {
      return currentPerm;
    },
    enumerable: true,
    configurable: true,
  });

  GVoiceNotification.requestPermission = function (callback) {
    if (currentPerm === 'granted') {
      if (typeof callback === 'function') {
        try {
          callback('granted');
        } catch (_) {}
      }
      return Promise.resolve('granted');
    }

    return new Promise(function (resolve) {
      var reqId = 'perm-' + (++reqSeq);
      var timer = setTimeout(function () {
        resolvePendingRequest(reqId, currentPerm);
      }, 60000);

      pendingRequests[reqId] = {
        resolve: resolve,
        callback: callback,
        timer: timer,
      };

      var sent = postToBridge({
        type: 'request_permission',
        requestId: reqId,
      });

      if (!sent) {
        resolvePendingRequest(reqId, currentPerm);
      }
    });
  };

  try {
    Object.defineProperty(window, 'Notification', {
      value: GVoiceNotification,
      writable: true,
      configurable: true,
    });
  } catch (_) {
    try {
      window.Notification = GVoiceNotification;
    } catch (__) {}
  }

  if (typeof globalThis !== 'undefined' && globalThis.Notification !== GVoiceNotification) {
    try {
      Object.defineProperty(globalThis, 'Notification', {
        value: GVoiceNotification,
        writable: true,
        configurable: true,
      });
    } catch (_) {
      try {
        globalThis.Notification = GVoiceNotification;
      } catch (__) {}
    }
  }

  var genDepth = 0;

  try {
    var genProto = Object.getPrototypeOf(Object.getPrototypeOf((function* () {})()));
    if (genProto && typeof genProto.next === 'function') {
      var origGenNext = genProto.next;
      genProto.next = function () {
        genDepth++;
        try {
          return origGenNext.apply(this, arguments);
        } finally {
          genDepth--;
        }
      };
    }
  } catch (_) {}

  var computedDepth = 0;

  try {
    var origObjectCreate = Object.create;
    if (typeof origObjectCreate === 'function') {
      Object.create = function (proto, propertiesObject) {
        if (
          proto &&
          typeof proto === 'object' &&
          proto.kind === 'computed' &&
          !proto.__gvwvComputedWrapped
        ) {
          try {
            Object.defineProperty(proto, '__gvwvComputedWrapped', {
              value: true,
              enumerable: false,
              configurable: true,
              writable: true,
            });
            var protoKeys = Object.keys(proto);
            for (var k = 0; k < protoKeys.length; k++) {
              var propName = protoKeys[k];
              var fn = proto[propName];
              if (typeof fn === 'function' && fn.length === 1) {
                (function (keyName, origFn) {
                  proto[keyName] = function () {
                    computedDepth++;
                    try {
                      return origFn.apply(this, arguments);
                    } finally {
                      computedDepth--;
                    }
                  };
                })(propName, fn);
              }
            }
            Object.create = origObjectCreate;
          } catch (_) {
            Object.create = origObjectCreate;
          }
        }
        return origObjectCreate.apply(this, arguments);
      };
    }
  } catch (_) {}

  function isRxjsVoipCheck() {
    var stack;
    try {
      if (nativeCaptureStackTrace) {
        var holder = {};
        nativeCaptureStackTrace(holder, isRxjsVoipCheck);
        stack = holder.stack;
      } else {
        stack = new NativeError().stack;
      }
    } catch (_) {
      return false;
    }
    if (typeof stack !== 'string') return false;
    var lines = stack.split('\n');
    var limit = Math.min(lines.length, 12);
    var nextIdx = -1;
    for (var i = 1; i < limit; i++) {
      if (/\.next\s*\(/.test(lines[i])) {
        nextIdx = i;
        break;
      }
    }
    if (nextIdx < 0) return false;
    for (var j = 1; j < nextIdx; j++) {
      if (/ZoneAwareError/.test(lines[j])) continue;
      if (/\bnew\s+/.test(lines[j]) || /\.configure\s*\(/.test(lines[j])) {
        return false;
      }
    }
    return true;
  }

  function isBeforeAppRender() {
    try {
      return !document.querySelector('gv-global-styles');
    } catch (_) {
      return false;
    }
  }

  function isUiLayoutCheck() {
    // Returns true if the caller is a constructor (`new`) or `.configure()` method.
    // These are synchronous GV UI layout checks that need to see 'mobileclient'.
    var stack;
    try {
      if (nativeCaptureStackTrace) {
        var holder = {};
        nativeCaptureStackTrace(holder, isUiLayoutCheck);
        stack = holder.stack;
      } else {
        stack = new NativeError().stack;
      }
    } catch (_) {
      return false;
    }
    if (typeof stack !== 'string') return false;
    var lines = stack.split('\n');
    var limit = Math.min(lines.length, 8);
    for (var i = 1; i < limit; i++) {
      if (/\bnew\s+/.test(lines[i]) || /\.configure\s*\(/.test(lines[i])) {
        return true;
      }
    }
    return false;
  }

  function patchClientFlagsArray(cf) {
    if (!Array.isArray(cf)) return;
    for (var i = 0; i < cf.length; i++) {
      var arr = cf[i];
      if (!Array.isArray(arr) || arr.indexOf('mobileclient') < 0) continue;
      if (arr.__gvwvPatched || Object.isFrozen(arr)) return;
      try {
        Object.defineProperty(arr, '__gvwvPatched', {
          value: true,
          enumerable: false,
          configurable: true,
          writable: true,
        });
        Object.defineProperty(arr, 'indexOf', {
          value: function (searchElement, fromIndex) {
            if (searchElement === 'mobileclient') {
              // Only expose 'mobileclient' to synchronous UI layout checks:
              // constructors (new Foo) and .configure() calls. Everything else
              // — notification dispatch, VoIP checks, generator continuations —
              // should NOT see mobileclient so GV uses web notifications & WebRTC.
              if (isUiLayoutCheck()) {
                return Array.prototype.indexOf.call(this, searchElement, fromIndex);
              }
              return -1;
            }
            return Array.prototype.indexOf.call(this, searchElement, fromIndex);
          },
          enumerable: false,
          configurable: true,
          writable: true,
        });
      } catch (_) {}
      return;
    }
  }

  function defineInterceptedProp(obj, prop, onValue) {
    if (!obj || (typeof obj !== 'object' && typeof obj !== 'function')) return;
    try {
      var desc = Object.getOwnPropertyDescriptor(obj, prop);
      if (desc && desc.get && desc.get.__gvwvWrapped) {
        onValue(obj[prop]);
        return;
      }
      if (desc && !desc.configurable) {
        onValue(obj[prop]);
        return;
      }
      var current = obj[prop];
      if (current !== undefined) {
        onValue(current);
      }
      var getter = function () {
        return current;
      };
      getter.__gvwvWrapped = true;
      Object.defineProperty(obj, prop, {
        configurable: true,
        enumerable: desc ? desc.enumerable : true,
        get: getter,
        set: function (nextVal) {
          current = nextVal;
          onValue(nextVal);
        },
      });
    } catch (_) {}
  }

  function wrapSoyProto(sp) {
    if (sp && typeof sp === 'object') {
      defineInterceptedProp(sp, 'ClientFlags', patchClientFlagsArray);
    }
  }

  function wrapGvObj(gv) {
    if (gv && typeof gv === 'object') {
      defineInterceptedProp(gv, 'soyProto', wrapSoyProto);
    }
  }

  defineInterceptedProp(window, '_gv', wrapGvObj);

  function patchClientFlagsIfPresent() {
    try {
      patchClientFlagsArray(
        window._gv && window._gv.soyProto && window._gv.soyProto.ClientFlags
      );
    } catch (_) {}
  }

  document.addEventListener('DOMContentLoaded', patchClientFlagsIfPresent, { once: true });
  window.addEventListener('load', patchClientFlagsIfPresent, { once: true });
  if (document.readyState === 'complete') {
    patchClientFlagsIfPresent();
  }
})();
