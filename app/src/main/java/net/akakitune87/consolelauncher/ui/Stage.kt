package net.akakitune87.consolelauncher.ui

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

/** 遷移のイージング（app.js: cubic-bezier(.22,.8,.24,1)） */
private val EaseGo = CubicBezierEasing(.22f, .8f, .24f, 1f)
/** 引き戻し（.page.snap: cubic-bezier(.2,.9,.2,1) .28s） */
private val EaseSnap = CubicBezierEasing(.2f, .9f, .2f, 1f)

/**
 * ノード間の移動。
 * 遷移中は旧ページと新ページを「隣り合ったパネル」として同時に描き、ドラッグ位置から連続して流す（拡大・フェードなし）。
 */
class Nav(private val s: NodeState) {
    var current by mutableStateOf("overview"); private set
    var folderId by mutableStateOf<String?>(null)

    // 遷移中: from → current。progress 0→1、fromPx はドラッグしていた位置
    var from by mutableStateOf<String?>(null); private set
    private var dirX = 0; private var dirY = 0
    /** STACKS ⇄ フォルダの中身: 横スライドではなく拡大・縮小（true = 入る / false = 出る / null = スライド） */
    var zoomIn by mutableStateOf<Boolean?>(null); private set
    /** 拡大の中心（ステージ内の割合）。遷移開始時に、タップしたフォルダの位置で固定する */
    var zoomOrigin = androidx.compose.ui.graphics.TransformOrigin.Center; private set
    /** フォルダ一覧の各フォルダの中心（ルート座標）と、ステージの範囲（ルート座標） */
    val tileCenter = HashMap<String, Offset>()
    var stageRect = androidx.compose.ui.geometry.Rect.Zero
    private var fromPx = Offset.Zero
    val progress = Animatable(1f)
    private var job: Job? = null

    // ドラッグ中
    var drag by mutableStateOf(Offset.Zero)
    var dragTarget by mutableStateOf<String?>(null)
    var dragDir by mutableStateOf(0 to 0)
    /** 隣接リンクの強調（ドラッグ中の行き先） */
    var hot by mutableStateOf<Pair<Int, Int>?>(null)
    /** 遷移演出（ビーム・グリッド・ルートログ） */
    var warp by mutableStateOf<WarpSpec?>(null)
    private var warpSeq = 0

    /** ページ間隔（W/H = ステージ + 28px） */
    var pitchX = 1f; var pitchY = 1f
    var scope: CoroutineScope? = null

    /** 背景カメラの目標（BgRenderer が描画スレッドから読む） */
    @Volatile var cam = floatArrayOf(0f, 0f)
    @Volatile var scene = floatArrayOf(0f, 0f, 0f, 0f)

    fun neighbor(id: String, sx: Int, sy: Int): String? {
        if (abs(sx) + abs(sy) != 1) return null
        val n = s.map.all[id] ?: return null
        // 中の階層（フォルダの中身）はスワイプで出入りしない
        if (n.inner) return null
        val nb = s.map.all.values.firstOrNull { !it.inner && it.x == n.x + sx && it.y == n.y + sy } ?: return null
        return nb.id
    }

    fun curFolder() = s.folders.firstOrNull { it.id == folderId }

    fun pathOf(id: String): String =
        if (id == "folder") "stack/" + slug(curFolder()?.name ?: "null")
        else (s.map.all[id]?.path ?: "") + (s.map.userOf(id)?.let { "/" + slug(it.name) } ?: "")

    private fun slug(v: String) = v.lowercase().replace(Regex("\\s+"), "-").replace(Regex("[^\\w\\-\\u3040-\\u30FF\\u4E00-\\u9FFF]"), "")

    /** 画面を移動。fromPx: 指で引っ張っていた位置（そこから連続して流れる） */
    fun go(id: String, fromPx: Offset = Offset.Zero) {
        val to = s.map.all[id] ?: return
        if (id == "folder") {
            if (curFolder() == null) folderId = s.folders.firstOrNull()?.id
            if (folderId == null) return
        }
        val cur = s.map.all[current] ?: s.map.all["overview"]!!
        if (id == current) { drag = Offset.Zero; dragTarget = null; return }
        if (s.dockEdit && id != "overview") s.dockEdit = false
        if (id != "overview") s.dockPanel = 0
        s.map.moving = null; s.widgetEdit = null
        val dx = sign((to.x - cur.x).toFloat()).toInt()
        val dy = sign((to.y - cur.y).toFloat()).toInt()
        // 親 ⇄ 中の階層は拡大・縮小で移る
        val zoom = when {
            to.inner && to.parent == cur.id -> true
            cur.inner && cur.parent == to.id -> false
            else -> null
        }
        if (zoom != null) {
            val c = if (to.id == "folder" || cur.id == "folder") folderId?.let { tileCenter[it] } else null
            val r = stageRect
            zoomOrigin = if (c != null && r.width > 0 && r.height > 0)
                androidx.compose.ui.graphics.TransformOrigin(((c.x - r.left) / r.width).coerceIn(0f, 1f), ((c.y - r.top) / r.height).coerceIn(0f, 1f))
            else androidx.compose.ui.graphics.TransformOrigin.Center
        }
        zoomIn = zoom
        // 遷移中にさらに移動した時は、現在ページの今の位置から続ける
        val startPx = if (zoom != null) Offset.Zero else if (from != null) offsetOf(current) else fromPx
        job?.cancel()
        this.fromPx = startPx
        dirX = dx; dirY = dy
        from = current
        current = id
        drag = Offset.Zero; dragTarget = null; hot = null
        cam = floatArrayOf(to.x.toFloat(), to.y.toFloat())
        scene = to.scene.copyOf()
        s.pokeAt = SystemClock.uptimeMillis()
        s.haptic()
        s.log("ROUTE", "/" + pathOf(id))
        val hex = Integer.toHexString((Math.random() * 0xffff).toInt()).uppercase().padStart(4, '0')
        warp = WarpSpec(++warpSeq, dx, dy,
            listOf(
                ">> ROUTE node://${pathOf(id)}",
                if (zoom != null) ">> ZOOM ${if (zoom) "IN" else "OUT"}  HOP 0x$hex"
                else ">> VEC (${if (dx >= 0) "+" else ""}$dx,${if (dy <= 0) "+" else "-"}${kotlin.math.abs(dy)})  HOP 0x$hex",
                ">> LINK ${to.en} ESTABLISHED",
            ).joinToString("\n"))
        if (id == "geo") s.geo.requestLocation(false) // 位置情報は ↑ GEO に入った時だけ取得
        val dist = hypot(startPx.x, startPx.y) / s.act.resources.displayMetrics.density
        val dur = if (zoom != null) 420 else (380 - min(140f, dist * .6f)).roundToInt()
        job = scope?.launch {
            progress.snapTo(0f)
            progress.animateTo(1f, tween(dur, easing = EaseGo))
            from = null; zoomIn = null
        } ?: run { from = null; zoomIn = null; null }
    }

    /** 戻る: シート → ドック編集 → 親ノード */
    fun back() {
        if (s.sheet != null) { s.closeSheet(); return }
        if (s.dockEdit) { s.dockEdit = false; return }
        if (s.map.moving != null) { s.map.moving = null; return }
        if (s.widgetEdit != null) { s.widgetEdit = null; return }
        val p = s.map.all[current]?.parent ?: return
        go(p)
    }

    /** ホームボタン: すべて閉じて概要へ */
    fun home() {
        s.closeSheet(); s.dockEdit = false; s.query = ""; s.dockPanel = 0
        if (current != "overview") go("overview")
    }

    /**
     * 拡大・縮小の遷移中のページの見え方（scale, alpha）。スライド中・停止中は null。
     * 一覧は手前へ広がりながら消え、中身はフォルダの位置から広がって現れる（戻る時は逆）。
     */
    fun zoomOf(id: String): Pair<Float, Float>? {
        val z = zoomIn ?: return null
        val f = from ?: return null
        val p = EaseGo.transform(progress.value.coerceIn(0f, 1f))
        val e = if (z) p else 1f - p // 0 = 一覧 / 1 = 中身
        val inner = if (z) current else f
        return if (id == inner) (.12f + .88f * e) to (e * 1.4f).coerceIn(0f, 1f)
        else (1f + 1.6f * e) to (1f - e * 1.5f).coerceIn(0f, 1f)
    }

    /** ページ id の現在の表示位置（px） */
    fun offsetOf(id: String): Offset {
        val f = from
        if (f != null && zoomIn != null) return Offset.Zero
        if (f != null) {
            val p = EaseGo.transform(progress.value.coerceIn(0f, 1f))
            val end = Offset(-dirX * pitchX, -dirY * pitchY)
            val old = fromPx + (end - fromPx) * p
            if (id == f) return old
            if (id == current) return old + Offset(dirX * pitchX, dirY * pitchY)
        } else {
            if (id == current) return drag
            if (id == dragTarget) return drag + Offset(dragDir.first * pitchX, dragDir.second * pitchY)
        }
        return Offset(10f * pitchX, 0f)
    }

    // ---- スクロール領域（縦スワイプはスクロールが端にある時だけノード移動） ----
    /** block=false: 縦スクロール領域 / block=true: ここで始まったスワイプはノード移動にしない（横スクロール中のチップ列・入力欄・ドック編集） */
    private class Scroller(val page: String, val coords: () -> LayoutCoordinates?, val state: ScrollableState?, val block: Boolean, val hOnly: Boolean = false)
    private val scrollers = HashMap<Any, Scroller>()
    fun register(key: Any, page: String, coords: () -> LayoutCoordinates?, state: ScrollableState?, block: Boolean = false, hOnly: Boolean = false) { scrollers[key] = Scroller(page, coords, state, block, hOnly) }
    fun unregister(key: Any) { scrollers.remove(key) }
    private fun hit(sc: Scroller, p: Offset) = (sc.page == current || sc.page == "*") &&
        sc.coords()?.takeIf { it.isAttached }?.boundsInRoot()?.contains(p) == true
    fun scrollerAt(p: Offset): ScrollableState? = scrollers.values.firstOrNull { !it.block && hit(it, p) }?.state
    fun blockedAt(p: Offset, horizontal: Boolean = false): Boolean = scrollers.values.any { sc ->
        sc.block && sc.hOnly == horizontal && hit(sc, p) && (sc.state == null || sc.state.canScrollForward || sc.state.canScrollBackward)
    }
}

/** スクロール領域を Nav に登録する Modifier（ジェスチャ開始位置で判定する） */
@Composable
fun Modifier.navScroller(s: NodeState, page: String, state: ScrollableState): Modifier {
    val holder = remember { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(page, state) {
        s.nav.register(holder, page, { holder[0] }, state)
        onDispose { s.nav.unregister(holder) }
    }
    return this.onGloballyPositioned { holder[0] = it }
}

/** ここで始まったスワイプではノード移動しない領域（state があれば、それがスクロールできる時だけ） */
@Composable
fun Modifier.navBlocker(s: NodeState, page: String, state: ScrollableState?, horizontalOnly: Boolean = false): Modifier {
    val holder = remember { arrayOfNulls<LayoutCoordinates>(1) }
    DisposableEffect(page, state, horizontalOnly) {
        s.nav.register(holder, page, { holder[0] }, state, block = true, hOnly = horizontalOnly)
        onDispose { s.nav.unregister(holder) }
    }
    return this.onGloballyPositioned { holder[0] = it }
}

/**
 * 画面全体のスワイプ判定（app.js bindGestures と同じ規則）。
 * 子より先（Initial パス）に見て、ノード移動と決めたらそれ以降のイベントを消費する。
 */
fun Modifier.nodeGestures(s: NodeState): Modifier = this.pointerInput(Unit) {
    val nav = s.nav
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        s.pokeAt = SystemClock.uptimeMillis()
        if (nav.from != null) return@awaitEachGesture // 遷移中は触らせない
        val start = down.position
        val t0 = down.uptimeMillis
        val dp = density
        val onTop = start.y < 60 * dp // 画面の上端付近（app.js: clientY < 60）
        val scroller = nav.scrollerAt(start)
        // シート表示中・入力欄やドック編集の上では奪わない
        val blocked = s.sheet != null || nav.blockedAt(start)
        // ドック: 横スワイプはパネル切替に使うのでノード移動にしない（縦は通す）
        val blockedH = nav.blockedAt(start, horizontal = true)
        var mode = 0 // 0 未定 / 1 パン / -1 何もしない
        var target: String? = null
        var dir = 0 to 0
        var last = start
        while (true) {
            val ev = awaitPointerEvent(PointerEventPass.Initial)
            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
            last = ch.position
            val d = ch.position - start
            if (mode == 0 && d.getDistance() > viewConfiguration.touchSlop) {
                mode = -1
                // 斜めに振れても、大きい方の軸として扱う。指と逆方向へカメラが進む
                val (fx, fy) = if (abs(d.x) > abs(d.y)) sign(d.x).toInt() to 0 else 0 to sign(d.y).toInt()
                val nb = if (blocked || (fx != 0 && blockedH)) null else nav.neighbor(nav.current, -fx, -fy)
                if (nb != null) {
                    var ok = true
                    if (fx == 0 && scroller != null) {
                        ok = if (fy > 0) !scroller.canScrollBackward else !scroller.canScrollForward
                    }
                    if (ok) {
                        mode = 1; target = nb; dir = -fx to -fy
                        nav.dragTarget = nb; nav.dragDir = dir; nav.hot = dir
                    }
                }
            }
            if (mode == 1) {
                ch.consume()
                // 進む方向の軸だけ指について動く
                nav.drag = if (dir.first == 0) Offset(0f, d.y * .85f) else Offset(d.x * .85f, 0f)
            }
            if (!ch.pressed) break
        }
        val d = last - start
        val dt = SystemClock.uptimeMillis() - t0
        if (mode == 1) {
            nav.hot = null
            val dist = d.getDistance() / dp
            val fling = dist > 30 && dist / maxOf(dt, 1) > .5f
            if (dist > 90 || fling) {
                nav.go(target!!, nav.drag)
            } else {
                val from = nav.drag
                nav.scope?.launch {
                    animate(0f, 1f, animationSpec = tween(280, easing = EaseSnap)) { v, _ -> nav.drag = from * (1 - v) }
                    nav.drag = Offset.Zero; nav.dragTarget = null
                }
            }
            return@awaitEachGesture
        }
        if (mode == 0 || dt > 600 || blocked) return@awaitEachGesture
        // 上端から下へ → 通知シェード（ノード移動が無い時だけ）
        if (onTop && d.y > 50 * dp && abs(d.x) < 50 * dp) { s.bridge.expandNotifications(); s.log("SHADE", "OPEN") }
    }
}

/** ノードのページを並べて描くステージ */
@Composable
fun Stage(s: NodeState, modifier: Modifier = Modifier) {
    val nav = s.nav
    nav.scope = rememberCoroutineScope()
    val gap = with(LocalDensity.current) { 28.dp.toPx() }
    BoxWithConstraints(modifier.clipToBounds().onGloballyPositioned { nav.stageRect = it.boundsInRoot() }) {
        nav.pitchX = constraints.maxWidth + gap
        nav.pitchY = constraints.maxHeight + gap
        val ids = linkedSetOf<String>()
        nav.from?.let { ids += it }
        ids += nav.current
        nav.dragTarget?.let { ids += it }
        for (id in ids) key(id) {
            Box(
                Modifier.fillMaxSize().graphicsLayer {
                    val z = nav.zoomOf(id)
                    if (z != null) {
                        transformOrigin = nav.zoomOrigin
                        scaleX = z.first; scaleY = z.first; alpha = z.second
                        translationX = 0f; translationY = 0f
                    } else {
                        val o = nav.offsetOf(id)
                        translationX = o.x; translationY = o.y
                        scaleX = 1f; scaleY = 1f; alpha = 1f
                    }
                }
            ) { Page(s, id) }
        }
        Warp(s)
        Links(s)
    }
}

@Composable
private fun Page(s: NodeState, id: String) {
    // .page: padding 24px 16px
    Box(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 24.dp)) {
        when (id) {
            "overview" -> Overview(s)
            "apps" -> AppsPage(s)
            "folders" -> FoldersPage(s)
            "device" -> DevicePage(s)
            "geo" -> GeoPage(s)
            "places" -> PlacesPage(s)
            "notify" -> NotifyPage(s)
            "settings" -> SettingsPage(s)
            "folder" -> FolderPage(s)
            "map" -> MapPage(s)
            else -> {
                val u = s.map.userOf(id)
                val k = u?.let { s.map.kindOf(it) }
                if (k != null) k.page(s, u) else StubPage(s, id)
            }
        }
    }
}

// ---------------------------------------------------------------- 隣接ノードへのリンク

@Composable
private fun Links(s: NodeState) {
    val nav = s.nav
    Box(Modifier.fillMaxSize()) {
        for ((dx, dy) in listOf(0 to -1, 0 to 1, -1 to 0, 1 to 0)) {
            val nb = nav.neighbor(nav.current, dx, dy) ?: continue
            val n = s.map.all[nb] ?: continue
            val label = n.en
            val isHot = nav.hot == (dx to dy)
            val align = when {
                dy < 0 -> Alignment.TopCenter
                dy > 0 -> Alignment.BottomCenter
                dx < 0 -> Alignment.CenterStart
                else -> Alignment.CenterEnd
            }
            val vertical = dx != 0
            Box(
                Modifier.align(align)
                    .padding(top = if (dy < 0) 2.dp else 0.dp, bottom = if (dy > 0) 2.dp else 0.dp)
                    .then(if (vertical) Modifier.verticalText(if (dx < 0) -90f else 90f) else Modifier)
                    .graphicsLayer {
                        val sc = if (isHot) (if (vertical) 1.12f else 1.15f) else 1f
                        scaleX = sc; scaleY = sc
                        alpha = if (isHot) 1f else .7f
                    }
                    .tap(s, onTap = { s.nav.go(nb) })
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    BasicText(label, style = cond(10f, if (isHot) N.hi else N.ink, spacing = .22f).copy(
                        shadow = androidx.compose.ui.graphics.Shadow(N.c(.55f), Offset.Zero, 16f), textAlign = TextAlign.Center))
                    if (!vertical) BasicText(n.jp, style = BaseText.copy(fontSize = androidx.compose.ui.unit.TextUnit(8f, androidx.compose.ui.unit.TextUnitType.Sp), color = N.muted, letterSpacing = androidx.compose.ui.unit.TextUnit(.1f, androidx.compose.ui.unit.TextUnitType.Em)))
                }
            }
        }
    }
}

/** 縦書き風: 回転して縦横の寸法を入れ替える（左は下から上、右は上から下） */
fun Modifier.verticalText(deg: Float) = this
    .layout { m, c ->
        val p = m.measure(Constraints(maxWidth = c.maxHeight.coerceAtMost(Constraints.Infinity), maxHeight = c.maxWidth))
        layout(p.height, p.width) { p.place((p.height - p.width) / 2, (p.width - p.height) / 2) }
    }
    .graphicsLayer { rotationZ = deg }
