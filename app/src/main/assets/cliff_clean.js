(function () {
  if (window.__novaCliffCleanInstalled) return;
  window.__novaCliffCleanInstalled = true;

  var style = document.createElement('style');
  style.id = 'nova-cliff-clean-style';
  style.textContent = [
    'html, body { margin:0 !important; padding:0 !important; background:#000 !important; overflow:hidden !important; }',
    '.cliff-player {',
    '  position:fixed !important; inset:0 !important;',
    '  width:100vw !important; height:100vh !important;',
    '  max-width:none !important; max-height:none !important;',
    '  margin:0 !important; padding:0 !important; border-radius:0 !important;',
    '  z-index:2147483646 !important; background:#000 !important;',
    '}',
    '.cliff-player video {',
    '  width:100% !important; height:100% !important;',
    '  max-width:none !important; max-height:none !important;',
    '  object-fit:contain !important; background:#000 !important;',
    '}'
  ].join('\n');
  (document.head || document.documentElement).appendChild(style);

  function isolate() {
    var player = document.querySelector('.cliff-player');
    if (!player) return false;
    var node = player;
    while (node && node.parentElement && node !== document.body) {
      var parent = node.parentElement;
      for (var i = 0; i < parent.children.length; i++) {
        var child = parent.children[i];
        if (child === node || child === style || child.tagName === 'SCRIPT' || child.tagName === 'STYLE') continue;
        child.style.setProperty('display', 'none', 'important');
      }
      parent.style.setProperty('width', '100%', 'important');
      parent.style.setProperty('height', '100%', 'important');
      parent.style.setProperty('max-width', 'none', 'important');
      parent.style.setProperty('max-height', 'none', 'important');
      parent.style.setProperty('margin', '0', 'important');
      parent.style.setProperty('padding', '0', 'important');
      parent.style.setProperty('overflow', 'hidden', 'important');
      node = parent;
    }
    return true;
  }

  function schedule() {
    if (!isolate()) setTimeout(schedule, 250);
  }

  if (document.readyState === 'loading') {
    document.addEventListener('DOMContentLoaded', schedule, { once: true });
  } else {
    schedule();
  }
  if (document.body) {
    new MutationObserver(function () { isolate(); }).observe(document.body, { childList: true, subtree: true });
  }
  setInterval(isolate, 1500);
})();
