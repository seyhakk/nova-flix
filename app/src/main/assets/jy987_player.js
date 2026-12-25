// Runs on the top-level ABPlayer page after JY987 resolves its direct player URL.
// Keeps the play control visible when autoplay is held back, then nudges playback.
(function () {
  var style = document.createElement('style');
  style.textContent = '.artplayer-app.art-loading-show .art-state{display:flex!important;opacity:1!important}';
  (document.head || document.documentElement).appendChild(style);

  var attempts = 0;
  function nudge() {
    attempts++;
    var video = document.querySelector('video');
    if (video) {
      video.setAttribute('playsinline', '');
      if (video.paused && video.currentTime < 1) {
        try {
          var result = video.play();
          if (result && result.catch) result.catch(function () {});
        } catch (e) {}
        var state = document.querySelector('.art-state');
        if (state) {
          try { state.click(); } catch (e) {}
        }
      }
      if (!video.paused && video.readyState >= 2) return;
    }
    if (attempts < 8) setTimeout(nudge, 1500);
  }
  nudge();
})();
