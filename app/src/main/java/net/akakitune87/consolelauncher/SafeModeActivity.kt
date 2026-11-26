package net.akakitune87.consolelauncher

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * 脱出用のセーフモード画面。
 * WebView・JS・外部ライブラリを一切使わず、素の View だけで組んでいるので
 * コンソール UI が壊れていてもここは必ず動く。
 */
class SafeModeActivity : Activity() {

    companion object {
        const val EXTRA_REASON = "reason"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = dp(20)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, dp(48), pad, pad)
        }

        col.addView(TextView(this).apply {
            text = "SAFE MODE"
            textSize = 30f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        })

        val reason = intent.getStringExtra(EXTRA_REASON)
        col.addView(TextView(this).apply {
            text = buildString {
                if (reason != null) append("理由: ").append(reason).append("\n\n")
                append("ここから普段のランチャーに戻せます。\n")
                append("・「ホームアプリを変更」で既定のホームを元のランチャーに戻すと恒久的に戻ります。\n")
                append("・下の一覧から元のランチャーを直接起動すると一時的に移動します（ホームボタンを押すとまた Console に戻ります）。")
            }
            textSize = 14f
            setPadding(0, dp(8), 0, dp(16))
        })

        col.addView(button("ホームアプリを変更（既定を元に戻す）", Color.rgb(200, 40, 40)) {
            openHomeSettings()
        })

        // 他のランチャー（Pixel Launcher / One UI Home など）を直接起動
        val others = otherLaunchers()
        col.addView(header("他のランチャーを直接起動"))
        if (others.isEmpty()) {
            col.addView(TextView(this).apply { text = "（他のランチャーが見つかりません）" })
        }
        for ((label, cn) in others) {
            col.addView(button("▶ $label") {
                try {
                    startActivity(Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_HOME)
                        component = cn
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                } catch (e: Exception) {
                    toast("起動できませんでした: ${e.message}")
                }
            })
        }

        col.addView(header("UI を選んで戻る"))
        val cur = getSharedPreferences("console", MODE_PRIVATE).getString(HomeActivity.PREF_UI, "web")
        col.addView(button((if (cur == "web") "● " else "") + "WebView UI で起動（従来版）") { relaunch("web") })
        col.addView(button((if (cur == "native") "● " else "") + "ネイティブ UI で起動（Compose 版・試験中）") { relaunch("native") })

        col.addView(header("その他"))
        col.addView(button("今の UI を再読み込みして戻る") {
            startActivity(Intent(this, HomeActivity::class.java).apply {
                putExtra(HomeActivity.EXTRA_RELOAD, true)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            })
            finish()
        })
        col.addView(button("Console のアプリ情報（アンインストール等）") {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = android.net.Uri.parse("package:$packageName")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        })
        col.addView(button("端末の設定") {
            startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        })

        col.addView(TextView(this).apply {
            text = "\nPC から戻す場合:\nadb shell cmd package set-home-activity <元のランチャーのパッケージ>/<Activity>\nまたは adb uninstall $packageName"
            textSize = 12f
            typeface = Typeface.MONOSPACE
            alpha = 0.7f
        })

        setContentView(ScrollView(this).apply {
            addView(col, MATCH_PARENT, WRAP_CONTENT)
        })
    }

    private fun relaunch(ui: String) {
        startActivity(Intent(this, HomeActivity::class.java).apply {
            putExtra(HomeActivity.EXTRA_UI, ui)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        })
        finish()
    }

    private fun openHomeSettings() {
        val tries = listOf(
            Intent(Settings.ACTION_HOME_SETTINGS),
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (i in tries) {
            try {
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Exception) {
            }
        }
        toast("設定画面を開けませんでした")
    }

    private fun otherLaunchers(): List<Pair<String, ComponentName>> {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return packageManager.queryIntentActivities(homeIntent, 0)
            .filter { it.activityInfo.packageName != packageName }
            // 設定アプリの「FallbackHome」などは除外
            .filter { !it.activityInfo.name.contains("FallbackHome") }
            .map {
                it.loadLabel(packageManager).toString() to
                    ComponentName(it.activityInfo.packageName, it.activityInfo.name)
            }
    }

    private fun header(t: String) = TextView(this).apply {
        text = t
        textSize = 13f
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        setPadding(0, dp(20), 0, dp(6))
    }

    private fun button(t: String, tint: Int? = null, onClick: () -> Unit) = Button(this).apply {
        text = t
        isAllCaps = false
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        if (tint != null) {
            setBackgroundColor(tint)
            setTextColor(Color.WHITE)
        }
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(6)
        }
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
