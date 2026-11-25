package net.akakitune87.consolelauncher

import android.app.Activity
import android.content.pm.LauncherApps
import android.os.Bundle
import android.widget.Toast
import org.json.JSONObject

/**
 * ブラウザの「ホーム画面に追加」などから届くピン留めショートカットの受け口（画面なし）。
 * 追加の確認はブラウザ側で済んでいるので、そのまま受け入れて APPS 一覧に出す。
 */
class PinShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val la = getSystemService(LauncherApps::class.java)
        val req = runCatching { la.getPinItemRequest(intent) }.getOrNull()
        if (req != null && req.isValid && req.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) {
            val label = req.shortcutInfo?.shortLabel?.toString() ?: "ショートカット"
            if (runCatching { req.accept() }.getOrDefault(false)) {
                Toast.makeText(this, "「$label」を APPS に追加しました", Toast.LENGTH_SHORT).show()
                NotifService.home?.get()?.emit("apps", JSONObject().put("action", "SHORTCUT_ADDED").put("pkg", label))
            } else {
                Toast.makeText(this, "ショートカットを追加できませんでした", Toast.LENGTH_SHORT).show()
            }
        }
        finish()
    }
}
