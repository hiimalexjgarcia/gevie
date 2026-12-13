/*
 * Origin-scoped blob: download helper injected only onto the configured voice web origin.
 * Retains short-lived Blob references past immediate URL.revokeObjectURL calls,
 * captures <a download href="blob:..."> filenames, and streams Blob bytes in
 * Binder-safe base64 chunks over window.GVoiceDownloadBridge.
 */
(function () {
  if (window.__gvoiceWvBlobDownloadInit) return;
  window.__gvoiceWvBlobDownloadInit = true;

  var CHUNK_BYTES = 180 * 1024;
  var MAX_BYTES = 25 * 1024 * 1024;
  var MAX_CACHED_BLOBS = 20;
  var MAX_TRACKED_URLS = 30;
  var DEDUPE_WINDOW_MS = 5000;
  var REVOKE_GRACE_MS = 15000;

  var blobCache = new Map();
  var downloadNameByUrl = new Map();
  var lastExportedAt = new Map();
  var pendingSandboxBlobs = [];
  var transferSeq = 0;

  function setBoundedMap(map, key, value, maxSize) {
    if (map.has(key)) {
      map.delete(key);
    }
    map.set(key, value);
    while (map.size > maxSize) {
      var oldest = map.keys().next().value;
      if (oldest === undefined) break;
      map.delete(oldest);
    }
  }

  function postDownloadBridge(payloadObj) {
    var bridge = window.GVoiceDownloadBridge;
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

  if (typeof URL === 'function' && typeof URL.createObjectURL === 'function') {
    var origCreateObjectURL = URL.createObjectURL.bind(URL);
    URL.createObjectURL = function (obj) {
      var createdUrl = origCreateObjectURL(obj);
      if (
        createdUrl &&
        typeof Blob === 'function' &&
        obj instanceof Blob &&
        typeof obj.size === 'number' &&
        obj.size <= MAX_BYTES
      ) {
        setBoundedMap(blobCache, createdUrl, obj, MAX_CACHED_BLOBS);
      }
      return createdUrl;
    };
  }

  if (typeof URL === 'function' && typeof URL.revokeObjectURL === 'function') {
    var origRevokeObjectURL = URL.revokeObjectURL.bind(URL);
    URL.revokeObjectURL = function (url) {
      origRevokeObjectURL(url);
      if (typeof url === 'string' && blobCache.has(url)) {
        setTimeout(function () {
          blobCache.delete(url);
        }, REVOKE_GRACE_MS);
      }
    };
  }

  function obtainBlob(blobUrl) {
    var cached = blobCache.get(blobUrl);
    if (cached) {
      return Promise.resolve(cached);
    }
    if (typeof fetch !== 'function') {
      return Promise.reject(new Error('fetch unavailable'));
    }
    return fetch(blobUrl).then(function (resp) {
      if (!resp || !resp.ok) {
        throw new Error('blob fetch failed');
      }
      return resp.blob();
    });
  }

  function streamBlobToNative(blob, fileName, mimeType) {
    var transferId = 'dl-' + (++transferSeq);
    if (!blob || typeof blob.size !== 'number') {
      postDownloadBridge({
        type: 'abort',
        transferId: transferId,
        reason: 'read_error',
      });
      return;
    }
    if (blob.size > MAX_BYTES) {
      postDownloadBridge({
        type: 'abort',
        transferId: transferId,
        reason: 'too_large',
      });
      return;
    }

    var started = postDownloadBridge({
      type: 'start',
      transferId: transferId,
      fileName: fileName,
      mimeType: mimeType,
      totalBytes: blob.size,
    });
    if (!started) return;

    var offset = 0;
    var chunkIndex = 0;

    function failRead() {
      postDownloadBridge({
        type: 'abort',
        transferId: transferId,
        reason: 'read_error',
      });
    }

    function sendNextChunk() {
      if (offset >= blob.size) {
        postDownloadBridge({
          type: 'finish',
          transferId: transferId,
        });
        return;
      }

      var end = Math.min(offset + CHUNK_BYTES, blob.size);
      var slice = blob.slice(offset, end);
      var reader = new FileReader();
      reader.onload = function () {
        var result = reader.result;
        if (typeof result !== 'string') {
          failRead();
          return;
        }
        var commaIdx = result.indexOf(',');
        if (commaIdx < 0) {
          failRead();
          return;
        }
        var base64 = result.substring(commaIdx + 1);
        var sent = postDownloadBridge({
          type: 'chunk',
          transferId: transferId,
          index: chunkIndex,
          dataBase64: base64,
        });
        if (!sent) {
          failRead();
          return;
        }
        chunkIndex += 1;
        offset = end;
        sendNextChunk();
      };
      reader.onerror = failRead;
      reader.readAsDataURL(slice);
    }

    sendNextChunk();
  }

  function popPendingSandboxBlob() {
    var now = Date.now();
    while (pendingSandboxBlobs.length > 0) {
      var entry = pendingSandboxBlobs.shift();
      if (entry && now - entry.ts <= REVOKE_GRACE_MS) {
        return entry;
      }
    }
    return null;
  }

  function recordSandboxPayload(data) {
    if (!data || typeof data !== 'object') return;
    if (
      typeof data.code !== 'string' ||
      !Array.isArray(data.paramNames) ||
      !Array.isArray(data.values)
    ) {
      return;
    }
    var blobIdx = data.paramNames.indexOf('blob');
    if (blobIdx < 0 || blobIdx >= data.values.length) return;
    var blob = data.values[blobIdx];
    if (typeof Blob !== 'function' || !(blob instanceof Blob)) return;

    var nameIdx = data.paramNames.indexOf('filename');
    var fileName =
      nameIdx >= 0 && nameIdx < data.values.length && typeof data.values[nameIdx] === 'string'
        ? data.values[nameIdx]
        : '';

    var now = Date.now();
    while (pendingSandboxBlobs.length > 0 && now - pendingSandboxBlobs[0].ts > REVOKE_GRACE_MS) {
      pendingSandboxBlobs.shift();
    }
    while (pendingSandboxBlobs.length >= 10) {
      pendingSandboxBlobs.shift();
    }
    pendingSandboxBlobs.push({
      blob: blob,
      fileName: fileName,
      ts: now,
    });
  }

  if (typeof MessagePort === 'function' && MessagePort.prototype) {
    var origPortPostMessage = MessagePort.prototype.postMessage;
    if (typeof origPortPostMessage === 'function') {
      MessagePort.prototype.postMessage = function () {
        try {
          if (arguments.length > 0) {
            recordSandboxPayload(arguments[0]);
          }
        } catch (_) {}
        return origPortPostMessage.apply(this, arguments);
      };
    }
  }

  function exportBlob(blobUrl, suggestedName, mimeType) {
    if (typeof blobUrl !== 'string' || blobUrl.indexOf('blob:') !== 0) return;

    var now = Date.now();
    var prevTs = lastExportedAt.get(blobUrl);
    if (prevTs && now - prevTs < DEDUPE_WINDOW_MS) {
      return;
    }
    setBoundedMap(lastExportedAt, blobUrl, now, MAX_TRACKED_URLS);

    var bridge = window.GVoiceDownloadBridge;
    if (!bridge || typeof bridge.postMessage !== 'function') return;

    if (blobUrl.indexOf('blob:null/') === 0) {
      var sandboxEntry = popPendingSandboxBlob();
      if (sandboxEntry && sandboxEntry.blob) {
        var sandboxName =
          sandboxEntry.fileName || suggestedName || downloadNameByUrl.get(blobUrl) || '';
        var sandboxMime = sandboxEntry.blob.type || mimeType || 'application/octet-stream';
        streamBlobToNative(sandboxEntry.blob, sandboxName, sandboxMime);
      } else {
        postDownloadBridge({
          type: 'abort',
          transferId: 'dl-' + (++transferSeq),
          reason: 'read_error',
        });
      }
      return;
    }

    var fileName = downloadNameByUrl.get(blobUrl) || suggestedName || '';
    obtainBlob(blobUrl)
      .then(function (blob) {
        var resolvedMime = (blob && blob.type) || mimeType || 'application/octet-stream';
        streamBlobToNative(blob, fileName, resolvedMime);
      })
      .catch(function () {
        var transferId = 'dl-' + (++transferSeq);
        postDownloadBridge({
          type: 'abort',
          transferId: transferId,
          reason: 'read_error',
        });
      });
  }

  window.__gvoiceWvExportBlob = exportBlob;

  function msSaveOrOpenBlobHandler(blob, defaultName) {
    if (typeof Blob !== 'function' || !(blob instanceof Blob)) {
      return false;
    }
    var bridge = window.GVoiceDownloadBridge;
    if (!bridge || typeof bridge.postMessage !== 'function') {
      return false;
    }
    var fileName = typeof defaultName === 'string' ? defaultName : '';
    var resolvedMime = blob.type || 'application/octet-stream';
    streamBlobToNative(blob, fileName, resolvedMime);
    return true;
  }

  if (typeof navigator !== 'undefined' && navigator) {
    try {
      Object.defineProperty(navigator, 'msSaveOrOpenBlob', {
        value: msSaveOrOpenBlobHandler,
        writable: true,
        configurable: true,
      });
    } catch (_) {
      try {
        navigator.msSaveOrOpenBlob = msSaveOrOpenBlobHandler;
      } catch (__) {}
    }
  }

  function recordAnchorDownload(anchor) {
    if (!anchor || typeof anchor.hasAttribute !== 'function') return;
    if (!anchor.hasAttribute('download')) return;
    var href = anchor.href || anchor.getAttribute('href') || '';
    if (typeof href !== 'string' || href.indexOf('blob:') !== 0) return;

    var anchorName = anchor.download || anchor.getAttribute('download') || '';
    if (anchorName || !downloadNameByUrl.has(href)) {
      setBoundedMap(downloadNameByUrl, href, anchorName, MAX_TRACKED_URLS);
    }
    setTimeout(function () {
      exportBlob(href, anchorName, '');
    }, 400);
  }

  if (typeof HTMLAnchorElement === 'function' && HTMLAnchorElement.prototype) {
    var origAnchorClick = HTMLAnchorElement.prototype.click;
    if (typeof origAnchorClick === 'function') {
      HTMLAnchorElement.prototype.click = function () {
        recordAnchorDownload(this);
        return origAnchorClick.apply(this, arguments);
      };
    }
  }

  document.addEventListener(
    'click',
    function (event) {
      var target = event.target;
      var anchor =
        target && typeof target.closest === 'function'
          ? target.closest('a[download][href^="blob:"]')
          : null;
      if (anchor) {
        recordAnchorDownload(anchor);
      }
    },
    true
  );
})();
