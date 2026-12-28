'use strict';
const $ = id => document.getElementById(id);
const store = { get(k, d) { try { return JSON.parse(localStorage.getItem(k)) ?? d; } catch { return d; } }, set(k, v) { try { localStorage.setItem(k, JSON.stringify(v)); } catch {} } };

const view = store.get('vue', [46.8, 8.2, 8]);
const map = L.map('map', { zoomControl: false }).setView([view[0], view[1]], view[2]);
map.attributionControl.setPrefix(false).setPosition('topright');
L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', { maxZoom: 19, attribution: '© <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>' }).addTo(map);
map.on('moveend', () => { const c = map.getCenter(); store.set('vue', [c.lat, c.lng, map.getZoom()]); });

let st = null;                 // dernier état reçu du téléphone
let mode = 'point';
let points = [];               // points posés par l'utilisateur
let path = null;               // ligne à suivre [[lat, lng], ...]
let warning = '';
let job = null;
let centered = false;
let speedHeld = false;
let follow = true;             // coupé dès que l'utilisateur déplace la carte lui-même
let busy = false;              // recherche de la route en cours
let legSeen = -1;
let upd = null;                // état des mises à jour

const icon = (cls, size) => L.divIcon({ className: cls, iconSize: [size, size] });
const layer = L.layerGroup().addTo(map);
const me = L.marker([0, 0], { icon: icon('me', 26), zIndexOffset: 1000, interactive: false });
const casing = L.polyline([], { color: '#16191c', weight: 9, interactive: false }).addTo(map);
const line = L.polyline([], { color: '#ffc400', weight: 5, interactive: false }).addTo(map);

const kmh = () => +$('speed').value;
const walking = () => st?.active && st.mode === 'walk';
const ready = () => st && st.loc && st.dev && st.mock;
const num = (v, d) => v.toLocaleString('fr-CH', { minimumFractionDigits: d, maximumFractionDigits: d });
const dist = m => m < 1000 ? Math.round(m / 10) * 10 + ' m' : num(m / 1000, 1) + ' km';
const time = m => minutes(m / kmh() * 3.6);
const minutes = s => {
  const min = Math.max(1, Math.round(s / 60));
  return min < 60 ? min + ' min' : Math.floor(min / 60) + ' h ' + String(min % 60).padStart(2, '0');
};
const length = p => p.reduce((s, q, i) => i ? s + map.distance(p[i - 1], q) : 0, 0);

function addPoint(ll) {
  const p = [ll.lat, L.Util.wrapNum(ll.lng, [-180, 180], true)];
  if (mode === 'point') points = [p]; else points.push(p);
  changed();
}

function changed() { drawPoints(); route(); render(); }

function drawPoints() {
  layer.clearLayers();
  if (walking()) return;
  points.forEach((p, i) => {
    const cls = mode === 'point' ? 'pt solo' : i && i === points.length - 1 ? 'pt end' : 'pt';
    L.marker(p, { icon: icon(cls, 24), draggable: true, autoPan: true })
      .on('dragend', e => { const l = e.target.getLatLng(); points[i] = [l.lat, L.Util.wrapNum(l.lng, [-180, 180], true)]; changed(); })
      .addTo(layer);
  });
}

function show(p) { line.setLatLngs(p || []); casing.setLatLngs(p || []); }

async function route() {
  job?.abort();
  job = null; path = null; warning = '';
  if (mode !== 'route' || points.length < 2) { show(null); return; }
  const straight = points.slice();
  if (!$('follow').checked) { path = straight; show(path); return; }
  show(null);
  const mine = job = new AbortController();
  const timer = setTimeout(() => mine.abort('lent'), 12000);
  try {
    const coords = points.map(p => p[1].toFixed(6) + ',' + p[0].toFixed(6)).join(';');
    const r = await fetch('https://routing.openstreetmap.de/routed-foot/route/v1/foot/' + coords + '?overview=full&geometries=geojson', { signal: mine.signal });
    const d = await r.json();
    if (d.code !== 'Ok') throw new Error(d.code);
    if (job !== mine) return;
    path = [points[0], ...d.routes[0].geometry.coordinates.map(c => [c[1], c[0]]), points[points.length - 1]];
  } catch {
    if (job !== mine) return;
    path = straight;
    warning = 'Chemin introuvable pour le moment : le trajet est en ligne droite.';
  } finally { clearTimeout(timer); }
  job = null;
  show(path);
  render();
}

function render() {
  if (!st) return;
  const ok = ready(), walk = walking();
  $('setup').hidden = ok || st.active;
  $('live').hidden = !st.active;
  $('editor').hidden = $('editorActions').hidden = !ok || walk;
  $('speedBox').hidden = !(walk && !st.car || !walk && ok && mode === 'route' && points.length > 1);
  if (!ok && !st.active) steps();

  const errors = {
    reglage: 'Android a refusé la position fictive. Vérifie que Walk for Me est bien choisie dans les options pour les développeurs.',
    demarrage: 'La position fictive n’a pas pu démarrer. Réessaie.',
    coupe: 'La position fictive n’a pas pu reprendre : ton téléphone utilise de nouveau ta vraie position.'
  };
  const msg = errors[st.error] || (!walk && ok ? warning : '');
  $('alert').textContent = msg; $('alert').hidden = !msg;

  $('speed').style.setProperty('--v', (kmh() - 1) / 11 * 100 + '%');
  $('speedOut').textContent = num(kmh(), kmh() % 1 ? 1 : 0) + ' km/h';
  document.querySelectorAll('[data-mode]').forEach(b => b.setAttribute('aria-selected', b.dataset.mode === mode));

  if (st.active) {
    $('liveTitle').textContent = walk ? (st.paused ? 'En pause' : st.back ? 'Retour' : st.car ? 'En route' : 'En marche') : st.arrived ? 'Arrivé' : 'Position fictive active';
    $('liveInfo').textContent = walk ? dist(st.total - st.done) + ', ' + minutes(st.eta) : '';
    $('track').hidden = $('pause').hidden = !walk;
    $('track').firstElementChild.style.width = (st.total ? st.done / st.total * 100 : 0) + '%';
    $('stop').textContent = busy ? 'Recherche…' : 'Arrêter';
    $('stop').hidden = !!st.back;
    $('skip').hidden = !st.skip;
    $('skip').disabled = busy;
    $('stop').disabled = busy;
    $('pause').textContent = st.paused ? 'Reprendre' : 'Pause';
  }

  const isRoute = mode === 'route', n = points.length;
  $('routeTools').hidden = !isRoute || n < 2;
  $('plan').hidden = !isRoute || n < 2;
  if (isRoute && n > 1) {
    $('planTime').textContent = path ? time(length(path)) : 'Recherche du chemin';
    $('planDist').textContent = path ? dist(length(path)) : '';
  }
  $('hint').textContent = isRoute
    ? n === 0 ? 'Touche la carte pour poser le départ.' : n === 1 ? 'Touche la carte pour poser l’arrivée.' : ''
    : n ? 'Tu peux faire glisser le point pour l’ajuster.' : st.active ? 'Touche la carte pour changer d’endroit.' : 'Touche la carte à l’endroit où tu veux être.';
  $('hint').hidden = !$('hint').textContent;
  $('undo').hidden = !isRoute || !n;
  $('go').textContent = busy ? 'Recherche de la route…' : isRoute ? 'Démarrer la marche' : st.active ? 'Me déplacer ici' : 'Me placer ici';
  $('go').disabled = busy || (isRoute ? !path : !n);
}

function steps() {
  const list = [
    [st.loc, 'Autoriser la localisation', 'Choisis « Position exacte » et « Lorsque l’application est utilisée ».', 'Autoriser', () => Natif.askPermission()],
    [st.dev, 'Activer les options pour les développeurs', 'Dans « À propos du téléphone », touche 7 fois « Numéro de build » (parfois sous « Informations sur le logiciel »), puis reviens ici.', 'Ouvrir « À propos »', () => Natif.openAbout()],
    [st.mock, 'Choisir Walk for Me', 'Descends jusqu’à « Application de position fictive » et choisis Walk for Me.', 'Ouvrir les options', () => Natif.openDeveloper()]
  ];
  const now = list.findIndex(s => !s[0]);
  const key = list.map(s => +s[0]).join('');
  if ($('steps').dataset.key === key) return;
  $('steps').dataset.key = key;
  $('steps').replaceChildren(...list.map(([done, title, help, label, act], i) => {
    const li = document.createElement('li');
    li.className = done ? 'done' : i === now ? 'now' : 'later';
    const n = document.createElement('i'), t = document.createElement('strong');
    n.textContent = done ? '✓' : i + 1; t.textContent = title;
    li.append(n, t);
    if (i === now) {
      const box = document.createElement('div'), p = document.createElement('p'), b = document.createElement('button');
      p.className = 'soft'; p.textContent = help;
      b.type = 'button'; b.className = 'btn main'; b.textContent = label; b.onclick = act;
      box.append(p, b); li.append(box);
    }
    return li;
  }));
}

/** Centre dans la partie de la carte qui n'est pas cachée par le panneau. */
function center(ll, zoom) {
  const z = zoom ?? Math.max(map.getZoom(), 16);
  const shift = ($('sheet').offsetHeight - 8) / 2;
  map.setView(map.unproject(map.project(ll, z).add([0, shift]), z), z);
}

function keepVisible(ll) {
  map.panInside(ll, { paddingTopLeft: [50, 130], paddingBottomRight: [50, $('sheet').offsetHeight + 110] });
}

window.app = {
  update(u) { upd = u; renderUpdate(); },
  ip,
  leave,
  real(p) { gotReal?.(p); },
  route(p) { if (walking()) { path = p; show(p); } },
  insets(top, bottom) {
    document.documentElement.style.setProperty('--top', top + 'px');
    document.documentElement.style.setProperty('--bottom', bottom + 'px');
    document.querySelector('.leaflet-top').style.top = top + 66 + 'px';
  },
  state(s) {
    const was = walking(), first = !st;
    st = s;
    if (s.active) {
      me.setLatLng([s.lat, s.lng]).addTo(map);
      if (!speedHeld && walking()) $('speed').value = s.kmh;
      if (first) center([s.lat, s.lng]);
      else if (walking() && follow && store.get('centrer', true) && $('settings').hidden) keepVisible([s.lat, s.lng]);
    } else me.remove();
    if (walking() && s.leg !== legSeen) Natif.route();
    legSeen = walking() ? s.leg : -1;
    if (was && !walking()) { points = []; path = null; show(null); }
    if (was !== walking()) drawPoints();
    render();
    checks();
    if (first && !s.active && s.loc) Natif.locate();
  },
  here(lat, lng) {
    if (lat === null) { if (centered) toast('Position introuvable. Vérifie que la localisation du téléphone est allumée.'); }
    else if (centered || !points.length) center([lat, lng]);
    centered = true;
  }
};

function toast(t) { $('alert').textContent = t; $('alert').hidden = false; }

map.on('click', e => {
  if (!$('results').hidden) { $('results').hidden = true; return; }
  if (document.activeElement === $('q')) { $('q').blur(); return; }
  if (ready() && !walking()) addPoint(e.latlng);
});

document.querySelectorAll('[data-mode]').forEach(b => b.onclick = () => {
  if (mode === b.dataset.mode) return;
  mode = b.dataset.mode;
  // Un trajet part de l'endroit où l'on est déjà censé être, pour ne pas sauter d'un lieu à l'autre.
  points = mode === 'route' ? (st.active ? [[st.lat, st.lng]] : points) : points.slice(-1);
  changed();
});

$('undo').onclick = () => { points.pop(); changed(); };
$('follow').onchange = () => { route(); render(); };
map.on('dragstart', () => { follow = false; });
$('go').onclick = () => {
  Natif.seen(); st.error = null;
  connect(mode === 'point' ? null : path, points[0]);
};
$('pause').onclick = () => Natif.pause(!st.paused);
$('stop').onclick = leave;
$('skip').onclick = () => Natif.skip();
$('speed').oninput = () => { speedHeld = true; render(); };
$('speed').onchange = () => { speedHeld = false; if (walking()) Natif.speed(kmh()); };
$('locate').onclick = () => { centered = follow = true; if (st?.active) center([st.lat, st.lng]); else Natif.locate(); };

$('search').onsubmit = async e => {
  e.preventDefault();
  const q = $('q').value.trim();
  if (!q) return;
  $('q').blur();
  const box = $('results');
  const say = t => { const p = document.createElement('p'); p.textContent = t; box.replaceChildren(p); box.hidden = false; };
  say('Recherche…');
  try {
    const r = await fetch('https://nominatim.openstreetmap.org/search?format=jsonv2&limit=6&accept-language=fr&q=' + encodeURIComponent(q));
    if (!r.ok) throw 0;
    const found = await r.json();
    if (!found.length) { say('Aucun lieu trouvé. Essaie avec la ville en plus.'); return; }
    box.replaceChildren(...found.map(f => {
      const li = document.createElement('li'), b = document.createElement('button'), s = document.createElement('small');
      const parts = f.display_name.split(', ');
      b.type = 'button'; b.textContent = f.name || parts[0];
      s.textContent = f.display_name; b.append(s);
      b.onclick = () => {
        box.hidden = true; $('q').value = '';
        const ll = L.latLng(+f.lat, +f.lon);
        if (ready() && !walking()) addPoint(ll);
        if (mode === 'route' && points.length > 1) fit(points); else center(ll);
      };
      li.append(b); return li;
    }));
  } catch { say('Recherche impossible. Vérifie ta connexion internet.'); }
};
$('q').oninput = () => { if (!$('q').value) $('results').hidden = true; };

// ---------- Arriver et repartir en voiture ----------
const MAX = 100000;            // au-delà de 100 km, rejoindre le lieu par la route n'a plus de sens
let gotReal = null;
const realPosition = () => new Promise(ok => { gotReal = p => { gotReal = null; ok(p); }; Natif.real(); });

function ask(title, text, yes) {
  $('askTitle').textContent = title; $('askText').textContent = text; $('askYes').textContent = yes;
  return new Promise(ok => {
    const end = v => { $('ask').onclose = null; $('ask').close(); ok(v); };
    $('askYes').onclick = () => end(true); $('askNo').onclick = () => end(false);
    $('ask').onclose = () => ok(false);
    $('ask').showModal();
  });
}

/** Étape entre deux points : à pied si c'est tout près, sinon en voiture. null = aucune route. */
async function carLeg(from, to) {
  const d = map.distance(from, to);
  if (d < 2) return [];
  if (d < 150) return [{ pts: [from, to] }];
  const stop = new AbortController(), timer = setTimeout(() => stop.abort(), 20000);
  try {
    const at = [from, to].map(p => p[1].toFixed(6) + ',' + p[0].toFixed(6)).join(';');
    const r = await fetch('https://routing.openstreetmap.de/routed-car/route/v1/driving/' + at + '?overview=full&geometries=geojson&annotations=speed', { signal: stop.signal });
    const j = await r.json();
    if (j.code !== 'Ok') return null;
    const way = j.routes[0], road = way.geometry.coordinates.map(c => [c[1], c[0]]);
    if (road.length < 2) return [{ pts: [from, to] }];
    const given = way.legs[0].annotation?.speed;
    const speeds = given?.length === road.length - 1 ? given : road.slice(1).map(() => way.distance / Math.max(1, way.duration));
    const legs = [{ pts: road, speeds }], a = road[0], b = road[road.length - 1];
    // Les derniers mètres hors de la route se font à pied.
    if (map.distance(from, a) > 2) legs.unshift({ pts: [from, a] });
    if (map.distance(b, to) > 2) legs.push({ pts: [b, to] });
    return legs;
  } catch { return null; } finally { clearTimeout(timer); }
}

async function travel(from, to, back) {
  const what = back ? 'La déconnexion' : 'La connexion', yes = back ? 'Couper quand même' : 'Continuer quand même';
  const jump = back ? 'Si tu coupes, ta position sautera d’un coup.' : 'Si tu continues, ta position sautera d’un coup.';
  if (!from || !to) return await ask('Vraie position introuvable', 'Impossible de calculer la route sans ta vraie position. ' + jump, yes) ? [] : null;
  const d = map.distance(from, to);
  if (d > MAX) return await ask(what + ' serait trop brusque', 'Il y a ' + dist(d) + ' entre les deux endroits, plus que la limite de 100 km. ' + jump + ' Certaines applications risquent de voir des incohérences.', yes) ? [] : null;
  const legs = await carLeg(from, to);
  return legs || (await ask('Aucune route trouvée', 'La route entre les deux endroits n’a pas pu être calculée. ' + jump, yes) ? [] : null);
}

async function connect(walk, point) {
  if (busy) return;
  const to = walk ? walk[0] : point, was = st.active;
  let home = st.active ? st.home : null, legs = [];
  busy = true; render();
  try {
    if (!was) home = store.get('voiture', true) ? await realPosition() : null;
    if (store.get('voiture', true)) legs = await travel(was ? [st.lat, st.lng] : home, to, false);
  } finally { busy = false; render(); }
  if (!legs || was !== st.active) return;
  follow = true;
  const approach = legs.length; // ces étapes peuvent être sautées avec « Trajet instantané »
  if (walk) legs.push({ pts: walk });
  if (legs.length) Natif.go(JSON.stringify({ legs, approach, home: home || undefined }), kmh());
  else if (home) Natif.holdFrom(to[0], to[1], home[0], home[1]);
  else Natif.hold(to[0], to[1]);
  points = []; drawPoints(); render();
}

async function leave() {
  if (!st?.active || busy) return;
  if (st.back || !store.get('voiture', true)) { Natif.stop(); return; }
  const held = walking() && !st.paused; // on attend sur place pendant le calcul
  if (held) Natif.pause(true);
  busy = true; render();
  let legs;
  try { legs = await travel([st.lat, st.lng], st.home, true); } finally { busy = false; render(); }
  if (!legs || !st.active) { if (held) Natif.pause(false); return; }
  if (legs.length) { follow = true; Natif.go(JSON.stringify({ legs, approach: legs.length, home: st.home, back: true }), kmh()); } else Natif.stop();
}

// ---------- Paramètres ----------
$('car').checked = store.get('voiture', true);
$('car').onchange = () => store.set('voiture', $('car').checked);
const setSpeed = (el, out, v) => {
  $(el).value = v;
  $(el).style.setProperty('--v', (v - 1) / 11 * 100 + '%');
  $(out).textContent = num(v, v % 1 ? 1 : 0) + ' km/h';
};
setSpeed('defSpeed', 'defSpeedOut', store.get('vitesse', 5));
$('speed').value = store.get('vitesse', 5);
$('defSpeed').oninput = () => {
  const v = +$('defSpeed').value;
  setSpeed('defSpeed', 'defSpeedOut', v);
  store.set('vitesse', v);
  if (!walking()) { $('speed').value = v; render(); }
};
$('defFollow').checked = $('follow').checked = store.get('rues', true);
$('defFollow').onchange = () => { store.set('rues', $('defFollow').checked); $('follow').checked = $('defFollow').checked; route(); render(); };
$('keep').checked = store.get('centrer', true);
$('keep').onchange = () => store.set('centrer', $('keep').checked);

function theme() {
  Natif.bars(applyTheme());
  document.querySelectorAll('[data-theme-choice]').forEach(b => b.setAttribute('aria-selected', b.dataset.themeChoice === store.get('theme', 'auto')));
}
document.querySelectorAll('[data-theme-choice]').forEach(b => b.onclick = () => { store.set('theme', b.dataset.themeChoice); theme(); });
matchMedia('(prefers-color-scheme:dark)').onchange = theme;

function tab(name) {
  $('settings').hidden = name !== 'parametres';
  document.querySelectorAll('[data-tab]').forEach(b => b.toggleAttribute('aria-current', b.dataset.tab === name));
}
document.querySelectorAll('[data-tab]').forEach(b => b.onclick = () => tab(b.dataset.tab));

function checks() {
  const list = [
    [st.loc, 'Localisation', () => Natif.askPermission()],
    [st.dev, 'Options pour les développeurs', () => Natif.openDeveloper()],
    [st.mock, 'Application de position fictive', () => Natif.openDeveloper()],
    [st.notif, 'Notifications', () => Natif.openNotifications()]
  ];
  const key = list.map(c => +!!c[0]).join('');
  if ($('checks').dataset.key === key) return;
  $('checks').dataset.key = key;
  $('checks').replaceChildren(...list.map(([ok, label, act]) => {
    const li = document.createElement('li'), b = document.createElement('button'), s = document.createElement('span');
    li.className = ok ? 'ok' : 'no';
    s.textContent = ok ? 'En ordre' : 'À régler';
    b.type = 'button'; b.append(label, s); b.onclick = act;
    li.append(b);
    return li;
  }));
}

// Adresse internet : son pays doit être le même que celui de la position fictive.
const country = c => { try { return new Intl.DisplayNames(['fr'], { type: 'region' }).of(c); } catch { return c; } };
const ipSay = (t, bad) => { $('ipText').textContent = t; $('ipText').className = bad ? 'bad' : ''; $('ipText').hidden = false; };
$('ipBtn').onclick = () => { $('ipBtn').disabled = true; ipSay('Vérification…'); Natif.checkIp(); };
$('vpnBtn').onclick = () => Natif.openVpn();
async function ip(code) {
  $('ipBtn').disabled = false;
  if (!code) { ipSay('Vérification impossible. Regarde ta connexion internet.', true); return; }
  const seen = 'Pays de ton adresse internet : ' + country(code) + '.';
  if (!st.active) { ipSay(seen); return; }
  try {
    const r = await fetch(`https://nominatim.openstreetmap.org/reverse?format=jsonv2&zoom=3&lat=${st.lat}&lon=${st.lng}`);
    const want = (await r.json()).address?.country_code?.toUpperCase();
    if (!want) ipSay(seen + ' Ta position fictive n’est dans aucun pays.');
    else if (want === code) ipSay(seen + ' C’est le même que ta position fictive.');
    else ipSay(seen + ' Ta position fictive : ' + country(want) + '. Active un VPN réglé sur ce pays pour que les deux correspondent.', true);
  } catch { ipSay(seen); }
}

// ---------- Mises à jour ----------
function renderUpdate() {
  const u = upd, av = u.result === 'available';
  $('version').textContent = 'Version ' + u.version + (u.commit ? ' (' + u.commit.slice(0, 7) + ')' : '');
  const t = av ? 'Nouvelle version disponible : ' + u.next : u.result === 'uptodate' ? 'Tu as la dernière version.' : u.result === 'unavailable' ? u.reason : '';
  $('updText').textContent = t; $('updText').hidden = !t;
  $('updBtn').textContent = av ? 'Installer la mise à jour' : u.checking ? 'Vérification…' : 'Vérifier les mises à jour';
  $('updBtn').className = 'btn ' + (av ? 'main' : 'quiet');
  $('updBtn').disabled = u.checking && !av;
  $('banner').hidden = !u.announce;
  $('bannerText').textContent = 'Nouvelle version disponible (version ' + u.next + ').';

  $('updTitle').textContent = 'Mise à jour vers la version ' + u.next;
  $('updMsg').textContent = u.error || u.message || '';
  $('updMsg').className = u.error ? 'bad' : '';
  $('updTrack').hidden = !!u.error;
  $('updTrack').firstElementChild.style.width = u.progress * 100 + '%';
  $('updNote').hidden = !!u.error;
  $('updNote').textContent = 'Tu peux fermer cette fenêtre : le téléchargement continue.'
    + (st?.active ? ' Pendant l’installation, ta vraie position peut redevenir visible. La position fictive reprend quand tu rouvres l’app.' : '');
  $('updClose').textContent = u.error ? 'Fermer' : 'Continuer en arrière-plan';
  $('updRetry').hidden = !u.error;
  if (u.done && $('updDialog').open) $('updDialog').close(); // l'installation d'Android est ouverte
}
const installNow = () => { Natif.installUpdate(); if (!$('updDialog').open) $('updDialog').showModal(); };
$('updBtn').onclick = () => upd?.result === 'available' ? installNow() : Natif.checkUpdate();
$('updNow').onclick = () => { $('banner').hidden = true; installNow(); };
$('later').onclick = () => Natif.updateLater();
$('updRetry').onclick = () => Natif.installUpdate();
$('updClose').onclick = () => $('updDialog').close();

tab('carte');
theme();

function fit(p) { map.fitBounds(p, { paddingTopLeft: [40, 110], paddingBottomRight: [40, $('sheet').offsetHeight + 100] }); }

Natif.ready();
