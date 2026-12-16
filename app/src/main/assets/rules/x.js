// SocialLite（自分用） X 非表示ルール（SPEC §4・§6）
// - 設定は Kotlin 側が先に window.__SLITE__ = { active: { "X-1": true, ... } } として渡す（§6-4）
// - 各ルールは項目 ID と 1 対 1。ID はコメントと rule() の第1引数に書く（§6-2）
// - X-4（メディアビューアの巡回停止）は遷移制御。URL の判定は Kotlin の WebViewClient 側（§6-5）、
//   ページの中で起きる遷移（動画終了後・スクロール）を止める処理は x4.js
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

    // X-4 は document start でも実行するため x4.js に分離。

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
