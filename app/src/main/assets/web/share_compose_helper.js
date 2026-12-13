/*
 * Origin-scoped share-compose helper injected only onto the configured voice web origin.
 * Stages inbound shared text or images and applies them as soon as a web message
 * composer (<textarea> / <input type="file">) mounts in the DOM.
 */
(function () {
  if (window.__gvoiceWvShareComposeInit) return;
  window.__gvoiceWvShareComposeInit = true;

  var pendingText = '';
  var pendingFiles = null;
  var expiryTimer = null;
  var observerAttached = false;

  function scheduleClear() {
    if (expiryTimer !== null) clearTimeout(expiryTimer);
    expiryTimer = setTimeout(function () {
      pendingText = '';
      pendingFiles = null;
      expiryTimer = null;
    }, 30000);
  }

  function isVisible(el) {
    if (!el || el.disabled) return false;
    return el.offsetParent !== null || (el.getClientRects && el.getClientRects().length > 0);
  }

  function findComposerTextarea() {
    var selectors = [
      'gv-message-entry textarea',
      'textarea[gv-test-id*="message" i]',
      'textarea[aria-label*="message" i]',
      'textarea[placeholder*="message" i]',
    ];
    for (var i = 0; i < selectors.length; i++) {
      var list = document.querySelectorAll(selectors[i]);
      for (var j = 0; j < list.length; j++) {
        if (isVisible(list[j])) return list[j];
      }
    }
    return null;
  }

  function findFileInput() {
    var inputs = document.querySelectorAll('gv-message-entry input[type="file"], gv-conversation input[type="file"], input[type="file"]');
    for (var i = 0; i < inputs.length; i++) {
      if (!inputs[i].disabled) return inputs[i];
    }
    return null;
  }

  function decodeBase64ToFile(item) {
    try {
      var bin = atob(item.base64Data);
      var bytes = new Uint8Array(bin.length);
      for (var i = 0; i < bin.length; i++) {
        bytes[i] = bin.charCodeAt(i);
      }
      return new File([bytes], item.name || 'shared.jpg', {
        type: item.mimeType || 'image/jpeg',
      });
    } catch (_) {
      return null;
    }
  }

  function tryApplyPending() {
    if (pendingText) {
      var textarea = findComposerTextarea();
      if (textarea) {
        try {
          var desc =
            typeof HTMLTextAreaElement !== 'undefined' &&
            Object.getOwnPropertyDescriptor(HTMLTextAreaElement.prototype, 'value');
          if (desc && typeof desc.set === 'function') {
            desc.set.call(textarea, pendingText);
          } else {
            textarea.value = pendingText;
          }
          textarea.dispatchEvent(new Event('input', { bubbles: true }));
          textarea.dispatchEvent(new Event('change', { bubbles: true }));
          pendingText = '';
        } catch (_) {}
      }
    }

    if (pendingFiles && pendingFiles.length > 0 && typeof DataTransfer === 'function') {
      var input = findFileInput();
      if (input) {
        try {
          var dt = new DataTransfer();
          for (var i = 0; i < pendingFiles.length; i++) {
            var fileObj = decodeBase64ToFile(pendingFiles[i]);
            if (fileObj) dt.items.add(fileObj);
          }
          if (dt.files.length > 0) {
            input.files = dt.files;
            input.dispatchEvent(new Event('change', { bubbles: true }));
            pendingFiles = null;
          }
        } catch (_) {}
      }
    }
  }

  function attachObserver() {
    if (
      observerAttached ||
      typeof MutationObserver !== 'function' ||
      typeof document === 'undefined' ||
      !document.documentElement
    ) {
      return;
    }
    observerAttached = true;
    var observer = new MutationObserver(function () {
      if (pendingText || pendingFiles) {
        tryApplyPending();
      }
    });
    observer.observe(document.documentElement, { childList: true, subtree: true });
  }

  window.__gvoiceWvPrefillCompose = function (text) {
    if (typeof text !== 'string' || !text.trim()) return false;
    pendingText = text.trim();
    scheduleClear();
    attachObserver();
    tryApplyPending();
    return true;
  };

  window.__gvoiceWvAttachSharedFiles = function (filesJson) {
    if (typeof filesJson !== 'string' || !filesJson) return false;
    try {
      var parsed = JSON.parse(filesJson);
      if (!Array.isArray(parsed) || parsed.length === 0) return false;
      pendingFiles = parsed;
      scheduleClear();
      attachObserver();
      tryApplyPending();
      return true;
    } catch (_) {
      return false;
    }
  };
})();
