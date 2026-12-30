// DSH Lite Android: remember the current conversation's session id.
// The official UI unmounts the Conversation while a global panel (Plugins,
// Automation tasks) is active, so back.js cannot read the session id at the
// moment Back is pressed. Keep the latest id in the page (and localStorage)
// while the Conversation is mounted, so Back can reopen that exact session.
(function () {
  var KEY = 'dshLiteLastSessionId';
  function remember() {
    var el = document.querySelector('[data-conversation-session]');
    if (!el) return;
    var id = el.getAttribute('data-conversation-session');
    if (!id) return;
    window.__dshLiteLastSessionId = id;
    try { localStorage.setItem(KEY, id); } catch (e) { /* storage may be unavailable */ }
  }
  remember();
  if (!window.__dshLiteSessionMonitor) {
    window.__dshLiteSessionMonitor = true;
    window.setInterval(remember, 500);
    document.addEventListener('pointerdown', remember, true);
    document.addEventListener('focusin', remember, true);
  }
  // Remember the suggested filename for <a download="..."> clicks so the
  // native download handler can offer it in the "Save as" picker.
  if (!window.__dshLiteDownloadHook) {
    window.__dshLiteDownloadHook = true;
    document.addEventListener('click', function (e) {
      var t = e.target;
      var a = t && t.closest ? t.closest('a[href]') : null;
      if (a && a.hasAttribute('download')) {
        window.__dshLiteDownloadName = a.getAttribute('download') || '';
      }
    }, true);
  }
  // Keep Android's status/navigation bars in sync with the DSH UI theme.
  if (!window.__dshLiteThemeHook) {
    window.__dshLiteThemeHook = true;
    var lastDark = null;
    function reportTheme() {
      var el = document.body || document.documentElement;
      if (!el) return;
      var m = (getComputedStyle(el).backgroundColor || '').match(/rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?/);
      if (!m) return;
      if (m[4] !== undefined && parseFloat(m[4]) < 0.5) return;
      var lum = (0.2126 * (+m[1]) + 0.7152 * (+m[2]) + 0.0722 * (+m[3])) / 255;
      var dark = lum < 0.5;
      if (dark !== lastDark) {
        lastDark = dark;
        if (window.DSHLiteUI) window.DSHLiteUI.setDark(bridgeToken, dark);
      }
    }
    window.setInterval(reportTheme, 1500);
    reportTheme();
  }
  return 'session monitor ready';
})()
