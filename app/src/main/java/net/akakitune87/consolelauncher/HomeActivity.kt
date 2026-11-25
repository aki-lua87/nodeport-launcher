package net.akakitune87.consolelauncher

import android.annotation.SuppressLint
import android.app.Activity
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
import android.window.OnBackInvokedDispatcher
import org.json.JSONObject

/**
 * ホームランチャー本体。画面はすべて WebView 内の HTML/JS で描き、
 * ネイティブ側はデータ取得・アプリ起動・脱出経路だけを担当する。
 */
class HomeActivity : Activity() {

    companion object {
        const val TAG = "ConsoleLauncher"
        const val EXTRA_RELOAD = "reload"
        const val EXTRA_SHARE_TEXT = "share_text"
        const val EXTRA_SHARE_SUBJECT = "share_subject"
        /** UI がこの時間内に ready() を呼ばなければセーフモードへ */
        private const val WATCHDOG_MS = 12_000L
        const val ORIGIN = "https://appassets.androidplatform.net"
        const val START_URL = "$ORIGIN/www/index.html"
    }

    private lateinit var root: FrameLayout
    private var web: WebView? = null
    private lateinit var bridge: LauncherBridge
    lateinit var geo: GeoLocator
    /** UI 起動前に届いた共有 URL */
    private var pendingShare: JSONObject? = null
    private val main = Handler(Looper.getMainLooper())
    private var uiReady = false
    private var insetsJson = JSONObject()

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
        createWebView()
        addSafeTab()
        // 前回のテーマで下地色を先に合わせ、起動時のチラつきを防ぐ
        applyTheme(getSharedPreferences("console", MODE_PRIVATE).getString("nativeTheme", "node") ?: "node")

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

        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) { emit("back", JSONObject()) }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    private fun createWebView() {
        uiReady = false
        web?.let { root.removeView(it); it.destroy() }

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
     * WebView が固まっていても反応するよう WebView の上に重ねている。長押しでセーフモード。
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

    /** ShareActivity から渡された URL を JS へ（UI 未起動なら起動後に送る） */
    private fun handleShare(intent: Intent?) {
        val text = intent?.getStringExtra(EXTRA_SHARE_TEXT) ?: return
        val data = JSONObject().put("text", text).put("subject", intent.getStringExtra(EXTRA_SHARE_SUBJECT).orEmpty())
        intent.removeExtra(EXTRA_SHARE_TEXT)
        if (uiReady) emit("share", data) else pendingShare = data
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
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

    fun reloadUi() = main.post { createWebView() }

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
        getSharedPreferences("console", MODE_PRIVATE).edit().putString("nativeTheme", theme).apply()
    }

    fun haptic(kind: String) = main.post {
        val c = when (kind) {
            "long" -> HapticFeedbackConstants.LONG_PRESS
            "confirm" -> HapticFeedbackConstants.CONFIRM
            "reject" -> HapticFeedbackConstants.REJECT
            else -> HapticFeedbackConstants.CLOCK_TICK
        }
        (web ?: root).performHapticFeedback(c)
    }

    /** ネイティブ → JS へのイベント通知 */
    fun emit(type: String, data: JSONObject) {
        val w = web ?: return
        val js = "window.NativeEvents&&NativeEvents.emit(${JSONObject.quote(type)},$data)"
        main.post { w.evaluateJavascript(js, null) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(EXTRA_RELOAD, false) || web == null) {
            createWebView()
            handleShare(intent)
            return
        }
        if (intent.hasExtra(EXTRA_SHARE_TEXT)) { handleShare(intent); return }
        // すでにホームにいる状態でホームボタン → UI をトップへ
        if (Intent.ACTION_MAIN == intent.action && intent.hasCategory(Intent.CATEGORY_HOME)) {
            emit("home", JSONObject())
        }
    }

    @Deprecated("API 32 以下用")
    override fun onBackPressed() {
        emit("back", JSONObject())
    }

    override fun onResume() {
        super.onResume()
        if (web == null) createWebView()
        web?.onResume()
        emit("visibility", JSONObject().put("visible", true))
    }

    override fun onPause() {
        emit("visibility", JSONObject().put("visible", false))
        super.onPause()
    }

    override fun onStop() {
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
        web?.destroy()
        bridge.shutdown()
        super.onDestroy()
    }

    private fun register(f: IntentFilter) {
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, f)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
