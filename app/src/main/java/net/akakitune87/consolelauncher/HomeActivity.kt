package net.akakitune87.consolelauncher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import net.akakitune87.consolelauncher.ui.NativeHost
import org.json.JSONObject

/**
 * ホームランチャー本体。UI は Jetpack Compose + AGSL（ui/ パッケージ）。
 * 脱出経路（SAFE タブ・ウォッチドッグ・異常終了時のセーフモード）はここで持つ。
 */
class HomeActivity : ComponentActivity() {

    companion object {
        const val TAG = "ConsoleLauncher"
        const val EXTRA_RELOAD = "reload"
        const val EXTRA_SHARE_TEXT = "share_text"
        const val EXTRA_SHARE_SUBJECT = "share_subject"
        /** UI がこの時間内に ready() を呼ばなければセーフモードへ */
        private const val WATCHDOG_MS = 12_000L

        /** UI の起動中フラグ（起動し切る前に落ちたら次回はセーフモードから） */
        const val PREF_NATIVE_BOOTING = "nativeBooting"
        /** UI が落ちた時の理由（次回起動時にセーフモードで表示） */
        const val PREF_NATIVE_CRASH = "nativeCrash"
    }

    private lateinit var root: FrameLayout
    private var native: NativeHost? = null
    /** 前回 UI が異常終了していたら、セーフモードから戻るまで UI を作らない（再起動ループ防止） */
    private var holdUi = false
    lateinit var bridge: LauncherBridge
        private set
    lateinit var geo: GeoLocator
    /** UI 起動前に届いた共有 URL */
    private var pendingShare: JSONObject? = null
    private val main = Handler(Looper.getMainLooper())
    private var uiReady = false
    private var insetsJson = JSONObject()
    val prefs by lazy { getSharedPreferences("console", MODE_PRIVATE)!! }

    private val watchdog = Runnable {
        if (!uiReady) goSafeMode("UI が ${WATCHDOG_MS / 1000} 秒以内に起動しませんでした")
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REMOVED,
                Intent.ACTION_PACKAGE_CHANGED, Intent.ACTION_PACKAGE_REPLACED -> {
                    emit("apps", JSONObject().put("action", intent.action?.substringAfterLast('.'))
                        .put("pkg", intent.data?.schemeSpecificPart))
                }
                Intent.ACTION_BATTERY_CHANGED -> emit("battery", bridge.batteryJson(intent))
                Intent.ACTION_SCREEN_OFF -> emit("screen", JSONObject().put("on", false))
                Intent.ACTION_SCREEN_ON -> emit("screen", JSONObject().put("on", true))
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)

        root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(0x01, 0x06, 0x14)) }
        setContentView(root)

        bridge = LauncherBridge(this)
        NotifService.home = java.lang.ref.WeakReference(this)
        geo = GeoLocator(this)

        // 前回 UI が落ちていたら UI は作らずにセーフモードで理由を出す（セーフモードの「再読み込みして戻る」で復帰）
        var crashReason: String? = null
        val crash = prefs.getString(PREF_NATIVE_CRASH, null)
        if (crash != null || prefs.getBoolean(PREF_NATIVE_BOOTING, false)) {
            crashReason = "UI が異常終了しました\n" + (crash ?: "（起動中に終了）")
            holdUi = true
        }
        prefs.edit().remove(PREF_NATIVE_CRASH).putBoolean(PREF_NATIVE_BOOTING, false).commit()
        installCrashGuard()

        if (!holdUi) createUi()
        addSafeTab()
        applySystemBars()

        root.setOnApplyWindowInsetsListener { _, insets ->
            val d = resources.displayMetrics.density
            val s = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            insetsJson = JSONObject()
                .put("top", s.top / d).put("bottom", s.bottom / d)
                .put("left", s.left / d).put("right", s.right / d)
            emit("insets", insetsJson)
            insets
        }

        register(IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
        })
        register(IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        })

        handleShare(intent)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = emit("back", JSONObject())
        })

        if (crashReason != null) goSafeMode(crashReason)
    }

    /**
     * UI 実行中の未捕捉例外を記録してから既定の処理（プロセス終了）へ渡す。
     * 次回起動時に記録を見てセーフモードを出す。
     */
    private fun installCrashGuard() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev is CrashGuard) return
        Thread.setDefaultUncaughtExceptionHandler(CrashGuard(applicationContext, prev))
    }

    private class CrashGuard(val ctx: Context, val prev: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            runCatching {
                ctx.getSharedPreferences("console", MODE_PRIVATE).edit()
                    .putString(PREF_NATIVE_CRASH, "${e.javaClass.simpleName}: ${e.message}".take(300)).commit()
            }
            prev?.uncaughtException(t, e)
        }
    }

    private fun destroyUi() {
        native?.let { root.removeView(it.view); it.dispose() }
        native = null
    }

    /** UI を作る（既存の UI は破棄） */
    private fun createUi() {
        holdUi = false
        uiReady = false
        destroyUi()
        prefs.edit().putBoolean(PREF_NATIVE_BOOTING, true).commit()
        val host = NativeHost(this)
        root.addView(host.view, 0, FrameLayout.LayoutParams(-1, -1))
        native = host
        main.removeCallbacks(watchdog)
        main.postDelayed(watchdog, WATCHDOG_MS)
    }

    /** NativeHost が最初のフレームを描いた後に呼ぶ */
    fun onNativeFirstFrame() {
        onUiReady()
        // 起動直後の数秒を越えたら「起動中」フラグを外す（以降の異常終了は CrashGuard が記録）
        main.postDelayed({ if (native != null) prefs.edit().putBoolean(PREF_NATIVE_BOOTING, false).apply() }, 3000)
    }

    /**
     * 画面左下の小さな「SAFE」タブ（ネイティブ View）。
     * UI が固まっていても反応するよう UI の上に重ねている。長押しでセーフモード。
     */
    private fun addSafeTab() {
        val tab = TextView(this).apply {
            text = "SAFE"
            textSize = 9f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            // 明るい背景でも暗い背景でも読める中間色
            setTextColor(Color.argb(190, 120, 150, 145))
            setBackgroundColor(Color.argb(60, 128, 128, 128))
            gravity = Gravity.CENTER
            setPadding(dp(6), dp(3), dp(6), dp(3))
            isLongClickable = true
            setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                goSafeMode(null)
                true
            }
        }
        val lp = FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START)
        root.addView(tab, lp)
        tab.setOnApplyWindowInsetsListener { v, insets ->
            val s = insets.getInsets(WindowInsets.Type.systemBars())
            (v.layoutParams as FrameLayout.LayoutParams).apply {
                bottomMargin = s.bottom + dp(2)
                leftMargin = s.left + dp(2)
            }
            v.requestLayout()
            insets
        }
    }

    fun onUiReady() {
        uiReady = true
        main.removeCallbacks(watchdog)
        pendingShare?.let { emit("share", it); pendingShare = null }
    }

    /** ShareActivity から渡された URL を UI へ（UI 未起動なら起動後に送る） */
    private fun handleShare(intent: Intent?) {
        val text = intent?.getStringExtra(EXTRA_SHARE_TEXT) ?: return
        val data = JSONObject().put("text", text).put("subject", intent.getStringExtra(EXTRA_SHARE_SUBJECT).orEmpty())
        intent.removeExtra(EXTRA_SHARE_TEXT)
        if (uiReady) emit("share", data) else pendingShare = data
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        @Suppress("DEPRECATION")
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == GeoLocator.REQ_LOCATION) {
            geo.onPermissionResult(grantResults.any { it == android.content.pm.PackageManager.PERMISSION_GRANTED })
        }
    }

    fun goSafeMode(reason: String?) {
        main.post {
            startActivity(Intent(this, SafeModeActivity::class.java).apply {
                if (reason != null) putExtra(SafeModeActivity.EXTRA_REASON, reason)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            })
        }
    }

    fun reloadUi() = main.post { createUi() }

    /** NODE テーマ（暗い背景）に合わせて下地色とシステムバーを設定 */
    private fun applySystemBars() {
        val bg = Color.rgb(0x01, 0x06, 0x14)
        root.setBackgroundColor(bg)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bg))
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(0, light)
    }

    fun haptic(kind: String) = main.post {
        val c = when (kind) {
            "long" -> HapticFeedbackConstants.LONG_PRESS
            "confirm" -> HapticFeedbackConstants.CONFIRM
            "reject" -> HapticFeedbackConstants.REJECT
            else -> HapticFeedbackConstants.CLOCK_TICK
        }
        (native?.view ?: root).performHapticFeedback(c)
    }

    /** データ側 → UI へのイベント通知 */
    fun emit(type: String, data: JSONObject) {
        val n = native ?: return
        main.post { n.onEvent(type, data) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // セーフモード後のホームボタンもここに来る（異常終了で UI を止めていた時はここで作り直す）
        if (intent.getBooleanExtra(EXTRA_RELOAD, false) || native == null) {
            createUi()
            handleShare(intent)
            return
        }
        if (intent.hasExtra(EXTRA_SHARE_TEXT)) { handleShare(intent); return }
        // すでにホームにいる状態でホームボタン → UI をトップへ
        if (Intent.ACTION_MAIN == intent.action && intent.hasCategory(Intent.CATEGORY_HOME)) {
            emit("home", JSONObject())
        }
    }

    override fun onResume() {
        super.onResume()
        if (native == null && !holdUi) createUi()
        emit("visibility", JSONObject().put("visible", true))
    }

    override fun onPause() {
        emit("visibility", JSONObject().put("visible", false))
        super.onPause()
    }

    override fun onStop() {
        // ここまで来たなら UI は起動途中で落ちてはいない
        if (native != null) prefs.edit().putBoolean(PREF_NATIVE_BOOTING, false).apply()
        super.onStop()
    }

    override fun onDestroy() {
        main.removeCallbacks(watchdog)
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
        destroyUi()
        bridge.shutdown()
        super.onDestroy()
    }

    private fun register(f: IntentFilter) {
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, f)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
