/*
 * 背景: ドメインワープした fbm で「液体クローム × ミント × 赤い発光」っぽい流体を描く WebGL シェーダ。
 * 電池対策: 低解像度レンダリング + fps 上限 + 非表示時は完全停止。
 */
(function () {
  const VERT = `attribute vec2 p; void main(){ gl_Position = vec4(p,0.,1.); }`;

  const FRAG = `
precision highp float;
uniform vec2 uRes;
uniform float uTime;
uniform vec2 uTouch;      // 0..1, タッチ位置（波紋の中心）
uniform float uPulse;     // タッチ直後 1 → 0
uniform float uHeat;      // 赤い発光の強さ
uniform float uTheme;     // 0 = MINT, 1 = CYBER

// 六角グリッド: xy = セル内座標, zw = セルID
vec4 hexCoords(vec2 p){
  const vec2 r = vec2(1., 1.7320508);
  vec2 h = r * .5;
  vec2 a = mod(p, r) - h;
  vec2 b = mod(p - h, r) - h;
  vec2 gv = dot(a,a) < dot(b,b) ? a : b;
  return vec4(gv, p - gv);
}
float hexDist(vec2 p){ p = abs(p); return max(dot(p, normalize(vec2(1., 1.7320508))), p.x); }

float hash(vec2 p){ p = fract(p*vec2(123.34,456.21)); p += dot(p,p+45.32); return fract(p.x*p.y); }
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

void main(){
  vec2 uv = gl_FragCoord.xy / uRes;
  float asp = uRes.x/uRes.y;
  vec2 p = (uv - .5) * vec2(asp,1.) * 2.4;
  float t = uTime * .045;

  // タッチ波紋
  vec2 tp = (uTouch - .5) * vec2(asp,1.) * 2.4;
  float td = length(p - tp);
  p += normalize(p - tp + 1e-4) * sin(td*14. - uTime*7.) * .035 * uPulse * exp(-td*1.5);

  // ドメインワープ（2段）
  vec2 q = vec2(fbm(p + vec2(0., t)), fbm(p + vec2(5.2, 1.3) - t));
  vec2 r = vec2(fbm(p + 3.5*q + vec2(1.7, 9.2) + t*1.3), fbm(p + 3.5*q + vec2(8.3, 2.8) - t*1.1));
  float f = fbm(p + 3.8*r);

  // 液体クロームの縞: f の等高線を鋭くして金属っぽい反射に
  float bands = sin(f*18. + r.x*6.);
  float chrome = smoothstep(.55, 1., bands) ;
  float crease = smoothstep(.92, 1., abs(sin(f*9. + q.y*4.)));  // 黒い折れ目
  float shade  = smoothstep(.2, .9, f);

  vec3 mint  = vec3(.80,.90,.86);
  vec3 mintD = vec3(.55,.74,.69);
  vec3 silver= vec3(.62,.66,.66);
  vec3 ink   = vec3(.10,.13,.13);
  vec3 white = vec3(.97,.99,.98);

  vec3 col = mix(white, mint, smoothstep(.25,.8,length(q)) * .8);
  col = mix(col, mintD, smoothstep(.65,.95,length(q)) * .5);
  col = mix(col, silver, smoothstep(.55,.9, r.y) * .55);
  col = mix(col, white, chrome * .9);
  col = mix(col, ink, crease * smoothstep(.45,.8,r.x) * .45);
  col *= .93 + .1*shade;

  // 中央やや上の赤い発光（参考画像の赤い核）。小さめ・にじませる
  vec2 hc = vec2(.0, .18) + vec2(sin(t*3.), cos(t*2.))*.04;
  float hd = length((p/2.4) - hc);
  float heat = exp(-hd*hd*110.) * (.45 + .55*fbm(p*2.5 + t*4.)) * uHeat;
  col = mix(col, vec3(.92,.42,.34), clamp(heat*.75,0.,1.) * (1.-chrome*.7));

  // ---------------- CYBER: 深い緑黒の流体 + 遠近のついた六角ネットワーク ----------------
  if (uTheme > .001) {
    vec3 deep = vec3(.006,.035,.034);
    vec3 teal = vec3(.025,.17,.155);
    vec3 cy   = vec3(.24,.95,.84);
    vec3 cc = mix(deep, teal, smoothstep(.35,.95,f) * .85);
    cc += cy * chrome * .07;
    cc = mix(cc, deep*.4, crease * .7);
    cc += vec3(1.,.22,.34) * heat * .45;

    // 奥に向かって細かくなる六角ネット（手前へ流れてくる）
    float persp = 1. / (1.4 - uv.y * .8);
    vec2 hp = vec2((uv.x - .5) * asp * persp, persp + uTime * .05) * 8.;
    vec4 hx = hexCoords(hp);
    float hxd = hexDist(hx.xy);
    float cid = hash(hx.zw);
    float lineW = .03 * persp;
    float edge = 1. - smoothstep(0., lineW, .5 - hxd);
    // 配線を流れるパルス
    float wave = fract(hx.w * .06 - uTime * .22 + cid * .35);
    float pulse = smoothstep(.92, 1., wave);
    // 明滅するノード / アクティブセル
    float act = step(.9, cid) * (.5 + .5 * sin(uTime * 2.3 + cid * 50.));
    float node = (1. - smoothstep(.02, .1, length(hx.xy))) * step(.72, cid);
    float fill = (1. - hxd * 2.) * act;
    float netFade = smoothstep(0., .25, uv.y) * (1. - .75 * smoothstep(.6, 1., uv.y));
    float net = edge * (.16 + pulse * 1.1 + act * .5) + node * (.5 + .5 * act) + fill * .12;
    cc += cy * net * netFade * .55;
    // タッチ波紋をシアンの環に
    cc += cy * uPulse * .5 * smoothstep(.04, 0., abs(td - (1. - uPulse) * 1.6));

    col = mix(col, cc, uTheme);
  }

  // ビネット + 走査線
  col *= 1. - .25*pow(length(uv-.5)*1.3, 2.);
  col *= .97 + .03*sin(gl_FragCoord.y*1.6);

  gl_FragColor = vec4(col,1.);
}`;

  const BG = {
    quality: 'mid', // high | mid | low | off
    canvas: null, gl: null, prog: null, u: {},
    running: false, last: 0, t0: performance.now(), pausedAt: 0, pauseTotal: 0,
    touch: [0.5, 0.6], pulse: 0, heat: 1,
    theme: 1, themeTarget: 1,

    setTheme(name) {
      this.themeTarget = name === 'cyber' ? 1 : 0;
      if (!this.running) { this.theme = this.themeTarget; this.drawOnce(); }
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
      this.prog = pr;
      const buf = gl.createBuffer();
      gl.bindBuffer(gl.ARRAY_BUFFER, buf);
      gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 3, -1, -1, 3]), gl.STATIC_DRAW);
      const loc = gl.getAttribLocation(pr, 'p');
      gl.enableVertexAttribArray(loc);
      gl.vertexAttribPointer(loc, 2, gl.FLOAT, false, 0, 0);
      for (const n of ['uRes', 'uTime', 'uTouch', 'uPulse', 'uHeat', 'uTheme']) this.u[n] = gl.getUniformLocation(pr, n);

      addEventListener('resize', () => this.resize());
      addEventListener('pointerdown', (e) => {
        this.touch = [e.clientX / innerWidth, 1 - e.clientY / innerHeight];
        this.pulse = 1;
        if (!this.running && this.quality !== 'off') this.drawOnce();
      }, { passive: true });
      this.resize();
      this.start();
    },

    settings() {
      return {
        high: { scale: 0.75, fps: 60 },
        mid: { scale: 0.5, fps: 30 },
        low: { scale: 0.33, fps: 15 },
        off: { scale: 0.33, fps: 0 },
      }[this.quality];
    },

    setQuality(q) {
      this.quality = q;
      this.resize();
      if (q === 'off') { this.stop(); this.drawOnce(); } else this.start();
    },

    resize() {
      if (!this.gl) return;
      const s = this.settings().scale * Math.min(devicePixelRatio || 1, 3);
      this.canvas.width = Math.max(2, Math.round(innerWidth * s));
      this.canvas.height = Math.max(2, Math.round(innerHeight * s));
      this.gl.viewport(0, 0, this.canvas.width, this.canvas.height);
      if (!this.running) this.drawOnce();
    },

    draw(now) {
      const gl = this.gl;
      const t = (now - this.t0 - this.pauseTotal) / 1000;
      this.pulse = Math.max(0, this.pulse - 0.025);
      gl.uniform2f(this.u.uRes, this.canvas.width, this.canvas.height);
      gl.uniform1f(this.u.uTime, t);
      gl.uniform2f(this.u.uTouch, this.touch[0], this.touch[1]);
      gl.uniform1f(this.u.uPulse, this.pulse);
      gl.uniform1f(this.u.uHeat, this.heat);
      this.theme += (this.themeTarget - this.theme) * 0.08;
      if (Math.abs(this.themeTarget - this.theme) < 0.002) this.theme = this.themeTarget;
      gl.uniform1f(this.u.uTheme, this.theme);
      gl.drawArrays(gl.TRIANGLES, 0, 3);
    },
    drawOnce() { if (this.gl) this.draw(performance.now()); },

    loop(now) {
      if (!this.running) return;
      requestAnimationFrame((n) => this.loop(n));
      const fps = this.settings().fps;
      if (now - this.last < 1000 / fps - 2) return;
      this.last = now;
      this.draw(now);
    },

    start() {
      if (!this.gl || this.running || this.quality === 'off') return;
      if (this.pausedAt) { this.pauseTotal += performance.now() - this.pausedAt; this.pausedAt = 0; }
      this.running = true;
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
