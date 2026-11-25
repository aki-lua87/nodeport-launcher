package net.akakitune87.consolelauncher

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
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
 * 届いている通知を読み取り、概要画面の一覧に出すためのサービス。
 * 「通知へのアクセス」を許可した時だけ動く。内容は端末内で読むだけで外部には送らない。
 */
class NotifService : NotificationListenerService() {

    companion object {
        @Volatile private var instance: WeakReference<NotifService>? = null
        @Volatile var home: WeakReference<HomeActivity>? = null
        private val main = Handler(Looper.getMainLooper())
        private val notifyUi = Runnable { home?.get()?.emit("notifs", JSONObject()) }

        fun get(): NotifService? = instance?.get()

        /** 変化を UI へ（連続で届いた時はまとめて 1 回） */
        fun changed() {
            main.removeCallbacks(notifyUi)
            main.postDelayed(notifyUi, 250)
        }
    }

    override fun onListenerConnected() { instance = WeakReference(this); changed() }
    override fun onListenerDisconnected() { instance = null; changed() }
    override fun onNotificationPosted(sbn: StatusBarNotification?) = changed()
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = changed()

    /** 常駐（再生中・実行中など）とグループのまとめ通知を除いた一覧 */
    private fun visible(): List<StatusBarNotification> = try {
        (activeNotifications ?: emptyArray()).filter { s ->
            val n = s.notification
            s.packageName != packageName &&
                s.isClearable && !s.isOngoing &&
                n.flags and Notification.FLAG_FOREGROUND_SERVICE == 0 &&
                n.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
                (n.extras.getCharSequence(Notification.EXTRA_TITLE) != null ||
                    n.extras.getCharSequence(Notification.EXTRA_TEXT) != null)
        }.sortedByDescending { it.postTime }
    } catch (e: Exception) { Log.w(HomeActivity.TAG, "notif list", e); emptyList() }

    fun listJson(): JSONArray {
        val pm = packageManager
        val labels = HashMap<String, String>()
        val arr = JSONArray()
        for (s in visible().take(60)) {
            val ex = s.notification.extras
            val label = labels.getOrPut(s.packageName) {
                runCatching { pm.getApplicationLabel(pm.getApplicationInfo(s.packageName, 0)).toString() }.getOrDefault(s.packageName)
            }
            val text = ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT)
            arr.put(JSONObject()
                .put("key", s.key)
                .put("pkg", s.packageName)
                .put("app", label)
                .put("title", ex.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "")
                .put("text", text?.toString()?.replace('\n', ' ') ?: "")
                .put("sub", ex.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString() ?: "")
                .put("time", s.postTime))
        }
        return arr
    }

    /** 通知シェードでタップした時と同じ動き: contentIntent を開き、自動で消える通知なら消す */
    fun open(key: String, fallback: (String) -> Boolean): Boolean {
        val s = activeNotifications?.firstOrNull { it.key == key } ?: return false
        val n = s.notification
        var ok = false
        n.contentIntent?.let { pi ->
            ok = try {
                val opts = ActivityOptions.makeBasic()
                if (Build.VERSION.SDK_INT >= 34) {
                    @Suppress("DEPRECATION")
                    opts.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                }
                pi.send(this, 0, null, null, null, null, opts.toBundle()); true
            } catch (e: PendingIntent.CanceledException) { false }
        }
        if (!ok) ok = fallback(s.packageName)
        if (ok && n.flags and Notification.FLAG_AUTO_CANCEL != 0) cancelNotification(key)
        return ok
    }

    fun dismiss(key: String) = cancelNotification(key)
    fun dismissAll() = visible().forEach { cancelNotification(it.key) }
}
