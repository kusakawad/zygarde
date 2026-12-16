// X-4: メディアビューアを開いた投稿に固定。document start と通常注入の両方から呼ぶ。
(function () {
  if (window !== top || window.__SLITE_X4__ || !/(^|\.)(x|twitter)\.com$/.test(location.hostname)) return;
  if (window.__SLITE__ && !window.__SLITE__.active['X-4']) return;
  window.__SLITE_X4__ = true;

  function mediaId(path) {
    var m = /\/(?:status(?:es)?\/(\d+)\/(?:photo|video)|i\/(?:web\/)?videos?\/(\d+))(?:\/|$)/.exec(path);
    return m && (m[1] || m[2]);
  }
  function postId(path) {
    var m = /\/status(?:es)?\/(\d+)(?:\/|$)/.exec(path);
    return mediaId(path) || (m && m[1]);
  }

  // 通常のタイムラインの埋め込み動画は対象外。URL が変わらない全画面レイヤーも探す。
  var modal = '[role="dialog"],[aria-modal="true"],[data-testid="swipe-to-dismiss"],[data-testid="immersiveMediaViewer"]';
  function viewer(video) {
    var full = document.fullscreenElement || document.webkitFullscreenElement;
    if (full && full.contains(video)) return full;
    var layer = video.closest(modal);
    if (video.closest('[data-testid="tweetTextarea_0"],[data-testid="attachments"]')) return null;
    if (layer) return layer;
    for (var el = video; el && el !== document.body; el = el.parentElement) {
      var style = getComputedStyle(el);
      if ((style.position === 'fixed' || /^(y|both)/.test(style.scrollSnapType)) &&
          el.clientHeight >= innerHeight * .7 && el.clientWidth >= innerWidth * .7) return el;
    }
    return mediaId(location.pathname) ? document.documentElement : null;
  }
  function current() {
    var best = null, area = 0;
    for (var v of document.querySelectorAll('video')) {
      var r = v.getBoundingClientRect();
      var w = Math.min(innerWidth, r.right) - Math.max(0, r.left);
      var h = Math.min(innerHeight, r.bottom) - Math.max(0, r.top);
      if (w <= 0 || h <= 0 || getComputedStyle(v).visibility !== 'visible') continue;
      var root = viewer(v);
      if (!root || (best && best.root !== document.documentElement && root === document.documentElement)) continue;
      if (w*h > area || (best && best.root === document.documentElement && root !== best.root)) {
        best = { root: root, video: v };
        area = w*h;
      }
    }
    return best;
  }
  function owner(v) {
    var card = v.closest('article,[data-testid="tweet"]');
    var link = v.closest('a[href*="/status/"]') || (card && card.querySelector('a[href*="/status/"]'));
    return link && postId(link.pathname);
  }

  // DOM だけのスクロールも、表示中の動画を含む縦スクロール枠に限って戻す。
  var lock = null, finished = null;
  function pin(view) {
    if (!view || !sameLayer(view)) finished = null;
    if (!view) { lock = null; return; }
    var positions = new Map();
    for (var el = view.video; el; el = el.parentElement) {
      if (el.scrollHeight > el.clientHeight + 1) positions.set(el, el.scrollTop);
      if (el === view.root) break;
    }
    lock = { root: view.root, video: view.video, positions: positions, width: innerWidth, height: innerHeight,
      id: mediaId(location.pathname) || owner(view.video) || postId(location.pathname) };
  }
  function valid() {
    return lock && lock.root.isConnected && lock.video.isConnected && lock.root.contains(lock.video) &&
      lock.video.getClientRects().length && viewer(lock.video) === lock.root;
  }
  function sameLayer(view) {
    return view && lock && view.root === lock.root && lock.root.isConnected;
  }
  function restore() {
    lock.positions.forEach(function (y, el) {
      if (Math.abs(el.scrollTop - y) > 1) el.scrollTop = y;
    });
  }
  window.addEventListener('scroll', function (e) {
    var el = e.target === document ? document.scrollingElement : e.target;
    if (!lock || !lock.positions.has(el) || !valid()) return;
    if (Math.abs(el.scrollTop - lock.positions.get(el)) > 1) {
      e.stopImmediatePropagation();
      restore();
    }
  }, true);
  window.addEventListener('popstate', function () { if (!syncing) pin(null); }, true);
  window.addEventListener('resize', function () {
    if (lock && (lock.width !== innerWidth || lock.height !== innerHeight) && valid()) {
      pin({ video: lock.video, root: lock.root });
    }
  }, true);

  var syncing = false;
  function guard(orig) {
    return function (state, title, url) {
      if (url != null) {
        var path = new URL(String(url), location.href).pathname;
        var to = postId(path);
        if (to) {
          var from = mediaId(location.pathname);
          if (!from) {
            if (!valid()) {
              var view = current();
              if (!sameLayer(view)) pin(view);
            }
            from = lock && lock.id;
          }
          if ((from && from !== to) || (!from && finished && lock)) {
            if (!syncing) {
              syncing = true;
              setTimeout(function () {
                window.dispatchEvent(new PopStateEvent('popstate', { state: history.state }));
                syncing = false;
              }, 0);
            }
            return;
          }
        }
        if (path !== location.pathname) pin(null);
      }
      return orig.apply(this, arguments);
    };
  }
  History.prototype.pushState = guard(History.prototype.pushState);
  History.prototype.replaceState = guard(History.prototype.replaceState);

  function stop(e) {
    if (e.cancelable) e.preventDefault();
    e.stopImmediatePropagation();
  }
  function playback(e) {
    var v = e.target;
    if (v.tagName !== 'VIDEO' || !viewer(v)) return;
    if (lock && lock.root === viewer(v)) {
      var id = owner(v);
      // 仮想リストで元の video が既に外されても、同じ枠で別投稿を再生させない。
      var autoNext = finished && (v !== finished.video || v.currentSrc !== finished.src);
      if (autoNext || (id && lock.id && id !== lock.id) ||
          (v !== lock.video && valid() && current()?.video !== v)) {
        v.pause();
        stop(e);
        restore();
        return;
      }
    }
    var view = current();
    if (view && view.video === v) pin(view);
  }
  ['play', 'playing', 'loadeddata'].forEach(function (name) {
    window.addEventListener(name, playback, true);
  });
  function terminal(e) {
    var v = e.target;
    if (v.tagName === 'VIDEO' && (e.type === 'ended' || v.ended ||
        (v.duration > 0 && v.currentTime >= v.duration)) && viewer(v)) {
      var view = current();
      if (view && view.video === v) {
        if (!sameLayer(view)) pin(view);
        finished = { video: v, src: v.currentSrc };
      }
      stop(e);
    }
  }
  ['ended', 'pause', 'timeupdate'].forEach(function (name) {
    window.addEventListener(name, terminal, true);
  });

  // コメント欄と入力欄、横送り、ピンチは通す。縦操作は指を離す時も渡さない。
  function surface(target) {
    if (!target.closest || target.closest('input,textarea,select,[contenteditable="true"]')) return false;
    var view = current();
    if (!view || !view.root.contains(target)) return false;
    for (var el = target; el && el !== view.root; el = el.parentElement) {
      if (el.contains(view.video)) break;
      if (el.scrollHeight > el.clientHeight + 1 && /auto|scroll/.test(getComputedStyle(el).overflowY)) return false;
    }
    if (!sameLayer(view) || !lock.id || owner(view.video) === lock.id) pin(view);
    return true;
  }
  var gesture;
  function start(e) {
    var p = e.touches ? e.touches[0] : e;
    gesture = null;
    if (e.touches ? e.touches.length !== 1 : !e.isPrimary) return;
    if (surface(e.target)) {
      finished = null; // 手動リプレイ・同一投稿内の横送り
      gesture = { x: p.clientX, y: p.clientY };
    }
  }
  function move(e) {
    if (!gesture) return;
    if (e.touches && e.touches.length > 1) { gesture = null; return; }
    var p = e.changedTouches ? e.changedTouches[0] : e;
    var dx = Math.abs(p.clientX - gesture.x), dy = Math.abs(p.clientY - gesture.y);
    if (dy > dx && dy >= 3) gesture.vertical = true;
    if (gesture.vertical) stop(e);
  }
  var capture = { capture: true, passive: false };
  ['pointerdown','touchstart'].forEach(function (name) { window.addEventListener(name, start, true); });
  ['pointermove','touchmove','pointerup','touchend'].forEach(function (name) {
    window.addEventListener(name, function (e) {
      move(e);
      if (name === 'touchend' || (name === 'pointerup' && e.pointerType !== 'touch')) gesture = null;
    }, capture);
  });
  window.addEventListener('touchcancel', function () { gesture = null; }, true);
  window.addEventListener('wheel', function (e) {
    if (!e.ctrlKey && Math.abs(e.deltaY) > Math.abs(e.deltaX) && surface(e.target)) stop(e);
  }, capture);
})();
