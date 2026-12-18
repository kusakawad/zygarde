package ai.muse.sociallite

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioAttributes
import android.media.AudioManager
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.graphics.Color
import android.graphics.Outline
import android.view.Gravity
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.view.autofill.AutofillManager
import android.webkit.MimeTypeMap
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.widget.FrameLayout
import android.widget.ImageButton
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.PopupMenu
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.graphics.Insets
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle

class MainActivity : AppCompatActivity() {

    private lateinit var webYT: YouTubeWebView
    private var openingSettings = false

    private inner class YouTubeWebView : WebView(this@MainActivity) {
        private var visibilityDeferred = false

        override fun onWindowVisibilityChanged(visibility: Int) {
            // タブ自体の非表示は変更せず、再生中のウィンドウ非表示だけを保留する。
            visibilityDeferred = visibility != View.VISIBLE && this.visibility == View.VISIBLE &&
                !openingSettings && !isFinishing && !isDestroyed && !isInPipMode() &&
                (current == "yt" || miniActive) && ytRegularVideoPlaying()
            super.onWindowVisibilityChanged(if (visibilityDeferred) View.VISIBLE else visibility)
        }

        fun releaseDeferredVisibility() {
            if (!visibilityDeferred) return
            visibilityDeferred = false
            super.onWindowVisibilityChanged(windowVisibility)
        }
    }
    private lateinit var webX: WebView
    private var current = "yt"

    // ---------- 複数プロファイル（ACCOUNTS.md） ----------
    /** WebView を入れる領域。WebView はプロファイルを切り替えるたびに作り直してここの先頭に入れる。 */
    private lateinit var webArea: FrameLayout
    /** 今の X の WebView が使っているプロファイル（0〜2）。YouTube は常に既定のプロファイル（PROFILE_SPLIT.md）。 */
    private var activeProfile = 0
    /** 今の全画面・ファイル選択がどちらの WebView から来たか。X のプロファイル切替で、X 側の分だけ閉じるため。 */
    private var fullscreenService: Service? = null
    private var fileChooserService: Service? = null
    /** ログイン画面にいたか（ログインを終えた時に Autofill の保存提案を出すため）。WebView ごとに持つ。 */
    private val onLoginPage = HashMap<WebView, Boolean>()

    /** YT-5: 外部リンクから来た Shorts の ID。アプリを離れるか通常動画へ移ったら失効する。 */
    private var allowedShortsId: String? = null

    /** 設定を読み込んだ時点の Prefs.version。変わっていたときだけ再読み込みする（§5）。 */
    private var loadedVersion = -1

    /** 直前に表示していた URL（X-4 の判定に使う）。 */
    private var lastUrlX: String? = null
    /** lastUrlX を記録した時の、X の WebView の履歴位置（X-4 で push / replace / 戻るを見分ける）。不明なら -1。 */
    private var lastIndexX = -1

    // ---------- ファイル選択（UPLOAD_FIX.md） ----------
    /** ページの <input type="file"> に結果を返すコールバック。選択画面を開いていなければ null。 */
    private var fileCallback: ValueCallback<Array<Uri>>? = null

    /** 画像・動画だけを選ぶ時はシステムの写真ピッカー（Photo Picker）を使う。権限は要らない。 */
    private val pickOneMedia = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        deliverFiles(uri?.let { arrayOf(it) })
    }
    /** X は1回の投稿に4枚まで。ピッカー側でも4件までに絞る。 */
    private val pickManyMediaX = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(X_MAX_MEDIA)) { uris ->
        deliverFiles(uris.takeIf { it.isNotEmpty() }?.toTypedArray())
    }
    private val pickManyMedia = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        deliverFiles(uris.takeIf { it.isNotEmpty() }?.toTypedArray())
    }
    /** 画像・動画以外も受け付ける欄は、ファイル選択（ACTION_GET_CONTENT）を開く。 */
    private val pickDocument = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        deliverFiles(if (res.resultCode == Activity.RESULT_OK) urisFrom(res.data) else null)
    }

    // ---------- PiP（PIP.md） ----------
    /** YouTube の WebView で動画が再生中か（ページ側のスクリプトが知らせる）。 */
    private var ytPlaying = false
    // 音量キーの対象だけを指定する。WebView の出力やフォーカスは変更しない。
    private val videoVolumeStream = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
        .build().volumeControlStream
    /** 再生中の動画がミニプレーヤー内か（視聴ページ以外でも PiP の対象にする）。 */
    private var ytInMiniplayer = false
    private var ytVideoW = 0
    private var ytVideoH = 0
    /** 端末が PiP に対応しているか。非対応なら PiP まわりは何もしない（通常動作のまま）。 */
    private var pipSupported = false
    /**
     * onUserLeaveHint で「アプリを離れる」と分かったが、PiP に入るため YT-5 の失効を保留している状態。
     * PiP に入れなかった（onStop まで PiP にならなかった）時や、小窓を閉じた時に失効させる。
     */
    private var leaveDeferredForPip = false
    private var pipReceiverRegistered = false
    /**
     * PiP 用の表示（動画だけを小窓いっぱいに出し、ページのほかの要素を隠す）を入れているか（WHITE_FIX.md）。
     * PiP に入る直前から PiP を抜けるまで true。全画面から入った時は使わない（全画面の動画がそのまま小窓に出るため）。
     */
    private var pipViewActive = false
    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == ACTION_PIP_TOGGLE) webYT.evaluateJavascript(JS_TOGGLE_PLAY, null)
        }
    }

    // ---------- 全画面（FULLSCREEN.md） ----------
    /** WebView から渡された全画面用のビュー（動画）。全画面でなければ null。 */
    private var fullscreenView: View? = null
    /** 全画面用のビューを載せる黒い入れ物。DecorView の最前面に重ねる。 */
    private var fullscreenContainer: FrameLayout? = null
    private var fullscreenCallback: WebChromeClient.CustomViewCallback? = null
    /** 全画面に入る前のノッチ（カットアウト）の扱い。抜ける時に戻す。 */
    private var savedCutoutMode = 0

    private val isFullscreen get() = fullscreenView != null

    // ---------- アプリ内ミニプレーヤー（MINIPLAYER.md） ----------
    /** X 表示中に、YouTube の WebView を右下の小窓として重ねているか。 */
    private var miniActive = false
    /** 小窓の操作を受ける透明な層（タップ・ドラッグ・ピンチ、簡易コントローラー）。 */
    private lateinit var miniOverlay: View
    /** ドラッグ・ピンチで動かした量（右下の既定位置からのずれ）。次に小窓にした時も同じ位置に出す。 */
    private var miniDx = 0f
    private var miniDy = 0f
    /**
     * ミニプレーヤーのままシステム PiP に入ったので、YouTube の WebView を一時的に全面の大きさに戻しているか（FIX2.md 修正2）。
     * miniActive は true のまま。PiP から大きい表示に戻ったら、小窓の大きさ・位置に戻す。
     */
    private var miniHeldForPip = false
    /**
     * ピンチで決めた小窓の幅（px、MINI_GESTURE.md 2）。0 は最小（192×108dp）。高さは幅から 16:9 で決める。
     * 使う時に今の表示領域の最大幅で丸めるので、回転で一時的に小さくなっても、元の向きに戻れば元の大きさで出る。
     * ドラッグ位置と同じく覚えておき、YouTube タブとの行き来や PiP からの復帰でも同じ大きさで出す（保存はしない）。
     */
    private var miniWidth = 0f
    /** ワンタップで出す簡易コントローラー（MINI_GESTURE.md 3）。小窓全体を覆う半透明の黒い層。 */
    private lateinit var miniControls: View
    private lateinit var miniPlayPause: ImageButton
    private val hideMiniControlsRunnable = Runnable { hideMiniControls() }
    /** 小窓の角を丸める。WebView の描画（動画を含む）をこの形で切り抜く。 */
    private val miniOutline = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, resources.getDimension(R.dimen.mini_radius))
        }
    }

    // 各サービスで元ページ＋子2枚。転送判定中だけ別に1枚まで。
    private data class ParentTab(val web: WebView, val url: String?, val index: Int)
    private val parents = Service.values().associateWith { mutableListOf<ParentTab>() }
    private val pending = mutableMapOf<Service, WebView>()

    private fun top(service: Service): WebView = if (service == Service.X) webX else webYT

    private fun dispose(web: WebView) {
        onLoginPage.remove(web)
        viewerScripts.remove(web)
        web.webChromeClient = null
        web.webViewClient = WebViewClient()
        web.stopLoading()
        webArea.removeView(web)
        web.destroy()
    }

    private fun clearTabs(service: Service) {
        pending.remove(service)?.let(::dispose)
        dispose(top(service))
        parents.getValue(service).apply {
            asReversed().forEach { dispose(it.web) }
            clear()
        }
    }

    private fun newTab(service: Service): WebView? {
        if (pending.containsKey(service) || isFullscreen || isInPipMode() ||
            current != (if (service == Service.X) "x" else "yt")) return null
        val child = if (service == Service.X) WebView(this) else YouTubeWebView()
        if (service == Service.X && !Profiles.apply(child, activeProfile)) {
            child.destroy()
            return null
        }
        pending[service] = child
        child.visibility = View.INVISIBLE
        setupWeb(child, service)
        webArea.addView(child, 0, FrameLayout.LayoutParams(-1, -1))
        // 空の window.open や応答のない遷移で次のリンクを塞がない。
        child.postDelayed({ discardPending(service, child) }, 30000)
        return child
    }

    private fun discardPending(service: Service, child: WebView) {
        if (pending[service] === child) {
            pending.remove(service)
            dispose(child)
        }
    }

    private fun selectTab(service: Service, tab: ParentTab) {
        val old = top(service)
        val visible = old.visibility
        old.visibility = View.GONE
        if (service == Service.X) {
            webX = tab.web
            lastUrlX = tab.url
            lastIndexX = tab.index
        } else {
            webYT.releaseDeferredVisibility()
            webYT = tab.web as YouTubeWebView
            ytPlaying = false
            ytInMiniplayer = false
            ytVideoW = 0
            ytVideoH = 0
            volumeControlStream = AudioManager.USE_DEFAULT_STREAM_TYPE
            updatePipUi()
        }
        tab.web.visibility = visible
        if (visible == View.VISIBLE) tab.web.requestFocus()
        if (service == Service.YOUTUBE) {
            webYT.evaluateJavascript("window.__SLITE_REFRESH_PLAYBACK__?.()", null)
        }
    }

    private fun commitTab(service: Service, web: WebView, url: String) {
        if (pending[service] !== web || url == "about:blank") return
        if ((isFullscreen && fullscreenService == service) ||
            (service == Service.YOUTUBE && (miniActive || pipViewActive || isInPipMode()))) {
            web.post { discardPending(service, web) }
            return
        }
        pending.remove(service)
        val old = top(service)
        old.evaluateJavascript(JS_PAUSE, null)
        val stack = parents.getValue(service)
        if (stack.size >= 2) dispose(stack.removeAt(1).web) // 最初のページを残す
        stack.add(ParentTab(old, lastUrlX, lastIndexX))
        selectTab(service, ParentTab(web, url, web.copyBackForwardList().currentIndex))
    }

    private fun closeTab(service: Service): Boolean {
        pending.remove(service)?.let { dispose(it); return true }
        val previous = parents.getValue(service).removeLastOrNull() ?: return false
        val old = top(service)
        if (fileChooserService == service) deliverFiles(null)
        if (service == Service.YOUTUBE && miniActive) closeMini(pause = true)
        selectTab(service, previous)
        if (service == Service.YOUTUBE && current == "yt") repairWatch()
        dispose(old)
        return true
    }

    private var lastOrientation = Configuration.ORIENTATION_UNDEFINED

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val previous = lastOrientation
        val next = newConfig.orientation
        if (next == previous || next == Configuration.ORIENTATION_UNDEFINED) return
        // 対象外の間も向きだけ更新し、復帰や手動解除を再突入の契機にしない。
        lastOrientation = next
        if (lifecycle.currentState != Lifecycle.State.RESUMED || openingSettings ||
            miniActive || pipViewActive || isInPipMode()) return
        if (next == Configuration.ORIENTATION_PORTRAIT) {
            if (isFullscreen) exitFullscreen()
            return
        }
        if (previous != Configuration.ORIENTATION_PORTRAIT ||
            next != Configuration.ORIENTATION_LANDSCAPE || isFullscreen) return
        val web = if (current == "yt") webYT else webX
        val url = web.url?.let { Uri.parse(it) } ?: return
        if (current == "yt") {
            if (!isYouTubeHost(url.host) || ytInMiniplayer ||
                (url.path != "/watch" && url.path?.startsWith("/live/") != true)) return
        } else if (!isXHost(url.host)) return
        web.evaluateJavascript(JS_ROTATE_FULLSCREEN, null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lastOrientation = resources.configuration.orientation
        setContentView(R.layout.activity_main)
        // debug ビルドだけ chrome://inspect でセレクタを調べられるようにする（README「セレクタの直し方」）
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) WebView.setWebContentsDebuggingEnabled(true)

        setupSystemBars()

        webArea = findViewById(R.id.webArea)
        // 端末の WebView がプロファイルに未対応なら、プロファイル1（既定）だけを使う
        activeProfile = if (Profiles.supported()) Prefs.profile(this) else 0
        createWebViews()
        // プロファイルを設定できずに既定へ戻った時は、保存する値も実際に合わせる
        if (activeProfile != Prefs.profile(this) && Profiles.supported()) Prefs.setProfile(this, activeProfile)
        updateProfileBadge()

        findViewById<View>(R.id.btnYT).setOnClickListener { show("yt") }
        val btnX = findViewById<View>(R.id.btnX)
        btnX.setOnClickListener { show("x") }
        // 長押しでプロファイル切替（ACCOUNTS.md 2）。true を返すので、長押しの後に通常のタップ（X 表示）は起きない
        btnX.setOnLongClickListener {
            showProfileMenu(it)
            true
        }
        findViewById<View>(R.id.btnSettings).setOnClickListener {
            // 設定画面へ行くのは「アプリを離れる」ではないので onUserLeaveHint を呼ばせない（YT-5）
            openingSettings = true
            var launched = false
            fun openSettings(result: String) {
                if (launched || isFinishing || isDestroyed) return
                launched = true
                startActivity(Intent(this, SettingsActivity::class.java)
                    .putExtra("yt13Result", result).addFlags(Intent.FLAG_ACTIVITY_NO_USER_ACTION))
            }
            if (!Prefs.ruleActive(this, "YT-13")) openSettings("OFF")
            else {
                webYT.postDelayed({ openSettings("取得タイムアウト") }, 400)
                webYT.evaluateJavascript("window.__SLITE_YT13_RESULT__", { value ->
                    openSettings(value?.takeIf { it.startsWith('"') }?.trim('"')?.take(180) ?: "未取得")
                })
            }
        }
        setupPip()
        setupMini()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // 全画面中の「戻る」は、ページを戻さずに全画面だけを抜ける
                if (isFullscreen) {
                    exitFullscreen()
                    return
                }
                val web = if (current == "yt") webYT else webX
                if (closeTab(if (current == "yt") Service.YOUTUBE else Service.X)) return
                if (web.canGoBack()) {
                    web.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })

        loadedVersion = Prefs.version(this)
        // リンクで起動した時は、そのリンクのタブで開く（TESTFIX.md 修正2）。もう一方のタブはホームを読む
        val incoming = linkFromIntent(intent)
        when {
            incoming != null && isYouTubeHost(incoming.host) -> {
                webX.loadUrl(X_HOME)
                openYouTubeLink(incoming)
            }
            incoming != null && isXHost(incoming.host) -> {
                webYT.loadUrl(YT_HOME)
                openXLink(incoming)
            }
            else -> {
                show("yt")
                webYT.loadUrl(YT_HOME)
                webX.loadUrl(X_HOME)
            }
        }
    }

    /** アプリを開いたままリンクが来た時（launchMode="singleTask"）。開いている画面のタブで開く。 */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val link = linkFromIntent(intent) ?: return
        when {
            isYouTubeHost(link.host) -> openYouTubeLink(link)
            isXHost(link.host) -> openXLink(link)
        }
    }

    // ---------- リンクの受け取り（TESTFIX.md 修正2） ----------

    /**
     * Intent から YouTube / X のリンクを取り出す。VIEW はその URL、SEND（共有）は本文の中の最初の URL。
     * YouTube / X 以外のリンクは null（何もしない）。
     */
    private fun linkFromIntent(intent: Intent?): Uri? {
        intent ?: return null
        val raw: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
                ?.let { URL_IN_TEXT.find(it)?.value }
                ?.let { Uri.parse(it) }
            else -> null
        }
        raw ?: return null
        return if (isYouTubeHost(raw.host) || isXHost(raw.host)) raw else null
    }

    /**
     * YouTube のリンクを YouTube タブで開く。外から来たリンクと、X のタブで押した YouTube のリンクの両方で使う。
     * Shorts なら YT-5 の「リンクで来た1本だけ許可」をその動画 ID で発動する（YT-5 が OFF なら許可しない）。
     * Shorts 以外なら前の許可は消す（別の通常動画へ移ったら失効する、SPEC YT-5）。
     */
    private fun openYouTubeLink(link: Uri) {
        pending.remove(Service.YOUTUBE)?.let(::dispose)
        val url = normalizeYouTube(link)
        allowedShortsId = if (Prefs.ruleActive(this, "YT-5")) shortsId(url) else null
        if (isFullscreen) exitFullscreen()
        show("yt")
        webYT.loadUrl(url.toString())
    }

    /** X のリンクを X タブで開く。 */
    private fun openXLink(link: Uri) {
        pending.remove(Service.X)?.let(::dispose)
        if (isFullscreen) exitFullscreen()
        show("x")
        webX.loadUrl(link.buildUpon().scheme("https").build().toString())
    }

    /**
     * ページ内で押されたリンクが YouTube 宛てなら、YouTube 用の URL にして返す。それ以外は null。
     * intent://（YouTube アプリで開くリンク）と vnd.youtube:（YouTube アプリ専用の形）も YouTube の URL に直す。
     */
    private fun youTubeLinkFrom(url: Uri): Uri? {
        return when (url.scheme?.lowercase()) {
            "http", "https" -> if (isYouTubeHost(url.host)) url else null
            "intent" -> try {
                val data = Intent.parseUri(url.toString(), Intent.URI_INTENT_SCHEME).data
                if (data != null && isYouTubeHost(data.host)) data else null
            } catch (_: Throwable) { null }
            "vnd.youtube" -> {
                val id = url.schemeSpecificPart?.trimStart('/')?.substringBefore('?')
                if (id.isNullOrEmpty()) null else Uri.parse("https://m.youtube.com/watch?v=$id")
            }
            else -> null
        }
    }

    private var resumedOnce = false

    override fun onResume() {
        super.onResume()
        openingSettings = false
        if (resumedOnce && current == "yt" && !isInPipMode()) repairWatch()
        resumedOnce = true
        // PiP に入らずに戻ってきた時（自動 PiP が始まらなかった等）は、PiP 用の表示を外す
        if (!isInPipMode()) removePipView()
        // 設定画面でプロファイルを切り替えた時は、X の WebView をそのプロファイルで作り直す（X の読み込みもここで行う）
        val p = if (Profiles.supported()) Prefs.profile(this) else 0
        if (p != activeProfile) {
            val v = Prefs.version(this)
            val settingsChanged = v != loadedVersion
            loadedVersion = v
            switchProfile(p)
            // YouTube は作り直さないので、同じ設定画面でルールやトグルも変えていたら YouTube だけ読み直して反映する
            if (settingsChanged) {
                if (miniActive) closeMini(pause = false)
                pending.remove(Service.YOUTUBE)?.let(::dispose)
                for (tab in parents.getValue(Service.YOUTUBE)) tab.web.reload()
                webYT.reload()
            }
            return
        }
        // 設定が変わったときだけ再適用する。タブ切替や復帰では再読み込みしない（§5）
        val v = Prefs.version(this)
        if (v != loadedVersion) {
            loadedVersion = v
            // 読み込み直すと再生は止まるので、ミニプレーヤーは閉じる
            if (miniActive) closeMini(pause = false)
            for (service in Service.values()) {
                pending.remove(service)?.let(::dispose)
                for (tab in parents.getValue(service)) {
                    if (service == Service.X) installViewerGuard(tab.web)
                    tab.web.reload()
                }
            }
            webYT.reload()
            installViewerGuard(webX)
            webX.reload()
        }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // PiP に入るための離脱では YT-5 の許可を失効させない（PIP.md 2）。
        // それ以外の離脱（通常のアプリ切替・背面化）は従来どおりここで失効させる
        if (isInPipMode()) return
        if (!openingSettings && pipEligible()) {
            leaveDeferredForPip = true
            // Android 12 以降も自動 PiP が働かず離脱通知が来た経路では明示的に要求する。
            if (!enterPip()) expireShortsAllowance()
        } else {
            // YT-5: アプリを離れたら許可は失効する
            expireShortsAllowance()
        }
    }

    override fun onStop() {
        super.onStop()
        // PiP に入るつもりで失効を保留したが、結局 PiP にならずに背面化した（PiP を無効にしている端末など）
        if (leaveDeferredForPip && !isInPipMode()) expireShortsAllowance()
        // PiP 用の表示を入れたのに PiP にならなかった時は、次に開いた時に備えて元の表示に戻す
        if (!isInPipMode()) removePipView()
    }

    override fun onDestroy() {
        if (::webYT.isInitialized) webYT.releaseDeferredVisibility()
        if (isFullscreen) exitFullscreen()
        deliverFiles(null)
        if (pipReceiverRegistered) {
            try { unregisterReceiver(pipReceiver) } catch (_: Throwable) {}
            pipReceiverRegistered = false
        }
        if (::webX.isInitialized) clearTabs(Service.X)
        if (::webYT.isInitialized) clearTabs(Service.YOUTUBE)
        super.onDestroy()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        // 小窓には WebView だけを出す。下部バーと小窓ボタンは隠し、戻ったら元に戻す（見た目は変えない）
        // 全画面から小窓に入った時は、小窓には全画面の動画がそのまま出る。戻った時も全画面のまま（下部バーは隠したまま）
        findViewById<View>(R.id.bottomBar).visibility = when {
            isInPictureInPictureMode -> View.GONE
            isFullscreen -> View.INVISIBLE
            else -> View.VISIBLE
        }
        if (isInPictureInPictureMode) {
            findViewById<View>(R.id.btnPip).visibility = View.GONE
            // 小窓ボタンから入った時・Android 11 以前で入った時も、ここで必ず動画だけの表示にする（何度呼んでも同じ）
            applyPipView()
            return
        }
        // PiP を抜けた（大きい表示に戻った・小窓を閉じた）。ページの表示を元に戻す
        removePipView()
        if (lifecycle.currentState == Lifecycle.State.CREATED) {
            // 小窓を閉じた（×ボタン・下へスワイプ）＝アプリを離れた。YT-5 を失効させ、音だけ残らないよう止める
            expireShortsAllowance()
            webYT.evaluateJavascript(JS_PAUSE, null)
            // ミニプレーヤーから入っていた時は、×ボタンと同じくミニプレーヤーも閉じる（止まった小窓だけが X の上に残らないように）
            if (miniActive) closeMini(pause = false)
            // 次にアプリを開いた時に、止まった動画の全画面だけが残らないよう全画面も抜ける
            if (isFullscreen) exitFullscreen()
        } else {
            // 小窓から大きい表示に戻った。再生はそのまま続いている
            leaveDeferredForPip = false
            // 全画面のまま小窓に入った時は、ステータスバー等を隠し直す
            if (isFullscreen) setSystemBarsHidden(true)
        }
        repairWatch()
        updatePipUi()
    }

    // PiP から X 上のミニプレイヤーへ戻る場合だけ、修復後に必要な印を付け直す。
    private fun repairWatch() {
        // JS_WATCH_REPAIR は /watch・/live だけで動くので、ほかのページの印は先に JS_VIDEO_RESET で消す。
        webYT.evaluateJavascript(JS_VIDEO_RESET + JS_WATCH_REPAIR + if (miniActive) JS_MINI_ON else "", null)
    }

    private fun expireShortsAllowance() {
        allowedShortsId = null
        leaveDeferredForPip = false
    }

    private fun show(which: String) {
        val returning = which == "yt" && current != "yt"
        current = which
        // YouTube で通常動画を再生中に X へ切り替えたら、YouTube の WebView を隠さず右下の小窓にする（MINIPLAYER.md 1）。
        // YouTube に戻ったら通常の表示に戻す
        val mini = which == "x" && (miniActive || miniEligible())
        if (mini) enterMini() else exitMini()
        webYT.visibility = if (which == "yt" || mini) View.VISIBLE else View.GONE
        if (returning) repairWatch()
        webX.visibility = if (which == "x") View.VISIBLE else View.GONE
        // 下部バーの選択表示（色・上端のアクセントラインは isSelected から、太字はここで切り替える）
        markSelected(R.id.btnYT, R.id.lblYT, which == "yt")
        markSelected(R.id.btnX, R.id.lblX, which == "x")
        updatePipUi()
    }

    private fun markSelected(segmentId: Int, labelId: Int, selected: Boolean) {
        findViewById<View>(segmentId).isSelected = selected
        findViewById<TextView>(labelId).typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    /**
     * 端末が edge-to-edge 表示（targetSdk 35 + Android 15 以降）でも、WebView がステータスバーに、
     * 下部バーがジェスチャーナビに潜らないようにする。edge-to-edge でない端末では余白は 0 のまま。
     */
    private fun setupSystemBars() {
        val root = findViewById<View>(R.id.root)
        val bar = findViewById<View>(R.id.bottomBar)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            // 横向きのノッチ（displayCutout）はシステムバーに含まれないので、合わせて避ける（SETTINGS_UI.md）。
            // 全画面の間は従来どおりシステムバーだけを見る（動画は別の層で端まで出し、裏の WebView の幅を変えない）
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val sys = if (isFullscreen) bars else Insets.max(bars, insets.getInsets(WindowInsetsCompat.Type.displayCutout()))
            root.setPadding(sys.left, sys.top, sys.right, 0)
            bar.setPadding(0, 0, 0, sys.bottom)
            insets
        }
        // ダークモードではシステムバーのアイコンを白に、ライトでは黒にする
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private enum class Service(val script: String) {
        YOUTUBE("rules/youtube.js"),
        X("rules/x.js"),
    }

    // ---------- 複数プロファイル（ACCOUNTS.md） ----------

    /**
     * YouTube・X の WebView を作り、WebView 領域の先頭に入れる（YouTube が 0 番、X が 1 番）。
     * - YouTube は常に WebView の既定のプロファイル（"Default"）。プロファイルを設定しないので、
     *   この機能を入れる前と ACCOUNTS.md 版のプロファイル1で使っていた Cookie・ログインをそのまま使う（PROFILE_SPLIT.md 1）
     * - X だけが今のプロファイル（activeProfile）を使う
     */
    private fun createWebViews() {
        webYT = YouTubeWebView()
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        webArea.addView(webYT, 0, lp)
        setupWeb(webYT, Service.YOUTUBE)
        createXWebView()
    }

    /**
     * 今のプロファイル（activeProfile）で X の WebView を作り、YouTube の WebView の次（1 番）に入れる。
     * プロファイルは WebView を作った直後、ほかの操作より前に設定する（Multi-Profile API の決まり）。
     */
    private fun createXWebView() {
        val web = WebView(this)
        if (!Profiles.apply(web, activeProfile)) activeProfile = 0
        webX = web
        webArea.addView(web, 1, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        web.visibility = View.GONE
        setupWeb(web, Service.X)
    }

    /**
     * X のプロファイルを切り替える。X の WebView だけを破棄し、新しいプロファイルの WebView で X を読み直す。
     * YouTube の WebView は作り直さないので、表示中のページ・再生・ミニプレーヤー・YT-5 の許可はそのまま（PROFILE_SPLIT.md 1）。
     * 前のプロファイルの Cookie・ログイン状態はそのプロファイルの保存領域に残る（消さない）。
     */
    private fun switchProfile(index: Int) {
        if (index == activeProfile || index !in 0 until Profiles.COUNT) return
        if (index != 0 && !Profiles.supported()) return
        // X の動画の全画面だけ閉じる（YouTube の全画面はそのまま）
        if (isFullscreen && fullscreenService == Service.X) exitFullscreen()
        // X で開いたままのファイル選択は、破棄する WebView のページへ「キャンセル」で返しておく
        if (fileChooserService == Service.X) deliverFiles(null)
        Profiles.flushCookies(activeProfile)

        clearTabs(Service.X)

        activeProfile = index
        createXWebView()
        // 設定が使えなかった（作成に失敗して既定に戻った）時は、保存する値も実際に合わせる
        Prefs.setProfile(this, activeProfile)
        updateProfileBadge()
        // 表示中のタブはそのまま。show() は呼ばない（YouTube 側のミニプレーヤーの状態に触らないため）
        webX.visibility = if (current == "x") View.VISIBLE else View.GONE
        webX.loadUrl(X_HOME)
        Toast.makeText(this, "X を${Prefs.profileLabel(this, activeProfile)}に切り替えました", Toast.LENGTH_SHORT).show()
    }

    /** X アイコン長押しのプロファイル一覧。選択中にチェックが付き、タップで切り替える。 */
    private fun showProfileMenu(anchor: View) {
        if (!Profiles.supported()) {
            Toast.makeText(this, "この端末の WebView はプロファイル切替に対応していません", Toast.LENGTH_LONG).show()
            return
        }
        val menu = PopupMenu(this, anchor, Gravity.TOP)
        for (i in 0 until Profiles.COUNT) {
            menu.menu.add(PROFILE_MENU_GROUP, i, i, Prefs.profileLabel(this, i)).isChecked = i == activeProfile
        }
        menu.menu.setGroupCheckable(PROFILE_MENU_GROUP, true, true)
        menu.setOnMenuItemClickListener { item ->
            Prefs.setProfile(this, item.itemId)
            switchProfile(item.itemId)
            true
        }
        menu.show()
    }

    /** X アイコン右上の番号と、読み上げ用の説明を今のプロファイルに合わせる。 */
    private fun updateProfileBadge() {
        findViewById<TextView>(R.id.badgeProfile).text = (activeProfile + 1).toString()
        findViewById<View>(R.id.btnX).contentDescription =
            "X（${Prefs.profileLabel(this, activeProfile)}）。長押しで X のプロファイルを切り替え"
    }

    /** x.com・Google のログイン画面か。ログイン画面を出た時に Autofill の保存提案を出すために使う。 */
    private fun isLoginPage(url: Uri): Boolean {
        val host = url.host ?: return false
        val path = url.path ?: ""
        if (host == "accounts.google.com") return true
        if (isXHost(host)) return path.startsWith("/i/flow/login") || path == "/login"
        return false
    }

    /**
     * ログイン画面から別のページへ移った時に Autofill のセッションを確定させる。
     * x.com のログインはフォーム送信ではなくスクリプトで進むので、WebView だけではパスワードの保存提案が出ないことがある。
     * 確定させると、入力された内容を Autofill サービス（Google パスワードマネージャー等）が保存するか尋ねる。
     * アプリ自身はパスワードを読まず、保存もしない。
     */
    private fun trackLoginForAutofill(web: WebView, url: Uri) {
        val nowLogin = isLoginPage(url)
        val wasLogin = onLoginPage[web] == true
        onLoginPage[web] = nowLogin
        if (wasLogin && !nowLogin) {
            try { getSystemService(AutofillManager::class.java)?.commit() } catch (_: Throwable) {}
        }
    }

    private fun isExternalLink(url: Uri): Boolean {
        if (!url.scheme.equals("https", true) && !url.scheme.equals("http", true)) return false
        val host = url.host?.lowercase()?.trimEnd('.') ?: return false
        // t.co は転送後に再判定する（X → YouTube のタブ切替を維持）。
        return !isXHost(host) && !isYouTubeHost(host) && host != "t.co" &&
            host != "accounts.google.com" && host != "accounts.google.co.jp" &&
            host != "consent.google.com" && host != "oauth2.googleapis.com" &&
            host != "appleid.apple.com" && host != "account.apple.com"
    }

    private fun openExternalLink(url: Uri) {
        val intent = Intent(Intent.ACTION_VIEW, url.normalizeScheme())
        for (target in listOf("com.android.chrome", null)) {
            try {
                startActivity(intent.setPackage(target))
                return
            } catch (_: ActivityNotFoundException) {
                // Chrome が未導入・無効なら通常の ACTION_VIEW を試す。
            } catch (_: SecurityException) {
                // 端末の制限で起動できない場合も同様。
            }
        }
        Toast.makeText(this, "外部リンクを開けませんでした", Toast.LENGTH_SHORT).show()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWeb(web: WebView, service: Service) {
        // Autofill（ACCOUNTS.md 3）: ログイン欄に Autofill サービスの候補が出るよう、WebView を自動入力の対象にする
        web.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_YES
        web.settings.javaScriptEnabled = true
        web.settings.setSupportMultipleWindows(true)
        web.settings.domStorageEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        val rules = assets.open(service.script).bufferedReader().use { it.readText() }
        val inject = if (service == Service.X) {
            installViewerGuard(web)
            viewerGuard + "\n" + rules
        } else rules
        // PiP 用の再生状態の通知は YouTube だけに入れる（X では PiP に入らない）
        val pipTracker = if (service == Service.YOUTUBE) "\n" + JS_PIP_TRACKER else ""
        if (service == Service.YOUTUBE) web.addJavascriptInterface(PipBridge(web), PIP_BRIDGE)

        web.webViewClient = object : WebViewClient() {
            // ページ全体の読み込みを伴う遷移
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                if (!req.isForMainFrame) return false
                val opening = pending[service] === view
                if (!opening && view !== top(service)) return true
                fun handled(): Boolean {
                    // コールバック内では対象から外すだけにして、破棄は次の UI 処理で行う。
                    if (opening && pending.remove(service) === view) view.post { dispose(view) }
                    return true
                }
                // X のタブで押した YouTube のリンク（t.co の転送先を含む）は、外部に出さず YouTube タブで開く。
                // Shorts なら YT-5 を発動する（TESTFIX.md 修正2）
                if (service == Service.X) {
                    val yt = try { youTubeLinkFrom(req.url) } catch (_: Throwable) { null }
                    if (yt != null) {
                        openYouTubeLink(yt)
                        return handled()
                    }
                } else if (req.url.scheme.equals("intent", true) || req.url.scheme.equals("vnd.youtube", true)) {
                    // YouTube のページの「アプリで開く」等。YouTube アプリへ出さず、このタブで開く。
                    // YouTube の中の Shorts なので YT-5 は発動しない（YT-4 の判定はいつもどおり受ける）
                    val yt = try { youTubeLinkFrom(req.url) } catch (_: Throwable) { null }
                    if (yt != null) {
                        view.loadUrl(normalizeYouTube(yt).toString())
                        return true
                    }
                }
                if (isExternalLink(req.url)) {
                    openExternalLink(req.url)
                    return handled() // 起動できない場合も WebView の履歴に追加しない
                }
                if (blockNavigation(service, view, req.url, isSpa = false)) return handled()
                // 通常のタップによるページ移動も対象。認証・リダイレクト・同一文書はそのまま。
                val dest = req.url
                val source = view.url?.let(Uri::parse)
                if (!opening && req.hasGesture() && !req.isRedirect && req.method == "GET" &&
                    dest.scheme in listOf("http", "https") && source != null &&
                    source.buildUpon().fragment(null).build() != dest.buildUpon().fragment(null).build() &&
                    !isLoginPage(source) && !isLoginPage(dest) &&
                    (isXHost(source.host) || isYouTubeHost(source.host)) &&
                    (isXHost(dest.host) || isYouTubeHost(dest.host) || dest.host == "t.co")) {
                    val child = newTab(service) ?: return true
                    child.loadUrl(dest.toString())
                    return true
                }
                return false
            }

            // 履歴から復元した DOM の印は現在の小窓状態と一致するとは限らない。
            // 同じ JS 実行内で古い印を消し、必要な表示だけを現在の動画に付け直す。
            private fun syncVideoView(view: WebView) {
                if (service != Service.YOUTUBE || view !== webYT) return
                view.evaluateJavascript(buildString {
                    append(JS_VIDEO_RESET)
                    if (miniActive) append(JS_MINI_ON)
                    if (pipViewActive) append(JS_PIP_ON)
                }, null)
            }

            override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                syncVideoView(view)
            }

            // SPA の pushState / replaceState による遷移は shouldOverrideUrlLoading を通らないので、ここで見る
            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                syncVideoView(view)
                if (pending[service] === view && url != "about:blank" &&
                    blockNavigation(service, view, Uri.parse(url), isSpa = false)) {
                    pending.remove(service)
                    view.post { dispose(view) }
                    return
                }
                if (view !== top(service)) return
                trackLoginForAutofill(view, Uri.parse(url))
                val blocked = blockNavigation(service, view, Uri.parse(url), isSpa = true)
                // 止めた遷移は「直前の URL」にしない（戻った先を再び止めてしまうため）
                if (service == Service.X && !blocked) {
                    lastUrlX = url
                    lastIndexX = try { view.copyBackForwardList().currentIndex } catch (_: Throwable) { -1 }
                }
                if (service == Service.YOUTUBE) updatePipUi()
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                super.onPageCommitVisible(view, url)
                commitTab(service, view, url)
                syncVideoView(view)
                injectRules(view, inject + pipTracker)
            }

            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                commitTab(service, view, url)
                injectRules(view, inject + pipTracker) // スクリプト側で二重適用を防いでいる
                syncVideoView(view)
            }
        }

        // HTML5 全画面（動画の全画面ボタン・requestFullscreen）と、ファイル選択（<input type="file">）。
        // YouTube・X の両方で使う。WebChromeClient は1つの WebView に1つだけなので、両方をこの1つに入れる
        web.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: android.os.Message
            ): Boolean {
                if (!isUserGesture || view !== top(service)) return false
                val transport = resultMsg.obj as? WebView.WebViewTransport ?: return false
                val child = newTab(service) ?: return false
                transport.webView = child
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) {
                window.post {
                    if (pending[service] === window) discardPending(service, window)
                    else if (top(service) === window && parents.getValue(service).isNotEmpty()) {
                        if (fullscreenService == service && isFullscreen) exitFullscreen()
                        pending[service]?.let { discardPending(service, it) }
                        closeTab(service)
                    }
                }
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (web !== top(service)) {
                    callback.onCustomViewHidden()
                    return
                }
                // 全画面中に来た別の要求は enterFullscreen が断るので、今の全画面の出どころは書き換えない
                if (!isFullscreen) fullscreenService = service
                enterFullscreen(view, callback)
            }

            override fun onHideCustomView() {
                if (web === top(service) && fullscreenService == service) exitFullscreen()
            }

            override fun onShowFileChooser(
                webView: WebView,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: FileChooserParams,
            ): Boolean = web === top(service) && showFileChooser(service, filePathCallback, fileChooserParams)
        }
    }

    // ---------- ファイル選択（UPLOAD_FIX.md） ----------

    /**
     * ページの添付ボタン（<input type="file">）から呼ばれる。true を返したら、必ず fileCallback に結果か null を返す。
     * - accept が画像・動画だけ → 写真ピッカー（multiple なら複数選択。X は4件まで）
     * - それ以外（accept なし・PDF など）→ ファイル選択（ACTION_GET_CONTENT）
     * capture（カメラで撮って添付）には対応しない。指定されていても写真ピッカーを開く。
     */
    private fun showFileChooser(
        service: Service,
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams,
    ): Boolean {
        // 前の選択画面の結果がまだなら、そちらには「キャンセル」を返す（ページ側が待ったままにならないように）
        deliverFiles(null)
        fileCallback = callback
        fileChooserService = service
        val multiple = params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE
        val mimes = acceptMimeTypes(params.acceptTypes)
        val media = visualMediaType(mimes)
        try {
            if (media != null) {
                val request = PickVisualMediaRequest.Builder().setMediaType(media).build()
                when {
                    !multiple -> pickOneMedia.launch(request)
                    service == Service.X -> pickManyMediaX.launch(request)
                    else -> pickManyMedia.launch(request)
                }
            } else {
                pickDocument.launch(documentIntent(mimes, multiple))
            }
        } catch (_: Throwable) {
            // 写真ピッカーを開けない端末では、ファイル選択で開き直す。それも無理なら「キャンセル」で返す
            try {
                pickDocument.launch(documentIntent(mimes, multiple))
            } catch (_: Throwable) {
                deliverFiles(null)
                Toast.makeText(this, "ファイルを選ぶ画面を開けませんでした", Toast.LENGTH_SHORT).show()
            }
        }
        return true
    }

    /** 選んだファイル（キャンセルなら null）をページへ返す。返すのは1回だけ。 */
    private fun deliverFiles(uris: Array<Uri>?) {
        val callback = fileCallback ?: return
        fileCallback = null
        try { callback.onReceiveValue(uris) } catch (_: Throwable) {}
    }

    /**
     * accept 属性を MIME タイプの一覧にする。"image/png,image/gif" のようなカンマ区切りも、".jpg" のような拡張子も受け付ける。
     * 空の一覧は「何でも可」。拡張子から MIME タイプが分からない時は何でも可として扱う（選べないよりよい）。
     */
    private fun acceptMimeTypes(accept: Array<String>?): List<String> {
        val out = ArrayList<String>()
        accept.orEmpty().flatMap { it.split(',') }.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.forEach { t ->
            val mime = if (t.startsWith(".")) MimeTypeMap.getSingleton().getMimeTypeFromExtension(t.substring(1)) else t
            if (mime == null || mime == "*/*") return emptyList()
            if (mime !in out) out.add(mime)
        }
        return out
    }

    /** 画像・動画だけの指定なら写真ピッカーの種類を返す。ほかの種類が混じる・指定が無い時は null。 */
    private fun visualMediaType(mimes: List<String>): ActivityResultContracts.PickVisualMedia.VisualMediaType? {
        if (mimes.isEmpty()) return null
        val images = mimes.all { it.startsWith("image/") }
        val videos = mimes.all { it.startsWith("video/") }
        return when {
            mimes.size == 1 && !mimes[0].endsWith("/*") && (images || videos) ->
                ActivityResultContracts.PickVisualMedia.SingleMimeType(mimes[0])
            images -> ActivityResultContracts.PickVisualMedia.ImageOnly
            videos -> ActivityResultContracts.PickVisualMedia.VideoOnly
            mimes.all { it.startsWith("image/") || it.startsWith("video/") } -> ActivityResultContracts.PickVisualMedia.ImageAndVideo
            else -> null
        }
    }

    private fun documentIntent(mimes: List<String>, multiple: Boolean): Intent =
        Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (mimes.size == 1) mimes[0] else "*/*"
            if (mimes.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, mimes.toTypedArray())
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
        }

    /** ファイル選択の結果から Uri を取り出す（複数選択は ClipData、1件は data に入る）。 */
    private fun urisFrom(data: Intent?): Array<Uri>? {
        if (data == null) return null
        val clip = data.clipData
        val list = if (clip != null && clip.itemCount > 0) {
            (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }
        } else {
            listOfNotNull(data.data)
        }
        return list.takeIf { it.isNotEmpty() }?.toTypedArray()
    }

    // ---------- 全画面（FULLSCREEN.md） ----------

    /**
     * WebView が渡した全画面用のビューを、黒い入れ物に入れて DecorView の最前面に重ねる。
     * WebView 自体は外さず下に残すので、全画面を抜ければ元の表示・再生位置のまま戻る。
     */
    private fun enterFullscreen(view: View, callback: WebChromeClient.CustomViewCallback) {
        if (isFullscreen) {
            // すでに全画面中に別の要求が来た時は、新しい方を断る（WebView の作法どおり）
            callback.onCustomViewHidden()
            return
        }
        // X の動画を全画面にする時は、ミニプレーヤーを閉じる（音が2つ重ならないよう、YouTube は止める）
        if (miniActive) closeMini(pause = true)
        try {
            val container = FrameLayout(this).apply {
                setBackgroundColor(Color.BLACK)
                // 下にある WebView・下部バーへタッチを通さない
                isClickable = true
                addView(view, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
            }
            (window.decorView as ViewGroup).addView(container, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            fullscreenView = view
            fullscreenContainer = container
            fullscreenCallback = callback
        } catch (_: Throwable) {
            // 全画面にできなかった時は、WebView に「抜けた」と伝えて元の表示のまま使えるようにする
            (view.parent as? ViewGroup)?.removeView(view)
            try { callback.onCustomViewHidden() } catch (_: Throwable) {}
            return
        }
        // 下部バーは INVISIBLE にする（GONE だと WebView の高さが変わり、ページが組み直されるため）
        findViewById<View>(R.id.bottomBar).visibility = View.INVISIBLE
        // ノッチのある端末でも、横向きで画面の端まで動画を出す
        savedCutoutMode = window.attributes.layoutInDisplayCutoutMode
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setSystemBarsHidden(true)
        updatePipUi()
    }

    /** 全画面を抜けて元の表示に戻す。何度呼ばれても安全（ページ側と「戻る」の両方から来るため）。 */
    private fun exitFullscreen() {
        val view = fullscreenView ?: return
        val container = fullscreenContainer
        val callback = fullscreenCallback
        // 先に状態を消す。callback.onCustomViewHidden() の中から onHideCustomView が呼ばれても二重に動かない
        fullscreenView = null
        fullscreenContainer = null
        fullscreenCallback = null
        try {
            container?.removeView(view)
            container?.let { (window.decorView as ViewGroup).removeView(it) }
        } catch (_: Throwable) {}

        if (!isInPipMode()) findViewById<View>(R.id.bottomBar).visibility = View.VISIBLE
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = savedCutoutMode }
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setSystemBarsHidden(false)
        try { callback?.onCustomViewHidden() } catch (_: Throwable) {}
        updatePipUi()
    }

    /** ステータスバー・ナビゲーションバーを隠す（没入表示）。端からのスワイプで一時的に出せる。 */
    private fun setSystemBarsHidden(hidden: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (hidden) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    private val viewerGuard by lazy { assets.open("rules/x4.js").bufferedReader().use { it.readText() } }
    private val viewerScripts = mutableMapOf<WebView, androidx.webkit.ScriptHandler>()

    // X が履歴 API や capture リスナーを登録する前に実行する。
    private fun installViewerGuard(web: WebView) {
        try {
            viewerScripts.remove(web)?.remove()
            if (Prefs.ruleActive(this, "X-4") &&
                androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) {
                viewerScripts[web] = androidx.webkit.WebViewCompat.addDocumentStartJavaScript(
                    web, viewerGuard, setOf("https://x.com", "https://*.x.com", "https://twitter.com", "https://*.twitter.com")
                )
            }
        } catch (_: Throwable) { /* injectRules で再試行 */ }
    }

    private fun injectRules(view: WebView, script: String) {
        try {
            view.evaluateJavascript(Prefs.configJs(this) + "\n" + script, null)
        } catch (_: Throwable) {
            // フェイルオープン（§8-3）: 注入に失敗しても素の表示のまま使えるようにする
        }
    }

    // ---------- PiP（PIP.md） ----------

    private fun setupPip() {
        pipSupported = try {
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        } catch (_: Throwable) {
            false
        }
        findViewById<View>(R.id.btnPip).setOnClickListener { enterPip() }
        if (!pipSupported) return
        try {
            ContextCompat.registerReceiver(this, pipReceiver, IntentFilter(ACTION_PIP_TOGGLE), ContextCompat.RECEIVER_NOT_EXPORTED)
            pipReceiverRegistered = true
        } catch (_: Throwable) {
            // 小窓の再生/一時停止ボタンが効かないだけで、PiP 自体は使える
        }
    }

    /** ページ側のスクリプトから再生状態を受け取る。呼ばれるのは WebView のスレッドなので UI スレッドへ渡す。 */
    private inner class PipBridge(private val owner: WebView) {
        @JavascriptInterface
        fun onState(playing: Boolean, width: Int, height: Int, inMiniplayer: Boolean) {
            runOnUiThread {
                // プロファイル切替で破棄した WebView から遅れて届いた通知は無視する
                if (owner !== webYT) return@runOnUiThread
                if (ytPlaying != playing) {
                    volumeControlStream = if (playing) videoVolumeStream else AudioManager.USE_DEFAULT_STREAM_TYPE
                }
                ytPlaying = playing
                ytInMiniplayer = inMiniplayer
                if (!ytRegularVideoPlaying()) webYT.releaseDeferredVisibility()
                ytVideoW = width.coerceAtLeast(0)
                ytVideoH = height.coerceAtLeast(0)
                // 小窓のまま次の動画へ進んだ時など、動画の要素が替わったら小窓いっぱいに出し直す
                if (miniActive && playing) webYT.evaluateJavascript(JS_MINI_ON, null)
                // 簡易コントローラーの再生/一時停止ボタンを実際の状態に合わせる
                if (miniActive) updateMiniPlayPause(playing)
                // PiP 中も同じ。次の動画に替わっても、小窓には動画だけを出す
                if (pipViewActive && playing) webYT.evaluateJavascript(JS_PIP_ON, null)
                updatePipUi()
            }
        }
    }

    private fun isInPipMode() = try { isInPictureInPictureMode } catch (_: Throwable) { false }

    /**
     * PiP に入ってよい状態か。YouTube で通常動画（視聴ページ・ライブ・ミニプレーヤー）を再生している時だけ。
     * YouTube 表示中のほか、X 表示中でもアプリ内ミニプレーヤーで再生中なら対象にする（FIX2.md 修正2）。
     * X 表示中でミニプレーヤーが無い時（YouTube は再生していない）・設定画面（別 Activity）・Shorts 再生中は対象外（PIP.md 3）。
     */
    private fun pipEligible(): Boolean =
        pipSupported && (current == "yt" || miniActive) && ytRegularVideoPlaying()

    /** YouTube の WebView で通常動画（視聴ページ・ライブ・YouTube 側のミニプレーヤー）を再生中か。Shorts は含まない。 */
    private fun ytRegularVideoPlaying(): Boolean {
        if (!ytPlaying) return false
        val url = webYT.url?.let { Uri.parse(it) } ?: return false
        if (!isYouTubeHost(url.host) || shortsId(url) != null) return false
        val path = url.path ?: ""
        return path == "/watch" || path.startsWith("/live/") || ytInMiniplayer
    }

    /** 小窓ボタンの表示と、Android 12 以降の自動 PiP の設定を今の状態に合わせる。 */
    private fun updatePipUi() {
        if (!::webYT.isInitialized) return
        val eligible = pipEligible()
        val inPip = isInPipMode()
        // 全画面中は小窓ボタンを出さない（ホームへ戻る操作で小窓に入る。Chrome と同じ）
        // X 表示中（ミニプレーヤーで再生中）も出さない。X の画面に重ねないため。ホームへ戻る操作で小窓に入る
        findViewById<View>(R.id.btnPip).visibility =
            if (eligible && current == "yt" && !inPip && !isFullscreen) View.VISIBLE else View.GONE
        if (!pipSupported) return
        try {
            setPictureInPictureParams(buildPipParams(eligible))
        } catch (_: Throwable) {
            // PiP の設定に失敗しても通常動作は続ける
        }
    }

    private fun buildPipParams(autoEnter: Boolean): PictureInPictureParams {
        val b = PictureInPictureParams.Builder()
            .setAspectRatio(pipAspectRatio())
            .setActions(listOf(playPauseAction()))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            b.setAutoEnterEnabled(autoEnter)
            b.setSeamlessResizeEnabled(false) // Web ページなので、伸縮中は滑らかさよりちらつき防止を優先
        }
        return b.build()
    }

    /** 動画の比率が取れればそれに、取れなければ 16:9。Android が許す範囲（1:2.39〜2.39:1）に収める。 */
    private fun pipAspectRatio(): Rational {
        if (ytVideoW <= 0 || ytVideoH <= 0) return Rational(16, 9)
        val r = ytVideoW.toDouble() / ytVideoH
        return when {
            r > MAX_PIP_RATIO -> Rational(239, 100)
            r < 1 / MAX_PIP_RATIO -> Rational(100, 239)
            else -> Rational(ytVideoW, ytVideoH)
        }
    }

    private fun playPauseAction(): RemoteAction {
        val pi = PendingIntent.getBroadcast(
            this, 0,
            Intent(ACTION_PIP_TOGGLE).setPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val (icon, label) = if (ytPlaying) R.drawable.ic_pip_pause to "一時停止" else R.drawable.ic_pip_play to "再生"
        return RemoteAction(Icon.createWithResource(this, icon), label, label, pi)
    }

    /** PiP に入る。入れなかったら false（端末や設定で PiP が使えない時は通常表示のまま）。 */
    private fun enterPip(): Boolean {
        if (!pipEligible()) return false
        // 縮小が始まる前に、動画だけの表示にしておく（入れなかったら戻す）
        applyPipView()
        val entered = try {
            enterPictureInPictureMode(buildPipParams(true))
        } catch (_: Throwable) {
            false
        }
        if (!entered) removePipView()
        return entered
    }

    /**
     * PiP 用の表示を入れる（WHITE_FIX.md）。
     * PiP では Activity 全体が小さい窓に縮み、YouTube のページがその幅で組み直される。動画以外の要素
     * （視聴ページのヘッダーや説明欄、YouTube 側のミニプレーヤーの下のフィード、組み直し中に動くパネルなど）も
     * 一緒に描かれるので、小窓の左側が白く埋まる。全画面からの PiP では動画だけが描かれるので起きない。
     * そこで PiP の間だけ、再生中の動画を表示領域いっぱいに固定し、ほかの要素を見えなくする。
     * 下地も黒にして、組み直しの途中で白い背景が見えないようにする。
     * 全画面中は何もしない（全画面の動画がそのまま小窓に出ており、ページ側に触ると崩れるおそれがあるため）。
     */
    private fun applyPipView() {
        if (isFullscreen || !::webYT.isInitialized) return
        pipViewActive = true
        findViewById<View>(R.id.root).setBackgroundColor(Color.BLACK)
        // X 表示中のミニプレーヤーから入る時は、YouTube の WebView を小窓から全面の大きさに戻し、X の WebView の上に重ねたままにする。
        // PiP の窓には WebView 領域がそのまま縮んで出るので、こうしないと PiP の中に X と小さな小窓が出てしまう（FIX2.md 修正2）
        if (miniActive && !miniHeldForPip) {
            miniHeldForPip = true
            layoutYtFull(keepOnTop = true)
        }
        updateYtBackground()
        webYT.evaluateJavascript(JS_PIP_ON, null)
    }

    /** PiP 用の表示を外して、ページ・背景を元に戻す。入れていなければ何もしない。 */
    private fun removePipView() {
        if (!pipViewActive) return
        pipViewActive = false
        findViewById<View>(R.id.root).setBackgroundColor(ContextCompat.getColor(this, R.color.bar_background))
        // ミニプレーヤーから PiP に入っていた時は、小窓の大きさ・位置に戻す（X タブ＋ミニプレーヤーの状態へ復帰）
        if (miniHeldForPip) {
            miniHeldForPip = false
            if (miniActive) layoutYtMini()
        }
        updateYtBackground()
        webYT.evaluateJavascript(if (miniActive) JS_PIP_OFF else JS_VIDEO_RESET, null)
    }

    /**
     * YouTube の WebView の下地。動画だけの表示（ミニプレーヤー・PiP）の間は黒、それ以外は従来どおり白。
     * ページの描き直しが追いつかない部分が白い箱に見えないようにする。
     */
    private fun updateYtBackground() {
        webYT.setBackgroundColor(if (miniActive || pipViewActive) Color.BLACK else Color.WHITE)
    }

    // ---------- アプリ内ミニプレーヤー（MINIPLAYER.md） ----------

    /**
     * ミニプレーヤーにしてよい状態か。通常動画を再生中で、全画面中・システム PiP 中でない時だけ（MINIPLAYER.md 3）。
     * 設定画面は別 Activity で MainActivity を覆うので、開いている間は小窓も見えない。戻れば小窓のまま再び見える。
     */
    private fun miniEligible(): Boolean = ytRegularVideoPlaying() && !isFullscreen && !isInPipMode()

    /**
     * ミニプレーヤーの操作（MINI_GESTURE.md）。小窓にはボタンを常時出さず、指の本数と動きで操作を分ける。
     * - 1本指で slop を超えて動かした: ドラッグで移動（従来どおり）
     * - 2本目の指が触れた: ピンチ。2本の指の間隔の比で大きさを連続的に変える。ドラッグ中でもピンチに切り替わる
     * - 1本指で動かさずに短く離した: 簡易コントローラーを出す。出ている時は消す
     * ピンチを終えた後に残った指は、離すまで何もしない（ピンチの終わりがドラッグやタップにならないように）。
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun setupMini() {
        miniOverlay = findViewById(R.id.miniOverlay)
        miniControls = findViewById(R.id.miniControls)
        miniPlayPause = findViewById(R.id.miniPlayPause)
        // タップでコントローラーを出し入れする。読み上げ・キーボード操作からのクリックもここに来る
        miniOverlay.setOnClickListener {
            if (miniControls.visibility == View.VISIBLE) hideMiniControls() else showMiniControls()
        }
        val back = findViewById<View>(R.id.miniBack)
        val close = findViewById<View>(R.id.miniClose)
        back.setOnClickListener { show("yt") }
        close.setOnClickListener { closeMini(pause = true) }
        miniPlayPause.setOnClickListener {
            webYT.evaluateJavascript(JS_TOGGLE_PLAY, null)
            // ページからの再生状態の通知を待たずにアイコンを先に替える。通知が来たら実際の状態に合わせ直す
            updateMiniPlayPause(playing = !ytPlaying)
            scheduleMiniControlsHide()
        }
        // ピンチの代わり（読み上げを使う人向け）。小窓の操作メニューから最大・最小に切り替えられる
        ViewCompat.addAccessibilityAction(miniOverlay, "ミニプレーヤーを拡大") { _, _ -> setMiniWidthByAction(Float.MAX_VALUE) }
        ViewCompat.addAccessibilityAction(miniOverlay, "ミニプレーヤーを縮小") { _, _ -> setMiniWidthByAction(0f) }

        val slop = ViewConfiguration.get(this).scaledTouchSlop
        val tapTimeout = ViewConfiguration.getLongPressTimeout()
        var mode = MiniTouch.NONE
        var downX = 0f
        var downY = 0f
        var downTime = 0L
        var startDx = 0f
        var startDy = 0f
        // ボタンから始まった操作も同じ判定に通し、短いタップだけをボタンに渡す。
        val gestures = View.OnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    downTime = e.eventTime
                    startDx = miniDx
                    startDy = miniDy
                    mode = MiniTouch.TAP
                    if (v !== miniOverlay) v.isPressed = true
                    // 触っている間はコントローラーを消さない（指を離したら数え直す）
                    miniControls.removeCallbacks(hideMiniControlsRunnable)
                }
                MotionEvent.ACTION_POINTER_DOWN -> if (mode == MiniTouch.TAP || mode == MiniTouch.DRAG) {
                    v.isPressed = false
                    mode = MiniTouch.DONE
                    if (beginMiniPinch(e)) {
                        mode = MiniTouch.PINCH
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                MotionEvent.ACTION_MOVE -> when (mode) {
                    MiniTouch.TAP, MiniTouch.DRAG -> {
                        val dx = e.rawX - downX
                        val dy = e.rawY - downY
                        if (mode == MiniTouch.TAP && dx * dx + dy * dy > slop * slop) {
                            mode = MiniTouch.DRAG
                            v.isPressed = false
                            v.parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        if (mode == MiniTouch.DRAG) {
                            miniDx = startDx + dx
                            miniDy = startDy + dy
                            applyMiniOffset()
                        }
                    }
                    MiniTouch.PINCH -> updateMiniPinch(e)
                    else -> {}
                }
                MotionEvent.ACTION_POINTER_UP -> if (mode == MiniTouch.PINCH) {
                    updateMiniPinch(e)
                    commitMiniPinch()
                    mode = MiniTouch.DONE
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    if (mode == MiniTouch.PINCH) commitMiniPinch()
                    val tap = mode == MiniTouch.TAP && e.eventTime - downTime < tapTimeout
                    mode = MiniTouch.NONE
                    if (tap) v.performClick() else scheduleMiniControlsHide()
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    if (mode == MiniTouch.PINCH) commitMiniPinch()
                    mode = MiniTouch.NONE
                    scheduleMiniControlsHide()
                }
            }
            true
        }
        for (target in listOf(miniOverlay, back, close, miniPlayPause)) {
            target.setOnTouchListener(gestures)
        }
        // 回転などで表示領域の大きさが変わったら、小窓の大きさ（最大幅は表示領域の幅から決まる）と位置を収め直す
        // （レイアウトの途中で大きさを変えないよう post する）
        (webYT.parent as View).addOnLayoutChangeListener { v, l, t, r, b, ol, ot, or, ob ->
            if (!miniActive || miniHeldForPip) return@addOnLayoutChangeListener
            if (r - l != or - ol || b - t != ob - ot) {
                v.post { if (miniActive && !miniHeldForPip && pinch == null) { applyMiniSize(); applyMiniOffset() } }
            } else {
                applyMiniOffset()
            }
        }
    }

    private enum class MiniTouch { NONE, TAP, DRAG, PINCH, DONE }

    /**
     * ピンチ中の状態。指を動かしている間は WebView の大きさ（LayoutParams）を変えず、拡大縮小（scale）で見た目だけを変える。
     * 毎回 LayoutParams を変えるとページの組み直しが続いて重く、再生にも響くおそれがあるため。指を離した時に一度だけ実際の大きさにする。
     */
    private class MiniPinch(val startSpan: Float, val startW: Float, val startH: Float, val startDx: Float, val startDy: Float) {
        var w = startW
        var dx = startDx
        var dy = startDy
    }
    private var pinch: MiniPinch? = null

    /** 2本の指の間隔（表示領域の px）。小窓を拡大縮小している間も実際の間隔になるよう、層の倍率を掛け戻す。 */
    private fun pinchSpan(e: MotionEvent): Float {
        if (e.pointerCount < 2) return 0f
        val dx = e.getX(1) - e.getX(0)
        val dy = e.getY(1) - e.getY(0)
        return kotlin.math.sqrt(dx * dx + dy * dy) * miniOverlay.scaleX
    }

    private fun beginMiniPinch(e: MotionEvent): Boolean {
        if (!miniActive || miniHeldForPip) return false
        val span = pinchSpan(e)
        if (span < 1f) return false
        // ドラッグの途中でピンチになった時は、そこまで動かした位置から始める
        pinch = MiniPinch(span, webYT.width.toFloat(), webYT.height.toFloat(), miniDx, miniDy)
        // ピンチ中はコントローラーを隠す（ボタンが一緒に伸び縮みして見えないように）
        hideMiniControls()
        return true
    }

    /**
     * 指の間隔の比で幅を決め、最小〜最大に収める。小窓の中心をなるべく動かさずに大きさを変え、はみ出す分は内側へ寄せる。
     * 見た目は右下の角を支点にした拡大縮小と位置ずらしで出す。指を離した時の実際の大きさ・位置と同じ所に見える。
     */
    private fun updateMiniPinch(e: MotionEvent) {
        val p = pinch ?: return
        if (e.pointerCount < 2 || p.startW <= 0f) return
        val (w, h) = miniSizeFor(p.startW * pinchSpan(e) / p.startSpan)
        val (dx, dy) = clampMiniOffset(
            w.toFloat(), h.toFloat(),
            p.startDx + (w - p.startW) / 2f,
            p.startDy + (h - p.startH) / 2f,
        ) ?: return
        p.w = w.toFloat()
        p.dx = dx
        p.dy = dy
        val scale = w / p.startW
        for (view in arrayOf(webYT, miniOverlay)) {
            view.pivotX = p.startW
            view.pivotY = p.startH
            view.scaleX = scale
            view.scaleY = scale
            view.translationX = dx
            view.translationY = dy
        }
    }

    /** 指を離した時の大きさ・位置で確定する。実際の大きさが反映されるまで倍率は残し、反映されたら 1 に戻す（縮んで見える一瞬を出さない）。 */
    private fun commitMiniPinch() {
        val p = pinch ?: return
        pinch = null
        miniWidth = p.w
        miniDx = p.dx
        miniDy = p.dy
        if (!miniActive || miniHeldForPip) {
            resetMiniScale()
            return
        }
        val (w, _) = miniSize()
        applyMiniSize()
        applyMiniOffset()
        if (webYT.width == w) {
            resetMiniScale()
        } else {
            val target = webYT
            target.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                    v.removeOnLayoutChangeListener(this)
                    if (target === webYT && pinch == null) resetMiniScale()
                }
            })
        }
        scheduleMiniControlsHide()
    }

    /** ピンチ中の見た目の拡大縮小を外す。位置（translation）はそのまま。 */
    private fun resetMiniScale() {
        if (!::webYT.isInitialized) return
        for (view in arrayOf(webYT, miniOverlay)) {
            view.scaleX = 1f
            view.scaleY = 1f
        }
    }

    /** 読み上げの操作メニューからの拡大・縮小。最大または最小にして、位置を収め直す。 */
    private fun setMiniWidthByAction(width: Float): Boolean {
        if (!miniActive || miniHeldForPip || pinch != null) return false
        miniWidth = miniSizeFor(width).first.toFloat()
        applyMiniSize()
        applyMiniOffset()
        return true
    }

    /** 簡易コントローラーを出す。再生/一時停止のアイコンを今の状態に合わせ、数秒後に自動で消す。 */
    private fun showMiniControls() {
        if (!miniActive || miniHeldForPip) return
        updateMiniPlayPause(ytPlaying)
        miniControls.visibility = View.VISIBLE
        scheduleMiniControlsHide()
    }

    private fun hideMiniControls() {
        if (!::miniControls.isInitialized) return
        miniControls.removeCallbacks(hideMiniControlsRunnable)
        miniControls.visibility = View.GONE
    }

    /**
     * 出ているコントローラーを MINI_CONTROLS_HIDE_MS 後に消す。操作するたびに数え直す。
     * 読み上げ（タッチ探索）を使っている時は自動で消さない。ボタンを探している間に消えてしまうため。もう一度タップすれば消える。
     */
    private fun scheduleMiniControlsHide() {
        if (!::miniControls.isInitialized) return
        miniControls.removeCallbacks(hideMiniControlsRunnable)
        if (miniControls.visibility != View.VISIBLE) return
        val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager
        if (am?.isTouchExplorationEnabled == true) return
        miniControls.postDelayed(hideMiniControlsRunnable, MINI_CONTROLS_HIDE_MS)
    }

    /** 再生/一時停止ボタンのアイコンと読み上げの文言を、押した時に起きることに合わせる。 */
    private fun updateMiniPlayPause(playing: Boolean) {
        if (!::miniPlayPause.isInitialized) return
        val label = if (playing) "一時停止" else "再生"
        miniPlayPause.setImageResource(if (playing) R.drawable.ic_pip_pause else R.drawable.ic_pip_play)
        miniPlayPause.contentDescription = label
        miniPlayPause.tooltipText = label
    }

    /**
     * YouTube の WebView を、破棄も非表示もせずに右下の 16:9 の小窓へ縮め、X の WebView の上に重ねる。
     * WebView は表示中のままなので、ページから見ても「見えている」状態が続き、再生は止まらない。
     * WebView を別の親へ付け替えると再生が止まることがあるので、同じ親のまま大きさと重なり順（elevation）だけを変える。
     */
    private fun enterMini() {
        if (miniActive) return
        miniActive = true
        layoutYtMini()
        updateYtBackground()
        // 小窓に動画だけを出す（プレーヤー領域ごと小窓いっぱいに合わせ、ページのほかの要素は隠す）
        webYT.evaluateJavascript(JS_MINI_ON, null)
    }

    /** 小窓を解除して、YouTube の WebView を通常の大きさ・重なり順に戻す。再生には触れない。 */
    private fun exitMini() {
        if (!miniActive) return
        miniActive = false
        miniHeldForPip = false
        hideMiniControls()
        layoutYtFull(keepOnTop = false)
        updateYtBackground()
        webYT.evaluateJavascript(if (pipViewActive) JS_MINI_OFF else JS_VIDEO_RESET, null)
    }

    /** ミニプレーヤーを終了する（簡易コントローラーの×など）。YouTube の WebView は X 表示中なら従来どおり隠す。 */
    private fun closeMini(pause: Boolean) {
        if (!miniActive) return
        if (pause) webYT.evaluateJavascript(JS_PAUSE, null)
        exitMini()
        if (current != "yt") webYT.visibility = View.GONE
        // X 表示中は、ミニプレーヤーが無くなると PiP の対象から外れる
        updatePipUi()
    }

    /** YouTube の WebView を右下の小窓の大きさ・位置・角丸・重なり順にし、操作用の層を出す。 */
    private fun layoutYtMini() {
        val margin = resources.getDimensionPixelSize(R.dimen.mini_margin)
        val (w, h) = miniSize()
        webYT.layoutParams = FrameLayout.LayoutParams(
            w,
            h,
            Gravity.BOTTOM or Gravity.END,
        ).apply {
            setMargins(margin, margin, margin, resources.getDimensionPixelSize(R.dimen.mini_margin_bottom))
            marginStart = margin
            marginEnd = margin
        }
        webYT.outlineProvider = miniOutline
        webYT.clipToOutline = true
        webYT.elevation = resources.getDimension(R.dimen.mini_elevation)
        resetMiniScale()
        setOverlaySize(w, h)
        miniOverlay.visibility = View.VISIBLE
        applyMiniOffset()
    }

    /** 小窓の大きさ（px）。ピンチで決めた幅（miniWidth）を、今の表示領域で使える範囲に収める。 */
    private fun miniSize(): Pair<Int, Int> = miniSizeFor(miniWidth)

    /**
     * 幅 desiredW（px）を最小〜最大に収めた小窓の大きさ（16:9）。最小は 192×108dp。
     * 最大は WebView 領域の幅の約92%で、左右の余白（12dp）の内側に収まる幅（MINI_GESTURE.md 2）。
     * 横向きなどで高さが入らない時は、上下の余白の内側に収まる高さから最大幅を決める。最大が最小より小さければ最小のまま。
     * 表示領域の大きさがまだ決まっていない時は最小にする（レイアウト後に applyMiniSize で合わせ直す）。
     */
    private fun miniSizeFor(desiredW: Float): Pair<Int, Int> {
        val normalW = resources.getDimensionPixelSize(R.dimen.mini_width)
        val normalH = resources.getDimensionPixelSize(R.dimen.mini_height)
        if (desiredW <= normalW) return normalW to normalH
        val parent = webYT.parent as? View ?: return normalW to normalH
        val pw = parent.width
        val ph = parent.height
        if (pw == 0 || ph == 0) return normalW to normalH
        val margin = resources.getDimension(R.dimen.mini_margin)
        val marginBottom = resources.getDimension(R.dimen.mini_margin_bottom)
        var maxW = minOf(pw * MINI_MAX_RATIO, pw - 2 * margin)
        val maxH = ph - margin - marginBottom
        if (maxW * 9f / 16f > maxH) maxW = maxH * 16f / 9f
        val w = minOf(desiredW, maxW)
        if (w <= normalW) return normalW to normalH
        val h = (w * 9f / 16f).toInt()
        if (h < normalH) return normalW to normalH
        return w.toInt() to h
    }

    /** 小窓（YouTube の WebView と操作用の層）を、今の幅（miniWidth）の大きさにする。同じ大きさなら何もしない。 */
    private fun applyMiniSize() {
        val (w, h) = miniSize()
        val lp = webYT.layoutParams
        if (lp.width != w || lp.height != h) {
            lp.width = w
            lp.height = h
            webYT.layoutParams = lp
        }
        setOverlaySize(w, h)
    }

    private fun setOverlaySize(w: Int, h: Int) {
        val lp = miniOverlay.layoutParams
        if (lp.width != w || lp.height != h) {
            lp.width = w
            lp.height = h
            miniOverlay.layoutParams = lp
        }
    }

    /**
     * YouTube の WebView を WebView 領域いっぱいの大きさに戻し、操作用の層を隠す。
     * keepOnTop が true（ミニプレーヤーから PiP に入る時）は、X の WebView より手前に描かれるよう elevation を残す。
     */
    private fun layoutYtFull(keepOnTop: Boolean) {
        hideMiniControls()
        resetMiniScale()
        miniOverlay.visibility = View.GONE
        miniOverlay.translationX = 0f
        miniOverlay.translationY = 0f
        webYT.translationX = 0f
        webYT.translationY = 0f
        webYT.elevation = if (keepOnTop) resources.getDimension(R.dimen.mini_elevation) else 0f
        webYT.clipToOutline = false
        webYT.outlineProvider = ViewOutlineProvider.BACKGROUND
        webYT.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }

    /** ドラッグ・ピンチで動かした量を、小窓が表示領域の内側（端から mini_margin）に収まる範囲に丸めて反映する。 */
    private fun applyMiniOffset() {
        // PiP のために全面の大きさへ戻している間は、小窓の位置ずらしをかけない
        if (miniHeldForPip) return
        val (wi, hi) = miniSize()
        val (dx, dy) = clampMiniOffset(wi.toFloat(), hi.toFloat(), miniDx, miniDy) ?: return
        miniDx = dx
        miniDy = dy
        webYT.translationX = miniDx
        webYT.translationY = miniDy
        miniOverlay.translationX = miniDx
        miniOverlay.translationY = miniDy
    }

    /**
     * 大きさ w×h の小窓を右下の既定位置から (dx, dy) ずらした時、表示領域の内側に収まるよう丸めた値。
     * 左へは左端まで、上へは上端まで、下へは下端から mini_margin まで動かせる。表示領域の大きさが未定なら null。
     */
    private fun clampMiniOffset(w: Float, h: Float, dx: Float, dy: Float): Pair<Float, Float>? {
        val parent = webYT.parent as? View ?: return null
        val pw = parent.width
        val ph = parent.height
        if (pw == 0 || ph == 0) return null
        val margin = resources.getDimension(R.dimen.mini_margin)
        val marginBottom = resources.getDimension(R.dimen.mini_margin_bottom)
        val minDx = minOf(0f, -(pw - 2 * margin - w))
        val minDy = minOf(0f, -(ph - margin - marginBottom - h))
        val maxDy = maxOf(0f, marginBottom - margin)
        return dx.coerceIn(minDx, 0f) to dy.coerceIn(minDy, maxDy)
    }

    /**
     * 遷移制御（§6-5）。止める遷移なら true。
     * isSpa = true のときは遷移がもう起きているので、直前の画面へ戻す。
     */
    private fun blockNavigation(service: Service, view: WebView, url: Uri, isSpa: Boolean): Boolean {
        return try {
            val block = when (service) {
                Service.YOUTUBE -> handleYouTubeNavigation(url)
                Service.X -> handleXNavigation(view, url, isSpa)
            }
            if (block && isSpa) {
                // replaceState では戻るとビューア自体を閉じるので、置換前の URL を復元する。
                val restore = if (service == Service.X && lastIndexX >= 0 &&
                    view.copyBackForwardList().currentIndex == lastIndexX) lastUrlX else null
                view.post {
                    if (view !== top(service)) return@post
                    if (restore != null) {
                        if (view === webX && view.url == url.toString()) view.loadUrl(restore)
                    } else cancelSpaNavigation(view, service)
                }
            }
            block
        } catch (_: Throwable) {
            false // フェイルオープン
        }
    }

    private fun cancelSpaNavigation(view: WebView, service: Service) {
        if (view.canGoBack()) view.goBack()
        else view.loadUrl(if (service == Service.YOUTUBE) YT_HOME else X_HOME)
    }

    /** YT-4・YT-5・YT-6（次の Shorts への遷移）を判定する。 */
    private fun handleYouTubeNavigation(url: Uri): Boolean {
        if (!isYouTubeHost(url.host)) return false
        val id = shortsId(url)
        if (id == null) {
            // YT-5: 別の通常動画へ移ったら許可は失効する
            if (url.path == "/watch") allowedShortsId = null
            return false
        }
        // YT-5 で許可された1本だけ通す。それ以外の Shorts（スワイプ・自動遷移を含む）は止める（YT-4・YT-6）
        if (id == allowedShortsId && Prefs.ruleActive(this, "YT-5")) return false
        return Prefs.ruleActive(this, "YT-4")
    }

    /**
     * X-4: メディアビューアから別の投稿のメディアへ移る遷移を止める（同じ投稿の2枚目以降は通す）。
     * ページ内の自動遷移は rules/x4.js が発生側で止める。
     * ここはそれをすり抜けて URL が変わった時の受け皿（VIEWER_FIX.md）。
     *
     * 「どこから来たか」は、ページ内遷移（isSpa）では WebView の履歴で決める（UPLOAD_FIX.md 症状2）。
     * 以前は lastUrlX だけで判定していたため、ビューアを閉じた通知が届かずに lastUrlX がビューアの URL のまま残ると、
     * タイムラインから別の画像を開いた操作まで「巡回」と見なして止めていた。止めると開きかけのビューアを
     * goBack で途中から閉じることになり、ビューアの箱が白いまま右にずれて残る、という表示崩れになりうる。
     * - 履歴が1つ進んだ（pushState）→ 1つ前の履歴項目から来た
     * - 履歴の位置が同じ（replaceState）→ lastUrlX から来た
     * - 履歴が戻った（戻る操作・X-4 自身の取り消し）→ 止めない
     * 判定はレイアウトに一切触らない。止める時は従来どおり直前の画面へ戻すだけ。
     */
    private fun handleXNavigation(view: WebView, url: Uri, isSpa: Boolean): Boolean {
        if (!isXHost(url.host) || !Prefs.ruleActive(this, "X-4")) return false
        val fromUrl = if (isSpa) xCameFrom(view) else lastUrlX
        val from = fromUrl?.let { mediaStatusId(Uri.parse(it)) } ?: return false
        val to = mediaStatusId(url) ?: run {
            // 同じ履歴位置で別投稿の詳細に差し替える自動遷移も対象。
            if (!isSpa || lastIndexX < 0 || view.copyBackForwardList().currentIndex != lastIndexX) return false
            statusPath.find(url.path ?: return false)?.groupValues?.get(1) ?: return false
        }
        return to != from
    }

    /** ページ内遷移の直前にいた URL。戻る操作なら null（止めない）。履歴が読めない時は従来どおり lastUrlX。 */
    private fun xCameFrom(view: WebView): String? {
        val list = try { view.copyBackForwardList() } catch (_: Throwable) { return lastUrlX }
        val idx = list.currentIndex
        if (idx < 0 || lastIndexX < 0) return lastUrlX
        return when {
            idx < lastIndexX -> null
            idx == lastIndexX -> lastUrlX
            else -> list.getItemAtIndex(idx - 1)?.url
        }
    }

    companion object {
        private const val YT_HOME = "https://m.youtube.com/feed/subscriptions"
        private const val X_HOME = "https://x.com/home"

        // 表示中の再生動画だけを対象にし、全画面の表示・解除は既存の WebChromeClient に任せる。
        private const val JS_ROTATE_FULLSCREEN = """
(function () {
  if (document.hidden || document.fullscreenElement || document.webkitFullscreenElement) return;
  var yt = /(^|\.)youtube\.com$/.test(location.hostname);
  if (yt && location.pathname !== '/watch' && !location.pathname.startsWith('/live/')) return;
  if (!yt && !/(^|\.)(x|twitter)\.com$/.test(location.hostname)) return;
  var best = null, area = 0;
  for (var v of document.querySelectorAll('video')) {
    if (v.paused || v.ended || !v.videoWidth || v.readyState < 2 ||
        v.closest('ytm-miniplayer,ytm-mini-player,ytd-miniplayer,ytm-inline-playback-renderer,#inline-preview-player,ytd-video-preview,ytm-video-preview,ytm-reel-video-renderer')) continue;
    var r = v.getBoundingClientRect(), style = getComputedStyle(v);
    if (style.visibility !== 'visible' || style.opacity === '0') continue;
    var w = Math.min(innerWidth, r.right) - Math.max(0, r.left);
    var h = Math.min(innerHeight, r.bottom) - Math.max(0, r.top);
    if (w > 0 && h > 0 && w*h > area) { best = v; area = w*h; }
  }
  if (!best) return;
  var player = best.closest('.html5-video-player, #movie_player, [data-testid="videoPlayer"]');
  var button = player && player.querySelector('.ytp-fullscreen-button, .fullscreen-icon, [data-testid="fullscreenButton"]');
  if (button && !button.disabled) {
    button.click();
    return;
  }
  var target = player || best;
  var request = target.requestFullscreen || target.webkitRequestFullscreen;
  if (request) {
    var result = request.call(target);
    if (result && result.catch) result.catch(function () {});
  }
})();
"""

        private const val PIP_BRIDGE = "SLitePip"
        private const val ACTION_PIP_TOGGLE = "ai.muse.sociallite.PIP_TOGGLE"
        private const val MAX_PIP_RATIO = 2.39
        private const val PROFILE_MENU_GROUP = 1
        /** X の1投稿に添付できる画像の数。写真ピッカーの複数選択の上限に使う。 */
        private const val X_MAX_MEDIA = 4

        /**
         * 再生状態を Kotlin 側へ知らせる（PiP の判定用）。onUserLeaveHint の中では JS の結果を待てないため、
         * 状態が変わるたびに先に知らせておく。ルールの非表示・遷移制御には関わらない。
         * 小さなインライン再生（フィードのプレビュー）は数えない。
         */
        private const val JS_PIP_TRACKER = """
(function () {
  try {
    if (window.__SLITE_PIP__ || !window.$PIP_BRIDGE) return;
    window.__SLITE_PIP__ = true;
    var PREVIEW = 'ytm-inline-playback-renderer, #inline-preview-player, ytd-video-preview, ytm-video-preview';
    var MINI = 'ytm-miniplayer, ytm-mini-player, ytd-miniplayer';
    var last = '';
    function report() {
      try {
        var vs = document.querySelectorAll('video'), best = null;
        for (var i = 0; i < vs.length; i++) {
          var v = vs[i];
          if (v.closest && v.closest(PREVIEW)) continue;
          if (!v.paused && !v.ended) { best = v; break; }
        }
        var w = best ? (best.videoWidth || 0) : 0, h = best ? (best.videoHeight || 0) : 0;
        var mini = !!(best && best.closest && best.closest(MINI));
        var key = (!!best) + ':' + w + ':' + h + ':' + mini;
        if (key === last) return;
        last = key;
        window.$PIP_BRIDGE.onState(!!best, w, h, mini);
      } catch (e) {}
    }
    ['play', 'playing', 'pause', 'ended', 'emptied', 'loadedmetadata', 'resize'].forEach(function (t) {
      document.addEventListener(t, function () { setTimeout(report, 0); }, true);
    });
    window.__SLITE_REFRESH_PLAYBACK__ = function () { last = ''; report(); };
    report();
  } catch (e) {}
})();
"""

        /** 小窓の再生/一時停止ボタン。視聴中の動画（プレビューを除く最初の1本）を切り替える。 */
        private const val JS_TOGGLE_PLAY = """
(function () {
  try {
    var vs = document.querySelectorAll('video'), v = null;
    for (var i = 0; i < vs.length; i++) {
      if (vs[i].closest && vs[i].closest('ytm-inline-playback-renderer, #inline-preview-player, ytd-video-preview, ytm-video-preview')) continue;
      if (!v || (!vs[i].paused && v.paused)) v = vs[i];
    }
    if (!v) return;
    if (v.paused) v.play(); else v.pause();
  } catch (e) {}
})();
"""

        /**
         * 動画だけの表示（FIX2.md 修正1）。ミニプレーヤーとシステム PiP で共通に使う。
         *
         * 以前のミニプレーヤー用（JS_MINI_ON）は video 要素だけを position:fixed で表示領域いっぱいにしていた。
         * しかし m.youtube.com のプレーヤーの親要素（プレーヤーのコンテナ）に transform・contain・will-change などが
         * 付いていると、fixed の基準が表示領域ではなくその親要素になり、動画は元のレイアウト位置（小窓の外）に描かれる。
         * ページのほかの要素も隠していなかったので、小窓は白い背景だけになり、動画は端に少し覗くだけになっていた。
         *
         * そこで、プレーヤー領域全体を表示領域に合わせる。
         * - 再生中の video に data-slite-v、その親要素すべて（body まで）に data-slite-a の印を付ける
         * - 印の付いた親要素の transform・filter・contain など「fixed の基準を作る」指定と、切り抜き・透明度を外す。
         *   これで video の fixed は必ず WebView の表示領域が基準になる
         * - ページのほかの要素は visibility:hidden で隠し、下地を黒にする（WHITE_FIX.md の PiP と同じ）。
         *   display は変えないので、ページの組み方・スクロール位置・再生は変わらない
         * - html と body のはみ出しを止め、小さい幅でページが横に広がって表示領域がずれないようにする
         *
         * flag は "mini"（ミニプレーヤー）か "pip"（システム PiP）。html に data-slite-mini / data-slite-pip を付け、
         * どちらかが付いている間だけ CSS が効く。片方を外しても、もう片方が付いていれば動画だけの表示が続く。
         * 何度呼んでも同じ結果になる。動画の要素が替わった時（次の動画へ進んだ時）は印を付け直す。
         * 動画が見つからない時は表示を解除する（ページ全体を黒く隠さない）。
         */
        private fun videoViewJs(flag: String, on: Boolean): String = """
(function () {
  try {
    var de = document.documentElement, F = 'data-slite-$flag', ON = $on;
    var FLAGS = ['html[data-slite-mini]', 'html[data-slite-pip]'];
    function clearMarks() {
      var m = document.querySelectorAll('[data-slite-v],[data-slite-a]');
      for (var i = 0; i < m.length; i++) { m[i].removeAttribute('data-slite-v'); m[i].removeAttribute('data-slite-a'); }
    }
    function reset() {
      de.removeAttribute('data-slite-mini');
      de.removeAttribute('data-slite-pip');
      var s0 = document.getElementById('slite-video-style');
      if (s0) {
        s0.remove();
        window.dispatchEvent(new Event('slite-video-exit'));
      }
      clearMarks();
    }
    if (!ON) {
      if (F === 'data-slite-all') return reset();
      de.removeAttribute(F);
      if (!de.hasAttribute('data-slite-mini') && !de.hasAttribute('data-slite-pip')) reset();
      return;
    }
    var PREVIEW = 'ytm-inline-playback-renderer, #inline-preview-player, ytd-video-preview, ytm-video-preview';
    var vs = document.querySelectorAll('video'), v = null;
    for (var i = 0; i < vs.length; i++) {
      if (vs[i].closest && vs[i].closest(PREVIEW)) continue;
      if (!v || (!vs[i].paused && v.paused)) v = vs[i];
    }
    if (!v) return reset();
    if (!v.hasAttribute('data-slite-v')) {
      clearMarks();
      v.setAttribute('data-slite-v', '1');
      for (var p = v.parentElement; p && p !== de; p = p.parentElement) p.setAttribute('data-slite-a', '1');
    }
    if (!de.hasAttribute('data-slite-mini') && !de.hasAttribute('data-slite-pip'))
      window.dispatchEvent(new Event('slite-video-enter'));
    de.setAttribute(F, '1');
    if (!document.getElementById('slite-video-style')) {
      function sel(suffix) { return FLAGS.map(function (f) { return f + suffix; }).join(','); }
      var st = document.createElement('style');
      st.id = 'slite-video-style';
      st.textContent =
        sel('') + ',' + sel(' body') + '{background:#000!important;overflow:hidden!important;min-width:0!important}' +
        sel(' body *') + '{visibility:hidden!important}' +
        sel(' [data-slite-a]') + '{transform:none!important;translate:none!important;scale:none!important;rotate:none!important;' +
          'perspective:none!important;filter:none!important;backdrop-filter:none!important;-webkit-backdrop-filter:none!important;' +
          'contain:none!important;container-type:normal!important;will-change:auto!important;content-visibility:visible!important;' +
          'clip-path:none!important;-webkit-mask:none!important;mask:none!important;opacity:1!important}' +
        sel(' video[data-slite-v]') + '{visibility:visible!important;display:block!important;position:fixed!important;' +
          'top:0!important;left:0!important;right:auto!important;bottom:auto!important;width:100vw!important;height:100vh!important;' +
          'min-width:0!important;min-height:0!important;max-width:none!important;max-height:none!important;margin:0!important;' +
          'padding:0!important;border:0!important;transform:none!important;translate:none!important;scale:none!important;' +
          'rotate:none!important;clip-path:none!important;opacity:1!important;object-fit:contain!important;' +
          'object-position:50% 50%!important;background:#000!important;z-index:2147483647!important}';
      (document.head || de).appendChild(st);
    }
  } catch (e) {}
})();
"""

        /** ミニプレーヤー中だけ、小窓に動画だけを出す。解除は JS_MINI_OFF。PiP 用の表示とは互いに外し合わない。 */
        private val JS_MINI_ON = videoViewJs("mini", true)
        private const val JS_WATCH_REPAIR = """
(function () {
  if (location.pathname !== '/watch' && !location.pathname.startsWith('/live/')) return;
  var root = document.documentElement;
  document.querySelectorAll('#slite-video-style').forEach(function (s) { s.remove(); });
  ['mini','pip','v','a','watch-player'].forEach(function (key) {
    var attr = 'data-slite-' + key;
    document.querySelectorAll('[' + attr + ']').forEach(function (el) { el.removeAttribute(attr); });
  });
  // 動画専用 CSS は style 要素。YouTube 自身の sticky-player 等は保持する。
  document.querySelectorAll('[style*="--slite-title-margin"]').forEach(function (el) {
    el.style.removeProperty('--slite-title-margin');
  });
  document.querySelectorAll('.slite-mini,.slite-pip,.slite-v,.slite-a').forEach(function (el) {
    el.classList.remove('slite-mini','slite-pip','slite-v','slite-a');
  });
  // 同一フレーム内で固定枠を一度解除し、元の配置で再計測する。
  if (!document.fullscreenElement) {
    var sheet = document.createElement('style');
    sheet.textContent = 'body > .player-container.sticky-player {position:absolute!important}';
    (document.head || root).appendChild(sheet);
    try { void root.offsetHeight; } finally { sheet.remove(); }
  }
  void root.offsetHeight;
  window.dispatchEvent(new Event('resize'));
  window.dispatchEvent(new Event('slite-video-exit'));
})();
"""
        private val JS_VIDEO_RESET = videoViewJs("all", false)
        /** ピンチで広げられる最大の幅（WebView 領域の幅に対する割合、MINI_GESTURE.md 2）。 */
        private const val MINI_MAX_RATIO = 0.92f
        /** 簡易コントローラーが自動で消えるまでの時間（MINI_GESTURE.md 3、目安3秒）。 */
        private const val MINI_CONTROLS_HIDE_MS = 3000L
        private val JS_MINI_OFF = videoViewJs("mini", false)

        /** PiP 中だけ、小窓に動画だけを出す（WHITE_FIX.md）。解除は JS_PIP_OFF。ミニプレーヤーと同じ仕組みを使う。 */
        private val JS_PIP_ON = videoViewJs("pip", true)
        private val JS_PIP_OFF = videoViewJs("pip", false)

        private const val JS_PAUSE =
            "(function(){try{document.querySelectorAll('video').forEach(function(v){v.pause();});}catch(e){}})();"

        fun isYouTubeHost(host: String?) =
            host != null && (host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com"))

        fun isXHost(host: String?) =
            host != null && (host == "x.com" || host == "twitter.com" || host.endsWith(".x.com") || host.endsWith(".twitter.com"))

        /** 共有された本文の中の URL。 */
        private val URL_IN_TEXT = Regex("""https?://\S+""")

        /**
         * YouTube のリンクを、YouTube タブで読む形にする。
         * - youtu.be/{id} → m.youtube.com/watch?v={id}（ほかのクエリ（t= 等）は残す）
         * - youtube.com / www.youtube.com → m.youtube.com（WebView はスマホ版で表示しているため）
         * - http → https
         */
        fun normalizeYouTube(url: Uri): Uri {
            val host = url.host?.lowercase()
            if (host == "youtu.be") {
                val id = url.pathSegments.firstOrNull()
                if (!id.isNullOrEmpty()) {
                    val b = Uri.Builder().scheme("https").authority("m.youtube.com").path("/watch")
                        .appendQueryParameter("v", id)
                    for (name in url.queryParameterNames) {
                        if (name == "v") continue
                        for (v in url.getQueryParameters(name)) b.appendQueryParameter(name, v)
                    }
                    return b.build()
                }
            }
            val b = url.buildUpon().scheme("https")
            if (host == "youtube.com" || host == "www.youtube.com") b.authority("m.youtube.com")
            return b.build()
        }

        /** /shorts/{id} の id。Shorts でなければ null。 */
        fun shortsId(url: Uri): String? {
            val seg = url.pathSegments
            return if (seg.size >= 2 && seg[0] == "shorts" && seg[1].isNotEmpty()) seg[1] else null
        }

        // x4.js と同じく番号なし・動画専用パスも扱う。
        private val statusPath = Regex("""/status(?:es)?/([0-9]+)(?:/|$)""")
        private val mediaPath = Regex("""/(?:status(?:es)?/([0-9]+)/(?:photo|video)|i/(?:web/)?videos?/([0-9]+))(?:/|$)""")
        fun mediaStatusId(url: Uri): String? {
            val match = mediaPath.find(url.path ?: return null) ?: return null
            return match.groups[1]?.value ?: match.groups[2]?.value
        }
    }
}
