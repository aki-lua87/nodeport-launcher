package net.akakitune87.consolelauncher.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/** ノードの種類: ウィジェット */
val WidgetKind = NodeKind("widget", "WIDGET", "ウィジェット", "ほかのアプリのウィジェットを置く", floatArrayOf(.2f, .2f, 0f, .4f), page = { _, _ ->
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { BasicText("ウィジェットの追加は次の更新で使えるようになります", style = BaseText) }
})
