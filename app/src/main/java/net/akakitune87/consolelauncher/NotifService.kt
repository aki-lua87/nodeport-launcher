package net.akakitune87.consolelauncher

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference

/**
 * 届いた通知を読み取り、概要画面の一覧に出すためのサービス。
 * 「通知へのアクセス」を許可した時だけ動く。内容は端末内で読むだけで外部には送らない。
 *
 * 一覧はシステムの通知とは別に「届いた順の履歴」を最新 100 件まで保存する（概要には最新 5 件、↖ NOTIFY ノードで全件）。
 * そのため、開いて消えた通知やアプリ側で取り消された通知も一覧には残る。
 */
class NotifService : NotificationListenerService() {

    companion object {
        private const val MAX = 100
        private const val PREF_KEY = "notifHistory"

        @Volatile private var instance: WeakReference<NotifService>? = null
        @Volatile var home: WeakReference<HomeActivity>? = null
        private val main = Handler(Looper.getMainLooper())
        private val notifyUi = Runnable { home?.get()?.emit("notifs", JSONObject()) }

        /** 履歴（新しい順）。サービスが止まっていても読めるよう保存先から復元する */
        private val history = ArrayList<JSONObject>()
        /** 開く時に使う PendingIntent（通知が消えた後も、プロセスが生きている間は保持） */
        private val intents = HashMap<String, PendingIntent>()
        private var loaded = false

        fun get(): NotifService? = instance?.get()

        /** 変化を UI へ（連続で届いた時はまとめて 1 回） */
        fun changed() {
            main.removeCallbacks(notifyUi)
            main.postDelayed(notifyUi, 250)
        }

        @Synchronized
        fun ensureLoaded(ctx: Context) {
            if (loaded) return
            loaded = true
            val raw = ctx.getSharedPreferences("console", Context.MODE_PRIVATE).getString(PREF_KEY, null) ?: return
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) history.add(arr.getJSONObject(i))
            }
        }

        @Synchronized
        private fun persist(ctx: Context) {
            ctx.getSharedPreferences("console", Context.MODE_PRIVATE).edit()
                .putString(PREF_KEY, JSONArray(history).toString()).apply()
        }

        @Synchronized
        fun historyJson(ctx: Context, active: Set<String>): JSONArray {
            ensureLoaded(ctx)
            val arr = JSONArray()
            for (h in history) arr.put(JSONObject(h.toString()).put("active", h.optString("key") in active))
            return arr
        }

        @Synchronized
        fun remove(ctx: Context, id: String): String? {
            ensureLoaded(ctx)
            val h = history.firstOrNull { it.optString("id") == id } ?: return null
            history.remove(h); persist(ctx)
            return h.optString("key")
        }

        @Synchronized
        fun clear(ctx: Context) { ensureLoaded(ctx); history.clear(); intents.clear(); persist(ctx) }

        @Synchronized
        fun find(ctx: Context, id: String): JSONObject? { ensureLoaded(ctx); return history.firstOrNull { it.optString("id") == id } }

        @Synchronized
        fun intentFor(key: String): PendingIntent? = intents[key]
    }

    override fun onListenerConnected() {
        instance = WeakReference(this)
        ensureLoaded(this)
        // 許可した時点で出ている通知も履歴に入れておく（古い順に追加して新しい順に並べる）
        runCatching { (activeNotifications ?: emptyArray()).filter(::wanted).sortedBy { it.postTime }.forEach { record(it, quiet = true) } }
        changed()
    }
    override fun onListenerDisconnected() { instance = null; changed() }
    override fun onNotificationPosted(sbn: StatusBarNotification?) { if (sbn != null && wanted(sbn)) record(sbn); changed() }
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = changed()

    /** 常駐（再生中・実行中など）とグループのまとめ通知を除く */
    private fun wanted(s: StatusBarNotification): Boolean {
        val n = s.notification
        return s.packageName != packageName &&
            s.isClearable && !s.isOngoing &&
            n.flags and Notification.FLAG_FOREGROUND_SERVICE == 0 &&
            n.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
            (n.extras.getCharSequence(Notification.EXTRA_TITLE) != null ||
                n.extras.getCharSequence(Notification.EXTRA_TEXT) != null)
    }

    private val labels = HashMap<String, String>()

    /** 履歴に追加。同じ通知の更新は内容が変わった時だけ先頭へ移す。21 件目以降の最古は消す */
    private fun record(s: StatusBarNotification, quiet: Boolean = false) {
        val ex = s.notification.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString()?.replace('\n', ' ') ?: ""
        val label = labels.getOrPut(s.packageName) {
            runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(s.packageName, 0)).toString() }
                .getOrDefault(s.packageName)
        }
        synchronized(Companion) {
            s.notification.contentIntent?.let { intents[s.key] = it }
            val same = history.firstOrNull { it.optString("key") == s.key }
            if (same != null) {
                if (same.optString("title") == title && same.optString("text") == text) return
                history.remove(same)
            } else if (quiet) {
                // 起動時の取り込みで、既に同じ内容があれば重複させない
                if (history.any { it.optString("pkg") == s.packageName && it.optString("text") == text && it.optString("title") == title }) return
            }
            history.add(0, JSONObject()
                .put("id", "${s.postTime}-${s.key.hashCode()}")
                .put("key", s.key)
                .put("pkg", s.packageName)
                .put("app", label)
                .put("title", title)
                .put("text", text)
                .put("time", s.postTime))
            while (history.size > MAX) history.removeAt(history.size - 1).let { old ->
                val k = old.optString("key")
                if (history.none { it.optString("key") == k }) intents.remove(k)
            }
            persist(this)
        }
    }

    fun activeKeys(): Set<String> = runCatching { (activeNotifications ?: emptyArray()).map { it.key }.toSet() }.getOrDefault(emptySet())

    /**
     * 通知を開く。システムに残っていれば通知シェードと同じ動き（開くと消える通知は消える）。
     * 一覧の履歴は残す。開く先が無くなっていればアプリを起動する。
     */
    fun open(id: String, fallback: (String) -> Boolean): Boolean {
        val h = find(this, id) ?: return false
        val key = h.optString("key")
        val live = runCatching { activeNotifications?.firstOrNull { it.key == key } }.getOrNull()
        val pi = live?.notification?.contentIntent ?: intentFor(key)
        var ok = false
        if (pi != null) {
            ok = try {
                val opts = ActivityOptions.makeBasic()
                if (Build.VERSION.SDK_INT >= 34) {
                    @Suppress("DEPRECATION")
                    opts.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                }
                pi.send(this, 0, null, null, null, null, opts.toBundle()); true
            } catch (e: PendingIntent.CanceledException) { false } catch (e: Exception) { Log.w(HomeActivity.TAG, "notif open", e); false }
        }
        if (!ok) ok = fallback(h.optString("pkg"))
        if (ok && live != null && live.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) cancelNotification(key)
        return ok
    }

    /** 一覧から消す（システムにまだ残っていればそれも消す） */
    fun dismiss(id: String) {
        val key = remove(this, id) ?: return
        if (key in activeKeys()) cancelNotification(key)
        changed()
    }

    fun dismissAll() {
        runCatching { (activeNotifications ?: emptyArray()).filter(::wanted).forEach { cancelNotification(it.key) } }
        clear(this)
        changed()
    }
}
