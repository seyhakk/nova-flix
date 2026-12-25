(function () {
  if (window.__novaCliffBridgeInstalled) return;
  window.__novaCliffBridgeInstalled = true;
  window.__novaCliffKhmerMode = true;
  var lastError = null;

  function findVideo() {
    var root = document.querySelector('.cliff-player') || document;
    return root.querySelector('video') || document.querySelector('video');
  }

  function report() {
    var v = findVideo();
    var state = {
      ready: !!(v && v.readyState >= 1),
      playing: !!(v && !v.paused && !v.ended),
      time: v && isFinite(v.currentTime) ? v.currentTime : 0,
      duration: v && isFinite(v.duration) ? v.duration : 0,
      muted: !!(v && (v.muted || v.volume === 0)),
      error: lastError
    };
    try {
      if (window.NovaPlayer && window.NovaPlayer.onPlayerEvent) {
        window.NovaPlayer.onPlayerEvent(JSON.stringify(state));
      }
    } catch (e) { /* bridge unavailable */ }
  }

  function enforceMute() {
    if (!window.__novaCliffKhmerMode) return;
    var v = findVideo();
    if (!v) return;
    if (!v.muted) v.muted = true;
    if (v.volume !== 0) v.volume = 0;
  }

  window.setKhmerMode = function (on) {
    window.__novaCliffKhmerMode = !!on;
    var v = findVideo();
    if (v) {
      if (window.__novaCliffKhmerMode) {
        v.muted = true;
        v.volume = 0;
      } else {
        v.muted = false;
        v.volume = 1;
      }
    }
    report();
  };

  var timer = setInterval(function () {
    enforceMute();
    report();
  }, 250);

  window.addEventListener('pagehide', function () {
    clearInterval(timer);
  }, { once: true });

  document.addEventListener('play', function () { report(); }, true);
  document.addEventListener('pause', function () { report(); }, true);
  document.addEventListener('seeked', function () { report(); }, true);
  document.addEventListener('error', function (event) {
    if (event.target && event.target.tagName === 'VIDEO') {
      lastError = 'video_error';
      report();
    }
  }, true);

  report();
})();
