package ai.muse.sociallite

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/**
 * 設定値（SPEC §5・§7-4・§8）。端末内の SharedPreferences にだけ保存する。
 *
 * - トグル: SPEC §3.2 / §4.1 と動画下の情報エリア（YT-13）
 * - 固定項目（YT-1〜YT-6, YT-12, X-1, X-4）はトグルなし。止められるのはデバッグ欄（§8-1）だけ
 * - デバッグ欄: ルール単位の無効化（§8-1）と全ルール無効化（§8-2）
 */
object Prefs {
    private const val FILE = "slite_prefs"
    private const val KEY_ALL_OFF = "dbg_all_off"
    private const val KEY_VERSION = "cfg_version"

    /** 設定画面のトグル。ruleIds はそのトグルで ON/OFF されるルール。 */
    data class Toggle(val key: String, val ruleIds: List<String>, val default: Boolean, val label: String)

    val TOGGLES = listOf(
        Toggle("hide_home_recs", listOf("YT-7"), true, "ホームのおすすめを隠す（YT-7）\nONのときホームは空になります"),
        Toggle("hide_up_next", listOf("YT-8", "YT-9"), true, "Up Next と終了画面を隠す（YT-8・YT-9）"),
        Toggle("hide_comments", listOf("YT-10"), false, "コメント欄を隠す（YT-10）"),
        Toggle("yt_stop_feed_autoplay", listOf("YT-11"), true, "フィード内の自動再生を止める（YT-11）"),
        Toggle("hide_watch_info", listOf("YT-13"), true, "動画下の情報エリアを隠す（YT-13）\nチャンネル情報・登録ボタン・操作ボタン・コメントのプレビューを隠します"),
        Toggle("x_hide_trending", listOf("X-2"), true, "トレンドを隠す（X-2）"),
        Toggle("x_hide_promoted", listOf("X-3"), true, "プロモーション投稿を隠す（X-3）"),
    )

    /** §8-1 で個別に無効化できるルール（SPEC §3・§4 の項目 ID すべて）。 */
    val RULE_NAMES = linkedMapOf(
        "YT-1" to "Shorts タブ",
        "YT-2" to "Shorts 棚",
        "YT-3" to "検索・チャンネル内の Shorts カード",
        "YT-4" to "アプリ内の Shorts 遷移を止める",
        "YT-5" to "外部リンクの Shorts を1本だけ許可",
        "YT-6" to "Shorts のループ再生停止",
        "YT-7" to "ホームのおすすめ",
        "YT-8" to "Up Next",
        "YT-9" to "終了画面",
        "YT-10" to "コメント欄",
        "YT-11" to "フィード内の自動再生",
        "YT-12" to "視聴ページのヘッダー帯",
        "YT-13" to "動画下の情報エリア",
        "X-1" to "For You タブ",
        "X-2" to "トレンド",
        "X-3" to "プロモーション投稿",
        "X-4" to "メディアビューアの巡回停止",
    )
    val RULE_IDS: List<String> get() = RULE_NAMES.keys.toList()

    fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun disabledKey(id: String) = "dbg_off_$id"

    fun toggleOn(ctx: Context, t: Toggle) = prefs(ctx).getBoolean(t.key, t.default)
    fun allOff(ctx: Context) = prefs(ctx).getBoolean(KEY_ALL_OFF, false)
    fun ruleDisabled(ctx: Context, id: String) = prefs(ctx).getBoolean(disabledKey(id), false)

    /** ルールが今効いているか。全無効化 → デバッグで個別無効 → トグル の順に見る。 */
    fun ruleActive(ctx: Context, id: String): Boolean {
        if (allOff(ctx) || ruleDisabled(ctx, id)) return false
        val t = TOGGLES.firstOrNull { id in it.ruleIds } ?: return true // 固定項目
        return toggleOn(ctx, t)
    }

    fun setToggle(ctx: Context, t: Toggle, v: Boolean) = edit(ctx) { putBoolean(t.key, v) }
    fun setAllOff(ctx: Context, v: Boolean) = edit(ctx) { putBoolean(KEY_ALL_OFF, v) }
    fun setRuleDisabled(ctx: Context, id: String, v: Boolean) = edit(ctx) { putBoolean(disabledKey(id), v) }

    // ---------- プロファイル（ACCOUNTS.md） ----------
    // 選択中のプロファイルと名前は、ルールの再読み込み（version）とは別に扱う。
    // 切り替えは MainActivity が WebView を作り直して行い、名前の変更では読み込み直さない

    private const val KEY_PROFILE = "profile_index"
    private fun profileNameKey(i: Int) = "profile_name_$i"

    fun profile(ctx: Context) = prefs(ctx).getInt(KEY_PROFILE, 0).coerceIn(0, Profiles.COUNT - 1)
    fun setProfile(ctx: Context, i: Int) = prefs(ctx).edit().putInt(KEY_PROFILE, i).apply()

    fun defaultProfileLabel(i: Int) = "プロファイル${i + 1}"
    fun profileLabel(ctx: Context, i: Int): String =
        prefs(ctx).getString(profileNameKey(i), null)?.trim()?.takeIf { it.isNotEmpty() } ?: defaultProfileLabel(i)
    /** 空にすると既定の名前（プロファイル1/2/3）に戻る。 */
    fun setProfileLabel(ctx: Context, i: Int, name: String) =
        prefs(ctx).edit().putString(profileNameKey(i), name.trim().take(MAX_PROFILE_NAME)).apply()
    const val MAX_PROFILE_NAME = 20

    /** 設定が変わるたびに増える番号。MainActivity はこれが変わったときだけ再読み込みする（§5）。 */
    fun version(ctx: Context) = prefs(ctx).getInt(KEY_VERSION, 0)

    private inline fun edit(ctx: Context, block: SharedPreferences.Editor.() -> Unit) {
        val p = prefs(ctx)
        p.edit().apply(block).putInt(KEY_VERSION, p.getInt(KEY_VERSION, 0) + 1).apply()
    }

    /**
     * 注入スクリプトに渡す設定（SPEC §6-4）。スクリプト側は window.__SLITE__.active[ID] だけを見る。
     * 例: window.__SLITE__ = {"active":{"YT-1":true, ..., "X-4":true}};
     */
    fun configJs(ctx: Context): String {
        val active = JSONObject()
        RULE_IDS.forEach { active.put(it, ruleActive(ctx, it)) }
        val cfg = JSONObject().put("active", active)
        return "window.__SLITE__ = $cfg;"
    }
}
