/*
 * 背景シェーダ（WebGL1）。
 *  テーマ: 0 = MINT（液体クローム） / 1 = CYBER（緑黒 + 六角ネット） / 2 = NODE（濃紺 + 円形ノード網）
 *  uCam   : 電脳空間マップ上のカメラ位置。画面遷移で滑らかに動き、背景がパララックスで流れる
 *  uScene : 画面ごとの追加レイヤーの重み (rain, radar, grid, orbit)
 * 電池対策: 低解像度 + fps 上限 + 非表示時は停止。
 */
(function () {
  const VERT = `attribute vec2 p; void main(){ gl_Position = vec4(p,0.,1.); }`;

  const FRAG = `
precision highp float;
uniform vec2 uRes;
uniform float uTime;
uniform float uTheme;
uniform vec2 uCam;
uniform vec4 uScene;
uniform float uHeat;

float hash(vec2 p){ p = fract(p*vec2(123.34,456.21)); p += dot(p,p+45.32); return fract(p.x*p.y); }
vec2 hash2(vec2 p){ return vec2(hash(p), hash(p+17.17)); }
float noise(vec2 p){
  vec2 i = floor(p), f = fract(p);
  vec2 u = f*f*(3.-2.*f);
  return mix(mix(hash(i),hash(i+vec2(1,0)),u.x), mix(hash(i+vec2(0,1)),hash(i+vec2(1,1)),u.x), u.y);
}
float fbm(vec2 p){
  float v = 0., a = .5;
  mat2 m = mat2(1.6,1.2,-1.2,1.6);
  for(int i=0;i<5;i++){ v += a*noise(p); p = m*p; a *= .5; }
  return v;
}
vec4 hexCoords(vec2 p){
  const vec2 r = vec2(1., 1.7320508);
  vec2 h = r * .5;
  vec2 a = mod(p, r) - h;
  vec2 b = mod(p - h, r) - h;
  vec2 gv = dot(a,a) < dot(b,b) ? a : b;
  return vec4(gv, p - gv);
}
float hexDist(vec2 p){ p = abs(p); return max(dot(p, normalize(vec2(1., 1.7320508))), p.x); }
float segDist(vec2 p, vec2 a, vec2 b, out float h){
  vec2 pa = p-a, ba = b-a;
  h = clamp(dot(pa,ba)/dot(ba,ba), 0., 1.);
  return length(pa - ba*h);
}

// ---- 円形ノード（攻殻展「NODE」風）: 同心円・回転する破線リング・中心の発光、隣接ノード間の接続線
bool nodeAt(vec2 id, float seed){ return hash(id + seed) > .52; }
vec2 nodeC(vec2 id){ return id + .5 + (hash2(id) - .5) * .34; }

vec3 nodeLayer(vec2 p, float seed, float t, vec3 blue, vec3 accent){
  vec2 id = floor(p);
  vec3 col = vec3(0.);
  vec2 c = nodeC(id);
  bool has = nodeAt(id, seed);
  float h1 = hash(id + seed + 3.1);
  if (has) {
    float r = .17 + .17 * hash(id + 11.);
    float d = length(p - c);
    vec2 v = p - c;
    float a = atan(v.y, v.x);
    float spin = (h1 > .5 ? 1. : -1.) * t * (.15 + .3 * h1);
    float outer = smoothstep(.014, .0, abs(d - r));
    float dash  = step(.45, fract(a / 6.2832 * 28. + spin)) * smoothstep(.012, .0, abs(d - r * .84));
    float arc   = step(.62, fract(a / 6.2832 + spin * .4)) * smoothstep(.03, .0, abs(d - r * 1.12));
    float inner = smoothstep(.01, .0, abs(d - r * .48));
    float core  = exp(-d * d / (r * r * .05)) * .55;
    float fill  = smoothstep(r * .84, r * .2, d) * .12;
    vec3 nc = h1 > .9 ? accent : blue;
    col += nc * (outer * .9 + dash * .8 + arc * .7 + inner * .6 + core + fill);
  }
  // 接続線（自セル → 右/下/右下、左/上 → 自セル）
  vec2 offs[5];
  offs[0] = vec2(1.,0.); offs[1] = vec2(0.,1.); offs[2] = vec2(1.,1.); offs[3] = vec2(-1.,0.); offs[4] = vec2(0.,-1.);
  for (int k = 0; k < 5; k++) {
    vec2 o = offs[k];
    vec2 ia = k < 3 ? id : id + o;
    vec2 ib = k < 3 ? id + o : id;
    if (!(nodeAt(ia, seed) && nodeAt(ib, seed))) continue;
    if (hash(ia + ib * 1.7 + seed) < .45) continue;
    float h;
    float sd = segDist(p, nodeC(ia), nodeC(ib), h);
    float line = smoothstep(.009, .0, sd) * .28;
    float pulse = smoothstep(.93, 1., fract(h - t * .35 + hash(ia + ib))) * smoothstep(.02, .0, sd);
    col += blue * (line + pulse * 1.4);
  }
  return col;
}

void main(){
  vec2 uv = gl_FragCoord.xy / uRes;
  float asp = uRes.x/uRes.y;
  vec2 p = (uv - .5) * vec2(asp,1.) * 2.4;
  vec2 cam = vec2(uCam.x, -uCam.y);
  vec2 pc = p + cam * 1.6;              // 背景はカメラに合わせてパン
  float t = uTime * .045;

  float wM = clamp(1. - uTheme, 0., 1.);
  float wC = clamp(1. - abs(uTheme - 1.), 0., 1.);
  float wN = clamp(uTheme - 1., 0., 1.);

  // 流体ベース（全テーマ共通）
  vec2 q = vec2(fbm(pc + vec2(0., t)), fbm(pc + vec2(5.2, 1.3) - t));
  vec2 r = vec2(fbm(pc + 3.5*q + vec2(1.7, 9.2) + t*1.3), fbm(pc + 3.5*q + vec2(8.3, 2.8) - t*1.1));
  float f = fbm(pc + 3.8*r);
  float bands = sin(f*18. + r.x*6.);
  float chrome = smoothstep(.55, 1., bands);
  float crease = smoothstep(.92, 1., abs(sin(f*9. + q.y*4.)));
  float shade  = smoothstep(.2, .9, f);

  vec2 hc = vec2(.0, .18) + vec2(sin(t*3.), cos(t*2.))*.04;
  float hdist = length((p/2.4) - hc);
  float heat = exp(-hdist*hdist*110.) * (.45 + .55*fbm(p*2.5 + t*4.)) * uHeat;

  vec3 col = vec3(0.);

  // ---------------- MINT ----------------
  if (wM > .001) {
    vec3 mint  = vec3(.80,.90,.86), mintD = vec3(.55,.74,.69), silver= vec3(.62,.66,.66);
    vec3 ink   = vec3(.10,.13,.13), white = vec3(.97,.99,.98);
    vec3 c = mix(white, mint, smoothstep(.25,.8,length(q)) * .8);
    c = mix(c, mintD, smoothstep(.65,.95,length(q)) * .5);
    c = mix(c, silver, smoothstep(.55,.9, r.y) * .55);
    c = mix(c, white, chrome * .9);
    c = mix(c, ink, crease * smoothstep(.45,.8,r.x) * .45);
    c *= .93 + .1*shade;
    c = mix(c, vec3(.92,.42,.34), clamp(heat*.75,0.,1.) * (1.-chrome*.7));
    col += c * wM;
  }

  vec3 accentCol = vec3(0.);   // シーンレイヤーの色（テーマで変わる）

  // ---------------- CYBER ----------------
  if (wC > .001) {
    vec3 deep = vec3(.006,.035,.034), teal = vec3(.025,.17,.155), cy = vec3(.24,.95,.84);
    vec3 c = mix(deep, teal, smoothstep(.35,.95,f) * .85);
    c += cy * chrome * .07;
    c = mix(c, deep*.4, crease * .7);
    c += vec3(1.,.22,.34) * heat * .45;
    float persp = 1. / (1.4 - uv.y * .8);
    vec2 hp = vec2((uv.x - .5) * asp * persp + cam.x * .8, persp + uTime * .05 + cam.y * .8) * 8.;
    vec4 hx = hexCoords(hp);
    float hxd = hexDist(hx.xy);
    float cid = hash(hx.zw);
    float edge = 1. - smoothstep(0., .03 * persp, .5 - hxd);
    float pulse = smoothstep(.92, 1., fract(hx.w * .06 - uTime * .22 + cid * .35));
    float act = step(.9, cid) * (.5 + .5 * sin(uTime * 2.3 + cid * 50.));
    float node = (1. - smoothstep(.02, .1, length(hx.xy))) * step(.72, cid);
    float netFade = smoothstep(0., .25, uv.y) * (1. - .75 * smoothstep(.6, 1., uv.y));
    float net = edge * (.16 + pulse * 1.1 + act * .5) + node * (.5 + .5 * act) + (1. - hxd * 2.) * act * .12;
    c += cy * net * netFade * .55;
    col += c * wC;
    accentCol += cy * wC;
  }

  // ---------------- NODE（青） ----------------
  if (wN > .001) {
    // CYBER の暗い流体 + 遠近六角ネットを青で。カメラ移動に合わせてネット平面が流れる
    vec3 blue = vec3(.30,.62,1.), accent = vec3(1.,.42,.22);
    vec3 deep = vec3(.004,.012,.035), navy = vec3(.018,.065,.17);
    vec3 c = mix(deep, navy, smoothstep(.35,.95,f) * .8);
    c += blue * chrome * .05;
    c = mix(c, deep * .4, crease * .7);
    c += accent * heat * .3;
    float persp = 1. / (1.4 - uv.y * .8);
    vec2 hp = vec2((uv.x - .5) * asp * persp + cam.x * 1.7, persp + uTime * .03 - cam.y * 1.7) * 8.;
    vec4 hx = hexCoords(hp);
    float hxd = hexDist(hx.xy);
    float cid = hash(hx.zw);
    float edge = 1. - smoothstep(0., .03 * persp, .5 - hxd);
    float pulse = smoothstep(.92, 1., fract(hx.w * .06 - uTime * .22 + cid * .35));
    float act = step(.9, cid) * (.5 + .5 * sin(uTime * 2.3 + cid * 50.));
    float node = (1. - smoothstep(.02, .1, length(hx.xy))) * step(.72, cid);
    float netFade = smoothstep(0., .25, uv.y) * (1. - .75 * smoothstep(.6, 1., uv.y));
    float net = edge * (.16 + pulse * 1.1 + act * .5) + node * (.5 + .5 * act) + (1. - hxd * 2.) * act * .12;
    c += blue * net * netFade * .5;
    // 遠景にだけ、かすかな円形ノード（NODE の名残）
    c += nodeLayer((p + cam * .5) * 2.4 + vec2(3.7, 1.1), 7., uTime, blue, accent) * .09;
    col += c * wN;
    accentCol += blue * wN;
  }

  // ---------------- 画面ごとのレイヤー（ダーク系テーマのみ） ----------------
  float dark = 1. - wM;
  if (dark > .001 && dot(uScene, vec4(1.)) > .001) {
    float lay = 0.;
    // rain: 縦に流れるデータ列（アプリ一覧）
    if (uScene.x > .001) {
      float colId = floor(uv.x * 46.);
      float hs = hash(vec2(colId, 4.2));
      float yy = uv.y * (2. + hs * 3.) + uTime * (.25 + hs * .6) + hs * 10.;
      float seg = step(.55, fract(yy * 4.)) * smoothstep(.0, 1., fract(yy)) * step(.62, hs);
      float thin = smoothstep(.12, .0, abs(fract(uv.x * 46.) - .5));
      lay += seg * thin * .5 * uScene.x;
    }
    // radar: 同心円（GEO）
    if (uScene.y > .001) {
      vec2 rp = (uv - vec2(.5, .55)) * vec2(asp, 1.);
      float d = length(rp);
      float a = atan(rp.y, rp.x);
      float rings = smoothstep(.004, .0, abs(fract(d * 7.) - .5) - .47) * smoothstep(.75, .1, d);
      lay += rings * .35 * uScene.y;   // 回転スイープは廃止（同心円のみ）
    }
    // grid: 細かい方眼（設定）
    if (uScene.z > .001) {
      vec2 gp = fract((p + cam * 1.6) * 5.);
      float gl = smoothstep(.04, .0, min(min(gp.x, 1. - gp.x), min(gp.y, 1. - gp.y)));
      lay += gl * .18 * uScene.z;
    }
    // orbit: 楕円軌道と衛星（フォルダ）
    if (uScene.w > .001) {
      vec2 op = (uv - vec2(.5, .5)) * vec2(asp, 1.);
      for (int i = 0; i < 3; i++) {
        float fi = float(i);
        float rr = .22 + fi * .14;
        vec2 e = op * vec2(1., 1.9 + fi * .3);
        float d = length(e);
        float ring = smoothstep(.006, .0, abs(d - rr));
        float ang = uTime * (.3 - fi * .08) + fi * 2.;
        vec2 sat = vec2(cos(ang), sin(ang)) * rr;
        float dot_ = smoothstep(.025, .0, length(e - sat));
        lay += (ring * .3 + dot_ * 1.2) * uScene.w;
      }
    }
    col += accentCol * lay * dark * .45;   // UI の可読性優先で控えめに
  }

  // ビネット + 走査線
  col *= 1. - .25*pow(length(uv-.5)*1.3, 2.);
  col *= .97 + .03*sin(gl_FragCoord.y*1.6);
  gl_FragColor = vec4(col,1.);
}`;

  const THEME_VAL = { mint: 0, cyber: 1, node: 2 };

  const BG = {
    quality: 'mid', // high | mid | low | off
    canvas: null, gl: null, u: {},
    running: false, last: 0, pokeAt: 0, t0: performance.now(), pausedAt: 0, pauseTotal: 0,
    heat: 1,
    theme: 2, themeTarget: 2,
    cam: [0, 0], camTarget: [0, 0],
    scene: [0, 0, 0, 0], sceneTarget: [0, 0, 0, 0],

    setTheme(name) {
      this.themeTarget = THEME_VAL[name] ?? 2;
      this.kick();
    },
    /** 電脳空間マップ上の座標へカメラを移動 */
    setCamera(x, y) { this.camTarget = [x, y]; this.kick(); },
    /** 画面ごとの追加レイヤー: [rain, radar, grid, orbit] */
    setScene(w) { this.sceneTarget = w.slice(); this.kick(); },
    poke() { this.pokeAt = performance.now(); },
    kick() {
      this.poke();
      if (!this.running) {
        this.theme = this.themeTarget; this.cam = this.camTarget.slice(); this.scene = this.sceneTarget.slice();
        this.drawOnce();
      }
    },

    init(canvas) {
      this.canvas = canvas;
      const gl = canvas.getContext('webgl', { antialias: false, alpha: false, powerPreference: 'low-power', preserveDrawingBuffer: false });
      if (!gl) { canvas.classList.add('fallback'); return; }
      this.gl = gl;
      const sh = (type, src) => {
        const s = gl.createShader(type); gl.shaderSource(s, src); gl.compileShader(s);
        if (!gl.getShaderParameter(s, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(s));
        return s;
      };
      const pr = gl.createProgram();
      gl.attachShader(pr, sh(gl.VERTEX_SHADER, VERT));
      gl.attachShader(pr, sh(gl.FRAGMENT_SHADER, FRAG));
      gl.linkProgram(pr); gl.useProgram(pr);
      const buf = gl.createBuffer();
      gl.bindBuffer(gl.ARRAY_BUFFER, buf);
      gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), gl.STATIC_DRAW);
      const loc = gl.getAttribLocation(pr, 'p');
      gl.enableVertexAttribArray(loc);
      gl.vertexAttribPointer(loc, 2, gl.FLOAT, false, 0, 0);
      for (const n of ['uRes', 'uTime', 'uTheme', 'uCam', 'uScene', 'uHeat']) this.u[n] = gl.getUniformLocation(pr, n);
      addEventListener('resize', () => this.resize());
      this.resize();
      addEventListener('pointerdown', () => this.poke(), { passive: true, capture: true });
      this.start();
    },

    settings() {
      return { high: { scale: 0.75, fps: 60 }, mid: { scale: 0.5, fps: 30 }, low: { scale: 0.33, fps: 15 }, off: { scale: 0.33, fps: 0 } }[this.quality];
    },
    setQuality(q) {
      this.quality = q;
      this.resize();
      if (q === 'off') { this.stop(); this.drawOnce(); } else this.start();
    },
    resize() {
      if (!this.gl) return;
      // 背景はぼかし主体なので端末解像度まで上げない（DPR 2 で頭打ち）
      const s = this.settings().scale * Math.min(devicePixelRatio || 1, 2);
      this.canvas.width = Math.max(2, Math.round(innerWidth * s));
      this.canvas.height = Math.max(2, Math.round(innerHeight * s));
      this.gl.viewport(0, 0, this.canvas.width, this.canvas.height);
      if (!this.running) this.drawOnce();
    },

    step() {
      const ease = (a, b, k) => { const v = a + (b - a) * k; return Math.abs(b - v) < 1e-3 ? b : v; };
      this.theme = ease(this.theme, this.themeTarget, 0.08);
      this.cam = [ease(this.cam[0], this.camTarget[0], 0.09), ease(this.cam[1], this.camTarget[1], 0.09)];
      this.scene = this.scene.map((v, i) => ease(v, this.sceneTarget[i], 0.07));
    },
    draw(now) {
      const gl = this.gl;
      this.step();
      gl.uniform2f(this.u.uRes, this.canvas.width, this.canvas.height);
      gl.uniform1f(this.u.uTime, (now - this.t0 - this.pauseTotal) / 1000);
      gl.uniform1f(this.u.uTheme, this.theme);
      gl.uniform2f(this.u.uCam, this.cam[0], this.cam[1]);
      gl.uniform4f(this.u.uScene, ...this.scene);
      gl.uniform1f(this.u.uHeat, this.heat);
      gl.drawArrays(gl.TRIANGLES, 0, 3);
    },
    drawOnce() { if (this.gl) this.draw(performance.now()); },
    loop(now) {
      if (!this.running) return;
      requestAnimationFrame((n) => this.loop(n));
      // 操作が 10 秒ない間は fps を半分に落とす（遷移中・操作中は通常 fps）
      const idle = now - this.pokeAt > 10000;
      const fps = this.settings().fps / (idle ? 2 : 1);
      if (now - this.last < 1000 / fps - 2) return;
      this.last = now;
      this.draw(now);
    },
    start() {
      if (!this.gl || this.running || this.quality === 'off') return;
      if (this.pausedAt) { this.pauseTotal += performance.now() - this.pausedAt; this.pausedAt = 0; }
      this.running = true;
      this.poke();
      requestAnimationFrame((n) => this.loop(n));
    },
    stop() {
      if (!this.running) return;
      this.running = false;
      this.pausedAt = performance.now();
    },
  };

  window.BG = BG;
})();
