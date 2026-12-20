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
      var sawChildList = false;
      for (var i = 0; i < mutations.length; i++) {
        var m = mutations[i];
        if (m.type === 'childList' && (m.addedNodes.length > 0 || m.removedNodes.length > 0)) {
          sawChildList = true;
        }
        if (needsSync) continue;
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
      if (
        sawChildList &&
        (!activeScroller ||
          !activeScroller.isConnected ||
          activeScroller.scrollHeight <= activeScroller.clientHeight + 2 ||
          window.location.href !== lastHref)
      ) {
        scheduleEnsureMessageScrollerBound();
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

  /* --- Bottom-anchored resize scroll compensation for message threads --- */

  var BOTTOM_THRESHOLD_PX = 48;
  var SHELL_TAGS = {
    'MAT-SIDENAV-CONTENT': true,
    'MAT-SIDENAV-CONTAINER': true,
    'MAT-SIDENAV': true,
    'GV-APP': true,
    'GV-ROOT': true,
    'GV-SHELL': true,
    'GV-SIDE-PANEL': true,
    'GV-THREADS-VIEW': true,
    'GV-THREAD-LIST-DETAIL-VIEW': true,
    'GV-NAV': true,
  };
  var activeScroller = null;
  var scrollerResizeObserver = null;
  var lastClientHeight = 0;
  var lastScrollTop = 0;
  var pinnedToBottom = false;
  var wasViewportNearBottom = true;
  var focusPinUntilMs = 0;
  var isAdjustingScroll = false;
  var userTouchedScroller = false;
  var scrollerBindScheduled = false;
  var snapRafId = null;
  var snapTimers = [];
  var lastHref = window.location.href;

  function currentViewportHeight() {
    if (window.visualViewport && typeof window.visualViewport.height === 'number') {
      return window.visualViewport.height;
    }
    return window.innerHeight || 0;
  }

  var lastViewportHeight = currentViewportHeight();

  function isColumnReverse(el) {
    try {
      return window.getComputedStyle(el).flexDirection === 'column-reverse';
    } catch (_) {
      return false;
    }
  }

  function distanceFromBottom(el) {
    if (isColumnReverse(el)) {
      return Math.abs(el.scrollTop);
    }
    return el.scrollHeight - el.scrollTop - el.clientHeight;
  }

  function isNearBottom(el) {
    return el.scrollHeight <= el.clientHeight + 2 || distanceFromBottom(el) <= BOTTOM_THRESHOLD_PX;
  }

  function scrollToBottom(el) {
    el.scrollTop = isColumnReverse(el) ? 0 : el.scrollHeight;
  }

  function isElementVisible(el) {
    if (!el || el.nodeType !== 1) return false;
    if (el.offsetParent !== null) return true;
    return !!(el.getClientRects && el.getClientRects().length > 0);
  }

  function isShellTag(el) {
    var tag = el && el.tagName ? el.tagName.toUpperCase() : '';
    return !!SHELL_TAGS[tag];
  }

  function isExcludedFromMessageScroller(el) {
    if (!el || el.nodeType !== 1) return true;
    if (el === document.body || el === document.documentElement) return true;
    var tag = el.tagName ? el.tagName.toUpperCase() : '';
    if (tag === 'TEXTAREA' || tag === 'INPUT') return true;
    if (!el.closest) return false;
    return !!(
      el.closest('gv-thread-list') ||
      el.closest('gv-message-entry') ||
      el.closest('gv-side-nav') ||
      el.closest('gv-call-sidebar') ||
      el.closest('header') ||
      el.closest('nav') ||
      el.closest('.cdk-overlay-container')
    );
  }

  function isOverflowYScrollable(el) {
    var overflowY = '';
    try {
      overflowY = window.getComputedStyle(el).overflowY || '';
    } catch (_) {
      return false;
    }
    return overflowY === 'auto' || overflowY === 'scroll' || overflowY === 'overlay';
  }

  function findVisibleComposer() {
    var selectors = [
      'gv-message-entry textarea',
      'textarea[aria-label*="message" i]',
      'textarea[placeholder*="message" i]',
      'gv-message-entry',
    ];
    for (var i = 0; i < selectors.length; i++) {
      var list = document.querySelectorAll(selectors[i]);
      for (var j = 0; j < list.length; j++) {
        if (isElementVisible(list[j])) {
          return list[j];
        }
      }
    }
    return null;
  }

  function findConversationRoot(composer) {
    var selectors = [
      'gv-thread-details',
      'gv-conversation',
      'gv-thread-details-pane-content',
      'gv-message-list',
      'gv-text-message-list',
    ];
    for (var i = 0; i < selectors.length; i++) {
      var nodes = document.querySelectorAll(selectors[i]);
      for (var j = 0; j < nodes.length; j++) {
        var node = nodes[j];
        if (!node.closest || !node.closest('gv-thread-list')) {
          return node;
        }
      }
    }
    if (!composer) return null;
    var el = composer.parentElement;
    var steps = 0;
    var lastSafe = null;
    while (el && el !== document.body && el !== document.documentElement && steps < 5) {
      var tag = el.tagName ? el.tagName.toUpperCase() : '';
      if (tag === 'GV-THREAD-LIST-DETAIL-VIEW' || tag === 'MAT-SIDENAV-CONTENT') {
        break;
      }
      lastSafe = el;
      el = el.parentElement;
      steps++;
    }
    return lastSafe;
  }

  function elementDepth(el) {
    var depth = 0;
    var cur = el;
    while (cur && cur.parentElement && depth < 64) {
      depth++;
      cur = cur.parentElement;
    }
    return depth;
  }

  function collectScrollerCandidates(root) {
    var candidates = [];
    var seen = [];

    function visit(el) {
      if (!el || el.nodeType !== 1 || seen.indexOf(el) >= 0) return;
      seen.push(el);
      if (
        !isExcludedFromMessageScroller(el) &&
        !isShellTag(el) &&
        el.clientHeight >= 40 &&
        el.clientWidth >= 100 &&
        isOverflowYScrollable(el)
      ) {
        candidates.push(el);
      }
    }

    function walkDescendants(container, allowShadow) {
      if (!container || typeof container.querySelectorAll !== 'function') return;
      var all = container.querySelectorAll('*');
      for (var i = 0; i < all.length; i++) {
        var node = all[i];
        visit(node);
        if (allowShadow && node.shadowRoot) {
          walkDescendants(node.shadowRoot, false);
        }
      }
    }

    visit(root);
    walkDescendants(root, true);
    if (root.shadowRoot) {
      walkDescendants(root.shadowRoot, false);
    }
    return candidates;
  }

  function findMessageScroller() {
    var composer = findVisibleComposer();
    var convRoot = findConversationRoot(composer);
    if (!convRoot && !composer) return null;

    var candidates = convRoot ? collectScrollerCandidates(convRoot) : [];

    // Priority 1: actually scrollable non-shell container inside the conversation.
    var bestActive = null;
    var bestActiveArea = -1;
    var bestActiveOverflow = -1;
    for (var i = 0; i < candidates.length; i++) {
      var c = candidates[i];
      var overflow = c.scrollHeight - c.clientHeight;
      if (overflow > 2) {
        var area = c.clientWidth * c.clientHeight;
        if (
          area > bestActiveArea ||
          (area === bestActiveArea && overflow > bestActiveOverflow)
        ) {
          bestActive = c;
          bestActiveArea = area;
          bestActiveOverflow = overflow;
        }
      }
    }
    if (bestActive) return bestActive;

    // Priority 2: short thread not yet overflowing (prefer above composer & inside message list).
    var composerTop = null;
    if (composer && typeof composer.getBoundingClientRect === 'function') {
      try {
        var composerRect = composer.getBoundingClientRect();
        if (composerRect && composerRect.height > 0) {
          composerTop = composerRect.top;
        }
      } catch (_) {}
    }
    var bestShort = null;
    var bestShortScore = -1;
    for (var j = 0; j < candidates.length; j++) {
      var sc = candidates[j];
      if (sc.clientHeight < 60) continue;
      var score = 0;
      if (composerTop !== null && typeof sc.getBoundingClientRect === 'function') {
        try {
          var rect = sc.getBoundingClientRect();
          if (rect.bottom <= composerTop + 30) {
            score += 100;
          }
        } catch (_) {}
      }
      if (sc.closest && sc.closest('gv-message-list, gv-text-message-list')) {
        score += 50;
      }
      var depthScore = Math.min(49, elementDepth(sc));
      var areaScore = sc.clientWidth * sc.clientHeight;
      var totalScore = score * 1e9 + areaScore + depthScore;
      if (totalScore > bestShortScore) {
        bestShortScore = totalScore;
        bestShort = sc;
      }
    }
    if (bestShort) return bestShort;

    // Priority 3: outer shell/ancestor only if it actually scrolls.
    var scrollingEl = document.scrollingElement || document.documentElement || document.body;
    var anc = convRoot ? convRoot.parentElement : composer ? composer.parentElement : null;
    while (anc) {
      if (anc === document.body || anc === document.documentElement || anc === scrollingEl) {
        break;
      }
      if (
        (!anc.closest || !anc.closest('gv-thread-list')) &&
        anc.clientHeight >= 40 &&
        isOverflowYScrollable(anc) &&
        anc.scrollHeight > anc.clientHeight + 4
      ) {
        return anc;
      }
      anc = anc.parentElement;
    }
    if (
      scrollingEl &&
      scrollingEl.clientHeight >= 40 &&
      scrollingEl.scrollHeight > scrollingEl.clientHeight + 4
    ) {
      return scrollingEl;
    }
    return null;
  }

  function cancelPendingSnaps() {
    if (snapRafId !== null) {
      if (typeof window.cancelAnimationFrame === 'function') {
        window.cancelAnimationFrame(snapRafId);
      } else {
        clearTimeout(snapRafId);
      }
      snapRafId = null;
    }
    for (var i = 0; i < snapTimers.length; i++) {
      clearTimeout(snapTimers[i]);
    }
    snapTimers = [];
  }

  function performSnapFollowUp(target) {
    if (
      target !== activeScroller ||
      !target ||
      !target.isConnected ||
      userTouchedScroller
    ) {
      return;
    }
    if (Date.now() < focusPinUntilMs || pinnedToBottom || isNearBottom(target)) {
      isAdjustingScroll = true;
      try {
        scrollToBottom(target);
      } finally {
        isAdjustingScroll = false;
      }
      lastClientHeight = target.clientHeight;
      lastScrollTop = target.scrollTop;
      pinnedToBottom = isNearBottom(target);
      wasViewportNearBottom = pinnedToBottom;
    }
  }

  function scheduleBottomSnapFollowUps(target) {
    cancelPendingSnaps();
    if (typeof window.requestAnimationFrame === 'function') {
      snapRafId = window.requestAnimationFrame(function () {
        snapRafId = null;
        performSnapFollowUp(target);
      });
    } else {
      snapRafId = setTimeout(function () {
        snapRafId = null;
        performSnapFollowUp(target);
      }, 16);
    }
    var delays = [80, 220];
    for (var i = 0; i < delays.length; i++) {
      (function (delayMs) {
        var timerId = setTimeout(function () {
          var idx = snapTimers.indexOf(timerId);
          if (idx >= 0) snapTimers.splice(idx, 1);
          performSnapFollowUp(target);
        }, delayMs);
        snapTimers.push(timerId);
      })(delays[i]);
    }
  }

  function handleScrollerResize(viewportDeltaH) {
    var shrinkHint = typeof viewportDeltaH === 'number' ? viewportDeltaH : 0;
    var preservePin =
      pinnedToBottom ||
      wasViewportNearBottom ||
      Date.now() < focusPinUntilMs;
    if (
      !activeScroller ||
      !activeScroller.isConnected ||
      activeScroller.scrollHeight <= activeScroller.clientHeight + 2
    ) {
      ensureMessageScrollerBound(preservePin);
    }
    if (!activeScroller || !activeScroller.isConnected || activeScroller.clientHeight < 40) {
      return;
    }
    var newClientHeight = activeScroller.clientHeight;
    var newScrollHeight = activeScroller.scrollHeight;
    var deltaH = lastClientHeight - newClientHeight;
    var effectiveShrink = Math.max(deltaH, shrinkHint);
    var isOverflowing = newScrollHeight > newClientHeight + 2;
    var isShrinking = deltaH > 4 || (shrinkHint > 30 && isOverflowing);

    if (isShrinking || deltaH < -4) {
      var isPinned =
        pinnedToBottom ||
        (preservePin && shrinkHint > 30) ||
        Date.now() < focusPinUntilMs;
      isAdjustingScroll = true;
      try {
        if (isShrinking) {
          if (isPinned) {
            scrollToBottom(activeScroller);
            scheduleBottomSnapFollowUps(activeScroller);
          } else if (deltaH > 4 && !isColumnReverse(activeScroller)) {
            activeScroller.scrollTop = Math.min(
              Math.max(0, newScrollHeight - newClientHeight),
              Math.max(0, lastScrollTop + effectiveShrink)
            );
          }
        } else {
          if (isPinned) {
            scrollToBottom(activeScroller);
          } else if (!isColumnReverse(activeScroller)) {
            activeScroller.scrollTop = Math.max(0, lastScrollTop + deltaH);
          }
        }
      } finally {
        isAdjustingScroll = false;
      }
    }

    lastClientHeight = activeScroller.clientHeight;
    lastScrollTop = activeScroller.scrollTop;
    pinnedToBottom = isNearBottom(activeScroller);
    wasViewportNearBottom = pinnedToBottom;
    lastViewportHeight = currentViewportHeight();
  }

  function onScrollerScroll() {
    if (isAdjustingScroll || !activeScroller || !activeScroller.isConnected) return;
    if (activeScroller.clientHeight !== lastClientHeight) {
      handleScrollerResize(0);
      return;
    }
    lastScrollTop = activeScroller.scrollTop;
    lastClientHeight = activeScroller.clientHeight;
    pinnedToBottom = isNearBottom(activeScroller);
    wasViewportNearBottom = pinnedToBottom;
  }

  function onScrollerUserInteract() {
    focusPinUntilMs = 0;
    userTouchedScroller = true;
    cancelPendingSnaps();
  }

  function unbindActiveScroller() {
    cancelPendingSnaps();
    if (scrollerResizeObserver) {
      try { scrollerResizeObserver.disconnect(); } catch (_) {}
      scrollerResizeObserver = null;
    }
    if (activeScroller) {
      activeScroller.removeEventListener('scroll', onScrollerScroll);
      activeScroller.removeEventListener('touchstart', onScrollerUserInteract);
      activeScroller.removeEventListener('wheel', onScrollerUserInteract);
      activeScroller = null;
    }
  }

  function ensureMessageScrollerBound(preservePinnedState) {
    lastHref = window.location.href;
    var next = findMessageScroller();
    if (next === activeScroller) {
      if (activeScroller && !activeScroller.isConnected) {
        unbindActiveScroller();
      }
      return;
    }
    var carryPinned =
      !!preservePinnedState &&
      (pinnedToBottom || wasViewportNearBottom || Date.now() < focusPinUntilMs);
    unbindActiveScroller();
    if (!next) return;
    activeScroller = next;
    userTouchedScroller = false;
    lastClientHeight = next.clientHeight;
    lastScrollTop = next.scrollTop;
    pinnedToBottom = carryPinned ? true : isNearBottom(next);
    wasViewportNearBottom = pinnedToBottom;
    next.addEventListener('scroll', onScrollerScroll, { passive: true });
    next.addEventListener('touchstart', onScrollerUserInteract, { passive: true });
    next.addEventListener('wheel', onScrollerUserInteract, { passive: true });
    if (typeof ResizeObserver === 'function') {
      scrollerResizeObserver = new ResizeObserver(function () {
        handleScrollerResize(0);
      });
      scrollerResizeObserver.observe(next);
    }
  }

  function scheduleEnsureMessageScrollerBound() {
    if (scrollerBindScheduled) return;
    scrollerBindScheduled = true;
    var schedule =
      typeof window.requestAnimationFrame === 'function'
        ? window.requestAnimationFrame
        : function (cb) { return setTimeout(cb, 16); };
    schedule(function () {
      scrollerBindScheduled = false;
      ensureMessageScrollerBound(Date.now() < focusPinUntilMs);
    });
  }

  function handleViewportResize() {
    var nextVh = currentViewportHeight();
    var viewportDeltaH =
      lastViewportHeight > 0 && nextVh > 0 ? lastViewportHeight - nextVh : 0;
    lastViewportHeight = nextVh;
    var preservePin =
      pinnedToBottom ||
      wasViewportNearBottom ||
      Date.now() < focusPinUntilMs;
    if (
      !activeScroller ||
      !activeScroller.isConnected ||
      activeScroller.scrollHeight <= activeScroller.clientHeight + 2
    ) {
      ensureMessageScrollerBound(preservePin);
    }
    handleScrollerResize(viewportDeltaH);
  }

  function onComposerActivate(event) {
    var target = event && event.target;
    if (!target || target.nodeType !== 1 || !target.closest) return;
    var inComposer =
      !!target.closest('gv-message-entry') ||
      (target.matches &&
        target.matches('textarea') &&
        !!target.closest('gv-thread-details, gv-conversation'));
    if (!inComposer) return;
    ensureMessageScrollerBound(false);
    if (!activeScroller || isNearBottom(activeScroller)) {
      pinnedToBottom = true;
      wasViewportNearBottom = true;
      userTouchedScroller = false;
      focusPinUntilMs = Date.now() + 1400;
    }
  }

  window.addEventListener('resize', handleViewportResize, { passive: true });
  if (window.visualViewport && typeof window.visualViewport.addEventListener === 'function') {
    window.visualViewport.addEventListener('resize', handleViewportResize, { passive: true });
  }
  window.addEventListener('popstate', scheduleEnsureMessageScrollerBound, { passive: true });

  document.addEventListener('focusin', onComposerActivate, true);
  document.addEventListener('pointerdown', onComposerActivate, { capture: true, passive: true });
  document.addEventListener('touchstart', onComposerActivate, { capture: true, passive: true });

  startThemeObserver();

  document.addEventListener('DOMContentLoaded', function () {
    syncThemeDom();
    syncHighContrastDom();
    scheduleOgbSync();
    ensureMessageScrollerBound();
  });

  window.addEventListener('load', function () {
    syncThemeDom();
    syncHighContrastDom();
    scheduleOgbSync();
    ensureMessageScrollerBound();
  });

  if (initialDesired) {
    window.__gvoiceWvApplyTheme(initialDesired.mode, initialDesired.dark);
  }
  syncHighContrastDom();
  ensureMessageScrollerBound();
})();
