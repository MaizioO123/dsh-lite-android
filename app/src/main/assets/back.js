// DSH Lite Android back-button bridge.
// DSH's official Web UI is a single-page app without browser-history navigation.
// This script maps Android's back gesture to the UI layer that is currently on top.
// It returns true when it handled a layer, and false when the app should fall back
// to WebView history / leaving the task.
(function () {
  function isVisible(el) {
    if (!el || el.hidden) return false;
    var style = window.getComputedStyle(el);
    if (style && (style.display === 'none' || style.visibility === 'hidden')) return false;
    return !!(el.offsetWidth || el.offsetHeight || el.getClientRects().length);
  }

  function visibleAll(selector) {
    return Array.prototype.slice.call(document.querySelectorAll(selector)).filter(isVisible);
  }

  // 1. Foreground dialogs, popups and menus close on Escape in DSH.
  if (visibleAll('[role="dialog"][aria-modal="true"], [data-menu-popup], [role="menu"]').length > 0) {
    var target = document.activeElement && document.activeElement !== document.body ? document.activeElement : document;
    target.dispatchEvent(new KeyboardEvent('keydown', {
      key: 'Escape', code: 'Escape', keyCode: 27, which: 27, bubbles: true, cancelable: true
    }));
    return true;
  }

  var frame = document.querySelector('[data-sidebar-drawer], [data-sidebar-collapsed]');
  var isDrawer = !!(frame && frame.hasAttribute('data-sidebar-drawer'));

  // 2. Left sidebar presented as an overlay drawer (phones).
  if (isDrawer && !frame.hasAttribute('data-sidebar-collapsed')) {
    var mask = document.querySelector('[data-sidebar-mask]');
    if (mask) {
      mask.click();
      return true;
    }
    var toggle = document.querySelector('[data-sidebar-toggle]');
    if (toggle) {
      toggle.click();
      return true;
    }
  }

  // 3. Right sidebar panel (files, preview, terminal, browser, ...).
  var rightPanels = visibleAll('[data-sidebar-right-open]');
  if (rightPanels.length > 0) {
    var rp = rightPanels[rightPanels.length - 1];
    var rbtn = rp.querySelector('[data-sidebar-right-toggle]') || rp.querySelector('[data-sidebar-right-mode]');
    if (rbtn) {
      rbtn.click();
      return true;
    }
  }

  // 4-5. A global main panel (Plugins / Automation tasks) or one of its subpages.
  var panel = document.querySelector('[data-global-panel]');
  if (panel) {
    // Plugin detail / plugin settings pages render a localized "Back to ..." control.
    var backRe = /^(Back\b|返回|Zurück|Retour|Atrás|Atrãs|戻る|Voltar|Назад)/i;
    var controls = Array.prototype.slice.call(panel.querySelectorAll('button, [role="button"], a')).filter(isVisible);
    for (var i = 0; i < controls.length; i++) {
      var b = controls[i];
      var label = ((b.getAttribute('aria-label') || '') + ' ' + (b.innerText || '')).trim();
      if (backRe.test(label)) {
        b.click();
        return true;
      }
    }

    // Root of a global panel: return to the current conversation.
    // Clicking the selected session row runs DSH's own selectPanel(null) path.
    var currentRow = document.querySelector('[data-row-key^="session:"][aria-selected="true"]');
    if (currentRow) {
      currentRow.click();
      return true;
    }

    if (!isDrawer && frame && frame.hasAttribute('data-sidebar-collapsed')) {
      // On wide screens the collapsed rail does not mount session rows:
      // expand, click the row, then restore the rail.
      var expand = document.querySelector('[data-sidebar-toggle]');
      if (expand) {
        expand.click();
        window.setTimeout(function () {
          var row = document.querySelector('[data-row-key^="session:"][aria-selected="true"]');
          if (!row) row = document.querySelector('button[class*="_newSession"]');
          if (row) row.click();
          window.setTimeout(function () {
            var f2 = document.querySelector('[data-sidebar-drawer], [data-sidebar-collapsed]');
            if (f2 && !f2.hasAttribute('data-sidebar-drawer') && !f2.hasAttribute('data-sidebar-collapsed')) {
              var collapse = document.querySelector('[data-sidebar-toggle]');
              if (collapse) collapse.click();
            }
          }, 260);
        }, 350);
        return true;
      }
    }

    // Phones keep the drawer content mounted while closed, so the hidden selected
    // row above normally already handled this. With no session yet, New Session
    // is the conversation view and is the correct previous layer.
    var newSession = document.querySelector('button[class*="_newSession"]');
    if (newSession) {
      newSession.click();
      return true;
    }
  }

  return false;
})()
