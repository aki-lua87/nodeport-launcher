package net.akakitune87.consolelauncher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject

/**
 * ユーザが追加したノード。data は種類ごとの設定（中身は NodeKind だけが知っている）。
 * 保存先: prefs "userNodes" = [{id, kind, x, y, name, data}]
 */
data class UserNode(val id: String, val kind: String, val x: Int, val y: Int, val name: String, val data: JSONObject = JSONObject())

/**
 * 追加できるノードの種類。新しい種類を足す時は NODE_KINDS に 1 つ加えるだけで、
 * マップ編集の選択肢・スワイプ移動・アドレスバー・保存はそのまま使える。
 */
class NodeKind(
    val id: String, val en: String, val jp: String, val desc: String,
    /** 背景シェーダの表情（Node.scene と同じ） */
    val scene: FloatArray,
    val page: @Composable (NodeState, UserNode) -> Unit,
    /** ノードを消す時の後始末 */
    val onRemove: (NodeState, UserNode) -> Unit = { _, _ -> },
)

val NODE_KINDS: List<NodeKind> = listOf(WidgetKind)

/** マップ全体（標準ノード＋ユーザのノード）。座標は y が下向き正（画面の表示だけ上を＋にする） */
class NodeMap(private val s: NodeState) {
    var user by mutableStateOf(emptyList<UserNode>()); private set
    /** id → ノード（標準＋ユーザ） */
    var all by mutableStateOf(CORE_NODES); private set
    /** マップ編集で移動中のノード */
    var moving by mutableStateOf<String?>(null)
    /** 保存データが壊れていて読めなかった（この時はウィジェットの後始末をしない） */
    var loadFailed = false; private set

    fun load() {
        val raw = s.act.prefs.getString("userNodes", null)
        val arr = s.prefs.json("userNodes") as? JSONArray
        loadFailed = raw != null && arr == null
        val list = (0 until (arr?.length() ?: 0)).mapNotNull { arr!!.optJSONObject(it) }.map {
            UserNode(it.optString("id"), it.optString("kind"), it.optInt("x"), it.optInt("y"), it.optString("name"), it.optJSONObject("data") ?: JSONObject())
        }
        user = repair(list)
        rebuild()
    }

    private fun save() {
        s.prefs.putRaw("userNodes", JSONArray(user.map {
            JSONObject().put("id", it.id).put("kind", it.kind).put("x", it.x).put("y", it.y).put("name", it.name).put("data", it.data)
        }).toString())
    }

    private fun set(list: List<UserNode>) { user = list; rebuild(); save() }

    fun userOf(id: String) = user.firstOrNull { it.id == id }
    fun kindOf(n: UserNode) = NODE_KINDS.firstOrNull { it.id == n.kind }

    private fun rebuild() {
        val parents = reach(user)
        all = CORE_NODES + user.associate { u ->
            val k = kindOf(u)
            u.id to Node(u.id, u.x, u.y, u.name.uppercase(), k?.jp ?: "", (k?.en ?: "NODE").lowercase(),
                parents[u.x to u.y]?.let { p -> idAt(p, user) } ?: "overview", k?.scene ?: floatArrayOf(0f, 0f, 0f, 0f))
        }
    }

    // ---- 座標 ----
    private fun coreCells() = CORE_NODES.values.filter { !it.inner }.map { it.x to it.y }
    private fun idAt(c: Pair<Int, Int>, us: List<UserNode>) =
        CORE_NODES.values.firstOrNull { !it.inner && it.x == c.first && it.y == c.second }?.id
            ?: us.firstOrNull { it.x == c.first && it.y == c.second }?.id

    /** 概要からスワイプでたどれるマス → 一つ手前のマス */
    private fun reach(us: List<UserNode>): Map<Pair<Int, Int>, Pair<Int, Int>?> {
        val cells = (coreCells() + us.map { it.x to it.y }).toSet()
        val seen = LinkedHashMap<Pair<Int, Int>, Pair<Int, Int>?>()
        seen[0 to 0] = null
        val q = ArrayDeque(listOf(0 to 0))
        while (q.isNotEmpty()) {
            val c = q.removeFirst()
            for (n in around(c)) if (n in cells && n !in seen) { seen[n] = c; q.add(n) }
        }
        return seen
    }

    private fun around(c: Pair<Int, Int>) = listOf(c.first to c.second - 1, c.first + 1 to c.second, c.first to c.second + 1, c.first - 1 to c.second)

    /** 全ノードが別々のマスにあり、概要からたどれるか */
    private fun valid(us: List<UserNode>): Boolean {
        val cells = coreCells() + us.map { it.x to it.y }
        return cells.toSet().size == cells.size && reach(us).size == cells.size
    }

    /** 今後の更新で標準ノードと重なった時など、置けない場所のノードは空いている隣へ移す */
    private fun repair(list: List<UserNode>): List<UserNode> {
        if (valid(list)) return list
        var ok = emptyList<UserNode>()
        var rest = list
        while (true) { // 置けるものから順に確定する（つながった先は後の周で確定）
            val n = rest.firstOrNull { valid(ok + it) } ?: break
            ok = ok + n; rest = rest - n
        }
        for (n in rest) freeCells(ok).minByOrNull { kotlin.math.abs(it.first - n.x) + kotlin.math.abs(it.second - n.y) }
            ?.let { ok = ok + n.copy(x = it.first, y = it.second) }
        return ok
    }

    /** どれかのノードと上下左右で隣り合う空きマス */
    private fun freeCells(us: List<UserNode>): Set<Pair<Int, Int>> {
        val cells = (coreCells() + us.map { it.x to it.y }).toSet()
        return cells.flatMap { around(it) }.filter { it !in cells }.toSet()
    }

    /** マップ編集で選べるマス。移動中はそこへ移しても道が切れない所だけ */
    fun openCells(): Set<Pair<Int, Int>> {
        val m = moving?.let { userOf(it) } ?: return freeCells(user)
        val others = user.filter { it.id != m.id }
        return freeCells(others).filter { it != (m.x to m.y) && valid(others + m.copy(x = it.first, y = it.second)) }.toSet()
    }

    fun canRemove(id: String) = valid(user.filter { it.id != id })

    // ---- 操作 ----
    fun add(kind: NodeKind, cell: Pair<Int, Int>, name: String): UserNode {
        val base = name.trim().ifEmpty {
            val used = user.map { it.name }.toSet()
            generateSequence(1) { it + 1 }.map { if (it == 1) kind.en else "${kind.en} $it" }.first { it !in used }
        }
        val n = UserNode("u" + java.lang.Long.toString(System.currentTimeMillis(), 36), kind.id, cell.first, cell.second, base)
        set(user + n)
        s.log("NODE_ADD", base)
        return n
    }

    fun rename(id: String, name: String) = set(user.map { if (it.id == id) it.copy(name = name) else it })
    fun setData(id: String, data: JSONObject) = set(user.map { if (it.id == id) it.copy(data = data) else it })

    fun move(cell: Pair<Int, Int>) {
        val id = moving ?: return
        moving = null
        set(user.map { if (it.id == id) it.copy(x = cell.first, y = cell.second) else it })
        s.log("NODE_MOVE", id)
    }

    fun remove(id: String) {
        val n = userOf(id) ?: return
        kindOf(n)?.onRemove?.invoke(s, n)
        set(user.filter { it.id != id })
        s.log("NODE_DEL", n.name)
    }
}

// ---------------------------------------------------------------- マップ編集（設定の「中」）

@Composable
fun MapPage(s: NodeState) {
    val m = s.map
    val moving = m.moving?.let { m.userOf(it) }
    Column(Modifier.fillMaxSize()) {
        PageHead("NODE://SYS/CONFIG/MAP", "マップ編集", "TAP + → ADD · TAP NODE → EDIT")
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicText(
                if (moving != null) "「${moving.name}」の移動先をタップしてください" else "＋ のマスをタップするとノードを追加できます。追加したノードをタップすると編集できます。",
                style = BaseText.copy(fontSize = 11.sp, color = if (moving != null) N.hi else N.ink), modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
            )
            if (moving != null) SmallBtn(s, "やめる") { m.moving = null }
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val availW = maxWidth
            val nodes = m.all.values.filter { !it.inner }
            val open = m.openCells()
            val xs = nodes.map { it.x } + open.map { it.first }
            val ys = nodes.map { it.y } + open.map { it.second }
            val x0 = xs.min(); val y0 = ys.min()
            val cols = xs.max() - x0 + 1; val rows = ys.max() - y0 + 1
            // 画面に収まる大きさ。小さくなりすぎる時はスクロール
            val cw = (maxWidth / cols).coerceIn(44.dp, 84.dp)
            val ch = (maxHeight / rows).coerceIn(46.dp, 68.dp)
            Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState()).verticalScroll(rememberScrollState())) {
                Box(Modifier.size(maxOf(cw * cols, availW), ch * rows), contentAlignment = Alignment.TopCenter) {
                    Box(Modifier.size(cw * cols, ch * rows)) {
                        // 隣り合うノードを結ぶ線
                        Canvas(Modifier.fillMaxSize()) {
                            val at = nodes.map { it.x to it.y }.toSet()
                            val p = { x: Int, y: Int -> Offset((x - x0 + .5f) * cw.toPx(), (y - y0 + .5f) * ch.toPx()) }
                            for ((x, y) in at) {
                                if (x + 1 to y in at) drawLine(N.line, p(x, y), p(x + 1, y), 1.dp.toPx())
                                if (x to y + 1 in at) drawLine(N.line, p(x, y), p(x, y + 1), 1.dp.toPx())
                            }
                        }
                        for ((x, y) in open) Box(
                            Modifier.offset(cw * (x - x0), ch * (y - y0)).size(cw, ch).padding(5.dp)
                                .background(if (moving != null) N.c(.22f) else N.p(.5f)).border(1.dp, if (moving != null) N.ink else N.i(.22f))
                                .tap(s) { s.haptic(); if (moving != null) m.move(x to y) else addNodeSheet(s, x to y) },
                            contentAlignment = Alignment.Center,
                        ) { BasicText(if (moving != null) "▣" else "＋", style = mono(14f, if (moving != null) N.hi else N.muted)) }
                        for (n in nodes) {
                            val u = m.userOf(n.id)
                            val on = moving?.id == n.id
                            Column(
                                Modifier.offset(cw * (n.x - x0), ch * (n.y - y0)).size(cw, ch).padding(4.dp)
                                    .background(when { on -> N.ink; u != null -> N.mint; else -> N.p(.92f) })
                                    .border(1.dp, if (u != null) N.ink else N.line)
                                    .tap(s) {
                                        s.haptic()
                                        when {
                                            moving != null -> m.moving = null
                                            u != null -> nodeSheet(s, u)
                                            else -> s.toast("「${n.jp}」は標準ノードなので動かせません")
                                        }
                                    },
                                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                            ) {
                                BasicText(n.en, style = cond(8f, if (on) N.mint else if (u != null) N.hi else N.ink, spacing = 0f).copy(shadow = null, textAlign = TextAlign.Center),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                BasicText(n.jp, style = BaseText.copy(fontSize = 7.5.sp, color = if (on) N.mint else N.mint2, shadow = null, letterSpacing = 0.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 小さな枠つきボタン */
@Composable
fun SmallBtn(s: NodeState, label: String, on: Boolean = false, onTap: () -> Unit) {
    Box(Modifier.background(if (on) N.ink else N.p(.84f)).border(1.dp, N.line).tap(s) { s.haptic(); onTap() }.padding(horizontal = 12.dp, vertical = 6.dp)) {
        BasicText(label, style = BaseText.copy(fontSize = 11.sp, color = if (on) N.mint else N.hi, shadow = null), maxLines = 1)
    }
}

private const val NAME_MAX = 12

private fun addNodeSheet(s: NodeState, cell: Pair<Int, Int>) {
    s.openSheet(SheetSpec("ノードを追加", "NEW NODE") {
        var name by remember { mutableStateOf("") }
        SheetInput(name, { name = it }, "名前（省略できます）", NAME_MAX, focus = false)
        BasicText("種類を選ぶと追加されます", style = BaseText.copy(fontSize = 10.sp, color = N.ink, shadow = null), modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
        for (k in NODE_KINDS) Act(s, k.jp, k.desc) {
            val n = s.map.add(k, cell, name)
            s.closeSheet(); s.toast("「${n.name}」を追加しました")
        }
    })
}

private fun nodeSheet(s: NodeState, n: UserNode) {
    val m = s.map
    s.openSheet(SheetSpec(n.name, m.kindOf(n)?.en ?: n.kind) {
        Act(s, "このノードを開く", "OPEN") { s.closeSheet(); s.nav.go(n.id) }
        Act(s, "名前を変更", "RENAME") {
            s.openSheet(SheetSpec("名前を変更", n.name) {
                var name by remember { mutableStateOf(n.name) }
                val save: () -> Unit = { m.rename(n.id, name.trim().ifEmpty { n.name }); s.closeSheet() }
                SheetInput(name, { name = it }, "", NAME_MAX, onDone = save)
                Act(s, "保存", "SAVE") { save() }
            })
        }
        Act(s, "移動", "MOVE") {
            s.closeSheet(); m.moving = n.id
            if (m.openCells().isEmpty()) { m.moving = null; s.toast("移すとほかのノードへの道が切れるため、動かせません") }
        }
        Act(s, "削除", "DELETE", red = true) {
            if (!m.canRemove(n.id)) { s.closeSheet(); s.toast("先にあるノードへの道が切れるため、消せません") }
            else s.openSheet(SheetSpec("「${n.name}」を削除しますか？", "DELETE NODE") {
                BasicText("このノードに置いたものも一緒に消えます。元には戻せません。", style = BaseText.copy(fontSize = 12.sp, color = N.hi, shadow = null), modifier = Modifier.padding(4.dp))
                Act(s, "削除する", "DELETE", red = true) { m.remove(n.id); s.closeSheet() }
                Act(s, "やめる", "CANCEL") { s.closeSheet() }
            })
        }
    })
}
