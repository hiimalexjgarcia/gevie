(function () {
  if (window.__gvoiceWvUiFixesInit) {
    if (
      window.__gvoiceWvDesiredTheme &&
      typeof window.__gvoiceWvApplyTheme === 'function'
    ) {
      window.__gvoiceWvApplyTheme(
        window.__gvoiceWvDesiredTheme.mode,
        window.__gvoiceWvDesiredTheme.dark
      );
    }
    if (
      typeof window.__gvoiceWvHighContrast === 'boolean' &&
      typeof window.__gvoiceWvSetHighContrast === 'function'
    ) {
      window.__gvoiceWvSetHighContrast(window.__gvoiceWvHighContrast);
    }
    return;
  }
  window.__gvoiceWvUiFixesInit = true;

  var lastNavPointerTs = 0;
  var lastKeyboardNavTs = 0;
  var redirectingFocus = false;

  function markNavPointer(event) {
    var target = event.target;
    if (target && target.closest && target.closest('gv-side-nav')) {
      lastNavPointerTs = Date.now();
    }
  }

  document.addEventListener('pointerdown', markNavPointer, true);
  document.addEventListener('touchstart', markNavPointer, true);

  document.addEventListener(
    'keydown',
    function (event) {
      var key = event.key;
      if (
        key === 'Tab' ||
        key === 'ArrowDown' ||
        key === 'ArrowUp' ||
        key === 'Home' ||
        key === 'End'
      ) {
        lastKeyboardNavTs = Date.now();
      }
    },
    true
  );

  document.addEventListener(
    'focusin',
    function (event) {
      if (redirectingFocus) return;

      var target = event.target;
      var item =
        target && target.closest
          ? target.closest('gv-side-nav .navListItem')
          : null;
      if (!item) return;

      var now = Date.now();
      if (now - lastNavPointerTs < 450) return;
      if (
        now - lastKeyboardNavTs < 450 ||
        item.classList.contains('cdk-keyboard-focused')
      ) {
        return;
      }

      if (
        item.classList.contains('active') ||
        item.classList.contains('mdc-list-item--activated') ||
        item.getAttribute('aria-selected') === 'true'
      ) {
        return;
      }

      var sideNav = item.closest('gv-side-nav');
      var activeItem =
        sideNav &&
        sideNav.querySelector(
          '.navListItem.active, .navListItem.mdc-list-item--activated, .navListItem[aria-selected="true"]'
        );

      if (activeItem && activeItem !== item) {
        redirectingFocus = true;
        try {
          activeItem.focus({ preventScroll: true });
        } finally {
          redirectingFocus = false;
        }
      }
    },
    true
  );

  /* --- Theme synchronization between native wrapper and voice web app --- */

  var initialDesired = window.__gvoiceWvDesiredTheme;
  var themeState = {
    mode: (initialDesired && initialDesired.mode) || 'system',
    dark: !!(initialDesired && initialDesired.dark),
  };

  var COLOR_SCHEME_RE = /\(\s*prefers-color-scheme\s*:\s*(dark|light)\s*\)/i;
  var colorSchemeMqlEntries = [];

  function computeSchemeMatches(scheme) {
    return scheme === 'dark' ? !!themeState.dark : !themeState.dark;
  }

  function createColorSchemeChangeEvent(media, matches) {
    if (typeof MediaQueryListEvent === 'function') {
      try {
        return new MediaQueryListEvent('change', {
          media: media,
          matches: matches,
        });
      } catch (_) {}
    }
    var ev;
    if (typeof Event === 'function') {
      ev = new Event('change');
    } else {
      ev = document.createEvent('Event');
      ev.initEvent('change', false, false);
    }
    try {
      Object.defineProperty(ev, 'matches', { value: matches });
      Object.defineProperty(ev, 'media', { value: media });
    } catch (_) {}
    return ev;
  }

  function createColorSchemeMql(query, scheme) {
    var listeners = [];
    var entry = {
      scheme: scheme,
      media: query,
      lastMatches: computeSchemeMatches(scheme),
      mql: null,
    };

    var onchangeFn = null;

    function addChangeListener(fn, options) {
      if (!fn) return;
      for (var i = 0; i < listeners.length; i++) {
        if (listeners[i].fn === fn) return;
      }
      var once = !!(options && typeof options === 'object' && options.once);
      listeners.push({ fn: fn, once: once });
    }

    function removeChangeListener(fn) {
      for (var i = listeners.length - 1; i >= 0; i--) {
        if (listeners[i].fn === fn) {
          listeners.splice(i, 1);
        }
      }
    }

    var mql = {
      get matches() {
        return computeSchemeMatches(scheme);
      },
      get media() {
        return query;
      },
      get onchange() {
        return onchangeFn;
      },
      set onchange(fn) {
        onchangeFn = typeof fn === 'function' ? fn : null;
      },
      addEventListener: function (type, listener, options) {
        if (type === 'change') {
          addChangeListener(listener, options);
        }
      },
      removeEventListener: function (type, listener) {
        if (type === 'change') {
          removeChangeListener(listener);
        }
      },
      addListener: function (listener) {
        addChangeListener(listener, null);
      },
      removeListener: function (listener) {
        removeChangeListener(listener);
      },
      dispatchEvent: function (event) {
        if (!event || event.type !== 'change') return true;
        if (typeof onchangeFn === 'function') {
          try {
            onchangeFn.call(mql, event);
          } catch (_) {}
        }
        var snapshot = listeners.slice();
        for (var i = 0; i < snapshot.length; i++) {
          var item = snapshot[i];
          if (item.once) {
            removeChangeListener(item.fn);
          }
          try {
            if (typeof item.fn === 'function') {
              item.fn.call(mql, event);
            } else if (item.fn && typeof item.fn.handleEvent === 'function') {
              item.fn.handleEvent(event);
            }
          } catch (_) {}
        }
        return true;
      },
    };

    entry.mql = mql;
    colorSchemeMqlEntries.push(entry);
    return mql;
  }

  var origMatchMedia =
    typeof window.matchMedia === 'function'
      ? window.matchMedia.bind(window)
      : null;

  if (origMatchMedia) {
    window.matchMedia = function (query) {
      var match =
        typeof query === 'string' ? COLOR_SCHEME_RE.exec(query) : null;
      if (match) {
        return createColorSchemeMql(query, match[1].toLowerCase());
      }
      return origMatchMedia(query);
    };
  }

  function notifyColorSchemeListeners() {
    for (var i = 0; i < colorSchemeMqlEntries.length; i++) {
      var entry = colorSchemeMqlEntries[i];
      var nextMatches = computeSchemeMatches(entry.scheme);
      if (nextMatches !== entry.lastMatches) {
        entry.lastMatches = nextMatches;
        entry.mql.dispatchEvent(
          createColorSchemeChangeEvent(entry.media, nextMatches)
        );
      }
    }
  }

  function toGvThemeValue(mode) {
    if (mode === 'dark') return 'dark';
    if (mode === 'light') return 'light';
    return 'device-default';
  }

  function syncLocalStorageTheme(mode) {
    var gvTheme = toGvThemeValue(mode);
    try {
      if (!window.localStorage) return;
      var prefixes = {};
      for (var i = 0; i < window.localStorage.length; i++) {
        var key = window.localStorage.key(i);
        var match = key && /^(gv::[^:]+::)/.exec(key);
        if (match) {
          prefixes[match[1]] = true;
        }
      }
      var prefixList = Object.keys(prefixes);
      for (var j = 0; j < prefixList.length; j++) {
        var themeKey = prefixList[j] + 'theme';
        var prev = window.localStorage.getItem(themeKey);
        if (prev !== gvTheme) {
          window.localStorage.setItem(themeKey, gvTheme);
          try {
            window.dispatchEvent(
              new StorageEvent('storage', {
                key: themeKey,
                oldValue: prev,
                newValue: gvTheme,
                url: window.location.href,
                storageArea: window.localStorage,
              })
            );
          } catch (_) {}
        }
      }
    } catch (_) {}
  }

  function syncThemeDom() {
    var isDark = !!themeState.dark;
    var desiredAttr = isDark ? 'dark' : 'light';
    var html = document.documentElement;
    if (html) {
      if (html.getAttribute('data-gvwv-theme') !== desiredAttr) {
        html.setAttribute('data-gvwv-theme', desiredAttr);
      }
      if (html.classList.contains('gvDarkMode') !== isDark) {
        html.classList.toggle('gvDarkMode', isDark);
      }
    }

    var roots = document.querySelectorAll(
      '#gv-root, .gv-root, .cdk-overlay-container'
    );
    var hasGvRoot = !!document.getElementById('gv-root');
    for (var i = 0; i < roots.length; i++) {
      var el = roots[i];
      if (
        hasGvRoot &&
        el.classList.contains('cdk-overlay-container') &&
        !el.classList.contains('gv-root')
      ) {
        el.classList.add('gv-root');
      }
      if (el.classList.contains('gvDarkMode') !== isDark) {
        el.classList.toggle('gvDarkMode', isDark);
      }
    }

    if (document.body && document.querySelector('.emoji-keyboard__container')) {
      if (document.body.classList.contains('emoji-keyboard--dark_theme') !== isDark) {
        document.body.classList.toggle('emoji-keyboard--dark_theme', isDark);
      }
    }
  }

  var domSyncScheduled = false;
  function scheduleSyncThemeDom() {
    if (domSyncScheduled) return;
    domSyncScheduled = true;
    var run = function () {
      domSyncScheduled = false;
      syncThemeDom();
    };
    if (typeof window.requestAnimationFrame === 'function') {
      window.requestAnimationFrame(run);
    } else {
      setTimeout(run, 0);
    }
  }

  function isThemeTargetElement(node) {
    if (!node || node.nodeType !== 1) return false;
    return (
      node === document.documentElement ||
      node.id === 'gv-root' ||
      (node.classList &&
        (node.classList.contains('gv-root') ||
          node.classList.contains('cdk-overlay-container')))
    );
  }

  function startThemeObserver() {
    if (typeof MutationObserver === 'undefined' || !document.documentElement) {
      return;
    }
    var observer = new MutationObserver(function (mutations) {
      var isDark = !!themeState.dark;
      var needsSync = false;
      for (var i = 0; i < mutations.length && !needsSync; i++) {
        var m = mutations[i];
        if (m.type === 'attributes') {
          var target = m.target;
          if (isThemeTargetElement(target)) {
            if (target.classList.contains('gvDarkMode') !== isDark) {
              needsSync = true;
            } else if (
              target.classList.contains('cdk-overlay-container') &&
              !target.classList.contains('gv-root')
            ) {
              needsSync = true;
            }
          }
        } else if (m.type === 'childList' && m.addedNodes.length > 0) {
          for (var j = 0; j < m.addedNodes.length; j++) {
            var added = m.addedNodes[j];
            if (
              isThemeTargetElement(added) ||
              (added.classList && added.classList.contains('emoji-keyboard__container')) ||
              (added.querySelector &&
                added.querySelector(
                  '#gv-root, .gv-root, .cdk-overlay-container, .emoji-keyboard__container'
                ))
            ) {
              needsSync = true;
              break;
            }
          }
        }
      }
      if (needsSync) {
        scheduleSyncThemeDom();
      }
    });

    observer.observe(document.documentElement, {
      childList: true,
      subtree: true,
      attributes: true,
      attributeFilter: ['class'],
    });
  }

  function syncTopBar() {
    try {
      if (window.gbar && window.gbar.a) {
        if (typeof window.gbar.a.bf === 'function') {
          var barPromise = window.gbar.a.bf();
          if (barPromise && typeof barPromise.aa === 'function') {
            barPromise.aa(function (bar) {
              if (bar && typeof bar.pp === 'function') {
                bar.pp(!!themeState.dark);
              }
            });
          }
        }
        if (typeof window.gbar.a.bb === 'function') {
          var appBarPromise = window.gbar.a.bb();
          if (appBarPromise && typeof appBarPromise.aa === 'function') {
            appBarPromise.aa(function (appBar) {
              if (appBar && typeof appBar.gl === 'function') {
                appBar.gl(false);
              }
            });
          }
        }
      }
    } catch (_) {}
  }

  var ogbRetryTimers = [];
  function clearOgbRetryTimers() {
    for (var i = 0; i < ogbRetryTimers.length; i++) {
      clearTimeout(ogbRetryTimers[i]);
    }
    ogbRetryTimers = [];
  }

  function scheduleOgbSync() {
    clearOgbRetryTimers();
    syncTopBar();
    var delays = [250, 900, 2200];
    for (var i = 0; i < delays.length; i++) {
      ogbRetryTimers.push(setTimeout(syncTopBar, delays[i]));
    }
  }

  window.__gvoiceWvApplyTheme = function (mode, effectiveDark) {
    themeState.mode = mode || 'system';
    themeState.dark = !!effectiveDark;
    window.__gvoiceWvDesiredTheme = {
      mode: themeState.mode,
      dark: themeState.dark,
    };
    notifyColorSchemeListeners();
    syncLocalStorageTheme(themeState.mode);
    syncThemeDom();
    scheduleOgbSync();
  };

  function syncHighContrastDom() {
    var enabled = !!window.__gvoiceWvHighContrast;
    var html = document.documentElement;
    if (html) {
      html.setAttribute('data-gvwv-high-contrast', enabled ? 'true' : 'false');
    }
  }

  window.__gvoiceWvSetHighContrast = function (enabled) {
    window.__gvoiceWvHighContrast = !!enabled;
    syncHighContrastDom();
  };

  startThemeObserver();

  document.addEventListener('DOMContentLoaded', function () {
    syncThemeDom();
    syncHighContrastDom();
    scheduleOgbSync();
  });

  window.addEventListener('load', function () {
    syncThemeDom();
    syncHighContrastDom();
    scheduleOgbSync();
  });

  if (initialDesired) {
    window.__gvoiceWvApplyTheme(initialDesired.mode, initialDesired.dark);
  }
  syncHighContrastDom();
})();
