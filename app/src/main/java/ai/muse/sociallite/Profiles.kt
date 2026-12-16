package ai.muse.sociallite

import android.webkit.CookieManager
import android.webkit.WebView
import androidx.webkit.Profile
import androidx.webkit.ProfileStore
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * 複数プロファイル（ACCOUNTS.md 1）。androidx.webkit の Multi-Profile API を使う。
 *
 * - プロファイルごとに Cookie・LocalStorage などの保存領域が分かれる。効くのは X の WebView だけ（PROFILE_SPLIT.md）
 * - YouTube の WebView にはプロファイルを設定しない。常に既定のプロファイル（"Default"）を使う
 * - X のプロファイル1も既定のプロファイル。この機能を入れる前のログイン状態をそのまま引き継ぐ
 * - WebView に設定できるプロファイルは、作った直後（ほかの操作の前）に1回だけ。切り替える時は WebView を作り直す
 * - 端末の WebView が未対応なら、プロファイル1（既定）だけを使う
 */
object Profiles {
    const val COUNT = 3

    /** 端末の WebView が Multi-Profile API に対応しているか。 */
    fun supported(): Boolean = try {
        WebViewFeature.isFeatureSupported(WebViewFeature.MULTI_PROFILE)
    } catch (_: Throwable) {
        false
    }

    /** WebView 側のプロファイル名。0 番は既定のプロファイル。 */
    private fun storeName(index: Int): String =
        if (index == 0) Profile.DEFAULT_PROFILE_NAME else "slite_profile_${index + 1}"

    /**
     * 作ったばかりの WebView にプロファイルを設定する。WebView の作成直後、ほかの操作より前に呼ぶ。
     * 既定のプロファイルなら何もしない（設定しなくても既定になる）。失敗したら false（既定のまま使う）。
     */
    fun apply(web: WebView, index: Int): Boolean {
        if (index == 0) return true
        if (!supported()) return false
        return try {
            val name = storeName(index)
            ProfileStore.getInstance().getOrCreateProfile(name)
            WebViewCompat.setProfile(web, name)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** 切り替える前に、そのプロファイルの Cookie をディスクへ書き出す（ログイン状態を失わないため）。 */
    fun flushCookies(index: Int) {
        try {
            if (index == 0 || !supported()) {
                CookieManager.getInstance().flush()
            } else {
                ProfileStore.getInstance().getProfile(storeName(index))?.cookieManager?.flush()
            }
        } catch (_: Throwable) {
        }
    }
}
