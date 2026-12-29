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
  return 'session monitor ready';
})()
