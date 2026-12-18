package ai.muse.sociallite

import android.content.ComponentName
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.text.InputFilter
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.graphics.Insets
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.radiobutton.MaterialRadioButton

/**
 * 設定画面（SPEC §5・§8）。
 * - トグルは YouTube 4件・X 2件だけ。固定項目はレイアウト内の「常時ON」の説明文で示す
 * - デバッグ欄: 全ルール無効化（§8-2）とルール単位の無効化（§8-1）
 * - プロファイル（ACCOUNTS.md・PROFILE_SPLIT.md）: X だけのプロファイル。一覧・選択中の表示・切替・名前の変更。切替そのものは戻った時に MainActivity が行う
 *
 * 見た目（SETTINGS_UI.md）: M3 のリスト＋スイッチの型。各行は「項目名＋説明（2行目）」とその右端のスイッチ。
 * 行全体を押すとスイッチが切り替わる。項目・文言・既定値・並び順と、保存の仕組み（Prefs）は変えていない。
 */
class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        setupSystemBars()
        findViewById<MaterialButton>(R.id.reopenApp).setOnClickListener {
            // singleTask の MainActivity を再利用せず、起動時の外部リンクも引き継がない。
            startActivity(Intent.makeRestartActivityTask(ComponentName(this, MainActivity::class.java)))
        }
        listOf(R.id.profileList, R.id.ytToggles, R.id.xToggles, R.id.debugAllOff, R.id.debugRules).forEach {
            // カードの角丸で、行の押した時の表示（リップル）も切り抜く
            findViewById<View>(it).clipToOutline = true
        }
        buildProfileList()

        val ytBox = findViewById<LinearLayout>(R.id.ytToggles)
        val xBox = findViewById<LinearLayout>(R.id.xToggles)
        Prefs.TOGGLES.forEach { t ->
            val box = if (t.ruleIds.first().startsWith("YT-")) ytBox else xBox
            addSwitch(box, t.label, Prefs.toggleOn(this, t)) { Prefs.setToggle(this, t, it) }
        }

        addSwitch(findViewById(R.id.debugAllOff), "すべてのルールを無効にする（素の表示に戻す）", Prefs.allOff(this)) {
            Prefs.setAllOff(this, it)
        }

        // スイッチ ON = ルール有効。OFF にするとそのルールだけ止まる
        val dbgBox = findViewById<LinearLayout>(R.id.debugRules)
        Prefs.RULE_NAMES.forEach { (id, name) ->
            val result = if (id == "YT-13") "\n設定を開いた時点　" + (intent.getStringExtra("yt13Result") ?: "未取得") else ""
            addSwitch(dbgBox, "$id $name$result", !Prefs.ruleDisabled(this, id)) { Prefs.setRuleDisabled(this, id, !it) }
        }
    }

    /**
     * targetSdk 35 の Android 15 以降は edge-to-edge が強制され、何もしないと先頭の見出しがステータスバーに潜る。
     * どの Android でも同じになるよう edge-to-edge にそろえ、システムバーとノッチの分だけ root に余白を入れる。
     * 余白は ScrollView の外に入れるので、スクロールしても内容がステータスバーの下に入らない。
     */
    private fun setupSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val root = findViewById<View>(R.id.settingsRoot)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = Insets.max(
                insets.getInsets(WindowInsetsCompat.Type.systemBars()),
                insets.getInsets(WindowInsetsCompat.Type.displayCutout()),
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
        // ダークモードではシステムバーのアイコンを白に、ライトでは黒にする（MainActivity と同じ）
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private val profileRadios = mutableListOf<MaterialRadioButton>()

    /** プロファイルの一覧。1行に「選択ボタン＋名前」と「名前を変更」。選べるのは1つだけ。 */
    private fun buildProfileList() {
        val box = findViewById<LinearLayout>(R.id.profileList)
        box.removeAllViews()
        profileRadios.clear()
        val supported = Profiles.supported()
        if (!supported) {
            findViewById<TextView>(R.id.profileNote).text =
                "この端末の WebView はプロファイル機能に対応していないため、X はプロファイル1だけを使います。YouTube はもともとプロファイルを切り替えません。Android System WebView を更新すると使えるようになることがあります。"
        }
        val selected = if (supported) Prefs.profile(this) else 0
        for (i in 0 until Profiles.COUNT) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dimen(R.dimen.settings_row_min_height)
                // ラジオボタン自身が左に余白を持つので、行の左余白はその分だけ減らす
                setPaddingRelative(dimen(R.dimen.settings_row_pad_start) / 2, 0, dimen(R.dimen.settings_row_pad_start) / 2, 0)
            }
            val rb = MaterialRadioButton(this).apply {
                text = Prefs.profileLabel(this@SettingsActivity, i)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.settings_title_size))
                setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.settings_text))
                isChecked = i == selected
                isEnabled = supported || i == 0
                setOnClickListener { selectProfile(i) }
            }
            profileRadios += rb
            row.addView(rb, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val rename = MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                text = "名前を変更"
                contentDescription = "${Prefs.profileLabel(this@SettingsActivity, i)}の名前を変更"
                setOnClickListener { renameProfile(i) }
            }
            row.addView(rename, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            box.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
    }

    private fun selectProfile(i: Int) {
        profileRadios.forEachIndexed { j, rb -> rb.isChecked = j == i }
        // 実際の切り替え（X の WebView の作り直し）は、メイン画面に戻った時に行う
        Prefs.setProfile(this, i)
    }

    private fun renameProfile(i: Int) {
        val input = EditText(this).apply {
            setText(Prefs.profileLabel(this@SettingsActivity, i))
            setSelectAllOnFocus(true)
            hint = Prefs.defaultProfileLabel(i)
            filters = arrayOf(InputFilter.LengthFilter(Prefs.MAX_PROFILE_NAME))
            isSingleLine = true
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val wrap = LinearLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        AlertDialog.Builder(this)
            .setTitle("プロファイル名を変更")
            .setMessage("空にすると「${Prefs.defaultProfileLabel(i)}」に戻ります。")
            .setView(wrap)
            .setPositiveButton("保存") { _, _ ->
                Prefs.setProfileLabel(this, i, input.text.toString())
                buildProfileList()
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }

    /**
     * スイッチの行（M3 のリスト項目）。label の1行目を項目名、改行の後ろを2行目の説明（小さく灰色）にする。
     * 文言そのものは Prefs のままで、表示を分けるだけ。テキストは残りの幅（weight）に収め、右端のスイッチとは
     * 16dp 空けるので、長い項目名もスイッチに重ならず、スイッチの下にも回り込まない。
     */
    private fun addSwitch(parent: LinearLayout, label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        val title = label.substringBefore('\n')
        val summary = label.substringAfter('\n', "").takeIf { it.isNotBlank() }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dimen(if (summary != null) R.dimen.settings_row_min_height_2line else R.dimen.settings_row_min_height)
            setPaddingRelative(
                dimen(R.dimen.settings_row_pad_start), dimen(R.dimen.settings_row_pad_vertical),
                dimen(R.dimen.settings_row_pad_end), dimen(R.dimen.settings_row_pad_vertical),
            )
            background = ContextCompat.getDrawable(this@SettingsActivity, R.drawable.settings_row_background)
            isClickable = true
            isFocusable = true
        }

        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(TextView(this).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.settings_title_size))
            setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.settings_text))
        })
        if (summary != null) {
            texts.addView(TextView(this).apply {
                text = summary
                setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.settings_body_size))
                setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.settings_text_secondary))
                setPadding(0, dimen(R.dimen.settings_line_extra) / 2, 0, 0)
            })
        }
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        // スイッチは表示と状態の保持だけ。押す操作と読み上げは行がまとめて受ける（項目名とスイッチが別々に読まれない）
        val sw = MaterialSwitch(this).apply {
            isChecked = checked
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnCheckedChangeListener { _, v -> onChange(v) }
        }
        row.addView(sw, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dimen(R.dimen.settings_switch_gap)
        })

        row.setOnClickListener { sw.toggle() }
        ViewCompat.setAccessibilityDelegate(row, object : AccessibilityDelegateCompat() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Switch"
                info.isCheckable = true
                info.isChecked = sw.isChecked
            }
        })
        parent.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun dimen(id: Int) = resources.getDimensionPixelSize(id)
}
