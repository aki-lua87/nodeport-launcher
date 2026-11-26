package net.akakitune87.consolelauncher.ui

import android.content.Context
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RuntimeShader
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import net.akakitune87.consolelauncher.HomeActivity
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 背景シェーダ（bg.js の NODE 分岐を AGSL に移植）。
 *  uCam   : 電脳空間マップ上のカメラ位置。画面遷移で滑らかに動き、背景がパララックスで流れる
 *  uScene : 画面ごとの追加レイヤーの重み (rain, radar, grid, orbit)
 * GLSL との違い: 座標は左上原点なので y を反転して GL と同じ uv にしている。
 */
private const val AGSL = """
uniform float2 uRes;
uniform float uTime;
uniform float2 uCam;
uniform float4 uScene;
uniform float uHeat;

float hash(float2 p) { p = fract(p * float2(123.34, 456.21)); p += dot(p, p + 45.32); return fract(p.x * p.y); }
float2 hash2(float2 p) { return float2(hash(p), hash(p + 17.17)); }
float noise(float2 p) {
  float2 i = floor(p); float2 f = fract(p);
  float2 u = f * f * (3. - 2. * f);
  return mix(mix(hash(i), hash(i + float2(1., 0.)), u.x), mix(hash(i + float2(0., 1.)), hash(i + float2(1., 1.)), u.x), u.y);
}
float fbm(float2 p) {
  float v = 0.; float a = .5;
  float2x2 m = float2x2(1.6, 1.2, -1.2, 1.6);
  for (int i = 0; i < 5; i++) { v += a * noise(p); p = m * p; a *= .5; }
  return v;
}
float4 hexCoords(float2 p) {
  float2 r = float2(1., 1.7320508);
  float2 h = r * .5;
  float2 a = mod(p, r) - h;
  float2 b = mod(p - h, r) - h;
  float2 gv = dot(a, a) < dot(b, b) ? a : b;
  return float4(gv, p - gv);
}
float hexDist(float2 p) { p = abs(p); return max(dot(p, normalize(float2(1., 1.7320508))), p.x); }
// x = 距離, y = 線分上の位置 h
float2 segDist(float2 p, float2 a, float2 b) {
  float2 pa = p - a; float2 ba = b - a;
  float h = clamp(dot(pa, ba) / dot(ba, ba), 0., 1.);
  return float2(length(pa - ba * h), h);
}

// ---- 円形ノード: 同心円・回転する破線リング・中心の発光、隣接ノード間の接続線
bool nodeAt(float2 id, float seed) { return hash(id + seed) > .52; }
float2 nodeC(float2 id) { return id + .5 + (hash2(id) - .5) * .34; }

float3 link(float2 p, float2 ia, float2 ib, float seed, float t, float3 blue) {
  if (!(nodeAt(ia, seed) && nodeAt(ib, seed))) return float3(0.);
  if (hash(ia + ib * 1.7 + seed) < .45) return float3(0.);
  float2 sd = segDist(p, nodeC(ia), nodeC(ib));
  float line = smoothstep(.009, .0, sd.x) * .28;
  float pulse = smoothstep(.93, 1., fract(sd.y - t * .35 + hash(ia + ib))) * smoothstep(.02, .0, sd.x);
  return blue * (line + pulse * 1.4);
}

float3 nodeLayer(float2 p, float seed, float t, float3 blue, float3 accent) {
  float2 id = floor(p);
  float3 col = float3(0.);
  float2 c = nodeC(id);
  float h1 = hash(id + seed + 3.1);
  if (nodeAt(id, seed)) {
    float r = .17 + .17 * hash(id + 11.);
    float d = length(p - c);
    float2 v = p - c;
    float a = atan(v.y, v.x);
    float spin = (h1 > .5 ? 1. : -1.) * t * (.15 + .3 * h1);
    float outer = smoothstep(.014, .0, abs(d - r));
    float dash  = step(.45, fract(a / 6.2832 * 28. + spin)) * smoothstep(.012, .0, abs(d - r * .84));
    float arc   = step(.62, fract(a / 6.2832 + spin * .4)) * smoothstep(.03, .0, abs(d - r * 1.12));
    float inner = smoothstep(.01, .0, abs(d - r * .48));
    float core  = exp(-d * d / (r * r * .05)) * .55;
    float fill  = smoothstep(r * .84, r * .2, d) * .12;
    float3 nc = h1 > .9 ? accent : blue;
    col += nc * (outer * .9 + dash * .8 + arc * .7 + inner * .6 + core + fill);
  }
  // 接続線（自セル → 右/下/右下、左/上 → 自セル）
  col += link(p, id, id + float2(1., 0.), seed, t, blue);
  col += link(p, id, id + float2(0., 1.), seed, t, blue);
  col += link(p, id, id + float2(1., 1.), seed, t, blue);
  col += link(p, id + float2(-1., 0.), id, seed, t, blue);
  col += link(p, id + float2(0., -1.), id, seed, t, blue);
  return col;
}

half4 main(float2 fc) {
  float fy = uRes.y - fc.y;            // GL と同じ下原点
  float2 uv = float2(fc.x, fy) / uRes;
  float asp = uRes.x / uRes.y;
  float2 p = (uv - .5) * float2(asp, 1.) * 2.4;
  float2 cam = float2(uCam.x, -uCam.y);
  float2 pc = p + cam * 1.6;
  float t = uTime * .045;

  // 流体ベース
  float2 q = float2(fbm(pc + float2(0., t)), fbm(pc + float2(5.2, 1.3) - t));
  float2 r = float2(fbm(pc + 3.5 * q + float2(1.7, 9.2) + t * 1.3), fbm(pc + 3.5 * q + float2(8.3, 2.8) - t * 1.1));
  float f = fbm(pc + 3.8 * r);
  float bands = sin(f * 18. + r.x * 6.);
  float chrome = smoothstep(.55, 1., bands);
  float crease = smoothstep(.92, 1., abs(sin(f * 9. + q.y * 4.)));

  float2 hc = float2(.0, .18) + float2(sin(t * 3.), cos(t * 2.)) * .04;
  float hdist = length((p / 2.4) - hc);
  float heat = exp(-hdist * hdist * 110.) * (.45 + .55 * fbm(p * 2.5 + t * 4.)) * uHeat;

  // ---- NODE（青）: 暗い流体 + 遠近六角ネット。カメラ移動に合わせてネット平面が流れる
  float3 blue = float3(.30, .62, 1.); float3 accent = float3(1., .42, .22);
  float3 deep = float3(.004, .012, .035); float3 navy = float3(.018, .065, .17);
  float3 c = mix(deep, navy, smoothstep(.35, .95, f) * .8);
  c += blue * chrome * .05;
  c = mix(c, deep * .4, crease * .7);
  c += accent * heat * .3;
  float persp = 1. / (1.4 - uv.y * .8);
  float2 hp = float2((uv.x - .5) * asp * persp + cam.x * 1.7, persp + uTime * .03 - cam.y * 1.7) * 8.;
  float4 hx = hexCoords(hp);
  float hxd = hexDist(hx.xy);
  float cid = hash(hx.zw);
  float edge = 1. - smoothstep(0., .03 * persp, .5 - hxd);
  float pulse = smoothstep(.92, 1., fract(hx.w * .06 - uTime * .22 + cid * .35));
  float act = step(.9, cid) * (.5 + .5 * sin(uTime * 2.3 + cid * 50.));
  float node = (1. - smoothstep(.02, .1, length(hx.xy))) * step(.72, cid);
  float netFade = smoothstep(0., .25, uv.y) * (1. - .75 * smoothstep(.6, 1., uv.y));
  float net = edge * (.16 + pulse * 1.1 + act * .5) + node * (.5 + .5 * act) + (1. - hxd * 2.) * act * .12;
  c += blue * net * netFade * .5;
  // 遠景にだけ、かすかな円形ノード
  c += nodeLayer((p + cam * .5) * 2.4 + float2(3.7, 1.1), 7., uTime, blue, accent) * .09;
  float3 col = c;

  // ---- 画面ごとのレイヤー
  if (dot(uScene, float4(1.)) > .001) {
    float lay = 0.;
    // rain: 縦に流れるデータ列（アプリ一覧）
    if (uScene.x > .001) {
      float colId = floor(uv.x * 46.);
      float hs = hash(float2(colId, 4.2));
      float yy = uv.y * (2. + hs * 3.) + uTime * (.25 + hs * .6) + hs * 10.;
      float seg = step(.55, fract(yy * 4.)) * smoothstep(.0, 1., fract(yy)) * step(.62, hs);
      float thin = smoothstep(.12, .0, abs(fract(uv.x * 46.) - .5));
      lay += seg * thin * .5 * uScene.x;
    }
    // radar: 同心円（GEO）
    if (uScene.y > .001) {
      float2 rp = (uv - float2(.5, .55)) * float2(asp, 1.);
      float d = length(rp);
      float rings = smoothstep(.004, .0, abs(fract(d * 7.) - .5) - .47) * smoothstep(.75, .1, d);
      lay += rings * .35 * uScene.y;
    }
    // grid: 細かい方眼（設定）
    if (uScene.z > .001) {
      float2 gp = fract((p + cam * 1.6) * 5.);
      float gl = smoothstep(.04, .0, min(min(gp.x, 1. - gp.x), min(gp.y, 1. - gp.y)));
      lay += gl * .18 * uScene.z;
    }
    // orbit: 楕円軌道と衛星（フォルダ）
    if (uScene.w > .001) {
      float2 op = (uv - float2(.5, .5)) * float2(asp, 1.);
      for (int i = 0; i < 3; i++) {
        float fi = float(i);
        float rr = .22 + fi * .14;
        float2 e = op * float2(1., 1.9 + fi * .3);
        float d = length(e);
        float ring = smoothstep(.006, .0, abs(d - rr));
        float ang = uTime * (.3 - fi * .08) + fi * 2.;
        float2 sat = float2(cos(ang), sin(ang)) * rr;
        float dt = smoothstep(.025, .0, length(e - sat));
        lay += (ring * .3 + dt * 1.2) * uScene.w;
      }
    }
    col += blue * lay * .45;
  }

  // ビネット + 走査線
  col *= 1. - .25 * pow(length(uv - .5) * 1.3, 2.);
  col *= .97 + .03 * sin(fy * 1.6);
  return half4(half3(col), 1.);
}
"""

/**
 * 背景を SurfaceView に描く。
 * ・バッファは低解像度（MID: CSS px 等倍 = 物理の 1/3）にして、拡大はシステムのスケーラに任せる
 * ・専用スレッドの Choreographer で fps 上限つき（HIGH 60 / MID 30 / LOW 15 / OFF 停止）。10 秒操作が無ければ半分
 * ・非表示・画面 OFF で停止（SurfaceView は UI の再描画を伴わないので電池に優しい）
 */
class NodeBackground(ctx: Context, private val s: NodeState) : SurfaceHolder.Callback {

    val view = SurfaceView(ctx)
    private val thread = HandlerThread("node-bg").apply { start() }
    private val h = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private var choreo: Choreographer? = null

    // 以下は描画スレッドだけで触る
    private var surface: Surface? = null
    private var bufW = 0
    private var bufH = 0
    private var shader: RuntimeShader? = null
    private val paint = Paint()
    private var running = false
    private var last = 0L
    private val t0 = SystemClock.uptimeMillis()
    private var pausedAt = 0L
    private var pauseTotal = 0L
    private val cam = floatArrayOf(0f, 0f)
    private val scene = floatArrayOf(0f, 0f, 0f, 0f)
    private var lastStep = 0L

    @Volatile private var quality = "mid"
    @Volatile private var active = false

    init {
        view.holder.setFormat(PixelFormat.OPAQUE)
        view.holder.addCallback(this)
        h.post {
            choreo = Choreographer.getInstance()
            shader = try {
                RuntimeShader(AGSL)
            } catch (e: Exception) {
                Log.e(HomeActivity.TAG, "AGSL compile failed", e)
                null
            }
            paint.shader = shader
            if (shader == null) paint.color = android.graphics.Color.rgb(1, 6, 20)
        }
    }

    private fun settings(q: String) = when (q) {
        "high" -> .75f to 60
        "low" -> .33f to 15
        "off" -> .33f to 0
        else -> .5f to 30
    }

    /** CSS と同じ「scale × min(DPR, 2)」を物理ピクセル比に直したバッファ寸法 */
    private fun targetSize(): Pair<Int, Int> {
        val dpr = view.resources.displayMetrics.density
        val k = settings(quality).first * min(dpr, 2f) / dpr
        return max(2, (view.width * k).roundToInt()) to max(2, (view.height * k).roundToInt())
    }

    fun setQuality(q: String) {
        if (q == quality) return
        quality = q
        main.post { if (view.width > 0) { val (w, hh) = targetSize(); view.holder.setFixedSize(w, hh) } }
        h.post { if (!running) drawFrame(); if (active) start() }
    }

    /** 表示中かつ画面 ON の時だけ動かす */
    fun setActive(on: Boolean) {
        active = on
        h.post { if (on) start() else stop() }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        val (tw, th) = targetSize()
        if (abs(width - tw) > 1 || abs(height - th) > 1) { holder.setFixedSize(tw, th); return }
        val sf = holder.surface
        h.post {
            surface = sf; bufW = width; bufH = height
            drawFrame()
            if (active) start()
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // 描画スレッドが surface を使い終わるまで待つ
        val done = java.util.concurrent.CountDownLatch(1)
        h.post { stop(); surface = null; done.countDown() }
        runCatching { done.await(500, java.util.concurrent.TimeUnit.MILLISECONDS) }
    }

    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            choreo?.postFrameCallback(this)
            val now = SystemClock.uptimeMillis()
            val idle = now - s.pokeAt > 10_000
            val fps = settings(quality).second / (if (idle) 2 else 1)
            if (fps <= 0) return
            if (now - last < 1000 / fps - 2) return
            last = now
            drawFrame()
        }
    }

    private fun start() {
        if (running || surface == null || settings(quality).second == 0) return
        if (pausedAt != 0L) { pauseTotal += SystemClock.uptimeMillis() - pausedAt; pausedAt = 0 }
        running = true
        lastStep = 0
        choreo?.postFrameCallback(frame)
    }

    private fun stop() {
        if (!running) return
        running = false
        pausedAt = SystemClock.uptimeMillis()
        choreo?.removeFrameCallback(frame)
    }

    /** カメラ・シーン重みを目標へ寄せる（JS: 30fps で 0.09 / 0.07 ずつ → 時間基準に換算） */
    private fun step(now: Long) {
        val dt = if (lastStep == 0L) 1f else ((now - lastStep) / 1000f).coerceIn(0f, .5f)
        lastStep = now
        val kc = 1f - (1f - .09f).pow(dt * 30f)
        val ks = 1f - (1f - .07f).pow(dt * 30f)
        val ct = s.nav.cam; val st = s.nav.scene
        if (!running) { // 停止中の 1 枚描きは目標値そのもの
            ct.copyInto(cam); st.copyInto(scene); return
        }
        for (i in 0..1) cam[i] = ease(cam[i], ct[i], kc)
        for (i in 0..3) scene[i] = ease(scene[i], st[i], ks)
    }

    private fun ease(a: Float, b: Float, k: Float): Float { val v = a + (b - a) * k; return if (abs(b - v) < 1e-3f) b else v }

    private fun drawFrame() {
        val sf = surface ?: return
        if (!sf.isValid) return
        val now = SystemClock.uptimeMillis()
        step(now)
        val t = (now - t0 - pauseTotal) / 1000f
        shader?.apply {
            setFloatUniform("uRes", bufW.toFloat(), bufH.toFloat())
            setFloatUniform("uTime", t)
            setFloatUniform("uCam", cam[0], cam[1])
            setFloatUniform("uScene", scene[0], scene[1], scene[2], scene[3])
            setFloatUniform("uHeat", 1f)
        }
        val c = try { sf.lockHardwareCanvas() } catch (e: Exception) { Log.w(HomeActivity.TAG, "bg lock", e); return }
        try {
            c.drawPaint(paint)
        } finally {
            sf.unlockCanvasAndPost(c)
        }
        // UI 側の装飾アニメーション（ハブの回転など）も同じ時計で進める
        main.post { s.time = t }
    }

    fun release() {
        h.post { stop(); surface = null }
        thread.quitSafely()
    }
}
