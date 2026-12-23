package net.akakitune87.consolelauncher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject
import java.util.Locale
import kotlin.math.min

/** bytes → GB 表示（app.js GB） */
private fun gb(b: Double) = if (b >= 1e11) String.format(Locale.US, "%.0f", b / 1e9) else String.format(Locale.US, "%.1f", b / 1e9)

// ---------------------------------------------------------------- [-1,0] 端末: リングゲージ群

@Composable
fun DevicePage(s: NodeState) {
    val d = s.device ?: JSONObject()
    val bat = d.optJSONObject("battery") ?: JSONObject()
    val ram = d.optJSONObject("ram") ?: JSONObject()
    val st = d.optJSONObject("storage") ?: JSONObject()
    val net = d.optJSONObject("network") ?: JSONObject()
    val tr = d.optJSONObject("traffic") ?: JSONObject()
    val scr = d.optJSONObject("screen") ?: JSONObject()
    val up = d.optLong("uptimeMs")
    val level = bat.optInt("level", -1)
    val temp = bat.optDouble("temp", 0.0)
    val ramT = ram.optDouble("total", 0.0); val ramA = ram.optDouble("avail", 0.0)
    val stT = st.optDouble("total", 0.0); val stA = st.optDouble("avail", 0.0)
    val down = net.optDouble("downKbps", 0.0)
    val gauges = listOf(
        GaugeData(maxOf(level, 0) / 100f, if (level >= 0) "$level" else "--", "%", "BATTERY", "電池", level in 0..19),
        GaugeData(if (ramT > 0) (1 - ramA / ramT).toFloat() else 0f, gb(ramT - ramA), "GB", "MEMORY", "メモリ", false),
        GaugeData(if (stT > 0) (1 - stA / stT).toFloat() else 0f, gb(stT - stA), "GB", "STORAGE", "容量", stT > 0 && stA / stT < .1),
        GaugeData(((temp - 20) / 25).toFloat(), String.format(Locale.US, "%.1f", temp), "°C", "THERMAL", "温度", temp > 40),
        GaugeData(min(1f, (down / 500000).toFloat()), "${Math.round(down / 1000)}", "Mbps", "LINK", net.optString("type", "回線").ifEmpty { "回線" }, false),
        GaugeData(min(1f, up / 3600e3f / 72f), "${up / 3600_000}", "h", "UPTIME", "稼働", false),
    )
    val list = rememberLazyListState()
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().navScroller(s, "device", list).scrollMask(),
        contentPadding = PaddingValues(start = 2.dp, end = 4.dp, bottom = 18.dp)) {
        item(key = "head") { PageHead("NODE://SYS", "端末", d.optString("model"), align = "right") }
        items(2, key = { "g$it" }) { r ->
            Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (c in 0 until 3) Box(Modifier.weight(1f)) { Gauge(gauges[r * 3 + c]) }
            }
        }
        item(key = "sec") { SecHead("HARDWARE", "端末") }
        item(key = "spec") {
            val rows = listOf(
                "MODEL" to d.optString("model"),
                "ANDROID" to "${d.optString("android")} (SDK ${d.optInt("sdk")})",
                "PATCH" to d.optString("patch"),
                "CPU" to "${d.optInt("cores")} cores · ${d.optString("abi")}",
                "DISPLAY" to "${scr.optInt("w")}×${scr.optInt("h")} @ ${scr.optInt("dpi")}dpi",
                "CHARGE" to "${if (bat.optBoolean("charging")) "CHARGING · " + bat.optString("plugged") else "DISCHARGING"} · ${bat.optInt("voltage")}mV",
                "TRAFFIC" to "RX ${gb(tr.optDouble("rx", 0.0))}G · TX ${gb(tr.optDouble("tx", 0.0))}G",
            )
            Column(Modifier.fillMaxWidth().background(N.p(.9f))) {
                for ((k, v) in rows) {
                    Row(Modifier.fillMaxWidth().drawBehind {
                        drawLine(N.i(.15f), Offset(0f, size.height - .5f), Offset(size.width, size.height - .5f), 1f)
                    }) {
                        BasicText(k, style = mono(9f, N.ink, bold = true, spacing = .08f).copy(shadow = null),
                            modifier = Modifier.weight(.34f).background(N.c(.14f)).padding(horizontal = 8.dp, vertical = 6.dp))
                        BasicText(v, style = mono(11f, N.hi).copy(shadow = null),
                            modifier = Modifier.weight(.66f).padding(horizontal = 8.dp, vertical = 6.dp))
                    }
                }
            }
        }
    }
}

data class GaugeData(val v: Float, val value: String, val unit: String, val en: String, val jp: String, val warn: Boolean)

/** リングゲージ（.gauge）: 下地の円盤＋目盛りリング＋値の円弧、中央に数値 */
@Composable
private fun Gauge(g: GaugeData) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.widthIn(max = 104.dp).fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxSize()) {
                val k = size.width / 100f
                // .dark .g-dial::before: radial-gradient(p .94 60%, p .6 72%, transparent 74%)（inset 2%）
                drawCircle(Brush.radialGradient(0f to N.p(.94f), .6f to N.p(.94f), .72f to N.p(.6f), .74f to Color.Transparent,
                    center = center, radius = 48 * k), 48 * k)
                drawCircle(N.i(.14f), 40 * k, style = Stroke(6 * k))
                if (g.v > 0f) drawIntoCanvas { cv ->
                    val p = androidx.compose.ui.graphics.Paint().asFrameworkPaint().apply {
                        isAntiAlias = true; style = android.graphics.Paint.Style.STROKE; strokeWidth = 6 * k
                        color = (if (g.warn) N.red else N.ink).toArgb()
                        setShadowLayer(4 * density, 0f, 0f, (if (g.warn) Color(255, 80, 60).copy(alpha = .8f) else N.c(.85f)).toArgb())
                    }
                    val r = 40 * k
                    cv.nativeCanvas.drawArc(center.x - r, center.y - r, center.x + r, center.y + r, -90f, 360f * g.v.coerceIn(0f, 1f), false, p)
                }
                drawCircle(N.i(.35f), 46 * k, style = Stroke(1.5f * k, pathEffect = PathEffect.dashPathEffect(floatArrayOf(1 * k, 4 * k))))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                BasicText(g.value, style = big(22f).copy(shadow = androidx.compose.ui.graphics.Shadow(N.c(.6f), Offset.Zero, 20f)))
                BasicText(g.unit, style = mono(8f, N.muted))
            }
        }
        Column(Modifier.padding(top = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            BasicText(g.en, style = cond(11f, N.ink, spacing = .12f))
            BasicText(g.jp, style = BaseText.copy(fontSize = 9.sp, fontWeight = FontWeight.Medium, color = N.muted))
        }
    }
}

// ---------------------------------------------------------------- [-2,0] 設定

private val SYS = listOf(
    Triple("wifi", "WI-FI", "Wi-Fi"), Triple("bluetooth", "BT", "Bluetooth"), Triple("display", "DISPLAY", "画面・明るさ"),
    Triple("sound", "SOUND", "音・バイブ"), Triple("notifications", "NOTIFY", "通知"), Triple("battery", "POWER", "電池"),
    Triple("storage", "STORAGE", "ストレージ"), Triple("apps", "APPS", "アプリ管理"), Triple("location", "GPS", "位置情報"),
    Triple("security", "SECURE", "セキュリティ"), Triple("wallpaper", "WALL", "壁紙"), Triple("main", "ALL", "すべての設定"),
)

@Composable
fun SettingsPage(s: NodeState) {
    val list = rememberLazyListState()
    LazyColumn(state = list, modifier = Modifier.fillMaxSize().navScroller(s, "settings", list).scrollMask(),
        contentPadding = PaddingValues(start = 2.dp, end = 4.dp, bottom = 18.dp)) {
        item(key = "head") { PageHead("NODE://SYS/CONFIG", "設定", "SYSTEM LINKS · LAUNCHER CONFIG") }
        item(key = "l") { SecHead("LAUNCHER", "このランチャー", top = 2.dp) }
        item(key = "fx") {
            Opt(s, "背景エフェクト", "LOW ほど電池にやさしい", listOf("high" to "HIGH", "mid" to "MID", "low" to "LOW", "off" to "OFF"), s.fx) { v ->
                s.fx = v; s.prefs.putStr("fx", v); s.log("FX", v.uppercase())
            }
        }
        item(key = "hp") {
            Opt(s, "触覚フィードバック", "タップ時の振動", listOf("1" to "ON", "0" to "OFF"), if (s.hapticsOn) "1" else "0") { v ->
                s.hapticsOn = v == "1"; s.prefs.putBool("haptics", s.hapticsOn)
            }
        }
        item(key = "m") { SecHead("MAP", "マップ") }
        item(key = "map") {
            AppRow(s, 0, "MAP", "EDIT", "マップ編集", "ノードを好きな位置に追加・移動・削除", arrow = "▶") { s.haptic(); s.nav.go("map") }
        }
        item(key = "w") { SecHead("WALLPAPER", "壁紙") }
        item(key = "wpick") {
            Box(Modifier.padding(bottom = 5.dp)) {
                AppRow(s, 0, "WALL", "PICK", "壁紙を選ぶ", "写真から選ぶ（端末内にコピーして使います）", arrow = "↗") { s.haptic(); s.pickWallpaper() }
            }
        }
        if (s.wallpaper != null) {
            item(key = "wdim") {
                Box(Modifier.padding(bottom = 5.dp)) {
                    Opt(s, "壁紙の暗さ", "文字が読みにくい時は暗めに", listOf("0" to "0%", "30" to "30%", "60" to "60%"), s.wallDim) { v ->
                        s.wallDim = v; s.prefs.putStr("wallDim", v)
                    }
                }
            }
            item(key = "wclear") {
                AppRow(s, 1, "WALL", "CLEAR", "壁紙を外す", "背景エフェクトだけに戻す", arrow = "×") { s.haptic(); s.clearWallpaper() }
            }
        }
        item(key = "s") { SecHead("SYSTEM", "端末の設定を開く") }
        items(SYS.size, key = { "sys$it" }) { i ->
            val (k, en, jp) = SYS[i]
            Box(Modifier.padding(bottom = if (i < SYS.size - 1) 5.dp else 0.dp)) {
                AppRow(s, i, en, (i + 1).toString().padStart(2, '0'), jp, "android.settings.$k", arrow = "↗") {
                    s.haptic(); s.log("SETTINGS", k); s.bridge.openSettings(k)
                }
            }
        }
        item(key = "e") { SecHead("ESCAPE", "脱出経路") }
        item(key = "home") { Box(Modifier.padding(bottom = 5.dp)) { AppRow(s, 0, "HOME", "DEFAULT", "既定のホームアプリを変更", "普段のランチャーに戻す時はここから", arrow = "↗") { s.haptic(); s.bridge.openHomeSettings() } } }
        item(key = "reload") { AppRow(s, 1, "RELOAD", "UI", "UI を再読み込み", "表示がおかしい時に", arrow = "↻") { s.act.reloadUi() } }
        item(key = "note") {
            BasicText("画面が固まった時も、通知シェードの歯車 → アプリ → デフォルトのアプリ → ホームアプリ から元のランチャーに戻せます。",
                style = BaseText.copy(fontSize = 10.sp, color = N.muted), modifier = Modifier.padding(horizontal = 2.dp, vertical = 10.dp))
        }
    }
}

/** 設定の 1 行（.opt）: 左に名前と説明、右に切り替え（.seg） */
@Composable
private fun Opt(s: NodeState, name: String, sub: String, opts: List<Pair<String, String>>, cur: String, onPick: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(N.p(.84f)).border(1.dp, N.line).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(name, style = BaseText.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold, color = N.hi))
            BasicText(sub, style = BaseText.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Medium, color = N.muted))
        }
        Row(Modifier.border(1.dp, N.line).navBlocker(s, "settings", null)) {
            for ((v, l) in opts) {
                val on = v == cur
                Box(Modifier.background(if (on) N.ink else Color.Transparent).tap(s) { if (v != cur) { onPick(v); s.haptic() } }
                    .padding(horizontal = 10.dp, vertical = 6.dp)) {
                    BasicText(l, style = mono(10f, if (on) N.mint else N.ink, bold = true).copy(shadow = null))
                }
            }
        }
    }
}
