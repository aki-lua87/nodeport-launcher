/* NodeportLauncher — UI 本体（素の JS、ビルド不要）
 *
 * 画面は「電脳空間マップ」上のノードとして配置されている。
 *
 *            [設定]
 *                 ↖
 *                  [端末]       [フォルダ一覧] → ↗ [フォルダの中身]
 *                       ↖     ↗
 *                        [概要]
 *                          ↓
 *                       [アプリ]
 *
 * スワイプは地図を引っ張る操作（指を右下へ → カメラは左上へ）。
 */
(function () {
  'use strict';
  const $ = (s, r = document) => r.querySelector(s);
  const esc = (s) => String(s ?? '').replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const pad = (n, w = 2) => String(n).padStart(w, '0');
  const keyOf = (a) => a.pkg + '/' + a.cls;
  const GB = (b) => (b / 1e9).toFixed(b >= 1e11 ? 0 : 1);
  const clamp01 = (v) => Math.max(0, Math.min(1, v || 0));

  // ---------------------------------------------------------------- ノードマップ
  const NODES = {
    overview: { x: 0, y: 0, en: 'OVERVIEW', jp: '概要', path: '', parent: null, scene: [0, 0, 0, 0] },
    apps: { x: 0, y: 1, en: 'APPS', jp: 'アプリ', path: 'apps', parent: 'overview', scene: [1, 0, 0, 0] },
    geo: { x: 0, y: -1, en: 'GEO', jp: '現在地', path: 'geo', parent: 'overview', scene: [0, 1, 0, 0] },
    places: { x: 0, y: -2, en: 'PLACES', jp: '登録地点', path: 'geo/places', parent: 'geo', scene: [0, 0.3, 0.8, 0] },
    device: { x: -1, y: 0, en: 'DEVICE', jp: '端末', path: 'sys', parent: 'overview', scene: [0, 0, 0.6, 0] },
    settings: { x: -2, y: 0, en: 'CONFIG', jp: '設定', path: 'sys/config', parent: 'device', scene: [0, 0, 1, 0] },
    folders: { x: 1, y: 0, en: 'STACKS', jp: 'フォルダ', path: 'stack', parent: 'overview', scene: [0, 0, 0, 1] },
    folder: { x: 2, y: 0, en: 'STACK', jp: 'フォルダ', path: 'stack/*', parent: 'folders', scene: [0, 0, 0.35, 1] },
  };
  const ARROW = { '-1,-1': '↖', '0,-1': '↑', '1,-1': '↗', '-1,0': '←', '1,0': '→', '-1,1': '↙', '0,1': '↓', '1,1': '↘' };
  const DIRCLS = { '-1,-1': 'nw', '0,-1': 'n', '1,-1': 'ne', '-1,0': 'w', '1,0': 'e', '-1,1': 'sw', '0,1': 's', '1,1': 'se' };

  const S = {
    screen: null, page: null,
    apps: [], byKey: new Map(),
    folders: [], dock: [], recent: [],
    filter: 'ALL', query: '', folderId: null,
    device: null, events: [],
    fx: 'mid', haptics: true, theme: 'node',
    dockEdit: false,
    places: [], geoRadius: 500,
    geo: { state: 'idle', loc: null, at: 0, error: '' }, geoWaiters: [],
  };

  function neighbor(id, sx, sy) {
    if (Math.abs(sx) + Math.abs(sy) !== 1) return null; // 上下左右のみ
    const n = NODES[id];
    for (const [k, v] of Object.entries(NODES)) {
      if (v.x === n.x + sx && v.y === n.y + sy) {
        if (k === 'folder' && !S.folders.length) return null;
        return k;
      }
    }
    return null;
  }
  const curFolder = () => S.folders.find((f) => f.id === S.folderId) || null;
  const slug = (s) => String(s).toLowerCase().replace(/\s+/g, '-').replace(/[^\w\-぀-ヿ一-鿿]/g, '');
  const pathOf = (id) => id === 'folder' ? `stack/${slug(curFolder()?.name || 'null')}` : NODES[id].path;

  // ---------------------------------------------------------------- 永続化
  function load() {
    S.folders = Bridge.getPref('folders', null);
    S.dock = Bridge.getPref('dock', null);
    S.recent = Bridge.getPref('recent', []);
    S.fx = Bridge.getPref('fx', 'mid');
    S.haptics = Bridge.getPref('haptics', true);
    S.theme = Bridge.getPref('theme2', 'node');
    S.title = Bridge.getPref('title', 'DASHBOARD');
    S.places = Bridge.getPref('places', []);
    S.geoRadius = Bridge.getPref('geoRadius', 500);
  }
  const save = (k) => Bridge.setPref(k === 'theme' ? 'theme2' : k, S[k]);

  function applyTheme(name, { animate } = {}) {
    S.theme = name;
    const html = document.documentElement;
    html.dataset.theme = name;
    html.classList.toggle('dark', name !== 'mint');
    BG.setTheme(name);
    Bridge.setTheme(name);
    if (animate) playWarp(0, 0);
  }

  // ---------------------------------------------------------------- イベントログ
  function logEv(type, detail = '') {
    const d = new Date();
    const t = `${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
    S.events.unshift({ t, type, detail });
    S.events.length = Math.min(S.events.length, 40);
    $('#tick').textContent = `${t} ${type} ${detail}`.trim() + '   ' + S.events.slice(1, 4).map((e) => `${e.t} ${e.type}`).join('  ');
  }
  function haptic(k) { if (S.haptics) Bridge.haptic(k); }
  function toast(msg) {
    const el = $('#toast');
    el.textContent = msg; el.classList.add('show');
    clearTimeout(toast._t); toast._t = setTimeout(() => el.classList.remove('show'), 1800);
  }

  // ---------------------------------------------------------------- 長押し
  function press(el, onTap, onLong) {
    let timer = 0, sx = 0, sy = 0, fired = false;
    el.addEventListener('pointerdown', (e) => {
      fired = false; sx = e.clientX; sy = e.clientY;
      if (onLong) timer = setTimeout(() => { fired = true; haptic('long'); onLong(e); }, 430);
    });
    const cancel = () => clearTimeout(timer);
    el.addEventListener('pointermove', (e) => { if (Math.hypot(e.clientX - sx, e.clientY - sy) > 10) cancel(); });
    el.addEventListener('pointerup', cancel);
    el.addEventListener('pointercancel', cancel);
    el.addEventListener('contextmenu', (e) => e.preventDefault());
    el.addEventListener('click', (e) => { if (fired) { e.preventDefault(); return; } onTap && onTap(e); });
  }

  // ---------------------------------------------------------------- アプリ
  function loadApps() {
    const list = Bridge.getApps();
    list.sort((a, b) => a.label.localeCompare(b.label, 'ja'));
    S.apps = list;
    S.byKey = new Map(list.map((a) => [keyOf(a), a]));
    if (!S.dock) {
      const want = ['chrome', 'gm', 'camera', 'maps', 'discord', 'line'];
      S.dock = [];
      for (const w of want) {
        const a = list.find((x) => x.pkg.toLowerCase().includes(w) && !S.dock.includes(keyOf(x)));
        if (a && S.dock.length < 5) S.dock.push(keyOf(a));
      }
      save('dock');
    }
    if (!S.folders) {
      const g = {};
      for (const a of list) {
        const c = a.pkg.startsWith('com.google.') ? 'GOOGLE' : a.category;
        if (c === 'APP') continue;
        (g[c] ||= []).push(keyOf(a));
      }
      S.folders = Object.entries(g).filter(([, v]) => v.length >= 2)
        .map(([name, apps], i) => ({ id: 'f' + Date.now().toString(36) + i, name, apps }));
      save('folders');
    }
    const alive = (k) => S.byKey.has(k);
    S.dock = S.dock.filter(alive);
    S.recent = S.recent.filter(alive);
    S.folders.forEach((f) => (f.apps = f.apps.filter(alive)));
  }

  function launch(app) {
    if (!app) return;
    haptic('confirm');
    logEv('APP_LAUNCH', app.pkg);
    S.recent = [keyOf(app), ...S.recent.filter((k) => k !== keyOf(app))].slice(0, 12);
    save('recent');
    document.body.classList.add('launching');
    setTimeout(() => {
      const ok = Bridge.launchApp(app);
      if (!ok) { toast('起動できませんでした'); logEv('LAUNCH_FAIL', app.pkg); }
      setTimeout(() => document.body.classList.remove('launching'), Bridge.isNative ? 900 : 350);
    }, 160);
  }

  const icon = (a) => `<img src="${esc(Bridge.iconUrl(a))}" loading="lazy" decoding="async" alt="">`;
  const icoBtn = (a, extra = '') => `<button class="ico-btn" data-k="${esc(keyOf(a))}" ${extra}>${icon(a)}<span>${esc(a.label)}</span></button>`;
  function bindAppButtons(root) {
    root.querySelectorAll('[data-k]').forEach((el) => {
      const a = S.byKey.get(el.dataset.k);
      press(el, () => launch(a), () => appSheet(a));
    });
  }

  // ---------------------------------------------------------------- シート
  function openSheet({ title, sub = '', img = '', body }) {
    $('#shTitle').textContent = title;
    $('#shSub').textContent = sub;
    $('#shIcon').src = img;
    const b = $('#shBody');
    b.innerHTML = '';
    body(b);
    $('#sheet').classList.remove('hidden');
  }
  function closeSheet() { $('#sheet').classList.add('hidden'); }
  function act(parent, label, sub, fn, cls = '') {
    const btn = document.createElement('button');
    btn.className = 'act ' + cls;
    btn.innerHTML = `<span>${esc(label)}</span><small>${esc(sub)}</small>`;
    btn.onclick = () => { haptic(); fn(); };
    parent.appendChild(btn);
    return btn;
  }

  function appSheet(a) {
    const k = keyOf(a);
    const inDock = S.dock.includes(k);
    openSheet({
      title: a.label, sub: a.shortcut ? `LINK · ${a.pkg}` : a.pkg, img: Bridge.iconUrl(a),
      body: (b) => {
        act(b, '起動', 'LAUNCH', () => { closeSheet(); launch(a); });
        act(b, inDock ? 'ドックから外す' : 'ドックに追加', inDock ? 'UNDOCK' : `DOCK ${S.dock.length}/5`, () => {
          if (inDock) S.dock = S.dock.filter((x) => x !== k);
          else if (S.dock.length >= 5) { toast('ドックは5個まで'); return; }
          else S.dock.push(k);
          save('dock'); renderDock(); closeSheet(); logEv(inDock ? 'UNDOCK' : 'DOCK', a.pkg);
        });
        if (inDock) act(b, 'ドックを並べ替え', 'REORDER', () => { closeSheet(); setDockEdit(true); });
        const inF = S.screen === 'folder' ? curFolder() : null;
        if (inF && inF.apps.includes(k)) {
          act(b, 'フォルダから削除', 'REMOVE', () => {
            inF.apps = inF.apps.filter((x) => x !== k); save('folders'); closeSheet(); refresh();
            logEv('STACK_OUT', inF.name); toast('フォルダから外しました');
          });
        }
        if (!inF) act(b, 'フォルダに追加', 'STACK', () => folderPicker(a));
        if (a.shortcut) {
          // ピン留めショートカット: 削除はピン留め解除（アプリ本体は消えない）
          act(b, 'ショートカットを削除', 'UNPIN', () => {
            closeSheet();
            if (Bridge.unpinShortcut(a)) { toast('ショートカットを削除しました'); logEv('LINK_DEL', a.label); loadApps(); renderDock(); refresh(); }
            else toast('削除できませんでした');
          }, 'red');
          return;
        }
        act(b, '現在地に登録', 'GEO', () => memoSheet(a));
        act(b, 'アプリ情報', 'APP INFO', () => { closeSheet(); Bridge.openAppInfo(a); });
        act(b, 'アンインストール', 'UNINSTALL', () => { closeSheet(); Bridge.uninstallApp(a); }, 'red');
      },
    });
  }

  function folderPicker(a) {
    const k = keyOf(a);
    openSheet({
      title: 'フォルダを選択', sub: a.label, img: Bridge.iconUrl(a),
      body: (b) => {
        S.folders.forEach((f) => {
          const has = f.apps.includes(k);
          act(b, (has ? '✓ ' : '') + f.name, has ? 'REMOVE' : `${f.apps.length} APPS`, () => {
            f.apps = has ? f.apps.filter((x) => x !== k) : [...f.apps, k];
            save('folders'); closeSheet(); refresh(); logEv(has ? 'STACK_OUT' : 'STACK_IN', f.name);
          });
        });
        act(b, '＋ 新しいフォルダ', 'NEW', () => newFolder((f) => { f.apps.push(k); save('folders'); refresh(); }));
      },
    });
  }

  function newFolder(after) {
    openSheet({
      title: '新しいフォルダ', sub: 'NEW STACK',
      body: (b) => {
        const inp = document.createElement('input');
        inp.placeholder = 'フォルダ名'; inp.maxLength = 24;
        b.appendChild(inp);
        act(b, '作成', 'CREATE', () => {
          const name = inp.value.trim() || `STACK ${S.folders.length + 1}`;
          const f = { id: 'f' + Date.now().toString(36), name, apps: [] };
          S.folders.push(f); save('folders'); closeSheet(); logEv('STACK_NEW', name);
          after ? after(f) : refresh();
          renderLinks();
        });
        setTimeout(() => inp.focus(), 50);
      },
    });
  }

  function folderSheet(f) {
    openSheet({
      title: f.name, sub: `STACK · ${f.apps.length} APPS`,
      body: (b) => {
        act(b, '名前を変更', 'RENAME', () => {
          openSheet({
            title: '名前を変更', sub: f.name, body: (b2) => {
              const inp = document.createElement('input'); inp.value = f.name; inp.maxLength = 24; b2.appendChild(inp);
              act(b2, '保存', 'SAVE', () => {
                f.name = inp.value.trim() || f.name; save('folders'); closeSheet(); refresh();
                if (S.screen === 'folder') setAddress('folder', true);
              });
              setTimeout(() => inp.focus(), 50);
            },
          });
        });
        if (S.folders.length > 1) act(b, 'フォルダの順番を並べ替え', 'REORDER STACKS', () => foldersOrder());
        act(b, 'フォルダを削除（アプリは消えません）', 'DELETE', () => {
          S.folders = S.folders.filter((x) => x !== f); save('folders'); closeSheet(); logEv('STACK_DEL', f.name);
          if (S.folderId === f.id) { S.folderId = null; if (S.screen === 'folder') return go('folders'); }
          refresh(); renderLinks();
        }, 'red');
      },
    });
  }

  /** 縦リストをドラッグで並べ替えるシート。並びが変わるたびに onChange(keys) を呼ぶ */
  function reorderSheet({ title, sub, img = '', items, onChange }) {
    openSheet({
      title, sub, img,
      body: (b) => {
        const list = document.createElement('div');
        list.className = 'ro-list';
        list.innerHTML = items.map((it, i) => `
          <div class="ro-row" data-k="${esc(it.k)}">
            <span class="ro-no">${pad(i + 1)}</span>
            ${it.img ? `<img src="${esc(it.img)}" alt="">` : '<span class="ro-dot"></span>'}
            <span class="ro-name">${esc(it.label)}</span>
            <span class="ro-grip">≡</span>
          </div>`).join('');
        b.appendChild(list);
        const renum = () => list.querySelectorAll('.ro-no').forEach((n, i) => { n.textContent = pad(i + 1); });
        list.querySelectorAll('.ro-row').forEach((el) => {
          let startY = 0, dragging = false;
          const grip = el.querySelector('.ro-grip'); // つまみで並べ替え（行の他の部分は通常スクロール）
          grip.addEventListener('pointerdown', (e) => {
            dragging = true; startY = e.clientY;
            grip.setPointerCapture(e.pointerId); el.classList.add('dragging'); haptic();
          });
          grip.addEventListener('pointermove', (e) => {
            if (!dragging) return;
            let dy = e.clientY - startY;
            const next = el.nextElementSibling, prev = el.previousElementSibling;
            if (next && dy > (next.offsetTop - el.offsetTop) / 2) {
              const slot = next.offsetTop - el.offsetTop;
              list.insertBefore(next, el); startY += slot; dy -= slot; haptic(); renum();
            } else if (prev && dy < -(el.offsetTop - prev.offsetTop) / 2) {
              const slot = el.offsetTop - prev.offsetTop;
              list.insertBefore(el, prev); startY -= slot; dy += slot; haptic(); renum();
            }
            el.style.transform = `translateY(${dy}px)`;
          });
          const end = () => {
            if (!dragging) return;
            dragging = false; el.classList.remove('dragging'); el.style.transform = '';
            onChange([...list.querySelectorAll('.ro-row')].map((r) => r.dataset.k));
          };
          grip.addEventListener('pointerup', end);
          grip.addEventListener('pointercancel', end);
        });
        act(b, '完了', 'DONE', () => { closeSheet(); refresh(); renderLinks(); });
      },
    });
  }
  function foldersOrder() {
    reorderSheet({
      title: 'フォルダの並べ替え', sub: 'DRAG ≡ TO REORDER',
      items: S.folders.map((f) => ({ k: f.id, label: `${f.name}（${f.apps.length}）` })),
      onChange: (keys) => {
        const by = new Map(S.folders.map((f) => [f.id, f]));
        S.folders = keys.map((k) => by.get(k)).filter(Boolean); save('folders'); logEv('STACK_SORT', '');
      },
    });
  }

  // ---------------------------------------------------------------- ナビゲーション
  /** 画面を移動。カメラが隣のノードへ飛び、アドレスが書き換わる */
  function go(id, { silent = false, fromPx = [0, 0] } = {}) {
    if (!NODES[id]) return;
    if (id === 'folder') {
      if (!curFolder()) S.folderId = S.folders[0]?.id || null;
      if (!S.folderId) return;
    }
    const from = S.screen ? NODES[S.screen] : null;
    const to = NODES[id];
    const animate = !silent && !!from && (S.screen !== id || id === 'folder');
    const dx = from ? Math.sign(to.x - from.x) : 0;
    const dy = from ? Math.sign(to.y - from.y) : 0;
    if (S.dockEdit && id !== 'overview') setDockEdit(false);

    const old = S.page;
    const page = document.createElement('section');
    page.className = `page p-${id}`;
    $('#stage').insertBefore(page, $('#links'));
    S.screen = id; S.page = page;
    document.body.dataset.screen = id;
    // 遷移: 旧画面と新画面が隣り合ったまま、スワイプ方向へ一緒に流れる（部品の個別アニメは無し）
    renderInto(page, id, { quiet: animate, delay: 160 });

    if (old) {
      if (animate) {
        const st = $('#stage');
        const W = st.clientWidth + 28, H = st.clientHeight + 28;
        const [fx, fy] = fromPx;
        const ease = 'cubic-bezier(.22, .8, .24, 1)';
        const dur = Math.round(380 - Math.min(140, Math.hypot(fx, fy) * 0.6)); // 引っ張った分だけ短く
        old.querySelectorAll('.stg, .orbit .ico-btn').forEach((c) => (c.style.animation = 'none'));
        old.classList.remove('cam-in', 'dragging', 'snap');
        old.style.pointerEvents = 'none';
        old.style.transform = ''; old.style.opacity = '';
        let oldAnim;
        if (dx || dy) {
          oldAnim = old.animate([
            { transform: `translate(${fx}px, ${fy}px)` },
            { transform: `translate(${-dx * W}px, ${-dy * H}px)` },
          ], { duration: dur, easing: ease, fill: 'forwards' });
          page.animate([
            { transform: `translate(${dx * W + fx}px, ${dy * H + fy}px)` },
            { transform: 'translate(0, 0)' },
          ], { duration: dur, easing: ease });
        } else {
          // 同じ場所での切り替え（フォルダ → 別フォルダ）は短いクロスフェード
          oldAnim = old.animate([{ opacity: 1 }, { opacity: 0 }], { duration: 160, fill: 'forwards' });
          page.animate([{ opacity: 0 }, { opacity: 1 }], { duration: 220, delay: 80, fill: 'backwards' });
        }
        const kill = () => old.remove();
        oldAnim.onfinish = kill;
        setTimeout(kill, dur + 200);
        playWarp(dx, dy);
        haptic();
        logEv('ROUTE', '/' + pathOf(id));
      } else old.remove();
    }
    setAddress(id, animate);
    renderLinks();
    if (id === 'geo') requestLocation(false); // 位置情報は ↑ GEO に入った時だけ取得
    BG.setCamera(to.x, to.y);
    BG.setScene(to.scene);
    document.body.style.setProperty('--camx', to.x);
    document.body.style.setProperty('--camy', to.y);
  }

  /** 現在の画面を同じ場所で描き直す（データ更新時） */
  function refresh() {
    if (!S.page) return;
    const st = (S.page.querySelector('.scroll') || S.page).scrollTop;
    renderInto(S.page, S.screen, { quiet: true });
    const sc = S.page.querySelector('.scroll') || S.page;
    sc.scrollTop = st;
  }

  function renderInto(page, id, { quiet, delay = 160 } = {}) {
    page.innerHTML = '';
    ({ overview: pOverview, geo: pGeo, places: pPlaces, apps: pApps, device: pDevice, settings: pSettings, folders: pFolders, folder: pFolder })[id](page);
    if (!quiet) {
      page.querySelectorAll('.stg').forEach((c, i) => (c.style.animationDelay = `${delay + Math.min(i, 14) * 36}ms`));
    } else page.querySelectorAll('.stg').forEach((c) => (c.style.animation = 'none'));
  }

  // アドレスバー: 共通部分まで消してから新しいパスをタイプ
  let addrTimer = 0;
  function setAddress(id, animate) {
    const n = NODES[id];
    const sgn = (v) => (v >= 0 ? '+' : '-') + Math.abs(v);
    $('#addrXY').textContent = `[${sgn(n.x)},${sgn(-n.y)}]`;
    const el = $('#addrPath');
    const target = pathOf(id);
    clearInterval(addrTimer);
    if (!animate) { el.textContent = target; return; }
    let cur = el.textContent;
    let common = 0;
    while (common < cur.length && common < target.length && cur[common] === target[common]) common++;
    const bar = $('#addr');
    bar.classList.add('typing');
    let deleting = cur.length > common;
    addrTimer = setInterval(() => {
      if (deleting && cur.length <= common) deleting = false; // 消し終わったら打ち始める
      if (deleting) cur = cur.slice(0, -1);
      else if (cur.length < target.length) cur = target.slice(0, cur.length + 1);
      else { clearInterval(addrTimer); bar.classList.remove('typing'); }
      el.textContent = cur;
    }, 16);
  }

  // 隣接ノードへのリンク（画面の端に置くチップ）
  function renderLinks() {
    const box = $('#links');
    box.innerHTML = '';
    if (!S.screen) return;
    for (let sy = -1; sy <= 1; sy++) for (let sx = -1; sx <= 1; sx++) {
      if (!sx && !sy) continue;
      const nb = neighbor(S.screen, sx, sy);
      if (!nb) continue;
      const key = `${sx},${sy}`;
      const n = NODES[nb];
      const label = nb === 'folder' ? (curFolder()?.name || S.folders[0]?.name || '') : n.en;
      const b = document.createElement('button');
      b.className = `link dir-${DIRCLS[key]}`;
      b.dataset.dir = key;
      b.innerHTML = `<i>${ARROW[key]}</i><span><b>${esc(label)}</b><small>${n.jp}</small></span>`;
      b.onclick = () => go(nb);
      box.appendChild(b);
    }
  }

  // 遷移演出: 進行方向へ走るビーム + グリッド + ルートログ
  function playWarp(dx, dy) {
    const w = $('#warp');
    const ang = (dx || dy) ? Math.atan2(dy, dx) * 180 / Math.PI : 0;
    const hex = () => Math.floor(Math.random() * 0xffff).toString(16).toUpperCase().padStart(4, '0');
    const n = NODES[S.screen];
    $('#warpCode').textContent =
      `>> ROUTE node://${pathOf(S.screen)}\n` +
      `>> VEC (${dx >= 0 ? '+' : ''}${dx},${dy <= 0 ? '+' : '-'}${Math.abs(dy)})  HOP 0x${hex()}\n` +
      `>> LINK ${n.en} ESTABLISHED`;
    w.style.setProperty('--ang', ang + 'deg');
    w.style.setProperty('--dx', dx); w.style.setProperty('--dy', dy);
    w.classList.toggle('still', !dx && !dy);
    w.classList.remove('on'); void w.offsetWidth; w.classList.add('on');
  }

  // ---------------------------------------------------------------- 共通パーツ
  const ring = (v, r = 40, cls = '') => {
    const c = 2 * Math.PI * r;
    return `<circle class="g-track" r="${r}"/><circle class="g-val ${cls}" r="${r}" stroke-dasharray="${(clamp01(v) * c).toFixed(1)} ${c.toFixed(1)}" transform="rotate(-90)"/>`;
  };
  function head(el, { en, jp, sub, align = 'left', count }) {
    el.insertAdjacentHTML('beforeend', `
      <header class="phead ${align} stg">
        <div class="ph-en"><i></i>${esc(en)}</div>
        <h1>${esc(jp)}</h1>
        ${count != null ? `<div class="ph-count">${esc(count)}</div>` : ''}
        <div class="ph-sub">${esc(sub)}</div>
      </header>`);
  }

  // ---------------------------------------------------------------- [0,0] 概要: 中央ハブ
  const QUAL = ['NONE', 'POOR', 'FAIR', 'GOOD', 'EXCELLENT'];
  /** bytes/s → 表示用 */
  function fmtRate(bps) {
    if (!(bps >= 0)) return '--';
    if (bps < 1000) return Math.round(bps) + 'B';
    if (bps < 1e6) return (bps / 1e3).toFixed(bps < 1e4 ? 1 : 0) + 'K';
    return (bps / 1e6).toFixed(bps < 1e7 ? 1 : 0) + 'M';
  }
  function netQuality(n) {
    if (!n || n.type === 'OFFLINE') return { txt: 'OFFLINE', v: 0, warn: true };
    if (n.validated === false) return { txt: 'NO INTERNET', v: 0, warn: true };
    if (!(n.level >= 0)) return { txt: 'SIGNAL --', v: 0, warn: false };
    return { txt: QUAL[n.level], v: n.level / 4, warn: n.level <= 1 };
  }
  let netPrev = null, netTimer = 0;
  /** 概要画面の通信速度を 2 秒ごとに更新（概要を表示中のみ） */
  function pollNet() {
    const page = S.page;
    if (S.screen !== 'overview' || !page || document.body.classList.contains('paused')) { netPrev = null; return; }
    const cur = Bridge.getNetInfo();
    if (!cur || cur.rx == null) return;
    const n = cur.network || {}, q = netQuality(n);
    let down = NaN, up = NaN;
    if (netPrev && cur.t > netPrev.t && cur.rx >= netPrev.rx) {
      const dt = (cur.t - netPrev.t) / 1000;
      down = (cur.rx - netPrev.rx) / dt; up = (cur.tx - netPrev.tx) / dt;
    }
    netPrev = cur;
    const set = (sel, t) => { const e = page.querySelector(sel); if (e) e.textContent = t; };
    set('#nType', n.type || '--');
    set('#nDown', '↓' + fmtRate(down));
    set('#nUp', '↑' + fmtRate(up) + '/s');
    set('#nQual', q.txt);
    const g = page.querySelector('#satNet .g-val');
    if (g) { const c = 2 * Math.PI * 38; g.setAttribute('stroke-dasharray', `${(q.v * c).toFixed(1)} ${c.toFixed(1)}`); g.classList.toggle('warn', q.warn); }
  }

  // ---------------------------------------------------------------- 通知（概要の下段）
  S.notif = { access: false, list: [] };
  /** 経過時間の短い表記 */
  function ago(t) {
    const m = Math.floor((Date.now() - t) / 60000);
    if (m < 1) return 'NOW';
    if (m < 60) return m + '分';
    const h = Math.floor(m / 60);
    if (h < 24) return h + '時間';
    return Math.floor(h / 24) + '日';
  }
  function loadNotifs() { S.notif = Bridge.getNotifications() || { access: false, list: [] }; }
  /** 概要ページの通知一覧と左下の件数だけを描き直す（ページ全体は作り直さない） */
  function renderNotifs(page = S.page) {
    if (!page) return;
    const box = page.querySelector('#nfList'); if (!box) return;
    const { access, list = [] } = S.notif;
    const num = page.querySelector('#nfNum'), lab = page.querySelector('#nfLab');
    const unread = list.filter((n) => n.active !== false).length;
    if (num) num.textContent = access ? String(unread) : 'OFF';
    if (lab) lab.textContent = access ? 'UNREAD' : 'TAP TO ALLOW';
    const g = page.querySelector('#satNotif .g-val');
    if (g) { const c = 2 * Math.PI * 38; g.setAttribute('stroke-dasharray', `${(Math.min(1, unread / 10) * c).toFixed(1)} ${c.toFixed(1)}`); }
    page.querySelector('#nfCnt').textContent = access && list.length ? String(list.length) : '';
    page.querySelector('#nfClear').hidden = !access || !list.length;
    if (!access) {
      box.innerHTML = '<button class="nf-allow" id="nfAllow"><b>通知へのアクセスを許可</b><small>設定 →「NodeportLauncher」を ON（内容は端末内で読むだけ）</small></button>';
      $('#nfAllow', box).onclick = () => { haptic(); Bridge.openNotificationAccess(); };
      return;
    }
    if (!list.length) { box.innerHTML = '<span class="empty-note">通知はありません</span>'; return; }
    box.innerHTML = list.map((n) => `
      <button class="nf-row${n.active === false ? ' read' : ''}" data-id="${esc(n.id || n.key)}">
        <span class="nf-app">${esc(n.app)}</span>
        <span class="nf-body">${n.title ? `<b>${esc(n.title)}</b>` : ''}${esc(n.text)}</span>
        <span class="nf-t">${ago(n.time)}</span>
      </button>`).join('');
    box.querySelectorAll('.nf-row').forEach((r) => press(r,
      () => { haptic(); logEv('NOTIFY', 'OPEN'); Bridge.openNotification(r.dataset.id); },
      () => { r.classList.add('gone'); logEv('NOTIFY', 'DISMISS'); setTimeout(() => Bridge.dismissNotification(r.dataset.id), 180); }));
  }

  function pOverview(el) {
    const d = S.device || {};
    const bat = d.battery || {}, net = d.network || {};
    const now = new Date();
    const dayV = (now.getHours() * 60 + now.getMinutes()) / 1440;
    const q = netQuality(net);
    const sat = (id, x, y, v, cls, top, val, lab, sub = '') => `
      <g class="sat" id="${id}" transform="translate(${x} ${y})">
        <circle class="sat-bg" r="44"/>${ring(v, 38, cls)}
        <circle class="sat-dash" r="48"/>
        <text class="sat-l" y="-18">${top}</text>
        <text class="sat-v" y="5">${val}</text>
        <text class="sat-l" y="19">${lab}</text>
        ${sub ? `<text class="sat-s" y="29">${sub}</text>` : ''}
      </g>`;
    el.innerHTML = `
      <div class="hub stg">
        <svg viewBox="-190 -170 380 340" class="hub-svg">
          <g class="links-l"><path d="M0 0 L-128 -100"/><path d="M0 0 L128 -100"/><path d="M0 0 L-128 100"/><path d="M0 0 L128 100"/></g>
          <g class="core">
            <circle class="c-glow" r="104"/>
            <circle class="c-ring" r="112"/>
            <g class="c-spin"><circle class="c-dash" r="122"/></g>
            <g class="c-spin2"><circle class="c-arc" r="132" pathLength="100"/></g>
            ${ring(dayV, 96)}
            <circle class="c-in" r="84"/>
          </g>
          ${sat('satBat', -136, -106, (bat.level || 0) / 100, bat.level < 20 ? 'warn' : '',
            'BATTERY', `${bat.level ?? '--'}%`, bat.charging ? '⚡ ' + esc(bat.plugged || 'CHG') : 'DISCHARGE', bat.temp ? bat.temp.toFixed(1) + '°C' : '')}
          ${sat('satDate', 136, -106, dayV, '',
            `<tspan id="dY">${now.getFullYear()}</tspan>`, `<tspan id="dMD">${pad(now.getMonth() + 1)}/${pad(now.getDate())}</tspan>`, `<tspan id="dW">${DOW[now.getDay()]}</tspan>`, 'CALENDAR')}
          ${sat('satNotif', -136, 106, 0, '', 'NOTIFY', '<tspan id="nfNum">--</tspan>', '<tspan id="nfLab">UNREAD</tspan>')}
          ${sat('satNet', 136, 106, q.v, q.warn ? 'warn' : '',
            `<tspan id="nType">${esc(net.type || '--')}</tspan>`, '<tspan id="nDown">↓--</tspan>', '<tspan id="nQual">' + esc(q.txt) + '</tspan>', '<tspan id="nUp">↑--</tspan>')}
        </svg>
        <div class="hub-center">
          <button class="hc-t" id="hubClock">${pad(now.getHours())}<i>:</i>${pad(now.getMinutes())}</button>
        </div>
      </div>
      <div class="ov-notif stg">
        <div class="sec-h">NOTIFY <small>通知</small><b class="nf-cnt" id="nfCnt"></b><button class="nf-clear" id="nfClear">CLEAR</button></div>
        <div class="nscroll" id="nfList"></div>
      </div>`;
    $('#hubClock', el).onclick = () => { haptic(); logEv('OPEN', 'CLOCK'); Bridge.openClock(); };
    $('#satDate', el).addEventListener('click', () => { haptic(); logEv('OPEN', 'CALENDAR'); Bridge.openCalendar(); });
    $('#satBat', el).addEventListener('click', () => { haptic(); Bridge.openSettings('battery'); });
    $('#satNet', el).addEventListener('click', () => { haptic(); Bridge.openSettings(net.type === 'CELL' ? 'network' : 'wifi'); });
    $('#satNotif', el).addEventListener('click', () => {
      haptic();
      if (!S.notif.access) return Bridge.openNotificationAccess();
      $('#nfList', el).scrollTo({ top: 0, behavior: 'smooth' });
    });
    $('#nfClear', el).onclick = () => { haptic(); Bridge.dismissAllNotifications(); logEv('NOTIFY', 'CLEAR_ALL'); };
    renderNotifs(el);
    netPrev = null; pollNet();
    clearInterval(netTimer); netTimer = setInterval(pollNet, 2000);
  }

  // ---------------------------------------------------------------- [0,+1] アプリ
  function pApps(el) {
    const cats = ['ALL', ...new Set(S.apps.map((a) => a.category))];
    el.innerHTML = '<div class="scroll"></div>';
    const sc = $('.scroll', el);
    head(sc, { en: 'NODE://APPS', jp: 'アプリ', sub: 'ALL INSTALLED ACTIVITIES', count: S.apps.length });
    sc.insertAdjacentHTML('beforeend', `
      <div class="search stg"><input id="q" type="search" placeholder="アプリを検索" value="${esc(S.query)}" autocomplete="off"><span class="count" id="qc"></span></div>
      <div class="filters stg">${cats.map((c) => `<button data-c="${c}" class="${c === S.filter ? 'on' : ''}">${c}</button>`).join('')}</div>
      <div class="rows stg" id="appRows"></div>`);
    const q = $('#q', sc);
    q.addEventListener('input', () => { S.query = q.value; fill(); });
    sc.querySelectorAll('.filters button').forEach((b) => b.onclick = () => {
      S.filter = b.dataset.c; haptic();
      sc.querySelectorAll('.filters button').forEach((x) => x.classList.toggle('on', x === b));
      fill();
    });
    fill();
    function fill() {
      const qq = S.query.trim().toLowerCase();
      const list = S.apps.filter((a) => (S.filter === 'ALL' || a.category === S.filter) &&
        (!qq || a.label.toLowerCase().includes(qq) || a.pkg.toLowerCase().includes(qq)));
      $('#qc', sc).textContent = `${list.length}/${S.apps.length}`;
      const box = $('#appRows', sc);
      box.innerHTML = list.map((a, i) => `
        <button class="row" data-k="${esc(keyOf(a))}">
          <span class="lab"><b>${esc(a.category)}</b><small>${pad(i + 1, 3)} · ${a.shortcut ? 'WEB' : a.system ? 'SYS' : 'USR'}</small></span>
          <span class="body">${icon(a)}<span class="txt"><div class="name">${esc(a.label)}</div><div class="pkg">${esc(a.pkg)}</div></span><span class="arrow">▶</span></span>
        </button>`).join('');
      bindAppButtons(box);
    }
  }

  // ---------------------------------------------------------------- [-1,-1] 端末: リングゲージ群
  function pDevice(el) {
    const d = S.device || {};
    const bat = d.battery || {}, ram = d.ram || {}, st = d.storage || {}, net = d.network || {}, tr = d.traffic || {}, scr = d.screen || {};
    const up = d.uptimeMs || 0;
    const gauge = (v, val, unit, en, jp, cls = '') => `
      <div class="gauge stg"><div class="g-dial"><svg viewBox="-50 -50 100 100">${ring(v, 40, cls)}<circle class="g-dash" r="46"/></svg>
        <div class="g-mid"><b>${val}</b><small>${unit}</small></div></div><div class="g-lab">${en}<small>${jp}</small></div></div>`;
    el.innerHTML = '<div class="scroll"></div>';
    const sc = $('.scroll', el);
    head(sc, { en: 'NODE://SYS', jp: '端末', sub: esc(d.model || ''), align: 'right' });
    sc.insertAdjacentHTML('beforeend', `
      <div class="gauges">
        ${gauge((bat.level || 0) / 100, bat.level ?? '--', '%', 'BATTERY', '電池', bat.level < 20 ? 'warn' : '')}
        ${gauge(ram.total ? 1 - ram.avail / ram.total : 0, GB((ram.total || 0) - (ram.avail || 0)), 'GB', 'MEMORY', 'メモリ')}
        ${gauge(st.total ? 1 - st.avail / st.total : 0, GB((st.total || 0) - (st.avail || 0)), 'GB', 'STORAGE', '容量', st.total && st.avail / st.total < .1 ? 'warn' : '')}
        ${gauge(((bat.temp || 0) - 20) / 25, (bat.temp || 0).toFixed(1), '°C', 'THERMAL', '温度', bat.temp > 40 ? 'warn' : '')}
        ${gauge(Math.min(1, (net.downKbps || 0) / 500000), Math.round((net.downKbps || 0) / 1000), 'Mbps', 'LINK', esc(net.type || '回線'))}
        ${gauge(Math.min(1, up / 3600e3 / 72), Math.floor(up / 3600e3), 'h', 'UPTIME', '稼働')}
      </div>
      <div class="sec-h stg">HARDWARE <small>端末</small></div>
      <table class="spec stg">
        <tr><th>MODEL</th><td>${esc(d.model)}</td></tr>
        <tr><th>ANDROID</th><td>${esc(d.android)} (SDK ${esc(d.sdk)})</td></tr>
        <tr><th>PATCH</th><td>${esc(d.patch)}</td></tr>
        <tr><th>CPU</th><td>${esc(d.cores)} cores · ${esc(d.abi)}</td></tr>
        <tr><th>DISPLAY</th><td>${esc(scr.w)}×${esc(scr.h)} @ ${esc(scr.dpi)}dpi</td></tr>
        <tr><th>CHARGE</th><td>${bat.charging ? 'CHARGING · ' + esc(bat.plugged) : 'DISCHARGING'} · ${esc(bat.voltage)}mV</td></tr>
        <tr><th>TRAFFIC</th><td>RX ${GB(tr.rx || 0)}G · TX ${GB(tr.tx || 0)}G</td></tr>
      </table>`);
  }

  // ---------------------------------------------------------------- [-2,-2] 設定
  function pSettings(el) {
    const sys = [
      ['wifi', 'WI-FI', 'Wi-Fi'], ['bluetooth', 'BT', 'Bluetooth'], ['display', 'DISPLAY', '画面・明るさ'],
      ['sound', 'SOUND', '音・バイブ'], ['notifications', 'NOTIFY', '通知'], ['battery', 'POWER', '電池'],
      ['storage', 'STORAGE', 'ストレージ'], ['apps', 'APPS', 'アプリ管理'], ['location', 'GPS', '位置情報'],
      ['security', 'SECURE', 'セキュリティ'], ['wallpaper', 'WALL', '壁紙'], ['main', 'ALL', 'すべての設定'],
    ];
    const seg = (id, opts, cur) => `<div class="seg" id="${id}">${opts.map(([v, l]) => `<button data-v="${v}" class="${cur === v ? 'on' : ''}">${l}</button>`).join('')}</div>`;
    el.innerHTML = '<div class="scroll"></div>';
    const sc = $('.scroll', el);
    head(sc, { en: 'NODE://SYS/CONFIG', jp: '設定', sub: 'SYSTEM LINKS · LAUNCHER CONFIG' });
    sc.insertAdjacentHTML('beforeend', `
      <div class="sec-h stg">LAUNCHER <small>このランチャー</small></div>
      <div class="opt stg"><div><b>テーマ</b><small>見た目の切り替え</small></div>${seg('thSeg', [['mint', 'MINT'], ['cyber', 'CYBER'], ['node', 'NODE']], S.theme)}</div>
      <div class="opt stg"><div><b>背景エフェクト</b><small>LOW ほど電池にやさしい</small></div>${seg('fxSeg', [['high', 'HIGH'], ['mid', 'MID'], ['low', 'LOW'], ['off', 'OFF']], S.fx)}</div>
      <div class="opt stg"><div><b>触覚フィードバック</b><small>タップ時の振動</small></div>${seg('hpSeg', [['1', 'ON'], ['0', 'OFF']], S.haptics ? '1' : '0')}</div>
      <div class="sec-h stg">SYSTEM <small>端末の設定を開く</small></div>
      <div class="rows stg" id="sysRows">${sys.map(([k, en, jp], i) => `
        <button class="row" data-s="${k}"><span class="lab"><b>${en}</b><small>${pad(i + 1)}</small></span>
        <span class="body"><span class="txt"><div class="name">${jp}</div><div class="pkg">android.settings.${k}</div></span><span class="arrow">↗</span></span></button>`).join('')}</div>
      <div class="sec-h stg">ESCAPE <small>脱出経路</small></div>
      <div class="rows stg">
        <button class="row danger" id="sEsc"><span class="lab"><b>RETURN</b><small>SAFE MODE</small></span>
          <span class="body"><span class="txt"><div class="name">普段のランチャーに戻す</div><div class="pkg">ネイティブのセーフモード画面を開く</div></span><span class="arrow">⏻</span></span></button>
        <button class="row" id="sHome"><span class="lab"><b>HOME</b><small>DEFAULT</small></span>
          <span class="body"><span class="txt"><div class="name">既定のホームアプリを変更</div><div class="pkg">android.settings.HOME_SETTINGS</div></span><span class="arrow">↗</span></span></button>
        <button class="row" id="sNative"><span class="lab"><b>NATIVE</b><small>UI</small></span>
          <span class="body"><span class="txt"><div class="name">ネイティブ UI に切り替え（標準）</div><div class="pkg">Compose + AGSL 版（WebView 版へはセーフモード / 設定から）</div></span><span class="arrow">⇄</span></span></button>
        <button class="row" id="sReload"><span class="lab"><b>RELOAD</b><small>UI</small></span>
          <span class="body"><span class="txt"><div class="name">UI を再読み込み</div><div class="pkg">${Bridge.isNative ? 'NATIVE BRIDGE CONNECTED' : 'BROWSER MOCK MODE'}</div></span><span class="arrow">↻</span></span></button>
      </div>
      <p class="note stg">上部のアドレスバー（node://…）や画面左下の小さな「SAFE」タブを長押ししても、いつでもセーフモードに入れます（UI が固まっていても有効）。</p>`);
    const bindSeg = (id, fn) => sc.querySelectorAll(`#${id} button`).forEach((b) => b.onclick = () => {
      fn(b.dataset.v); haptic();
      sc.querySelectorAll(`#${id} button`).forEach((x) => x.classList.toggle('on', x === b));
    });
    bindSeg('thSeg', (v) => { if (v !== S.theme) { applyTheme(v, { animate: true }); save('theme'); logEv('THEME', v.toUpperCase()); } });
    bindSeg('fxSeg', (v) => { S.fx = v; save('fx'); BG.setQuality(v); logEv('FX', v.toUpperCase()); });
    bindSeg('hpSeg', (v) => { S.haptics = v === '1'; save('haptics'); });
    sc.querySelectorAll('#sysRows [data-s]').forEach((b) => press(b, () => { haptic(); logEv('SETTINGS', b.dataset.s); Bridge.openSettings(b.dataset.s); }));
    $('#sEsc', sc).onclick = escapeToStock;
    $('#sHome', sc).onclick = () => { haptic(); Bridge.openHomeSettings(); };
    $('#sReload', sc).onclick = () => Bridge.reload();
    $('#sNative', sc).onclick = () => { haptic('confirm'); Bridge.setUiMode('native'); };
  }

  // ---------------------------------------------------------------- [+1,-1] フォルダ一覧: 浮遊するノード
  function pFolders(el) {
    el.innerHTML = '<div class="scroll"></div>';
    const sc = $('.scroll', el);
    head(sc, { en: 'NODE://STACK', jp: 'フォルダ', sub: 'TAP → ENTER · HOLD → EDIT / REORDER', align: 'center', count: S.folders.length });
    const cloud = document.createElement('div');
    cloud.className = 'bubbles';
    S.folders.forEach((f, i) => {
      const apps = f.apps.map((k) => S.byKey.get(k)).filter(Boolean);
      const b = document.createElement('button');
      b.className = 'bubble stg';
      b.innerHTML = `
        <svg viewBox="-50 -50 100 100"><circle class="b-ring" r="46"/><circle class="b-dash" r="41"/><circle class="b-arc" r="49" pathLength="100" style="--off:${(i * 23) % 100}"/></svg>
        <span class="b-no">${pad(i + 1)}</span>
        <span class="b-name">${esc(f.name)}</span>
        <span class="b-mini">${apps.slice(0, 4).map(icon).join('')}</span>
        <span class="b-cnt">${apps.length} APPS</span>`;
      press(b, () => { haptic(); S.folderId = f.id; go('folder'); }, () => folderSheet(f));
      cloud.appendChild(b);
    });
    const nb = document.createElement('button');
    nb.className = 'bubble new stg';
    nb.innerHTML = '<svg viewBox="-50 -50 100 100"><circle class="b-ring" r="46"/></svg><span class="b-name">＋ NEW</span><span class="b-cnt">新しいフォルダ</span>';
    nb.onclick = () => newFolder();
    cloud.appendChild(nb);
    sc.appendChild(cloud);
  }

  // ---------------------------------------------------------------- [+2,-2] フォルダの中身: 軌道上にアプリ
  function pFolder(el) {
    const f = curFolder();
    if (!f) return;
    const apps = f.apps.map((k) => S.byKey.get(k)).filter(Boolean);
    el.innerHTML = '<div class="scroll"></div>';
    const sc = $('.scroll', el);
    head(sc, { en: `NODE://STACK/${pad(S.folders.indexOf(f) + 1)}`, jp: f.name, sub: `${apps.length} APPS · HOLD CENTER → EDIT`, align: 'center' });
    const orbits = [6, 10];
    const inOrbit = apps.slice(0, 16);
    const rest = apps.slice(16);
    let html = '<div class="orbit stg"><div class="o-ring r1"></div><div class="o-ring r2"></div>';
    let idx = 0;
    orbits.forEach((cnt, ri) => {
      const items = inOrbit.slice(idx, idx + cnt); idx += cnt;
      const rad = ri === 0 ? 27 : 43; // % of box
      items.forEach((a, j) => {
        const ang = (j / items.length) * Math.PI * 2 - Math.PI / 2 + ri * 0.3;
        const x = 50 + Math.cos(ang) * rad, y = 50 + Math.sin(ang) * rad;
        html += icoBtn(a, `style="left:${x.toFixed(2)}%;top:${y.toFixed(2)}%;--d:${(idx + j) * 40}ms"`);
      });
    });
    html += `<button class="o-core" id="oCore"><b>${esc(f.name)}</b><small>${apps.length} APPS</small></button></div>`;
    if (rest.length) html += `<div class="sec-h stg">MORE <small>その他</small></div><div class="fgrid stg">${rest.map((a) => icoBtn(a)).join('')}</div>`;
    if (!apps.length) html += '<p class="note stg" style="text-align:center">空のフォルダ — ↓ APPS でアプリを長押し →「フォルダに追加」</p>';
    sc.insertAdjacentHTML('beforeend', html);
    press($('#oCore', sc), null, () => folderSheet(f));
    bindAppButtons(sc);
  }

  // ================================================================ [0,-1] GEO: 位置情報ランチャー（LocationLauncher の移植）
  // 場所にアプリ / URL を紐づけ、その場所の近くにいる時に候補として出す。
  // 位置は ↑ GEO に入った時・RESCAN・登録時にだけ 1 回取得する（常時監視しない）。
  const RADII = [[100, '100m'], [500, '500m'], [1000, '1km'], [0, '∞']]; // 0 = 制限なし
  const GEO_FRESH_MS = 60 * 1000;

  /** 2 点間の距離 [m]（正式なハバーサイン式。元アプリの近似式を置き換え） */
  function distM(a, b) {
    const R = 6371000, rad = Math.PI / 180;
    const dLat = (b.lat - a.lat) * rad, dLng = (b.lng - a.lng) * rad;
    const h = Math.sin(dLat / 2) ** 2 + Math.cos(a.lat * rad) * Math.cos(b.lat * rad) * Math.sin(dLng / 2) ** 2;
    return 2 * R * Math.asin(Math.min(1, Math.sqrt(h)));
  }
  const fmtDist = (m) => (m < 1000 ? `${Math.round(m)}m` : `${(m / 1000).toFixed(m < 10000 ? 1 : 0)}km`);
  const hostOf = (u) => { try { return new URL(u).host; } catch { return u; } };
  const placeApp = (p) => (p.kind === 'app' ? (S.byKey.get(p.key) || S.apps.find((a) => a.pkg === p.pkg)) : null);
  const placeLabel = (p) => p.memo || (p.kind === 'url' ? (p.title || hostOf(p.url)) : (placeApp(p)?.label || p.label));
  const glyph = (t) => `<span class="glyph">${esc([...String(t || '?')][0].toUpperCase())}</span>`;
  function placeIcon(p) {
    if (p.kind === 'app') { const a = placeApp(p); return a ? icon(a) : glyph(p.label); }
    return `<img src="${esc(Bridge.faviconUrl(p))}" data-fallback="${esc((hostOf(p.url)[0] || '?').toUpperCase())}" alt="">`;
  }
  // favicon が無い時は頭文字のグリフに差し替え
  function fixImgs(root) {
    root.querySelectorAll('img[data-fallback]').forEach((img) => {
      const swap = () => { const s = document.createElement('span'); s.className = 'glyph'; s.textContent = img.dataset.fallback; img.replaceWith(s); };
      if (img.complete && !img.naturalWidth) swap(); else img.addEventListener('error', swap, { once: true });
    });
  }
  const geoErr = (e) => ({ denied: '位置情報が許可されていません', disabled: '端末の位置情報が OFF です' }[e] || '現在地を取得できませんでした');

  function requestLocation(force) {
    if (S.geo.state === 'locating') return;
    if (!force && S.geo.loc && Date.now() - S.geo.at < GEO_FRESH_MS) return;
    Bridge.fetchLocation();
  }
  /** 新しい現在地が必要な処理（登録など）。古ければ取り直してから実行 */
  function withLocation(fn) {
    if (S.geo.loc && Date.now() - S.geo.at < GEO_FRESH_MS) return fn(S.geo.loc);
    toast('現在地を取得中…');
    S.geoWaiters.push(fn);
    requestLocation(true);
  }
  function onLocation(e) {
    if (e.state === 'locating') S.geo.state = 'locating';
    else if (e.state === 'ok') {
      S.geo = { state: 'ok', loc: { lat: e.lat, lng: e.lng, acc: e.acc }, at: Date.now(), stale: !!e.stale, error: '' };
      logEv('GEO_FIX', `±${Math.round(e.acc)}m`);
      S.geoWaiters.splice(0).forEach((f) => f(S.geo.loc));
    } else {
      S.geo.state = 'error'; S.geo.error = e.error;
      S.geoWaiters.length = 0;
      toast(geoErr(e.error)); logEv('GEO_FAIL', e.error);
    }
    if (S.screen === 'geo' || S.screen === 'places') refresh();
  }

  /** 現在地から半径内の登録（近い順、同じアプリ / URL は一番近い 1 件だけ） */
  function nearbyPlaces() {
    if (!S.geo.loc) return [];
    const R = S.geoRadius || Infinity;
    const seen = new Set();
    return S.places
      .map((p) => ({ p, d: distM(S.geo.loc, p) }))
      .filter((x) => x.d <= R && (x.p.kind === 'url' || placeApp(x.p)))
      .sort((a, b) => a.d - b.d)
      .filter((x) => { const k = x.p.kind === 'url' ? x.p.url : x.p.pkg; if (seen.has(k)) return false; seen.add(k); return true; });
  }
  /** よく使う（登録回数の多い）アプリのうち、近くに無いもの */
  function geoSuggestions(near) {
    const counts = {};
    S.places.forEach((p) => { if (p.kind === 'app') counts[p.pkg] = (counts[p.pkg] || 0) + 1; });
    const nearPkgs = new Set(near.map((x) => x.p.pkg));
    return Object.entries(counts).filter(([pkg]) => !nearPkgs.has(pkg))
      .sort((a, b) => b[1] - a[1]).slice(0, 5)
      .map(([pkg]) => S.apps.find((a) => a.pkg === pkg)).filter(Boolean);
  }

  function savePlace(base, loc) {
    const p = {
      id: 'p' + Date.now().toString(36) + Math.random().toString(36).slice(2, 5),
      lat: loc.lat, lng: loc.lng, acc: loc.acc, uses: 0, lastUsed: 0, created: Date.now(), memo: '', ...base,
    };
    S.places.push(p); save('places');
    if (p.kind === 'url') Bridge.fetchFavicon(p.id, p.url);
    haptic('confirm'); logEv('GEO_REG', placeLabel(p));
    toast(`${placeLabel(p)} を現在地に登録しました`);
    if (S.screen === 'geo' || S.screen === 'places') refresh();
  }
  function registerApp(a, memo = '') {
    withLocation((loc) => savePlace({ kind: 'app', key: keyOf(a), pkg: a.pkg, label: a.label, memo }, loc));
  }
  function memoSheet(a) {
    openSheet({
      title: a.label, sub: '現在地に登録', img: Bridge.iconUrl(a),
      body: (b) => {
        const inp = document.createElement('input'); inp.placeholder = 'メモ（任意: 例 駅前店）'; inp.maxLength = 40;
        b.appendChild(inp);
        act(b, '現在地で登録', 'SAVE', () => { closeSheet(); registerApp(a, inp.value.trim()); });
      },
    });
  }
  /** 「＋登録」/ 共有からの登録シート。mode: app | url */
  function registerSheet(mode = 'app', pre = {}) {
    openSheet({
      title: '現在地に登録', sub: S.geo.loc ? `${S.geo.loc.lat.toFixed(5)}, ${S.geo.loc.lng.toFixed(5)}` : 'LOCATION WILL BE FETCHED',
      body: (b) => {
        b.insertAdjacentHTML('beforeend', `<div class="seg" id="rgMode"><button data-v="app" class="${mode === 'app' ? 'on' : ''}">APP</button><button data-v="url" class="${mode === 'url' ? 'on' : ''}">URL</button></div><div id="rgBody" class="rg-body"></div>`);
        b.querySelectorAll('#rgMode button').forEach((x) => (x.onclick = () => registerSheet(x.dataset.v, pre)));
        const box = $('#rgBody', b);
        if (mode === 'app') {
          box.innerHTML = '<input id="rgQ" placeholder="アプリを検索" autocomplete="off"><div class="pick-list" id="rgList"></div>';
          const fill = () => {
            const q = $('#rgQ', box).value.trim().toLowerCase();
            const list = S.apps.filter((a) => !q || a.label.toLowerCase().includes(q) || a.pkg.includes(q)).slice(0, 80);
            $('#rgList', box).innerHTML = list.map((a) => `<button class="pick" data-k="${esc(keyOf(a))}">${icon(a)}<span>${esc(a.label)}</span></button>`).join('');
            $('#rgList', box).querySelectorAll('.pick').forEach((el) => (el.onclick = () => memoSheet(S.byKey.get(el.dataset.k))));
          };
          $('#rgQ', box).oninput = fill;
          fill();
        } else {
          box.innerHTML = `<input id="rgUrl" placeholder="https://..." value="${esc(pre.url || '')}" autocomplete="off"><input id="rgName" placeholder="名前（例: ○○の会員証）" value="${esc(pre.title || '')}" maxlength="40">`;
          act(box, '現在地で登録', 'SAVE', () => {
            const url = $('#rgUrl', box).value.trim();
            if (!/^https?:\/\//i.test(url)) return toast('http(s):// から始まる URL を入力してください');
            const title = $('#rgName', box).value.trim() || hostOf(url);
            closeSheet();
            withLocation((loc) => savePlace({ kind: 'url', url, title }, loc));
          });
        }
      },
    });
  }
  function placeSheet(p) {
    const d = S.geo.loc ? fmtDist(distM(S.geo.loc, p)) : '--';
    const a = placeApp(p);
    openSheet({
      title: placeLabel(p), sub: `${p.kind === 'url' ? hostOf(p.url) : p.pkg} · ${d} · ${p.uses || 0}回`,
      img: p.kind === 'url' ? Bridge.faviconUrl(p) : (a ? Bridge.iconUrl(a) : ''),
      body: (b) => {
        act(b, '起動', 'LAUNCH', () => { closeSheet(); launchPlace(p); });
        act(b, 'メモを編集', 'MEMO', () => openSheet({
          title: 'メモを編集', sub: placeLabel(p),
          body: (b2) => {
            const inp = document.createElement('input'); inp.value = p.memo || ''; inp.maxLength = 40; b2.appendChild(inp);
            act(b2, '保存', 'SAVE', () => { p.memo = inp.value.trim(); save('places'); closeSheet(); refresh(); });
          },
        }));
        act(b, '地図で確認', 'MAP', () => { closeSheet(); Bridge.openUrl(`https://maps.google.com/maps?q=${p.lat},${p.lng}`); });
        act(b, 'この登録を削除', 'DELETE', () => {
          S.places = S.places.filter((x) => x !== p); save('places');
          if (p.kind === 'url') Bridge.deleteFavicon(p.id);
          closeSheet(); refresh(); logEv('GEO_DEL', placeLabel(p));
        }, 'red');
      },
    });
  }
  function launchPlace(p) {
    p.uses = (p.uses || 0) + 1; p.lastUsed = Date.now(); save('places'); // 元アプリでは増えていなかった使用回数
    if (p.kind === 'url') { haptic('confirm'); logEv('URL_OPEN', hostOf(p.url)); Bridge.openUrl(p.url); }
    else { const a = placeApp(p); if (a) launch(a); else toast('アプリが見つかりません'); }
  }
  function placeRow(p, dist) {
    return `<button class="row" data-id="${esc(p.id)}"><span class="lab"><b>${dist}</b><small>${p.kind === 'url' ? 'URL' : 'APP'} · ${p.uses || 0}回</small></span>
      <span class="body">${placeIcon(p)}<span class="txt"><div class="name">${esc(placeLabel(p))}</div><div class="pkg">${esc(p.kind === 'url' ? p.url : (p.memo ? (placeApp(p)?.label || p.label) : p.pkg))}</div></span><span class="arrow">▶</span></span></button>`;
  }

  /**
   * レーダー上の配置。方角と距離で置いた後、近すぎる点どうしをまとめ、
   * まとまり（同じ店に複数登録など）は中心のまわりに輪の形で散らして重ならないようにする。
   */
  function radarPoints(list, loc, R) {
    const raw = list.map(({ p, d }) => {
      const dx = (p.lng - loc.lng) * Math.cos(loc.lat * Math.PI / 180) * 111320;
      const dy = (p.lat - loc.lat) * 110540;
      const r = Math.min(1, d / R) * 40, ang = Math.atan2(dy, dx);
      return { p, d, x: 50 + Math.cos(ang) * r, y: 50 - Math.sin(ang) * r };
    });
    const NEAR = 15; // % 以内は同じまとまり
    const groups = [];
    raw.forEach((pt) => {
      const g = groups.find((gr) => Math.hypot(gr.x - pt.x, gr.y - pt.y) < NEAR);
      if (g) { g.items.push(pt); g.x = g.items.reduce((s, i) => s + i.x, 0) / g.items.length; g.y = g.items.reduce((s, i) => s + i.y, 0) / g.items.length; }
      else groups.push({ x: pt.x, y: pt.y, items: [pt] });
    });
    // まとまりごとに配置を決める（単独はそのまま / 複数は輪の形）
    const nodes = [], decor = [];
    groups.forEach((gr) => {
      const n = gr.items.length;
      if (n === 1) { nodes.push({ ...gr.items[0], mini: false }); return; }
      const ring = Math.min(32, 10 + n * 2.6);
      let cx = gr.x, cy = gr.y;
      const off = Math.hypot(cx - 50, cy - 50);
      if (off + ring > 44) { const k = Math.max(0, 44 - ring) / (off || 1); cx = 50 + (cx - 50) * k; cy = 50 + (cy - 50) * k; }
      decor.push(`<span class="geo-ring" style="left:${cx.toFixed(1)}%;top:${cy.toFixed(1)}%;width:${(ring * 2).toFixed(1)}%;height:${(ring * 2).toFixed(1)}%"></span>`);
      // 中心（自分の位置）と重なる時は件数表示を出さない
      if (Math.hypot(cx - 50, cy - 50) > 8) decor.push(`<span class="geo-cnt" style="left:${cx.toFixed(1)}%;top:${cy.toFixed(1)}%">${n}<small>${fmtDist(Math.min(...gr.items.map((i) => i.d)))}</small></span>`);
      gr.items.forEach((it, i) => {
        const a = (i / n) * Math.PI * 2 - Math.PI / 2;
        nodes.push({ ...it, x: cx + Math.cos(a) * ring, y: cy + Math.sin(a) * ring, mini: true, i });
      });
    });
    // それでも近すぎる点どうしを少しずつ押し離す（レーダーの円の内側に収める）
    const MIN = 18; // アイコン＋ラベル 1 個分の間隔（% ）
    for (let it = 0; it < 30; it++) {
      let moved = false;
      for (let i = 0; i < nodes.length; i++) for (let j = i + 1; j < nodes.length; j++) {
        const A = nodes[i], B = nodes[j];
        let dx = B.x - A.x, dy = B.y - A.y, dd = Math.hypot(dx, dy);
        if (dd >= MIN) continue;
        if (dd < 0.01) { dx = Math.cos(i + j); dy = Math.sin(i + j); dd = 1; }
        const push = (MIN - dd) / 2;
        A.x -= dx / dd * push; A.y -= dy / dd * push; B.x += dx / dd * push; B.y += dy / dd * push;
        moved = true;
      }
      nodes.forEach((n) => { const o = Math.hypot(n.x - 50, n.y - 50); if (o > 45) { n.x = 50 + (n.x - 50) * 45 / o; n.y = 50 + (n.y - 50) * 45 / o; } });
      if (!moved) break;
    }
    let html = decor.join('');
    nodes.forEach(({ p, d, x, y, mini, i }) => {
      html += `<button class="geo-pt${mini ? ' mini' : ''}" data-id="${esc(p.id)}" style="left:${x.toFixed(1)}%;top:${y.toFixed(1)}%${mini ? `;animation-delay:${0.35 + i * 0.04}s` : ''}">${placeIcon(p)}<span>${esc(placeLabel(p))}</span>${mini ? '' : `<small>${fmtDist(d)}</small>`}</button>`;
    });
    return html;
  }

  function pGeo(el) {
    const g = S.geo, near = nearbyPlaces(), sug = geoSuggestions(near);
    const R = S.geoRadius || Math.max(500, ...near.map((x) => x.d)) * 1.1;
    el.innerHTML = '<div class="scroll"></div>';
    const sc = $('.scroll', el);
    const sub = g.state === 'locating' ? 'LOCATING…'
      : g.loc ? `${g.loc.lat.toFixed(5)}, ${g.loc.lng.toFixed(5)} · ±${Math.round(g.loc.acc)}m${g.stale ? ' · CACHED' : ''}`
      : g.state === 'error' ? 'NO FIX — ' + geoErr(g.error) : 'STANDBY';
    head(sc, { en: 'NODE://GEO', jp: '現在地', sub, align: 'center', count: g.loc ? near.length : null });

    // レーダー: 中心が自分、登録地点を方角と距離で配置
    const pts = g.loc ? radarPoints(near.slice(0, 24), g.loc, R) : '';
    sc.insertAdjacentHTML('beforeend', `
      <div class="geo-radar stg ${g.state === 'locating' ? 'locating' : ''} ${g.loc ? '' : 'nofix'}">
        <div class="gr r1"></div><div class="gr r2"></div><div class="gr r3"></div>
        <div class="geo-you"></div>${pts}
        <div class="geo-scale">${g.loc ? 'R ' + fmtDist(R) : (g.state === 'locating' ? 'SCANNING…' : '')}</div>
      </div>
      <div class="geo-ctl stg">
        <button class="seg-btn" id="gScan">⟳ RESCAN</button>
        <div class="seg" id="gRad">${RADII.map(([v, l]) => `<button data-v="${v}" class="${S.geoRadius === v ? 'on' : ''}">${l}</button>`).join('')}</div>
        <button class="seg-btn" id="gAdd">＋ 登録</button>
      </div>`);
    if (g.loc) {
      if (!near.length) sc.insertAdjacentHTML('beforeend', '<p class="note stg geo-empty">この周辺（半径内）に登録はありません —「＋ 登録」で現在地に紐づけられます</p>');
      if (sug.length) {
        sc.insertAdjacentHTML('beforeend', `<div class="sec-h stg">SUGGEST <small>よく使う — タップでここにも登録</small></div>
          <div class="strip stg" id="gSug">${sug.map((a) => icoBtn(a)).join('')}</div>`);
      }
    }

    $('#gScan', sc).onclick = () => { haptic(); requestLocation(true); };
    $('#gAdd', sc).onclick = () => { haptic(); registerSheet('app'); };
    sc.querySelectorAll('#gRad button').forEach((b) => (b.onclick = () => { S.geoRadius = +b.dataset.v; save('geoRadius'); haptic(); refresh(); }));
    sc.querySelectorAll('[data-id]').forEach((b) => {
      const p = S.places.find((x) => x.id === b.dataset.id);
      if (p) press(b, () => launchPlace(p), () => placeSheet(p));
    });
    sc.querySelectorAll('#gSug [data-k]').forEach((b) => {
      const a = S.byKey.get(b.dataset.k);
      press(b, () => openSheet({
        title: a.label, sub: 'よく使うアプリ', img: Bridge.iconUrl(a),
        body: (bd) => {
          act(bd, 'この場所にも登録', 'REGISTER HERE', () => { closeSheet(); registerApp(a); });
          act(bd, '起動', 'LAUNCH', () => { closeSheet(); launch(a); });
        },
      }));
    });
    fixImgs(sc);
  }


  // ---------------------------------------------------------------- [0,-2] 登録地点の管理
  const PLACE_SORTS = [['near', '近い順'], ['new', '新しい順'], ['uses', 'よく使う順']];
  function pPlaces(el) {
    const g = S.geo;
    el.innerHTML = '<div class="scroll"></div>';
    const sc = $('.scroll', el);
    head(sc, { en: 'NODE://GEO/PLACES', jp: '登録地点', sub: 'TAP → EDIT · 全地点の登録を管理', count: S.places.length });
    S.placeSort ||= 'near';
    sc.insertAdjacentHTML('beforeend', `
      <div class="search stg"><input id="pq" type="search" placeholder="名前・メモ・URL で絞り込み" value="${esc(S.placeQuery || '')}" autocomplete="off"><span class="count" id="pqc"></span></div>
      <div class="geo-ctl stg" style="justify-content:flex-start">
        <div class="seg" id="pSort">${PLACE_SORTS.map(([v, l]) => `<button data-v="${v}" class="${S.placeSort === v ? 'on' : ''}">${l}</button>`).join('')}</div>
        <button class="seg-btn" id="pAdd">＋ 登録</button>
      </div>
      <div class="rows stg" id="pRows"></div>`);
    const fill = () => {
      const q = (S.placeQuery || '').trim().toLowerCase();
      let list = S.places.filter((p) => !q || [placeLabel(p), p.memo, p.url, p.pkg, p.label].some((v) => String(v || '').toLowerCase().includes(q)));
      const dist = (p) => (g.loc ? distM(g.loc, p) : Infinity);
      if (S.placeSort === 'near' && g.loc) list.sort((a, b) => dist(a) - dist(b));
      else if (S.placeSort === 'uses') list.sort((a, b) => (b.uses || 0) - (a.uses || 0) || b.created - a.created);
      else list.sort((a, b) => b.created - a.created);
      $('#pqc', sc).textContent = `${list.length}/${S.places.length}`;
      const box = $('#pRows', sc);
      box.innerHTML = list.length ? list.map((p) => placeRow(p, g.loc ? fmtDist(dist(p)) : '--')).join('')
        : '<p class="note">まだ登録がありません。↓ GEO の「＋ 登録」、アプリの長押し →「現在地に登録」、他アプリの共有 →「現在地に登録」から追加できます</p>';
      box.querySelectorAll('[data-id]').forEach((b) => {
        const p = S.places.find((x) => x.id === b.dataset.id);
        if (p) press(b, () => { haptic(); placeSheet(p); }, () => placeSheet(p));
      });
      fixImgs(box);
    };
    $('#pq', sc).addEventListener('input', (e) => { S.placeQuery = e.target.value; fill(); });
    sc.querySelectorAll('#pSort button').forEach((b) => (b.onclick = () => {
      S.placeSort = b.dataset.v; haptic();
      sc.querySelectorAll('#pSort button').forEach((x) => x.classList.toggle('on', x === b));
      fill();
    }));
    $('#pAdd', sc).onclick = () => { haptic(); registerSheet('app'); };
    if (!g.loc && S.placeSort === 'near') $('#pqc', sc).title = '現在地未取得';
    fill();
  }

  function escapeToStock() {
    haptic('long');
    logEv('ESCAPE', 'SAFE_MODE');
    Bridge.openSafeMode();
  }

  // ---------------------------------------------------------------- ドック（並べ替え対応）
  function renderDock() {
    const apps = S.dock.map((k) => S.byKey.get(k)).filter(Boolean);
    const d = $('#dock');
    d.classList.toggle('edit', S.dockEdit);
    d.innerHTML = apps.length ? apps.map((a) => icoBtn(a)).join('') : '<span class="empty">長押し → 「ドックに追加」</span>';
    if (S.dockEdit) {
      d.insertAdjacentHTML('beforeend', '<button class="dock-done">DONE</button>');
      $('.dock-done', d).onclick = () => setDockEdit(false);
      d.querySelectorAll('[data-k]').forEach(bindDockDrag);
    } else bindAppButtons(d);
  }
  function setDockEdit(on) {
    S.dockEdit = on;
    renderDock();
    if (on) { toast('ドラッグで並べ替え → DONE'); logEv('DOCK_EDIT', 'ON'); }
  }
  function bindDockDrag(el) {
    const dock = $('#dock');
    let startX = 0, dragging = false;
    el.addEventListener('pointerdown', (e) => {
      dragging = true; startX = e.clientX;
      el.setPointerCapture(e.pointerId);
      el.classList.add('dragging'); haptic();
    });
    el.addEventListener('pointermove', (e) => {
      if (!dragging) return;
      let dx = e.clientX - startX;
      const next = el.nextElementSibling?.dataset?.k ? el.nextElementSibling : null;
      const prev = el.previousElementSibling?.dataset?.k ? el.previousElementSibling : null;
      if (next && dx > (next.offsetLeft - el.offsetLeft) / 2) {
        const slot = next.offsetLeft - el.offsetLeft;
        dock.insertBefore(next, el); startX += slot; dx -= slot; haptic();
      } else if (prev && dx < -(el.offsetLeft - prev.offsetLeft) / 2) {
        const slot = el.offsetLeft - prev.offsetLeft;
        dock.insertBefore(el, prev); startX -= slot; dx += slot; haptic();
      }
      el.style.transform = `translateX(${dx}px) scale(1.15)`;
    });
    const end = () => {
      if (!dragging) return;
      dragging = false;
      el.classList.remove('dragging');
      el.style.transform = '';
      S.dock = [...dock.querySelectorAll('[data-k]')].map((c) => c.dataset.k);
      save('dock');
    };
    el.addEventListener('pointerup', end);
    el.addEventListener('pointercancel', end);
    el.addEventListener('click', (e) => e.preventDefault());
  }


  // ---------------------------------------------------------------- 端末情報・時計
  function refreshDevice() {
    S.device = Bridge.getDeviceInfo();

  }
  const DOW = ['SUN', 'MON', 'TUE', 'WED', 'THU', 'FRI', 'SAT'];
  function tickClock() {
    const d = new Date();
    if (d.getSeconds() === 0) renderNotifs();
    const hc = S.page && S.page.querySelector('.hc-t');
    if (hc) hc.innerHTML = `${pad(d.getHours())}<i>:</i>${pad(d.getMinutes())}`;
    const setT = (id, t) => { const e = S.page && S.page.querySelector(id); if (e && e.textContent !== t) e.textContent = t; };
    setT('#dY', String(d.getFullYear())); setT('#dMD', `${pad(d.getMonth() + 1)}/${pad(d.getDate())}`); setT('#dW', DOW[d.getDay()]);
  }

  function buildTicks() {
    let s = '';
    for (let i = 0; i < 72; i++) {
      const a = (i / 72) * Math.PI * 2, l = i % 6 === 0 ? 26 : 10;
      s += `<line x1="${(Math.cos(a) * 440).toFixed(1)}" y1="${(Math.sin(a) * 440).toFixed(1)}" x2="${(Math.cos(a) * (440 + l)).toFixed(1)}" y2="${(Math.sin(a) * (440 + l)).toFixed(1)}"/>`;
    }
    $('#ticks').innerHTML = s;
  }

  // ---------------------------------------------------------------- ジェスチャ: 地図を引っ張って隣のノードへ
  function bindGestures() {
    let sx = 0, sy = 0, st = 0, edge = false, onTop = false, blocked = false, startEl = null;
    let mode = null, target = null, tdir = null, drag = [0, 0];
    const sheetOpen = () => !$('#sheet').classList.contains('hidden');
    const dir8 = (dx, dy) => {
      const sec = Math.round(Math.atan2(dy, dx) / (Math.PI / 4));
      return [Math.round(Math.cos(sec * Math.PI / 4)), Math.round(Math.sin(sec * Math.PI / 4))];
    };
    const hot = (key) => $('#links').querySelectorAll('.link').forEach((l) => l.classList.toggle('hot', l.dataset.dir === key));

    addEventListener('touchstart', (e) => {
      const t = e.touches[0]; sx = t.clientX; sy = t.clientY; st = Date.now(); startEl = e.target;
      edge = sx < 22; onTop = !!e.target.closest('#addr') || sy < 60;
      const hs = e.target.closest('.strip, .filters');
      blocked = !!e.target.closest('.seg, input, #rootMenu, #sheet, #dock.edit') || (!!hs && hs.scrollWidth > hs.clientWidth + 2);
      mode = null; target = null; drag = [0, 0];
    }, { passive: true });

    addEventListener('touchmove', (e) => {
      const t = e.touches[0], dx = t.clientX - sx, dy = t.clientY - sy;
      if (mode === null && Math.hypot(dx, dy) > 12) {
        mode = 'none';
        if (!blocked && !sheetOpen() && S.page) {
          // 斜めに振れても、大きい方の軸（上下 or 左右）として扱う
          const [fx, fy] = Math.abs(dx) > Math.abs(dy) ? [Math.sign(dx), 0] : [0, Math.sign(dy)];
          let cx = -fx, cy = -fy;                     // 指と逆方向へカメラが進む
          let nb = neighbor(S.screen, cx, cy);
          if (!nb && cy === 0) {
            // 横スワイプは、その側にある斜めのノードへ（指の傾きに近い方を優先）
            for (const vy of dy < 0 ? [1, -1] : [-1, 1]) {
              nb = neighbor(S.screen, cx, vy);
              if (nb) { cy = vy; break; }
            }
          }
          if (nb) {
            let ok = true;
            if (fx === 0) { // 縦方向はスクロールと競合するので端にいる時だけ
              const sc = startEl?.closest?.('.nscroll') || S.page.querySelector('.scroll') || S.page;
              if (sc.scrollHeight > sc.clientHeight + 2) {
                ok = fy > 0 ? sc.scrollTop <= 0 : sc.scrollTop + sc.clientHeight >= sc.scrollHeight - 2;
              }
            }
            if (ok) { mode = 'pan'; target = nb; tdir = `${cx},${cy}`; hot(tdir); }
          }
        }
      }
      if (mode !== 'pan') return;
      e.preventDefault();
      // 進む方向の軸だけ指について動く
      drag = tdir.startsWith('0,') ? [0, dy * 0.85] : [dx * 0.85, 0];
      S.page.classList.add('dragging');
      S.page.style.transform = `translate(${drag[0]}px, ${drag[1]}px)`;
    }, { passive: false });

    addEventListener('touchend', (e) => {
      const t = e.changedTouches[0], dx = t.clientX - sx, dy = t.clientY - sy, dt = Date.now() - st;
      if (mode === 'pan') {
        hot(null);
        const page = S.page;
        page.classList.remove('dragging');
        const dist = Math.hypot(dx, dy);
        const fling = dist > 30 && dist / Math.max(dt, 1) > 0.5;
        if (dist > 90 || fling) {
          go(target, { fromPx: drag });
        } else {
          page.classList.add('snap');
          page.style.transform = ''; page.style.opacity = '';
          setTimeout(() => page.classList.remove('snap'), 300);
        }
        mode = null;
        return;
      }
      if (dt > 600) return;
      if (onTop && dy > 50 && Math.abs(dx) < 50) { Bridge.expandNotifications(); logEv('SHADE', 'OPEN'); }
    }, { passive: true });
  }

  // ---------------------------------------------------------------- ネイティブイベント
  function bindNative() {
    NativeEvents.on('insets', (i) => {
      const r = document.documentElement.style;
      r.setProperty('--sat', (i.top || 0) + 'px');
      r.setProperty('--sab', (i.bottom || 0) + 'px');
    });
    NativeEvents.on('battery', (b) => {
      if (!S.device) return;
      const was = S.device.battery?.charging;
      S.device.battery = b;
      if (was !== undefined && was !== b.charging) logEv(b.charging ? 'POWER_IN' : 'POWER_OUT', b.plugged);
    });
    NativeEvents.on('apps', (e) => {
      logEv('PKG_' + (e.action || 'CHANGED').replace('PACKAGE_', ''), e.pkg || '');
      loadApps(); renderDock(); refresh();
    });
    NativeEvents.on('visibility', ({ visible }) => {
      document.body.classList.toggle('paused', !visible);
      if (visible) {
        document.body.classList.remove('launching');
        if (S.screen === 'geo') requestLocation(false);
        BG.start(); refreshDevice(); tickClock(); loadNotifs();
        if (S.screen === 'overview' || S.screen === 'device') refresh();
      } else BG.stop();
    });
    NativeEvents.on('location', onLocation);
    NativeEvents.on('notifs', () => { loadNotifs(); renderNotifs(); });
    NativeEvents.on('favicon', () => { if (S.screen === 'geo' || S.screen === 'places') refresh(); });
    // 他アプリの共有から URL を受け取った → GEO へ移動して URL 登録シートを開く
    NativeEvents.on('share', ({ text, subject }) => {
      const m = String(text || '').match(/https?:\/\/\S+/);
      if (!m) return toast('URL が見つかりませんでした');
      closeSheet();
      go('geo');
      registerSheet('url', { url: m[0], title: subject || '' });
    });
    NativeEvents.on('screen', ({ on }) => { if (!on) BG.stop(); });
    NativeEvents.on('back', () => {
      if (!$('#sheet').classList.contains('hidden')) return closeSheet();
      if (S.dockEdit) return setDockEdit(false);
      const p = NODES[S.screen]?.parent;
      if (p) go(p);
    });
    NativeEvents.on('home', () => {
      closeSheet(); if (S.dockEdit) setDockEdit(false); S.query = '';
      if (S.screen !== 'overview') go('overview');
    });
  }

  // ---------------------------------------------------------------- 起動
  function boot() {
    window.UI = { toast };
    document.body.classList.add('booting');
    load();
    buildTicks();
    BG.quality = S.fx;
    BG.init($('#bg'));
    applyTheme(S.theme);
    bindNative();
    bindGestures();

    // アドレスバー: タップで概要へ / 長押しでセーフモード（脱出経路）
    press($('#addr'), () => { haptic(); if (S.screen !== 'overview') go('overview'); }, escapeToStock);
    $('#sheet').addEventListener('click', (e) => { if (e.target.id === 'sheet') closeSheet(); });

    // PC 確認用: 矢印キー / テンキー配置 (7=↖ 9=↗ 2=↓ 8=↑ 1=↙ 3=↘)
    const KEYS = { ArrowUp: [0, -1], ArrowDown: [0, 1], ArrowLeft: [-1, 0], ArrowRight: [1, 0], 7: [-1, -1], 9: [1, -1], 1: [-1, 1], 3: [1, 1], 8: [0, -1], 2: [0, 1], q: [-1, -1], e: [1, -1], z: [-1, 1], c: [1, 1] };
    addEventListener('keydown', (e) => {
      if (e.target.closest && e.target.closest('input')) return;
      const v = KEYS[e.key]; if (!v) return;
      const nb = neighbor(S.screen, v[0], v[1]);
      if (nb) go(nb);
    });

    loadApps();
    refreshDevice();
    loadNotifs();
    tickClock();
    setInterval(() => { if (!document.body.classList.contains('paused')) tickClock(); }, 1000);
    setInterval(() => {
      if (document.body.classList.contains('paused')) return;
      refreshDevice();
    }, 15000);

    renderDock();
    go('overview', { silent: true });
    logEv('BOOT', Bridge.isNative ? 'NATIVE' : 'MOCK');
    logEv('APPS_LOADED', String(S.apps.length));
    requestAnimationFrame(() => document.body.classList.remove('booting'));
    Bridge.ready();
  }

  try { boot(); }
  catch (e) {
    console.error(e);
    Bridge.log('BOOT FAILED ' + e);
    document.body.innerHTML = `<div style="padding:40px 20px;font-family:monospace;background:#fff;color:#000;height:100%">
      <h2>UI BOOT FAILED</h2><pre style="white-space:pre-wrap">${esc(e.stack || e)}</pre>
      <button onclick="Bridge.openSafeMode()" style="padding:14px;background:#e2483a;color:#fff;border:0;font-weight:bold;width:100%">SAFE MODE / 普段のランチャーに戻す</button></div>`;
  }
})();
