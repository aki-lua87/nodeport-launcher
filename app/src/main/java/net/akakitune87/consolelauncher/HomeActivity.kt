package net.akakitune87.consolelauncher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import net.akakitune87.consolelauncher.ui.NativeHost
import org.json.JSONObject

/**
 * ホームランチャー本体。UI は Jetpack Compose + AGSL（ui/ パッケージ）。
 * ここではシステムのイベント（電池・画面・アプリの追加削除・共有）を UI へ渡す。
 */
class HomeActivity : ComponentActivity() {

    companion object {
        const val TAG = "ConsoleLauncher"
        const val EXTRA_RELOAD = "reload"
        const val EXTRA_SHARE_TEXT = "share_text"
        const val EXTRA_SHARE_SUBJECT = "share_subject"
    }

    private lateinit var root: FrameLayout
    private var native: NativeHost? = null
    lateinit var bridge: LauncherBridge
        private set
    lateinit var geo: GeoLocator
    lateinit var widgets: WidgetHost
        private set
    /** UI 起動前に届いた共有 URL */
    private var pendingShare: JSONObject? = null
    private val main = Handler(Looper.getMainLooper())
    private var uiReady = false
    private var insetsJson = JSONObject()
    val prefs by lazy { getSharedPreferences("console", MODE_PRIVATE)!! }

    // ---- 写真の選択（Photo Picker: 権限なし）・実行時の権限 ----
    private var onPicked: ((android.net.Uri?) -> Unit)? = null
    private val picker = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        onPicked?.invoke(uri); onPicked = null
    }
    private var onPerm: ((Boolean) -> Unit)? = null
    private val permReq = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        onPerm?.invoke(r.values.any { it }); onPerm = null
    }

    /** 画像を 1 枚選ぶ（キャンセル時は null） */
    fun pickImage(cb: (android.net.Uri?) -> Unit) {
        onPicked = cb
        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }

    /** 実行時の権限を求める（どれかが許可されれば true。許可済みならすぐ true） */
    fun requestPerms(perms: Array<String>, cb: (Boolean) -> Unit) {
        if (perms.any { checkSelfPermission(it) == android.content.pm.PackageManager.PERMISSION_GRANTED }) { cb(true); return }
        onPerm = cb
        permReq.launch(perms)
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
        widgets = WidgetHost(this)

        createUi()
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
    }

    private fun destroyUi() {
        native?.let { root.removeView(it.view); it.dispose() }
        native = null
    }

    /** UI を作る（既存の UI は破棄） */
    private fun createUi() {
        uiReady = false
        destroyUi()
        val host = NativeHost(this)
        root.addView(host.view, 0, FrameLayout.LayoutParams(-1, -1))
        native = host
    }

    /** NativeHost が最初のフレームを描いた後に呼ぶ */
    fun onNativeFirstFrame() {
        uiReady = true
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
        if (native == null) createUi()
        emit("visibility", JSONObject().put("visible", true))
    }

    override fun onPause() {
        emit("visibility", JSONObject().put("visible", false))
        super.onPause()
    }

    override fun onStart() {
        super.onStart()
        widgets.start()
    }

    override fun onStop() {
        widgets.stop() // 見えていない間はウィジェットの更新を受け取らない
        super.onStop()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (widgets.onResult(requestCode, resultCode)) return
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
    }

    override fun onDestroy() {
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
        destroyUi()
        bridge.shutdown()
        super.onDestroy()
    }

    private fun register(f: IntentFilter) {
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, f)
    }

}
