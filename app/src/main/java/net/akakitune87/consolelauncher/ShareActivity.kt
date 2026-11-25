package net.akakitune87.consolelauncher

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/**
 * 他アプリの「共有」から URL を受け取る受け口（画面は出さない）。
 * ランチャー本体（HomeActivity）を共有先にすると挙動が不安定になるので分けている。
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()
            startActivity(Intent(this, HomeActivity::class.java).apply {
                putExtra(HomeActivity.EXTRA_SHARE_TEXT, text)
                putExtra(HomeActivity.EXTRA_SHARE_SUBJECT, subject)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            })
        }
        finish()
    }
}
