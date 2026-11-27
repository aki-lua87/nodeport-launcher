package net.akakitune87.consolelauncher

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import net.akakitune87.consolelauncher.ui.NativeHost
import org.json.JSONObject

/**
 * ホームランチャー本体。UI は 2 種類あり、設定値 uiMode で載せ替える。
 *  - "web"    : WebView 内の HTML/JS（assets/www）
 *  - "native" : Jetpack Compose + AGSL（ui/ パッケージ）
 * データ取得・アプリ起動・脱出経路（SAFE タブ・ウォッチドッグ・セーフモード）はどちらの UI でも共通。
 */
class HomeActivity : ComponentActivity() {

    companion object {
        const val TAG = "ConsoleLauncher"
        const val EXTRA_RELOAD = "reload"
        /** "web" / "native" を渡すとその UI に切り替えて起動（SafeMode・adb から） */
        const val EXTRA_UI = "ui"
        const val EXTRA_SHARE_TEXT = "share_text"
        const val EXTRA_SHARE_SUBJECT = "share_subject"
        /** UI がこの時間内に ready() を呼ばなければセーフモードへ */
        private const val WATCHDOG_MS = 12_000L
        const val ORIGIN = "https://appassets.androidplatform.net"
        const val START_URL = "$ORIGIN/www/index.html"

        const val PREF_UI = "uiMode"
        /** ネイティブ UI の起動中フラグ（起動し切る前に落ちたら次回 WebView に戻す） */
        const val PREF_NATIVE_BOOTING = "nativeBooting"
        /** ネイティブ UI が落ちた時の理由（次回起動時に WebView に戻してセーフモードで表示） */
        const val PREF_NATIVE_CRASH = "nativeCrash"
    }

    private lateinit var root: FrameLayout
    private var web: WebView? = null
    private var native: NativeHost? = null
    var uiMode = "native"
        private set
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
                    bridge.invalidateIcons()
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

        root = FrameLayout(this).apply { setBackgroundColor(Color.rgb(0xD9, 0xE8, 0xE2)) }
        setContentView(root)

        bridge = LauncherBridge(this)
        NotifService.home = java.lang.ref.WeakReference(this)
        geo = GeoLocator(this)

        // UI の選択。前回ネイティブ UI が落ちていたら WebView に戻し、セーフモードで理由を出す
        intent?.getStringExtra(EXTRA_UI)?.let {
            prefs.edit().putString(PREF_UI, it).remove(PREF_NATIVE_CRASH).putBoolean(PREF_NATIVE_BOOTING, false).commit()
            intent.removeExtra(EXTRA_UI)
        }
        uiMode = if (prefs.getString(PREF_UI, "native") == "web") "web" else "native"
        var crashReason: String? = null
        if (uiMode == "native") {
            val crash = prefs.getString(PREF_NATIVE_CRASH, null)
            if (crash != null || prefs.getBoolean(PREF_NATIVE_BOOTING, false)) {
                crashReason = "ネイティブ UI が異常終了したため WebView UI に戻しました\n" + (crash ?: "（起動中に終了）")
                uiMode = "web"
            }
        }
        prefs.edit().putString(PREF_UI, uiMode).remove(PREF_NATIVE_CRASH).putBoolean(PREF_NATIVE_BOOTING, false).commit()
        installCrashGuard()

        createUi()
        addSafeTab()
        applyTheme(currentTheme())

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

    /** 前回のテーマで下地色を先に合わせ、起動時のチラつきを防ぐ（ネイティブ UI は NODE 固定） */
    private fun currentTheme() = if (uiMode == "native") "node" else prefs.getString("nativeTheme", "node") ?: "node"

    /**
     * ネイティブ UI 実行中の未捕捉例外を記録してから既定の処理（プロセス終了）へ渡す。
     * 次回起動時に記録を見て WebView UI に戻す。
     */
    private fun installCrashGuard() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        if (prev is CrashGuard) return
        Thread.setDefaultUncaughtExceptionHandler(CrashGuard(applicationContext, prev))
    }

    private class CrashGuard(val ctx: Context, val prev: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            runCatching {
                val p = ctx.getSharedPreferences("console", MODE_PRIVATE)
                if (p.getString(PREF_UI, "native") == "native") {
                    p.edit().putString(PREF_NATIVE_CRASH, "${e.javaClass.simpleName}: ${e.message}".take(300)).commit()
                }
            }
            prev?.uncaughtException(t, e)
        }
    }

    /** 現在の uiMode の UI を作る（既存の UI は破棄） */
    private fun createUi() {
        if (uiMode == "native") createNative() else createWebView()
    }

    private fun destroyUi() {
        web?.let { root.removeView(it); it.destroy() }
        web = null
        native?.let { root.removeView(it.view); it.dispose() }
        native = null
    }

    /** UI を切り替える（WebView 版の設定・ネイティブ版の設定から） */
    fun setUiMode(mode: String) = main.post {
        val m = if (mode == "native") "native" else "web"
        prefs.edit().putString(PREF_UI, m).putBoolean(PREF_NATIVE_BOOTING, false).commit()
        if (m == uiMode && (web != null || native != null)) return@post
        uiMode = m
        createUi()
        applyTheme(currentTheme())
    }

    private fun createNative() {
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

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun createWebView() {
        uiReady = false
        destroyUi()

        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        WebView.setWebContentsDebuggingEnabled(debuggable) // chrome://inspect でデバッグ可

        val w = WebView(this)
        w.setBackgroundColor(Color.rgb(0xD9, 0xE8, 0xE2))
        w.overScrollMode = View.OVER_SCROLL_NEVER
        w.isVerticalScrollBarEnabled = false
        w.isHorizontalScrollBarEnabled = false
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            textZoom = 100
        }
        w.addJavascriptInterface(bridge, "AndroidBridge")
        w.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                Log.d(TAG, "[js] ${m.message()} (${m.sourceId()}:${m.lineNumber()})")
                return true
            }
        }
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                if (req.url.host != Uri.parse(ORIGIN).host) return null
                return bridge.serve(req.url)
            }

            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest): Boolean {
                if (req.url.host == Uri.parse(ORIGIN).host) return false
                // 外部リンクはブラウザ等で開く
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, req.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {
                }
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                emit("insets", insetsJson)
            }

            override fun onReceivedError(view: WebView, req: WebResourceRequest, err: WebResourceError) {
                if (req.isForMainFrame) goSafeMode("UI の読み込みに失敗: ${err.description}")
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // WebView のレンダラが落ちても Activity ごと巻き込まれないようにする
                Log.e(TAG, "renderer gone crash=${detail.didCrash()}")
                root.removeView(view)
                view.destroy()
                if (web === view) web = null
                goSafeMode("描画プロセスが終了しました")
                return true
            }
        }
        root.addView(w, 0, FrameLayout.LayoutParams(-1, -1))
        web = w
        w.loadUrl(START_URL)

        main.removeCallbacks(watchdog)
        main.postDelayed(watchdog, WATCHDOG_MS)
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

    fun applyTheme(theme: String) = main.post {
        val dark = theme != "mint"
        val bg = when (theme) {
            "mint" -> Color.rgb(0xD9, 0xE8, 0xE2)
            "cyber" -> Color.rgb(0x02, 0x0B, 0x0B)
            else -> Color.rgb(0x01, 0x06, 0x14)
        }
        root.setBackgroundColor(bg)
        web?.setBackgroundColor(bg)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(bg))
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (dark) 0 else light, light)
        // ネイティブ UI は NODE 固定なので、WebView 版のテーマ記録は WebView 表示中だけ更新
        if (uiMode == "web") prefs.edit().putString("nativeTheme", theme).apply()
    }

    fun haptic(kind: String) = main.post {
        val c = when (kind) {
            "long" -> HapticFeedbackConstants.LONG_PRESS
            "confirm" -> HapticFeedbackConstants.CONFIRM
            "reject" -> HapticFeedbackConstants.REJECT
            else -> HapticFeedbackConstants.CLOCK_TICK
        }
        (web ?: native?.view ?: root).performHapticFeedback(c)
    }

    /** ネイティブ → UI へのイベント通知（WebView なら JS へ、ネイティブ UI なら NativeHost へ） */
    fun emit(type: String, data: JSONObject) {
        native?.let { n -> main.post { n.onEvent(type, data) }; return }
        val w = web ?: return
        val js = "window.NativeEvents&&NativeEvents.emit(${JSONObject.quote(type)},$data)"
        main.post { w.evaluateJavascript(js, null) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val ui = intent.getStringExtra(EXTRA_UI)
        if (ui != null) {
            intent.removeExtra(EXTRA_UI)
            uiMode = if (ui == "native") "native" else "web"
            prefs.edit().putString(PREF_UI, uiMode).remove(PREF_NATIVE_CRASH).putBoolean(PREF_NATIVE_BOOTING, false).commit()
            createUi()
            applyTheme(currentTheme())
            handleShare(intent)
            return
        }
        if (intent.getBooleanExtra(EXTRA_RELOAD, false) || (web == null && native == null)) {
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
        if (web == null && native == null) createUi()
        web?.onResume()
        emit("visibility", JSONObject().put("visible", true))
    }

    override fun onPause() {
        emit("visibility", JSONObject().put("visible", false))
        super.onPause()
    }

    override fun onStop() {
        // ここまで来たならネイティブ UI は起動途中で落ちてはいない
        if (native != null) prefs.edit().putBoolean(PREF_NATIVE_BOOTING, false).apply()
        web?.onPause() // 背景アニメ停止で電池節約
        web?.pauseTimers() // JS のタイマー（時計・端末情報の更新）も止める
        super.onStop()
    }

    override fun onStart() {
        super.onStart()
        web?.resumeTimers()
        web?.onResume()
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
