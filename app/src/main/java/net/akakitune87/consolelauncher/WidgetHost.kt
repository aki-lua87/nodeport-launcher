package net.akakitune87.consolelauncher

import android.app.Activity
import android.app.ActivityOptions
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetHostView
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.SizeF
import android.view.ViewGroup

/**
 * ほかのアプリのウィジェットを置くための窓口（AppWidgetHost）。
 * 追加の流れ: ID を確保 → 許可（初回は Android の確認画面）→ ウィジェットの設定画面（ある物だけ）→ 完了。
 * 途中でやめたら ID を返す。表示の更新はホームが見えている間（onStart〜onStop）だけ受け取る。
 */
class WidgetHost(private val act: HomeActivity) {
    private companion object {
        const val HOST_ID = 1024
        const val REQ_BIND = 7101
        const val REQ_CONFIG = 7102
        const val REQ_RECONFIG = 7103
    }

    val manager: AppWidgetManager = AppWidgetManager.getInstance(act)
    private val host = AppWidgetHost(act.applicationContext, HOST_ID)
    /** 作った View は使い回す（ノードを出入りするたびに作り直すと、中身が一瞬消える） */
    private val views = HashMap<Int, AppWidgetHostView>()

    private class Pending(val id: Int, val done: (Int?) -> Unit)
    private var pending: Pending? = null

    fun start() { runCatching { host.startListening() }.onFailure { Log.w(HomeActivity.TAG, "widget listen", it) } }
    fun stop() { runCatching { host.stopListening() } }

    fun providers(): List<AppWidgetProviderInfo> = runCatching { manager.installedProviders }.getOrDefault(emptyList())
        .filter { it.widgetCategory and AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN != 0 }

    fun info(id: Int): AppWidgetProviderInfo? = runCatching { manager.getAppWidgetInfo(id) }.getOrNull()

    /** 追加。完了したら ID、やめた・失敗したら null を返す */
    fun add(info: AppWidgetProviderInfo, done: (Int?) -> Unit) {
        cancel()
        val id = host.allocateAppWidgetId()
        val p = Pending(id, done)
        pending = p
        val bound = runCatching { manager.bindAppWidgetIdIfAllowed(id, info.profile, info.provider, null) }.getOrDefault(false)
        if (bound) { configure(p); return }
        try {
            @Suppress("DEPRECATION")
            act.startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, info.profile), REQ_BIND)
        } catch (e: Exception) { Log.w(HomeActivity.TAG, "widget bind", e); finish(p, false) }
    }

    private fun configure(p: Pending) {
        val info = info(p.id) ?: return finish(p, false)
        // 設定が省略できるウィジェットは、まず置いてしまう（後から編集モードの ⚙ で設定できる）
        val optional = AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL or AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE
        if (info.configure == null || info.widgetFeatures and optional == optional) return finish(p, true)
        if (!openConfig(p.id, REQ_CONFIG)) finish(p, false)
    }

    private fun openConfig(id: Int, req: Int): Boolean = try {
        val opts = ActivityOptions.makeBasic()
        if (Build.VERSION.SDK_INT >= 34) {
            @Suppress("DEPRECATION")
            opts.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }
        host.startAppWidgetConfigureActivityForResult(act, id, 0, req, opts.toBundle())
        true
    } catch (e: Exception) { Log.w(HomeActivity.TAG, "widget config", e); false }

    fun canReconfigure(id: Int) = info(id)?.let {
        it.configure != null && it.widgetFeatures and AppWidgetProviderInfo.WIDGET_FEATURE_RECONFIGURABLE != 0
    } == true
    fun reconfigure(id: Int) = openConfig(id, REQ_RECONFIG)

    /** HomeActivity.onActivityResult から。自分の要求なら true */
    fun onResult(req: Int, result: Int): Boolean {
        if (req == REQ_RECONFIG) return true
        if (req != REQ_BIND && req != REQ_CONFIG) return false
        val p = pending ?: return true
        if (result != Activity.RESULT_OK) finish(p, false)
        else if (req == REQ_BIND) configure(p)
        else finish(p, true)
        return true
    }

    private fun finish(p: Pending, ok: Boolean) {
        if (pending === p) pending = null
        if (!ok) delete(p.id)
        p.done(if (ok) p.id else null)
    }

    private fun cancel() { pending?.let { pending = null; delete(it.id) } }

    fun delete(id: Int) {
        views.remove(id)
        runCatching { host.deleteAppWidgetId(id) }
    }

    /** 保存データに無い ID を返却する（追加の途中でプロセスが終わった時など） */
    fun prune(keep: Set<Int>) {
        runCatching { host.appWidgetIds }.getOrDefault(IntArray(0)).filter { it !in keep && it != pending?.id }.forEach { delete(it) }
    }

    /** 表示用の View。提供元のアプリが無くなっていれば null */
    fun view(id: Int): AppWidgetHostView? {
        val info = info(id) ?: run { views.remove(id); return null }
        val v = views.getOrPut(id) { host.createView(act, id, info).apply { setPadding(0, 0, 0, 0) } }
        (v.parent as? ViewGroup)?.removeView(v)
        return v
    }

    /** 置いた大きさ [dp] をウィジェットに伝える（大きさで中身を切り替える物がある） */
    fun resized(id: Int, w: Float, h: Float) {
        views[id]?.let { v -> runCatching { v.updateAppWidgetSize(Bundle(), listOf(SizeF(w, h))) } }
    }
}
