// SocialLite（自分用） YouTube 非表示ルール（SPEC §3・§6）
// - 設定は Kotlin 側が先に window.__SLITE__ = { active: { "YT-1": true, ... } } として渡す（§6-4）
// - 各ルールは項目 ID と 1 対 1。ID はコメントと rule() の第1引数に書く（§6-2）
// - 遷移制御（YT-4, YT-5 と、YT-6 の「次の Shorts への遷移」）は Kotlin の WebViewClient 側（§6-5）
// - どのルールも失敗したら何もしない（フェイルオープン、§6-6・§8-3）
// セレクタが壊れたら、このファイルの該当 ID のブロックだけを直す（README「セレクタの直し方」）
(function () {
  try {
    if (window.__SLITE_YT__) return;
    if (!/(^|\.)youtube\.com$/.test(location.hostname)) return;
    window.__SLITE_YT__ = true;

    var active = (window.__SLITE__ && window.__SLITE__.active) || {};
    var cssRules = [];  // 起動時に1回だけ <style> にまとめる
    var domRules = [];  // DOM 変化のたびに走らせる

    function on(id) { return active[id] === true; }
    function rule(id, cssText, domFn) {
      if (!on(id)) return;
      if (cssText) cssRules.push('/* ' + id + ' */\n' + cssText);
      if (domFn) domRules.push({ id: id, fn: domFn });
    }
    function hide(el) { if (el && el.style.display !== 'none') el.style.setProperty('display', 'none', 'important'); }
    function each(sel, fn) { document.querySelectorAll(sel).forEach(fn); }
    function hasShortsLink(el) { return !!el.querySelector('a[href^="/shorts/"], a[href*="youtube.com/shorts/"]'); }
    function path() { return location.pathname; }

    // ---------- YT-1: Shorts タブ（固定） ----------
    rule('YT-1',
      'ytm-pivot-bar-item-renderer:has(.pivot-shorts),\n' +
      'ytm-pivot-bar-item-renderer:has(a[href^="/shorts"]),\n' +
      'ytd-guide-entry-renderer:has(a[href^="/shorts"]),\n' +
      'ytd-mini-guide-entry-renderer:has(a[href^="/shorts"]) { display:none !important; }',
      function () {
        each('ytm-pivot-bar-item-renderer, ytd-guide-entry-renderer, ytd-mini-guide-entry-renderer', function (el) {
          if (el.querySelector('.pivot-shorts, a[href^="/shorts"]')) hide(el);
        });
      });

    // ---------- YT-2: Shorts 棚（ホーム・チャンネル・検索結果、固定） ----------
    rule('YT-2',
      'ytm-reel-shelf-renderer, ytd-reel-shelf-renderer,\n' +
      'ytm-rich-shelf-renderer[is-shorts], ytd-rich-shelf-renderer[is-shorts] { display:none !important; }',
      function () {
        // 新しい棚（grid-shelf-view-model など）は Shorts 用のタグ名が無いので、中身で判定する
        each('grid-shelf-view-model, ytm-rich-section-renderer, ytd-rich-section-renderer, ytm-shelf-renderer', function (el) {
          if (el.querySelector('ytm-shorts-lockup-view-model, ytm-shorts-lockup-view-model-v2, ytd-reel-item-renderer, ytm-reel-item-renderer')) hide(el);
        });
      });

    // ---------- YT-3: 検索結果・チャンネルページ内の Shorts カード ----------
    rule('YT-3',
      'ytm-shorts-lockup-view-model, ytm-shorts-lockup-view-model-v2,\n' +
      'ytm-reel-item-renderer, ytd-reel-item-renderer { display:none !important; }',
      function () {
        each('ytm-video-with-context-renderer, ytm-compact-video-renderer, ytm-rich-item-renderer,' +
             'ytd-video-renderer, ytd-grid-video-renderer, ytd-rich-item-renderer', function (el) {
          if (hasShortsLink(el)) hide(el);
        });
      });

    // YT-4・YT-5: 遷移制御のみ（Kotlin 側 MainActivity.handleYouTubeNavigation）。このファイルには無い

    // ---------- YT-6: 許可した1本でもループ再生しない ----------
    // 次の Shorts への遷移は Kotlin 側で止める。ここでは同じ1本の繰り返し再生だけを止める
    rule('YT-6', null, function () {
      if (path().indexOf('/shorts/') !== 0) return;
      each('video', function (v) {
        if (v.loop) v.loop = false;
        v.removeAttribute('loop');
        if (!v.__sliteYT6) {
          v.__sliteYT6 = true;
          v.addEventListener('ended', function () { try { v.pause(); } catch (e) {} });
          // YouTube は ended を出さずに先頭へ戻すことがあるため、終端付近で止める
          v.addEventListener('timeupdate', function () {
            try { if (v.duration && v.currentTime >= v.duration - 0.3) v.pause(); } catch (e) {}
          });
        }
      });
    });

    // ---------- YT-7: ホームのおすすめ（トグル） ----------
    // ホーム（/）だけを空にする。/feed/subscriptions や検索は対象外
    rule('YT-7',
      'html[data-slite-home="1"] ytm-browse ytm-rich-grid-renderer,\n' +
      'html[data-slite-home="1"] ytm-browse ytm-section-list-renderer,\n' +
      'html[data-slite-home="1"] ytd-browse[page-subtype="home"] ytd-rich-grid-renderer { display:none !important; }',
      function () {
        var home = path() === '/' ? '1' : '0';
        if (document.documentElement.getAttribute('data-slite-home') !== home) {
          document.documentElement.setAttribute('data-slite-home', home);
        }
      });

    // ---------- YT-8: Up Next / 関連動画（トグル） ----------
    rule('YT-8',
      'ytm-watch-next-secondary-results-renderer, ytd-watch-next-secondary-results-renderer,\n' +
      'ytm-item-section-renderer[section-identifier="related-items"],\n' +
      'ytm-single-column-watch-next-results-renderer ytm-item-section-renderer[data-content-type="related"] { display:none !important; }',
      null);

    // ---------- YT-9: 終了画面（YT-8 と同じトグル） ----------
    rule('YT-9',
      '.ytp-endscreen-content, .ytp-ce-element, .ytp-autonav-endscreen,\n' +
      '.ytp-autonav-endscreen-countdown-overlay, .ytp-videowall-still,\n' +
      '.ytm-autonav-bar, ytm-autonav-endscreen-renderer { display:none !important; }',
      null);

    // ---------- YT-10: コメント欄（トグル、既定 OFF） ----------
    rule('YT-10',
      'ytd-comments, #comments, ytm-comment-section-renderer,\n' +
      'ytm-comments-entry-point-header-renderer,\n' +
      'ytm-item-section-renderer[section-identifier="comments-entry-point"],\n' +
      'ytm-engagement-panel-section-list-renderer[panel-target-id="engagement-panel-comments-section"] { display:none !important; }',
      null);

    // ---------- YT-11: フィード内自動再生（インライン再生）の停止（トグル） ----------
    rule('YT-11',
      'ytm-inline-playback-renderer, #inline-preview-player, ytd-video-preview,\n' +
      'ytm-video-preview { display:none !important; }',
      function () {
        each('video', stopInline);
        if (!window.__sliteYT11) {
          window.__sliteYT11 = true;
          // DOM が変わらずに再生だけ始まる場合に備えて play を捕まえる（play はバブルしないので capture）
          document.addEventListener('play', function (ev) { try { stopInline(ev.target); } catch (e) {} }, true);
        }
      });
    // 視聴ページ以外で再生中の動画はインライン再生とみなして止める（ミニプレーヤーは除く）
    function stopInline(v) {
      if (!v || v.tagName !== 'VIDEO' || v.paused) return;
      var p = path();
      if (p === '/watch' || p.indexOf('/shorts/') === 0 || p.indexOf('/live/') === 0) return;
      if (v.closest && v.closest('ytm-miniplayer, ytm-mini-player, ytd-miniplayer')) return;
      try { v.pause(); } catch (e) {}
    }

    // ---------- YT-12: 視聴ページのヘッダー帯（固定） ----------
    // SPA 遷移で同じヘッダーを再利用するため、非表示は /watch の間だけ CSS で行う。
    rule('YT-12',
      'html[data-slite-watch] :is(ytm-mobile-topbar-renderer, .mobile-topbar-header-background, ' +
      'ytd-app #masthead-container, ytd-masthead, [data-slite-topbar]) { display:none !important; }\n' +
      'html[data-slite-watch]:not([data-slite-mini],[data-slite-pip],:has(:fullscreen)) ' +
      '[data-slite-watch-player] { top:0 !important; }\n' +
      // 2026-12-18 実機特定: 小窓往復後 YouTube 自身の slot-open が外れず translateY(-48px) が残り、
      // タイトルが動画へめり込む。視聴ページではそのずらしを打ち消す（CDPで正常化を実機確認済み）
      'html[data-slite-watch] .related-chips-slot-wrapper.slot-open { transform:none !important; }',
      function () {
        var watch = path() === '/watch';
        document.documentElement.toggleAttribute('data-slite-watch', watch);
        if (!watch) {
          alignWatchPlayer(false);
          each('[data-slite-topbar]', function (el) { el.removeAttribute('data-slite-topbar'); });
          return;
        }
        // 名前が変わった場合も上端固定のヘッダーを拾う。プレイヤーを含む親は隠さない。
        each('header, [role="banner"], ytm-app > #header, ytm-app > div, body > div', function (el) {
          if (el.hasAttribute('data-slite-topbar')) return;
          if (!el.matches('header, [role="banner"], #header') &&
              !el.querySelector('ytm-mobile-topbar-renderer, header, [role="banner"], a[href="/"]')) return;
          var style = getComputedStyle(el);
          if ((style.position !== 'fixed' && style.position !== 'sticky') || style.top !== '0px') return;
          if (el.closest('#player, #movie_player, ytm-player, ytd-player, [role="dialog"]') ||
              el.querySelector('video, #player, #movie_player, ytm-player, ytd-player, main')) return;
          el.setAttribute('data-slite-topbar', '');
        });
        alignWatchPlayer(true);
      });

    // 帯の分だけ本文が上がっても fixed / sticky の top は自動では縮まない。
    // 動画自体や本文の余白には触れず、上端に固定された動画枠だけを合わせる。
    function alignWatchPlayer(watch) {
      var root = document.documentElement;
      if (watch && (document.fullscreenElement || root.matches('[data-slite-mini],[data-slite-pip]'))) return;
      var player = null;
      if (watch && location.hostname === 'm.youtube.com') {
        each('video', function (video) {
          if (player || video.closest('ytm-miniplayer, ytm-mini-player, [role="dialog"]')) return;
          for (var el = video.parentElement; el && el !== document.body; el = el.parentElement) {
            var style = getComputedStyle(el);
            if (style.position !== 'fixed' && style.position !== 'sticky') continue;
            var box = el.getBoundingClientRect();
            var top = parseFloat(style.top);
            // 全画面のラッパー、小窓、上端から離れた要素は対象外。
            if (box.width >= root.clientWidth * 0.9 && box.height > 0 && box.height < innerHeight &&
                top >= 0 && top <= 80 && Math.abs(box.top - top) < 2 &&
                (top > 0 || el.hasAttribute('data-slite-watch-player'))) player = el;
            break;
          }
        });
      }
      each('[data-slite-watch-player]', function (el) {
        if (el !== player) el.removeAttribute('data-slite-watch-player');
      });
      if (player && !player.hasAttribute('data-slite-watch-player')) player.setAttribute('data-slite-watch-player', '');
    }
    if (on('YT-12')) {
      window.addEventListener('resize', schedule);
      document.addEventListener('fullscreenchange', schedule);
      document.addEventListener('loadedmetadata', schedule, true);
    }

    var metadata = 'ytm-slim-video-metadata-renderer, ytm-slim-video-metadata-section-renderer, ytm-video-metadata-renderer, ' +
      'ytm-watch-metadata, ytd-watch-metadata, .slim-video-metadata, #above-the-fold';
    var watchRoot = 'ytm-watch, ytm-single-column-watch-next-results-renderer, ytd-watch-flexy #primary';
    var titleBlock = 'ytm-slim-video-information-renderer, .slim-video-information, ' +
      '.slim-video-metadata-title, .slim-video-information-title, #title, h1, [role="heading"][aria-level="1"]';
    var boundary = 'video, #player, #movie_player, ytm-player, ytd-player, ' +
      'ytm-comment-section-renderer, ytd-comments, ytm-comment-thread-renderer, ytd-comment-thread-renderer, ' +
      'ytm-engagement-panel-section-list-renderer, ytd-engagement-panel-section-list-renderer, ' +
      '[role="dialog"], ytm-live-chat-frame, ytd-live-chat-frame, ytm-playlist-panel-renderer, ' +
      'ytm-compact-video-renderer, ytm-video-with-context-renderer, ytm-rich-item-renderer, ' +
      'ytm-reel-shelf-renderer, ytd-compact-video-renderer, [section-identifier="related-items"]';
    function watchTitle() {
      var scope = document.querySelector(metadata) || document.querySelector(watchRoot) || document.querySelector('ytm-app');
      if (!scope) return null;
      var title = scope.querySelector('h2.ytVideoMetadataViewModelTitle, .slim-video-information-title, .slim-video-metadata-title, h1') ||
        scope.querySelector(titleBlock);
      return title && !title.closest(boundary) ? title : null;
    }

    // WATCHFIX3: 小窓中の resize は解除後の配置を保証しない。通常表示で再計測する。
    var restoredUrl, wasAtTop, adjusted, offset = 0, transition = 0;
    var measuredVideo, sizeObserver;
    function observeVideo(video) {
      if (measuredVideo === video || !window.ResizeObserver) return;
      if (!sizeObserver) sizeObserver = new ResizeObserver(schedule);
      sizeObserver.disconnect();
      measuredVideo = video;
      if (video) sizeObserver.observe(video);
    }
    function clearOffset() {
      if (adjusted) adjusted.style.removeProperty('--slite-title-margin');
      adjusted = null;
      offset = 0;
    }
    function alignTitle() {
      if (!restoredUrl) return;
      if (location.href !== restoredUrl || path() !== '/watch') {
        restoredUrl = null;
        observeVideo(null);
        return clearOffset();
      }
      if (document.fullscreenElement || document.documentElement.matches('[data-slite-mini],[data-slite-pip]')) return;
      var title = watchTitle();
      if (title !== adjusted) clearOffset();
      if (!title || scrollY > 1 || !title.offsetHeight) return;
      var video = document.querySelector('body > .player-container.sticky-player') ||
        document.querySelector('#movie_player video, #player video, ytm-player video') ||
        document.querySelector('video');
      observeVideo(video);
      if (!video) return;
      var box = video.getBoundingClientRect();
      if (box.width < document.documentElement.clientWidth * 0.85 || box.height <= 0 ||
          box.bottom >= innerHeight || box.top < -2) return;
      var rect = title.getBoundingClientRect();
      var needed = Math.ceil(box.bottom - rect.top + offset);
      if (needed <= 0 || needed > Math.max(96, rect.height)) return clearOffset();
      if (needed === offset) return;
      clearOffset();
      adjusted = title;
      offset = needed;
      title.style.setProperty('--slite-title-margin', (parseFloat(getComputedStyle(title).marginTop) || 0) + needed + 'px');
    }
    if (on('YT-12')) {
      cssRules.push('html[data-slite-watch]:not([data-slite-mini],[data-slite-pip],:has(:fullscreen)) ' +
        '[style*="--slite-title-margin"] { margin-top:var(--slite-title-margin) !important; }');
      window.addEventListener('slite-video-enter', function () {
        transition++;
        wasAtTop = scrollY <= 1;
        restoredUrl = null;
        observeVideo(null);
        clearOffset();
      });
      window.addEventListener('slite-video-exit', function () {
        var url = location.href, token = ++transition;
        if (path() !== '/watch') return;
        clearOffset();
        restoredUrl = url;
        schedule();
        var refreshed = false;
        function refresh() {
          if (token !== transition || location.href !== url || document.fullscreenElement ||
              document.documentElement.matches('[data-slite-mini],[data-slite-pip]')) return;
          if (!refreshed) {
            refreshed = true;
            if (wasAtTop && scrollY > 0) window.scrollTo({top: 0, behavior: 'instant'});
            wasAtTop = false;
            window.dispatchEvent(new Event('resize'));
          }
          alignWatchPlayer(true);
          alignTitle();
        }
        requestAnimationFrame(function () { requestAnimationFrame(refresh); });
        // WebView の再表示中は描画フレームが保留される場合がある。
        setTimeout(refresh, 100);
        setTimeout(refresh, 350);
      });
      window.addEventListener('scroll', function () {
        if (restoredUrl && scrollY <= 1) schedule();
      }, {passive:true});
      domRules.push({id:'YT-12', fn:alignTitle});
    }

    // YT-13: タイトルと操作列は兄弟。コメント予告は別の lazy-list にある。
    rule('YT-13', '[data-slite-watch-info] { display:none !important; }', function () {
      var targets = new Set(), hits = new Set();
      var watch = path() === '/watch' || path().indexOf('/live/') === 0;
      var protectedArea = boundary + ', #comments, .player-container, ytm-video-renderer, ytm-channel-renderer';
      function mark(selector, label) {
        each(selector, function (el) {
          for (var parent = el.parentElement; parent; parent = parent.parentElement) {
            if (targets.has(parent)) return;
          }
          if (el.closest(protectedArea) || el.querySelector(protectedArea + ', h1, .ytVideoMetadataViewModelTitle, yt-video-metadata-view-model')) return;
          // 2026-12-18 実機: カルーセルにはコメント予告と概要文(yt-text-carousel-item)が同居するため、
          // 「全項目がコメント予告」条件では器が残った。YT-13 は情報エリアごと消す仕様なので器を対象にする
          targets.add(el);
          hits.add(label);
        });
      }
      if (watch) {
        mark('yt-compactify-video-action-bar-view-model', '外枠 チャンネル・登録・操作');
        mark('ytm-item-section-renderer.single-column-watch-next-modern-panels',
          '外枠 コメント・概要パネル');
        mark('yt-video-metadata-carousel-view-model',
          '外枠 コメント予告');
        // タイトル下の @チャンネル・視聴回数行: タイトルと同じ器の兄弟だけを消す（タイトルは残す）
        each('yt-video-metadata-view-model .ytVideoMetadataViewModelContent > *', function (el) {
          if (el.matches('.ytVideoMetadataViewModelTitle') ||
              el.querySelector('.ytVideoMetadataViewModelTitle, h1, h2')) return;
          if (el.closest(protectedArea) || el.querySelector(protectedArea)) return;
          targets.add(el);
          hits.add('個別 チャンネル・視聴回数行');
        });
        // タイトルの検出に依存せず、外枠のない部分を個別に拾う。
        mark('yt-compact-channel-bar-view-model, yt-channel-bar-header-view-model, ytm-slim-owner-renderer, .ytCompactifyVideoActionBarViewModelChannelBarContainer', '個別 チャンネル');
        mark('yt-subscribe-button-view-model, ytm-subscribe-button-renderer, subscribe-button-view-model', '個別 登録');
        mark('.ytCompactifyVideoActionBarViewModelActionButtons, .ytCompactifyVideoActionBarViewModelActionButton, ytm-slim-video-action-bar-renderer', '個別 操作');
        mark('yt-comment-teaser-carousel-item-view-model, comments-entry-point-teaser-view-model, ' +
          'ytm-comments-entry-point-header-renderer, comments-entry-point-header-view-model, ' +
          'ytm-comments-entry-point-renderer, ytm-comments-entry-point-teaser-renderer, [section-identifier="comments-entry-point"]', '個別 コメント予告');
      }
      each('[data-slite-watch-info]', function (el) {
        if (!targets.has(el)) el.removeAttribute('data-slite-watch-info');
      });
      targets.forEach(function (el) {
        if (!el.hasAttribute('data-slite-watch-info')) el.setAttribute('data-slite-watch-info', '');
      });
      window.__SLITE_YT13_RESULT__ = !watch ? '視聴ページ外' :
        (targets.size ? Array.from(hits).join(' / ') : '該当なし（0件）');
    });
    if (on('YT-12') || on('YT-13')) {
      window.addEventListener('popstate', schedule);
      document.addEventListener('yt-navigate-finish', schedule);
    }

    // ---------- 適用 ----------
    if (cssRules.length) {
      try {
        var s = document.createElement('style');
        s.id = 'slite-yt';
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
