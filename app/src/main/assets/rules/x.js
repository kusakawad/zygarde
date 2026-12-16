// SocialLite（自分用） X 非表示ルール（SPEC §4・§6）
// - 設定は Kotlin 側が先に window.__SLITE__ = { active: { "X-1": true, ... } } として渡す（§6-4）
// - 各ルールは項目 ID と 1 対 1。ID はコメントと rule() の第1引数に書く（§6-2）
// - X-4（メディアビューアの巡回停止）は遷移制御。URL の判定は Kotlin の WebViewClient 側（§6-5）、
//   ページの中で起きる遷移（動画終了後・スクロール）を止める処理はこのファイルの X-4 ブロック
// - どのルールも失敗したら何もしない（フェイルオープン、§6-6・§8-3）
// - §4.2 のとおり、ここに挙げたもの以外（DM・通知・ブックマーク・検索・投稿・Grok 等）には触らない
// セレクタが壊れたら、このファイルの該当 ID のブロックだけを直す（README「セレクタの直し方」）
(function () {
  try {
    if (window.__SLITE_X__) return;
    if (!/(^|\.)(x|twitter)\.com$/.test(location.hostname)) return;
    window.__SLITE_X__ = true;

    var active = (window.__SLITE__ && window.__SLITE__.active) || {};
    var cssRules = [];
    var domRules = [];

    function on(id) { return active[id] === true; }
    function rule(id, cssText, domFn) {
      if (!on(id)) return;
      if (cssText) cssRules.push('/* ' + id + ' */\n' + cssText);
      if (domFn) domRules.push({ id: id, fn: domFn });
    }
    function hide(el) { if (el && el.style.display !== 'none') el.style.setProperty('display', 'none', 'important'); }
    function each(sel, fn) { document.querySelectorAll(sel).forEach(fn); }
    function text(el) { return ((el && el.textContent) || '').trim(); }

    // ---------- X-1: ホームの For You タブ（固定） ----------
    // For You タブを隠し、For You が選ばれていたらフォロー中タブへ切り替える
    var FOR_YOU = /^(for you|おすすめ)$/i;
    var FOLLOWING = /^(following|フォロー中)$/i;
    rule('X-1', null, function () {
      if (location.pathname !== '/home') return;
      var tabs = document.querySelectorAll('[role="tablist"] [role="tab"]');
      var forYou = null, following = null;
      tabs.forEach(function (t) {
        var s = text(t);
        if (FOR_YOU.test(s)) forYou = t;
        else if (FOLLOWING.test(s)) following = t;
      });
      if (!forYou) return;
      if (forYou.getAttribute('aria-selected') === 'true' && following) following.click();
      hide(forYou.closest('[role="presentation"]') || forYou);
    });

    // ---------- X-2: トレンド（トグル） ----------
    rule('X-2',
      '[data-testid="trend"] { display:none !important; }',
      function () {
        each('[data-testid="trend"]', function (el) {
          hide(el.closest('[data-testid="cellInnerDiv"]') || el);
          // 横幅が広い画面のサイドバー「いまどうしてる？」枠ごと隠す
          var side = el.closest('[data-testid="sidebarColumn"] section');
          if (side) hide(side);
        });
      });

    // ---------- X-3: プロモーション投稿（トグル） ----------
    // 判定は「プロモーション」ラベル（文字だけの span）があるかだけで行う（TESTFIX.md 修正1）。
    // - data-testid="placementTracking" は通常の投稿の動画プレーヤーにも付くので、判定に使わない
    //   （以前はこれで通常の動画投稿まで消えていた）
    // - 本文・動画プレーヤー・リンクカードの中の文字は見ない。動画の中で流れる広告の「Ad」表示や、
    //   本文中の「広告」という単語で、通常の投稿を消さないため
    // - 隠したセルは印を付け、毎回判定し直す。セルの中身が別の投稿に入れ替わったら表示に戻す
    var AD_LABEL = /^(ad|promoted|プロモーション|広告)$/i;
    var AD_IGNORE = '[data-testid="tweetText"], [data-testid="videoPlayer"], [data-testid="videoComponent"],' +
                    ' [data-testid="placementTracking"], [data-testid="card.wrapper"], [data-testid="tweetPhoto"]';
    function isPromoted(a) {
      var spans = a.querySelectorAll('span');
      for (var i = 0; i < spans.length; i++) {
        var sp = spans[i];
        if (sp.children.length) continue;
        if (!AD_LABEL.test(text(sp))) continue;
        // 除外は投稿の内側の要素だけで見る（投稿全体を包む外側の要素で、本物のラベルまで除外しないため）
        var ig = sp.closest(AD_IGNORE);
        if (ig && ig !== a && a.contains(ig)) continue;
        // 引用された投稿の中のラベルは、外側の投稿のものではない
        if (sp.closest('article') !== a) continue;
        return true;
      }
      return false;
    }
    rule('X-3', null, function () {
      each('[data-slite-x3]', function (cell) {
        var art = cell.querySelector('article');
        if (art && isPromoted(art)) return;
        cell.removeAttribute('data-slite-x3');
        cell.style.removeProperty('display');
      });
      each('article', function (a) {
        if (a.parentElement && a.parentElement.closest('article')) return; // 引用された投稿は外側で判定する
        if (!isPromoted(a)) return;
        var cell = a.closest('[data-testid="cellInnerDiv"]') || a;
        cell.setAttribute('data-slite-x3', '1');
        hide(cell);
      });
    });

    // ---------- X-4: メディアビューアの巡回停止（固定、VIEWER_FIX.md） ----------
    // ビューアは開いた投稿のメディアだけを見る場所にする。同じ投稿の2枚目以降は見られる。
    // Kotlin 側（MainActivity.handleXNavigation）は URL が変わった後に戻すだけなので、ページの中で起きる
    // 「動画が終わったら次へ」「スクロールで次へ」は止められなかった。ここでは遷移の発生側を止める。
    // 要素を隠す・動かす処理は入れない（UPLOAD_FIX.md 症状2 の白崩れ修正と干渉させないため）。
    // 1. 別の投稿のメディアへ移る pushState / replaceState を通さず、ページを今の URL に合わせ直す
    // 2. ビューア表示中は、動画の ended をページに渡さない（終わった所で止まる。再生ボタンで最初から見られる）
    // 3. 動画ビューアでは、縦のスワイプ（次の動画へのスクロール）をページに渡さない。横のスワイプ（同じ投稿の
    //    2枚目以降）、2本指の拡大、コメント欄など動画を含まない枠の中のスクロールは止めない
    if (on('X-4')) (function () {
      try {
        var MEDIA = /\/status\/([^\/]+)\/(photo|video)\/\d+/;
        var STATUS = /\/status\/([^\/]+)/;
        var VIDEO_VIEWER = /\/status\/[^\/]+\/video\/\d+/;
        function pathOf(u) { try { return new URL(String(u), location.href).pathname; } catch (e) { return ''; } }
        function match(re, p) { var m = re.exec(p); return m ? m[1] : null; }
        // 今開いているビューアの投稿 id。ビューアでなければ null
        function viewerId() { return match(MEDIA, location.pathname); }

        // 1. 履歴の書き換え。止めた時は URL を変えず、popstate でページの表示を今の URL（開いた1件）へ戻す
        function resync() {
          setTimeout(function () {
            try { window.dispatchEvent(new PopStateEvent('popstate', { state: history.state })); } catch (e) {}
          }, 0);
        }
        function guard(orig, isReplace) {
          return function (state, title, url) {
            try {
              var from = viewerId();
              if (from && url != null) {
                var p = pathOf(url);
                var to = match(MEDIA, p);
                var st = match(STATUS, p);
                // 別の投稿のメディアへ移る。replace（その場の差し替え）なら、別の投稿そのものへ移るのも止める
                if ((to && to !== from) || (!to && isReplace && st && st !== from)) {
                  resync();
                  return;
                }
              }
            } catch (e) { /* フェイルオープン */ }
            return orig.apply(this, arguments);
          };
        }
        var H = History.prototype;
        H.pushState = guard(H.pushState, false);
        H.replaceState = guard(H.replaceState, true);

        // 2. 動画の終了。window の capture で止めると、動画要素に付いた X の処理まで届かない
        window.addEventListener('ended', function (e) {
          try {
            if (!viewerId() || !e.target || e.target.tagName !== 'VIDEO') return;
            e.stopImmediatePropagation();
            e.stopPropagation();
          } catch (err) {}
        }, true);

        // 3. 縦のスワイプ。最初の動き（6px 以上）で縦か横かを決め、縦ならその指の動きを最後まで渡さない。
        //    指を離すイベントは渡す（X 側の押下状態を残さないため）
        var g = null; // { x, y, scroller, decided, block }
        function verticalScroller(el) {
          for (; el && el !== document.documentElement; el = el.parentElement) {
            if (el.nodeType !== 1) continue;
            var oy = getComputedStyle(el).overflowY;
            if ((oy === 'auto' || oy === 'scroll') && el.scrollHeight > el.clientHeight + 1) return el;
          }
          return document.scrollingElement || document.documentElement;
        }
        function start(x, y, target) {
          g = null;
          if (!VIDEO_VIEWER.test(location.pathname)) return;
          if (target && target.closest && target.closest('input, textarea, select, [contenteditable="true"]')) return;
          var sc = verticalScroller(target);
          // 動画を含まない枠（コメント欄・本文など）の中のスクロールは止めない
          if (sc && !sc.querySelector('video')) return;
          g = { x: x, y: y, scroller: sc, decided: false, block: false };
        }
        function move(e, x, y) {
          if (!g) return;
          if (!g.decided) {
            var dx = x - g.x, dy = y - g.y;
            if (Math.max(Math.abs(dx), Math.abs(dy)) < 6) return;
            g.decided = true;
            // 下向き（指を下へ）で、上にもう戻れない時は通す（下スワイプで閉じる操作のため）
            var atTop = !g.scroller || g.scroller.scrollTop <= 0;
            g.block = Math.abs(dy) > Math.abs(dx) && !(dy > 0 && atTop);
          }
          if (!g.block) return;
          if (e.cancelable) e.preventDefault();
          e.stopImmediatePropagation();
          e.stopPropagation();
        }
        function end() { g = null; }
        window.addEventListener('touchstart', function (e) {
          try {
            if (e.touches.length !== 1) { g = null; return; }
            start(e.touches[0].clientX, e.touches[0].clientY, e.target);
          } catch (err) { g = null; }
        }, { capture: true, passive: true });
        window.addEventListener('touchmove', function (e) {
          try {
            if (e.touches.length !== 1) { g = null; return; } // 2本指（拡大）は止めない
            move(e, e.touches[0].clientX, e.touches[0].clientY);
          } catch (err) {}
        }, { capture: true, passive: false });
        // pointermove は touchmove より先に届くので、こちらでも同じ判定をする（スクロール自体は touchmove 側で止まる）
        window.addEventListener('pointermove', function (e) {
          try {
            if (e.pointerType !== 'touch') return;
            move(e, e.clientX, e.clientY);
          } catch (err) {}
        }, true);
        window.addEventListener('touchend', end, true);
        window.addEventListener('touchcancel', end, true);
      } catch (e) { /* フェイルオープン */ }
    })();

    // ---------- 適用 ----------
    if (cssRules.length) {
      try {
        var s = document.createElement('style');
        s.id = 'slite-x';
        s.textContent = cssRules.join('\n');
        (document.head || document.documentElement).appendChild(s);
      } catch (e) { /* フェイルオープン */ }
    }
    function runDom() {
      for (var i = 0; i < domRules.length; i++) {
        try { domRules[i].fn(); } catch (e) { /* フェイルオープン: そのルールだけ何もしない */ }
      }
    }
    var scheduled = false;
    function schedule() {
      if (scheduled) return;
      scheduled = true;
      requestAnimationFrame(function () { scheduled = false; runDom(); });
    }
    if (domRules.length) {
      new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
      runDom();
    }
  } catch (e) { /* フェイルオープン */ }
})();
